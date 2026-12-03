package com.nx.android.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A part of the environment, downloaded: whole and checked, resumed when the line drops,
 * and refused when it is not the part the manifest promises. The server is a small local
 * one that speaks HTTP (and Range, when the test says it does).
 */
class EnvDownloaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val servers = mutableListOf<TinyRangeServer>()

    private val payload = ByteArray(4096) { (it % 251).toByte() }
    private val payloadSha = sha256(payload)
    private val otherSha = sha256(ByteArray(4096) { (it % 253).toByte() })

    @After
    fun closeServers() {
        servers.forEach { it.close() }
        servers.clear()
    }

    /** A small server that speaks HTTP and, when asked, Range */
    private class TinyRangeServer(private val reply: (attempt: Int, range: String?) -> Reply) {

        /** One answer: the head (status line and headers, up to the blank line) and the body */
        class Reply(val head: String, val sent: ByteArray) {
            companion object {
                fun ok(body: ByteArray) =
                    Reply("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n", body)

                fun partial(start: Int, total: Int, body: ByteArray) =
                    Reply(
                        "HTTP/1.1 206 Partial Content\r\n" +
                            "Content-Range: bytes $start-${start + body.size - 1}/$total\r\n" +
                            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n",
                        body,
                    )

                fun cutShort(declared: Int, sent: ByteArray) =
                    Reply("HTTP/1.1 200 OK\r\nContent-Length: $declared\r\nConnection: close\r\n\r\n", sent)

                fun notFound() =
                    Reply("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n", ByteArray(0))

                fun redirect(location: String) =
                    Reply(
                        "HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                        ByteArray(0),
                    )
            }
        }

        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val attempts = AtomicInteger(0)
        private val ranges = mutableListOf<String>()

        /** How many times this server was asked */
        val count get() = attempts.get()

        /** The Range headers it was asked with (in order) */
        val rangesSeen: List<String> get() = ranges.toList()

        fun url() = "http://127.0.0.1:${socket.localPort}/environment-rootfs.pkg"

        fun close() = socket.close()

        init {
            Thread {
                while (true) {
                    val client = try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                    val n = attempts.incrementAndGet()
                    try {
                        client.use {
                            val request = readRequest(it.getInputStream())
                            val range = request.lines()
                                .firstOrNull { line -> line.startsWith("Range:", ignoreCase = true) }
                                ?.substringAfter(":")?.trim()
                            if (range != null) ranges.add(range)
                            val answer = reply(n, range)
                            val out = it.getOutputStream()
                            out.write(answer.head.toByteArray())
                            out.write(answer.sent)
                            out.flush()
                        }
                    } catch (e: IOException) {
                        // the client went away: this question has no sequel
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        /** The request head, up to the blank line */
        private fun readRequest(input: java.io.InputStream): String {
            val head = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) break
                head.write(b)
                if (head.size() >= 4 && head.toString("ISO-8859-1").endsWith("\r\n\r\n")) break
            }
            return head.toString("ISO-8859-1")
        }
    }

    private fun server(reply: (attempt: Int, range: String?) -> TinyRangeServer.Reply): TinyRangeServer =
        TinyRangeServer(reply).also { servers.add(it) }

    private fun dest() = File(folder.root, "env-parts/environment-rootfs.pkg")

    private fun download(
        url: String,
        dest: File,
        sha: String = payloadSha,
        size: Long = payload.size.toLong(),
        cancelled: () -> Boolean = { false },
    ) = EnvDownloader.downloadPart(url, dest, sha, size, { _, _ -> }, { _ -> }, cancelled)

    companion object {
        fun sha256(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }
    }

    @Test
    fun `a whole part lands in place and verifies`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        val progress = mutableListOf<Pair<Long, Long>>()
        val result = EnvDownloader.downloadPart(
            server.url(), dest, payloadSha, payload.size.toLong(),
            { done, total -> progress.add(done to total) }, { _ -> }, { false },
        )
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertFalse(File(dest.path + ".part").exists())
        assertEquals(1, server.count)
        assertEquals(payload.size.toLong() to payload.size.toLong(), progress.last())
    }

    @Test
    fun `a part that is already whole is not downloaded again`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest().also { it.parentFile.mkdirs(); it.writeBytes(payload) }
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertEquals(0, server.count)
    }

    @Test
    fun `a download that was cut short resumes from the bytes that arrived`() {
        val half = payload.size / 2
        val server = server { attempt, range ->
            if (attempt == 1) {
                TinyRangeServer.Reply.cutShort(payload.size, payload.copyOfRange(0, half))
            } else {
                val start = range?.substringAfter("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
                TinyRangeServer.Reply.partial(start, payload.size, payload.copyOfRange(start, payload.size))
            }
        }
        val dest = dest()
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertFalse(File(dest.path + ".part").exists())
        assertEquals(2, server.count)
        assertEquals(listOf("bytes=$half-"), server.rangesSeen)
    }

    @Test
    fun `a download that follows a redirect keeps the range when it resumes`() {
        val half = payload.size / 2
        val files = server { attempt, range ->
            if (attempt == 1) {
                TinyRangeServer.Reply.cutShort(payload.size, payload.copyOfRange(0, half))
            } else {
                val start = range?.substringAfter("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
                TinyRangeServer.Reply.partial(start, payload.size, payload.copyOfRange(start, payload.size))
            }
        }
        val redirector = server { _, _ -> TinyRangeServer.Reply.redirect(files.url()) }
        val dest = dest()
        val result = download(redirector.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertFalse(File(dest.path + ".part").exists())
        assertEquals(2, files.count)
        assertEquals(2, redirector.count)
        // the range reached the file host, not just the redirect: the resume asked for the rest
        assertEquals(listOf("bytes=$half-"), files.rangesSeen)
    }

    @Test
    fun `a server that ignores the range restarts the download from zero`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        File(dest.path + ".part").also { it.parentFile.mkdirs(); it.writeBytes(payload.copyOfRange(0, payload.size / 2)) }
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertEquals(1, server.count)
        // the client did ask for the rest; the server answered with the whole file instead
        assertEquals(listOf("bytes=${payload.size / 2}-"), server.rangesSeen)
    }

    @Test
    fun `a part file longer than the part starts from zero`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        File(dest.path + ".part").also { it.parentFile.mkdirs(); it.writeBytes(payload + ByteArray(100)) }
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertEquals(1, server.count)
    }

    @Test
    fun `a part that is cut short twice is a failure`() {
        val half = payload.size / 2
        val server = server { _, _ ->
            TinyRangeServer.Reply.cutShort(payload.size, payload.copyOfRange(0, half))
        }
        val dest = dest()
        val result = download(server.url(), dest)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("cut short") == true)
        assertFalse(dest.exists())
        // the half that arrived stays on disk: the next manual retry resumes from it
        assertArrayEquals(payload.copyOfRange(0, half), File(dest.path + ".part").readBytes())
        assertEquals(2, server.count)
    }

    @Test
    fun `a whole download with the wrong size is not the part`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        val result = download(server.url(), dest, size = (payload.size / 2).toLong())
        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message ?: ""
        assertTrue(message.contains("not the size this app expects"))
        assertTrue(message.contains("expected ${payload.size / 2} bytes"))
        assertTrue(message.contains("got ${payload.size}"))
        assertFalse(dest.exists())
        // nothing was downloaded: the server's own size said it is not the
        // part before the body was read, so there is no .part file to keep
        assertFalse(File(dest.path + ".part").exists())
        // not retried: downloading the same file again would fetch the same bytes
        assertEquals(1, server.count)
    }

    @Test
    fun `a resumed download whose declared rest is not the manifest's fails before downloading`() {
        val half = payload.size / 2
        val server = server { _, _ ->
            TinyRangeServer.Reply.partial(half, payload.size, payload.copyOfRange(half, half + half / 2))
        }
        val dest = dest()
        File(dest.path + ".part").also { it.parentFile.mkdirs(); it.writeBytes(payload.copyOfRange(0, half)) }
        val result = download(server.url(), dest)
        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()?.message ?: ""
        assertTrue(message.contains("not the size this app expects"))
        assertTrue(message.contains("expected ${payload.size} bytes"))
        assertTrue(message.contains("got ${half + half / 2}"))
        assertFalse(dest.exists())
        // the half that arrived stays: the failure is the release's, not the line's
        assertArrayEquals(payload.copyOfRange(0, half), File(dest.path + ".part").readBytes())
        assertEquals(1, server.count)
    }

    @Test
    fun `a part file from another manifest starts from zero`() {
        val half = payload.size / 2
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        File(dest.path + ".part").also { it.parentFile.mkdirs(); it.writeBytes(payload.copyOfRange(0, half)) }
        File(dest.path + ".part.sha256").also { it.parentFile.mkdirs(); it.writeText(otherSha) }
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        // the old bytes were not this part's: no range was asked for
        assertEquals(emptyList<String>(), server.rangesSeen)
        assertFalse(File(dest.path + ".part.sha256").exists())
    }

    @Test
    fun `a part file with its own sidecar resumes`() {
        val half = payload.size / 2
        val server = server { _, range ->
            val start = range?.substringAfter("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
            TinyRangeServer.Reply.partial(start, payload.size, payload.copyOfRange(start, payload.size))
        }
        val dest = dest()
        File(dest.path + ".part").also { it.parentFile.mkdirs(); it.writeBytes(payload.copyOfRange(0, half)) }
        File(dest.path + ".part.sha256").also { it.parentFile.mkdirs(); it.writeText(payloadSha) }
        val result = download(server.url(), dest)
        assertTrue(result.isSuccess)
        assertArrayEquals(payload, dest.readBytes())
        assertEquals(listOf("bytes=$half-"), server.rangesSeen)
        assertFalse(File(dest.path + ".part.sha256").exists())
    }

    @Test
    fun `a whole download with the wrong hash is not the part`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        val result = download(server.url(), dest, sha = otherSha)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("update the app") == true)
        assertFalse(dest.exists())
        assertFalse(File(dest.path + ".part").exists())
    }

    @Test
    fun `a missing part is a failure`() {
        val server = server { _, _ -> TinyRangeServer.Reply.notFound() }
        val dest = dest()
        val result = download(server.url(), dest)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("HTTP 404") == true)
        assertFalse(dest.exists())
    }

    @Test
    fun `a download the player called off is not tried again`() {
        val server = server { _, _ -> TinyRangeServer.Reply.ok(payload) }
        val dest = dest()
        val result = download(server.url(), dest, cancelled = { true })
        assertTrue(result.isFailure)
        assertEquals(1, server.count)
        assertFalse(dest.exists())
        // nothing arrived yet, but the part file stays: the next try resumes from it
        assertTrue(File(dest.path + ".part").exists())
    }
}
