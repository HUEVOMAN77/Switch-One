package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatDbTest {

    private fun ledger(
        outcome: BootOutcome,
        stage: BootStage = BootStage.READY,
        fatal: FatalKind = FatalKind.NONE,
        startedAt: Long = 1000L,
        elapsedMs: Long = 45_000L,
        safeMode: Boolean = false,
        recoveries: Int = 0,
    ) = BootLedgerEntry(
        titleId = TITLE,
        lastStartedAt = startedAt,
        lastStage = stage,
        lastOutcome = outcome,
        lastEndedAt = startedAt + elapsedMs,
        lastElapsedMs = elapsedMs,
        lastFatalKind = fatal,
        lastSafeMode = safeMode,
        consecutiveRecoveries = recoveries,
    )

    private fun profile(
        preset: GameProfilePreset = GameProfilePreset.QUALITY,
        lastWorkingPreset: GameProfilePreset? = null,
    ): GameTechnicalProfile {
        val base = GameTechnicalProfile(titleId = TITLE, gameVersion = "1.2.1", preset = preset)
        return if (lastWorkingPreset == null) base
        else base.copy(lastWorking = base.copy(preset = lastWorkingPreset,
            quality = null, experimental = null, lastWorking = null))
    }

    @Test
    fun `an empty ledger has no result to record`() {
        assertNull(CompatDb.classify(BootLedgerEntry(titleId = TITLE), false, emptyList()))
        assertNull(CompatDb.classify(
            BootLedgerEntry(titleId = TITLE, lastStartedAt = 1000L), false, emptyList()))
    }

    @Test
    fun `an abandoned boot is not a result`() {
        assertNull(CompatDb.classify(
            ledger(BootOutcome.ABANDONED, stage = BootStage.SHADERS), false, emptyList()))
        assertNull(CompatDb.derive(
            ledger(BootOutcome.ABANDONED, stage = BootStage.SHADERS),
            profile(), "Adreno (TM) 642L", false, 5000L))
    }

    @Test
    fun `a good boot runs well`() {
        assertEquals(CompatDbOutcome.RUNS_WELL,
            CompatDb.classify(ledger(BootOutcome.OK), false, emptyList()))
    }

    @Test
    fun `a good boot with memory pressure still runs well`() {
        assertEquals(CompatDbOutcome.RUNS_WELL,
            CompatDb.classify(ledger(BootOutcome.OK), true, emptyList()))
    }

    @Test
    fun `a good boot with graphics issues runs with limitations`() {
        assertEquals(CompatDbOutcome.LIMITED,
            CompatDb.classify(ledger(BootOutcome.OK), false,
                listOf(CompatGraphicsIssue.FLICKER)))
    }

    @Test
    fun `a good boot in safe mode runs with limitations`() {
        assertEquals(CompatDbOutcome.LIMITED,
            CompatDb.classify(ledger(BootOutcome.OK, safeMode = true), false, emptyList()))
    }

    @Test
    fun `a good boot after recoveries runs with limitations`() {
        assertEquals(CompatDbOutcome.LIMITED,
            CompatDb.classify(ledger(BootOutcome.OK, recoveries = 1), false, emptyList()))
    }

    @Test
    fun `a device fatal is not compatible even with memory pressure`() {
        assertEquals(CompatDbOutcome.NOT_COMPATIBLE,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.RUNTIME, fatal = FatalKind.DEVICE),
                true, emptyList()))
    }

    @Test
    fun `a broken shader bundle is not compatible`() {
        assertEquals(CompatDbOutcome.NOT_COMPATIBLE,
            CompatDb.classify(
                ledger(BootOutcome.FAILED, stage = BootStage.SHADERS, fatal = FatalKind.SHADER_BUNDLE),
                false, emptyList()))
    }

    @Test
    fun `a shader compile fatal is a crash during shaders`() {
        assertEquals(CompatDbOutcome.CRASH_DURING_SHADERS,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.SHADERS, fatal = FatalKind.SHADER_COMPILE),
                false, emptyList()))
    }

    @Test
    fun `a crash in the shader stage without a fatal line is a crash during shaders`() {
        assertEquals(CompatDbOutcome.CRASH_DURING_SHADERS,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.SHADERS), false, emptyList()))
        assertEquals(CompatDbOutcome.CRASH_DURING_SHADERS,
            CompatDb.classify(
                ledger(BootOutcome.STALLED, stage = BootStage.SHADERS), false, emptyList()))
    }

    @Test
    fun `a crash with low memory is a memory crash`() {
        assertEquals(CompatDbOutcome.CRASH_MEMORY,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.RUNTIME), true, emptyList()))
        assertEquals(CompatDbOutcome.CRASH_MEMORY,
            CompatDb.classify(
                ledger(BootOutcome.STALLED, stage = BootStage.RUNTIME), true, emptyList()))
    }

    @Test
    fun `a crash without low memory is not a memory crash`() {
        assertEquals(CompatDbOutcome.NOT_COMPATIBLE,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.RUNTIME), false, emptyList()))
    }

    @Test
    fun `memory pressure wins over a black screen`() {
        assertEquals(CompatDbOutcome.CRASH_MEMORY,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.FIRST_IMAGE), true, emptyList()))
    }

    @Test
    fun `a present fatal is a black screen`() {
        assertEquals(CompatDbOutcome.BLACK_SCREEN,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.FIRST_IMAGE, fatal = FatalKind.PRESENT),
                false, emptyList()))
    }

    @Test
    fun `a stall at first image without a fatal line is a black screen`() {
        assertEquals(CompatDbOutcome.BLACK_SCREEN,
            CompatDb.classify(
                ledger(BootOutcome.STALLED, stage = BootStage.FIRST_IMAGE), false, emptyList()))
    }

    @Test
    fun `a launch failure with no cause is not compatible`() {
        assertEquals(CompatDbOutcome.NOT_COMPATIBLE,
            CompatDb.classify(
                ledger(BootOutcome.FAILED, stage = BootStage.REQUESTED), false, emptyList()))
    }

    @Test
    fun `a crash after presenting runs with limitations`() {
        assertEquals(CompatDbOutcome.LIMITED,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.READY), false, emptyList()))
    }

    @Test
    fun `a shader crash beats memory pressure`() {
        assertEquals(CompatDbOutcome.CRASH_DURING_SHADERS,
            CompatDb.classify(
                ledger(BootOutcome.CRASHED, stage = BootStage.SHADERS, fatal = FatalKind.SHADER_COMPILE),
                true, emptyList()))
    }

    @Test
    fun `derive snapshots the attempt without copying the ledger or the profile`() {
        val entry = CompatDb.derive(
            ledger(BootOutcome.OK), profile(lastWorkingPreset = GameProfilePreset.BALANCED),
            "Adreno (TM) 642L", false, 5000L)
        assertEquals(TITLE, entry?.titleId)
        assertEquals("1.2.1", entry?.gameVersion)
        assertEquals("Adreno (TM) 642L", entry?.gpu)
        assertEquals(GameProfilePreset.QUALITY, entry?.preset)
        assertEquals(CompatDbOutcome.RUNS_WELL, entry?.outcome)
        assertEquals(1000L, entry?.bootStartedAt)
        assertEquals(45_000L, entry?.bootElapsedMs)
        assertEquals(emptyList<CompatGraphicsIssue>(), entry?.graphicsIssues)
        assertFalse(entry?.memoryPressure ?: true)
        assertEquals(GameProfilePreset.BALANCED, entry?.lastWorkingPreset)
        assertEquals(5000L, entry?.recordedAt)
        assertTrue(entry?.isCurrentFor(ledger(BootOutcome.OK)) ?: false)
        assertFalse(entry?.isCurrentFor(ledger(BootOutcome.OK, startedAt = 2000L)) ?: true)
    }

    @Test
    fun `derive without a profile still records the result`() {
        val entry = CompatDb.derive(
            ledger(BootOutcome.CRASHED, stage = BootStage.FIRST_IMAGE),
            null, "", false, 5000L)
        assertEquals(CompatDbOutcome.BLACK_SCREEN, entry?.outcome)
        assertEquals(GameProfilePreset.COMPATIBILITY, entry?.preset)
        assertEquals("", entry?.gameVersion)
        assertNull(entry?.lastWorkingPreset)
    }

    @Test
    fun `toggling an issue reclassifies the record and back again`() {
        val base = CompatDb.derive(ledger(BootOutcome.OK), profile(), "GPU", false, 5000L)!!
        assertEquals(CompatDbOutcome.RUNS_WELL, base.outcome)
        val withIssue = CompatDb.reclassify(
            base.withToggledIssue(CompatGraphicsIssue.MISSING_TEXTURES), ledger(BootOutcome.OK))
        assertEquals(CompatDbOutcome.LIMITED, withIssue.outcome)
        assertEquals(listOf(CompatGraphicsIssue.MISSING_TEXTURES), withIssue.graphicsIssues)
        val withoutIssue = CompatDb.reclassify(
            withIssue.withToggledIssue(CompatGraphicsIssue.MISSING_TEXTURES),
            ledger(BootOutcome.OK))
        assertEquals(CompatDbOutcome.RUNS_WELL, withoutIssue.outcome)
        assertEquals(emptyList<CompatGraphicsIssue>(), withoutIssue.graphicsIssues)
    }

    @Test
    fun `reclassify keeps the outcome when the ledger has no result anymore`() {
        val base = CompatDb.derive(ledger(BootOutcome.OK), profile(), "GPU", false, 5000L)!!
        val toggled = base.withToggledIssue(CompatGraphicsIssue.FLICKER)
        val kept = CompatDb.reclassify(toggled, BootLedgerEntry(titleId = TITLE))
        assertEquals(CompatDbOutcome.RUNS_WELL, kept.outcome)
        assertEquals(listOf(CompatGraphicsIssue.FLICKER), kept.graphicsIssues)
    }

    @Test
    fun `the boot time formats in seconds and minutes`() {
        assertNull(CompatDb.formatBootTime(0L))
        assertNull(CompatDb.formatBootTime(-100L))
        assertEquals("45 s", CompatDb.formatBootTime(45_000L))
        assertEquals("59 s", CompatDb.formatBootTime(59_900L))
        assertEquals("1 min", CompatDb.formatBootTime(60_000L))
        assertEquals("1 min 30 s", CompatDb.formatBootTime(90_000L))
        assertEquals("2 min 30 s", CompatDb.formatBootTime(150_000L))
    }

    @Test
    fun `a record survives a JSON round trip with all its fields`() {
        val original = CompatDbEntry(
            titleId = TITLE,
            gameVersion = "1.2.1",
            gpu = "Adreno (TM) 642L",
            preset = GameProfilePreset.BALANCED,
            outcome = CompatDbOutcome.CRASH_MEMORY,
            bootStartedAt = 1000L,
            bootElapsedMs = 90_000L,
            graphicsIssues = listOf(CompatGraphicsIssue.FLICKER, CompatGraphicsIssue.WRONG_COLORS),
            memoryPressure = true,
            lastWorkingPreset = GameProfilePreset.COMPATIBILITY,
            recordedAt = 5000L,
        )
        val decoded = CompatDbJson.decode(CompatDbJson.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `an old record without the new keys decodes with safe defaults`() {
        val old = org.json.JSONObject()
            .put("title", TITLE)
            .put("outcome", "RUNS_WELL")
            .put("started", 1000L)
        val decoded = CompatDbJson.decode(old)
        assertEquals(TITLE, decoded.titleId)
        assertEquals(CompatDbOutcome.RUNS_WELL, decoded.outcome)
        assertEquals(1000L, decoded.bootStartedAt)
        assertEquals("", decoded.gameVersion)
        assertEquals("", decoded.gpu)
        assertEquals(GameProfilePreset.COMPATIBILITY, decoded.preset)
        assertEquals(0L, decoded.bootElapsedMs)
        assertEquals(emptyList<CompatGraphicsIssue>(), decoded.graphicsIssues)
        assertFalse(decoded.memoryPressure)
        assertNull(decoded.lastWorkingPreset)
        assertEquals(0L, decoded.recordedAt)
    }

    @Test
    fun `an unknown outcome decodes as not compatible, never as running well`() {
        val o = org.json.JSONObject()
            .put("title", TITLE)
            .put("outcome", "RUNS_GREAT_ONE_DAY")
            .put("started", 1000L)
        assertEquals(CompatDbOutcome.NOT_COMPATIBLE, CompatDbJson.decode(o).outcome)
    }

    @Test
    fun `an unknown graphics issue key is skipped, not kept`() {
        val o = org.json.JSONObject()
            .put("title", TITLE)
            .put("outcome", "RUNS_WELL")
            .put("started", 1000L)
            .put("issues", org.json.JSONArray(listOf("flicker", "teleporting", "wrong_colors")))
        assertEquals(
            listOf(CompatGraphicsIssue.FLICKER, CompatGraphicsIssue.WRONG_COLORS),
            CompatDbJson.decode(o).graphicsIssues)
    }

    @Test
    fun `a broken entry does not take down the other games`() {
        val map = CompatDbMap()
        map.load(
            """{"$TITLE":{"title":"$TITLE","outcome":"RUNS_WELL","started":1000},"broken":"not an object","$TITLE_TWO":{"title":"$TITLE_TWO","outcome":"BLACK_SCREEN","started":2000}}""")
        assertEquals(CompatDbOutcome.RUNS_WELL, map.get(TITLE)?.outcome)
        assertEquals(CompatDbOutcome.BLACK_SCREEN, map.get(TITLE_TWO)?.outcome)
        assertEquals(setOf(TITLE, TITLE_TWO), map.keys())
    }

    @Test
    fun `broken JSON loads empty and two games keep separate records`() {
        val map = CompatDbMap()
        map.load("this is not json")
        assertEquals(emptyList<CompatDbEntry>(), map.values())
        val one = CompatDbEntry(titleId = TITLE, outcome = CompatDbOutcome.RUNS_WELL,
            bootStartedAt = 1000L, recordedAt = 5000L)
        val two = CompatDbEntry(titleId = TITLE_TWO, outcome = CompatDbOutcome.BLACK_SCREEN,
            bootStartedAt = 2000L, recordedAt = 6000L)
        map.put(one)
        map.put(two)
        val reloaded = CompatDbMap()
        reloaded.load(map.toJson())
        assertEquals(CompatDbOutcome.RUNS_WELL, reloaded.get(TITLE)?.outcome)
        assertEquals(CompatDbOutcome.BLACK_SCREEN, reloaded.get(TITLE_TWO)?.outcome)
        reloaded.remove(TITLE)
        assertNull(reloaded.get(TITLE))
        assertEquals(CompatDbOutcome.BLACK_SCREEN, reloaded.get(TITLE_TWO)?.outcome)
    }

    @Test
    fun `an empty record is not current for any ledger`() {
        val empty = CompatDbEntry(titleId = TITLE)
        assertTrue(empty.isEmpty)
        assertFalse(empty.isCurrentFor(ledger(BootOutcome.OK)))
    }

    private companion object {
        const val TITLE = "0100000000010000"
        const val TITLE_TWO = "0100000000018000"
    }
}
