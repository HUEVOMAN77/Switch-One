package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Frame pacing y escalado por juego (Ítem 4): la decisión del selector se
 * traduce a una elección concreta, el % a su fila `DM_DYN_SCALE` y la
 * codificación va y vuelve. Puro Kotlin, sin Android.
 */
class FramePacingTest {

    private fun decision(percent: Int, fps: Int, presentation: ConfigSelector.Presentation) =
        ConfigSelector.Decision(
            preset = GameProfilePreset.COMPATIBILITY,
            resolutionPercent = percent,
            fpsLimit = fps,
            presentation = presentation,
            shaderCache = true,
            advancedFeatures = false,
            reasons = emptyList(),
        )

    @Test
    fun `compatibility becomes 75 percent with super resolution on`() {
        val choice = PacingChoice.fromDecision(
            decision(75, 30, ConfigSelector.Presentation.FIFO))
        assertEquals(75, choice.renderScalePercent)
        assertEquals(true, choice.superResolution)
        assertNull(choice.sharpness)
        assertEquals("0.75", choice.dynScaleValue())
    }

    @Test
    fun `balanced becomes 85 percent with super resolution on`() {
        val choice = PacingChoice.fromDecision(
            decision(85, 60, ConfigSelector.Presentation.MAILBOX))
        assertEquals(85, choice.renderScalePercent)
        assertEquals(true, choice.superResolution)
        assertEquals("0.85", choice.dynScaleValue())
    }

    @Test
    fun `quality becomes 100 percent with super resolution off`() {
        val choice = PacingChoice.fromDecision(
            decision(100, 0, ConfigSelector.Presentation.IMMEDIATE))
        assertEquals(100, choice.renderScalePercent)
        assertEquals(false, choice.superResolution)
        // 100% es resolución completa: el host la escribe como `0` (apagada).
        assertEquals("0", choice.dynScaleValue())
    }

    @Test
    fun `auto writes nothing`() {
        assertNull(PacingChoice.AUTO.dynScaleValue())
        assertNull(PacingChoice.AUTO.renderScalePercent)
        assertNull(PacingChoice.AUTO.superResolution)
        assertNull(PacingChoice.AUTO.sharpness)
    }

    @Test
    fun `the scale clamps to what the host accepts`() {
        // Por debajo de 0.5 el host no lo acepta: se sujeta a 50.
        assertEquals("0.5", PacingChoice(renderScalePercent = 30).dynScaleValue())
        // Entre 96 y 99 no hay número con nombre: se sujeta a 0.95.
        assertEquals("0.95", PacingChoice(renderScalePercent = 99).dynScaleValue())
        // 80 se escribe sin ceros de más.
        assertEquals("0.8", PacingChoice(renderScalePercent = 80).dynScaleValue())
    }

    @Test
    fun `sharpness clamps to 0 and 100`() {
        assertEquals(0, PacingChoice(sharpness = -5).sanitized().sharpness)
        assertEquals(100, PacingChoice(sharpness = 120).sanitized().sharpness)
        assertEquals(50, PacingChoice(sharpness = 50).sanitized().sharpness)
    }

    @Test
    fun `encode and decode round trip`() {
        val choice = PacingChoice(75, true, 50)
        assertEquals(choice, PacingChoice.decode(choice.encode()))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode(PacingChoice.AUTO.encode()))
        assertEquals(
            PacingChoice(100, false, null),
            PacingChoice.decode(PacingChoice(100, false, null).encode()),
        )
    }

    @Test
    fun `decoding garbage is auto`() {
        assertEquals(PacingChoice.AUTO, PacingChoice.decode(null))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode(""))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode("nope"))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode("75|1"))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode("xx|1|50"))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode("75|maybe|50"))
        assertEquals(PacingChoice.AUTO, PacingChoice.decode("75|1|xx"))
    }
}
