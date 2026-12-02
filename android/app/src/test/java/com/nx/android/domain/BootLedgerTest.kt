package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del libro de arranques (Fase 3): el renglón en JSON, las
 * transiciones (intento, final, recuperación, deshacer) y el aviso de modo
 * seguro con su caducidad.
 */
class BootLedgerTest {

    private val titleId = "0100000000000000"

    private fun profile() = GameTechnicalProfile(
        titleId = titleId,
        preset = GameProfilePreset.QUALITY,
        fpsLimit = 0,
    )

    @Test
    fun `empty entry has no boot and nothing to undo`() {
        val entry = BootLedgerEntry(titleId = titleId)
        assertTrue(entry.isEmpty)
        assertFalse(entry.canUndoRecovery)
        assertEquals(BootOutcome.UNKNOWN, entry.lastOutcome)
    }

    @Test
    fun `json round trip keeps everything including the pre-recovery profile`() {
        val pre = profile()
        val entry = BootLedgerEntry(
            titleId = titleId,
            lastStartedAt = 1000L,
            lastStage = BootStage.SHADERS,
            lastOutcome = BootOutcome.CRASHED,
            lastEndedAt = 2000L,
            lastElapsedMs = 1500L,
            lastFatalKind = FatalKind.SHADER_COMPILE,
            lastFatalLine = "FATAL [vk] something failed",
            lastReadyAt = 500L,
            lastSafeMode = true,
            consecutiveRecoveries = 1,
            totalRecoveries = 2,
            lastRecoveryAt = 1900L,
            recoveryDeclined = false,
            safeModeArmedAt = 900L,
            lastRecoveryActions = listOf(RecoveryAction.LOWERED_RESOLUTION, RecoveryAction.FPS_30),
            preRecovery = pre,
        )
        val decoded = BootLedgerJson.decode(BootLedgerJson.encode(entry))
        assertEquals(entry.titleId, decoded.titleId)
        assertEquals(entry.lastStartedAt, decoded.lastStartedAt)
        assertEquals(entry.lastStage, decoded.lastStage)
        assertEquals(entry.lastOutcome, decoded.lastOutcome)
        assertEquals(entry.lastEndedAt, decoded.lastEndedAt)
        assertEquals(entry.lastElapsedMs, decoded.lastElapsedMs)
        assertEquals(entry.lastFatalKind, decoded.lastFatalKind)
        assertEquals(entry.lastFatalLine, decoded.lastFatalLine)
        assertEquals(entry.lastReadyAt, decoded.lastReadyAt)
        assertEquals(entry.lastSafeMode, decoded.lastSafeMode)
        assertEquals(entry.consecutiveRecoveries, decoded.consecutiveRecoveries)
        assertEquals(entry.totalRecoveries, decoded.totalRecoveries)
        assertEquals(entry.lastRecoveryAt, decoded.lastRecoveryAt)
        assertEquals(entry.lastRecoveryActions, decoded.lastRecoveryActions)
        assertEquals(pre.preset, decoded.preRecovery?.preset)
        assertEquals(pre.fpsLimit, decoded.preRecovery?.fpsLimit)
    }

    @Test
    fun `broken json decodes to an empty entry`() {
        val decoded = BootLedgerJson.decode(org.json.JSONObject("{\"stage\": 1}"))
        assertEquals("", decoded.titleId)
        assertTrue(decoded.isEmpty)
    }

    @Test
    fun `map keeps games separate and a broken entry does not kill the others`() {
        val map = BootLedgerMap()
        map.load("{\"$titleId\": {\"started\": 1000, \"stage\": \"SHADERS\"}, \"bad\": \"not an object\", \"0100000000000001\": {\"started\": 2000}}")
        assertEquals(BootStage.SHADERS, map.get(titleId)?.lastStage)
        assertEquals(2000L, map.get("0100000000000001")?.lastStartedAt)
        assertFalse(map.has("bad"))
        assertEquals(2, map.keys().size)
        val roundTripped = BootLedgerMap().also { it.load(map.toJson()) }
        assertEquals(BootStage.SHADERS, roundTripped.get(titleId)?.lastStage)
    }

    @Test
    fun `attempt resets the stage and outcome`() {
        val entry = BootLedgerEntry(titleId = titleId, lastStage = BootStage.READY,
            lastOutcome = BootOutcome.OK, consecutiveRecoveries = 1)
            .withAttempt(startedAt = 5000L, safeMode = true)
        assertEquals(BootStage.REQUESTED, entry.lastStage)
        assertEquals(BootOutcome.UNKNOWN, entry.lastOutcome)
        assertEquals(5000L, entry.lastStartedAt)
        assertTrue(entry.lastSafeMode)
        // La racha se conserva hasta que el arranque termine bien.
        assertEquals(1, entry.consecutiveRecoveries)
    }

