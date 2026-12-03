package com.nx.android.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModSearchTest {

    private fun result(
        id: String = "GAMEBANANA:123",
        source: ModSourceId = ModSourceId.GAMEBANANA,
        titleId: String = "010015100B514000",
        targetVersion: String = "1.2.1",
        region: String = "",
        sha256: String = "a".repeat(64),
        sizeBytes: Long = 0L,
    ) = ModSearchResult(
        id = id,
        source = source,
        name = "Traducción al español latino",
        author = "Alguien",
        license = "CC BY 4.0",
        titleId = titleId,
        targetVersion = targetVersion,
        region = region,
        language = "es",
        kind = ModContentKind.TRANSLATION,
        sizeBytes = sizeBytes,
        updatedAt = 1_700_000_000_000L,
        sha256 = sha256,
        originUrl = "https://gamebanana.com/mods/123",
        downloadUrl = "https://gamebanana.com/dl/123",
        instructions = "Instalar y jugar.",
        limitations = "Solo textos.",
    )

    @Test
    fun `the allowlist is exactly the four sources Edward chose`() {
        assertEquals(4, ModSourceId.values().size)
        assertEquals("gamebanana.com", ModSourceId.GAMEBANANA.domain)
        assertEquals("nexusmods.com", ModSourceId.NEXUS_MODS.domain)
        assertEquals("elotrolado.net", ModSourceId.EL_OTRO_LADO.domain)
        assertEquals("forum.donutteam.com", ModSourceId.DONUT_TEAM.domain)
        // Las dos con API y las dos de foro, sin fingir que un foro tiene API.
        assertEquals(ModSourceKind.API, ModSourceId.GAMEBANANA.kind)
        assertEquals(ModSourceKind.API, ModSourceId.NEXUS_MODS.kind)
        assertEquals(ModSourceKind.WEB_FORUM, ModSourceId.EL_OTRO_LADO.kind)
        assertEquals(ModSourceKind.WEB_FORUM, ModSourceId.DONUT_TEAM.kind)
        // Solo Nexus pide la clave personal del jugador para descargar.
        assertFalse(ModSourceId.GAMEBANANA.downloadNeedsUserKey)
        assertTrue(ModSourceId.NEXUS_MODS.downloadNeedsUserKey)
        assertFalse(ModSourceId.EL_OTRO_LADO.downloadNeedsUserKey)
        assertFalse(ModSourceId.DONUT_TEAM.downloadNeedsUserKey)
    }

    @Test
    fun `matching needs title id version and region and says so when it cannot be shown`() {
        val found = result()
        assertEquals(ModMatch.VERIFIED,
            ModSearch.verifyMatch(found, "010015100B514000", "1.2.1", "USA"))
        // El Title ID manda: otro juego no es este.
        assertEquals(ModMatch.MISMATCH_TITLE,
            ModSearch.verifyMatch(found, "0100BD401D18A000", "1.2.1", "USA"))
        // Otra versión no es esta.
        assertEquals(ModMatch.MISMATCH_VERSION,
            ModSearch.verifyMatch(found, "010015100B514000", "1.0.0", "USA"))
        // Otra región no es esta.
        assertEquals(ModMatch.MISMATCH_REGION,
            ModSearch.verifyMatch(result(region = "EUR"), "010015100B514000", "1.2.1", "USA"))
        // El resultado no restringe versión ni región: vale.
        assertEquals(ModMatch.VERIFIED,
            ModSearch.verifyMatch(result(targetVersion = "", region = ""),
                "010015100B514000", "1.2.1", "USA"))
        // El juego no trae versión y el resultado sí pide una: no se puede demostrar.
        assertEquals(ModMatch.UNVERIFIED,
            ModSearch.verifyMatch(found, "010015100B514000", "", "USA"))
        // El juego no trae región y el resultado sí pide una: no se puede demostrar.
        assertEquals(ModMatch.UNVERIFIED,
            ModSearch.verifyMatch(result(region = "USA"), "010015100B514000", "1.2.1", null))
        // Sin distinguir mayúsculas ni espacios en el Title ID.
        assertEquals(ModMatch.VERIFIED,
            ModSearch.verifyMatch(found, " 010015100b514000 ", "1.2.1", "USA"))
    }

    @Test
    fun `automatic search is due once a day per game and never when off`() {
        val now = 1_700_000_000_000L
        assertFalse(ModSearch.shouldAutoSearch(false, 0L, now))
        assertTrue(ModSearch.shouldAutoSearch(true, 0L, now))
        assertFalse(ModSearch.shouldAutoSearch(true, now - 1_000L, now))
        assertTrue(ModSearch.shouldAutoSearch(true, now - ModSearch.AUTO_SEARCH_COOLDOWN_MS, now))
        assertTrue(ModSearch.shouldAutoSearch(true, now - ModSearch.AUTO_SEARCH_COOLDOWN_MS - 1L, now))
    }

    @Test
    fun `sha256 of the empty input is the known one`() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ModSearch.sha256Hex(ByteArray(0)))
    }

    @Test
    fun `a download verifies only with the published hash and size`() {
        val file = File.createTempFile("modsearch", ".zip")
        try {
            val bytes = "contenido del mod".toByteArray(Charsets.UTF_8)
            file.writeBytes(bytes)
            val good = result(sha256 = ModSearch.sha256Hex(bytes), sizeBytes = bytes.size.toLong())
            assertTrue(ModSearch.verifyDownload(file, good))
            // Contenido cambiado: el hash ya no coincide.
            file.writeBytes("otro contenido".toByteArray(Charsets.UTF_8))
            assertFalse(ModSearch.verifyDownload(file, good))
            // Sin hash publicado no hay instalación.
            assertFalse(ModSearch.verifyDownload(file, result(sha256 = "")))
            // El tamaño declarado no coincide.
            file.writeBytes(bytes)
            assertFalse(ModSearch.verifyDownload(file, good.copy(sizeBytes = bytes.size + 1L)))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `safety rejects results without hash without page or with plain http`() {
        assertEquals("no_hash", ModSearchSafety.rejectionReason(result(sha256 = "")))
        assertEquals("no_hash", ModSearchSafety.rejectionReason(result(sha256 = "xyz")))
        assertEquals("no_origin", ModSearchSafety.rejectionReason(result().copy(originUrl = "")))
        assertEquals("bad_url", ModSearchSafety.rejectionReason(
            result().copy(originUrl = "http://gamebanana.com/mods/123")))
        assertEquals("bad_url", ModSearchSafety.rejectionReason(
            result().copy(downloadUrl = "http://gamebanana.com/dl/123")))
        assertNull(ModSearchSafety.rejectionReason(result()))
        // Instalar exige las tres: seguridad, coincidencia y descarga verificada.
        assertTrue(ModSearchSafety.canInstall(ModMatch.VERIFIED, true, result()))
        assertFalse(ModSearchSafety.canInstall(ModMatch.UNVERIFIED, true, result()))
        assertFalse(ModSearchSafety.canInstall(ModMatch.VERIFIED, false, result()))
        assertFalse(ModSearchSafety.canInstall(ModMatch.VERIFIED, true, result(sha256 = "")))
    }

    @Test
    fun `a result survives a json round trip and rejects the minimum missing`() {
        val decoded = ModSearchResultJson.decode(ModSearchResultJson.encode(result()))
        assertEquals(result(), decoded)
        assertNull(ModSearchResultJson.decode("{\"name\":\"x\"}"))
        assertNull(ModSearchResultJson.decode("{\"id\":\"a\",\"source\":\"GAMEBANANA\",\"name\":\"x\"}"))
        assertNull(ModSearchResultJson.decode("{\"id\":\"a\",\"source\":\"NOPE\",\"name\":\"x\",\"titleId\":\"0100\"}"))
        // El Title ID se normaliza al decodificar.
        val lower = ModSearchResultJson.decode(
            "{\"id\":\"a\",\"source\":\"GAMEBANANA\",\"name\":\"x\",\"titleId\":\"010015100b514000\"}")
        assertEquals("010015100B514000", lower?.titleId)
    }

    @Test
    fun `sizes print short`() {
        assertEquals("512 B", ModSearch.formatSize(512L))
        assertEquals("2.0 KB", ModSearch.formatSize(2048L))
        assertEquals("3.0 MB", ModSearch.formatSize(3L * 1024L * 1024L))
    }

    @Test
    fun `the history keeps searches installs and last results and survives json`() {
        val store = ModSearchHistoryStore()
        val first = result(id = "GAMEBANANA:1")
        val second = result(id = "NEXUS_MODS:2", source = ModSourceId.NEXUS_MODS)
        store.putSearch(ModSearchEntry(1000L, ModSourceId.GAMEBANANA, "010015100B514000", 2),
            listOf(first, second))
        store.putSearch(ModSearchEntry(2000L, ModSourceId.NEXUS_MODS, "010015100B514000", 0), emptyList())
        assertEquals(2000L, store.lastSearchAt("010015100B514000"))
        assertEquals(0L, store.lastSearchAt("0100BD401D18A000"))
        // La última búsqueda reemplaza los últimos resultados del juego (aquí, ninguno).
        assertTrue(store.lastResultsFor("010015100B514000").isEmpty())
        assertEquals(2, store.history().searches.size)
        store.putInstall(ModInstallRecord(result = first, acceptedAt = 3000L,
            zipName = "traduccion.zip", zipSha256 = "a".repeat(64),
            status = ModInstallStatus.INSTALLED, installedAt = 3100L,
            backupNote = "La capa de mod deja el original intacto."))
        val updated = store.updateInstall("GAMEBANANA:1", ModInstallStatus.UNINSTALLED, 4000L)
        assertEquals(ModInstallStatus.UNINSTALLED, updated?.status)
        assertEquals(4000L, updated?.endedAt)
        assertNull(store.updateInstall("GAMEBANANA:9", ModInstallStatus.UNINSTALLED, 4000L))
        // Vuelta de JSON: las búsquedas y las instalaciones son las mismas
        // (una lista vacía de últimos resultados no se guarda: no dice nada).
        val loaded = ModSearchHistoryStore()
        loaded.load(store.toJson())
        assertEquals(store.history().searches, loaded.history().searches)
        assertEquals(store.history().installs, loaded.history().installs)
        // Un JSON roto es un historial vacío, y una entrada rota se salta.
        val broken = ModSearchHistoryStore()
        broken.load("{\"searches\":[{\"at\":1,\"source\":\"NOPE\",\"titleId\":\"0100\",\"resultCount\":1}," +
            "{\"at\":2,\"source\":\"GAMEBANANA\",\"titleId\":\"010015100B514000\",\"resultCount\":1}]," +
            "\"installs\":[],\"lastResults\":{}}")
        assertEquals(1, broken.history().searches.size)
        assertEquals(2L, broken.history().searches[0].at)
    }

    @Test
    fun `last results keep at most ten per game`() {
        val store = ModSearchHistoryStore()
        val many = (1..12).map { result(id = "GAMEBANANA:$it") }
        store.putSearch(ModSearchEntry(1000L, ModSourceId.GAMEBANANA, "010015100B514000", 12), many)
        assertEquals(10, store.lastResultsFor("010015100B514000").size)
        assertEquals("GAMEBANANA:1", store.lastResultsFor("010015100B514000")[0].id)
    }

    @Test
    fun `the in-memory repository keeps settings notices and history apart per game`() {
        val repo = ModSearchRepository.inMemory()
        assertTrue(repo.enabled())
        assertEquals(ModSourceId.values().toSet(), repo.sourcesEnabled())
        repo.setEnabled(false)
        assertFalse(repo.enabled())
        repo.setSourceEnabled(ModSourceId.DONUT_TEAM, false)
        assertFalse(repo.sourcesEnabled().contains(ModSourceId.DONUT_TEAM))
        assertEquals(3, repo.sourcesEnabled().size)
        repo.setSourceEnabled(ModSourceId.DONUT_TEAM, true)
        assertEquals(4, repo.sourcesEnabled().size)
        val notice = ModSearchNotice("010015100B514000", ModSourceId.GAMEBANANA, result(), 2, 1000L)
        repo.setNotice(notice)
        assertEquals(notice, repo.noticeFor("010015100B514000"))
        assertNull(repo.noticeFor("0100BD401D18A000"))
        repo.clearNotice("010015100B514000")
        assertNull(repo.noticeFor("010015100B514000"))
        repo.recordSearch(ModSearchEntry(1000L, ModSourceId.GAMEBANANA, "010015100B514000", 1),
            listOf(result()))
        assertEquals(1000L, repo.lastSearchAt("010015100B514000"))
        assertEquals(1, repo.lastResultsFor("010015100B514000").size)
        repo.clearHistory()
        assertEquals(0L, repo.lastSearchAt("010015100B514000"))
        assertTrue(repo.history().installs.isEmpty())
        assertEquals(ModInstallStatus.ACCEPTED, ModInstallStatus.fromKey("otra"))
    }

    @Test
    fun `marking an accepted install as installed only happens on import success`() {
        val store = ModSearchHistoryStore()
        store.putInstall(ModInstallRecord(result = result(id = "GAMEBANANA:1"), acceptedAt = 3000L,
            zipName = "traduccion.zip", zipSha256 = "a".repeat(64),
            status = ModInstallStatus.ACCEPTED, backupNote = "mod_layer"))
        // Antes de importar, no es una instalación: sin installedAt.
        assertEquals(ModInstallStatus.ACCEPTED, store.history().installs[0].status)
        assertEquals(0L, store.history().installs[0].installedAt)
        val marked = store.markInstalled("GAMEBANANA:1", "traduccion.zip", "a".repeat(64), 3100L)
        assertEquals(ModInstallStatus.INSTALLED, marked?.status)
        assertEquals(3100L, marked?.installedAt)
        assertEquals(3100L, marked?.endedAt)
        assertEquals("traduccion.zip", marked?.zipName)
        assertEquals(ModInstallStatus.INSTALLED, store.history().installs[0].status)
        // Un resultado que no está en el historial no se marca.
        assertNull(store.markInstalled("GAMEBANANA:9", "otro.zip", "b".repeat(64), 3200L))
        // La marca sobrevive a la vuelta de JSON.
        val loaded = ModSearchHistoryStore()
        loaded.load(store.toJson())
        assertEquals(ModInstallStatus.INSTALLED, loaded.history().installs[0].status)
        assertEquals(3100L, loaded.history().installs[0].installedAt)
    }

    @Test
    fun `the in-memory repository marks installs through the store`() {
        val repo = ModSearchRepository.inMemory()
        repo.recordInstall(ModInstallRecord(result = result(id = "GAMEBANANA:1"), acceptedAt = 3000L,
            status = ModInstallStatus.ACCEPTED, backupNote = "mod_layer"))
        val marked = repo.markInstalled("GAMEBANANA:1", "traduccion.zip", "a".repeat(64), 3100L)
        assertEquals(ModInstallStatus.INSTALLED, marked?.status)
        assertEquals(3100L, repo.history().installs[0].installedAt)
        assertNull(repo.markInstalled("GAMEBANANA:9", "otro.zip", "b".repeat(64), 3200L))
    }
}
