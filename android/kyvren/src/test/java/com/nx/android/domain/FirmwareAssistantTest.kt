package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El asistente de firmware propio (Sistema Dual Fase 4): solo casos con
 * evidencia en el repo, estado visible y el texto legal siempre presente.
 * Aquí no se compila Kotlin (sin JDK): lo corre Manus al compilar.
 */
class FirmwareAssistantTest {

    @Test
    fun knownCasesAreOnlyTheTwoWithEvidence() {
        assertEquals(2, FirmwareAssistant.KNOWN.size)
        val link = FirmwareAssistant.knownFor("01006bb00c6f0000")
        assertEquals(5, link?.needs?.size)
        assertEquals("0100000000000811", link?.needs?.first()?.id)
        val kirby = FirmwareAssistant.knownFor("01006B601380E000")
        assertEquals(2, kirby?.needs?.size)
        assertNull(FirmwareAssistant.knownFor("0100000000010000"))
    }

    @Test
    fun descriptionSaysWhatIsInstalledAndWhatIsMissing() {
        val missing = FirmwareAssistant.description(
            "", listOf("01006BB00C6F0000", "0100000000010000"),
        )
        assertTrue(missing.contains("Todavía no importaste"))
        assertTrue(missing.contains("Link's Awakening"))
        assertTrue(missing.contains("nunca lo descarga"))

        val ready = FirmwareAssistant.description(
            "firmware.zip", listOf("01006BB00C6F0000"),
        )
        assertTrue(ready.contains("Importado: firmware.zip"))
        assertTrue(ready.contains("quedan cubiertos al preparar"))
    }

    @Test
    fun gameLineOnlyForKnownGames() {
        assertNull(FirmwareAssistant.gameLine("0100000000010000", ""))
        val line = FirmwareAssistant.gameLine("01006B601380E000", "")
        assertTrue(line!!.contains("fuente estándar"))
        assertTrue(line.contains("nunca descarga firmware"))
        val covered = FirmwareAssistant.gameLine("01006B601380E000", "firmware.zip")
        assertTrue(covered!!.contains("firmware.zip"))
    }
}
