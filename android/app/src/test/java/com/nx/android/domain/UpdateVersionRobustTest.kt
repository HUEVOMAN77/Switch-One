package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Un número que no cabe en un Int no es una versión (M6): antes `parse` lanzaba
 * NumberFormatException y el chequeo de actualizaciones se quedaba en CHECKING.
 */
class UpdateVersionRobustTest {

    @Test
    fun `un número de etapa enorme no es una versión`() {
        assertNull(UpdateVersion.parse("v0.4.1-alpha9999999999"))
        assertNull(UpdateVersion.parse("v0.4.1-alpha9999999999-es-latino"))
    }

    @Test
    fun `un número de base enorme no es una versión`() {
        assertNull(UpdateVersion.parse("v9999999999.0.0"))
        assertNull(UpdateVersion.parse("v0.9999999999.0"))
    }

    @Test
    fun `las etiquetas normales se siguen leyendo`() {
        assertEquals(
            ForkVersion(0, 4, 1, Stage.ALPHA, 5),
            UpdateVersion.parse("v0.4.1-alpha05-es-latino"),
        )
        assertEquals(
            ForkVersion(0, 4, 1, Stage.ALPHA, 5),
            UpdateVersion.parse("0.4.1-alpha05"),
        )
    }

    @Test
    fun `una etiqueta enorme nunca es una actualización`() {
        assertFalse(UpdateVersion.isNewer("v0.4.1-alpha9999999999", "0.4.1-alpha05"))
    }
}
