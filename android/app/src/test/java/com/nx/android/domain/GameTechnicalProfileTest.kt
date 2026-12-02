package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameTechnicalProfileTest {

    @Test
    fun `the recommended profile is the compatibility preset`() {
        val p = GameTechnicalProfile.recommended(TITLE_ONE, "1.2.1")

        assertEquals(TITLE_ONE, p.titleId)
        assertEquals("1.2.1", p.gameVersion)
        assertEquals(GameProfilePreset.COMPATIBILITY, p.preset)
        assertEquals(ResolutionScale.LOW, p.resolutionScale)
        assertEquals(30, p.fpsLimit)
        assertEquals(PresentationMode.FIT, p.presentationMode)
        assertEquals(ShaderMode.ON_DEMAND, p.shaderMode)
        assertTrue(p.shaderCache)
        assertTrue(p.vulkan11Fallback)
        assertFalse(p.advancedFeatures)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, p.touchProfile)
        assertEquals(0L, p.modifiedAt)
        assertNull(p.lastWorking)
    }

    @Test
    fun `the three presets have concrete and different values`() {
        val base = GameTechnicalProfile.recommended(TITLE_ONE)

        val compat = base.withPreset(GameProfilePreset.COMPATIBILITY)
        assertEquals(ResolutionScale.LOW, compat.resolutionScale)
        assertEquals(30, compat.fpsLimit)
        assertEquals(ShaderMode.ON_DEMAND, compat.shaderMode)
        assertTrue(compat.vulkan11Fallback)
        assertFalse(compat.advancedFeatures)

        val balanced = base.withPreset(GameProfilePreset.BALANCED)
        assertEquals(ResolutionScale.MEDIUM, balanced.resolutionScale)
        assertEquals(60, balanced.fpsLimit)
        assertEquals(ShaderMode.FOLLOW, balanced.shaderMode)
        assertFalse(balanced.vulkan11Fallback)
        assertFalse(balanced.advancedFeatures)

        val quality = base.withPreset(GameProfilePreset.QUALITY)
        assertEquals(ResolutionScale.OFF, quality.resolutionScale)
        assertEquals(0, quality.fpsLimit)
        assertEquals(ShaderMode.PRELOAD, quality.shaderMode)
        assertFalse(quality.vulkan11Fallback)
        assertTrue(quality.advancedFeatures)

        // Each preset differs from the other two on at least one value.
        assertTrue(compat.fpsLimit != balanced.fpsLimit && balanced.fpsLimit != quality.fpsLimit)
        assertTrue(compat.resolutionScale != balanced.resolutionScale)
        assertTrue(balanced.resolutionScale != quality.resolutionScale)
    }

    @Test
    fun `a preset keeps the identity and the last working snapshot`() {
        val working = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.QUALITY)
        val base = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0").copy(lastWorking = working)

        val changed = base.withPreset(GameProfilePreset.BALANCED)

        assertEquals(TITLE_ONE, changed.titleId)
        assertEquals("1.0.0", changed.gameVersion)
        assertEquals(GameProfilePreset.BALANCED, changed.preset)
        assertEquals(working, changed.lastWorking)
    }

    @Test
    fun `decoding an old incomplete profile fills the missing fields with safe values`() {
        // A profile saved before the new fields existed: only title and fps.
        val old = JSONObject().put("title", TITLE_ONE).put("fps", 60)

        val decoded = GameTechnicalProfileJson.decode(old)

        assertEquals(TITLE_ONE, decoded.titleId)
        assertEquals(60, decoded.fpsLimit)
        assertEquals(GameProfilePreset.COMPATIBILITY, decoded.preset)
        assertEquals(ResolutionScale.LOW, decoded.resolutionScale)
        assertEquals(PresentationMode.FIT, decoded.presentationMode)
        assertEquals(ShaderMode.ON_DEMAND, decoded.shaderMode)
        assertTrue(decoded.shaderCache)
        assertTrue(decoded.vulkan11Fallback)
        assertFalse(decoded.advancedFeatures)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, decoded.touchProfile)
        assertEquals(0L, decoded.modifiedAt)
        assertNull(decoded.lastWorking)
    }

    @Test
    fun `an invalid profile falls back to safe values instead of failing`() {
        val broken = JSONObject()
            .put("title", TITLE_ONE)
            .put("preset", "ULTRA")
            .put("res", "HUGE")
            .put("fps", 999)
            .put("present", "SIDEWAYS")
            .put("shader", "MAGIC")
            .put("touch", "noexiste")

        val decoded = GameTechnicalProfileJson.decode(broken)

        assertEquals(GameProfilePreset.COMPATIBILITY, decoded.preset)
        assertEquals(ResolutionScale.LOW, decoded.resolutionScale)
        assertEquals(30, decoded.fpsLimit)
        assertEquals(PresentationMode.FIT, decoded.presentationMode)
        assertEquals(ShaderMode.ON_DEMAND, decoded.shaderMode)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, decoded.touchProfile)
    }

    @Test
    fun `garbage JSON decodes to the recommended profile`() {
        val decoded = GameTechnicalProfileJson.decode(JSONObject().put("title", TITLE_ONE).put("fps", "fast"))

        assertEquals(GameProfilePreset.COMPATIBILITY, decoded.preset)
        assertEquals(30, decoded.fpsLimit)
    }

    @Test
    fun `the last working snapshot round-trips one level deep`() {
        val working = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.QUALITY)
        val profile = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0").copy(lastWorking = working)

        val decoded = GameTechnicalProfileJson.decode(GameTechnicalProfileJson.encode(profile))

        assertEquals(GameProfilePreset.QUALITY, decoded.lastWorking?.preset)
        assertEquals(0, decoded.lastWorking?.fpsLimit)
        // The snapshot inside the snapshot is dropped: it never nests.
        assertNull(decoded.lastWorking?.lastWorking)
    }

    @Test
    fun `touch profiles only accept the packs that exist`() {
        assertTrue(GameTechnicalProfile.validTouchProfile(GameTechnicalProfile.TOUCH_AUTO))
        assertTrue(GameTechnicalProfile.validTouchProfile(GameTechnicalProfile.TOUCH_ERGO))
        assertTrue(GameTechnicalProfile.validTouchProfile(GameTechnicalProfile.TOUCH_UNI2CELES))
        assertTrue(GameTechnicalProfile.validTouchProfile("smbwonder"))
        assertTrue(GameTechnicalProfile.validTouchProfile("zeldatotk"))
        assertFalse(GameTechnicalProfile.validTouchProfile("noexiste"))
        assertFalse(GameTechnicalProfile.validTouchProfile(""))
    }

    @Test
    fun `two games keep different configs and editing one leaves the other alone`() {
        val map = GameTechnicalProfileMap()
        map.put(GameTechnicalProfile.recommended(TITLE_ONE, "1.2.1").withPreset(GameProfilePreset.QUALITY))
        map.put(GameTechnicalProfile.recommended(TITLE_TWO, "2.0.0").withPreset(GameProfilePreset.COMPATIBILITY))

        // Change one game: preset, fps limit and touch profile.
        val one = map.get(TITLE_ONE)!!
        map.put(one.copy(fpsLimit = 30, touchProfile = GameTechnicalProfile.TOUCH_ERGO))

        // Through a save/load round-trip, as the repository does it.
        val reloaded = GameTechnicalProfileMap().also { it.load(map.toJson()) }

        val oneAfter = reloaded.get(TITLE_ONE)!!
        assertEquals(GameProfilePreset.QUALITY, oneAfter.preset)
        assertEquals(30, oneAfter.fpsLimit)
        assertEquals(GameTechnicalProfile.TOUCH_ERGO, oneAfter.touchProfile)
        assertEquals("1.2.1", oneAfter.gameVersion)

        val twoAfter = reloaded.get(TITLE_TWO)!!
        assertEquals(GameProfilePreset.COMPATIBILITY, twoAfter.preset)
        assertEquals(30, twoAfter.fpsLimit)
        assertEquals(ResolutionScale.LOW, twoAfter.resolutionScale)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, twoAfter.touchProfile)
        assertEquals("2.0.0", twoAfter.gameVersion)
    }

    @Test
    fun `a broken entry does not take the other games down with it`() {
        val root = JSONObject()
        root.put(TITLE_ONE, GameTechnicalProfileJson.encode(
            GameTechnicalProfile.recommended(TITLE_ONE).withPreset(GameProfilePreset.QUALITY)))
        root.put(TITLE_TWO, "not an object")
        root.put("0100000000018000", JSONObject().put("title", "0100000000018000").put("fps", 999))

        val map = GameTechnicalProfileMap().also { it.load(root.toString()) }

        assertEquals(GameProfilePreset.QUALITY, map.get(TITLE_ONE)?.preset)
        // The entry that is not an object is skipped; the one with a bad fps is safe.
        assertNull(map.get(TITLE_TWO))
        assertEquals(30, map.get("0100000000018000")?.fpsLimit)
        assertEquals(GameProfilePreset.COMPATIBILITY, map.get("0100000000018000")?.preset)
    }

    @Test
    fun `garbage at the top level loads as no profiles at all`() {
        val map = GameTechnicalProfileMap().also { it.load("{not json") }

        assertFalse(map.has(TITLE_ONE))
        assertTrue(map.keys().isEmpty())
    }

    @Test
    fun `the resolution scale and shader mode map to the host rows`() {
        assertEquals("0", ResolutionScale.OFF.dynScaleValue)
        assertEquals("low", ResolutionScale.LOW.dynScaleValue)
        assertEquals("medium", ResolutionScale.MEDIUM.dynScaleValue)
        assertEquals("high", ResolutionScale.HIGH.dynScaleValue)

        assertNull(ShaderMode.FOLLOW.warmMaxValue)
        assertEquals(256, ShaderMode.PRELOAD.warmMaxValue)
        assertEquals(0, ShaderMode.ON_DEMAND.warmMaxValue)
    }

    // Fase 2: el recomendado con un preajuste pedido (el del teléfono).
    @Test
    fun `the recommended profile takes the requested preset`() {
        val quality = GameTechnicalProfile.recommended(TITLE_ONE, "1.2.1", GameProfilePreset.QUALITY)

        assertEquals(TITLE_ONE, quality.titleId)
        assertEquals("1.2.1", quality.gameVersion)
        assertEquals(GameProfilePreset.QUALITY, quality.preset)
        assertEquals(ResolutionScale.OFF, quality.resolutionScale)
        assertEquals(0, quality.fpsLimit)
        assertEquals(ShaderMode.PRELOAD, quality.shaderMode)
        assertTrue(quality.advancedFeatures)
        assertNull(quality.lastWorking)
    }

    @Test
    fun `the recommended profile has no saved quality or experimental setup`() {
        val p = GameTechnicalProfile.recommended(TITLE_ONE, "1.2.1")

        assertNull(p.quality)
        assertNull(p.experimental)
    }

    @Test
    fun `the quality and experimental setups round-trip one level deep`() {
        val quality = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.QUALITY)
        val experimental = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.BALANCED).copy(fpsLimit = 30)
        val profile = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .copy(quality = quality, experimental = experimental)

        val decoded = GameTechnicalProfileJson.decode(GameTechnicalProfileJson.encode(profile))

        assertEquals(GameProfilePreset.QUALITY, decoded.quality?.preset)
        assertEquals(0, decoded.quality?.fpsLimit)
        assertNull(decoded.quality?.quality)
        assertNull(decoded.quality?.experimental)
        assertNull(decoded.quality?.lastWorking)
        assertEquals(GameProfilePreset.BALANCED, decoded.experimental?.preset)
        assertEquals(30, decoded.experimental?.fpsLimit)
        assertNull(decoded.experimental?.quality)
        assertNull(decoded.experimental?.experimental)
        assertNull(decoded.experimental?.lastWorking)
        // The current settings stay the recommended ones.
        assertEquals(GameProfilePreset.COMPATIBILITY, decoded.preset)
    }

    @Test
    fun `an old profile without the new slots decodes with empty slots`() {
        val old = JSONObject().put("title", TITLE_ONE).put("fps", 60)

        val decoded = GameTechnicalProfileJson.decode(old)

        assertNull(decoded.quality)
        assertNull(decoded.experimental)
        assertNull(decoded.lastWorking)
    }

    @Test
    fun `sanitized flattens nested saved setups instead of keeping them`() {
        val nested = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.QUALITY)
            .copy(experimental = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0"))
        val profile = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .copy(experimental = nested, quality = nested)

        val cleaned = profile.sanitized()

        assertNull(cleaned.experimental?.experimental)
        assertNull(cleaned.experimental?.quality)
        assertNull(cleaned.experimental?.lastWorking)
        assertNull(cleaned.quality?.experimental)
        assertNull(cleaned.quality?.quality)
        assertNull(cleaned.quality?.lastWorking)
        assertEquals(GameProfilePreset.QUALITY, cleaned.experimental?.preset)
    }

    @Test
    fun `a preset keeps the saved quality and experimental setups`() {
        val quality = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.QUALITY)
        val experimental = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .withPreset(GameProfilePreset.BALANCED)
        val base = GameTechnicalProfile.recommended(TITLE_ONE, "1.0.0")
            .copy(quality = quality, experimental = experimental)

        val changed = base.withPreset(GameProfilePreset.COMPATIBILITY)

        assertEquals(quality, changed.quality)
        assertEquals(experimental, changed.experimental)
    }

    @Test
    fun `the recommended profile without a preset is still compatibility`() {
        val p = GameTechnicalProfile.recommended(TITLE_ONE, "1.2.1")

        assertEquals(GameProfilePreset.COMPATIBILITY, p.preset)
        assertEquals(ResolutionScale.LOW, p.resolutionScale)
        assertEquals(30, p.fpsLimit)
    }

    private companion object {
        const val TITLE_ONE = "0100000000010000"
        const val TITLE_TWO = "010015100B514000"
    }
}
