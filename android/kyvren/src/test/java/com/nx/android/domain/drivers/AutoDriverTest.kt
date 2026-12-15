package com.nx.android.domain.drivers

import com.nx.android.data.drivers.DriverCatalog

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
    fun noRuleStillGetsTheGenerationsTurnip() {
        // Ori (sin regla) en la 642L Gen6: antes entraba con el Gen8
        // incluido porque sin regla ni se leía la GPU. El default es el
        // Turnip de la generación, con regla o sin ella (Wonder, con
        // regla, ya recibía el 710 y no cambia).
        val d = decide(marker = null)
        assertTrue(d is AutoDriver.Decision.Download)
        assertEquals("Turnip-710-720-722-v4.6.zip", (d as AutoDriver.Decision.Download).release.file)
        // Solo un pedido explícito distinto apaga la selección.
        assertEquals(AutoDriver.Decision.NoRule, decide(marker = "system"))
    }

    @Test
    fun oriPackWithShippedGen8RowIsCorrectedToInstalled710() {
        // El pack de Ori ya preparado trae la fila Gen8 que la app escribió
        // sola; con el 710 ya descargado (lo bajó Wonder) se corrige al
        // arrancar, sin repreparar y sin tocar la elección manual real.
        val installed710 = AutoDriver.Installed(
            "710 720 & 722 v4.6", "710 720 & 722 v4.6", "/drivers/710/libvulkan_freedreno.so", shipped = false,
        )
        val d = decide(marker = null, manualRow = shipped.libraryPath,
            installed = listOf(shipped, installed710))
        assertTrue(d is AutoDriver.Decision.UseInstalled)
        assertEquals(installed710, (d as AutoDriver.Decision.UseInstalled).driver)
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
    fun globalDriverPrecedence() {
        val global = "/drivers/Global/libvulkan_freedreno.so"
        // Sin universal elegido: todo como hoy, el automático manda.
        assertFalse(AutoDriver.globalApplies(null, shipped.libraryPath, 6, null, false))
        // Sin elección por juego: el universal gana sobre el automático.
        assertTrue(AutoDriver.globalApplies(null, shipped.libraryPath, 6, global, false))
        assertTrue(AutoDriver.globalApplies(null, shipped.libraryPath, 6, "", false))
        // La elección por juego gana siempre sobre el universal.
        assertFalse(AutoDriver.globalApplies("", shipped.libraryPath, 6, global, false))
        assertFalse(AutoDriver.globalApplies(
            "/drivers/Otro/libvulkan_freedreno.so", shipped.libraryPath, 6, global, false))
        // La fila que escribió el propio universal se reemplaza al cambiarlo.
        assertTrue(AutoDriver.globalApplies(global, shipped.libraryPath, 6, "", true))
        // La fila default Gen8 en Gen6 no bloquea al universal.
        assertTrue(AutoDriver.globalApplies(shipped.libraryPath, shipped.libraryPath, 6, global, false))
        // En Gen8 la fila incluida sí puede ser elección: no se pisa.
        assertFalse(AutoDriver.globalApplies(shipped.libraryPath, shipped.libraryPath, 8, global, false))
    }

    @Test
    fun shippedDefaultOnlyWhenItFits() {
        // El Gen8 incluido solo se escribe con Gen8 leída, haya regla o no;
        // sin generación leída tampoco (antes sí, y en un teléfono no-Gen8
        // eso era el driver de otra generación).
        assertTrue(AutoDriver.shippedDefaultAllowed(null, 8))
        assertTrue(AutoDriver.shippedDefaultAllowed("turnip", 8))
        assertFalse(AutoDriver.shippedDefaultAllowed(null, 6))
        assertFalse(AutoDriver.shippedDefaultAllowed("turnip", 6))
        assertFalse(AutoDriver.shippedDefaultAllowed("turnip", 7))
        assertFalse(AutoDriver.shippedDefaultAllowed(null, 0))
        assertFalse(AutoDriver.shippedDefaultAllowed("turnip", 0))
    }

    @Test
    fun realCatalogGen6PicksTheProven710First() {
        // Regresión del crash de FighterZ en la 642L: el catálogo real puso
        // primero el Turnip v26.0.0 R8 de KIMCHI (vulkan.ad07xx.so,
        // «unsupported gpu hacks») y el automático lo descargó solo. El
        // orden del catálogo es la preferencia: en Gen6 manda el 710 v4.6
        // probado en ese teléfono.
        assertEquals(
            "Turnip-710-720-722-v4.6.zip",
            AutoDriver.releaseFor(6, DriverCatalog.RELEASES)?.file,
        )
        // Y el R8 no se anuncia compatible con la 642L.
        val kimchi = DriverCatalog.RELEASES.first { it.file == "Turnip_v26.0.0_R8.zip" }
        assertFalse(kimchi.compatible642L)
    }

    @Test
    fun autoAppliedRowIsDecidedAgainNotManual() {
        // La fila que escribió el propio automático (con su marcador) no es
        // elección del jugador: se vuelve a decidir. Sin esto, el driver
        // automático que cerraba el juego quedaba como «Manual» para
        // siempre y el crash se repetía en bucle.
        val kimchi = AutoDriver.Installed(
            "Mesa Turnip driver v26.0.0 - R8", "Mesa Turnip driver v26.0.0 - R8",
            "/drivers/KIMCHI/vulkan.ad07xx.so", shipped = false,
        )
        val installed710 = AutoDriver.Installed(
            "710 720 & 722 v4.6", "710 720 & 722 v4.6",
            "/drivers/710/libvulkan_freedreno.so", shipped = false,
        )
        val d = AutoDriver.decide(
            marker = null, manualRow = kimchi.libraryPath,
            shippedPath = shipped.libraryPath,
            installed = listOf(shipped, kimchi, installed710),
            adrenoGeneration = 6, catalog = catalog, autoApplied = true,
        )
        assertTrue(d is AutoDriver.Decision.UseInstalled)
        assertEquals(installed710, (d as AutoDriver.Decision.UseInstalled).driver)
        // La misma fila sin marcador sí es manual y se respeta.
        assertEquals(
            AutoDriver.Decision.Manual,
            AutoDriver.decide(
                marker = null, manualRow = kimchi.libraryPath,
                shippedPath = shipped.libraryPath,
                installed = listOf(shipped, kimchi, installed710),
                adrenoGeneration = 6, catalog = catalog, autoApplied = false,
            ),
        )
    }

    @Test
    fun failedDriverIsNotChosenAgainByAuto() {
        // El driver que ya cerró este juego al arrancar (DriverFallback) no
        // se reelige solo: ni instalado ni descargando el mismo release.
        val installed710 = AutoDriver.Installed(
            "710 720 & 722 v4.6", "710 720 & 722 v4.6",
            "/drivers/710/libvulkan_freedreno.so", shipped = false,
        )
        val d = AutoDriver.decide(
            marker = null, manualRow = null,
            shippedPath = shipped.libraryPath,
            installed = listOf(shipped, installed710),
            adrenoGeneration = 6, catalog = catalog,
            failedPaths = setOf(installed710.libraryPath),
        )
        // El catálogo de prueba no trae otro genérico para Gen6: no se
        // descarga el mismo 710 que falló.
        assertTrue(d is AutoDriver.Decision.NoRelease)
    }

    @Test
    fun globalDriverWinsOverAutoAppliedRow() {
        val global = "/drivers/Global/libvulkan_freedreno.so"
        val autoRow = "/drivers/710/libvulkan_freedreno.so"
        // La fila del automático no bloquea al universal.
        assertTrue(AutoDriver.globalApplies(
            autoRow, shipped.libraryPath, 6, global, false, autoApplied = true))
        // La manual de verdad sigue ganando.
        assertFalse(AutoDriver.globalApplies(
            autoRow, shipped.libraryPath, 6, global, false, autoApplied = false))
    }
}
