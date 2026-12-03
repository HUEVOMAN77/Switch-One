package com.nx.android.data

import com.nx.android.domain.AudioSessionEventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Las pruebas del archivo de sesión de audio (Fase 10 de "Fases 1 a
 * 10"): el archivo `audio-session.jsonl` del paquete del juego, donde el
 * proceso `:play` anota pausa, reanudación, bloqueo, desbloqueo y
 * cierre. Trazadas a mano contra [AudioSessionFile]: se usan directorios
 * temporales reales, nunca el paquete de un juego de verdad.
 */
class AudioSessionFileTest {

    private fun tempPack(): File =
        File(System.getProperty("java.io.tmpdir"),
            "audio-session-" + System.nanoTime()).also { it.mkdirs() }

    @Test
    fun `append and read round trip in order`() {
        val pack = tempPack()
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        AudioSessionFile.append(pack, AudioSessionEventKind.RESUMED, 2000L)
        AudioSessionFile.append(pack, AudioSessionEventKind.SCREEN_OFF, 3000L)
        val events = AudioSessionFile.eventsSince(pack, 0L)
        assertEquals(3, events.size)
        assertEquals(AudioSessionEventKind.PAUSED, events[0].kind)
        assertEquals(1000L, events[0].at)
        assertEquals(AudioSessionEventKind.RESUMED, events[1].kind)
        assertEquals(AudioSessionEventKind.SCREEN_OFF, events[2].kind)
        assertEquals(3000L, events[2].at)
    }

    @Test
    fun `eventsSince filters by time`() {
        val pack = tempPack()
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        AudioSessionFile.append(pack, AudioSessionEventKind.RESUMED, 2000L)
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 3000L)
        val events = AudioSessionFile.eventsSince(pack, 2500L)
        assertEquals(1, events.size)
        assertEquals(3000L, events[0].at)
    }

    @Test
    fun `a missing file reads as empty`() {
        val pack = tempPack()
        assertTrue(AudioSessionFile.eventsSince(pack, 0L).isEmpty())
        assertNull(AudioSessionFile.unresumedPauseSince(pack, 0L))
    }

    @Test
    fun `a lone pause is unresumed and a resume clears it`() {
        val pack = tempPack()
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        assertEquals(1000L, AudioSessionFile.unresumedPauseSince(pack, 0L)?.at)
        AudioSessionFile.append(pack, AudioSessionEventKind.RESUMED, 2000L)
        assertNull(AudioSessionFile.unresumedPauseSince(pack, 0L))
    }

    @Test
    fun `a clean exit clears the pause`() {
        val pack = tempPack()
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        AudioSessionFile.append(pack, AudioSessionEventKind.ENDED, 2000L)
        assertNull(AudioSessionFile.unresumedPauseSince(pack, 0L))
    }

    @Test
    fun `the file keeps at most one hundred events`() {
        val pack = tempPack()
        for (i in 1..105) {
            AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L * i)
        }
        val events = AudioSessionFile.eventsSince(pack, 0L)
        assertEquals(100, events.size)
        assertEquals(6_000L, events[0].at)
        assertEquals(105_000L, events[99].at)
    }

    @Test
    fun `garbage lines are ignored on read`() {
        val pack = tempPack()
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        File(pack, AudioSessionFile.FILE).appendText(
            "not json at all\n{\"ts\": 2000, \"kind\": \"no_such_kind\"}\n",
            Charsets.UTF_8)
        val events = AudioSessionFile.eventsSince(pack, 0L)
        // Solo queda la pausa real: la línea basura y la clave
        // desconocida no se leen.
        assertEquals(1, events.size)
        assertEquals(AudioSessionEventKind.PAUSED, events[0].kind)
    }

    @Test
    fun `appending to a missing directory does nothing and never throws`() {
        val pack = File(System.getProperty("java.io.tmpdir"),
            "audio-session-missing-" + System.nanoTime())
        AudioSessionFile.append(pack, AudioSessionEventKind.PAUSED, 1000L)
        assertTrue(AudioSessionFile.eventsSince(pack, 0L).isEmpty())
        assertTrue(!File(pack, AudioSessionFile.FILE).exists())
    }
}
