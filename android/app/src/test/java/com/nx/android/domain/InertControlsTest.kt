package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los controles inertes (Fase 5 de la misión del transcodificador): se
 * guardan pero el host todavía no los lee, así que la UI los muestra
 * deshabilitados y con el chip "Próximamente" ([InertControls]).
 *
 * La transcodificación de texturas BC YA NO es inerte: salió de
 * [InertControls.ALL] en la Fase 5 (el host transcodifica BC a ASTC/ETC2
 * desde las Fases 1–4), así que su interruptor está vivo y el test de
 * abajo lo fija como control vivo.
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
    fun `la transcodificacion de texturas ya no es inerte`() {
        // Fase 5 de la misión del transcodificador: el host transcodifica
        // y el interruptor está vivo (Builds, opciones de portado).
        assertTrue(InertControls.isEnabled("tex_transcode_allow"))
    }

    @Test
    fun `solo los dos controles que quedan son inertes`() {
        assertEquals(
            setOf(
                InertControls.AUDIO_VOLUME,
                InertControls.GAMEPAD,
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
