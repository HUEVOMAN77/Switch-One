package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del registro de errores de audio (Fase 10 de "Fases 1 a
 * 10"): el escáner del registro del host, la sesión de pausa y bloqueo,
 * y el registro por juego. Trazadas a mano contra [AudioErrorScanner],
 * [AudioSessionLog] y [AudioErrorLog]: las líneas de error son las
 * reales de `hle_audren.c` y `hle_audio.c` (rama `arm`, `e818d975`), y
 * las que no son errores son las líneas normales de pausa y reanudación
 * de esos mismos archivos.
 */
class AudioLogTest {

    /** El arranque que se mira (mediodía UTC del 2026-12-03). */
    private val startedAt = 1796011200000L

    private fun event(at: Long, kind: AudioSessionEventKind) = AudioSessionEvent(at, kind)

    private fun error(at: Long, kind: AudioErrorKind, detail: String = "", sounding: Boolean? = null) =
        AudioError(at, kind, detail, sounding)

    // ---- El escáner: cada clase con su línea real ----

    @Test
    fun `no DeviceSink is a no-sound error at the line time`() {
        val text = "[dm] 12.500s [RED] audren: no DeviceSink (ID 0x10) in the command list, " +
            "3 commands of 0x148 bytes: the game will have no sound"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(1, result.errors.size)
        assertEquals(AudioErrorKind.NO_SOUND, result.errors[0].kind)
        assertEquals(startedAt + 12_500L, result.errors[0].at)
        assertTrue(result.errors[0].detail.contains("no DeviceSink"))
    }

    @Test
    fun `a renderer sample rate the SDK does not take is a no-sound error`() {
        val text = "[dm] 3.000s [RED] audren: renderer sample rate 44100 " +
            "(the SDK takes 32000 or 48000): no sound"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(1, result.errors.size)
        assertEquals(AudioErrorKind.NO_SOUND, result.errors[0].kind)
        assertEquals(startedAt + 3_000L, result.errors[0].at)
    }

    @Test
    fun `a failed OpenAudioRenderer is a renderer-open error`() {
        val text = "[dm] 1.000s [RED] audren: SDK OpenAudioRenderer failed 0x1234"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.RENDERER_OPEN_FAILED, result.errors[0].kind)
    }

    @Test
    fun `a second renderer is a second-renderer error`() {
        val text = "[dm] 2.000s [RED] audren: a second renderer (the host drives only one)"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.SECOND_RENDERER, result.errors[0].kind)
    }

    @Test
    fun `a work buffer below the service requirement is a work-buffer error`() {
        val text = "[dm] 0.500s [RED] audren: the game's work buffer 0x1000 is below " +
            "the service requirement 0x2000: the host backs the renderer itself"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.WORK_BUFFER, result.errors[0].kind)
        assertEquals(startedAt + 500L, result.errors[0].at)
    }

    @Test
    fun `a malformed command is a malformed-command error`() {
        val text = "[dm] 4.000s [RED] audren: command 7 in the command list is " +
            "malformed (first word 0x181901 size 999)"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.MALFORMED_COMMAND, result.errors[0].kind)
    }

    @Test
    fun `a device that stopped calling back is a device-stall error`() {
        val text = "[dm] 30.000s [RED] audio #1: the device has not called back for " +
            "250 ms while playing: the silent sink stands in, retrying the AudioUnit"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.DEVICE_STALL, result.errors[0].kind)
    }

    @Test
    fun `an AudioUnit that did not start is an output-start error`() {
        val text = "[dm] 5.000s [RED] audio #0: the AudioUnit did not start " +
            "(status -10851): the silent sink stands in, retrying"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.OUTPUT_START_FAILED, result.errors[0].kind)
    }

    @Test
    fun `no AudioUnit after the media services reset is an output-start error`() {
        val text = "[dm] 6.000s [RED] audio #0: no AudioUnit after the media services " +
            "reset (status -10851): this output stays silent"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.OUTPUT_START_FAILED, result.errors[0].kind)
    }

    @Test
    fun `an AudioUnit that refuses to start on resume is a resume error`() {
        val text = "[dm] 40.000s audio resumed, an AudioUnit still refuses to start (retrying)"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(AudioErrorKind.RESUME_FAILED, result.errors[0].kind)
    }

    // ---- El escáner: lo que no es error ----

    @Test
    fun `suspend and resume lines are not errors`() {
        val text = "[dm] 10.000s audio suspended (the game is held, the app is in the " +
            "background, or an interruption began)\n" +
            "[dm] 11.000s audio resumed (the game runs again)"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertTrue(result.errors.isEmpty())
        assertNull(result.sounding)
    }

    @Test
    fun `unrelated lines are ignored`() {
        val text = "[dm] 1.000s [RED] audren: some other line that is not an error\n" +
            "[dm] 2.000s [INFO] game: loading the next level"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `an empty log has no errors and no sounding`() {
        val result = AudioErrorScanner.scan("", startedAt)
        assertTrue(result.errors.isEmpty())
        assertNull(result.sounding)
    }

    // ---- El escáner: qué estaba sonando ----

    @Test
    fun `a rendered line with non-silent frames means it was sounding`() {
        val text = "[dm] 8.000s audren: rendered 12000 frames, 8000 of them not silent\n" +
            "[dm] 9.000s [RED] audren: no DeviceSink in the command list: the game will have no sound"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(true, result.sounding)
        assertEquals(true, result.errors[0].sounding)
    }

    @Test
    fun `a rendered line with zero non-silent frames means silence`() {
        val text = "[dm] 8.000s audren: rendered 12000 frames, 0 of them not silent\n" +
            "[dm] 9.000s [RED] audren: SDK OpenAudioRenderer failed 0x1"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(false, result.sounding)
        assertEquals(false, result.errors[0].sounding)
    }

    @Test
    fun `an error before any rendered line does not know what was sounding`() {
        val text = "[dm] 1.000s [RED] audren: SDK OpenAudioRenderer failed 0x1\n" +
            "[dm] 2.000s audren: rendered 100 frames, 50 of them not silent"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(null, result.errors[0].sounding)
        assertEquals(true, result.sounding)
    }

    @Test
    fun `a line without a timestamp inherits the last time seen`() {
        val text = "[dm] 2.000s audren: rendered 100 frames, 10 of them not silent\n" +
            "[RED] audren: no DeviceSink in the command list: the game will have no sound"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(1, result.errors.size)
        assertEquals(startedAt + 2_000L, result.errors[0].at)
    }

    @Test
    fun `a line without any timestamp uses the start time`() {
        val text = "[RED] audren: SDK OpenAudioRenderer failed 0x1"
        val result = AudioErrorScanner.scan(text, startedAt)
        assertEquals(startedAt, result.errors[0].at)
    }

    // ---- La sesión: la pausa sin reanudar ----

    @Test
    fun `a pause followed by a resume leaves nothing unresumed`() {
        val events = listOf(
            event(1000L, AudioSessionEventKind.PAUSED),
            event(2000L, AudioSessionEventKind.RESUMED),
        )
        assertNull(AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `a lone pause is unresumed`() {
        val events = listOf(event(1000L, AudioSessionEventKind.PAUSED))
        assertEquals(event(1000L, AudioSessionEventKind.PAUSED),
            AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `a screen lock without a resume is unresumed`() {
        val events = listOf(
            event(1000L, AudioSessionEventKind.SCREEN_OFF),
            event(1500L, AudioSessionEventKind.SCREEN_ON),
        )
        assertEquals(event(1000L, AudioSessionEventKind.SCREEN_OFF),
            AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `a lock then an unlock then a resume leaves nothing unresumed`() {
        val events = listOf(
            event(1000L, AudioSessionEventKind.SCREEN_OFF),
            event(1500L, AudioSessionEventKind.SCREEN_ON),
            event(1600L, AudioSessionEventKind.RESUMED),
        )
        assertNull(AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `a clean exit closes the pause`() {
        val events = listOf(
            event(1000L, AudioSessionEventKind.PAUSED),
            event(2000L, AudioSessionEventKind.ENDED),
        )
        assertNull(AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `the last pause wins when there are several`() {
        val events = listOf(
            event(1000L, AudioSessionEventKind.PAUSED),
            event(2000L, AudioSessionEventKind.SCREEN_OFF),
            event(3000L, AudioSessionEventKind.RESUMED),
            event(4000L, AudioSessionEventKind.PAUSED),
        )
        assertEquals(event(4000L, AudioSessionEventKind.PAUSED),
            AudioSessionLog.unresumedPauseSince(events, 0L))
    }

    @Test
    fun `events before the start are ignored`() {
        val events = listOf(
            event(100L, AudioSessionEventKind.PAUSED),
            event(200L, AudioSessionEventKind.RESUMED),
            event(1500L, AudioSessionEventKind.PAUSED),
        )
        assertEquals(event(1500L, AudioSessionEventKind.PAUSED),
            AudioSessionLog.unresumedPauseSince(events, 1000L))
        assertNull(AudioSessionLog.unresumedPauseSince(events, 2000L))
    }

    @Test
    fun `no events means no unresumed pause`() {
        assertNull(AudioSessionLog.unresumedPauseSince(emptyList(), 0L))
    }

    // ---- El registro por juego ----

    @Test
    fun `new errors go first and duplicates in one batch collapse`() {
        val log = AudioErrorLog("0100ab0000010000").withErrors(listOf(
            error(1000L, AudioErrorKind.NO_SOUND, "no DeviceSink"),
            error(1000L, AudioErrorKind.NO_SOUND, "no DeviceSink"),
            error(2000L, AudioErrorKind.RENDERER_OPEN_FAILED, "failed"),
        ))
        assertEquals(2, log.errors.size)
        assertEquals(2000L, log.errors[0].at)
        assertEquals(1000L, log.errors[1].at)
    }

    @Test
    fun `the log keeps at most twenty errors`() {
        val batch = (1..25).map { i ->
            error(1000L * i, AudioErrorKind.NO_SOUND, "error $i")
        }
        val log = AudioErrorLog("0100ab0000010000").withErrors(batch)
        assertEquals(20, log.errors.size)
        assertEquals(25_000L, log.errors[0].at)
        assertEquals(6_000L, log.errors[19].at)
    }

    @Test
    fun `an empty log is empty and clearing empties it`() {
        val log = AudioErrorLog("0100ab0000010000")
        assertTrue(log.isEmpty)
        val filled = log.withErrors(listOf(error(1000L, AudioErrorKind.NO_SOUND, "x")))
        assertFalse(filled.isEmpty)
        assertTrue(filled.cleared().isEmpty)
    }

    @Test
    fun `the log survives a JSON round trip including sounding`() {
        val log = AudioErrorLog("0100ab0000010000").withErrors(listOf(
            error(1000L, AudioErrorKind.NO_SOUND, "no DeviceSink", true),
            error(2000L, AudioErrorKind.DEVICE_STALL, "no callback", false),
            error(3000L, AudioErrorKind.RESUME_FAILED, "refuses", null),
        ))
        val decoded = AudioErrorLogJson.decode(AudioErrorLogJson.encode(log))
        assertEquals("0100ab0000010000", decoded.titleId)
        assertEquals(3, decoded.errors.size)
        // El registro ordena de más nuevo a más viejo: 3000, 2000, 1000.
        assertNull(decoded.errors[0].sounding)
        assertEquals(false, decoded.errors[1].sounding)
        assertEquals(true, decoded.errors[2].sounding)
        assertEquals(AudioErrorKind.DEVICE_STALL, decoded.errors[1].kind)
    }

    @Test
    fun `decoding a broken log gives an empty log`() {
        val decoded = AudioErrorLogJson.decode(JSONObject())
        assertEquals("", decoded.titleId)
        assertTrue(decoded.errors.isEmpty())
    }

    @Test
    fun `decoding skips entries with an unknown kind`() {
        val item = JSONObject()
            .put("at", 1000L)
            .put("kind", "KIND_THAT_DOES_NOT_EXIST")
            .put("detail", "x")
        val json = JSONObject()
            .put("title", "0100ab0000010000")
            .put("errors", org.json.JSONArray().put(item))
        val decoded = AudioErrorLogJson.decode(json)
        assertTrue(decoded.errors.isEmpty())
    }

    @Test
    fun `session event keys round trip`() {
        for (kind in AudioSessionEventKind.values()) {
            assertEquals(kind, AudioSessionEventKind.fromKey(kind.key))
        }
        assertNull(AudioSessionEventKind.fromKey("not_a_key"))
    }
}
