package com.nx.android.data

import com.nx.android.domain.ProfileUpdate
import com.nx.android.domain.environment.EnvPhase
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * One part of the environment, fetched over the network.
 *
 * The download lands in a .part file and is only put in place when it is whole and it is the
 * part the manifest promises: what makes it whole is its length (the manifest says how many
 * bytes it sends, and a download that came up short was cut off), and what makes it the
 * promised one is its SHA-256 ([ProfileUpdate.sha256Hex], the same check the profile
 * updates use for their files). A part that fails either check never reaches the unpacker.
 *
 * A download that stops halfway is resumed, not restarted: the .part file keeps the bytes
 * that arrived, and the next attempt asks for the rest with `Range: bytes=<have>-`. A
 * server that answers 206 sends the rest; a server that ignores the range answers 200 with
 * the whole file, and the download starts from zero (the .part file is cut). Either way the
 * length and the hash at the end say whether the part is whole — the resume is an
 * optimisation, never a matter of trust.
 *
 * The redirect is followed by hand, not by the connection: the release URL answers 302
 * to the file host, and a `Range` header set before the redirect does not reach it, so a
 * resumed download would restart from zero instead. Each request here sets its own
 * `Range` on the final URL.
 *
 * A failed attempt keeps the .part file: the next attempt — the retry inside this call,
 * or the player's next "try again" — resumes from the bytes that arrived. Only a whole
 * download whose hash is not the manifest's deletes it, because those bytes are not the
 * part at all.
 *
 * A transfer that ends early and a transfer that finishes with the wrong length are
 * two different failures, and they say so: the first is "the download was cut short"
 * (the connection died; it is retried once), the second names the numbers — what the
 * manifest expects against what arrived — because that means the environment in the
 * release is from another build than this app, and downloading it again would fetch
 * the same bytes. The server's own size (Content-Length, when it says one) is checked
 * before the body is read, so a part from another build fails at once instead of after
 * downloading the whole wrong file; a server that does not say falls through to the
 * check after the download.
 *
 * A .part file carries a sidecar with the hash it belongs to: when the manifest changed
 * under it, the resume starts from zero instead of gluing the new bytes onto the old
 * ones. A .part with no sidecar is from before this was recorded: it resumes as it did.
 *
 * The digest is checked here, unlike the profiles package ([ProfilesDownloader], which
 * does not check one): the environment is programs the phone runs, and a part that is not
 * the one this build made is not a usable one. A part that is whole but whose hash is not
 * the manifest's means the release's environment is newer than this app's manifest — the
 * player is told to update the app, not to try the download again.
 *
 * No Android in it: the tests run on the JVM, against a small local server.
 */
object EnvDownloader {

    /** Why a download did not finish: the connection was cut before the server had sent everything */
    private const val CUT_SHORT = "the download was cut short"

    /** A download that finished with the wrong length: the numbers say which part it is not */
    private fun sizeMismatch(expected: Long, got: Long) = IOException(
        "the downloaded part is not the size this app expects " +
            "(expected $expected bytes, got $got): " +
            "the environment in the release does not match this app"
    )

    /**
     * Why a whole download is still not the part: its bytes are not the ones the manifest
     * promises. The release's environment is newer than this app's manifest (or the bytes
     * were changed on the way): downloading again would fetch the same bytes.
     */
    private const val HASH_MISMATCH =
        "the download does not match the environment this app expects " +
            "(SHA-256 mismatch): update the app to the newest release and try again"

    /** The user agent, like the update check and the profile updates */
    private const val USER_AGENT = "nx2arm"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    /** How many redirects are followed before giving up */
    private const val MAX_REDIRECT_HOPS = 5

    /** The redirect codes: 301, 302, 303, 307, 308 */
    private fun isRedirect(code: Int) =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 || code == 308

