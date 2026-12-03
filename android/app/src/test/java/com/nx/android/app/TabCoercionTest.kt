package com.nx.android.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La pestaña que se abre nunca tumba la app por un índice que ya no existe:
 * el `tab` del intent de la notificación, o el estado guardado de una versión
 * anterior con más pestañas, caen dentro del rango. Puro, sin Android.
 */
class TabCoercionTest {

    @Test
    fun `negative index lands on the first tab`() {
        assertEquals(0, coerceTabIndex(-1, 2))
    }

    @Test
    fun `valid index is untouched`() {
        assertEquals(1, coerceTabIndex(1, 2))
    }

    @Test
    fun `oversize index lands on the last tab`() {
        assertEquals(1, coerceTabIndex(5, 2))
    }

    @Test
    fun `single tab always lands on zero`() {
        assertEquals(0, coerceTabIndex(9, 1))
    }

    @Test
    fun `zero tabs lands on zero`() {
        assertEquals(0, coerceTabIndex(3, 0))
    }
}
