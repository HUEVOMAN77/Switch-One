package com.nx.android.data

import android.content.Context
import android.os.StatFs
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import com.nx.android.core.storage.AppPaths
import com.nx.android.domain.UpdateVersion
import com.nx.android.domain.environment.EnvManifest
import com.nx.android.domain.environment.EnvManifestJson
import com.nx.android.domain.environment.EnvPart
import com.nx.android.domain.environment.EnvPartStamps
import com.nx.android.domain.environment.EnvParts
import com.nx.android.domain.environment.EnvPhase
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.EnvPayload
import com.nx.android.domain.environment.GuestProcessLauncher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * The environment the porter runs in.
 *
 * The app is a shell: it unpacks the environment (the rootfs, the tool's tree and the assistant's engine — in
 * one archive the app carries, or, in a small build, in parts downloaded from the project's own releases) into
 * its files folder, and runs the porter inside it. The guest programs are Linux binaries:
 * Android has no /lib and the guest is not a chroot, so they are started through the rootfs's dynamic loader,
 * and the programs the porter starts itself (the compiler, the .NET runtime) get their interpreter path
 * rewritten to the app's own rootfs.
 */
@Singleton
class Env @Inject constructor(@ApplicationContext private val ctx: Context, private val paths: AppPaths) : EnvironmentSetup, GuestProcessLauncher {

    companion object {
        const val TAG = "Nx2aEnv"

        /** The environment in one archive: the rootfs and the tool's tree (the compiler, the .NET runtime) */
        private const val PAYLOAD_ASSET = "payload.pkg"

        /** The archive's stamp: the app compares it with the one the environment was built with */
        private const val PAYLOAD_STAMP_ASSET = "payload-stamp"

        /** Where the environment remembers the stamp it was built with */
        private const val PAYLOAD_STAMP_FILE = ".nx2a-payload"

        /** The app's assets' manifest: it says how much space the environment needs */
        private const val MANIFEST_ASSET = "manifest.json"

        /** The environment's manifest: what a small build carries instead of the archive */
        private const val ENV_MANIFEST_ASSET = "environment.json"

        /** Where the downloaded parts live (the app's own folder: they survive an update) */
        private const val ENV_PARTS_DIR = "env-parts"

        /** Where a part remembers the stamp it was unpacked with (one file per tree) */
        private const val PART_STAMP_PREFIX = ".nx2a-part-"

        /** A rebuild that started and did not finish: a build cut short is tried again at the next start */
        private const val REBUILD_MARKER = ".nx2a-rebuilding"

        /** The download's share of the progress (0-70); the unpack's is 70-99 */
        private const val DOWNLOAD_SHARE = 70

        /** The room the environment needs on top of its own size (the archive's own copy is not counted) */
        private const val SPACE_MARGIN = 64L * 1024 * 1024
    }

    val files = paths.files
    val rootfs = paths.rootfs
    val tool = paths.tool
    val home = paths.home
    val nxHome = paths.nxHome
    val tmp = paths.tmp

    /** The assistant's own folder: it holds the engine, the models and the conversations. */
    val agent = paths.agent

    /** The engine's folder inside it: the environment's rebuild puts the engine there. */
    val agentRuntime = paths.agentRuntime

    /** 移植产出的数据包：移植器写在这里（NX2A_WORK 的旁边），游戏库也只在这里找包 */
    val ports = paths.ports

    /** 移植的工作区（NX2A_WORK）：解包、重写、着色器都在这里，一个游戏一个子目录 */
    val work = paths.work

    val loader = File(rootfs, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
    val python = File(rootfs, "usr/bin/python3.13")
    val interpPath = "${rootfs.absolutePath}/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"

    /** The environment is ready when the rootfs, the tool and the compiler are there */
    override val ready: Boolean
        get() = python.exists() && File(tool, "porter").isDirectory && File(tool, "toolchain/clang/bin/clang").exists()

    /**
     * The .NET runtime (the extractor and the shader translator are C# and run on it): where the porter looks
     * for it. It travels in the environment's archive, beside the compiler in the toolchain folder.
     */
    val dotnet: File get() = File(tool, "toolchain/dotnet/dotnet")

    /** The folder the runtime lives in: the porter's first choice is DOTNET_ROOT */
    private val dotnetHome: File get() = dotnet.parentFile ?: File(tool, "toolchain/dotnet")

    /** The environment every guest program gets */
    override fun guestEnv(): MutableMap<String, String> {
        home.mkdirs(); tmp.mkdirs(); nxHome.mkdirs()
        return mutableMapOf(
            "PATH" to "${tool}/toolchain/clang/bin:${tool}/toolchain/bin:${rootfs}/usr/bin",
            "HOME" to home.absolutePath,
            "TMPDIR" to tmp.absolutePath,
            "PYTHONHOME" to "${rootfs}/usr",
            "PYTHONPATH" to "${tool}/pylibs",
            "LD_LIBRARY_PATH" to "${rootfs}/usr/lib/aarch64-linux-gnu:${rootfs}/usr/lib",
            // The CA bundle the payload carries (rootfs_trim.py keeps it). The guest is not a chroot: OpenSSL's
            // built-in CA path names the phone's own files, not the rootfs's, so nothing would be trusted and
            // every TLS handshake would fail. This points the TLS libraries at the bundle in the rootfs.
            "SSL_CERT_FILE" to "${rootfs}/etc/ssl/certs/ca-certificates.crt",
            "NX2A_HOME" to nxHome.absolutePath,
            "NX2A_NDK" to "${tool}/toolchain/ndk",
            "NX2A_REPO" to tool.absolutePath,
            // the build tools' own folder: the pipeline needs its libraries (the toolchain's libshaderc, which glslc
            // needs). The layout here is the app's business, so the app says where it is.
            "NX2A_TOOLCHAIN" to "${tool}/toolchain",
            // the .NET runtime: the porter looks for it here first (DOTNET_ROOT), the tools it runs are the ones
            // in the tree next to it
            "DOTNET_ROOT" to dotnetHome.absolutePath,
            // nx_extract is built on the computer and shipped: the phone has no SDK to restore packages with
            // (no network), and its globalization mode makes the SDK itself crash
            "NX2A_NX_EXTRACT" to "${tool}/tools/nx_extract",
            // the build folder: Android does not let the app run a program on the shared storage, so the
            // port's own tools and the unpacked game live in the app's own folder
            "NX2A_WORK" to work.absolutePath,
            // the runtimes folder: the runtime a port builds goes here (one folder per title ID, with its
            // build marker), not into the pack — the launch loads it in place, no per-launch copy
            "NX2A_RUNTIMES" to paths.runtimes.absolutePath,
            // Persistencia (KYVREN): sello del entorno instalado para el marcador del runtime.
            "NX2A_ENV_STAMP" to storedPayloadStamp(),
            "PYTHONUNBUFFERED" to "1",
            "PYTHONIOENCODING" to "utf-8",
            "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
            "DOTNET_EnableWriteXorExecute" to "0",
            "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
            "DOTNET_SKIP_FIRST_TIME_EXPERIENCE" to "1",
            // the NuGet packages are restored from the app's own folder: the phone has no network
            "NUGET_PACKAGES" to "${nxHome}/nuget",
        )
    }

    /** Starts a guest program: Python through the loader, the tool itself as it is */
    @Synchronized
    override fun guest(args: List<String>, extra: Map<String, String>): Process {
        check(ready) { "The environment is not ready. Prepare it and retry." }
        return startGuest(args, tool, extra)
    }

    private fun startGuest(args: List<String>, cwd: File = tool, extra: Map<String, String> = emptyMap()): Process {
        val cmd = mutableListOf(loader.absolutePath, python.absolutePath)
        cmd.addAll(args)
        val pb = ProcessBuilder(cmd).directory(cwd)
        // one stream for both: a program that fills the pipe of the one we do not read would wait forever
        pb.redirectErrorStream(true)
        pb.environment().putAll(guestEnv())
        pb.environment().putAll(extra)
        return pb.start()
    }

    // ---- the environment: one archive (or three parts), one stamp -------------------------------------------------

    /**
     * The stamp the app's environment carries.
     *
     * A small build carries the environment's manifest instead of the archive: the stamp is
     * the manifest's. A build with the archive carries the old payload-stamp asset. Empty
     * when the app carries no environment at all.
     */
    private fun payloadStamp(): String {
        envManifest()?.let { return it.stamp }
        return try {
            ctx.assets.open(PAYLOAD_STAMP_ASSET).use { it.readBytes().toString(Charsets.UTF_8).trim() }
        } catch (e: Exception) {
            ""
        }
    }

    /** The environment's manifest (assets/environment.json), or null when the app carries the archive instead */
    private fun envManifest(): EnvManifest? = try {
        ctx.assets.open(ENV_MANIFEST_ASSET).use { raw ->
            EnvManifestJson.decode(raw.readBytes().toString(Charsets.UTF_8))
        }
    } catch (e: Exception) {
        null
    }

    /** The stamp the environment on this phone was built with. */
    private fun storedPayloadStamp(): String {
        val mark = File(files, PAYLOAD_STAMP_FILE)
        return if (mark.isFile) mark.readText().trim() else ""
    }

    /** The environment remembers the stamp it was built with. */
    private fun storePayloadStamp(stamp: String) {
        runCatching { File(files, PAYLOAD_STAMP_FILE).writeText(stamp) }
    }

    /** The stamp the tree on this phone was unpacked with (one file per tree; empty when never) */
    private fun storedPartStamp(root: String): String {
        val mark = File(files, PART_STAMP_PREFIX + root)
        return if (mark.isFile) mark.readText().trim() else ""
    }

    /** A part remembers the stamp it was unpacked with (written last, after its unpack) */
    private fun storePartStamp(part: EnvPart) {
        runCatching { File(files, PART_STAMP_PREFIX + part.root).writeText(part.sha256) }
    }

    /** Whether a part is already unpacked and good: its stamp matches and its tree is there */
    private fun partInstalled(part: EnvPart): Boolean =
        storedPartStamp(part.root) == part.sha256 && partTreeOk(part)

    /**
     * Whether a part's tree is there and whole: the same files [ready] asks for. A part
     * whose tree is gone is not installed, even when its stamp matches.
     */
    private fun partTreeOk(part: EnvPart): Boolean = when (part.root) {
        EnvParts.PART_ROOTFS -> python.exists()
        EnvParts.PART_TOOL -> File(tool, "porter").isDirectory &&
            File(tool, "toolchain/clang/bin/clang").exists()
        EnvParts.PART_AGENT -> File(agentRuntime, "pi").isFile
        else -> false
    }

    /** The folder a part unpacks into: the rootfs, the tool tree, or the engine's own folder */
    private fun partDir(part: EnvPart): File = when (part.root) {
        EnvParts.PART_ROOTFS -> rootfs
        EnvParts.PART_TOOL -> tool
        EnvParts.PART_AGENT -> agentRuntime
        else -> tool
    }

    /**
     * Whether the environment has to be built again: the app brought another one.
     *
     * A phone that has no environment yet is not a rebuild: the first install is the guided setup's business.
     */
    override fun needsRebuild(): Boolean {
        // a rebuild that was cut short (the process died) is tried again: the
        // stamp alone cannot say so — a bundled build deletes the trees first,
        // so a death there leaves no environment and the old rule ("no
        // environment yet is the guided setup's business") would never rebuild
        if (File(files, REBUILD_MARKER).isFile) return true
        val environmentThere = rootfs.isDirectory || tool.isDirectory
        // a tree that is damaged while its stamp matches is not a new
        // environment either — but it is not a working one: the part is built
        // again (its download is already on the phone, so this costs an
        // unpack, not a download). A phone with no environment yet is still
        // the guided setup's business, not a rebuild.
        if (environmentThere) {
            envManifest()?.let { manifest ->
                if (manifest.parts.any { !partInstalled(it) }) return true
            }
        }
        return EnvPayload.stale(
            payloadStamp(), storedPayloadStamp(),
            environmentThere
        )
    }

    /**
     * Builds the environment again: with the archive the app carries, or — when the app is a
     * small build that carries only the environment's manifest — with the parts it downloads
     * from the project's own releases.
     *
     * @param onProgress how much of it is done (0-100)
     * @param onPhase what the build is doing (downloading, checking, unpacking)
     */
    override fun rebuild(onProgress: (Int) -> Unit, onPhase: (EnvPhase) -> Unit) {
        // the marker goes first and goes last: a rebuild cut short leaves it,
        // and the next start tries again (see needsRebuild). A failure leaves
        // it on purpose; a success takes it away.
        runCatching { File(files, REBUILD_MARKER).writeText("rebuilding") }
        val manifest = envManifestStrict()
        if (manifest == null) {
            rebuildBundled(onProgress, onPhase)
        } else {
            rebuildFromParts(manifest, onProgress, onPhase)
        }
        runCatching { File(files, REBUILD_MARKER).delete() }
    }

    /**
     * The environment's manifest, read strictly: the app carries no manifest
     * (a bundled build) when the asset is not there at all, and a manifest
     * that is there but does not decode is an error — not a bundled build.
     * The lenient read ([envManifest]) stays for the stamp, where a bad
     * manifest must not crash the start: the build itself says so, loudly.
     */
    private fun envManifestStrict(): EnvManifest? {
        val raw = try {
            ctx.assets.open(ENV_MANIFEST_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: java.io.FileNotFoundException) {
            return null
        }
        return EnvManifestJson.decode(raw) ?: throw IOException(
            "assets/environment.json is not a valid environment manifest " +
                "(schema ${EnvParts.SCHEMA}): the app cannot tell which environment to download"
        )
    }

    /**
     * Builds the environment again, with the parts the manifest names.
     *
     * The parts are downloaded first, and only then does the old tree go: a download that
     * fails leaves a working environment alone, where the bundled build (whose archive is
     * already on the phone) deletes the tree first. Only the parts that changed are
     * downloaded and unpacked — a part whose stamp is already the manifest's stays, with
     * its tree, unless its tree is damaged. The downloaded parts stay on the phone afterwards (files/env-parts): the
     * next rebuild reuses them instead of downloading again.
     *
     * The progress is split in two: the download is 0-70 (by packed bytes, so a big part
     * weighs more than a small one), the unpack 70-99 (by unpacked bytes), and 100 when
     * the stamp is written.
     */
    private fun rebuildFromParts(manifest: EnvManifest, onProgress: (Int) -> Unit, onPhase: (EnvPhase) -> Unit) {
        onPhase(EnvPhase.DOWNLOAD)
        val partsDir = File(files, ENV_PARTS_DIR)
        partsDir.mkdirs()
        val installed = EnvParts.PARTS.associateWith { storedPartStamp(it) }
        // a part whose stamp matches but whose tree is damaged is stale too:
        // the stamp alone says the part was unpacked once, not that its tree
        // is still there (see partInstalled)
        val stale = (EnvPartStamps.staleParts(manifest, installed) +
            manifest.parts.filter { !partInstalled(it) }).distinctBy { it.root }
        val staleRoots = stale.map { it.root }.toSet()
        val totalPacked = manifest.parts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        val alreadyHave = manifest.parts.filter { it.root !in staleRoots }.sumOf { it.sizeBytes }
        checkSpace(stale.sumOf { it.sizeBytes } + stale.sumOf { it.unpackedBytes })
        var downloaded = alreadyHave
        fun downloadProgress(done: Long) =
            ((done * DOWNLOAD_SHARE) / totalPacked).toInt().coerceIn(0, DOWNLOAD_SHARE)
        onProgress(downloadProgress(downloaded))
        for (part in manifest.parts) {
            if (part.root !in staleRoots) continue
            val dest = File(partsDir, part.name)
            val url = EnvParts.assetUrl(UpdateVersion.UPDATE_REPO_URL, part.root)
            EnvDownloader.downloadPart(
                url, dest, part.sha256, part.sizeBytes,
                onProgress = { done, _ -> onProgress(downloadProgress(downloaded + done)) },
                onPhase = onPhase,
            ).getOrElse { throw it }
            downloaded += part.sizeBytes
            onProgress(downloadProgress(downloaded))
        }
        onPhase(EnvPhase.UNPACK)
        val totalUnpacked = stale.sumOf { it.unpackedBytes }.coerceAtLeast(1L)
        var unpacked = 0L
        for (part in stale) {
            // only this part's tree goes: the parts that stayed keep theirs
            partDir(part).deleteRecursively()
            val dest = File(partsDir, part.name)
            dest.inputStream().buffered().use { raw ->
                GZIPInputStream(raw).use { gz ->
                    Tar.unpack(gz, EnvPayload.roots(rootfs, tool, agent)) { written ->
                        val p = DOWNLOAD_SHARE +
                            ((unpacked + written) * (99 - DOWNLOAD_SHARE) / totalUnpacked).toInt()
                        onProgress(p.coerceIn(DOWNLOAD_SHARE, 99))
                    }
                }
            }
            unpacked += part.unpackedBytes
            storePartStamp(part)
        }
        onProgress(99)
        fixGlobalization()
        patchInterpreters()
        check()
        storePayloadStamp(manifest.stamp)
        // the markers of the old way (one stamp per part of the environment) go: they say nothing anymore
        for (old in listOf(".nx2a-build", ".nx2a-rootfs-version", ".nx2a-tool", ".nx2a-toolchain", ".nx2a-unpacked")) {
            File(files, old).delete()
        }
        onProgress(100)
        Log.i(TAG, "the environment is built")
    }

    /**
     * Builds the environment again, with the archive the app carries.
     *
     * The old tree goes first and the stamp is written last: a build that was cut short (the process died) is
     * done again at the next start, because the stamp was not written. Only the environment is written: the
     * porter's own folder (the game profiles the player imported, the build products, the NuGet cache) and the
     * player's other things (the data packs, the assistant's folder, the history) are never touched.
     *
     * @param onProgress how much of it is done (0-100)
     */
    private fun rebuildBundled(onProgress: (Int) -> Unit, onPhase: (EnvPhase) -> Unit) {
        val want = payloadStamp()
        if (want.isEmpty()) {
            // a build with neither the archive nor the manifest cannot provide an environment:
            // the player is told, instead of the button doing nothing
            throw IOException(
                "this build carries no environment: it has neither the archive nor " +
                    "the manifest that says where to download it"
            )
        }
        onPhase(EnvPhase.UNPACK)
        checkSpace()
        Log.i(TAG, "the environment is built again: $want")
        // The tree has to GO, not just be written over: the port compiles every source it finds (build.py globs
        // dm/android/*.c), so a file the new archive no longer has - a renamed one - would be compiled next to
        // its replacement, and the link would die on duplicate symbols.
        // These three folders and nothing else: the player's nx2android folder (nxHome) keeps what he has - the
        // imported profiles, the build products, the assistant's own folder - so a rebuild never takes the
        // assistant's data with it. The engine's own folder (agent/runtime) goes with the environment: it is
        // the environment's part of the assistant.
        for (dir in EnvPayload.replaced(rootfs, tool, agentRuntime)) dir.deleteRecursively()
        val bytes = payloadBytes()
        val total = if (bytes > 0) bytes else 1L
        ctx.assets.open(PAYLOAD_ASSET).use { raw ->
            GZIPInputStream(raw).use { gz ->
                Tar.unpack(gz, EnvPayload.roots(rootfs, tool, agent)) { written ->
                    onProgress(((written * 100) / total).toInt().coerceIn(0, 99))
                }
            }
        }
        onProgress(99)
        fixGlobalization()
        patchInterpreters()
        check()
        storePayloadStamp(want)
        // the markers of the old way (one stamp per part of the environment) go: they say nothing anymore
        for (old in listOf(".nx2a-build", ".nx2a-rootfs-version", ".nx2a-tool", ".nx2a-toolchain", ".nx2a-unpacked")) {
            File(files, old).delete()
        }
        onProgress(100)
        Log.i(TAG, "the environment is built")
    }

    /** How much space the environment needs on the phone: the archive's own size, unpacked. */
    private fun payloadBytes(): Long {
        envManifest()?.let { return it.totalUnpackedBytes }
        return try {
            ctx.assets.open(MANIFEST_ASSET).use { raw ->
                val text = raw.readBytes().toString(Charsets.UTF_8)
                JSONObject(text).optLong("payload_bytes", 0L)
            }
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * The space the environment needs: it is checked before the old tree goes, so the player is told what is
     * missing instead of getting a half-built environment.
     */
    private fun checkSpace() {
        // an unknown size is not a free pass: a bundled build whose manifest
        // does not say how big the environment is must fail here, not die
        // with "no space left" halfway through the unpack
        val bytes = payloadBytes()
        if (bytes <= 0) throw IOException(
            "cannot tell how much space the environment needs (the manifest does not say)"
        )
        checkSpace(bytes)
    }

    /** The space [bytes] needs: checked before anything is downloaded or deleted */
    private fun checkSpace(bytes: Long) {
        if (bytes <= 0) return
        val free = try {
            StatFs(files.absolutePath).availableBytes
        } catch (e: Exception) {
            return
        }
        if (free < bytes + SPACE_MARGIN) {
            throw IOException(
                "Not enough space: the environment needs ${bytes / 1024 / 1024} MB, " +
                    "${free / 1024 / 1024} MB are free"
            )
        }
    }

    /**
     * Runs a guest program to see that the environment works: the loader, the rootfs's Python and the modules.
     * The failure says what is wrong, instead of leaving it to the next step.
     */
    private fun check() {
        val p = startGuest(listOf("-c", "import sys, lz4.block, capstone, os; " +
                "print('guest ok', sys.version.split()[0], 'storage', 'yes' if os.access('/sdcard', os.R_OK) else 'no')"))
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        val err = p.errorStream.bufferedReader().readText()
        if (p.exitValue() != 0 || !out.contains("guest ok")) {
            Log.e(TAG, "the guest does not run (exit ${p.exitValue()}): ${(err + out).trim().take(400)}")
            throw IOException("the guest does not run (exit ${p.exitValue()}): ${(err + out).trim().take(400)}")
        }
        lastCheck = out.trim()
        Log.i(TAG, "check: ${out.trim()}")
    }

    /** What the check said (the screen shows it) */
    override var lastCheck: String = ""
        private set

    /**
     * Rewrites the interpreter of the programs that are started directly (the compiler, the .NET runtime): Android
     * has no /lib, and the rootfs the payload carries was built for another app's path.
     *
     * The assistant's engine is one of them: it comes out of the payload as it was built, so it needs the same
     * rewrite. It goes through here too, so a rebuild that brought a new engine brings a patched one.
     */
    override fun patchInterpreters() {
        Log.i(TAG, "python3.13 before patching: ${python.length()} bytes")
        val script = File(tool, "tools/patch_interp.py")
        if (!script.exists()) throw IOException("The interpreter patch tool is missing")
        val targets = listOf(File(tool, "toolchain"), File(rootfs, "usr/bin"), File(rootfs, "usr/sbin"),
                              File(tool, "tools/nx_extract"), File(agentRuntime, "pi"))
            .filter { it.exists() }
        nxHome.mkdirs()
        for (t in targets) {
            val log = File(nxHome, "patch-${t.name}.log")
            try {
                val pb = ProcessBuilder(loader.absolutePath, python.absolutePath,
                    script.absolutePath, t.absolutePath, interpPath)
                pb.directory(tool)
                pb.redirectErrorStream(true)
                pb.redirectOutput(log)
                pb.environment().putAll(guestEnv())
                val p = pb.start()
                val code = p.waitFor()
                val tail = log.readText().lines().lastOrNull { it.isNotBlank() } ?: ""
                if (code != 0) throw IOException("Interpreter patch failed for ${t.name}: exit $code")
                Log.i(TAG, "patch ${t.absolutePath}: exit $code $tail")
            } catch (e: Exception) {
                Log.e(TAG, "patch ${t.absolutePath}: ${e.message}")
                throw IOException("The build tools could not be prepared", e)
            }
            Log.i(TAG, "python3.13 after patching: ${python.length()} bytes")
        }
    }

    /**
     * The .NET runtime on the phone stops itself without ICU (the rootfs has none): the runtime config has to
     * declare the invariant mode, and the files below the folder have to be told.
     */
    private fun fixGlobalization() {
        val script = File(tool, "tools/fix_globalization.py")
        val sdk = File(tool, "toolchain/dotnet")
        if (!script.exists() || !sdk.isDirectory) return
        try {
            val p = startGuest(listOf(script.absolutePath, sdk.absolutePath))
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            Log.i(TAG, "globalization: ${out.trim()}")
        } catch (e: Exception) {
            Log.e(TAG, "globalization: ${e.message}")
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EnvironmentDataModule {
    @Binds
    @Singleton
    abstract fun bindEnvironmentSetup(impl: Env): EnvironmentSetup

    @Binds
    @Singleton
    abstract fun bindGuestProcessLauncher(impl: Env): GuestProcessLauncher
}
