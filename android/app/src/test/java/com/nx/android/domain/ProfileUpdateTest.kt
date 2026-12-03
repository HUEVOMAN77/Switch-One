package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileUpdateTest {

    private fun indexFor(version: Int, files: Map<String, String>): ProfileIndex {
        val entries = files.map { (name, text) ->
            val bytes = text.toByteArray(Charsets.UTF_8)
            ProfileIndexFile(name, ProfileUpdate.sha256Hex(bytes), bytes.size.toLong())
        }
        return ProfileIndex(
            version = version,
            publishedAt = 1_700_000_000_000L,
            files = entries,
            indexSha256 = ProfileUpdate.indexHash(version, 1_700_000_000_000L, entries),
        )
    }

    @Test
    fun `default sources are only Switch One releases over https`() {
        val sources = ProfileSourcesJson.defaultSources()
        assertEquals(1, sources.size)
        assertEquals("switch-one-releases", sources[0].id)
        assertEquals("https://github.com/HUEVOMAN77/Switch-One", sources[0].baseUrl)
        assertEquals(ProfileSourceKind.SWITCH_ONE, sources[0].kind)
        assertTrue(ProfileUpdate.isHttpsOrigin(sources[0].baseUrl))
    }

    @Test
    fun `the asset and the default json decode to the same sources`() {
        // El asset se comprueba por contenido en NOTAS.md (el test unitario
        // no lee assets); aquí va la vuelta de JSON, que es lo mismo.
        val decoded = ProfileSourcesJson.decode(ProfileSourcesJson.DEFAULT_JSON)
        assertEquals(ProfileSourcesJson.defaultSources(), decoded)
    }

    @Test
    fun `decoding skips non-https sources credentials duplicates and empty ids`() {
        val json = """
[
  {"id": "ok", "name": "OK", "baseUrl": "https://example.com/a", "kind": "custom"},
  {"id": "plain", "name": "Plain", "baseUrl": "http://example.com/a", "kind": "custom"},
  {"id": "creds", "name": "Creds", "baseUrl": "https://user:pass@example.com/a", "kind": "custom"},
  {"id": "ok", "name": "Twice", "baseUrl": "https://example.com/b", "kind": "custom"},
  {"id": "", "name": "No id", "baseUrl": "https://example.com/c", "kind": "custom"},
  {"id": "nohost", "name": "No host", "baseUrl": "https://", "kind": "custom"}
]
"""
        val sources = ProfileSourcesJson.decode(json)
        assertEquals(listOf("ok"), sources.map { it.id })
        assertEquals(ProfileSourceKind.CUSTOM, sources[0].kind)
    }

    @Test
    fun `sources survive a json round trip`() {
        val sources = listOf(
            ProfileSource("a", "A", "https://a.example.com", ProfileSourceKind.SWITCH_ONE),
            ProfileSource("b", "B", "https://b.example.com/x", ProfileSourceKind.CUSTOM),
        )
        assertEquals(sources, ProfileSourcesJson.decode(ProfileSourcesJson.encode(sources)))
    }

    @Test
    fun `a well formed index verifies and a tampered one does not`() {
        val index = indexFor(3, mapOf("device_recommendation_rules.json" to "[{}]"))
        assertTrue(ProfileUpdate.verifyIndex(index))
        // La versión cambiada sin cambiar el hash no verifica.
        assertFalse(ProfileUpdate.verifyIndex(index.copy(version = 4)))
        // Un archivo cambiado sin cambiar el hash no verifica.
        val tampered = index.copy(files = listOf(
            ProfileIndexFile("device_recommendation_rules.json", "0".repeat(64), 4L)))
        assertFalse(ProfileUpdate.verifyIndex(tampered))
        // Sin archivos o sin hash no verifica.
        assertFalse(ProfileUpdate.verifyIndex(index.copy(files = emptyList())))
        assertFalse(ProfileUpdate.verifyIndex(index.copy(indexSha256 = "")))
        // La versión 0 (la de la app) no es un índice descargable.
        assertFalse(ProfileUpdate.verifyIndex(index.copy(version = 0)))
    }

    @Test
    fun `an index survives a json round trip`() {
        val index = indexFor(2, mapOf(
            "device_recommendation_rules.json" to "[{}]",
            "profiles.json" to "{\"ids\":[]}",
        ))
        val decoded = ProfileIndexJson.decode(ProfileIndexJson.encode(index))
        assertEquals(index, decoded)
        assertNotNull(decoded)
        assertTrue(ProfileUpdate.verifyIndex(decoded!!))
        // Un JSON sin versión ni hash no es un índice.
        assertNull(ProfileIndexJson.decode("{\"version\":0}"))
        assertNull(ProfileIndexJson.decode("no es json"))
        // Una entrada con `..` en el nombre se salta sin tumbar el índice.
        val withBad = ProfileIndexJson.decode(
            "{\"version\":5,\"publishedAt\":0,\"indexSha256\":\"${"a".repeat(64)}\"," +
                "\"files\":[{\"name\":\"../evil.json\",\"sha256\":\"${"b".repeat(64)}\",\"sizeBytes\":1}," +
                "{\"name\":\"ok.json\",\"sha256\":\"${"c".repeat(64)}\",\"sizeBytes\":2}]}")
        assertEquals(listOf("ok.json"), withBad?.files?.map { it.name })
    }

    @Test
    fun `a file verifies against the index only with exact bytes and size`() {
        val text = "[{\"id\":\"x\"}]"
        val bytes = text.toByteArray(Charsets.UTF_8)
        val expected = ProfileIndexFile("device_recommendation_rules.json",
            ProfileUpdate.sha256Hex(bytes), bytes.size.toLong())
        assertTrue(ProfileUpdate.verifyFile(bytes, expected))
        // Un byte cambiado no verifica.
        assertFalse(ProfileUpdate.verifyFile("[{\"id\":\"y\"}]".toByteArray(Charsets.UTF_8), expected))
        // El tamaño declarado no coincide.
        assertFalse(ProfileUpdate.verifyFile(bytes, expected.copy(sizeBytes = bytes.size + 1L)))
        // Más de 512 KiB no verifica aunque el hash coincida.
        val big = ByteArray((ProfileUpdate.MAX_FILE_BYTES + 1L).toInt()) { 0x41 }
        val bigExpected = ProfileIndexFile("big.json", ProfileUpdate.sha256Hex(big), big.size.toLong())
        assertFalse(ProfileUpdate.verifyFile(big, bigExpected))
    }

    @Test
    fun `https origins only`() {
        assertTrue(ProfileUpdate.isHttpsOrigin("https://github.com/HUEVOMAN77/Switch-One"))
        assertTrue(ProfileUpdate.isHttpsOrigin("https://example.com:8443/a/b"))
        assertFalse(ProfileUpdate.isHttpsOrigin("http://example.com"))
        assertFalse(ProfileUpdate.isHttpsOrigin("https://user@example.com"))
        assertFalse(ProfileUpdate.isHttpsOrigin("https://example.com/a?b=c"))
        assertFalse(ProfileUpdate.isHttpsOrigin("https://example.com/a#b"))
        assertFalse(ProfileUpdate.isHttpsOrigin("https://localhost"))
        assertFalse(ProfileUpdate.isHttpsOrigin("https://example.com/../x"))
        assertFalse(ProfileUpdate.isHttpsOrigin(""))
    }

    @Test
    fun `sha256 hex shape`() {
        assertTrue(ProfileUpdate.isSha256Hex("a".repeat(64)))
        assertTrue(ProfileUpdate.isSha256Hex("0123456789abcdef".repeat(4)))
        assertFalse(ProfileUpdate.isSha256Hex("a".repeat(63)))
        assertFalse(ProfileUpdate.isSha256Hex("A".repeat(64)))
        assertFalse(ProfileUpdate.isSha256Hex("g".repeat(64)))
        // El hash de verdad tiene 64 hex en minúsculas (el vacío es el conocido e3b0...).
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ProfileUpdate.sha256Hex(ByteArray(0)))
    }

    @Test
    fun `applying a verified index stores it and keeps the previous one`() {
        val repo = ProfileUpdateRepository.inMemory()
        val rules1 = "[{\"id\":\"one\"}]"
        val rules2 = "[{\"id\":\"one\"},{\"id\":\"two\"}]"
        assertTrue(repo.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules1)),
            mapOf(DEVICE_REC_RULES_FILE to rules1)))
        assertEquals(1, repo.state().currentVersion)
        assertEquals(ProfileUpdateStatus.APPLIED, repo.state().status)
        assertEquals(rules1, repo.currentFileText(DEVICE_REC_RULES_FILE))
        // La anterior es la 0 (la de la app): se puede volver a ella.
        assertTrue(repo.state().canRollback)
        assertEquals(0, repo.state().previousVersion)
        assertTrue(repo.applyIndex(indexFor(2, mapOf(DEVICE_REC_RULES_FILE to rules2)),
            mapOf(DEVICE_REC_RULES_FILE to rules2)))
        assertEquals(2, repo.state().currentVersion)
        assertEquals(1, repo.state().previousVersion)
        assertEquals(rules1, repo.state().previousFiles[DEVICE_REC_RULES_FILE])
    }

    @Test
    fun `applying a tampered index changes nothing`() {
        val repo = ProfileUpdateRepository.inMemory()
        val good = indexFor(1, mapOf(DEVICE_REC_RULES_FILE to "[{}]"))
        val tampered = good.copy(version = 2)
        assertFalse(repo.applyIndex(tampered, mapOf(DEVICE_REC_RULES_FILE to "[{}]")))
        assertEquals(0, repo.state().currentVersion)
        assertEquals(ProfileUpdateStatus.VERIFY_FAILED, repo.state().status)
        assertEquals("hash_mismatch", repo.state().lastError)
        assertFalse(repo.state().canRollback)
    }

    @Test
    fun `applying an older version changes nothing`() {
        val repo = ProfileUpdateRepository.inMemory()
        assertTrue(repo.applyIndex(indexFor(2, mapOf(DEVICE_REC_RULES_FILE to "[{}]")),
            mapOf(DEVICE_REC_RULES_FILE to "[{}]")))
        assertFalse(repo.applyIndex(indexFor(2, mapOf(DEVICE_REC_RULES_FILE to "[{}]")),
            mapOf(DEVICE_REC_RULES_FILE to "[{}]")))
        assertEquals("not_newer", repo.state().lastError)
        assertFalse(repo.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to "[{}]")),
            mapOf(DEVICE_REC_RULES_FILE to "[{}]")))
        assertEquals(2, repo.state().currentVersion)
    }

    @Test
    fun `applying with a missing or wrong file changes nothing`() {
        val repo = ProfileUpdateRepository.inMemory()
        assertFalse(repo.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to "[{}]")), emptyMap()))
        assertEquals("missing_file", repo.state().lastError)
        assertFalse(repo.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to "[{}]")),
            mapOf(DEVICE_REC_RULES_FILE to "[otro]")))
        assertEquals("hash_mismatch", repo.state().lastError)
        assertEquals(0, repo.state().currentVersion)
    }

    @Test
    fun `rollback goes back and forth`() {
        val repo = ProfileUpdateRepository.inMemory()
        val rules1 = "[{\"id\":\"one\"}]"
        val rules2 = "[{\"id\":\"two\"}]"
        assertTrue(repo.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules1)),
            mapOf(DEVICE_REC_RULES_FILE to rules1)))
        assertTrue(repo.applyIndex(indexFor(2, mapOf(DEVICE_REC_RULES_FILE to rules2)),
            mapOf(DEVICE_REC_RULES_FILE to rules2)))
        assertTrue(repo.rollback())
        assertEquals(1, repo.state().currentVersion)
        assertEquals(rules1, repo.currentFileText(DEVICE_REC_RULES_FILE))
        assertEquals(ProfileUpdateStatus.ROLLED_BACK, repo.state().status)
        // Volver atrás otra vez vuelve a adelantar (las dos se intercambian).
        assertTrue(repo.rollback())
        assertEquals(2, repo.state().currentVersion)
        assertEquals(rules2, repo.currentFileText(DEVICE_REC_RULES_FILE))
    }

    @Test
    fun `rollback with no previous does nothing`() {
        val repo = ProfileUpdateRepository.inMemory()
        assertFalse(repo.rollback())
        assertEquals(0, repo.state().currentVersion)
        assertFalse(repo.state().canRollback)
    }

    @Test
    fun `recording a check keeps the time and the reason`() {
        val repo = ProfileUpdateRepository.inMemory()
        repo.recordCheck(1_700_000_000_000L, false)
        assertEquals(1_700_000_000_000L, repo.state().lastCheckedAt)
        assertEquals(ProfileUpdateStatus.CHECK_NOT_CONNECTED, repo.state().status)
        assertEquals("not_connected", repo.state().lastError)
        repo.recordCheck(1_700_000_100_000L, true)
        assertEquals(ProfileUpdateStatus.CURRENT, repo.state().status)
        assertNull(repo.state().lastError)
    }

    @Test
    fun `setting an empty source list keeps the old one`() {
        val repo = ProfileUpdateRepository.inMemory()
        repo.setSources(emptyList())
        assertEquals(ProfileSourcesJson.defaultSources(), repo.sources())
        repo.setSources(listOf(
            ProfileSource("x", "X", "https://x.example.com", ProfileSourceKind.CUSTOM)))
        assertEquals(listOf("x"), repo.sources().map { it.id })
    }
}
