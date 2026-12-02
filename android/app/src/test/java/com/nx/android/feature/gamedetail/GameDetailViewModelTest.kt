package com.nx.android.feature.gamedetail


import androidx.lifecycle.SavedStateHandle

import androidx.lifecycle.ViewModelStore

import android.net.Uri

import com.nx.android.data.Gamespec

import com.nx.android.data.saves.SaveIo

import com.nx.android.domain.GameApkExport

import com.nx.android.domain.GameApkExportService

import com.nx.android.domain.GameProfilePreset

import com.nx.android.domain.GameRef

import com.nx.android.domain.BootLedgerEntry
import com.nx.android.domain.BootLedgerRepository
import com.nx.android.domain.BootOutcome
import com.nx.android.domain.BootStage
import com.nx.android.domain.CompatDbEntry
import com.nx.android.domain.CompatDbOutcome
import com.nx.android.domain.CompatDbRepository
import com.nx.android.domain.CompatGraphicsIssue
import com.nx.android.domain.CompatTest
import com.nx.android.domain.CompatTestOutcome
import com.nx.android.domain.CompatTestReport
import com.nx.android.domain.CompatTestRepository
import com.nx.android.domain.CompatTestSession
import com.nx.android.domain.CompatTestStore
import com.nx.android.domain.FatalKind
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.RecoveryAction
import com.nx.android.domain.ResolutionScale
import com.nx.android.domain.ShaderCacheKey
import com.nx.android.domain.ShaderCacheRecord
import com.nx.android.domain.ShaderCacheRepository
import com.nx.android.domain.ShaderCacheStatus
import com.nx.android.domain.ShaderMode

import com.nx.android.domain.GameEntry

import com.nx.android.domain.library.GameTechnicalProfileRepository

import com.nx.android.domain.playback.EnvSwitchChoice

import com.nx.android.domain.playback.RunOptionsRepository

import com.nx.android.domain.playback.RunOptionsSnapshot

import com.nx.android.domain.saves.SaveRepository

import com.nx.android.domain.saves.SaveSource

import com.nx.android.domain.saves.SaveTarget

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.ExperimentalCoroutinesApi

import kotlinx.coroutines.test.StandardTestDispatcher

import kotlinx.coroutines.test.advanceUntilIdle

import kotlinx.coroutines.test.resetMain

import kotlinx.coroutines.test.runTest

import kotlinx.coroutines.test.setMain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

import org.junit.Assert.assertNull

import org.junit.Test

import java.io.File


class GameDetailViewModelTest {

    @OptIn(ExperimentalCoroutinesApi::class)

    @Test

    fun `title keyed details keep per game options separate and clear on close`() = runTest {

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val options = FakeRunOptionsRepository()

        val profiles = FakeProfileRepository()

        val store = ViewModelStore()

        try {

            val first = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(), options, FakeExportService(), 
com.nx.android.appstate.ExportState(), FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles, FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

            val second = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(), options, FakeExportService(), 
com.nx.android.appstate.ExportState(), FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles, FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

            store.put("detail-one", first)

            store.put("detail-two", second)

            val firstPack = File("/games/one")

            val secondPack = File("/games/two")

            first.open(TITLE_ONE, firstPack)

            second.open(TITLE_TWO, secondPack)

            advanceUntilIdle()

            assertEquals(TITLE_ONE, first.uiState.value.titleId)

            assertEquals("/games/one", options.readPacks[0].path)

            assertEquals(TITLE_TWO, second.uiState.value.titleId)

            assertEquals("/games/two", options.readPacks[1].path)

            first.selectLanguage("ja")

            advanceUntilIdle()

            assertEquals("ja", first.uiState.value.runOptions?.language)

            assertNull(second.uiState.value.runOptions?.language)

            first.close(TITLE_ONE)

            assertNull(first.uiState.value.titleId)

            assertEquals(TITLE_TWO, second.uiState.value.titleId)

        } finally {

            store.clear()

            advanceUntilIdle()

            Dispatchers.resetMain()

        }

    }


    @OptIn(ExperimentalCoroutinesApi::class)

    @Test

    fun `the external display switch round-trips and other selectors keep it`() = runTest {

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val options = FakeRunOptionsRepository()

        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(), options,
            FakeExportService(), com.nx.android.appstate.ExportState(), FakeApkMetaStore(),
            Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

        try {

            vm.open(TITLE_ONE, File("/games/one"))

            advanceUntilIdle()

            vm.selectExternalDisplay(true)

            advanceUntilIdle()

            assertEquals(true, vm.uiState.value.runOptions?.externalDisplay)

            // another switch's edit threads the boolean back: forgetting it would drop the env row

            vm.selectReplay(EnvSwitchChoice.ON)

            advanceUntilIdle()

            assertEquals(EnvSwitchChoice.ON, vm.uiState.value.runOptions?.replay)

            assertEquals(true, vm.uiState.value.runOptions?.externalDisplay)

            vm.selectExternalDisplay(false)

            advanceUntilIdle()

            assertEquals(false, vm.uiState.value.runOptions?.externalDisplay)

        } finally {

            vm.close(TITLE_ONE)

            advanceUntilIdle()

            Dispatchers.resetMain()

        }

    }


    @Test

    fun `the fix package flag follows this game's case file`() {

        val home = File(System.getProperty("java.io.tmpdir"), "nx2a_detail_${System.nanoTime()}")

        val case = File(File(home, "gamespec"), TITLE_ONE)

        case.mkdirs()

        File(case, Gamespec.SPEC_FILE).writeText("# case\n")

        val vm = GameDetailViewModel(
            SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(), FakeRunOptionsRepository(),
            FakeExportService(), com.nx.android.appstate.ExportState(), FakeApkMetaStore(),
            Gamespec.Presence(home), { _ -> null }, FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository(),
        )

        try {

            vm.open(TITLE_ONE, File("/games/one"))

            assertEquals(true, vm.uiState.value.hasFixPackage)

            vm.open(TITLE_TWO, File("/games/two"))

            assertEquals(false, vm.uiState.value.hasFixPackage)

        } finally {

            File(case, Gamespec.SPEC_FILE).delete()

            case.delete()

            File(home, "gamespec").delete()

            home.delete()

        }

    }


