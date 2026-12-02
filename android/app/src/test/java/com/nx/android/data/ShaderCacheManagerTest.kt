package com.nx.android.data

import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.ResolutionScale
import com.nx.android.domain.ShaderCacheKey
import com.nx.android.domain.ShaderCacheStatus
import com.nx.android.domain.ShaderMode
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Las pruebas del gestor de la caché (Fase 1 de "Fases 1 a 10"): lo que
 * dice del archivo de un paquete de verdad, y que limpiar solo toca ese
 * juego. Corre en la JVM con paquetes temporales.
 */
class ShaderCacheManagerTest {

    private val titleId = "0100000000000000"
    private val titleIdTwo = "0100000000018000"
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("shader-cache-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun key(
        titleId: String = this.titleId,
        gpuRenderer: String = "Adreno (TM) 642L",
        driverLabel: String = ShaderCacheKey.SYSTEM_DRIVER,
        runtimeVersion: String = "0.4.1",
        preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
    ) = ShaderCacheKey(
        titleId = titleId,
        gameVersion = "1.2.1",
        gpuRenderer = gpuRenderer,
        driverLabel = driverLabel,
        runtimeVersion = runtimeVersion,
        preset = preset,
        shaderMode = ShaderMode.ON_DEMAND,
        resolutionScale = ResolutionScale.LOW,
    )

