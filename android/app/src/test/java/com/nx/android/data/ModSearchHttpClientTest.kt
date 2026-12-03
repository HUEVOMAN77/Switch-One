package com.nx.android.data

import com.nx.android.domain.ModSourceId
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * El cliente de red de la búsqueda de mods (Fase 7b): el parseo de
 * la GraphQL de Nexus, las fuentes no conectadas y la descarga con su
 * tope. Sin red de verdad: el transporte es un lambda y la descarga
 * corre contra un servidor local mínimo.
 */
class ModSearchHttpClientTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val servers = mutableListOf<OneShotServer>()

    private val payload = ByteArray(4096) { (it % 251).toByte() }

    @After
    fun closeServers() {
        servers.forEach { it.close() }
        servers.clear()
    }

    /** Un servidor que contesta una sola respuesta HTTP y la repite. */
    private class OneShotServer(
        private val status: Int,
        private val sent: ByteArray,
        private val declared: Int = sent.size,
    ) {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))

        fun url() = "http://127.0.0.1:${socket.localPort}/mod.zip"

        fun close() = socket.close()

        init {
            Thread {
                while (true) {
                    val client = try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                    try {
                        client.use {
                            readRequest(it.getInputStream())
                            val out = it.getOutputStream()
                            out.write("HTTP/1.1 $status OK\r\nContent-Length: $declared\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(sent)
                            out.flush()
                        }
                    } catch (e: IOException) {
                        // El cliente se fue: esta respuesta no tiene más.
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        private fun readRequest(input: java.io.InputStream) {
            val head = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) break
                head.write(b)
                if (head.size() >= 4 && head.toString("ISO-8859-1").endsWith("\r\n\r\n")) break
            }
        }
    }

    private fun server(status: Int, sent: ByteArray, declared: Int = sent.size): OneShotServer =
        OneShotServer(status, sent, declared).also { servers.add(it) }

    private val nexusJson = "{\"data\":{\"mods\":{\"totalCount\":3,\"nodes\":[" +
        "{\"modId\":123,\"uid\":\"a\",\"name\":\"Traducción al español latino\"," +
        "\"version\":\"1.0\",\"author\":\"Alguien\",\"summary\":\"Textos.\"," +
        "\"downloads\":100,\"endorsements\":5," +
        "\"createdAt\":\"2026-01-01T00:00:00Z\",\"updatedAt\":\"2026-06-01T12:00:00Z\"," +
        "\"uploader\":{\"name\":\"Alguien\",\"memberId\":1}," +
        "\"game\":{\"domainName\":\"zelda\"}}," +
        "{\"modId\":456,\"uid\":\"b\",\"name\":\"HD Textures\"," +
        "\"version\":\"2.0\",\"author\":\"\",\"summary\":\"\"," +
        "\"downloads\":50,\"endorsements\":2," +
        "\"createdAt\":\"2026-02-01T00:00:00Z\",\"updatedAt\":\"2026-05-01T00:00:00Z\"," +
        "\"uploader\":{\"name\":\"Otro\",\"memberId\":2}," +
        "\"game\":{\"domainName\":\"zelda\"}}," +
        "{\"modId\":0,\"uid\":\"c\",\"name\":\"\"," +
        "\"version\":\"1.0\",\"author\":\"X\",\"summary\":\"\"," +
        "\"downloads\":0,\"endorsements\":0," +
        "\"createdAt\":\"\",\"updatedAt\":\"\"," +
        "\"uploader\":{\"name\":\"X\",\"memberId\":3}," +
        "\"game\":{\"domainName\":\"zelda\"}}" +
        "]}}}"

    @Test
    fun `nexus search parses the nodes and stamps the searched title id`() {
        var calls = 0
        val client = ModSearchHttpClient(httpPostJson = { _, _, _ ->
            calls++
            HttpAnswer(200, nexusJson)
        })
        val results = client.search(ModSourceId.NEXUS_MODS, "010015100b514000", "Zelda", "1.2.1")
        assertEquals(1, calls)
        // El tercer nodo no trae id ni nombre: se salta.
        assertEquals(2, results.size)
        val first = results[0]
        assertEquals("NEXUS_MODS:123", first.id)
        assertEquals(ModSourceId.NEXUS_MODS, first.source)
        assertEquals("Traducción al español latino", first.name)
        assertEquals("Alguien", first.author)
        assertEquals("010015100B514000", first.titleId)
        assertEquals("", first.targetVersion)
        assertEquals("", first.region)
        assertEquals("", first.language)
        assertEquals("", first.sha256)
        assertEquals("", first.downloadUrl)
        assertEquals("https://www.nexusmods.com/zelda/mods/123", first.originUrl)
        assertEquals(ModSearchHttpClient.NAME_MATCH_LIMITATION, first.limitations)
        assertEquals(
            java.time.Instant.parse("2026-06-01T12:00:00Z").toEpochMilli(),
            first.updatedAt,
        )
        // Sin autor, cae al nombre del que lo subió.
        assertEquals("Otro", results[1].author)
        assertEquals("NEXUS_MODS:456", results[1].id)
    }

    @Test
    fun `nexus search with no game name or no answer returns nothing`() {
        var calls = 0
        val client = ModSearchHttpClient(httpPostJson = { _, _, _ ->
            calls++
            HttpAnswer(200, nexusJson)
        })
        assertTrue(client.search(ModSourceId.NEXUS_MODS, "010015100B514000", "  ", "1.2.1").isEmpty())
        assertEquals(0, calls)
        val failing = ModSearchHttpClient(httpPostJson = { _, _, _ -> HttpAnswer(500, null) })
        assertTrue(failing.search(ModSourceId.NEXUS_MODS, "010015100B514000", "Zelda", "1.2.1").isEmpty())
        val garbage = ModSearchHttpClient(httpPostJson = { _, _, _ -> HttpAnswer(200, "esto no es json") })
        assertTrue(garbage.search(ModSourceId.NEXUS_MODS, "010015100B514000", "Zelda", "1.2.1").isEmpty())
    }

    @Test
    fun `the sources that are not connected return nothing without calling the network`() {
        var calls = 0
        val client = ModSearchHttpClient(httpPostJson = { _, _, _ ->
            calls++
            HttpAnswer(200, nexusJson)
        })
        for (source in listOf(ModSourceId.GAMEBANANA, ModSourceId.EL_OTRO_LADO, ModSourceId.DONUT_TEAM)) {
            assertTrue(client.search(source, "010015100B514000", "Zelda", "1.2.1").isEmpty())
        }
        assertEquals(0, calls)
    }

    @Test
    fun `a whole download lands in a temp file`() {
        val server = server(200, payload)
        val client = ModSearchHttpClient()
        val file = client.downloadToTemp(server.url())
        try {
            assertTrue(file?.isFile == true)
            assertArrayEquals(payload, file?.readBytes())
        } finally {
            file?.delete()
        }
    }

    @Test
    fun `a download that fails leaves no temp file`() {
        val server = server(404, ByteArray(0))
        val client = ModSearchHttpClient()
        assertEquals(null, client.downloadToTemp(server.url()))
    }

    @Test
    fun `a download past the cap or cut short leaves no file`() {
        val server = server(200, payload)
        val dest = File(folder.root, "mod.zip")
        assertFalse(ModSearchHttp.download(server.url(), dest, 100L))
        assertFalse(dest.exists())
        val cutShort = server(200, payload, declared = payload.size + 100)
        val dest2 = File(folder.root, "mod2.zip")
        assertFalse(ModSearchHttp.download(cutShort.url(), dest2, payload.size.toLong() + 1000L))
        assertFalse(dest2.exists())
        // Justo dentro del tope sí baja.
        val dest3 = File(folder.root, "mod3.zip")
        assertTrue(ModSearchHttp.download(server.url(), dest3, payload.size.toLong()))
        assertArrayEquals(payload, dest3.readBytes())
    }
}
