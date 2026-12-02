package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas de la caché de sombreadores (Fase 1 de "Fases 1 a 10"): la
 * clave por juego, la cabecera del host, el estado final y el registro en
 * JSON. Corre en la JVM, sin Android y sin archivos.
 */
class ShaderCacheTest {

    private val titleId = "0100000000000000"

    private fun key(
        titleId: String = this.titleId,
        gameVersion: String = "1.2.1",
        gpuRenderer: String = "Adreno (TM) 642L",
        driverLabel: String = ShaderCacheKey.SYSTEM_DRIVER,
        runtimeVersion: String = "0.4.1",
        preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
        shaderMode: ShaderMode = ShaderMode.ON_DEMAND,
        resolutionScale: ResolutionScale = ResolutionScale.LOW,
    ) = ShaderCacheKey(
        titleId, gameVersion, gpuRenderer, driverLabel, runtimeVersion,
        preset, shaderMode, resolutionScale,
    )

    private fun record(
        titleId: String = this.titleId,
        key: ShaderCacheKey = key(titleId = titleId),
        structural: ShaderCacheStatus = ShaderCacheStatus.OK,
    ) = ShaderCacheRecord(
        titleId = titleId,
        key = key,
        sizeBytes = 48_000_000L,
        lastModifiedAt = 1_700_000_000_000L,
        structural = structural,
        lastSeenAt = 1_700_000_100_000L,
    )

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) bytes[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    private fun putU64(bytes: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) bytes[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
    }

    /** Una cabecera propia válida + contenido, con su SHA-256 real. */
    private fun envelope(
        payload: ByteArray,
        schema: Int = ShaderCacheHeader.SCHEMA,
        abi: Int = ShaderCacheHeader.ABI,
        magic: ByteArray = ShaderCacheHeader.MAGIC,
        payloadBytes: Long = payload.size.toLong(),
    ): ByteArray {
        val head = ByteArray(ShaderCacheHeader.HEADER_SIZE)
        magic.copyInto(head, 0)
        putU32(head, 8, schema)
        putU32(head, 12, abi)
        putU64(head, 96, payloadBytes)
        ShaderCacheHeader.sha256(payload).copyInto(head, 104)
        return head + payload
    }

    /** Una cabecera vieja (solo la v1 de Vulkan, sin cabecera propia). */
    private fun legacy(payload: ByteArray): ByteArray {
        val head = ByteArray(ShaderCacheHeader.MIN_BYTES.toInt())
        putU32(head, 0, ShaderCacheHeader.VULKAN_HEADER_LENGTH)
        putU32(head, 4, ShaderCacheHeader.VULKAN_HEADER_VERSION_ONE)
        return head + payload
    }

    // ---- La clave ----

    @Test
    fun `the key changes with every part that makes a cache valid`() {
        val base = key().toKeyString()
        assertEquals(base, key().toKeyString())
        assertTrue(key(gameVersion = "1.2.2").toKeyString() != base)
        assertTrue(key(gpuRenderer = "Mali-G710").toKeyString() != base)
        assertTrue(key(driverLabel = "Turnip Gen8 V39").toKeyString() != base)
        assertTrue(key(runtimeVersion = "0.4.2").toKeyString() != base)
        assertTrue(key(preset = GameProfilePreset.QUALITY).toKeyString() != base)
        assertTrue(key(shaderMode = ShaderMode.PRELOAD).toKeyString() != base)
        assertTrue(key(resolutionScale = ResolutionScale.MEDIUM).toKeyString() != base)
        assertTrue(key(titleId = "0100000000018000").toKeyString() != base)
    }

    @Test
    fun `same host ignores the app half and same app ignores the host half`() {
        val base = key()
        assertTrue(base.sameHost(key(preset = GameProfilePreset.QUALITY)))
        assertTrue(base.sameHost(key(gameVersion = "9.9.9")))
        assertFalse(base.sameHost(key(gpuRenderer = "Mali-G710")))
        assertFalse(base.sameHost(key(driverLabel = "Turnip Gen8 V39")))
        assertFalse(base.sameHost(key(runtimeVersion = "0.4.2")))
        assertTrue(base.sameApp(key(gpuRenderer = "Mali-G710")))
        assertTrue(base.sameApp(key(driverLabel = "Turnip Gen8 V39")))
        assertFalse(base.sameApp(key(gameVersion = "1.2.2")))
        assertFalse(base.sameApp(key(preset = GameProfilePreset.BALANCED)))
        assertFalse(base.sameApp(key(shaderMode = ShaderMode.FOLLOW)))
        assertFalse(base.sameApp(key(resolutionScale = ResolutionScale.HIGH)))
    }

    @Test
    fun `forGame takes the profile settings`() {
        val profile = GameTechnicalProfile.recommended(titleId, "2.0.0")
            .withPreset(GameProfilePreset.QUALITY)
        val built = ShaderCacheKey.forGame(
            titleId, "2.0.0", "Adreno (TM) 642L", "system", "0.4.1", profile)
        assertEquals(GameProfilePreset.QUALITY, built.preset)
        assertEquals(ShaderMode.PRELOAD, built.shaderMode)
        assertEquals(ResolutionScale.OFF, built.resolutionScale)
        assertEquals("2.0.0", built.gameVersion)
    }

    // ---- La cabecera ----

    @Test
    fun `a valid envelope parses with its payload size and digest`() {
        val payload = "pipeline-data".toByteArray()
        val file = envelope(payload)
        val parsed = ShaderCacheHeader.parse(file.copyOf(136), file.size.toLong())
        assertTrue(parsed is ShaderCacheHeader.Parsed.Envelope)
        val envelope = parsed as ShaderCacheHeader.Parsed.Envelope
        assertEquals(payload.size.toLong(), envelope.payloadBytes)
        assertTrue(envelope.digest.contentEquals(ShaderCacheHeader.sha256(payload)))
    }

    @Test
    fun `bad magic is invalid`() {
        val file = envelope("x".toByteArray())
        file[0] = 0x00
        assertTrue(ShaderCacheHeader.parse(file.copyOf(136), file.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `a file shorter than the Vulkan header is invalid`() {
        assertTrue(ShaderCacheHeader.parse(ByteArray(10), 10L)
            is ShaderCacheHeader.Parsed.Invalid)
        assertTrue(ShaderCacheHeader.parse(ByteArray(0), 0L)
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `an envelope header shorter than 136 bytes is invalid`() {
        val file = envelope("x".toByteArray())
        assertTrue(ShaderCacheHeader.parse(file.copyOf(100), file.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `a wrong schema or abi is invalid`() {
        val badSchema = envelope("x".toByteArray(), schema = 2)
        assertTrue(ShaderCacheHeader.parse(badSchema.copyOf(136), badSchema.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
        val badAbi = envelope("x".toByteArray(), abi = 2)
        assertTrue(ShaderCacheHeader.parse(badAbi.copyOf(136), badAbi.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `a payload size outside 32 bytes to 256 MB is invalid`() {
        val empty = envelope(ByteArray(0), payloadBytes = 0L)
        assertTrue(ShaderCacheHeader.parse(empty.copyOf(136), empty.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
        val huge = envelope(ByteArray(32), payloadBytes = ShaderCacheHeader.MAX_BYTES + 1)
        assertTrue(ShaderCacheHeader.parse(huge.copyOf(136), huge.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `a file size that does not match the header is invalid`() {
        val file = envelope("pipeline-data".toByteArray())
        assertTrue(ShaderCacheHeader.parse(file.copyOf(136), file.size.toLong() + 1)
            is ShaderCacheHeader.Parsed.Invalid)
        assertTrue(ShaderCacheHeader.parse(file.copyOf(136), file.size.toLong() - 1)
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `a legacy Vulkan header parses as legacy`() {
        val file = legacy("pipeline-data".toByteArray())
        assertEquals(ShaderCacheHeader.Parsed.Legacy,
            ShaderCacheHeader.parse(file.copyOf(32), file.size.toLong()))
    }

    @Test
    fun `a legacy file over 256 MB is invalid`() {
        val file = legacy("x".toByteArray())
        assertTrue(ShaderCacheHeader.parse(file.copyOf(32), ShaderCacheHeader.MAX_BYTES + 1)
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `random bytes are invalid`() {
        val bytes = ByteArray(200) { (it * 7 % 251).toByte() }
        assertTrue(ShaderCacheHeader.parse(bytes, bytes.size.toLong())
            is ShaderCacheHeader.Parsed.Invalid)
    }

    @Test
    fun `sha256 matches the known vector`() {
        val digest = ShaderCacheHeader.sha256("abc".toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)
    }

    // ---- El estado final ----

    @Test
    fun `corrupt stays corrupt even when the key matches`() {
        assertEquals(ShaderCacheStatus.CORRUPT,
            shaderCacheStatusFor(ShaderCacheStatus.CORRUPT, key(), key()))
    }

    @Test
    fun `a host key mismatch is stale device even when the app key also differs`() {
        assertEquals(ShaderCacheStatus.STALE_DEVICE,
            shaderCacheStatusFor(ShaderCacheStatus.OK, key(),
                key(gpuRenderer = "Mali-G710", preset = GameProfilePreset.QUALITY)))
    }

    @Test
    fun `an app key mismatch alone is stale profile`() {
        assertEquals(ShaderCacheStatus.STALE_PROFILE,
            shaderCacheStatusFor(ShaderCacheStatus.OK, key(),
                key(preset = GameProfilePreset.QUALITY)))
        assertEquals(ShaderCacheStatus.STALE_PROFILE,
            shaderCacheStatusFor(ShaderCacheStatus.OK, key(),
                key(gameVersion = "1.2.2")))
    }

    @Test
    fun `a matching key keeps the structural status`() {
        assertEquals(ShaderCacheStatus.OK,
            shaderCacheStatusFor(ShaderCacheStatus.OK, key(), key()))
        assertEquals(ShaderCacheStatus.LEGACY,
            shaderCacheStatusFor(ShaderCacheStatus.LEGACY, key(), key()))
    }

    // ---- El tamaño en texto ----

    @Test
    fun `formatCacheSize spells sizes short`() {
        assertEquals("0 B", formatCacheSize(0L))
        assertEquals("512 B", formatCacheSize(512L))
        assertEquals("1.0 KB", formatCacheSize(1024L))
        assertEquals("1.5 KB", formatCacheSize(1536L))
        assertEquals("48.2 MB", formatCacheSize((48.2 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", formatCacheSize(2L * 1024 * 1024 * 1024))
        assertEquals("?", formatCacheSize(-1L))
    }

    // ---- El registro en JSON ----

    @Test
    fun `a record survives a JSON round trip`() {
        val decoded = ShaderCacheRecordJson.decode(ShaderCacheRecordJson.encode(record()))
        assertNotNull(decoded)
        assertEquals(record(), decoded)
    }

    @Test
    fun `a record with a broken structural status does not decode`() {
        val bad = JSONObject().put("title", titleId).put("structural", "MISSING")
        assertNull(ShaderCacheRecordJson.decode(bad))
        val missing = JSONObject().put("title", titleId)
        assertNull(ShaderCacheRecordJson.decode(missing))
        val noTitle = JSONObject().put("structural", "OK")
        assertNull(ShaderCacheRecordJson.decode(noTitle))
    }

    @Test
    fun `a broken entry does not kill the other games`() {
        val map = ShaderCacheMap()
        map.load("""{"$titleId": ${ShaderCacheRecordJson.encode(record())}, "bad": {"title": "bad"}}""")
        assertNotNull(map.get(titleId))
        assertNull(map.get("bad"))
        assertEquals(setOf(titleId), map.keys())
    }

    @Test
    fun `two games keep separate records through JSON`() {
        val map = ShaderCacheMap()
        map.put(record())
        map.put(record(titleId = "0100000000018000", key = key(titleId = "0100000000018000")))
        val loaded = ShaderCacheMap()
        loaded.load(map.toJson())
        assertEquals(record(), loaded.get(titleId))
        assertEquals("0100000000018000", loaded.get("0100000000018000")?.titleId)
        loaded.remove(titleId)
        assertNull(loaded.get(titleId))
        assertNotNull(loaded.get("0100000000018000"))
    }

    @Test
    fun `garbage JSON loads empty`() {
        val map = ShaderCacheMap()
        map.put(record())
        map.load("not json at all")
        assertNull(map.get(titleId))
    }

    @Test
    fun `fromRecord keeps the stored size and key`() {
        val info = ShaderCacheInfo.fromRecord(record(), now = 1_700_000_200_000L)
        assertEquals(ShaderCacheStatus.OK, info.status)
        assertEquals(48_000_000L, info.sizeBytes)
        assertEquals(record().key, info.key)
        assertEquals(1_700_000_200_000L, info.record?.lastSeenAt)
        assertEquals(ShaderCacheStatus.MISSING, ShaderCacheInfo.missing(titleId).status)
        assertEquals(ShaderCacheStatus.UNKNOWN, ShaderCacheInfo.unknown(titleId).status)
    }
}
