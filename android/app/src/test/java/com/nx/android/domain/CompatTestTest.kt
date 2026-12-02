package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La prueba automática de compatibilidad (Fase 5 de "Fases 1 a 10").
 * Puro Kotlin: los registros son de mentira, con las líneas reales del
 * host (`prewarm: X of Y pipelines`, `N graphics pipelines`,
 * `replay up to present N`, ver `CompatTest`).
 */
class CompatTestTest {

    private val titleId = "010015100B514000"

    private val goodLog = """
        [dm] 1.0s NX2A host on Android: files foo, RomFS bar, saves baz
        [dm] 2.0s GPU Adreno (TM) 642L (vendor 123, device 456), Vulkan 1.1
        [dm] 3.0s shader bundle foo: version 1, 100 shaders here
        [dm] 4.0s prewarm: 500 of 1200 pipelines
        [dm] 5.0s 200 graphics pipelines
        [dm] 8.0s prewarm: 1200 of 1200 pipelines
        [dm] 9.0s swapchain foo format 1, 3 images here
        [dm] 12.5s replay up to present 600: draws 100
    """.trimIndent()

    private fun session(
        startedAt: Long = 1_000L,
        preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
        freeRamBeforeBytes: Long = 2_000_000_000L,
        cacheBytesBefore: Long = 10_000_000L,
    ) = CompatTestSession(
        titleId = titleId,
        preset = preset,
        gameVersion = "1.2.1",
        gpu = "Adreno (TM) 642L",
        startedAt = startedAt,
        deadlineMs = startedAt + CompatTest.MAX_DURATION_MS,
        freeRamBeforeBytes = freeRamBeforeBytes,
        cacheBytesBefore = cacheBytesBefore,
    )

    private fun ledger(
        outcome: BootOutcome,
        stage: BootStage = BootStage.READY,
        elapsedMs: Long = 20_000L,
        fatalKind: FatalKind = FatalKind.NONE,
        fatalLine: String = "",
        startedAt: Long = 1_000L,
    ) = BootLedgerEntry(
        titleId = titleId,
        lastStartedAt = startedAt,
        lastStage = stage,
        lastOutcome = outcome,
        lastElapsedMs = elapsedMs,
        lastFatalKind = fatalKind,
        lastFatalLine = fatalLine,
    )

    // ---- parseLog ----

    @Test
    fun `empty log is REQUESTED with zeros`() {
        val s = CompatTest.parseLog("")
        assertEquals(BootStage.REQUESTED, s.stage)
        assertEquals(0L, s.firstImageMs)
        assertEquals(0L, s.presents)
        assertEquals(0L, s.shadersCompiled)
        assertEquals(0L, s.shadersTotal)
        assertFalse(s.reachedReady)
    }

    @Test
    fun `good log reaches READY with first image and prewarm counts`() {
        val s = CompatTest.parseLog(goodLog)
        assertEquals(BootStage.READY, s.stage)
        assertEquals(12_500L, s.firstImageMs)
        assertEquals(600L, s.presents)
        assertEquals(1_200L, s.shadersCompiled)
        assertEquals(1_200L, s.shadersTotal)
        assertTrue(s.reachedReady)
    }

    @Test
    fun `prewarm recorded total counts as total but not as compiled`() {
        val s = CompatTest.parseLog("[dm] 3.0s prewarm: 800 recorded pipelines on 2 threads")
        assertEquals(800L, s.shadersTotal)
        assertEquals(0L, s.shadersCompiled)
    }

    @Test
    fun `prewarm off line counts as total but not as compiled`() {
        val s = CompatTest.parseLog("[dm] 3.0s prewarm: 300 pipelines recorded, off (DM_VK_NOPREWARM)")
        assertEquals(300L, s.shadersTotal)
        assertEquals(0L, s.shadersCompiled)
    }

    @Test
    fun `graphics pipelines counter keeps the largest seen`() {
        val s = CompatTest.parseLog(
            "[dm] 4.0s 200 graphics pipelines\n[dm] 6.0s 400 graphics pipelines")
        assertEquals(400L, s.shadersCompiled)
    }

    @Test
    fun `all presents undrawn is black screen not first image`() {
        val s = CompatTest.parseLog(
            "[dm] 9.0s swapchain foo format 1, 3 images here\n" +
                "[dm] 12.5s replay up to present 600: draws 0, never drawn 600")
        assertEquals(BootStage.FIRST_IMAGE, s.stage)
        assertEquals(0L, s.presents)
        assertEquals(0L, s.firstImageMs)
        assertFalse(s.reachedReady)
    }

