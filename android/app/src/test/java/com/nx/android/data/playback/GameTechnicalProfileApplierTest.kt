package com.nx.android.data.playback

import com.nx.android.domain.AudioSettings
import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.PresentationMode
import com.nx.android.domain.ResolutionScale
import com.nx.android.domain.ShaderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GameTechnicalProfileApplierTest {

    @Test
    fun `applying a profile writes the pack rows and keeps the others`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "settings.txt").writeText("overlay=1\nrumble=1\n")
            File(pack, "env.txt").writeText("# profile row\nDM_LANG=en-US\nDM_ROOT=/sdcard/x\n")

            val profile = GameTechnicalProfile.recommended(TITLE_ONE)
                .withPreset(GameProfilePreset.BALANCED)

            assertTrue(GameTechnicalProfileApplier.apply(pack, profile))

            val settings = File(pack, "settings.txt").readText()
            assertTrue(settings.contains("fps_target=60"))
            assertTrue(settings.contains("fps_pin=60"))
            assertTrue(settings.contains("stretch=0"))
            assertTrue(settings.contains("overlay=1"))
            assertTrue(settings.contains("rumble=1"))

            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("DM_DYN_SCALE=medium"))
            // Balanced follows the profile's shaders: no warm-up row.
            assertFalse(env.contains("DM_VK_COMPUTE_WARM_MAX"))
            // Balanced has no advanced features: no turbo row.
            assertFalse(env.contains("DM_GPU_TURBO"))
            assertTrue(env.contains("# profile row"))
            assertTrue(env.contains("DM_LANG=en-US"))
            assertTrue(env.contains("DM_ROOT=/sdcard/x"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `quality writes full resolution, no fps cap, warm shaders and turbo`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            val profile = GameTechnicalProfile.recommended(TITLE_ONE)
                .withPreset(GameProfilePreset.QUALITY)

            assertTrue(GameTechnicalProfileApplier.apply(pack, profile))

            val settings = File(pack, "settings.txt").readText()
            assertTrue(settings.contains("fps_target=0"))
            assertTrue(settings.contains("fps_pin=0"))
            assertTrue(settings.contains("stretch=0"))

            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("DM_DYN_SCALE=0"))
            assertTrue(env.contains("DM_VK_COMPUTE_WARM_MAX=256"))
            assertTrue(env.contains("DM_GPU_TURBO=auto"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `re-applying replaces the owned rows instead of duplicating them`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            val balanced = GameTechnicalProfile.recommended(TITLE_ONE)
                .withPreset(GameProfilePreset.BALANCED)
            val compat = GameTechnicalProfile.recommended(TITLE_ONE)
                .withPreset(GameProfilePreset.COMPATIBILITY)
                .copy(presentationMode = PresentationMode.FILL)

            GameTechnicalProfileApplier.apply(pack, balanced)
            GameTechnicalProfileApplier.apply(pack, compat)

            val settings = File(pack, "settings.txt").readText()
            assertEquals(1, settings.split("fps_target=").size - 1)
            assertEquals(1, settings.split("fps_pin=").size - 1)
            assertEquals(1, settings.split("stretch=").size - 1)
            assertTrue(settings.contains("fps_target=30"))
            assertTrue(settings.contains("stretch=1"))

            val env = File(pack, "env.txt").readText()
            assertEquals(1, env.split("DM_DYN_SCALE=").size - 1)
            assertTrue(env.contains("DM_DYN_SCALE=low"))
            assertTrue(env.contains("DM_VK_COMPUTE_WARM_MAX=0"))
            assertFalse(env.contains("DM_GPU_TURBO"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `applying to a missing pack fails quietly`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val missing = File(root, "no-such-pack")
            assertFalse(GameTechnicalProfileApplier.apply(missing, GameTechnicalProfile.recommended(TITLE_ONE)))
            assertFalse(missing.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `the pack rows read back what was written`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            val profile = GameTechnicalProfile.recommended(TITLE_ONE)
                .withPreset(GameProfilePreset.BALANCED)
                .copy(presentationMode = PresentationMode.FILL)

            assertNull(GameTechnicalProfileApplier.readFpsLimit(pack))
            assertNull(GameTechnicalProfileApplier.readDynScale(pack))
            assertFalse(GameTechnicalProfileApplier.readStretch(pack))

            GameTechnicalProfileApplier.apply(pack, profile)

            assertEquals(60, GameTechnicalProfileApplier.readFpsLimit(pack))
            assertEquals(ResolutionScale.MEDIUM, GameTechnicalProfileApplier.readDynScale(pack))
            assertTrue(GameTechnicalProfileApplier.readStretch(pack))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `the fps pin follows the limit`() {
        assertEquals(0, GameTechnicalProfileApplier.fpsPinFor(0))
        assertEquals(30, GameTechnicalProfileApplier.fpsPinFor(30))
        assertEquals(60, GameTechnicalProfileApplier.fpsPinFor(60))
        assertEquals(0, GameTechnicalProfileApplier.fpsPinFor(999))
    }

    @Test
    fun `a profile row in env still counts when settings has none`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText("DM_FPS_TARGET=30\nDM_DYN_SCALE=high\n")

            assertEquals(30, GameTechnicalProfileApplier.readFpsLimit(pack))
            assertEquals(ResolutionScale.HIGH, GameTechnicalProfileApplier.readDynScale(pack))
        } finally {
            root.deleteRecursively()
        }
    }

    // ---- Fase 10 de "Fases 1 a 10": el audio ----

    @Test
    fun `applying audio settings writes the two renderer rows and reads them back`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            val profile = GameTechnicalProfile.recommended(TITLE_ONE).copy(
                audio = AudioSettings(volumePercent = 75, audrenCatchupFrames = 200, movieAudioSlots = 8))

            assertTrue(GameTechnicalProfileApplier.apply(pack, profile))

            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("DM_AUDREN_CATCHUP_FRAMES=200"))
            assertTrue(env.contains("DM_MOVIE_AUDIO_SLOTS=8"))
            // El volumen se guarda en el perfil, no en env.txt: el host
            // no tiene ninguna fila de volumen por juego.
            assertFalse(env.contains("VOLUME"))
            assertEquals(200, GameTechnicalProfileApplier.readAudrenCatchupFrames(pack))
            assertEquals(8, GameTechnicalProfileApplier.readMovieAudioSlots(pack))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `audio rows are absent when unset and re-applying does not duplicate them`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText(
                "# profile row\nDM_LANG=en-US\nDM_AUDREN_CATCHUP_FRAMES=50\nDM_MOVIE_AUDIO_SLOTS=4\n")
            val unset = GameTechnicalProfile.recommended(TITLE_ONE)
            val set = unset.copy(
                audio = AudioSettings(audrenCatchupFrames = 200, movieAudioSlots = 8))

            GameTechnicalProfileApplier.apply(pack, unset)
            val envUnset = File(pack, "env.txt").readText()
            assertFalse(envUnset.contains("DM_AUDREN_CATCHUP_FRAMES"))
            assertFalse(envUnset.contains("DM_MOVIE_AUDIO_SLOTS"))
            assertTrue(envUnset.contains("DM_LANG=en-US"))
            assertNull(GameTechnicalProfileApplier.readAudrenCatchupFrames(pack))
            assertNull(GameTechnicalProfileApplier.readMovieAudioSlots(pack))

            GameTechnicalProfileApplier.apply(pack, set)
            GameTechnicalProfileApplier.apply(pack, set)
            val envSet = File(pack, "env.txt").readText()
            assertEquals(1, envSet.split("DM_AUDREN_CATCHUP_FRAMES=").size - 1)
            assertEquals(1, envSet.split("DM_MOVIE_AUDIO_SLOTS=").size - 1)
            assertTrue(envSet.contains("DM_AUDREN_CATCHUP_FRAMES=200"))
            assertTrue(envSet.contains("DM_MOVIE_AUDIO_SLOTS=8"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `reading audio rows out of range gives null`() {
        val root = Files.createTempDirectory("nx2a-game-profile").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText(
                "DM_AUDREN_CATCHUP_FRAMES=99999\nDM_MOVIE_AUDIO_SLOTS=2\n")

            assertNull(GameTechnicalProfileApplier.readAudrenCatchupFrames(pack))
            assertNull(GameTechnicalProfileApplier.readMovieAudioSlots(pack))

            File(pack, "env.txt").writeText("DM_AUDREN_CATCHUP_FRAMES=abc\n")
            assertNull(GameTechnicalProfileApplier.readAudrenCatchupFrames(pack))
        } finally {
            root.deleteRecursively()
        }
    }

    private companion object {
        const val TITLE_ONE = "0100000000010000"
    }
}