    @Test
    fun `good end resets the streak and the decline`() {
        val entry = BootLedgerEntry(titleId = titleId, lastStartedAt = 1000L,
            consecutiveRecoveries = 2, recoveryDeclined = true, preRecovery = profile())
            .withEnd(startedAt = 1000L, stage = BootStage.READY, outcome = BootOutcome.OK,
                endedAt = 2000L, elapsedMs = 1000L, fatalKind = FatalKind.NONE, fatalLine = "")
        assertEquals(0, entry.consecutiveRecoveries)
        assertFalse(entry.recoveryDeclined)
        assertEquals(2000L, entry.lastReadyAt)
        assertEquals(BootOutcome.OK, entry.lastOutcome)
    }

    @Test
    fun `bad end keeps the streak`() {
        val entry = BootLedgerEntry(titleId = titleId, lastStartedAt = 1000L, consecutiveRecoveries = 1)
            .withEnd(startedAt = 1000L, stage = BootStage.SHADERS, outcome = BootOutcome.CRASHED,
                endedAt = 2000L, elapsedMs = 1000L, fatalKind = FatalKind.SHADER_COMPILE,
                fatalLine = "FATAL [vk] x")
        assertEquals(1, entry.consecutiveRecoveries)
        assertEquals(0L, entry.lastReadyAt)
    }

    @Test
    fun `stale end does not overwrite a newer attempt`() {
        val entry = BootLedgerEntry(titleId = titleId)
            .withAttempt(startedAt = 5000L, safeMode = false)
            .withEnd(startedAt = 1000L, stage = BootStage.READY, outcome = BootOutcome.OK,
                endedAt = 2000L, elapsedMs = 1000L, fatalKind = FatalKind.NONE, fatalLine = "")
        assertEquals(BootStage.REQUESTED, entry.lastStage)
        assertEquals(BootOutcome.UNKNOWN, entry.lastOutcome)
        assertEquals(5000L, entry.lastStartedAt)
    }

    @Test
    fun `recovery stores the previous profile and undo clears it`() {
        val pre = profile()
        val entry = BootLedgerEntry(titleId = titleId)
            .withRecovery(pre, listOf(RecoveryAction.LOWERED_RESOLUTION), at = 2000L)
        assertEquals(1, entry.consecutiveRecoveries)
        assertEquals(1, entry.totalRecoveries)
        assertEquals(2000L, entry.lastRecoveryAt)
        assertTrue(entry.canUndoRecovery)
        assertEquals(listOf(RecoveryAction.LOWERED_RESOLUTION), entry.lastRecoveryActions)
        // La copia guardada no anida otra última funcional.
        assertNull(entry.preRecovery?.lastWorking)
        val undone = entry.withoutRecovery()
        assertFalse(undone.canUndoRecovery)
        assertTrue(undone.recoveryDeclined)
        assertEquals(1, undone.consecutiveRecoveries)
    }

    @Test
    fun `safe mode armed expires after a minute`() {
        val repo = object : BootLedgerRepository {
            private val entries = BootLedgerMap()
            override fun entryFor(titleId: String) = entries.get(titleId) ?: BootLedgerEntry(titleId = titleId)
            override fun save(entry: BootLedgerEntry) { entries.put(entry) }
            override fun beginAttempt(titleId: String, startedAt: Long, safeMode: Boolean) =
                entryFor(titleId).withAttempt(startedAt, safeMode).also { save(it) }
            override fun recordEnd(titleId: String, startedAt: Long, stage: BootStage, outcome: BootOutcome, endedAt: Long, elapsedMs: Long, fatalKind: FatalKind, fatalLine: String) =
                entryFor(titleId).withEnd(startedAt, stage, outcome, endedAt, elapsedMs, fatalKind, fatalLine).also { save(it) }
            override fun recordRecovery(titleId: String, preRecoveryProfile: GameTechnicalProfile, actions: List<RecoveryAction>, at: Long) =
                entryFor(titleId).withRecovery(preRecoveryProfile, actions, at).also { save(it) }
            override fun undoRecovery(titleId: String): GameTechnicalProfile? {
                val current = entries.get(titleId) ?: return null
                val pre = current.preRecovery ?: return null
                save(current.withoutRecovery())
                return pre
            }
            override fun armSafeMode(titleId: String, at: Long) {
                save(entryFor(titleId).copy(safeModeArmedAt = at))
            }
            override fun consumeSafeModeArmed(titleId: String, now: Long): Boolean {
                val current = entries.get(titleId) ?: return false
                val armedAt = current.safeModeArmedAt
                if (armedAt <= 0L) return false
                save(current.copy(safeModeArmedAt = 0L))
                return now - armedAt < BootTimeouts.SAFE_MODE_ARM_MS
            }
        }
        assertFalse(repo.consumeSafeModeArmed(titleId, 1000L))
        repo.armSafeMode(titleId, 1000L)
        assertTrue(repo.consumeSafeModeArmed(titleId, 1000L + 30_000L))
        // Consumido una sola vez: la segunda ya no vale.
        assertFalse(repo.consumeSafeModeArmed(titleId, 1000L + 31_000L))
        repo.armSafeMode(titleId, 2000L)
        // Caducado a los 60 s.
        assertFalse(repo.consumeSafeModeArmed(titleId, 2000L + 61_000L))
    }
}