    @Test
    fun `future first present marker is first image without ready`() {
        val s = CompatTest.parseLog("[dm] 10.0s first present")
        assertEquals(BootStage.FIRST_IMAGE, s.stage)
        assertFalse(s.reachedReady)
    }

    // ---- finishFromLedger ----

    @Test
    fun `good ledger is PASSED with boot time memory and cache growth`() {
        val r = CompatTest.finishFromLedger(session(), ledger(BootOutcome.OK),
            CompatTest.parseLog(goodLog), 48_000_000L, 1_500_000_000L, false, 21_000L)
        assertEquals(CompatTestOutcome.PASSED, r?.outcome)
        assertEquals(BootStage.READY, r?.stage)
        assertEquals(12_500L, r?.firstImageMs)
        assertEquals(20_000L, r?.bootMs)
        assertEquals(1_200L, r?.shadersCompiled)
        assertEquals(600L, r?.presents)
        assertEquals(500_000_000L, r?.memoryApproxBytes)
        assertTrue(r?.memoryKnown == true)
        assertEquals(38_000_000L, r?.cacheGrowthBytes)
        assertEquals(1_000L, r?.startedAt)
    }

    @Test
    fun `crash in shaders is FAILED with stage and fatal kept`() {
        val r = CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.CRASHED, BootStage.SHADERS, 15_000L,
                FatalKind.SHADER_COMPILE, "FATAL shader compile"),
            CompatTest.parseLog("[dm] 3.0s shader bundle foo: version 1, 100 shaders here"),
            10_000_000L, 2_000_000_000L, false, 16_000L)
        assertEquals(CompatTestOutcome.FAILED, r?.outcome)
        assertEquals(BootStage.SHADERS, r?.stage)
        assertEquals(FatalKind.SHADER_COMPILE, r?.fatalKind)
        assertEquals("FATAL shader compile", r?.fatalLine)
        assertEquals(0L, r?.firstImageMs)
    }

    @Test
    fun `stalled and failed launches are FAILED`() {
        assertEquals(CompatTestOutcome.FAILED,
            CompatTest.finishFromLedger(session(),
                ledger(BootOutcome.STALLED, BootStage.FIRST_IMAGE),
                CompatTest.parseLog(""), 0L, 0L, false, 2_000L)?.outcome)
        assertEquals(CompatTestOutcome.FAILED,
            CompatTest.finishFromLedger(session(),
                ledger(BootOutcome.FAILED, BootStage.REQUESTED),
                CompatTest.parseLog(""), 0L, 0L, false, 2_000L)?.outcome)
    }

    @Test
    fun `abandoned and unknown ledgers make no report`() {
        assertNull(CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.ABANDONED, BootStage.RUNTIME),
            CompatTest.parseLog(""), 0L, 0L, false, 2_000L))
        assertNull(CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.UNKNOWN, BootStage.REQUESTED),
            CompatTest.parseLog(""), 0L, 0L, false, 2_000L))
    }

    @Test
    fun `ledger from another boot or another game makes no report`() {
        assertNull(CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.OK, startedAt = 9_999L),
            CompatTest.parseLog(goodLog), 0L, 0L, false, 21_000L))
        assertNull(CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.OK).copy(titleId = "0100000000000000"),
            CompatTest.parseLog(goodLog), 0L, 0L, false, 21_000L))
    }

    @Test
    fun `memory unknown when it could not be read before`() {
        val r = CompatTest.finishFromLedger(
            session(freeRamBeforeBytes = 0L), ledger(BootOutcome.OK),
            CompatTest.parseLog(goodLog), 0L, 1_500_000_000L, false, 21_000L)
        assertFalse(r?.memoryKnown == true)
        assertEquals(0L, r?.memoryApproxBytes)
    }

    @Test
    fun `free ram going up counts as no memory used`() {
        val r = CompatTest.finishFromLedger(session(), ledger(BootOutcome.OK),
            CompatTest.parseLog(goodLog), 0L, 2_500_000_000L, false, 21_000L)
        assertTrue(r?.memoryKnown == true)
        assertEquals(0L, r?.memoryApproxBytes)
    }

    @Test
    fun `cache shrinking counts as no growth`() {
        val r = CompatTest.finishFromLedger(session(), ledger(BootOutcome.OK),
            CompatTest.parseLog(goodLog), 5_000_000L, 2_000_000_000L, false, 21_000L)
        assertEquals(0L, r?.cacheGrowthBytes)
    }

    @Test
    fun `zero ledger elapsed falls back to now minus started`() {
        val r = CompatTest.finishFromLedger(session(),
            ledger(BootOutcome.OK, elapsedMs = 0L),
            CompatTest.parseLog(goodLog), 0L, 0L, false, 31_000L)
        assertEquals(30_000L, r?.bootMs)
    }

    @Test
    fun `good ledger without first image in the log is still PASSED`() {
        val r = CompatTest.finishFromLedger(session(), ledger(BootOutcome.OK),
            CompatTest.parseLog(""), 0L, 0L, false, 21_000L)
        assertEquals(CompatTestOutcome.PASSED, r?.outcome)
        assertEquals(0L, r?.firstImageMs)
    }

    // ---- finishReady / finishTimeout / observed ----

    @Test
    fun `ready observed live closes as PASSED at that moment`() {
        val signals = CompatTest.parseLog(goodLog)
        val r = CompatTest.finishReady(session(), signals,
            48_000_000L, 1_500_000_000L, false, 14_000L)
        assertEquals(CompatTestOutcome.PASSED, r.outcome)
        assertEquals(BootStage.READY, r.stage)
        assertEquals(13_000L, r.bootMs)
        assertEquals(12_500L, r.firstImageMs)
        assertEquals(500_000_000L, r.memoryApproxBytes)
    }

    @Test
    fun `ready keeps the first image seen in an earlier tick`() {
        val live = session().copy(lastFirstImageMs = 9_000L, lastShadersCompiled = 100L)
        val r = CompatTest.finishReady(live, CompatTest.parseLog(""),
            0L, 0L, false, 14_000L)
        assertEquals(9_000L, r.firstImageMs)
        assertEquals(100L, r.shadersCompiled)
    }

    @Test
    fun `timeout closes as TIMED_OUT at exactly 60 seconds`() {
        val signals = CompatTest.parseLog(
            "[dm] 3.0s shader bundle foo: version 1, 100 shaders here\n" +
                "[dm] 4.0s prewarm: 100 of 1200 pipelines")
        val r = CompatTest.finishTimeout(session(), signals,
            12_000_000L, 1_800_000_000L, false, 61_000L)
        assertEquals(CompatTestOutcome.TIMED_OUT, r.outcome)
        assertEquals(60_000L, r.bootMs)
        assertEquals(BootStage.SHADERS, r.stage)
        assertEquals(0L, r.firstImageMs)
        assertEquals(100L, r.shadersCompiled)
        assertEquals(1_200L, r.shadersTotal)
        assertEquals(200_000_000L, r.memoryApproxBytes)
    }

    @Test
    fun `timeout with an empty log is REQUESTED with zeros`() {
        val r = CompatTest.finishTimeout(session(), CompatTest.parseLog(""),
            0L, 0L, false, 61_000L)
        assertEquals(CompatTestOutcome.TIMED_OUT, r.outcome)
        assertEquals(BootStage.REQUESTED, r.stage)
        assertEquals(0L, r.shadersCompiled)
    }

    @Test
    fun `observed keeps the best of each tick`() {
        val first = CompatTest.observed(session(), CompatTest.parseLog(
            "[dm] 4.0s prewarm: 100 of 1200 pipelines"))
        assertEquals(BootStage.SHADERS, first.lastStage)
        assertEquals(100L, first.lastShadersCompiled)
        assertEquals(1_200L, first.lastShadersTotal)
        val second = CompatTest.observed(first, CompatTest.parseLog(""))
        assertEquals(BootStage.SHADERS, second.lastStage)
        assertEquals(100L, second.lastShadersCompiled)
        val third = CompatTest.observed(second, CompatTest.parseLog(goodLog))
        assertEquals(BootStage.READY, third.lastStage)
        assertEquals(12_500L, third.lastFirstImageMs)
        assertEquals(600L, third.lastPresents)
    }

    // ---- JSON / store / session ----

    @Test
    fun `report json round-trips every field`() {
        val original = CompatTestReport(
            titleId = titleId,
            preset = GameProfilePreset.BALANCED,
            gameVersion = "1.2.1",
            gpu = "Adreno (TM) 642L",
            startedAt = 1_000L,
            endedAt = 21_000L,
            outcome = CompatTestOutcome.PASSED,
            stage = BootStage.READY,
            firstImageMs = 12_500L,
            bootMs = 20_000L,
            shadersCompiled = 1_200L,
            shadersTotal = 1_200L,
            presents = 600L,
            memoryApproxBytes = 500_000_000L,
            memoryKnown = true,
            cacheGrowthBytes = 38_000_000L,
            lowMemory = true,
            fatalKind = FatalKind.NONE,
            fatalLine = "",
        )
        val back = CompatTestJson.decodeReport(CompatTestJson.encodeReport(original))
        assertEquals(original, back)
    }

    @Test
    fun `unknown outcome decodes as FAILED never as PASSED`() {
        val o = JSONObject()
            .put("title", titleId)
            .put("preset", "QUALITY")
            .put("outcome", "SOMETHING_NEW")
            .put("stage", "READY")
        val back = CompatTestJson.decodeReport(o)
        assertEquals(CompatTestOutcome.FAILED, back?.outcome)
        assertEquals(GameProfilePreset.QUALITY, back?.preset)
    }

    @Test
    fun `session json round-trips every field`() {
        val original = session().copy(lastStage = BootStage.SHADERS,
            lastFirstImageMs = 9_000L, lastPresents = 10L,
            lastShadersCompiled = 100L, lastShadersTotal = 1_200L)
        val back = CompatTestJson.decodeSession(CompatTestJson.encodeSession(original))
        assertEquals(original, back)
    }

    @Test
    fun `store keeps only the latest three reports per preset`() {
        val store = CompatTestStore()
        for (i in 1..4) {
            store.putReport(CompatTestReport(titleId = titleId,
                preset = GameProfilePreset.COMPATIBILITY, startedAt = i.toLong()))
        }
        store.putReport(CompatTestReport(titleId = titleId,
            preset = GameProfilePreset.BALANCED, startedAt = 9L))
        val compat = store.reportsFor(titleId)
            .filter { it.preset == GameProfilePreset.COMPATIBILITY }
        assertEquals(listOf(4L, 3L, 2L), compat.map { it.startedAt })
        assertEquals(1, store.reportsFor(titleId)
            .count { it.preset == GameProfilePreset.BALANCED })
        val latest = store.latestPerPreset(titleId)
        assertEquals(4L, latest[GameProfilePreset.COMPATIBILITY]?.startedAt)
        assertEquals(9L, latest[GameProfilePreset.BALANCED]?.startedAt)
        assertNull(latest[GameProfilePreset.QUALITY])
    }

    @Test
    fun `store json round-trips and skips a broken report`() {
        val store = CompatTestStore()
        store.putReport(CompatTestReport(titleId = titleId,
            preset = GameProfilePreset.QUALITY, startedAt = 5L,
            outcome = CompatTestOutcome.PASSED))
        store.putSession(session())
        val json = store.toJson()
        val other = CompatTestStore()
        other.load(json)
        assertEquals(1, other.reportsFor(titleId).size)
        assertEquals(CompatTestOutcome.PASSED, other.reportsFor(titleId)[0].outcome)
        assertEquals(session(), other.sessionFor(titleId))
        val broken = JSONObject(json)
        broken.getJSONObject("reports").getJSONArray(titleId).put("not an object")
        val third = CompatTestStore()
        third.load(broken.toString())
        assertEquals(1, third.reportsFor(titleId).size)
        val empty = CompatTestStore()
        empty.load("{not json")
        assertTrue(empty.reportsFor(titleId).isEmpty())
        assertNull(empty.sessionFor(titleId))
    }

    @Test
    fun `session expiry is at the deadline`() {
        val s = session(startedAt = 1_000L)
        assertFalse(s.isExpired(60_999L))
        assertTrue(s.isExpired(61_000L))
        assertFalse(CompatTestSession(titleId = titleId).isExpired(61_000L))
    }

    @Test
    fun `formatDuration matches the Fase 4 format`() {
        assertNull(CompatTest.formatDuration(0L))
        assertEquals("45 s", CompatTest.formatDuration(45_000L))
        assertEquals("1 min", CompatTest.formatDuration(60_000L))
        assertEquals("1 min 30 s", CompatTest.formatDuration(90_000L))
    }
}