    /**
     * Downloads a part into [dest].
     *
     * A part that is already on disk, whole and with the right hash, is not downloaded
     * again: an interrupted rebuild (or a retry after a failure) picks up where it left
     * off. A download that was cut short is tried once more, resuming from the bytes that
     * arrived; the second attempt is the last one. When even that fails, the .part file
     * stays on disk, so the next manual retry resumes from the bytes that arrived
     * instead of starting from zero.
     *
     * @param expectedSha256 the part's SHA-256 from the manifest (lowercase, 64 hex)
     * @param expectedSizeBytes the part's size packed, in bytes
     * @param onProgress how far along this part is (downloaded bytes, total bytes)
     * @param onPhase what the download is doing (downloading, then checking)
     * @param cancelled whether the download was called off; it stops at the next chunk
     */
    fun downloadPart(
        url: String,
        dest: File,
        expectedSha256: String,
        expectedSizeBytes: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onPhase: (EnvPhase) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): Result<File> {
        val tmp = File(dest.path + ".part")
        // which part the bytes on disk belong to: a .part file from another
        // manifest (the app was updated, the part changed) would resume by
        // gluing the new bytes onto the old ones — a download wasted on bytes
        // the hash then refuses. A .part with no sidecar is from before this
        // was recorded: it resumes as it did (one mixed download at most).
        val sidecar = File(tmp.path + ".sha256")
        return runCatching {
            tmp.parentFile?.mkdirs()
            // the whole part is already there: the hash says so, no download
            if (dest.isFile && dest.length() == expectedSizeBytes &&
                ProfileUpdate.sha256Hex(dest) == expectedSha256
            ) {
                sidecar.delete()
                onProgress(expectedSizeBytes, expectedSizeBytes)
                return@runCatching dest
            }
            if (sidecar.isFile && sidecar.readText().trim() != expectedSha256) {
                tmp.delete()
                sidecar.delete()
            }
            runCatching { sidecar.writeText(expectedSha256) }
            onPhase(EnvPhase.DOWNLOAD)
            var attempt = 0
            while (true) {
                try {
                    fetch(url, tmp, expectedSizeBytes, onProgress, cancelled)
                    break
                } catch (e: IOException) {
                    if (e.message != CUT_SHORT || attempt > 0 || cancelled()) throw e
                    attempt++
                }
            }
            onPhase(EnvPhase.VERIFY)
            if (tmp.length() != expectedSizeBytes) {
                // the transfer finished, but the file is not the part the manifest
                // promises: the environment in the release is from another build
                // than this app. Downloading again would fetch the same bytes, so
                // this is not retried (the retry only covers a cut-short transfer).
                throw sizeMismatch(expectedSizeBytes, tmp.length())
            }
            if (ProfileUpdate.sha256Hex(tmp) != expectedSha256) {
                tmp.delete()
                sidecar.delete()
                dest.delete()
                throw IOException(HASH_MISMATCH)
            }
            if (dest.exists() && !dest.delete()) throw IOException("the old part could not be replaced")
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            sidecar.delete()
            dest
        }
    }

    /**
     * One transfer: the bytes land in [tmp], resuming from the bytes that are already there.
     *
     * The release URL redirects to the file host, and the redirect is followed here by
     * hand, so the `Range` header is set on the final URL: letting the connection follow
     * it would drop the range and restart a resumed download from zero.
     *
     * A stream that ends before the expected length is reached is a download that was cut
     * short — the connection ending quietly looks like the end of the file, so the count
     * is what tells the two apart.
     */
    private fun fetch(
        url: String,
        tmp: File,
        expectedSizeBytes: Long,
        onProgress: (Long, Long) -> Unit,
        cancelled: () -> Boolean,
    ) {
        var have = if (tmp.isFile) tmp.length() else 0L
        // a .part file that is already whole (or longer than the part) is not resumed: the
        // check after the fetch decides what it is
        if (have >= expectedSizeBytes) have = 0L
        // the range was refused once: the second attempt asks for the whole file, and a
        // second refusal is a failure, not another attempt
        var rangeRefused = false
        // the release URL redirects to the file host: the redirect is followed by hand
        // so the Range header is set on the final URL, not lost on the way there
        var targetUrl = url
        var hops = 0
        while (true) {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                val code = conn.responseCode
                if (isRedirect(code)) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IOException("HTTP $code")
                    if (++hops > MAX_REDIRECT_HOPS) throw IOException("too many redirects")
                    val next = URL(URL(targetUrl), location)
                    // the file host is http(s): a redirect anywhere else is not
                    // a download (and opening it would not be an HTTP connection)
                    if (next.protocol != "http" && next.protocol != "https") {
                        throw IOException("the release redirected to ${next.protocol}")
                    }
                    targetUrl = next.toString()
                    continue
                }
                // Android's HttpURLConnection does not expose a named constant for HTTP 416.
                if (code == 416) {
                    if (rangeRefused) throw IOException(CUT_SHORT)
                    tmp.delete()
                    have = 0L
                    rangeRefused = true
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("HTTP $code")
                }
                if (code == HttpURLConnection.HTTP_OK && have > 0) {
                    // the server ignored the range: the whole file comes, so the bytes that
                    // arrived before are cut and the download starts from zero
                    tmp.delete()
                    have = 0L
                }
                // the server says how much it sends: a size that is not the
                // part's is not the part, and failing here saves downloading
                // a whole wrong file first (a part from another build is up
                // to 167 MB). A server that does not say (chunked, -1) falls
                // through to the check after the download.
                val declared = conn.contentLengthLong
                if (declared >= 0) {
                    val total = if (code == HttpURLConnection.HTTP_PARTIAL) have + declared else declared
                    if (total != expectedSizeBytes) throw sizeMismatch(expectedSizeBytes, total)
                }
                var done = have
                onProgress(done, expectedSizeBytes)
                try {
                    conn.inputStream.use { input ->
                        // append when resuming (the bytes that arrived stay), write from zero
                        // when starting over: outputStream() alone would cut the file, so the
                        // append flag is what keeps a resumed download whole
                        FileOutputStream(tmp, have > 0).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled()) throw IOException("cancelled")
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                onProgress(done, expectedSizeBytes)
                            }
                        }
                    }
                } catch (e: IOException) {
                    // The transfer died in the middle (a reset, a closed socket): fewer bytes
                    // came than the part promises, which is a cut-short download.
                    if (cancelled()) throw e
                    throw IOException(CUT_SHORT, e)
                }
                if (done < expectedSizeBytes) throw IOException(CUT_SHORT)
                return
            } finally {
                conn.disconnect()
            }
        }
    }
}
