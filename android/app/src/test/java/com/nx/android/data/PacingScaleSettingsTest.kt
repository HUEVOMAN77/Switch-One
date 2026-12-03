package com.nx.android.data

import com.nx.android.domain.PacingChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * La escala de render y la súper resolución en el paquete (Ítem 4): lo que
 * se escribe, lo que no se toca en auto y lo que se lee de vuelta. JVM pura,
 * con paquetes de mentira en directorios temporales.
 */
class PacingScaleSettingsTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun pack(): File = tmp.newFolder()

    private fun read(file: File): String =
        if (file.exists()) file.readText(Charsets.UTF_8) else ""

    @Test
    fun `an explicit choice writes the numeric scale and super resolution`() {
        val p = pack()
        assertTrue(PacingScaleSettings.apply(p, PacingChoice(75, true, 50)))
        val env = read(File(p, "env.txt"))
        assertTrue(env.contains("DM_DYN_SCALE=0.75"))
        val settings = read(File(p, "settings.txt"))
        assertTrue(settings.contains("sr=1"))
        assertTrue(settings.contains("sharpness=50"))
        assertEquals(PacingChoice(75, true, 50), PacingScaleSettings.read(p))
    }

    @Test
    fun `full resolution writes zero and super resolution off`() {
        val p = pack()
        assertTrue(PacingScaleSettings.apply(p, PacingChoice(100, false, null)))
        assertTrue(read(File(p, "env.txt")).contains("DM_DYN_SCALE=0"))
        assertTrue(read(File(p, "settings.txt")).contains("sr=0"))
        // Con SGSR apagada no se toca la nitidez: no se ensucia el archivo.
        assertFalse(read(File(p, "settings.txt")).contains("sharpness="))
        assertEquals(PacingChoice(100, false, null), PacingScaleSettings.read(p))
    }

    @Test
    fun `auto touches nothing`() {
        val p = pack()
        // El perfil técnico ya escribió su nivel con nombre: en auto manda él.
        File(p, "env.txt").writeText("DM_DYN_SCALE=low\nDM_VK_COMPUTE_WARM_MAX=256\n")
        File(p, "settings.txt").writeText("fps_target=30\nsr=1\nsharpness=25\n")
        assertTrue(PacingScaleSettings.apply(p, PacingChoice.AUTO))
        assertEquals("DM_DYN_SCALE=low\nDM_VK_COMPUTE_WARM_MAX=256\n", read(File(p, "env.txt")))
        assertEquals("fps_target=30\nsr=1\nsharpness=25\n", read(File(p, "settings.txt")))
        // Un nivel con nombre no es un número: no se siembra como elección.
        assertEquals(PacingChoice(null, true, 25), PacingScaleSettings.read(p))
    }

    @Test
    fun `an explicit scale replaces the named level without duplicating`() {
        val p = pack()
        File(p, "env.txt").writeText("DM_DYN_SCALE=medium\n")
        assertTrue(PacingScaleSettings.apply(p, PacingChoice(85, null, null)))
        val env = read(File(p, "env.txt"))
        assertEquals(1, env.split("DM_DYN_SCALE=").size - 1)
        assertTrue(env.contains("DM_DYN_SCALE=0.85"))
        assertEquals(PacingChoice(85, null, null), PacingScaleSettings.read(p))
    }

    @Test
    fun `the other rows stay in place`() {
        val p = pack()
        File(p, "env.txt").writeText("# perfil del juego\nDM_GPU_TURBO=auto\n")
        File(p, "settings.txt").writeText("overlay=1\nfps_pin=60\n")
        assertTrue(PacingScaleSettings.apply(p, PacingChoice(75, true, null)))
        val env = read(File(p, "env.txt"))
        assertTrue(env.contains("# perfil del juego"))
        assertTrue(env.contains("DM_GPU_TURBO=auto"))
        val settings = read(File(p, "settings.txt"))
        assertTrue(settings.contains("overlay=1"))
        assertTrue(settings.contains("fps_pin=60"))
        assertTrue(settings.contains("sr=1"))
    }

    @Test
    fun `reading an empty pack is auto`() {
        val p = pack()
        assertEquals(PacingChoice.AUTO, PacingScaleSettings.read(p))
    }

    @Test
    fun `applying on a missing pack fails without throwing`() {
        assertFalse(
            PacingScaleSettings.apply(File("/no-existe-este-paquete"), PacingChoice(75, true, 50)),
        )
    }
}
