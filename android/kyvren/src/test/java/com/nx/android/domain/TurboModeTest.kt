package com.nx.android.domain

import com.nx.android.data.TurboSettings
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del Modo Turbo (Sistema Dual Fase 3): prendido por defecto, la
 * fila que el host obedece y el OFF escrito sin tocar el resto del env.txt.
 * La decisión de qué apaga el OFF vive en el host (`dm_perf_policy.h`,
 * probada en tests/test_perf_policy.py); aquí se prueba el lado de la app.
 * Vive en el módulo `:kyvren`, como RunSummaryTest.
 */
class TurboModeTest {

    @Test
    fun `turbo is on by default`() {
        assertTrue(TurboMode.DEFAULT_ENABLED)
    }

    @Test
    fun `env row names the host switch`() {
        assertEquals("DM_TURBO=1", TurboMode.envRow(true))
        assertEquals("DM_TURBO=0", TurboMode.envRow(false))
    }

    @Test
    fun `description states the thermal cost in spanish`() {
        assertTrue(TurboMode.description(true).contains("calor"))
        assertTrue(TurboMode.description(false).contains("Desactivado"))
    }

    @Test
    fun `apply writes the row and keeps the rest of env txt`() {
        val pack = Files.createTempDirectory("kyvren-turbo").toFile()
        try {
            File(pack, "env.txt").writeText(
                "# perfil\nDM_GPU_TURBO=1\nDM_VK_DRIVER=\nDM_TURBO=1\n",
                Charsets.UTF_8,
            )
            TurboSettings.apply(pack, false)
            val lines = File(pack, "env.txt").readLines(Charsets.UTF_8)
            // el OFF gana: una sola fila DM_TURBO, al final; lo demás intacto
            assertEquals(listOf("# perfil", "DM_GPU_TURBO=1", "DM_VK_DRIVER=", "DM_TURBO=0"), lines)
            TurboSettings.apply(pack, true)
            assertEquals("DM_TURBO=1", File(pack, "env.txt").readLines(Charsets.UTF_8).last())
        } finally {
            pack.deleteRecursively()
        }
    }

    @Test
    fun `apply creates env txt when the pack has none`() {
        val pack = Files.createTempDirectory("kyvren-turbo").toFile()
        try {
            TurboSettings.apply(pack, true)
            assertEquals(listOf("DM_TURBO=1"), File(pack, "env.txt").readLines(Charsets.UTF_8))
        } finally {
            pack.deleteRecursively()
        }
    }
}
