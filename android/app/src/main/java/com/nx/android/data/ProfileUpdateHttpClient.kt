package com.nx.android.data

import com.nx.android.domain.ProfileIndex
import com.nx.android.domain.ProfileIndexJson
import com.nx.android.domain.ProfileSource
import com.nx.android.domain.ProfileUpdate
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Singleton

/**
 * The plain HTTP behind the profile update check (no Android: the
 * tests run on the JVM). Timeouts, user agent and chunked reading
 * follow [UpdateChecker]; nothing here reads more than its cap.
 */
internal object ProfileUpdateHttp {

    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 15_000

    /** The app's own user agent on the network, like UpdateChecker. */
    const val USER_AGENT = "nx2arm"

    fun get(url: String, maxBytes: Int): HttpAnswer {
        val connection = runCatching {
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
        }.getOrNull() ?: return HttpAnswer(0, null)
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
}

/**
 * The profile-update network client (Fase 7b of "Fases 1 a 10", Parte
 * A): downloads the index JSON from the allowed sources and its files,
 * all verified before anything is applied (the verification itself
 * lives in [ProfileUpdate] and the repository: this client only
 * fetches, and only returns what verified).
 *
 * Where the index lives: the release asset `profile-index.json` on
 * the latest release of each allowed source
 * (`{baseUrl}/releases/latest/download/profile-index.json`, the
 * direct-download link GitHub documents for a release's latest
 * asset), and each file the same way by its name. The release has to
 * carry that asset: a release without it answers 404, which reads as
 * "reached, nothing published" (not as a failure). Only the latest
 * non-prerelease, non-draft release answers `releases/latest` — the
 * same assumption [UpdateChecker] already makes for the update check,
 * so the index rides the same release the app offers as an update.
 *
 * What each answer means ([Fetch]): nothing answered at all
 * (`reached = false`) is "not connected"; a source answered but
 * carries no index (404) is "up to date" (nothing newer published);
 * an index that does not decode or verify, or a file that does not
 * verify, is `indexBroken` (the state says the check failed, nothing
 * is applied). The first source that yields a verified index wins;
 * the rest are not asked.
 *
 * The transport ([httpGet]) is injectable so the tests can answer
 * without a network.
 */
class ProfileUpdateHttpClient(
    private val httpGet: (String, Int) -> HttpAnswer =
        { url, cap -> ProfileUpdateHttp.get(url, cap) },
) {

    /** What one check of the sources found. */
    data class Fetch(
        /** At least one allowed source answered HTTP (even with a 404). */
        val reached: Boolean,
        /** The verified index, or null (nothing published, or broken). */
        val index: ProfileIndex?,
        /** The index JSON as downloaded (for the repository to apply). */
        val indexJson: String,
        /** The verified files (name to text). */
        val files: Map<String, String>,
        /** A source answered with an index that did not decode or verify. */
        val indexBroken: Boolean,
    )

    fun fetchLatest(sources: List<ProfileSource>): Fetch {
        var reached = false
        var indexBroken = false
        for (source in sources) {
            if (!ProfileUpdate.isHttpsOrigin(source.baseUrl)) continue
            val base = source.baseUrl.trimEnd('/')
            val indexUrl = "$base/releases/latest/download/$PROFILE_INDEX_FILE"
            val answer = runCatching { httpGet(indexUrl, INDEX_MAX_BYTES) }.getOrNull() ?: continue
            if (answer.status == 0) continue
            reached = true
            if (answer.status != HttpURLConnection.HTTP_OK || answer.body.isNullOrEmpty()) continue
            val index = ProfileIndexJson.decode(answer.body)
            if (index == null || !ProfileUpdate.verifyIndex(index)) {
                indexBroken = true
                continue
            }
            val files = HashMap<String, String>()
            var filesOk = true
            for (expected in index.files) {
                val fileAnswer = runCatching {
                    httpGet("$base/releases/latest/download/${expected.name}",
                        ProfileUpdate.MAX_FILE_BYTES.toInt())
                }.getOrNull()
                val text = fileAnswer?.body
                    ?.takeIf { fileAnswer.status == HttpURLConnection.HTTP_OK }
                if (text == null) {
                    filesOk = false
                    break
                }
                val bytes = text.toByteArray(Charsets.UTF_8)
                if (!ProfileUpdate.verifyFile(bytes, expected)) {
                    filesOk = false
                    break
                }
                files[expected.name] = text
            }
            if (!filesOk) {
                indexBroken = true
                continue
            }
            return Fetch(
                reached = true,
                index = index,
                indexJson = answer.body,
                files = files,
                indexBroken = false,
            )
        }
        return Fetch(
            reached = reached,
            index = null,
            indexJson = "",
            files = emptyMap(),
            indexBroken = indexBroken,
        )
    }

    companion object {
        /**
         * The index asset a release carries: the release pipeline has
         * to upload the index under exactly this name.
         */
        const val PROFILE_INDEX_FILE = "profile-index.json"

        /** An index is small JSON: 512 KiB is already generous. */
        const val INDEX_MAX_BYTES = 512 * 1024

        /** A client that never reaches a source (pruebas y valor por defecto del ViewModel). */
        fun noop(): ProfileUpdateHttpClient =
            ProfileUpdateHttpClient(httpGet = { _, _ -> HttpAnswer(0, null) })
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ProfileUpdateClientModule {

    @Provides
    @Singleton
    fun provideProfileUpdateClient(): ProfileUpdateHttpClient = ProfileUpdateHttpClient()
}
