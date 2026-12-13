package com.nx.android.data

import com.nx.android.BuildConfig
import com.nx.android.R
import com.nx.android.domain.GameSource
import com.nx.android.domain.VULKAN_DRIVER_SYSTEM
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Runs the porter and the doctor: the process handling that used to live in the activity, unchanged in its
 * behavior (one stream for stdout and stderr, the porter's events by line, cancel stops the porter and the
 * tools it started). Every run is one thread; the output goes to [onLine] from that thread.
 */
class PortRunner(
    private val environmentSetup: EnvironmentSetup,
    private val guestLauncher: GuestProcessLauncher,
    private val str: (Int, Array<out Any?>) -> String,
    private val statusFile: File? = null,
    private val onLine: (String) -> Unit,
) {

    @Volatile private var cancelled = false
    @Volatile private var proc: Process? = null

    fun port(
        gameFile: String, keys: String,
        touch: Boolean, fps60: Boolean, experimental: Boolean,
        aliasHeadroom: Int,
        sharedFont: String = "", firmware: String = "", mtReplay: Boolean = false,
        packDir: String? = null,
        lowMem: Boolean = false,
        allowDamaged: Boolean = false,
        textureTranscode: Boolean = false,
        vulkanDriver: String = "",
        universal: Boolean = false,
        mountRomfs: String = "",
        mountKeepExtracted: Boolean = false,
        romfsKvpk: Boolean = false,
        onEnd: () -> Unit,
    ): Thread {
        val args = portArgs(gameFile, keys, touch, fps60, experimental, aliasHeadroom,
            sharedFont, firmware, mtReplay, lowMem, allowDamaged, textureTranscode, vulkanDriver, universal, mountRomfs, mountKeepExtracted, romfsKvpk)
        // A file in a netdisk's folder is not there yet in its middle: the port would read it as a broken dump
        GameSource.cloudFolder(gameFile)?.let { onLine(s(R.string.runner_cloud_folder, it)) }
        return start(args, { onEnd() }, if (packDir.isNullOrBlank()) emptyMap() else mapOf("NX2A_PACK_DIR" to packDir))
    }

    companion object {

        /**
         * The porter's command line for a port: pure, so the test can check it on the JVM.
         *
         * There is no output folder on the command line: the data pack goes into the app's own folder
         * (the porter's app mode puts it there, whatever the caller says).
         *
         * The extra address space (the alias region): Auto passes nothing, the porter decides by itself
         * (the version the profile was tested with gets none, another one 8 GB).
         *
         * The player's own overrides: the system font (a .ttf; empty = the app's own, which has the CJK
         * glyphs), the firmware dump's system content folder (empty = none) and the multithread replay.
         *
         * The Vulkan driver to pack (item 3 de rendimiento: the hardware auto-profile preselects it):
         * "" = Auto (no `--vulkan-driver`: the game's profile / the porter decides — a profile with
         * `vulkan_driver turnip` packs Turnip by itself); "system" = the device's own driver even when
         * the profile asks for Turnip; any other value = the absolute path of an installed Turnip .so,
         * packed as the game's driver (`DM_VK_DRIVER` in env.txt, with fallback to the device driver
         * when the library does not load).
         */
        fun portArgs(gameFile: String, keys: String, touch: Boolean, fps60: Boolean,
                     experimental: Boolean, aliasHeadroom: Int,
                     sharedFont: String = "", firmware: String = "", mtReplay: Boolean = false,
                     lowMem: Boolean = false, allowDamaged: Boolean = false,
                     textureTranscode: Boolean = false, vulkanDriver: String = "",
                     universal: Boolean = false, mountRomfs: String = "",
                     mountKeepExtracted: Boolean = false,
                     romfsKvpk: Boolean = false): List<String> {
            val args = mutableListOf("-m", "porter.phone_cli", "port", gameFile, "-k", keys, "--progress", "json", "--app")
            if (touch) args += "--touch"
            if (fps60) args += "--fps60"
            // La capa universal (Fase 1): sin perfil; el experimental no aplica (no hay perfil provisional que adivinar)
            if (universal) args += "--universal"
            else if (experimental) args += "--experimental"
            // Modo Montaje (Fase 4): rom se lee del dump original al jugar;
            // el porter decide y, si no puede (actualización), lo dice en el
            // registro y el paquete queda clásico.
            if (mountRomfs.isNotBlank()) args += listOf("--mount-romfs", mountRomfs.trim())
            // Pulido del montaje: convertir un clásico ya preparado sin
            // podar su RomFS extraído hasta verificar el montaje jugando.
            if (mountRomfs.isNotBlank() && mountKeepExtracted) args += "--mount-keep-extracted"
            // Paquete comprimido propio (KVPK): preparación clásica y el
            // RomFS guardado en romfs.kvpk verificado; el porter poda la
            // extracción solo tras verificar y deja DM_ROMFS_KVPK en
            // env.txt. Nunca junto a --mount-romfs: un trabajo es montado
            // o comprimido o clásico, y el montaje manda si vinieran los
            // dos (la UI no los combina; esto es el seguro).
            if (romfsKvpk && mountRomfs.isBlank()) args += "--romfs-kvpk"
            if (aliasHeadroom >= 0) args += listOf("--alias-headroom", aliasHeadroom.toString())
            if (sharedFont.isNotBlank()) args += listOf("--shared-font", sharedFont.trim())
            if (firmware.isNotBlank()) args += listOf("--firmware", firmware.trim())
            if (mtReplay) args += "--mt-replay"
            // The game's language is the device's, but it is the runtime that picks it: the pack lists the
            // languages the game has (DM_LANG_SUPPORTED) and the front chooses one at launch from the locale.
            args += listOf("--language", "system")
            // A phone with little memory free: the shader translation runs with at most two workers (the number follows
            // the free memory anyway; this caps it). Slower, but the build survives.
            if (lowMem) args += "--low-mem"
            // Un NSP dañado (un archivo que no pasa la comprobación de hash del NCA): escribirlo tal
            // como está en vez de parar el port (no lo repara; el juego puede fallar al jugar).
            if (allowDamaged) args += "--allow-damaged"
            // Transcodificar texturas BC a ASTC o ETC2 en vez de decodificarlas por CPU: el paquete
            // le pide al host (DM_VK_TEX_TRANSCODE=1 en env.txt) que las transcodifique al jugar.
            // Solo para un juego que dibuja con NVN; el porter ignora el pedido en un juego OpenGL.
            if (textureTranscode) args += "--texture-transcode"
            if (vulkanDriver == VULKAN_DRIVER_SYSTEM) args += listOf("--vulkan-driver", VULKAN_DRIVER_SYSTEM)
            else if (vulkanDriver.isNotBlank()) args += listOf("--vulkan-driver", vulkanDriver.trim())
            return args
        }
    }

    /**
     * The tools check: the interpreter paths first (the porter would otherwise report its tools missing from the
     * saved setting). [json] asks for the rows as one JSON array, the form the keys check reads.
     */
    fun doctor(keys: String, json: Boolean, onEnd: () -> Unit): Thread {
        val args = mutableListOf("-m", "porter.phone_cli", "doctor")
        if (json) args += "--json"
        if (keys.isNotBlank()) args += listOf("-k", keys.trim())
        val t = Thread {
            try {
                onLine(s(R.string.runner_checking_tools))
                environmentSetup.patchInterpreters()
                onLine(s(R.string.runner_interpreter_patched))
            } catch (e: Exception) {
                onLine(s(R.string.runner_interpreter_patch_failed, e.message))
            }
            start(args, { onEnd() })
        }
        t.start()
        return t
    }

    /**
     * Imports a package of game profiles into the player's own folder (porter profiles import).
     *
     * The package has to be in the app's own folder: the guest sees the app's files, not the phone's storage, so a package
     * picked on the SD card is copied into the app's folder before it is handed over. The exit code says whether the
     * import worked; the porter's own lines say why it did not.
     */
    fun importProfiles(packageFile: String, onEnd: (Int) -> Unit): Thread {
        val args = mutableListOf("-m", "porter.phone_cli", "profiles", "import", packageFile)
        return start(args, onEnd)
    }

    /**
     * Records a first boot of an automatic-profile game (porter profiles attempt): whether it started, showed a black
     * screen, or closed. The report lands in the profile folder's attempts/; the run log (when given) is matched against
     * the failure table and its signature stored with the report. The exit code says whether it was recorded.
     */
    fun recordAttempt(profileDir: String, result: String, logFile: String? = null,
                      aliasHeadroom: Int = -1, onEnd: (Int) -> Unit): Thread {
        val args = mutableListOf("-m", "porter.phone_cli", "profiles", "attempt",
            "--profile-dir", profileDir, "--result", result)
        if (!logFile.isNullOrBlank()) args += listOf("--log", logFile)
        if (aliasHeadroom >= 0) args += listOf("--alias-headroom", aliasHeadroom.toString())
        return start(args, onEnd)
    }

    /**
     * Plans the next retry of an automatic-profile game (porter profiles retry --json): the failure table's next step for
     * the last first-boot report (a profile key the porter already set, a larger alias headroom for the next port, or a
     * plain re-port). The plan comes back as one JSON document on [onLine]; [onEnd] carries the exit code.
     */
    fun retryProfile(profileDir: String, logFile: String? = null,
                     aliasHeadroom: Int = -1, onEnd: (Int) -> Unit): Thread {
        val args = mutableListOf("-m", "porter.phone_cli", "profiles", "retry",
            "--profile-dir", profileDir, "--json")
        if (!logFile.isNullOrBlank()) args += listOf("--log", logFile)
        if (aliasHeadroom >= 0) args += listOf("--alias-headroom", aliasHeadroom.toString())
        return start(args, onEnd)
    }

    /**
     * Exports an automatic-profile game (porter profiles export): the profile folder as a zip the app's profiles import
     * reads back (game.tsv, the survey report and summary, the first-boot reports). The exit code says whether it worked.
     */
    fun exportProfile(profileDir: String, outZip: String, onEnd: (Int) -> Unit): Thread {
        val args = mutableListOf("-m", "porter.phone_cli", "profiles", "export",
            "--profile-dir", profileDir, "--out", outZip)
        return start(args, onEnd)
    }

    /**
     * One run of a guest program.
     *
     * The caller hears about the end exactly once: [onEnd] is called with the exit code (the program's own
     * code; -1 when the run did not get that far - it failed, or it never started). The end is told in the
     * finally, so it is told on every path: a run that failed is told as a failure, not as a success.
     */
    private fun start(args: List<String>, onEnd: (Int) -> Unit, extra: Map<String, String> = emptyMap()): Thread {
        val t = Thread {
            var code = -1
            try {
                if (cancelled) return@Thread
                val p = guestLauncher.guest(args, extra = extra)
                proc = p
                if (cancelled) {
                    p.destroyForcibly()
                    return@Thread
                }
                p.inputStream.bufferedReader().forEachLine { onLine(it) }
                code = runCatching { p.waitFor() }.getOrDefault(-1)
                if (code != 0) onLine(exitLine(code))
                statusFile?.let { writeStatus(it, code) }
            } catch (e: Exception) {
                onLine("[RED] ${e.message}")
            } finally {
                proc = null
                onEnd(code)
            }
        }
        t.start()
        return t
    }

    /**
     * How the run ended: the exit code, or the signal that killed it (the system takes the memory when a port
     * grows too big; the JDK reports such a process as 128 + the signal).
     */
    private fun exitLine(code: Int): String {
        val sig = signal(code)
        return if (sig != 0) s(R.string.runner_killed, sig) else s(R.string.runner_exit_code, code)
    }

    /** One of the app's own strings: its id and the arguments it takes */
    private fun s(id: Int, vararg args: Any?): String = str(id, args)

    /** The signal that killed the process, 0 when it ended on its own */
    private fun signal(code: Int): Int = if (code in 129..255) code - 128 else 0

    /**
     * The run's end, in a file: the log bundle takes it, so a port the system killed says so (the porter itself
     * had no chance to write anything).
     */
    private fun writeStatus(file: File, code: Int) {
        try {
            file.parentFile?.mkdirs()
            val sig = signal(code)
            val what = if (sig != 0) "killed by signal $sig" else "exit code $code"
            file.writeText("port: $what\ntime: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
        } catch (e: Exception) {
        }
    }

    /** Stops the porter and the tools it started (they are the app's own processes, stopped one by one) */
    fun cancel() {
        cancelled = true
        try { proc?.destroyForcibly() } catch (e: Exception) {
        }
        proc = null
        val me = android.os.Process.myPid()
        for (d in File("/proc").listFiles() ?: return) {
            if (!d.name.all { it.isDigit() }) continue
            val pid = d.name.toLong()
            if (pid == me.toLong()) continue
            try {
                val cmd = File(d, "cmdline").readText()
                if (cmd.contains("python3.13") || cmd.contains("dotnet") || cmd.contains("ld-linux") ||
                    cmd.contains("clang") || cmd.contains("nx_extract")
                ) {
                    android.os.Process.killProcess(pid.toInt())
                }
            } catch (e: Exception) {
            }
        }
    }
}
