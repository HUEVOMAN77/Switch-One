package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas de los ajustes de audio por juego (Fase 10 de "Fases 1 a
 * 10"): los topes, el valor por defecto y la supervivencia en el JSON del
 * perfil técnico. Trazadas a mano contra [AudioSettings] y
 * [GameTechnicalProfileJson]: el volumen se guarda por juego aunque el
 * host todavía no lo lea; los dos ajustes del renderizador son las dos
 * filas reales con ámbito de perfil (`DM_AUDREN_CATCHUP_FRAMES` y
 * `DM_MOVIE_AUDIO_SLOTS`).
 */
class AudioSettingsTest {

    private val titleId = "0100ab0000010000"

    // ---- Los valores por defecto ----

    @Test
    fun `a new audio setting is full volume with the host defaults`() {
        val audio = AudioSettings()
        assertEquals(100, audio.volumePercent)
        assertNull(audio.audrenCatchupFrames)
        assertNull(audio.movieAudioSlots)
    }

    // ---- El volumen ----

    @Test
    fun `the volume clamps to 0 and 100`() {
        assertEquals(100, AudioSettings(volumePercent = 150).sanitized().volumePercent)
        assertEquals(0, AudioSettings(volumePercent = -5).sanitized().volumePercent)
        assertEquals(0, AudioSettings(volumePercent = 0).sanitized().volumePercent)
        assertEquals(100, AudioSettings(volumePercent = 100).sanitized().volumePercent)
    }

    @Test
    fun `the volume options go from 0 to 100 in steps of 5`() {
        assertEquals(0, AudioSettings.VOLUME_OPTIONS.first())
        assertEquals(100, AudioSettings.VOLUME_OPTIONS.last())
        assertEquals(21, AudioSettings.VOLUME_OPTIONS.size)
        assertTrue(AudioSettings.VOLUME_OPTIONS.contains(50))
    }

    // ---- Los fotogramas de recuperación ----

    @Test
    fun `the catch-up frames clamp to 0 and 1000`() {
        assertEquals(1000, AudioSettings(audrenCatchupFrames = 2000).sanitized().audrenCatchupFrames)
        assertEquals(0, AudioSettings(audrenCatchupFrames = -1).sanitized().audrenCatchupFrames)
        assertEquals(200, AudioSettings(audrenCatchupFrames = 200).sanitized().audrenCatchupFrames)
    }

    @Test
    fun `the catch-up options include the value Fire Emblem uses`() {
        assertTrue(AudioSettings.CATCHUP_OPTIONS.contains(200))
        assertEquals(0, AudioSettings.CATCHUP_OPTIONS.first())
        assertEquals(1000, AudioSettings.CATCHUP_OPTIONS.last())
    }

    // ---- Los búferes de audio de los vídeos ----

    @Test
    fun `the movie audio slots clamp to 4 and 64`() {
        assertEquals(64, AudioSettings(movieAudioSlots = 100).sanitized().movieAudioSlots)
        assertEquals(4, AudioSettings(movieAudioSlots = 2).sanitized().movieAudioSlots)
        assertEquals(8, AudioSettings(movieAudioSlots = 8).sanitized().movieAudioSlots)
    }

    // ---- El JSON ----

    @Test
    fun `the audio settings survive a JSON round trip`() {
        val audio = AudioSettings(volumePercent = 75, audrenCatchupFrames = 200, movieAudioSlots = 8)
        val decoded = AudioSettings.decode(audio.encode())
        assertEquals(75, decoded.volumePercent)
        assertEquals(200, decoded.audrenCatchupFrames)
        assertEquals(8, decoded.movieAudioSlots)
    }

    @Test
    fun `decoding an empty object keeps the defaults`() {
        val decoded = AudioSettings.decode(JSONObject())
        assertEquals(100, decoded.volumePercent)
        assertNull(decoded.audrenCatchupFrames)
        assertNull(decoded.movieAudioSlots)
    }

    @Test
    fun `decoding out-of-range values clamps them`() {
        val json = JSONObject()
            .put("vol", 250)
            .put("catch", 5000)
            .put("mslots", 1)
        val decoded = AudioSettings.decode(json)
        assertEquals(100, decoded.volumePercent)
        assertEquals(1000, decoded.audrenCatchupFrames)
        assertEquals(4, decoded.movieAudioSlots)
    }

    @Test
    fun `decoding ignores unknown keys`() {
        val json = JSONObject()
            .put("vol", 60)
            .put("latencyMs", 20)
            .put("sampleRate", 44100)
        val decoded = AudioSettings.decode(json)
        assertEquals(60, decoded.volumePercent)
        assertNull(decoded.audrenCatchupFrames)
        assertNull(decoded.movieAudioSlots)
    }

    @Test
    fun `decoding negative catch-up or slots means unset`() {
        val json = JSONObject()
            .put("catch", -1)
            .put("mslots", -1)
        val decoded = AudioSettings.decode(json)
        assertNull(decoded.audrenCatchupFrames)
        assertNull(decoded.movieAudioSlots)
    }

    // ---- El perfil técnico ----

    @Test
    fun `the audio settings survive a profile JSON round trip`() {
        val profile = GameTechnicalProfile.recommended(titleId).copy(
            audio = AudioSettings(volumePercent = 75, audrenCatchupFrames = 200, movieAudioSlots = 8))
        val decoded = GameTechnicalProfileJson.decode(GameTechnicalProfileJson.encode(profile))
        assertEquals(75, decoded.audio.volumePercent)
        assertEquals(200, decoded.audio.audrenCatchupFrames)
        assertEquals(8, decoded.audio.movieAudioSlots)
    }

    @Test
    fun `a profile saved before audio keeps the audio defaults`() {
        val json = GameTechnicalProfileJson.encode(GameTechnicalProfile.recommended(titleId))
        json.remove("audio")
        val decoded = GameTechnicalProfileJson.decode(json)
        assertEquals(100, decoded.audio.volumePercent)
        assertNull(decoded.audio.audrenCatchupFrames)
        assertNull(decoded.audio.movieAudioSlots)
    }

    @Test
    fun `a preset keeps the audio settings`() {
        val profile = GameTechnicalProfile.recommended(titleId).copy(
            audio = AudioSettings(volumePercent = 50, audrenCatchupFrames = 100, movieAudioSlots = 16))
        val changed = profile.withPreset(GameProfilePreset.QUALITY)
        assertEquals(50, changed.audio.volumePercent)
        assertEquals(100, changed.audio.audrenCatchupFrames)
        assertEquals(16, changed.audio.movieAudioSlots)
    }

    @Test
    fun `the recommended profile resets the audio to the defaults`() {
        val profile = GameTechnicalProfile.recommended(titleId)
        assertEquals(100, profile.audio.volumePercent)
        assertNull(profile.audio.audrenCatchupFrames)
        assertNull(profile.audio.movieAudioSlots)
    }

    @Test
    fun `sanitizing a profile clamps its audio`() {
        val profile = GameTechnicalProfile.recommended(titleId).copy(
            audio = AudioSettings(volumePercent = 250, audrenCatchupFrames = 5000, movieAudioSlots = 1))
        val clean = profile.sanitized()
        assertEquals(100, clean.audio.volumePercent)
        assertEquals(1000, clean.audio.audrenCatchupFrames)
        assertEquals(4, clean.audio.movieAudioSlots)
    }

    @Test
    fun `the audio env keys are the two real profile rows`() {
        assertEquals("DM_AUDREN_CATCHUP_FRAMES", AudioSettings.CATCHUP_ENV_KEY)
        assertEquals("DM_MOVIE_AUDIO_SLOTS", AudioSettings.MOVIE_SLOTS_ENV_KEY)
    }

    @Test
    fun `the audio validity helpers accept null and the ranges`() {
        assertTrue(AudioSettings.validVolume(0))
        assertTrue(AudioSettings.validVolume(100))
        assertFalse(AudioSettings.validVolume(101))
        assertFalse(AudioSettings.validVolume(-1))
        assertTrue(AudioSettings.validCatchupFrames(null))
        assertTrue(AudioSettings.validCatchupFrames(200))
        assertFalse(AudioSettings.validCatchupFrames(1001))
        assertTrue(AudioSettings.validMovieAudioSlots(null))
        assertTrue(AudioSettings.validMovieAudioSlots(8))
        assertFalse(AudioSettings.validMovieAudioSlots(3))
        assertFalse(AudioSettings.validMovieAudioSlots(65))
    }
}
