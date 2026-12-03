package com.nx.android.domain.environment

import com.nx.android.domain.ProfileUpdate
import org.json.JSONArray
import org.json.JSONObject

/**
 * The environment in parts.
 *
 * The app used to carry the environment in one archive in its own assets (payload.pkg, ~178 MB
 * packed, ~553 MB unpacked, the APK 215 MB). The APK is now small: it carries only this
 * manifest (assets/environment.json, a few hundred bytes), and the environment travels as three
 * part archives, one per tree the environment is made of — the rootfs, the tool tree (the
 * porter, the compiler, the .NET runtime) and the assistant's engine. The first install
 * downloads the parts from the project's own releases, checks each one and unpacks it; an
 * update downloads only the parts that changed.
 *
 * The parts are release assets of Switch One (the same releases the update check already
 * reads): each part is fetched from `{base}/releases/latest/download/<name>`, the direct
 * download link GitHub documents for a release's latest asset — the same shape the
 * profile-update client already uses for profile-index.json, and no API call (an
 * unauthenticated API gives 60 requests per hour per address). A release carries at most
 * 1000 assets, each under 2 GiB, with no limit on the release's total size or bandwidth
 * (GitHub's own docs on releases); the three parts together are under 200 MB packed, so
 * they fit with room to spare.
 *
 * What the manifest promises, and what the app checks:
 * - The manifest's stamp is the environment's version, one token for the whole environment
 *   (the build script makes it from the parts' hashes, so any change to any part changes
 *   it). The app compares it with the stamp the phone's environment was built with, the
 *   way it compared the old payload-stamp — it never recomputes the stamp itself.
 * - Each part carries its SHA-256 and its size: a part that arrives is checked against
 *   both before it is unpacked (EnvDownloader, in data/). A part whose bytes are not the
 *   ones the manifest promises is not unpacked.
 * - The total unpacked size is what the space check uses before anything is downloaded.
 *
 * The part names are stable across releases (environment-rootfs.pkg and so on): the SHA-256
 * is the guard, so a release whose parts are newer than this app's manifest fails the check
 * instead of unpacking the wrong environment — the player is told to update the app.
 *
 * Free of Android, so the tests run on the JVM. The JSON shape mirrors [ProfileIndexJson]:
 * strict about what it accepts, silent about what it does not understand.
 */
object EnvParts {

    /** The manifest the app carries (assets/environment.json) */
    const val MANIFEST_ASSET = "environment.json"

    /** The manifest's schema: a manifest of another schema is not this manifest */
    const val SCHEMA = "nx2a.phone-env.v1"

    /** The rootfs: the Debian userland the porter runs in */
    const val PART_ROOTFS = "rootfs"

    /** The tool tree: the porter, the compiler, the .NET runtime, the Python modules */
    const val PART_TOOL = "tool"

    /** The assistant's engine */
    const val PART_AGENT = "agent"

    /** The parts, in the order they are downloaded and unpacked */
    val PARTS = listOf(PART_ROOTFS, PART_TOOL, PART_AGENT)

    /** The release asset a part travels as (a stable name: the SHA-256 is the guard) */
    fun assetName(root: String): String = "environment-$root.pkg"

    /**
     * Where a part is fetched from: the direct-download link of the release's latest asset.
     * [baseUrl] is the releases' own page ([UpdateVersion.UPDATE_REPO_URL]): the app only
     * ever downloads the environment from its own releases.
     */
    fun assetUrl(baseUrl: String, root: String): String =
        "${baseUrl.trimEnd('/')}/releases/latest/download/${assetName(root)}"
}

/** One part of the environment: which tree it is, and what it has to be */
data class EnvPart(
    /** Which tree the part holds: rootfs, tool or agent */
    val root: String,
    /** The release asset's name (environment-<root>.pkg) */
    val name: String,
    /** The part's SHA-256, in lowercase, 64 hex */
    val sha256: String,
    /** The part's size packed, in bytes */
    val sizeBytes: Long,
    /** The part's size unpacked, in bytes */
    val unpackedBytes: Long,
)

