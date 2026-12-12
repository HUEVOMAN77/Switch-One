package com.nx.android.domain.drivers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del auto-driver (Sistema Dual, Fase 1): la elección manual gana
 * siempre, Turnip solo se selecciona en Adreno, y el Turnip que se elige es
 * el de la generación del teléfono (en la Adreno 642L de Edward, Gen6, no el
 * Gen8 incluido). Vive en el módulo `:kyvren` porque su tarea de test es la
 * que recoge esta carpeta (ver docs/SISTEMA_DUAL.md). Nada de esto prueba el
 * teléfono: que el Turnip descargado arranque el juego es la corrida de
 * Edward.
 */
class AutoDriverTest {

    private val catalog = listOf(
        DriverRelease("Turnip_Gen8_V39.zip", "Turnip Gen8 V39", "Turnip Gen8 V39",
            DriverNote.GPU_8XX, "https://example.invalid/gen8"),
        DriverRelease("Turnip-710-720-722-v4.6-sw.zip", "Turnip 710 v4.6 (Switch)", "710 720 & 722 v4.6-sw",
            DriverNote.GPU_7XX_8XX_SWITCH, "https://example.invalid/710sw"),
        DriverRelease("Turnip-710-720-722-v4.6.zip", "Turnip 710 v4.6", "710 720 & 722 v4.6",
            DriverNote.GPU_6XX_7XX_8XX, "https://example.invalid/710"),
        DriverRelease("Turnip_v27.0.0-R2.zip", "Turnip 27.0.0-R2", "Turnip 27.0.0-R2",
            DriverNote.GPU_7XX, "https://example.invalid/27"),
        DriverRelease("Turnip_v27.0.0-R2-Oneui.zip", "Turnip 27.0.0-R2 (OneUI)", "Turnip 27.0.0-R2-Oneui",
            DriverNote.GPU_7XX_ONE_UI, "https://example.invalid/27oneui"),
    )

    private val shipped = AutoDriver.Installed(
        "Turnip Gen8 V39", "Turnip Gen8 V39", "/drivers/Turnip_Gen8_V39/libvulkan_freedreno.so", shipped = true,
    )

    private fun decide(
        marker: String? = "turnip",
        manualRow: String? = null,
        installed: List<AutoDriver.Installed> = listOf(shipped),
        generation: Int = 6,
    ) = AutoDriver.decide(marker, manualRow, shipped.libraryPath, installed, generation, catalog)

    @Test
    fun noRuleNoAutoDriver() {
        assertEquals(AutoDriver.Decision.NoRule, decide(marker = null))
        assertEquals(AutoDriver.Decision.NoRule, decide(marker = "system"))
    }

    @Test
    fun manualChoiceAlwaysWins() {
        // Fila vacía: el driver del sistema elegido a propósito.
        assertEquals(AutoDriver.Decision.Manual, decide(manualRow = ""))
        // Una ruta que no es el default incluido: el driver que eligió el jugador.
        assertEquals(AutoDriver.Decision.Manual, decide(manualRow = "/drivers/Otro/libvulkan_freedreno.so"))
    }

    @Test
    fun shippedDefaultRowOnGen6IsCorrectedByTheRule() {
        // La fila que la app escribió sola con el Gen8 incluido en una 642L no
        // fue elección del jugador: la regla la reemplaza por el Turnip Gen6.
        val d = decide(manualRow = shipped.libraryPath)
        assertTrue(d is AutoDriver.Decision.Download)
        assertEquals("Turnip-710-720-722-v4.6.zip", (d as AutoDriver.Decision.Download).release.file)
    }

    @Test
    fun gen6DownloadsThe710BuildWhenMissing() {
        val d = decide()
        assertTrue(d is AutoDriver.Decision.Download)
        d as AutoDriver.Decision.Download
        assertEquals("Turnip-710-720-722-v4.6.zip", d.release.file)
        assertTrue(d.notice.contains("descargo"))
    }

    @Test
    fun gen6UsesTheInstalled710Build() {
        val installed710 = AutoDriver.Installed(
            "710 720 & 722 v4.6", "710 720 & 722 v4.6", "/drivers/710/libvulkan_freedreno.so", shipped = false,
        )
        val d = decide(installed = listOf(shipped, installed710))
        assertTrue(d is AutoDriver.Decision.UseInstalled)
        assertEquals(installed710, (d as AutoDriver.Decision.UseInstalled).driver)
    }

    @Test
    fun gen8UsesTheShippedDriver() {
        val d = decide(generation = 8)
        assertTrue(d is AutoDriver.Decision.UseInstalled)
        assertEquals(shipped, (d as AutoDriver.Decision.UseInstalled).driver)
    }

    @Test
    fun gen7PrefersTheSwitchBuildAndNeverOneUi() {
        assertEquals(
            "Turnip-710-720-722-v4.6-sw.zip",
            AutoDriver.releaseFor(7, catalog)?.file,
        )
    }

    @Test
    fun unknownGpuSelectsNothing() {
        assertEquals(AutoDriver.Decision.UnknownGpu, decide(generation = 0))
    }

    @Test
    fun shippedDefaultOnlyWhenItFits() {
        assertTrue(AutoDriver.shippedDefaultAllowed(null, 6))
        assertTrue(AutoDriver.shippedDefaultAllowed("turnip", 8))
        assertTrue(AutoDriver.shippedDefaultAllowed("turnip", 0))
        assertFalse(AutoDriver.shippedDefaultAllowed("turnip", 6))
        assertFalse(AutoDriver.shippedDefaultAllowed("turnip", 7))
    }
}
