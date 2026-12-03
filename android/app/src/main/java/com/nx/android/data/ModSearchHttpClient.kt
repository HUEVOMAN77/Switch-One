package com.nx.android.data

import com.nx.android.domain.ModContentKind
import com.nx.android.domain.ModSearch
import com.nx.android.domain.ModSearchClient
import com.nx.android.domain.ModSearchResult
import com.nx.android.domain.ModSourceId
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * What one HTTP call answered: the status (0 = the call never reached
 * a server) and the body when the answer was 200 (null otherwise, or
 * when the body passed the cap).
 */
data class HttpAnswer(val status: Int, val body: String?)

/**
 * The plain HTTP behind the mod search (no Android: the tests run on
 * the JVM). Timeouts, user agent and chunked reading follow
 * [UpdateChecker] and [ProfilesDownloader]; nothing here reads more
 * than its cap, and a download that is cut short or passes the cap
 * leaves no partial file behind.
 */
internal object ModSearchHttp {

    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 15_000
    const val DOWNLOAD_READ_TIMEOUT_MS = 60_000

    /** The app's own user agent on the network, like UpdateChecker. */
    const val USER_AGENT = "nx2arm"

    fun postJson(url: String, body: String, maxBytes: Int): HttpAnswer {
        val connection = open(url) ?: return HttpAnswer(0, null)
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/json")
        // Nexus asks API clients to name themselves; the version is not
        // known here (pure JVM, no BuildConfig), so only the name goes.
        connection.setRequestProperty("Application-Name", "Switch One")
        runCatching {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }.onFailure {
            connection.disconnect()
            return HttpAnswer(0, null)
        }
        return readAnswer(connection, maxBytes)
    }

    private fun open(url: String): HttpURLConnection? {
        return runCatching {
            (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }
        }.getOrNull()
    }

    private fun readAnswer(connection: HttpURLConnection, maxBytes: Int): HttpAnswer {
        return try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) return HttpAnswer(status, null)
            val bytes = readCapped(connection, maxBytes) ?: return HttpAnswer(status, null)
            HttpAnswer(status, bytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            HttpAnswer(0, null)
        } finally {
            connection.disconnect()
        }
    }

    /** The body, capped (null when it passed the cap: a body that big is not an answer we read). */
    private fun readCapped(connection: HttpURLConnection, maxBytes: Int): ByteArray? {
        return try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    if (out.size() > maxBytes) return null
                }
            }
            out.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Downloads a file to [dest] (a temp file the caller owns), capped
     * at [maxBytes]: false when it fails, is cut short or passes the
     * cap. A failed download deletes the partial file, never leaves it
     * behind.
     */
    fun download(url: String, dest: File, maxBytes: Long): Boolean {
        val connection = runCatching {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
            }
        }.getOrNull() ?: return false
        var ok = false
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            val declared = connection.contentLengthLong
            if (declared > maxBytes) return false
            var written = 0L
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                dest.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        written += read
                        if (written > maxBytes) return false
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (declared >= 0L && written != declared) return false
            ok = true
            return true
        } catch (e: Exception) {
            return false
        } finally {
            connection.disconnect()
            if (!ok) runCatching { dest.delete() }
        }
    }
}

/**
 * The mod search network client (Fase 7b of "Fases 1 a 10", Parte B):
 * one client per allowed source, over the contract in
 * [ModSearchClient]. Only Nexus Mods is connected: its GraphQL v2
 * search is public (no personal key, verified 2026-12-03 against the
 * public nexusmods-mcp-server client and the Nexus API docs). The
 * other three stay "not connected" (their searches are not publicly
 * documented: see each method), returning nothing, honestly, instead
 * of a made-up URL.
 *
 * What a Nexus result carries and what it does not (the limits are in
 * the result, not hidden): the search gives name, author, version,
 * summary, downloads, endorsements and dates, but no file list, no
 * SHA-256 (Nexus publishes MD5 through its v1 API, not SHA-256) and
 * no direct download link. So a Nexus result can be found and shown,
 * but the automatic install flow cannot take it yet: the safety check
 * demands a published SHA-256. Downloading it from its page and
 * installing it from a file needs the same hash. A later step could
 * verify the MD5 Nexus does publish, or fetch the file list through
 * the v1 API (that one does ask for the player's personal key, which
 * he types in his own account, never in the code).
 *
 * The transport ([httpPostJson], [httpDownload]) is injectable so the
 * tests can answer without a network.
 */