    @OptIn(ExperimentalCoroutinesApi::class)

    @Test

    fun `each game's technical profile stays its own when switching games`() = runTest {

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val profiles = FakeProfileRepository()

        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles, FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

        try {

            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")

            advanceUntilIdle()

            assertEquals(GameProfilePreset.COMPATIBILITY, vm.uiState.value.gameProfile?.preset)

            vm.selectPreset(GameProfilePreset.QUALITY)

            advanceUntilIdle()

            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)
            // The preset's fps limit is mirrored to the old fps row.
            assertEquals(0, vm.uiState.value.fpsTarget)

            vm.open(TITLE_TWO, File("/games/two"), "2.0.0")

            advanceUntilIdle()

            assertEquals(GameProfilePreset.COMPATIBILITY, vm.uiState.value.gameProfile?.preset)

            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")

            advanceUntilIdle()

            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)
            assertEquals("1.2.1", vm.uiState.value.gameProfile?.gameVersion)

        } finally {

            vm.close(TITLE_ONE)

            advanceUntilIdle()

            Dispatchers.resetMain()

        }

    }


    @OptIn(ExperimentalCoroutinesApi::class)

    @Test

    fun `restoring the last working config brings back the marked settings`() = runTest {

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

        try {

            vm.open(TITLE_ONE, File("/games/one"))

            advanceUntilIdle()

            vm.selectPreset(GameProfilePreset.QUALITY)

            advanceUntilIdle()

            vm.markWorking()

            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.lastWorking?.preset)

            vm.selectPreset(GameProfilePreset.BALANCED)

            advanceUntilIdle()

            assertEquals(GameProfilePreset.BALANCED, vm.uiState.value.gameProfile?.preset)

            vm.restoreLastWorking()

            advanceUntilIdle()

            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(0, vm.uiState.value.gameProfile?.fpsLimit)

        } finally {

            vm.close(TITLE_ONE)

            advanceUntilIdle()

            Dispatchers.resetMain()

        }

    }


    @OptIn(ExperimentalCoroutinesApi::class)

    @Test

    fun `restoring the recommended profile keeps the last working snapshot`() = runTest {

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))

        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())

        try {

            vm.open(TITLE_ONE, File("/games/one"))

            advanceUntilIdle()

            vm.selectPreset(GameProfilePreset.QUALITY)

            advanceUntilIdle()

            vm.markWorking()

            vm.restoreRecommended()

            advanceUntilIdle()

            assertEquals(GameProfilePreset.COMPATIBILITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(30, vm.uiState.value.gameProfile?.fpsLimit)
            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.lastWorking?.preset)

            vm.restoreLastWorking()

            advanceUntilIdle()

            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)

        } finally {

            vm.close(TITLE_ONE)

            advanceUntilIdle()

            Dispatchers.resetMain()

        }

    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving an experimental setup never touches the last working one`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            // Se persiste el perfil primero: sin perfil guardado, marcar no
            // hace nada (igual que la implementación real).
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()
            // La estable es Compatibilidad (30 FPS).
            vm.markWorking()
            // La actual pasa a Calidad; se guarda como experimental.
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.saveCurrentAsExperimental()

            val profile = vm.uiState.value.gameProfile
            assertEquals(GameProfilePreset.QUALITY, profile?.preset)
            assertEquals(GameProfilePreset.COMPATIBILITY, profile?.lastWorking?.preset)
            assertEquals(30, profile?.lastWorking?.fpsLimit)
            assertEquals(GameProfilePreset.QUALITY, profile?.experimental?.preset)
            assertEquals(0, profile?.experimental?.fpsLimit)
            // La experimental guardada no anida nada.
            assertNull(profile?.experimental?.lastWorking)
            assertNull(profile?.experimental?.quality)
            assertNull(profile?.experimental?.experimental)
            // Y la actual sigue siendo Calidad, sin tocar.
            assertEquals(0, profile?.fpsLimit)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the quality and experimental slots stay apart from each other`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()
            vm.markWorking()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.saveCurrentAsQuality()
            vm.selectPreset(GameProfilePreset.BALANCED)
            advanceUntilIdle()
            vm.saveCurrentAsExperimental()

            val profile = vm.uiState.value.gameProfile
            assertEquals(GameProfilePreset.BALANCED, profile?.preset)
            assertEquals(GameProfilePreset.COMPATIBILITY, profile?.lastWorking?.preset)
            assertEquals(GameProfilePreset.QUALITY, profile?.quality?.preset)
            assertEquals(GameProfilePreset.BALANCED, profile?.experimental?.preset)
            assertEquals(60, profile?.experimental?.fpsLimit)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `restoring a saved setup applies it without touching the stable one`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()
            vm.markWorking()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.saveCurrentAsExperimental()
            vm.saveCurrentAsQuality()
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()

            vm.restoreExperimental()
            advanceUntilIdle()
            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(0, vm.uiState.value.gameProfile?.fpsLimit)
            assertEquals(GameProfilePreset.COMPATIBILITY,
                vm.uiState.value.gameProfile?.lastWorking?.preset)

            vm.selectPreset(GameProfilePreset.BALANCED)
            advanceUntilIdle()
            vm.restoreQuality()
            advanceUntilIdle()
            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(GameProfilePreset.COMPATIBILITY,
                vm.uiState.value.gameProfile?.lastWorking?.preset)
            // Volver a una guardada no la borra: sigue ahí para otra vez.
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.quality?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.experimental?.preset)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `discarding a saved setup clears only that slot`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()
            vm.markWorking()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.saveCurrentAsExperimental()
            vm.saveCurrentAsQuality()

            vm.discardExperimental()
            val afterExperimental = vm.uiState.value.gameProfile
            assertNull(afterExperimental?.experimental)
            assertEquals(GameProfilePreset.QUALITY, afterExperimental?.quality?.preset)
            assertEquals(GameProfilePreset.COMPATIBILITY, afterExperimental?.lastWorking?.preset)
            assertEquals(GameProfilePreset.QUALITY, afterExperimental?.preset)

            vm.discardQuality()
            val afterQuality = vm.uiState.value.gameProfile
            assertNull(afterQuality?.quality)
            assertNull(afterQuality?.experimental)
            assertEquals(GameProfilePreset.COMPATIBILITY, afterQuality?.lastWorking?.preset)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `restoring the recommended profile keeps the saved quality and experimental setups`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.COMPATIBILITY)
            advanceUntilIdle()
            vm.markWorking()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.saveCurrentAsExperimental()
            vm.saveCurrentAsQuality()

            vm.restoreRecommended()
            advanceUntilIdle()

            assertEquals(GameProfilePreset.COMPATIBILITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(GameProfilePreset.COMPATIBILITY,
                vm.uiState.value.gameProfile?.lastWorking?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.quality?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.experimental?.preset)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `undoing a recovery keeps the saved quality and experimental setups`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            vm.markWorking()
            vm.saveCurrentAsExperimental()
            vm.saveCurrentAsQuality()
            val before = GameTechnicalProfile(titleId = TITLE_ONE, preset = GameProfilePreset.BALANCED)
            ledger.recordRecovery(TITLE_ONE, before,
                listOf(RecoveryAction.LOWERED_RESOLUTION, RecoveryAction.FPS_30), at = 2000L)

            vm.undoRecovery()
            advanceUntilIdle()

            assertEquals(GameProfilePreset.BALANCED, vm.uiState.value.gameProfile?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.lastWorking?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.quality?.preset)
            assertEquals(GameProfilePreset.QUALITY,
                vm.uiState.value.gameProfile?.experimental?.preset)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `safe mode applies the minimum profile and arms the boot`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.gameProfile?.preset)

            vm.prepareSafeMode()
            advanceUntilIdle()

            assertEquals(GameProfilePreset.COMPATIBILITY, vm.uiState.value.gameProfile?.preset)
            assertEquals(30, vm.uiState.value.gameProfile?.fpsLimit)
            assertTrue((vm.uiState.value.bootLedger?.safeModeArmedAt ?: 0L) > 0L)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `undoing a recovery brings back the previous profile`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            vm.selectPreset(GameProfilePreset.QUALITY)
            advanceUntilIdle()
            // La recuperación cambió el perfil a Compatibilidad; el que
            // había antes era Equilibrado.
            val before = GameTechnicalProfile(titleId = TITLE_ONE, preset = GameProfilePreset.BALANCED)
            ledger.recordRecovery(TITLE_ONE, before,
                listOf(RecoveryAction.LOWERED_RESOLUTION, RecoveryAction.FPS_30), at = 2000L)

            vm.undoRecovery()
            advanceUntilIdle()

            assertEquals(GameProfilePreset.BALANCED, vm.uiState.value.gameProfile?.preset)
            assertTrue(vm.uiState.value.bootLedger?.recoveryDeclined == true)
            assertTrue(vm.uiState.value.bootLedger?.canUndoRecovery == false)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the boot ledger row shows when opening the detail`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.SHADERS,
            outcome = BootOutcome.CRASHED, endedAt = 2000L, elapsedMs = 1000L,
            fatalKind = FatalKind.SHADER_COMPILE, fatalLine = "FATAL [vk] x")
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            assertEquals(BootStage.SHADERS, vm.uiState.value.bootLedger?.lastStage)
            assertEquals(BootOutcome.CRASHED, vm.uiState.value.bootLedger?.lastOutcome)
            assertEquals(1000L, vm.uiState.value.bootLedger?.lastStartedAt)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the shader cache record shows when opening the detail`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val caches = FakeShaderCacheRepository()
        caches.save(cacheRecord(TITLE_ONE, 48_000_000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), caches, FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(ShaderCacheStatus.OK, vm.uiState.value.shaderCache?.status)
            assertEquals(48_000_000L, vm.uiState.value.shaderCache?.sizeBytes)
            assertEquals(TITLE_ONE, vm.uiState.value.shaderCache?.titleId)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing the shader cache deletes only this game's file`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val home = File(System.getProperty("java.io.tmpdir"), "nx2a_cache_${System.nanoTime()}")
        val one = File(home, "one").also { it.mkdirs() }
        val two = File(home, "two").also { it.mkdirs() }
        File(one, "vk_pipeline_cache.bin").writeText("cache one")
        File(one, "shaders.dmsv").writeText("shaders")
        File(two, "vk_pipeline_cache.bin").writeText("cache two")
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, one, "1.2.1")
            advanceUntilIdle()
            vm.clearShaderCache()
            assertFalse(File(one, "vk_pipeline_cache.bin").exists())
            assertTrue(File(one, "shaders.dmsv").exists())
            assertTrue(File(two, "vk_pipeline_cache.bin").exists())
            assertEquals(ShaderCacheStatus.MISSING, vm.uiState.value.shaderCache?.status)
            assertFalse(vm.uiState.value.shaderCacheClearFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            home.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `switching games keeps each shader cache separate`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val caches = FakeShaderCacheRepository()
        caches.save(cacheRecord(TITLE_ONE, 48_000_000L))
        caches.save(cacheRecord(TITLE_TWO, 12_000_000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), caches, FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(48_000_000L, vm.uiState.value.shaderCache?.sizeBytes)

            vm.open(TITLE_TWO, File("/games/two"), "2.0.0")
            advanceUntilIdle()
            assertEquals(12_000_000L, vm.uiState.value.shaderCache?.sizeBytes)

            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(48_000_000L, vm.uiState.value.shaderCache?.sizeBytes)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the total cache bytes sum when opening the detail`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val caches = FakeShaderCacheRepository()
        caches.save(cacheRecord(TITLE_ONE, 48_000_000L))
        caches.save(cacheRecord(TITLE_TWO, 12_000_000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), caches, FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(60_000_000L, vm.uiState.value.totalShaderCacheBytes)

            vm.open(TITLE_TWO, File("/games/two"), "2.0.0")
            advanceUntilIdle()
            assertEquals(60_000_000L, vm.uiState.value.totalShaderCacheBytes)
        } finally {
            vm.close(TITLE_TWO)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing the shader cache lowers the total and keeps the other game`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val home = File(System.getProperty("java.io.tmpdir"), "nx2a_cache_total_${System.nanoTime()}")
        val one = File(home, "one").also { it.mkdirs() }
        val two = File(home, "two").also { it.mkdirs() }
        File(one, "vk_pipeline_cache.bin").writeText("cache one")
        File(two, "vk_pipeline_cache.bin").writeText("cache two")
        val caches = FakeShaderCacheRepository()
        caches.save(cacheRecord(TITLE_ONE, 48_000_000L))
        caches.save(cacheRecord(TITLE_TWO, 12_000_000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), caches, FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, one, "1.2.1")
            advanceUntilIdle()
            assertEquals(60_000_000L, vm.uiState.value.totalShaderCacheBytes)

            vm.clearShaderCache()
            assertEquals(12_000_000L, vm.uiState.value.totalShaderCacheBytes)
            assertFalse(File(one, "vk_pipeline_cache.bin").exists())
            assertTrue(File(two, "vk_pipeline_cache.bin").exists())
            assertEquals(12_000_000L, caches.recordFor(TITLE_TWO)?.sizeBytes)
            assertNull(caches.recordFor(TITLE_ONE))
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            home.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the compatibility record shows when opening the detail`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val db = FakeCompatDbRepository()
        db.save(CompatDbEntry(titleId = TITLE_ONE, gameVersion = "1.2.1",
            gpu = "Adreno (TM) 642L", preset = GameProfilePreset.QUALITY,
            outcome = CompatDbOutcome.RUNS_WELL, bootStartedAt = 1000L,
            bootElapsedMs = 45_000L, recordedAt = 5000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(CompatDbOutcome.RUNS_WELL, vm.uiState.value.compatDb?.outcome)
            assertEquals("Adreno (TM) 642L", vm.uiState.value.compatDb?.gpu)
            assertEquals(GameProfilePreset.QUALITY, vm.uiState.value.compatDb?.preset)
            assertEquals(45_000L, vm.uiState.value.compatDb?.bootElapsedMs)
            assertEquals(1000L, vm.uiState.value.compatDb?.bootStartedAt)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `refreshing the compatibility record files a good boot as running well`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.READY,
            outcome = BootOutcome.OK, endedAt = 46_000L, elapsedMs = 45_000L,
            fatalKind = FatalKind.NONE, fatalLine = "")
        val db = FakeCompatDbRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertNull(vm.uiState.value.compatDb)

            vm.refreshCompatDb("Adreno (TM) 642L", false)
            val first = vm.uiState.value.compatDb
            assertEquals(CompatDbOutcome.RUNS_WELL, first?.outcome)
            assertEquals("Adreno (TM) 642L", first?.gpu)
            assertEquals("1.2.1", first?.gameVersion)
            assertEquals(GameProfilePreset.COMPATIBILITY, first?.preset)
            assertEquals(1000L, first?.bootStartedAt)
            assertEquals(45_000L, first?.bootElapsedMs)
            assertTrue((first?.recordedAt ?: 0L) > 0L)
            assertEquals(first, db.recordFor(TITLE_ONE))

            // Registrar otra vez el mismo arranque no toca nada: la segunda
            // llamada no vuelve a estampar la hora (el registro es el mismo).
            vm.refreshCompatDb("Adreno (TM) 642L", false)
            assertEquals(first, vm.uiState.value.compatDb)
            assertEquals(first, db.recordFor(TITLE_ONE))
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an abandoned boot records nothing and keeps the last known result`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.SHADERS,
            outcome = BootOutcome.ABANDONED, endedAt = 2000L, elapsedMs = 1000L,
            fatalKind = FatalKind.NONE, fatalLine = "")
        val db = FakeCompatDbRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.refreshCompatDb("Adreno (TM) 642L", false)
            assertNull(vm.uiState.value.compatDb)
            assertNull(db.recordFor(TITLE_ONE))

            // Con un resultado anterior guardado, el intento abandonado no
            // lo pisa: el último resultado conocido sigue siendo el anterior.
            val known = CompatDbEntry(titleId = TITLE_ONE, outcome = CompatDbOutcome.RUNS_WELL,
                bootStartedAt = 500L, recordedAt = 4000L)
            db.save(known)
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.refreshCompatDb("Adreno (TM) 642L", false)
            assertEquals(known, vm.uiState.value.compatDb)
            assertEquals(known, db.recordFor(TITLE_ONE))
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a crash with low memory is recorded as a memory crash`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.RUNTIME,
            outcome = BootOutcome.CRASHED, endedAt = 3000L, elapsedMs = 2000L,
            fatalKind = FatalKind.NONE, fatalLine = "")
        val db = FakeCompatDbRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.refreshCompatDb("Adreno (TM) 642L", true)
            assertEquals(CompatDbOutcome.CRASH_MEMORY, vm.uiState.value.compatDb?.outcome)
            assertTrue(vm.uiState.value.compatDb?.memoryPressure ?: false)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `toggling a graphics issue moves a good boot to limited and back`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.READY,
            outcome = BootOutcome.OK, endedAt = 46_000L, elapsedMs = 45_000L,
            fatalKind = FatalKind.NONE, fatalLine = "")
        val db = FakeCompatDbRepository()
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.refreshCompatDb("Adreno (TM) 642L", false)
            assertEquals(CompatDbOutcome.RUNS_WELL, vm.uiState.value.compatDb?.outcome)

            vm.toggleGraphicsIssue(CompatGraphicsIssue.FLICKER)
            assertEquals(CompatDbOutcome.LIMITED, vm.uiState.value.compatDb?.outcome)
            assertEquals(listOf(CompatGraphicsIssue.FLICKER),
                vm.uiState.value.compatDb?.graphicsIssues)
            assertEquals(CompatDbOutcome.LIMITED, db.recordFor(TITLE_ONE)?.outcome)

            vm.toggleGraphicsIssue(CompatGraphicsIssue.FLICKER)
            assertEquals(CompatDbOutcome.RUNS_WELL, vm.uiState.value.compatDb?.outcome)
            assertEquals(emptyList<CompatGraphicsIssue>(),
                vm.uiState.value.compatDb?.graphicsIssues)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `toggling an issue with no record does nothing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(),
            FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.toggleGraphicsIssue(CompatGraphicsIssue.FLICKER)
            assertNull(vm.uiState.value.compatDb)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing the compatibility record forgets only this game`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        ledger.beginAttempt(TITLE_ONE, startedAt = 1000L, safeMode = false)
        ledger.recordEnd(TITLE_ONE, startedAt = 1000L, stage = BootStage.READY,
            outcome = BootOutcome.OK, endedAt = 46_000L, elapsedMs = 45_000L,
            fatalKind = FatalKind.NONE, fatalLine = "")
        val db = FakeCompatDbRepository()
        db.save(CompatDbEntry(titleId = TITLE_ONE, outcome = CompatDbOutcome.RUNS_WELL,
            bootStartedAt = 1000L, recordedAt = 5000L))
        db.save(CompatDbEntry(titleId = TITLE_TWO, outcome = CompatDbOutcome.BLACK_SCREEN,
            bootStartedAt = 2000L, recordedAt = 6000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), ledger, FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(CompatDbOutcome.RUNS_WELL, vm.uiState.value.compatDb?.outcome)

            vm.clearCompatDb()
            assertNull(vm.uiState.value.compatDb)
            assertNull(db.recordFor(TITLE_ONE))
            assertEquals(CompatDbOutcome.BLACK_SCREEN, db.recordFor(TITLE_TWO)?.outcome)
            // El libro y el perfil no se tocan al olvidar el registro.
            assertEquals(BootOutcome.OK, vm.uiState.value.bootLedger?.lastOutcome)
            assertEquals(TITLE_ONE, vm.uiState.value.gameProfile?.titleId)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `switching games keeps each compatibility record separate`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val db = FakeCompatDbRepository()
        db.save(CompatDbEntry(titleId = TITLE_ONE, outcome = CompatDbOutcome.RUNS_WELL,
            bootStartedAt = 1000L, recordedAt = 5000L))
        db.save(CompatDbEntry(titleId = TITLE_TWO, outcome = CompatDbOutcome.BLACK_SCREEN,
            bootStartedAt = 2000L, recordedAt = 6000L))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(), db, FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(CompatDbOutcome.RUNS_WELL, vm.uiState.value.compatDb?.outcome)

            vm.open(TITLE_TWO, File("/games/two"), "2.0.0")
            advanceUntilIdle()
            assertEquals(CompatDbOutcome.BLACK_SCREEN, vm.uiState.value.compatDb?.outcome)
            assertEquals(CompatDbOutcome.RUNS_WELL, db.recordFor(TITLE_ONE)?.outcome)
        } finally {
            vm.close(TITLE_TWO)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    private fun cacheRecord(titleId: String, sizeBytes: Long) = ShaderCacheRecord(
        titleId = titleId,
        key = ShaderCacheKey(
            titleId = titleId, gameVersion = "1.2.1",
            gpuRenderer = "Adreno (TM) 642L", driverLabel = ShaderCacheKey.SYSTEM_DRIVER,
            runtimeVersion = "0.4.1", preset = GameProfilePreset.COMPATIBILITY,
            shaderMode = ShaderMode.ON_DEMAND, resolutionScale = ResolutionScale.LOW),
        sizeBytes = sizeBytes,
        lastModifiedAt = 1_700_000_000_000L,
        structural = ShaderCacheStatus.OK,
        lastSeenAt = 1_700_000_100_000L,
    )

    /** El registro de la caché por juego, en memoria: el falso del repositorio. */
    private class FakeShaderCacheRepository : ShaderCacheRepository {

        private val stored = HashMap<String, ShaderCacheRecord>()

        override fun recordFor(titleId: String): ShaderCacheRecord? = stored[titleId]

        override fun allRecords(): List<ShaderCacheRecord> = stored.values.toList()

        override fun save(record: ShaderCacheRecord) {
            if (record.titleId.isNotEmpty()) stored[record.titleId] = record
        }

        override fun remove(titleId: String) {
            stored.remove(titleId)
        }
    }

    /** La base local de compatibilidad por juego, en memoria: el falso del repositorio (Fase 4). */
    private class FakeCompatDbRepository : CompatDbRepository {

        private val stored = HashMap<String, CompatDbEntry>()

        override fun recordFor(titleId: String): CompatDbEntry? = stored[titleId]

        override fun allRecords(): List<CompatDbEntry> = stored.values.toList()

        override fun save(record: CompatDbEntry) {
            if (record.titleId.isNotEmpty()) stored[record.titleId] = record
        }

        override fun remove(titleId: String) {
            stored.remove(titleId)
        }
    }

    private class FakeCompatTestRepository : CompatTestRepository {

        private val store = CompatTestStore()

        override fun sessionFor(titleId: String): CompatTestSession? = store.sessionFor(titleId)

        override fun saveSession(session: CompatTestSession) {
            store.putSession(session)
        }

        override fun removeSession(titleId: String) {
            store.removeSession(titleId)
        }

        override fun reportsFor(titleId: String): List<CompatTestReport> = store.reportsFor(titleId)

        override fun latestPerPreset(titleId: String): Map<GameProfilePreset, CompatTestReport> =
            store.latestPerPreset(titleId)

        override fun saveReport(report: CompatTestReport) {
            store.putReport(report)
        }

        override fun clearReports(titleId: String) {
            store.clearReports(titleId)
        }
    }


    private class FakeRunOptionsRepository : RunOptionsRepository {

        val readPacks = mutableListOf<File>()

        private val values = mutableMapOf<String, RunOptionsSnapshot>()

        override suspend fun read(pack: File): RunOptionsSnapshot {

            readPacks += pack

            return values.getOrPut(pack.path) { RunOptionsSnapshot(language = null, driver = null) }

        }

        override suspend fun update(
            pack: File, language: String?, driver: String?,
            replay: EnvSwitchChoice, menuButton: EnvSwitchChoice, movieFast: EnvSwitchChoice,
            externalDisplay: Boolean,
        ): RunOptionsSnapshot =
            RunOptionsSnapshot(language = language, driver = driver, replay = replay,
                menuButton = menuButton, movieFast = movieFast, externalDisplay = externalDisplay).also { values[pack.path] = it }

    }

    /** El libro de arranques por juego, en memoria: el falso del repositorio (Fase 3). */
    private class FakeBootLedgerRepository : BootLedgerRepository {

        private val stored = HashMap<String, BootLedgerEntry>()

        override fun entryFor(titleId: String): BootLedgerEntry =
            stored[titleId] ?: BootLedgerEntry(titleId = titleId)

        override fun save(entry: BootLedgerEntry) {
            if (entry.titleId.isNotEmpty()) stored[entry.titleId] = entry
        }

        override fun beginAttempt(titleId: String, startedAt: Long, safeMode: Boolean): BootLedgerEntry =
            entryFor(titleId).withAttempt(startedAt, safeMode).also { save(it) }

        override fun recordEnd(
            titleId: String, startedAt: Long, stage: BootStage, outcome: BootOutcome,
            endedAt: Long, elapsedMs: Long, fatalKind: FatalKind, fatalLine: String,
        ): BootLedgerEntry =
            entryFor(titleId).withEnd(startedAt, stage, outcome, endedAt, elapsedMs, fatalKind, fatalLine)
                .also { save(it) }

        override fun recordRecovery(
            titleId: String, preRecoveryProfile: GameTechnicalProfile,
            actions: List<RecoveryAction>, at: Long,
        ): BootLedgerEntry =
            entryFor(titleId).withRecovery(preRecoveryProfile, actions, at).also { save(it) }

        override fun undoRecovery(titleId: String): GameTechnicalProfile? {
            val current = stored[titleId] ?: return null
            val pre = current.preRecovery ?: return null
            save(current.withoutRecovery())
            return pre
        }

        override fun armSafeMode(titleId: String, at: Long) {
            save(entryFor(titleId).copy(safeModeArmedAt = at))
        }

        override fun consumeSafeModeArmed(titleId: String, now: Long): Boolean {
            val current = stored[titleId] ?: return false
            val armedAt = current.safeModeArmedAt
            if (armedAt <= 0L) return false
            save(current.copy(safeModeArmedAt = 0L))
            return now - armedAt < com.nx.android.domain.BootTimeouts.SAFE_MODE_ARM_MS
        }
    }

    /** Los perfiles por juego, en memoria: el falso del repositorio (sin preferencias). */

    private class FakeProfileRepository : GameTechnicalProfileRepository {

        private val stored = HashMap<String, GameTechnicalProfile>()

        override fun has(titleId: String): Boolean = stored.containsKey(titleId)

        override fun profileFor(titleId: String, gameVersion: String): GameTechnicalProfile {
            val current = stored[titleId]
            return current?.copy(gameVersion = gameVersion)
                ?: GameTechnicalProfile.recommended(titleId, gameVersion)
        }

        override fun save(profile: GameTechnicalProfile) {
            stored[profile.titleId] = profile.sanitized()
        }

        override fun restoreRecommended(titleId: String, gameVersion: String): GameTechnicalProfile {
            val stored = stored[titleId]
            val restored = GameTechnicalProfile.recommended(titleId, gameVersion).copy(
                lastWorking = stored?.lastWorking,
                quality = stored?.quality,
                experimental = stored?.experimental,
            )
            save(restored)
            return stored[titleId]!!
        }

        override fun restoreLastWorking(titleId: String): GameTechnicalProfile? {
            val current = stored[titleId] ?: return null
            val working = current.lastWorking ?: return null
            val restored = working.copy(
                titleId = titleId, gameVersion = current.gameVersion, lastWorking = current.lastWorking,
                quality = current.quality, experimental = current.experimental)
            save(restored)
            return stored[titleId]
        }

        override fun markWorking(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(lastWorking = current.copy(
                quality = null, experimental = null, lastWorking = null)))
        }

        override fun saveQuality(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(quality = current.copy(
                quality = null, experimental = null, lastWorking = null)))
        }

        override fun saveExperimental(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(experimental = current.copy(
                quality = null, experimental = null, lastWorking = null)))
        }

        override fun restoreQuality(titleId: String): GameTechnicalProfile? =
            restoreSlot(titleId) { it.quality }

        override fun restoreExperimental(titleId: String): GameTechnicalProfile? =
            restoreSlot(titleId) { it.experimental }

        private fun restoreSlot(
            titleId: String,
            slot: (GameTechnicalProfile) -> GameTechnicalProfile?,
        ): GameTechnicalProfile? {
            val current = stored[titleId] ?: return null
            val saved = slot(current) ?: return null
            val restored = saved.copy(
                titleId = titleId, gameVersion = current.gameVersion,
                lastWorking = current.lastWorking,
                quality = current.quality, experimental = current.experimental)
            save(restored)
            return stored[titleId]
        }

        override fun discardQuality(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(quality = null))
        }

        override fun discardExperimental(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(experimental = null))
        }
    }

    private class FakeSaveRepository : SaveRepository {

        override fun titleIdInPackage(name: String): String? = null

        override fun suggestedPackageName(titleId: String, gameName: String): String = "save.zip"

        override suspend fun export(titleId: String, gameName: String, target: SaveTarget): Result<Unit> =
            Result.failure(UnsupportedOperationException())

        override suspend fun import(titleId: String, source: SaveSource): Result<Unit> =
            Result.failure(UnsupportedOperationException())

        override suspend fun erase(titleId: String): Result<Boolean> =
            Result.failure(UnsupportedOperationException())

    }


    private class FakeSaveIo : SaveIo {

        override fun target(uri: Uri): SaveTarget = throw UnsupportedOperationException()

        override fun source(uri: Uri): SaveSource = throw UnsupportedOperationException()

    }


    /** The export is not what this test is about: it only has to be there. */

    private class FakeExportService : GameApkExportService {

        override fun export(game: GameRef, meta: com.nx.android.domain.ApkMeta,
                            onProgress: (GameApkExport.Progress) -> Unit,
                            log: (String) -> Unit): GameApkExport.Result = GameApkExport.Result(false, "not_used")

        override fun channel(): com.nx.android.domain.ChannelState = com.nx.android.domain.ChannelState.OFF

        override fun moveData(game: GameRef, packageName: String,
                              onProgress: (GameApkExport.Progress) -> Unit,
                              log: (String) -> Unit): Boolean = false

    }


    /** 导出身份的假存取：内存里一份，够预填与保存的用例 */

    private class FakeApkMetaStore : com.nx.android.domain.ApkMetaStore {

        private var saved: com.nx.android.domain.ApkMeta? = null

        private val used = mutableListOf<String>()

        override fun read(titleId: String): com.nx.android.domain.ApkMeta? = saved

        override fun write(titleId: String, meta: com.nx.android.domain.ApkMeta) { saved = meta }

        override fun usedVersions(titleId: String): List<String> = used

        override fun recordUsed(titleId: String, versionName: String) { used.add(0, versionName) }

    }


    // ---- Prueba automática de compatibilidad (Fase 5 de "Fases 1 a 10") ----

    private val goodTestLog = """
        [dm] 1.0s NX2A host on Android: files foo, RomFS bar, saves baz
        [dm] 2.0s GPU Adreno (TM) 642L (vendor 123, device 456), Vulkan 1.1
        [dm] 3.0s shader bundle foo: version 1, 100 shaders here
        [dm] 4.0s prewarm: 500 of 1200 pipelines
        [dm] 8.0s prewarm: 1200 of 1200 pipelines
        [dm] 9.0s swapchain foo format 1, 3 images here
        [dm] 12.5s replay up to present 600: draws 100
    """.trimIndent()

    private fun testVm(
        ledger: FakeBootLedgerRepository = FakeBootLedgerRepository(),
        tests: FakeCompatTestRepository = FakeCompatTestRepository(),
    ) = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
        FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
        FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
        FakeProfileRepository(), ledger, FakeShaderCacheRepository(),
        FakeCompatDbRepository(), tests)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `starting a test arms a session with the current preset and a 60 second deadline`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertNull(vm.uiState.value.compatTest)

            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val session = vm.uiState.value.compatTest
            assertEquals(GameProfilePreset.COMPATIBILITY, session?.preset)
            assertEquals("1.2.1", session?.gameVersion)
            assertEquals("Adreno (TM) 642L", session?.gpu)
            assertEquals(CompatTest.MAX_DURATION_MS,
                (session?.deadlineMs ?: 0L) - (session?.startedAt ?: 0L))
            assertEquals(2_000_000_000L, session?.freeRamBeforeBytes)
            assertEquals(10_000_000L, session?.cacheBytesBefore)
            assertEquals(session, tests.sessionFor(TITLE_ONE))

            // Una segunda prueba encima no hace nada: la primera sigue.
            vm.startCompatTest("Adreno (TM) 642L", 1_000_000_000L, 0L)
            assertEquals(session, vm.uiState.value.compatTest)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `observing READY closes the test as PASSED`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val started = vm.uiState.value.compatTest?.startedAt ?: 0L
            assertTrue(started > 0L)

            vm.observeCompatTest(goodTestLog, 48_000_000L, 1_500_000_000L, false, started + 14_000L)
            assertNull(vm.uiState.value.compatTest)
            assertNull(tests.sessionFor(TITLE_ONE))
            val reports = vm.uiState.value.compatTestReports
            assertEquals(1, reports.size)
            assertEquals(CompatTestOutcome.PASSED, reports[0].outcome)
            assertEquals(BootStage.READY, reports[0].stage)
            assertEquals(12_500L, reports[0].firstImageMs)
            assertEquals(14_000L, reports[0].bootMs)
            assertEquals(1_200L, reports[0].shadersCompiled)
            assertEquals(600L, reports[0].presents)
            assertEquals(500_000_000L, reports[0].memoryApproxBytes)
            assertEquals(38_000_000L, reports[0].cacheGrowthBytes)
            assertEquals(reports, tests.reportsFor(TITLE_ONE))
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `observing past the deadline closes the test as TIMED_OUT`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val started = vm.uiState.value.compatTest?.startedAt ?: 0L

            val shadersLog = "[dm] 3.0s shader bundle foo: version 1, 100 shaders here\n" +
                "[dm] 4.0s prewarm: 100 of 1200 pipelines"
            vm.observeCompatTest(shadersLog, 12_000_000L, 1_800_000_000L, false, started + 61_000L)
            assertNull(vm.uiState.value.compatTest)
            val reports = vm.uiState.value.compatTestReports
            assertEquals(1, reports.size)
            assertEquals(CompatTestOutcome.TIMED_OUT, reports[0].outcome)
            assertEquals(CompatTest.MAX_DURATION_MS, reports[0].bootMs)
            assertEquals(BootStage.SHADERS, reports[0].stage)
            assertEquals(100L, reports[0].shadersCompiled)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `finishing from a good ledger closes the test as PASSED`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val tests = FakeCompatTestRepository()
        val vm = testVm(ledger = ledger, tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val started = vm.uiState.value.compatTest?.startedAt ?: 0L

            ledger.beginAttempt(TITLE_ONE, startedAt = started, safeMode = false)
            ledger.recordEnd(TITLE_ONE, startedAt = started, stage = BootStage.READY,
                outcome = BootOutcome.OK, endedAt = started + 45_000L, elapsedMs = 45_000L,
                fatalKind = FatalKind.NONE, fatalLine = "")
            vm.finishCompatTest(goodTestLog, 48_000_000L, 1_500_000_000L, false, started + 46_000L)
            assertNull(vm.uiState.value.compatTest)
            val reports = vm.uiState.value.compatTestReports
            assertEquals(1, reports.size)
            assertEquals(CompatTestOutcome.PASSED, reports[0].outcome)
            assertEquals(45_000L, reports[0].bootMs)
            assertEquals(started, reports[0].startedAt)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `finishing from an abandoned boot closes the test without a report`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val tests = FakeCompatTestRepository()
        val vm = testVm(ledger = ledger, tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val started = vm.uiState.value.compatTest?.startedAt ?: 0L

            ledger.beginAttempt(TITLE_ONE, startedAt = started, safeMode = false)
            ledger.recordEnd(TITLE_ONE, startedAt = started, stage = BootStage.RUNTIME,
                outcome = BootOutcome.ABANDONED, endedAt = started + 5_000L, elapsedMs = 5_000L,
                fatalKind = FatalKind.NONE, fatalLine = "")
            vm.finishCompatTest("", 10_000_000L, 2_000_000_000L, false, started + 6_000L)
            assertNull(vm.uiState.value.compatTest)
            assertTrue(vm.uiState.value.compatTestReports.isEmpty())
            assertTrue(tests.reportsFor(TITLE_ONE).isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `cancelling a test leaves no report and touches nothing else`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = FakeBootLedgerRepository()
        val tests = FakeCompatTestRepository()
        val vm = testVm(ledger = ledger, tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            assertTrue(vm.uiState.value.compatTest != null)

            vm.cancelCompatTest()
            assertNull(vm.uiState.value.compatTest)
            assertNull(tests.sessionFor(TITLE_ONE))
            assertTrue(vm.uiState.value.compatTestReports.isEmpty())
            assertTrue(vm.uiState.value.gameProfile != null)
            assertTrue(vm.uiState.value.bootLedger != null)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an expired session is dropped silently when opening the detail`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        val now = System.currentTimeMillis()
        tests.saveSession(CompatTestSession(titleId = TITLE_ONE,
            preset = GameProfilePreset.QUALITY, gameVersion = "1.2.1",
            gpu = "Adreno (TM) 642L", startedAt = now - 120_000L,
            deadlineMs = now - 60_000L, freeRamBeforeBytes = 2_000_000_000L,
            cacheBytesBefore = 10_000_000L))
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertNull(vm.uiState.value.compatTest)
            assertNull(tests.sessionFor(TITLE_ONE))
            assertTrue(vm.uiState.value.compatTestReports.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing test reports forgets only this game`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        tests.saveReport(CompatTestReport(titleId = TITLE_ONE,
            preset = GameProfilePreset.COMPATIBILITY, startedAt = 1L,
            outcome = CompatTestOutcome.PASSED))
        tests.saveReport(CompatTestReport(titleId = TITLE_TWO,
            preset = GameProfilePreset.COMPATIBILITY, startedAt = 2L,
            outcome = CompatTestOutcome.FAILED))
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.compatTestReports.size)

            vm.clearCompatTestReports()
            assertTrue(vm.uiState.value.compatTestReports.isEmpty())
            assertTrue(tests.reportsFor(TITLE_ONE).isEmpty())
            assertEquals(1, tests.reportsFor(TITLE_TWO).size)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a live session survives reopening the detail before its deadline`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tests = FakeCompatTestRepository()
        val vm = testVm(tests = tests)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.startCompatTest("Adreno (TM) 642L", 2_000_000_000L, 10_000_000L)
            val session = vm.uiState.value.compatTest
            assertTrue(session != null)

            vm.close(TITLE_ONE)
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(session, vm.uiState.value.compatTest)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    private companion object {

        const val TITLE_ONE = "0100000000010000"

        const val TITLE_TWO = "0100000000018000"

    }

}

