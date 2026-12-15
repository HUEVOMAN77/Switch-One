package com.nx.android.domain.drivers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del respaldo de driver: un crash al arrancar con un driver
 * sin probar deja el juego con el del sistema y el motivo en español; un
 * driver ya probado jugando (sin intento) no se toca. Nada de esto prueba
 * el teléfono: que el próximo arranque entre seguro es la corrida de
 * Edward en su Nova 10.
 */
class DriverFallbackTest {

    private val kimchi = DriverFallback.Attempt(
        driverPath = "/data/drivers/Mesa_Turnip_driver_v26.0.0_-_R8/vulkan.ad07xx.so",
        label = "Mesa Turnip driver v26.0.0 - R8 · Vulkan 1.4.335",
        source = DriverFallback.Source.AUTO,
    )

    @Test
    fun crashWithAttemptFallsBack() {
        assertTrue(DriverFallback.shouldFallback(kimchi, 11))
        assertTrue(DriverFallback.shouldFallback(kimchi, 6))
        // Sin intento (driver probado jugando) no hay respaldo.
        assertFalse(DriverFallback.shouldFallback(null, 11))
        // Sin crash tampoco: una salida normal no culpa al driver.
        assertFalse(DriverFallback.shouldFallback(kimchi, null))
        // Con el driver del sistema no hay a dónde volver.
        assertFalse(
            DriverFallback.shouldFallback(kimchi.copy(driverPath = ""), 11),
        )
    }

    @Test
    fun reasonIsSpanishAndNamesTheWayOut() {
        val reason = DriverFallback.reasonText(kimchi, 11)
        assertTrue(reason.contains("Mesa Turnip driver v26.0.0 - R8"))
        assertTrue(reason.contains("señal 11"))
        assertTrue(reason.contains("driver del sistema"))
        assertTrue(reason.contains("elegilo a mano"))
        val manual = DriverFallback.reasonText(
            kimchi.copy(source = DriverFallback.Source.MANUAL), 6,
        )
        assertTrue(manual.contains("el que elegiste a mano"))
        val global = DriverFallback.reasonText(
            kimchi.copy(source = DriverFallback.Source.GLOBAL), 6,
        )
        assertTrue(global.contains("universal de Configuración"))
    }

    @Test
    fun recordAccumulatesFailedAndManualRechoiceClears() {
        val first = DriverFallback.recordFailure(
            DriverFallback.Record(), kimchi, 11, 1_000L,
        )
        assertEquals(setOf(kimchi.driverPath), first.failedPaths)
        assertEquals(11, first.signal)
        val other = kimchi.copy(driverPath = "/drivers/Otro/libvulkan_freedreno.so")
        val second = DriverFallback.recordFailure(first, other, 6, 2_000L)
        assertEquals(setOf(kimchi.driverPath, other.driverPath), second.failedPaths)
        // Elegirlo a mano otra vez lo saca de los fallados; el otro queda.
        val cleared = DriverFallback.clearFailed(second, kimchi.driverPath)
        assertEquals(setOf(other.driverPath), cleared.failedPaths)
        // Sacar uno que no estaba no cambia nada.
        assertEquals(cleared, DriverFallback.clearFailed(cleared, "/drivers/Nada.so"))
    }

    @Test
    fun attemptAndRecordSurviveTheirFileText() {
        assertEquals(kimchi, DriverFallback.parseAttempt(DriverFallback.attemptText(kimchi)))
        assertNull(DriverFallback.parseAttempt(""))
        assertNull(DriverFallback.parseAttempt("label=sin driver\n"))
        val record = DriverFallback.recordFailure(
            DriverFallback.Record(), kimchi, 11, 1_700_000_000_000L,
        )
        assertEquals(record, DriverFallback.parseRecord(DriverFallback.recordText(record)))
        assertEquals(DriverFallback.Record(), DriverFallback.parseRecord(""))
    }
}
