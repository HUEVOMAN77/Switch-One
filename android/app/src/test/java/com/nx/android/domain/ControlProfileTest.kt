package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlProfileTest {

    // ---- El tema efectivo ----

    @Test
    fun `automatic picks uni2celes for UNDER NIGHT`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_UNI2CELES,
            TouchTheme.effectiveTheme(
                GameTechnicalProfile.TOUCH_AUTO, TouchTheme.UNDER_NIGHT_TITLE_ID))
    }

    @Test
    fun `automatic picks uni2celes for UNDER NIGHT even in lowercase`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_UNI2CELES,
            TouchTheme.effectiveTheme(
                GameTechnicalProfile.TOUCH_AUTO, "0100bd401d18a000"))
    }

    @Test
    fun `automatic picks ergo for any other game`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_ERGO,
            TouchTheme.effectiveTheme(GameTechnicalProfile.TOUCH_AUTO, "0100000000010000"))
    }

    @Test
    fun `a saved ergo choice wins even for UNDER NIGHT`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_ERGO,
            TouchTheme.effectiveTheme(
                GameTechnicalProfile.TOUCH_ERGO, TouchTheme.UNDER_NIGHT_TITLE_ID))
    }

    @Test
    fun `a saved uni2celes choice wins for any other game`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_UNI2CELES,
            TouchTheme.effectiveTheme(
                GameTechnicalProfile.TOUCH_UNI2CELES, "0100000000010000"))
    }

    @Test
    fun `an invalid choice falls back to automatic`() {
        assertEquals(
            GameTechnicalProfile.TOUCH_ERGO,
            TouchTheme.effectiveTheme("noexiste", "0100000000010000"))
        assertEquals(
            GameTechnicalProfile.TOUCH_UNI2CELES,
            TouchTheme.effectiveTheme("noexiste", TouchTheme.UNDER_NIGHT_TITLE_ID))
    }

    @Test
    fun `a saved per game pack wins`() {
        assertEquals(
            "smbwonder",
            TouchTheme.effectiveTheme("smbwonder", "0100000000010000"))
    }

    // ---- El editor de posición y tamaño ----

    @Test
    fun `an untouched button is the theme as it comes`() {
        val layout = TouchLayout()
        assertTrue(layout.adjust(TouchButton.A).isDefault)
        assertTrue(layout.adjustments.isEmpty())
    }

    @Test
    fun `offsets and scale clamp to their limits`() {
        val adjust = TouchButtonAdjust(200, -200, 300).sanitized()
        assertEquals(80, adjust.offsetXdp)
        assertEquals(-80, adjust.offsetYdp)
        assertEquals(150, adjust.scalePercent)
        val low = TouchButtonAdjust(0, 0, 10).sanitized()
        assertEquals(50, low.scalePercent)
    }

    @Test
    fun `adjusting a button keeps the others untouched`() {
        val layout = TouchLayout()
            .withAdjust(TouchButton.A, TouchButtonAdjust(12, -8, 110))
        assertEquals(TouchButtonAdjust(12, -8, 110), layout.adjust(TouchButton.A))
        assertTrue(layout.adjust(TouchButton.B).isDefault)
    }

    @Test
    fun `adjusting a button back to default removes it`() {
        val layout = TouchLayout()
            .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100))
            .withAdjust(TouchButton.A, TouchButtonAdjust())
        assertTrue(layout.adjustments.isEmpty())
    }

    @Test
    fun `resetting one button keeps the others`() {
        val layout = TouchLayout()
            .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100))
            .withAdjust(TouchButton.B, TouchButtonAdjust(0, 4, 90))
            .resetButton(TouchButton.A)
        assertTrue(layout.adjust(TouchButton.A).isDefault)
        assertEquals(TouchButtonAdjust(0, 4, 90), layout.adjust(TouchButton.B))
    }

    @Test
    fun `resetting everything leaves the theme untouched`() {
        val layout = TouchLayout()
            .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100))
            .resetAll()
        assertTrue(layout.adjustments.isEmpty())
    }

    @Test
    fun `the layout survives a JSON round trip`() {
        val layout = TouchLayout()
            .withAdjust(TouchButton.A, TouchButtonAdjust(12, -8, 110))
            .withAdjust(TouchButton.LEFT_STICK, TouchButtonAdjust(-20, 0, 80))
        assertEquals(layout, TouchLayout.decode(layout.encode()))
    }

    @Test
    fun `decoding a layout ignores unknown buttons and clamps`() {
        val json = JSONObject()
            .put("A", JSONObject().put("x", 500).put("y", 0).put("s", 999))
            .put("NOBOTON", JSONObject().put("x", 1).put("y", 1).put("s", 100))
        val layout = TouchLayout.decode(json)
        assertEquals(TouchButtonAdjust(80, 0, 150), layout.adjust(TouchButton.A))
        assertEquals(1, layout.adjustments.size)
    }

    // ---- El mapeo del mando ----

    @Test
    fun `the default mapping is the standard one`() {
        val mapping = GamepadMapping()
        assertEquals(GameAction.A, mapping.actionFor(PhysicalButton.BUTTON_A))
        assertEquals(GameAction.B, mapping.actionFor(PhysicalButton.BUTTON_B))
        assertEquals(GameAction.X, mapping.actionFor(PhysicalButton.BUTTON_X))
        assertEquals(GameAction.Y, mapping.actionFor(PhysicalButton.BUTTON_Y))
        assertEquals(GameAction.L, mapping.actionFor(PhysicalButton.BUTTON_L1))
        assertEquals(GameAction.R, mapping.actionFor(PhysicalButton.BUTTON_R1))
        assertEquals(GameAction.ZL, mapping.actionFor(PhysicalButton.BUTTON_L2))
        assertEquals(GameAction.ZR, mapping.actionFor(PhysicalButton.BUTTON_R2))
        assertEquals(GameAction.L3, mapping.actionFor(PhysicalButton.BUTTON_THUMBL))
        assertEquals(GameAction.R3, mapping.actionFor(PhysicalButton.BUTTON_THUMBR))
        assertEquals(GameAction.PLUS, mapping.actionFor(PhysicalButton.BUTTON_START))
        assertEquals(GameAction.MINUS, mapping.actionFor(PhysicalButton.BUTTON_SELECT))
        assertEquals(GameAction.MENU, mapping.actionFor(PhysicalButton.BUTTON_MODE))
        assertEquals(GameAction.DPAD_UP, mapping.actionFor(PhysicalButton.DPAD_UP))
    }

    @Test
    fun `assigning a free button moves the action and frees the old one`() {
        val next = GamepadMapping().assign(PhysicalButton.BUTTON_C, GameAction.MENU)
        assertEquals(GameAction.MENU, next?.actionFor(PhysicalButton.BUTTON_C))
        assertEquals(PhysicalButton.BUTTON_C, next?.keyCodeFor(GameAction.MENU))
        assertNull(next?.actionFor(PhysicalButton.BUTTON_MODE))
    }

    @Test
    fun `assigning a taken button fails without changing anything`() {
        val mapping = GamepadMapping()
        assertNull(mapping.assign(PhysicalButton.BUTTON_A, GameAction.B))
        assertEquals(GameAction.A, mapping.actionFor(PhysicalButton.BUTTON_A))
        assertEquals(GameAction.B, mapping.actionFor(PhysicalButton.BUTTON_B))
    }

    @Test
    fun `assigning an unknown button fails`() {
        assertNull(GamepadMapping().assign(999, GameAction.A))
    }

    @Test
    fun `resetting the mapping brings back the standard one`() {
        val mapping = GamepadMapping()
            .assign(PhysicalButton.BUTTON_C, GameAction.MENU)!!
            .reset()
        assertEquals(GamepadMapping(), mapping)
    }

    @Test
    fun `sanitizing fills unmapped actions with the standard button`() {
        val mapping = GamepadMapping(mapOf(PhysicalButton.BUTTON_A to GameAction.A))
            .sanitized()
        assertEquals(PhysicalButton.BUTTON_B, mapping.keyCodeFor(GameAction.B))
        assertEquals(PhysicalButton.BUTTON_A, mapping.keyCodeFor(GameAction.A))
    }

    @Test
    fun `sanitizing keeps the first button that claims an action`() {
        val mapping = GamepadMapping(
            mapOf(
                PhysicalButton.BUTTON_A to GameAction.A,
                PhysicalButton.BUTTON_C to GameAction.A,
            )).sanitized()
        assertEquals(PhysicalButton.BUTTON_A, mapping.keyCodeFor(GameAction.A))
        assertNull(mapping.actionFor(PhysicalButton.BUTTON_C))
    }

    @Test
    fun `sanitizing never overwrites a button another action claims`() {
        // Un archivo importado a medias: el botón A físico es B. Completar
        // con el estándar no debe robarle el botón a B para dárselo a A.
        val mapping = GamepadMapping(
            mapOf(PhysicalButton.BUTTON_A to GameAction.B)).sanitized()
        assertEquals(PhysicalButton.BUTTON_A, mapping.keyCodeFor(GameAction.B))
        assertNull(mapping.keyCodeFor(GameAction.A))
    }

    @Test
    fun `the mapping survives a JSON round trip`() {
        val mapping = GamepadMapping().assign(PhysicalButton.BUTTON_C, GameAction.MENU)!!
        assertEquals(mapping, GamepadMapping.decode(mapping.encode()))
    }

    @Test
    fun `the physical button labels are the ones on the controller`() {
        assertEquals("A", PhysicalButton.label(PhysicalButton.BUTTON_A))
        assertEquals("L1", PhysicalButton.label(PhysicalButton.BUTTON_L1))
        assertEquals("Start", PhysicalButton.label(PhysicalButton.BUTTON_START))
        assertEquals("D-pad ↑", PhysicalButton.label(PhysicalButton.DPAD_UP))
    }

    // ---- Sensibilidad, vibración y giroscopio ----

    @Test
    fun `the dead zone clamps from 0 to 50`() {
        assertEquals(50, GamepadSettings(deadZonePercent = 99).sanitized().deadZonePercent)
        assertEquals(0, GamepadSettings(deadZonePercent = -5).sanitized().deadZonePercent)
        assertEquals(10, GamepadSettings().deadZonePercent)
    }

    @Test
    fun `the stick and gyro sensitivity clamp from 50 to 150`() {
        val settings = GamepadSettings(stickScalePercent = 10, gyroSensitivityPercent = 999)
            .sanitized()
        assertEquals(50, settings.stickScalePercent)
        assertEquals(150, settings.gyroSensitivityPercent)
    }

    @Test
    fun `the gamepad settings survive a JSON round trip`() {
        val settings = GamepadSettings(
            deadZonePercent = 20, stickScalePercent = 125,
            vibration = VibrationLevel.HIGH, gyroEnabled = true, gyroSensitivityPercent = 75)
        assertEquals(settings, GamepadSettings.decode(settings.encode()))
    }

    // ---- La detección de mandos ----

    @Test
    fun `a gamepad or joystick source is a gamepad`() {
        assertTrue(GamepadSources.isGamepadSources(GamepadSources.SOURCE_GAMEPAD))
        assertTrue(GamepadSources.isGamepadSources(GamepadSources.SOURCE_JOYSTICK))
        assertTrue(
            GamepadSources.isGamepadSources(
                GamepadSources.SOURCE_GAMEPAD or GamepadSources.SOURCE_JOYSTICK))
    }

    @Test
    fun `a keyboard alone is not a gamepad`() {
        assertFalse(GamepadSources.isGamepadSources(GamepadSources.SOURCE_KEYBOARD))
        assertFalse(GamepadSources.isGamepadSources(0))
    }

    // ---- Exportar e importar el perfil ----

    @Test
    fun `the export file name carries the title id in capitals`() {
        assertEquals(
            "0100BD401D18A000-controls.json", ControlProfileJson.fileName("0100bd401d18a000"))
        assertEquals("juego-controls.json", ControlProfileJson.fileName(""))
    }

    @Test
    fun `a control profile survives an export and import round trip`() {
        val profile = GameTechnicalProfile(
            titleId = "0100000000010000", gameVersion = "1.2.1",
            touchProfile = GameTechnicalProfile.TOUCH_ERGO,
            touchLayout = TouchLayout()
                .withAdjust(TouchButton.A, TouchButtonAdjust(12, -8, 110)),
            gamepad = GamepadSettings(deadZonePercent = 20, vibration = VibrationLevel.HIGH),
        )
        val result = ControlProfileJson.decode(
            ControlProfileJson.encode(profile).toString(), "0100000000010000", "1.2.1")
        assertEquals(ControlImportStatus.APPLIED, result.status)
        assertEquals(profile.touchLayout, result.touchLayout)
        assertEquals(profile.gamepad, result.gamepad)
        assertEquals(GameTechnicalProfile.TOUCH_ERGO, result.touchTheme)
    }

    @Test
    fun `a file from another game is never applied`() {
        val text = ControlProfileJson.encode(
            GameTechnicalProfile(titleId = "0100000000018000", gameVersion = "1.0.0")).toString()
        val result = ControlProfileJson.decode(text, "0100000000010000", "1.0.0")
        assertEquals(ControlImportStatus.WRONG_TITLE, result.status)
        assertTrue(result.touchLayout.adjustments.isEmpty())
    }

    @Test
    fun `a file from another version applies with a warning`() {
        val text = ControlProfileJson.encode(
            GameTechnicalProfile(titleId = "0100000000010000", gameVersion = "9.9.9",
                touchLayout = TouchLayout()
                    .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100)))).toString()
        val result = ControlProfileJson.decode(text, "0100000000010000", "1.2.1")
        assertEquals(ControlImportStatus.APPLIED_VERSION_WARNING, result.status)
        assertEquals(TouchButtonAdjust(12, 0, 100), result.touchLayout.adjust(TouchButton.A))
    }

    @Test
    fun `a file without a version applies without a warning`() {
        val text = JSONObject().put("title", "0100000000010000").toString()
        val result = ControlProfileJson.decode(text, "0100000000010000", "1.2.1")
        assertEquals(ControlImportStatus.APPLIED, result.status)
    }

    @Test
    fun `a file that is not JSON is invalid`() {
        assertEquals(
            ControlImportStatus.INVALID,
            ControlProfileJson.decode("esto no es json", "0100000000010000", "1.2.1").status)
        assertEquals(
            ControlImportStatus.INVALID,
            ControlProfileJson.decode("", "0100000000010000", "1.2.1").status)
    }

    @Test
    fun `a file without a title id is invalid`() {
        assertEquals(
            ControlImportStatus.INVALID,
            ControlProfileJson.decode("{}", "0100000000010000", "1.2.1").status)
    }

    @Test
    fun `an invalid theme in the file falls back to automatic`() {
        val text = JSONObject()
            .put("title", "0100000000010000")
            .put("theme", "noexiste")
            .toString()
        val result = ControlProfileJson.decode(text, "0100000000010000", "1.2.1")
        assertEquals(ControlImportStatus.APPLIED, result.status)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, result.touchTheme)
    }

    @Test
    fun `out of range values in the file clamp on import`() {
        val text = JSONObject()
            .put("title", "0100000000010000")
            .put("layout", JSONObject()
                .put("A", JSONObject().put("x", 500).put("y", 0).put("s", 999)))
            .put("pad", JSONObject().put("dead", 99))
            .toString()
        val result = ControlProfileJson.decode(text, "0100000000010000", "1.2.1")
        assertEquals(ControlImportStatus.APPLIED, result.status)
        assertEquals(TouchButtonAdjust(80, 0, 150), result.touchLayout.adjust(TouchButton.A))
        assertEquals(50, result.gamepad.deadZonePercent)
    }

    // ---- Los controles dentro del perfil técnico ----

    @Test
    fun `the controls survive the technical profile JSON round trip`() {
        val profile = GameTechnicalProfile(
            titleId = "0100000000010000", gameVersion = "1.2.1",
            touchLayout = TouchLayout()
                .withAdjust(TouchButton.B, TouchButtonAdjust(0, 4, 90)),
            gamepad = GamepadSettings(deadZonePercent = 30),
        )
        val decoded = GameTechnicalProfileJson.decode(GameTechnicalProfileJson.encode(profile))
        assertEquals(profile.touchLayout, decoded.touchLayout)
        assertEquals(profile.gamepad, decoded.gamepad)
    }

    @Test
    fun `a profile saved before this phase reads its controls as defaults`() {
        val old = JSONObject()
            .put("title", "0100000000010000")
            .put("ver", "1.0.0")
            .put("preset", "COMPATIBILITY")
        val decoded = GameTechnicalProfileJson.decode(old)
        assertTrue(decoded.touchLayout.adjustments.isEmpty())
        assertEquals(GamepadSettings(), decoded.gamepad)
    }

    @Test
    fun `sanitizing a profile clamps its controls`() {
        val profile = GameTechnicalProfile(
            titleId = "0100000000010000",
            touchLayout = TouchLayout(
                mapOf(TouchButton.A to TouchButtonAdjust(500, 0, 999))),
            gamepad = GamepadSettings(deadZonePercent = 99),
        ).sanitized()
        assertEquals(TouchButtonAdjust(80, 0, 150), profile.touchLayout.adjust(TouchButton.A))
        assertEquals(50, profile.gamepad.deadZonePercent)
    }

    @Test
    fun `changing preset keeps the buttons and the gamepad`() {
        val profile = GameTechnicalProfile(
            titleId = "0100000000010000",
            touchLayout = TouchLayout()
                .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100)),
            gamepad = GamepadSettings(deadZonePercent = 30),
        )
        val quality = profile.withPreset(GameProfilePreset.QUALITY)
        assertEquals(profile.touchLayout, quality.touchLayout)
        assertEquals(profile.gamepad, quality.gamepad)
        assertEquals(GameTechnicalProfile.TOUCH_AUTO, quality.touchProfile)
    }
}