/** The environment's manifest: its version, its parts, and how much room it needs */
data class EnvManifest(
    /** The environment's version: one token for the whole environment */
    val stamp: String,
    /** The app version the environment was packed for (informational: the stamp decides) */
    val appVersion: String,
    /** The parts, one per tree */
    val parts: List<EnvPart> = emptyList(),
    /** The parts' size packed, in bytes */
    val totalPackedBytes: Long = 0L,
    /** The parts' size unpacked, in bytes (what the space check uses) */
    val totalUnpackedBytes: Long = 0L,
) {
    /** A part by its tree, or null */
    fun part(root: String): EnvPart? = parts.firstOrNull { it.root == root }
}

object EnvManifestJson {

    fun encode(manifest: EnvManifest): String {
        val parts = JSONArray()
        for (part in manifest.parts) {
            parts.put(JSONObject().apply {
                put("root", part.root)
                put("name", part.name)
                put("sha256", part.sha256)
                put("sizeBytes", part.sizeBytes)
                put("unpackedBytes", part.unpackedBytes)
            })
        }
        return JSONObject().apply {
            put("schema", EnvParts.SCHEMA)
            put("stamp", manifest.stamp)
            put("appVersion", manifest.appVersion)
            put("totalPackedBytes", manifest.totalPackedBytes)
            put("totalUnpackedBytes", manifest.totalUnpackedBytes)
            put("parts", parts)
        }.toString()
    }

    /** A manifest decoded, or null when the JSON is not an environment manifest */
    fun decode(jsonString: String): EnvManifest? {
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        if (root.optString("schema") != EnvParts.SCHEMA) return null
        val stamp = root.optString("stamp").trim().lowercase()
        if (!ProfileUpdate.isSha256Hex(stamp)) return null
        val array = root.optJSONArray("parts") ?: return null
        val parts = ArrayList<EnvPart>()
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
            val part = decodeOne(item) ?: continue
            if (!seen.add(part.root)) continue
            parts += part
        }
        if (parts.isEmpty()) return null
        // one part per tree, and no tree missing: a manifest with only two parts is not whole
        if (parts.map { it.root }.toSet() != EnvParts.PARTS.toSet()) return null
        // the totals are the parts' sums: a manifest whose totals say
        // otherwise is not this manifest (the totals are not trusted, the
        // parts are). A manifest without totals decodes with the sums.
        val totalPackedBytes = root.optLong("totalPackedBytes", parts.sumOf { it.sizeBytes })
        val totalUnpackedBytes = root.optLong("totalUnpackedBytes", parts.sumOf { it.unpackedBytes })
        if (totalPackedBytes != parts.sumOf { it.sizeBytes } ||
            totalUnpackedBytes != parts.sumOf { it.unpackedBytes }
        ) return null
        return EnvManifest(
            stamp = stamp,
            appVersion = root.optString("appVersion"),
            parts = EnvParts.PARTS.mapNotNull { wanted -> parts.firstOrNull { it.root == wanted } },
            totalPackedBytes = totalPackedBytes,
            totalUnpackedBytes = totalUnpackedBytes,
        )
    }

    /** One part decoded, or null: only known trees, safe names, a real SHA-256, real sizes */
    private fun decodeOne(o: JSONObject): EnvPart? {
        val root = o.optString("root").trim()
        if (root !in EnvParts.PARTS) return null
        val name = o.optString("name").trim()
        if (name.isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) return null
        if (name != EnvParts.assetName(root)) return null
        val sha256 = o.optString("sha256").trim().lowercase()
        if (!ProfileUpdate.isSha256Hex(sha256)) return null
        val sizeBytes = o.optLong("sizeBytes", -1L)
        val unpackedBytes = o.optLong("unpackedBytes", -1L)
        if (sizeBytes <= 0L || unpackedBytes <= 0L) return null
        return EnvPart(root, name, sha256, sizeBytes, unpackedBytes)
    }
}

object EnvPartStamps {

    /**
     * The parts that have to be fetched and unpacked: the ones whose installed stamp is not
     * the manifest's hash for that part.
     *
     * @param installed the stamp each tree on the phone was built with (by tree; missing when
     *   the tree was never built from a part)
     */
    fun staleParts(manifest: EnvManifest, installed: Map<String, String>): List<EnvPart> =
        manifest.parts.filter { (installed[it.root] ?: "") != it.sha256 }
}