    private fun pack(name: String = "pack"): File = File(root, name).also { it.mkdirs() }

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) bytes[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putU64(bytes: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) bytes[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    /** Contenido de 200 bytes: el byte 200 del archivo cae dentro de él. */
    private fun payload(): ByteArray = ByteArray(200) { (it % 251).toByte() }

    /** Un archivo de caché válido: cabecera propia + contenido con su SHA-256. */
    private fun writeEnvelope(pack: File, payload: ByteArray): File {
        val head = ByteArray(136)
        byteArrayOf(0x44, 0x4D, 0x56, 0x4B, 0x50, 0x43, 0x31, 0x00).copyInto(head, 0)
        putU32(head, 8, 1)
        putU32(head, 12, 1)
        putU64(head, 96, payload.size.toLong())
        java.security.MessageDigest.getInstance("SHA-256").digest(payload).copyInto(head, 104)
        return File(pack, "vk_pipeline_cache.bin").apply { writeBytes(head + payload) }
    }

    /** Un archivo de caché viejo: solo la cabecera v1 de Vulkan. */
    private fun writeLegacy(pack: File, payload: ByteArray): File {
        val head = ByteArray(32)
        putU32(head, 0, 32)
        putU32(head, 4, 1)
        return File(pack, "vk_pipeline_cache.bin").apply { writeBytes(head + payload) }
    }

    @Test
    fun `no pack is unknown`() {
        val info = ShaderCacheManager.inspect(null, key(), null)
        assertEquals(ShaderCacheStatus.UNKNOWN, info.status)
        assertNull(info.record)
    }

    @Test
    fun `a pack without a cache file is missing`() {
        val info = ShaderCacheManager.inspect(pack(), key(), null)
        assertEquals(ShaderCacheStatus.MISSING, info.status)
        assertEquals(0L, info.sizeBytes)
        assertNull(info.record)
    }

    @Test
    fun `a valid envelope is ok and its record keeps the key`() {
        val p = pack()
        val file = writeEnvelope(p, payload())
        val info = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.OK, info.status)
        assertEquals(file.length(), info.sizeBytes)
        assertEquals(key(), info.key)
        assertNotNull(info.record)
        assertEquals(key(), info.record?.key)
        assertEquals(file.length(), info.record?.sizeBytes)
        assertEquals(ShaderCacheStatus.OK, info.record?.structural)
    }

    @Test
    fun `a bad digest is corrupt`() {
        val p = pack()
        val file = writeEnvelope(p, payload())
        // Se corrompe un byte del contenido sin tocar la cabecera.
        val bytes = file.readBytes()
        bytes[200] = (bytes[200].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        val info = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.CORRUPT, info.status)
        assertEquals(ShaderCacheStatus.CORRUPT, info.record?.structural)
    }

    @Test
    fun `a truncated file is corrupt`() {
        val p = pack()
        File(p, "vk_pipeline_cache.bin").writeBytes(ByteArray(10))
        assertEquals(ShaderCacheStatus.CORRUPT,
            ShaderCacheManager.inspect(p, key(), null).status)
    }

    @Test
    fun `a legacy file is legacy`() {
        val p = pack()
        writeLegacy(p, payload())
        val info = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.LEGACY, info.status)
        assertEquals(ShaderCacheStatus.LEGACY, info.record?.structural)
    }

    @Test
    fun `an unchanged file reuses the stored record without rehashing`() {
        val p = pack()
        val file = writeEnvelope(p, payload())
        val first = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.OK, first.status)
        val stored = first.record!!
        // Se corrompe el contenido en el sitio, sin cambiar tamaño ni fecha:
        // la inspección lo sigue dando por bueno (el agujero conocido: un
        // cambio con el mismo tamaño y la misma fecha no se nota hasta que
        // el archivo cambie de verdad).
        val bytes = file.readBytes()
        bytes[200] = (bytes[200].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        file.setLastModified(stored.lastModifiedAt)
        val second = ShaderCacheManager.inspect(p, key(), stored)
        assertEquals(ShaderCacheStatus.OK, second.status)
    }

    @Test
    fun `a changed file is revalidated`() {
        val p = pack()
        val file = writeEnvelope(p, payload())
        val first = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.OK, first.status)
        val bytes = file.readBytes()
        bytes[200] = (bytes[200].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        file.setLastModified(first.record!!.lastModifiedAt + 60_000L)
        val second = ShaderCacheManager.inspect(p, key(), first.record)
        assertEquals(ShaderCacheStatus.CORRUPT, second.status)
    }

    @Test
    fun `a stored host key mismatch is stale device`() {
        val p = pack()
        writeEnvelope(p, payload())
        val first = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.OK, first.status)
        val second = ShaderCacheManager.inspect(p, key(gpuRenderer = "Mali-G710"), first.record)
        assertEquals(ShaderCacheStatus.STALE_DEVICE, second.status)
    }

    @Test
    fun `a stored app key mismatch alone is stale profile`() {
        val p = pack()
        writeEnvelope(p, payload())
        val first = ShaderCacheManager.inspect(p, key(), null)
        assertEquals(ShaderCacheStatus.OK, first.status)
        val second = ShaderCacheManager.inspect(p, key(preset = GameProfilePreset.QUALITY), first.record)
        assertEquals(ShaderCacheStatus.STALE_PROFILE, second.status)
    }

    @Test
    fun `inspect reports an unfinished save left behind`() {
        val p = pack()
        writeEnvelope(p, payload())
        File(p, "vk_pipeline_cache.bin.tmp").writeText("half written")
        val info = ShaderCacheManager.inspect(p, key(), null)
        assertTrue(info.tmpLeftover)
        assertEquals(ShaderCacheStatus.OK, info.status)
    }

    @Test
    fun `clear deletes only this game's cache and its unfinished save`() {
        val one = pack("one")
        val two = pack("two")
        writeEnvelope(one, payload())
        writeEnvelope(two, payload())
        File(one, "vk_pipeline_cache.bin.tmp").writeText("half written")
        File(one, "shaders.dmsv").writeText("shaders")
        File(one, "log.txt").writeText("log")
        File(one, "env.txt").writeText("env")

        assertTrue(ShaderCacheManager.clear(one))
        assertFalse(File(one, "vk_pipeline_cache.bin").exists())
        assertFalse(File(one, "vk_pipeline_cache.bin.tmp").exists())
        assertTrue(File(one, "shaders.dmsv").exists())
        assertTrue(File(one, "log.txt").exists())
        assertTrue(File(one, "env.txt").exists())
        // El otro juego no se entera.
        assertTrue(File(two, "vk_pipeline_cache.bin").exists())
        // Sin archivo ya no hay nada que borrar, pero tampoco falla.
        assertTrue(ShaderCacheManager.clear(one))
        assertFalse(ShaderCacheManager.clear(null))
    }

    @Test
    fun `a corrupt cache is rebuilt by clearing, without touching game data`() {
        val p = pack()
        writeEnvelope(p, payload())
        val file = File(p, "vk_pipeline_cache.bin")
        val bytes = file.readBytes()
        bytes[200] = (bytes[200].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        assertEquals(ShaderCacheStatus.CORRUPT,
            ShaderCacheManager.inspect(p, key(), null).status)
        File(p, "shaders.dmsv").writeText("shaders")

        assertTrue(ShaderCacheManager.clear(p))
        assertFalse(file.exists())
        assertTrue(File(p, "shaders.dmsv").exists())
        // Después de limpiar, el juego queda sin caché (se reconstruye jugando).
        assertEquals(ShaderCacheStatus.MISSING,
            ShaderCacheManager.inspect(p, key(), null).status)
    }

    @Test
    fun `two games never share cache files`() {
        val one = pack("one")
        val two = pack("two")
        writeEnvelope(one, "game-one".toByteArray())
        writeEnvelope(two, "game-two".toByteArray())
        val infoOne = ShaderCacheManager.inspect(one, key(), null)
        val infoTwo = ShaderCacheManager.inspect(two, key(titleId = titleIdTwo), null)
        assertEquals(titleId, infoOne.titleId)
        assertEquals(titleIdTwo, infoTwo.titleId)
        assertEquals(ShaderCacheStatus.OK, infoOne.status)
        assertEquals(ShaderCacheStatus.OK, infoTwo.status)
        ShaderCacheManager.clear(one)
        assertFalse(File(one, "vk_pipeline_cache.bin").exists())
        assertTrue(File(two, "vk_pipeline_cache.bin").exists())
    }
}
