package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los controles inertes (Fase 5 de la misión): se guardan pero el host
 * todavía no los lee, así que la UI los muestra deshabilitados y con el
 * chip "Próximamente" ([InertControls]).
 *
 * Este test fija la decisión, no el dibujo: sin Robolectric ni Compose
 * Test en el proyecto no se puede verificar aquí que el composable se
 * vea deshabilitado en pantalla; lo que se fija es la costura que la UI
 * lee — si una clave sale de [InertControls.ALL], el control vuelve a
 * activarse y el chip desaparece, y este test es el que tiene que
 * cambiar primero. El test estático `tests/test_inert_controls.py`
 * verifica además que cada call site de la UI pase `enabled = false`
 * (vía [InertControls]) y muestre el chip.
 */
class InertControlsTest {

    @Test
    fun `el volumen por juego es inerte`() {
        assertFalse(InertControls.isEnabled(InertControls.AUDIO_VOLUME))
    }

    @Test
    fun `el mando es inerte`() {
        assertFalse(InertControls.isEnabled(InertControls.GAMEPAD))
    }

    @Test
    fun `la transcodificacion de texturas es inerte`() {
        assertFalse(InertControls.isEnabled(InertControls.TEX_TRANSCODE))
    }

    @Test
    fun `solo los tres controles de la mision son inertes`() {
        assertEquals(
            setOf(
                InertControls.AUDIO_VOLUME,
                InertControls.GAMEPAD,
                InertControls.TEX_TRANSCODE,
            ),
            InertControls.ALL,
        )
    }

    @Test
    fun `un control vivo sigue habilitado`() {
        // Los dos ajustes de audio del renderizador sí los lee el host
        // (se escriben en env.txt al guardar): no son inertes.
        assertTrue(InertControls.isEnabled("audio_catchup"))
        assertTrue(InertControls.isEnabled("audio_movie_slots"))
    }
}