class ModSearchHttpClient(
    private val httpPostJson: (String, String, Int) -> HttpAnswer =
        { url, body, cap -> ModSearchHttp.postJson(url, body, cap) },
    private val httpDownload: (String, File, Long) -> Boolean =
        { url, dest, cap -> ModSearchHttp.download(url, dest, cap) },
) : ModSearchClient {

    override fun search(
        source: ModSourceId,
        titleId: String,
        gameName: String,
        gameVersion: String,
    ): List<ModSearchResult> {
        if (gameName.isBlank()) return emptyList()
        return when (source) {
            ModSourceId.NEXUS_MODS -> searchNexus(titleId, gameName)
            ModSourceId.GAMEBANANA -> searchGameBanana(titleId, gameName)
            ModSourceId.EL_OTRO_LADO -> searchElOtroLado(titleId, gameName)
            ModSourceId.DONUT_TEAM -> searchDonutTeam(titleId, gameName)
        }
    }

    override fun downloadToTemp(url: String): File? {
        val temp = runCatching { File.createTempFile("modsearch-", ".zip") }.getOrNull() ?: return null
        return if (httpDownload(url, temp, MAX_DOWNLOAD_BYTES)) temp
        else {
            runCatching { temp.delete() }
            null
        }
    }

    /**
     * Nexus Mods by GraphQL v2 (POST `https://api.nexusmods.com/v2/graphql`,
     * no key for searching). The query and its variables are the ones
     * the public nexusmods-mcp-server client uses (verified 2026-12-03
     * in `src/tools/graphql-api.ts`): search by name with a WILDCARD,
     * no adult content, sorted by relevance, 10 results. The mod page
     * URL (`https://www.nexusmods.com/<domain>/mods/<id>`) is the
     * site's own shape, verified the same day against the Nexus forums
     * and the nexmod client docs.
     */
    private fun searchNexus(titleId: String, gameName: String): List<ModSearchResult> {
        val query = "query(\$f:ModsFilter,\$s:[ModsSort!],\$c:Int,\$o:Int)" +
            "{ mods(filter:\$f, sort:\$s, count:\$c, offset:\$o)" +
            "{ totalCount nodes{ modId uid name version author summary downloads endorsements " +
            "createdAt updatedAt uploader{ name memberId } game{ domainName } } } }"
        val variables = JSONObject().apply {
            put("f", JSONObject().apply {
                put("name", JSONArray().apply {
                    put(JSONObject().apply { put("value", gameName); put("op", "WILDCARD") })
                })
                put("adultContent", JSONArray().apply {
                    put(JSONObject().apply { put("value", false); put("op", "EQUALS") })
                })
            })
            put("s", JSONArray().apply {
                put(JSONObject().apply {
                    put("relevance", JSONObject().apply { put("direction", "DESC") })
                })
            })
            put("c", SEARCH_COUNT)
            put("o", 0)
        }
        val body = JSONObject().apply {
            put("query", query)
            put("variables", variables)
        }.toString()
        val answer = runCatching {
            httpPostJson(NEXUS_GRAPHQL_URL, body, SEARCH_RESPONSE_MAX_BYTES)
        }.getOrNull() ?: return emptyList()
        return parseNexus(answer.body, titleId)
    }

    private fun parseNexus(text: String?, titleId: String): List<ModSearchResult> {
        if (text.isNullOrEmpty()) return emptyList()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val nodes = root.optJSONObject("data")?.optJSONObject("mods")?.optJSONArray("nodes")
            ?: return emptyList()
        val results = ArrayList<ModSearchResult>()
        for (i in 0 until nodes.length()) {
            val node = runCatching { nodes.getJSONObject(i) }.getOrNull() ?: continue
            val modId = node.optLong("modId", 0L)
            val name = node.optString("name").trim()
            if (modId <= 0L || name.isEmpty()) continue
            val domain = node.optJSONObject("game")?.optString("domainName").orEmpty().trim()
            val originUrl = if (domain.isNotEmpty()) "$NEXUS_SITE_URL/$domain/mods/$modId"
            else NEXUS_SITE_URL
            val author = node.optString("author").trim()
                .ifEmpty { node.optJSONObject("uploader")?.optString("name").orEmpty() }
            results += ModSearchResult(
                id = "NEXUS_MODS:$modId",
                source = ModSourceId.NEXUS_MODS,
                name = name,
                author = author,
                license = "",
                titleId = ModSearch.normalizeTitleId(titleId),
                targetVersion = "",
                region = "",
                language = "",
                kind = ModContentKind.MOD,
                sizeBytes = 0L,
                updatedAt = parseNexusDate(node.optString("updatedAt")),
                sha256 = "",
                originUrl = originUrl,
                downloadUrl = "",
                instructions = "",
                limitations = NAME_MATCH_LIMITATION,
            )
        }
        return results
    }

    /** A Nexus date (ISO-8601): epoch millis, 0 when it cannot be read. */
    private fun parseNexusDate(text: String): Long {
        if (text.isBlank()) return 0L
        runCatching { java.time.Instant.parse(text.trim()) }
            .onSuccess { return it.toEpochMilli() }
        return runCatching {
            java.time.LocalDateTime.parse(text.trim())
                .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        }.getOrDefault(0L)
    }

    /**
     * GameBanana: NOT connected. The public API is real (GET
     * `https://gamebanana.com/apiv10/Mod/Index` with its filters and
     * GET `https://gamebanana.com/apiv10/Mod/{id}?_csvProperties=_aFiles`,
     * verified 2026-12-03 against the public API gist and the
     * gamebanana-mod-manager client), but no text-search parameter and
     * no game filter is publicly documented, so the client cannot
     * search by game name. Returning nothing, honestly, until a
     * documented search exists. ([gameName] and [titleId] are kept so
     * the day it connects, this method only fills in.)
     */
    private fun searchGameBanana(titleId: String, gameName: String): List<ModSearchResult> = emptyList()

    /**
     * ElOtroLado: NOT connected. The forum has no public API and no
     * search URL format was found in the public searches of
     * 2026-12-03 (its threads live at
     * `https://www.elotrolado.net/hilo_<slug>_<id>`, custom software,
     * not a standard forum). Returning nothing, honestly, until a
     * documented search exists.
     */
    private fun searchElOtroLado(titleId: String, gameName: String): List<ModSearchResult> = emptyList()

    /**
     * Donut Team: NOT connected. The forum has no public API and no
     * search URL format was found in the public searches of
     * 2026-12-03 (its topics live at
     * `https://forum.donutteam.com/topic/<id>`, custom software).
     * Returning nothing, honestly, until a documented search exists.
     */
    private fun searchDonutTeam(titleId: String, gameName: String): List<ModSearchResult> = emptyList()

    companion object {
        /** The Nexus GraphQL v2 endpoint (search needs no key). */
        const val NEXUS_GRAPHQL_URL = "https://api.nexusmods.com/v2/graphql"

        /** The Nexus site, for the mod page URL. */
        const val NEXUS_SITE_URL = "https://www.nexusmods.com"

        /** How many results one search asks for. */
        const val SEARCH_COUNT = 10

        /** A search answer is small JSON: 1 MiB is already generous. */
        const val SEARCH_RESPONSE_MAX_BYTES = 1024 * 1024

        /**
         * The biggest file an automatic download takes: 512 MiB, the
         * same as one file inside a mod ([ModImport] refuses bigger
         * files). A bigger archive is downloaded by hand from its
         * page.
         */
        const val MAX_DOWNLOAD_BYTES = 512L * 1024L * 1024L

        /**
         * The caveat every Nexus result carries: found by name, not
         * by Title ID, with no hash and no direct download. English
         * only: this client is pure JVM and has no access to the app's
         * locale (a later step can move it to the string resources).
         */
        const val NAME_MATCH_LIMITATION =
            "Found by game name (Nexus does not index by Title ID): confirm it is for this game. " +
                "No published SHA-256, no direct download."
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ModSearchClientModule {

    @Provides
    @Singleton
    fun provideModSearchClient(): ModSearchClient = ModSearchHttpClient()
}
