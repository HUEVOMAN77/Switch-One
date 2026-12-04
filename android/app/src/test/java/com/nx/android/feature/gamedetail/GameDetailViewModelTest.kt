package com.nx.android.feature.gamedetail


import androidx.lifecycle.SavedStateHandle

import androidx.lifecycle.ViewModelStore

import android.net.Uri

import com.nx.android.data.Gamespec

import com.nx.android.data.HttpAnswer

import com.nx.android.data.ModSearchHttpClient

import com.nx.android.data.ModSearchNotifier

import com.nx.android.data.ProfileUpdateHttpClient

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
import com.nx.android.domain.ControlImportStatus
import com.nx.android.domain.ControlProfileJson
import com.nx.android.domain.TouchButton
import com.nx.android.domain.TouchButtonAdjust
import com.nx.android.domain.TouchLayout
import com.nx.android.domain.FatalKind
import com.nx.android.domain.AudioError
import com.nx.android.domain.AudioErrorKind
import com.nx.android.domain.AudioErrorRepository
import com.nx.android.domain.AudioSettings
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.DEVICE_REC_RULES_FILE
import com.nx.android.domain.ModContentKind
import com.nx.android.domain.ModInstallStatus
import com.nx.android.domain.ModSearch
import com.nx.android.domain.ModSearchClient
import com.nx.android.domain.ModSearchEntry
import com.nx.android.domain.ModSearchNotice
import com.nx.android.domain.ModSearchRepository
import com.nx.android.domain.ModSearchResult
import com.nx.android.domain.ModSearchRunState
import com.nx.android.domain.ModSourceId
import com.nx.android.domain.ProfileIndex
import com.nx.android.domain.ProfileIndexFile
import com.nx.android.domain.ProfileIndexJson
import com.nx.android.domain.ProfileUpdate
import com.nx.android.domain.ProfileUpdateRepository
import com.nx.android.domain.ProfileUpdateStatus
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

import org.junit.Assert.assertNotNull

import org.junit.Test

import java.io.File

import java.nio.file.Files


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

    // ---- Fase 10 de "Fases 1 a 10": el audio ----

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `open loads this game's audio errors and clear forgets them`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fakeAudio = FakeAudioErrorRepository()
        fakeAudio.record(TITLE_ONE, listOf(
            AudioError(1000L, AudioErrorKind.NO_SOUND, "no DeviceSink", true),
            AudioError(2000L, AudioErrorKind.DEVICE_STALL, "no callback", false),
        ))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(),
            FakeCompatDbRepository(), FakeCompatTestRepository(), audioErrorRepository = fakeAudio)
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.audioErrors.size)
            assertEquals(AudioErrorKind.DEVICE_STALL, vm.uiState.value.audioErrors[0].kind)
            assertEquals(false, vm.uiState.value.audioErrors[0].sounding)
            assertEquals(AudioErrorKind.NO_SOUND, vm.uiState.value.audioErrors[1].kind)

            vm.clearAudioErrors()
            assertTrue(vm.uiState.value.audioErrors.isEmpty())
            assertTrue(fakeAudio.errorsFor(TITLE_ONE).isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `open seeds the audio knobs from the pack rows for a new profile`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val root = Files.createTempDirectory("nx2a-detail-audio").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText(
                "DM_AUDREN_CATCHUP_FRAMES=200\nDM_MOVIE_AUDIO_SLOTS=8\n")
            val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
                FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
                FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
                FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(),
                FakeCompatDbRepository(), FakeCompatTestRepository())
            try {
                vm.open(TITLE_ONE, pack)
                advanceUntilIdle()
                assertEquals(200, vm.uiState.value.gameProfile?.audio?.audrenCatchupFrames)
                assertEquals(8, vm.uiState.value.gameProfile?.audio?.movieAudioSlots)
                assertEquals(100, vm.uiState.value.gameProfile?.audio?.volumePercent)
            } finally {
                vm.close(TITLE_ONE)
                advanceUntilIdle()
                Dispatchers.resetMain()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `open seeds the audio knobs from the pack rows for an existing profile with no audio value`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val root = Files.createTempDirectory("nx2a-detail-audio-existing").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText(
                "DM_AUDREN_CATCHUP_FRAMES=200\nDM_MOVIE_AUDIO_SLOTS=8\n")
            val profiles = FakeProfileRepository()
            profiles.save(GameTechnicalProfile.recommended(TITLE_ONE, ""))
            val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
                FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
                FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
                profiles, FakeBootLedgerRepository(), FakeShaderCacheRepository(),
                FakeCompatDbRepository(), FakeCompatTestRepository())
            try {
                vm.open(TITLE_ONE, pack)
                advanceUntilIdle()
                assertEquals(200, vm.uiState.value.gameProfile?.audio?.audrenCatchupFrames)
                assertEquals(8, vm.uiState.value.gameProfile?.audio?.movieAudioSlots)
                assertEquals(100, vm.uiState.value.gameProfile?.audio?.volumePercent)
            } finally {
                vm.close(TITLE_ONE)
                advanceUntilIdle()
                Dispatchers.resetMain()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `open does not overwrite the audio knobs a player set on an existing profile`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val root = Files.createTempDirectory("nx2a-detail-audio-kept").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText(
                "DM_AUDREN_CATCHUP_FRAMES=200\nDM_MOVIE_AUDIO_SLOTS=8\n")
            val profiles = FakeProfileRepository()
            profiles.save(GameTechnicalProfile.recommended(TITLE_ONE, "").copy(
                audio = AudioSettings(volumePercent = 50, audrenCatchupFrames = 100, movieAudioSlots = 16)))
            val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
                FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
                FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
                profiles, FakeBootLedgerRepository(), FakeShaderCacheRepository(),
                FakeCompatDbRepository(), FakeCompatTestRepository())
            try {
                vm.open(TITLE_ONE, pack)
                advanceUntilIdle()
                assertEquals(50, vm.uiState.value.gameProfile?.audio?.volumePercent)
                assertEquals(100, vm.uiState.value.gameProfile?.audio?.audrenCatchupFrames)
                assertEquals(16, vm.uiState.value.gameProfile?.audio?.movieAudioSlots)
            } finally {
                vm.close(TITLE_ONE)
                advanceUntilIdle()
                Dispatchers.resetMain()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `updateProfile keeps the audio settings for this game`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
            FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
            FakeProfileRepository(), FakeBootLedgerRepository(), FakeShaderCacheRepository(),
            FakeCompatDbRepository(), FakeCompatTestRepository())
        try {
            vm.open(TITLE_ONE, File("/games/one"))
            advanceUntilIdle()
            val profile = vm.uiState.value.gameProfile!!
            vm.updateProfile(profile.copy(
                audio = AudioSettings(volumePercent = 50, audrenCatchupFrames = 100, movieAudioSlots = 16)))
            advanceUntilIdle()
            assertEquals(50, vm.uiState.value.gameProfile?.audio?.volumePercent)
            assertEquals(100, vm.uiState.value.gameProfile?.audio?.audrenCatchupFrames)
            assertEquals(16, vm.uiState.value.gameProfile?.audio?.movieAudioSlots)
        } finally {
            vm.close(TITLE_ONE)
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

    /** El registro de errores de audio por juego, en memoria: el falso del repositorio. */
    private class FakeAudioErrorRepository : AudioErrorRepository {

        private val logs = HashMap<String, List<AudioError>>()

        override fun errorsFor(titleId: String): List<AudioError> =
            logs[titleId] ?: emptyList()

        override fun record(titleId: String, errors: List<AudioError>) {
            logs[titleId] = ((logs[titleId] ?: emptyList()) + errors)
                .sortedByDescending { it.at }
        }

        override fun clear(titleId: String) {
            logs[titleId] = emptyList()
        }
    }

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
        profileUpdate: ProfileUpdateRepository = ProfileUpdateRepository.inMemory(),
        modSearch: ModSearchRepository = ModSearchRepository.inMemory(),
        modSearchClient: ModSearchClient = ModSearchClient.noop(),
        profileUpdateClient: ProfileUpdateHttpClient = ProfileUpdateHttpClient.noop(),
        modSearchNotifier: ModSearchNotifier = ModSearchNotifier.noop(),
    ) = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(),
        FakeRunOptionsRepository(), FakeExportService(), com.nx.android.appstate.ExportState(),
        FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null },
        FakeProfileRepository(), ledger, FakeShaderCacheRepository(),
        FakeCompatDbRepository(), tests, profileUpdate, modSearch,
        modSearchClient, profileUpdateClient, modSearchNotifier)

    /** Un notificador que apunta cada aviso (para probar la búsqueda automática). */
    private class RecordingNotifier : ModSearchNotifier {
        var gameName: String? = null
        val calls = mutableListOf<Triple<String, Int, ModSourceId>>()
        override fun notifyFound(titleId: String, gameName: String, totalFound: Int, firstSource: ModSourceId) {
            this.gameName = gameName
            calls += Triple(titleId, totalFound, firstSource)
        }
    }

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


    // ---- Actualizaciones de perfiles y búsqueda de traducciones (Fase 7 de "Fases 1 a 10") ----

    private fun indexFor(version: Int, files: Map<String, String>): ProfileIndex {
        val entries = files.map { (name, text) ->
            val bytes = text.toByteArray(Charsets.UTF_8)
            ProfileIndexFile(name, ProfileUpdate.sha256Hex(bytes), bytes.size.toLong())
        }
        return ProfileIndex(
            version = version,
            publishedAt = 1_700_000_000_000L,
            files = entries,
            indexSha256 = ProfileUpdate.indexHash(version, 1_700_000_000_000L, entries),
        )
    }

    private fun modResult(
        id: String = "GAMEBANANA:123",
        titleId: String = TITLE_ONE,
        targetVersion: String = "1.2.1",
        region: String = "",
        sha256: String = "a".repeat(64),
        sizeBytes: Long = 0L,
        downloadUrl: String = "https://gamebanana.com/dl/123",
    ) = ModSearchResult(
        id = id,
        source = ModSourceId.GAMEBANANA,
        name = "Traducción al español latino",
        author = "Alguien",
        license = "CC BY 4.0",
        titleId = titleId,
        targetVersion = targetVersion,
        region = region,
        language = "es",
        kind = ModContentKind.TRANSLATION,
        sizeBytes = sizeBytes,
        updatedAt = 1_700_000_000_000L,
        sha256 = sha256,
        originUrl = "https://gamebanana.com/mods/123",
        downloadUrl = downloadUrl,
        instructions = "Instalar y jugar.",
        limitations = "Solo textos.",
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `opening the detail loads the profile update state and the mod search state`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val profileUpdate = ProfileUpdateRepository.inMemory()
        val rules = "[{\"id\":\"one\"}]"
        profileUpdate.applyIndex(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules)),
            mapOf(DEVICE_REC_RULES_FILE to rules))
        val modSearch = ModSearchRepository.inMemory()
        modSearch.recordSearch(ModSearchEntry(1000L, ModSourceId.GAMEBANANA, TITLE_ONE, 1),
            listOf(modResult()))
        modSearch.setNotice(ModSearchNotice(TITLE_ONE, ModSourceId.GAMEBANANA, modResult(), 1, 1000L))
        val vm = testVm(profileUpdate = profileUpdate, modSearch = modSearch)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(rules, vm.uiState.value.profileUpdateRulesJson)
            assertNotNull(vm.uiState.value.modSearchNotice)
            assertEquals(ModSearchRunState.NOTICE_PENDING, vm.uiState.value.modSearchRun)
            assertEquals(1, vm.uiState.value.modSearchLastResults.size)
            assertTrue(vm.uiState.value.modSearchEnabled)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `checking for profile updates records the attempt as not connected`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            // La revisión suspende hasta terminar (la llamada de red va
            // en IO): se llama directamente, no por el botón.
            vm.checkProfileUpdateNow()
            assertEquals(ProfileUpdateStatus.CHECK_NOT_CONNECTED,
                vm.uiState.value.profileUpdate?.status)
            assertTrue((vm.uiState.value.profileUpdate?.lastCheckedAt ?: 0L) > 0L)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `checking for profile updates applies a newer index from the client`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rules = "[{\"id\":\"one\"}]"
        val index = indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules))
        val client = ProfileUpdateHttpClient(httpGet = { url, _ ->
            if (url.endsWith(ProfileUpdateHttpClient.PROFILE_INDEX_FILE)) {
                HttpAnswer(200, ProfileIndexJson.encode(index))
            } else {
                HttpAnswer(200, rules)
            }
        })
        val vm = testVm(profileUpdateClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.checkProfileUpdateNow()
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(ProfileUpdateStatus.APPLIED, vm.uiState.value.profileUpdate?.status)
            assertEquals(rules, vm.uiState.value.profileUpdateRulesJson)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `checking for profile updates says up to date when the index is not newer`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rules = "[{\"id\":\"one\"}]"
        val index = indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules))
        val client = ProfileUpdateHttpClient(httpGet = { url, _ ->
            if (url.endsWith(ProfileUpdateHttpClient.PROFILE_INDEX_FILE)) {
                HttpAnswer(200, ProfileIndexJson.encode(index))
            } else {
                HttpAnswer(200, rules)
            }
        })
        val vm = testVm(profileUpdateClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.checkProfileUpdateNow()
            assertEquals(ProfileUpdateStatus.APPLIED, vm.uiState.value.profileUpdate?.status)
            vm.checkProfileUpdateNow()
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(ProfileUpdateStatus.CURRENT, vm.uiState.value.profileUpdate?.status)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `checking for profile updates records a broken index as a verify failure`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val client = ProfileUpdateHttpClient(httpGet = { _, _ ->
            HttpAnswer(200, "esto no es un índice")
        })
        val vm = testVm(profileUpdateClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.checkProfileUpdateNow()
            assertEquals(ProfileUpdateStatus.VERIFY_FAILED, vm.uiState.value.profileUpdate?.status)
            assertEquals("hash_mismatch", vm.uiState.value.profileUpdate?.lastError)
            assertEquals(0, vm.uiState.value.profileUpdate?.currentVersion)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `checking for profile updates records a published nothing as up to date`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val client = ProfileUpdateHttpClient(httpGet = { _, _ -> HttpAnswer(404, null) })
        val vm = testVm(profileUpdateClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.checkProfileUpdateNow()
            assertEquals(ProfileUpdateStatus.CURRENT, vm.uiState.value.profileUpdate?.status)
            assertEquals(0, vm.uiState.value.profileUpdate?.currentVersion)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `applying a verified index through the viewmodel updates the state`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val rules = "[{\"id\":\"one\"}]"
            val index = indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules))
            vm.applyProfileIndex(ProfileIndexJson.encode(index), mapOf(DEVICE_REC_RULES_FILE to rules))
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(ProfileUpdateStatus.APPLIED, vm.uiState.value.profileUpdate?.status)
            assertEquals(rules, vm.uiState.value.profileUpdateRulesJson)
            // Un índice que no verifica no cambia nada.
            vm.applyProfileIndex(ProfileIndexJson.encode(index.copy(version = 2)),
                mapOf(DEVICE_REC_RULES_FILE to rules))
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(ProfileUpdateStatus.VERIFY_FAILED, vm.uiState.value.profileUpdate?.status)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `rolling back through the viewmodel restores the previous version`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val rules1 = "[{\"id\":\"one\"}]"
            val rules2 = "[{\"id\":\"two\"}]"
            vm.applyProfileIndex(ProfileIndexJson.encode(indexFor(1, mapOf(DEVICE_REC_RULES_FILE to rules1))),
                mapOf(DEVICE_REC_RULES_FILE to rules1))
            vm.applyProfileIndex(ProfileIndexJson.encode(indexFor(2, mapOf(DEVICE_REC_RULES_FILE to rules2))),
                mapOf(DEVICE_REC_RULES_FILE to rules2))
            vm.rollbackProfileIndex()
            assertEquals(1, vm.uiState.value.profileUpdate?.currentVersion)
            assertEquals(rules1, vm.uiState.value.profileUpdateRulesJson)
            assertEquals(ProfileUpdateStatus.ROLLED_BACK, vm.uiState.value.profileUpdate?.status)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the automatic search is due when the game was never searched`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(ModSearchRunState.DUE, vm.uiState.value.modSearchRun)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `delivering search results for this game leaves a notice and history`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.deliverModSearchResults(ModSourceId.GAMEBANANA, listOf(modResult()))
            assertNotNull(vm.uiState.value.modSearchNotice)
            assertEquals(ModSearchRunState.NOTICE_PENDING, vm.uiState.value.modSearchRun)
            assertEquals(1, vm.uiState.value.modSearchLastResults.size)
            assertEquals(1, vm.uiState.value.modSearchHistory.searches.size)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `delivering results for another game leaves no notice`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.deliverModSearchResults(ModSourceId.GAMEBANANA, listOf(modResult(titleId = TITLE_TWO)))
            assertNull(vm.uiState.value.modSearchNotice)
            assertTrue(vm.uiState.value.modSearchLastResults.isEmpty())
            // La búsqueda se anotó para este juego (0 resultados): ya no toca buscar.
            assertEquals(ModSearchRunState.IDLE, vm.uiState.value.modSearchRun)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `accepting a verified result records it and clears the notice`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            // Sin descarga directa: aceptar no lanza ninguna descarga (el
            // jugador baja el archivo desde la página); la descarga se
            // prueba aparte.
            val accepted = modResult(downloadUrl = "")
            vm.deliverModSearchResults(ModSourceId.GAMEBANANA, listOf(accepted))
            vm.acceptModSearchResult(accepted)
            assertEquals(accepted, vm.uiState.value.modSearchAccepted)
            assertNull(vm.uiState.value.modSearchNotice)
            assertNull(vm.uiState.value.modSearchFailure)
            assertFalse(vm.uiState.value.modSearchDownloading)
            val installs = vm.uiState.value.modSearchHistory.installs
            assertEquals(1, installs.size)
            assertEquals(ModInstallStatus.ACCEPTED, installs[0].status)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the automatic search on open delivers results and notifies`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val nexusJson = "{\"data\":{\"mods\":{\"totalCount\":1,\"nodes\":[{" +
            "\"modId\":123,\"uid\":\"abc\",\"name\":\"Traducción al español latino\"," +
            "\"version\":\"1.0\",\"author\":\"Alguien\",\"summary\":\"Textos en español.\"," +
            "\"downloads\":100,\"endorsements\":5," +
            "\"createdAt\":\"2026-01-01T00:00:00Z\",\"updatedAt\":\"2026-06-01T00:00:00Z\"," +
            "\"uploader\":{\"name\":\"Alguien\",\"memberId\":1}," +
            "\"game\":{\"domainName\":\"zelda\"}}]}}}"
        val client = ModSearchHttpClient(httpPostJson = { _, _, _ -> HttpAnswer(200, nexusJson) })
        val notifier = RecordingNotifier()
        val vm = testVm(modSearchClient = client, modSearchNotifier = notifier)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            // La búsqueda corre en Dispatchers.IO (un hilo real): esperar
            // a que se asiente antes de afirmar.
            val deadline = System.currentTimeMillis() + 5_000L
            while (vm.uiState.value.modSearchHistory.searches.isEmpty() &&
                System.currentTimeMillis() < deadline) {
                Thread.sleep(50)
                advanceUntilIdle()
            }
            advanceUntilIdle()
            val notice = vm.uiState.value.modSearchNotice
            assertNotNull(notice)
            assertEquals(ModSourceId.NEXUS_MODS, notice?.source)
            assertEquals("NEXUS_MODS:123", notice?.result?.id)
            assertEquals("https://www.nexusmods.com/zelda/mods/123", notice?.result?.originUrl)
            assertEquals(ModSearchRunState.NOTICE_PENDING, vm.uiState.value.modSearchRun)
            assertEquals(1, vm.uiState.value.modSearchLastResults.size)
            // Una entrada por fuente (las 4 prendidas): solo Nexus trae algo.
            assertEquals(4, vm.uiState.value.modSearchHistory.searches.size)
            assertEquals(1, notifier.calls.size)
            assertEquals(Triple(TITLE_ONE, 1, ModSourceId.NEXUS_MODS), notifier.calls[0])
            assertEquals("one", notifier.gameName)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `accepting an unverified result fails without recording`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.acceptModSearchResult(modResult(targetVersion = "9.9.9"))
            assertEquals("match", vm.uiState.value.modSearchFailure)
            assertNull(vm.uiState.value.modSearchAccepted)
            assertTrue(vm.uiState.value.modSearchHistory.installs.isEmpty())
            // Sin hash publicado tampoco se acepta.
            vm.acceptModSearchResult(modResult(sha256 = ""))
            assertEquals("safety", vm.uiState.value.modSearchFailure)
            assertTrue(vm.uiState.value.modSearchHistory.installs.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `installing a result verifies the file hash before importing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        val zip = File.createTempFile("traduccion", ".zip")
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val bytes = "contenido del mod".toByteArray(Charsets.UTF_8)
            zip.writeBytes(bytes)
            val good = modResult(sha256 = ModSearch.sha256Hex(bytes), sizeBytes = bytes.size.toLong())
            vm.installModSearchResult(good, zip)
            // La importación no puede correr aquí (el test no tiene
            // tienda de mods): queda aceptado, con el archivo anotado,
            // y el fallo lo dice — nunca instalado.
            assertEquals("import", vm.uiState.value.modSearchFailure)
            val installs = vm.uiState.value.modSearchHistory.installs
            assertEquals(1, installs.size)
            assertEquals(ModInstallStatus.ACCEPTED, installs[0].status)
            assertEquals(0L, installs[0].installedAt)
            assertEquals(zip.name, installs[0].zipName)
            assertEquals(ModSearch.sha256Hex(bytes), installs[0].zipSha256)
            // Otro contenido con el mismo resultado ya no verifica.
            zip.writeBytes("otro contenido".toByteArray(Charsets.UTF_8))
            vm.installModSearchResult(good, zip)
            assertEquals("hash", vm.uiState.value.modSearchFailure)
            assertEquals(1, vm.uiState.value.modSearchHistory.installs.size)
        } finally {
            zip.delete()
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `uninstalling and restoring a recorded install mark it so`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        val zip = File.createTempFile("traduccion", ".zip")
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val bytes = "contenido del mod".toByteArray(Charsets.UTF_8)
            zip.writeBytes(bytes)
            val good = modResult(sha256 = ModSearch.sha256Hex(bytes), sizeBytes = bytes.size.toLong())
            vm.installModSearchResult(good, zip)
            // Sin tienda de mods en el test, la importación no corre:
            // queda aceptado (no instalado) y se puede desinstalar igual.
            assertEquals("import", vm.uiState.value.modSearchFailure)
            assertEquals(ModInstallStatus.ACCEPTED,
                vm.uiState.value.modSearchHistory.installs[0].status)
            vm.uninstallModSearchResult(good)
            assertEquals(ModInstallStatus.UNINSTALLED,
                vm.uiState.value.modSearchHistory.installs[0].status)
            vm.restoreModSearchOriginal(good)
            assertEquals(ModInstallStatus.RESTORED,
                vm.uiState.value.modSearchHistory.installs[0].status)
        } finally {
            zip.delete()
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `downloading an accepted result verifies it and records the import honestly`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val bytes = "contenido del mod".toByteArray(Charsets.UTF_8)
        var downloaded: File? = null
        val client = ModSearchHttpClient(httpDownload = { _, dest, _ ->
            dest.writeBytes(bytes)
            downloaded = dest
            true
        })
        // Búsqueda reciente: al abrir no se lanza la búsqueda automática.
        val modSearch = ModSearchRepository.inMemory()
        modSearch.recordSearch(ModSearchEntry(System.currentTimeMillis(), ModSourceId.GAMEBANANA, TITLE_ONE, 0),
            emptyList())
        val vm = testVm(modSearch = modSearch, modSearchClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val good = modResult(sha256 = ModSearch.sha256Hex(bytes), sizeBytes = bytes.size.toLong())
            vm.downloadAndInstallAccepted(good)
            assertFalse(vm.uiState.value.modSearchDownloading)
            // La descarga y el hash pasaron, pero la importación no
            // puede correr aquí (sin tienda de mods): aceptado, no
            // instalado, y el fallo lo dice.
            assertEquals("import", vm.uiState.value.modSearchFailure)
            val installs = vm.uiState.value.modSearchHistory.installs
            assertEquals(1, installs.size)
            assertEquals(ModInstallStatus.ACCEPTED, installs[0].status)
            assertEquals(ModSearch.sha256Hex(bytes), installs[0].zipSha256)
            // El temporal se borró al terminar la importación.
            assertNotNull(downloaded)
            assertFalse(downloaded?.exists() == true)
        } finally {
            downloaded?.delete()
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a failed download installs nothing and says so`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val client = ModSearchHttpClient(httpDownload = { _, _, _ -> false })
        val modSearch = ModSearchRepository.inMemory()
        modSearch.recordSearch(ModSearchEntry(System.currentTimeMillis(), ModSourceId.GAMEBANANA, TITLE_ONE, 0),
            emptyList())
        val vm = testVm(modSearch = modSearch, modSearchClient = client)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.downloadAndInstallAccepted(modResult())
            assertFalse(vm.uiState.value.modSearchDownloading)
            assertEquals("download", vm.uiState.value.modSearchFailure)
            assertTrue(vm.uiState.value.modSearchHistory.installs.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an accepted result without a direct download waits for the file`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val modSearch = ModSearchRepository.inMemory()
        modSearch.recordSearch(ModSearchEntry(System.currentTimeMillis(), ModSourceId.GAMEBANANA, TITLE_ONE, 0),
            emptyList())
        val vm = testVm(modSearch = modSearch)
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.downloadAndInstallAccepted(modResult(downloadUrl = ""))
            assertFalse(vm.uiState.value.modSearchDownloading)
            assertNull(vm.uiState.value.modSearchFailure)
            assertTrue(vm.uiState.value.modSearchHistory.installs.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `dismissing the notice clears it without recording`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.deliverModSearchResults(ModSourceId.GAMEBANANA, listOf(modResult()))
            vm.dismissModSearchNotice()
            assertNull(vm.uiState.value.modSearchNotice)
            assertTrue(vm.uiState.value.modSearchHistory.installs.isEmpty())
            assertEquals(ModSearchRunState.IDLE, vm.uiState.value.modSearchRun)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `disabling mod search in the viewmodel turns the run state off`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(ModSearchRunState.DUE, vm.uiState.value.modSearchRun)
            vm.setModSearchEnabled(false)
            assertFalse(vm.uiState.value.modSearchEnabled)
            assertEquals(ModSearchRunState.DISABLED, vm.uiState.value.modSearchRun)
            vm.setModSearchEnabled(true)
            assertEquals(ModSearchRunState.DUE, vm.uiState.value.modSearchRun)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `clearing the mod search history forgets searches`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.deliverModSearchResults(ModSourceId.GAMEBANANA, listOf(modResult()))
            vm.clearModSearchHistory()
            assertTrue(vm.uiState.value.modSearchHistory.searches.isEmpty())
            assertTrue(vm.uiState.value.modSearchLastResults.isEmpty())
            assertEquals(ModSearchRunState.DUE, vm.uiState.value.modSearchRun)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }


    // ---- Informe de compatibilidad (Fase 8 de "Fases 1 a 10") ----

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the report options default to mods on and full log off`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.compatReportIncludeMods)
            assertFalse(vm.uiState.value.compatReportIncludeLogs)
            assertNull(vm.uiState.value.compatReportSavedPath)
            assertFalse(vm.uiState.value.compatReportSaveFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `toggling the report options sticks until the detail closes`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            vm.setCompatReportIncludeMods(false)
            vm.setCompatReportIncludeLogs(true)
            assertFalse(vm.uiState.value.compatReportIncludeMods)
            assertTrue(vm.uiState.value.compatReportIncludeLogs)

            // Al cerrar y abrir de nuevo, las opciones vuelven a su valor
            // por defecto: son de esta vista del informe, no un ajuste.
            vm.close(TITLE_ONE)
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.compatReportIncludeMods)
            assertFalse(vm.uiState.value.compatReportIncludeLogs)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving the report writes it under the game reports folder`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pack = Files.createTempDirectory("compat-report-test").toFile()
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, pack, "1.2.1")
            advanceUntilIdle()
            val saved = vm.saveCompatReportNow("texto de prueba")
            assertNotNull(saved)
            assertTrue(saved!!.startsWith(File(pack, "reports").absolutePath))
            assertTrue(saved.contains(TITLE_ONE))
            assertTrue(saved.endsWith(".txt"))
            assertEquals("texto de prueba", File(saved).readText())
            assertEquals(saved, vm.uiState.value.compatReportSavedPath)
            assertFalse(vm.uiState.value.compatReportSaveFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            pack.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving the report without a pack fails without a file`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, null, "1.2.1")
            advanceUntilIdle()
            val saved = vm.saveCompatReportNow("texto de prueba")
            assertNull(saved)
            assertNull(vm.uiState.value.compatReportSavedPath)
            assertTrue(vm.uiState.value.compatReportSaveFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving the report twice keeps the latest path and content`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pack = Files.createTempDirectory("compat-report-test").toFile()
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, pack, "1.2.1")
            advanceUntilIdle()
            val first = vm.saveCompatReportNow("primer texto")
            assertNotNull(first)
            val second = vm.saveCompatReportNow("segundo texto")
            assertNotNull(second)
            // El segundo guardado es el que vale: la pantalla enseña su
            // ruta y el archivo trae su texto (mismo minuto, mismo nombre,
            // o minuto distinto, otro archivo: en los dos casos el último
            // es el que se enseña).
            assertEquals(second, vm.uiState.value.compatReportSavedPath)
            assertEquals("segundo texto", File(second!!).readText())
            assertFalse(vm.uiState.value.compatReportSaveFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            pack.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `dismissing the saved report note clears it`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pack = Files.createTempDirectory("compat-report-test").toFile()
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, pack, "1.2.1")
            advanceUntilIdle()
            assertNotNull(vm.saveCompatReportNow("texto de prueba"))
            assertNotNull(vm.uiState.value.compatReportSavedPath)
            vm.dismissCompatReportSaved()
            assertNull(vm.uiState.value.compatReportSavedPath)
            assertFalse(vm.uiState.value.compatReportSaveFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            pack.deleteRecursively()
        }
    }


    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `exporting the control profile writes its JSON under the game controls folder`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pack = Files.createTempDirectory("controls-export-test").toFile()
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, pack, "1.2.1")
            advanceUntilIdle()
            val profile = vm.uiState.value.gameProfile!!
            vm.updateProfile(profile.copy(
                touchProfile = GameTechnicalProfile.TOUCH_ERGO,
                touchLayout = TouchLayout()
                    .withAdjust(TouchButton.A, TouchButtonAdjust(12, -8, 110)),
                gamepad = profile.gamepad.copy(deadZonePercent = 20, gyroEnabled = true)))
            advanceUntilIdle()
            val saved = vm.exportControlProfileNow()
            assertNotNull(saved)
            assertTrue(saved!!.startsWith(File(pack, "controls").absolutePath))
            assertTrue(saved.contains(TITLE_ONE))
            assertTrue(saved.endsWith("-controls.json"))
            val imported = ControlProfileJson.decode(File(saved).readText(), TITLE_ONE, "1.2.1")
            assertEquals(ControlImportStatus.APPLIED, imported.status)
            assertEquals(TouchButtonAdjust(12, -8, 110), imported.touchLayout.adjust(TouchButton.A))
            assertEquals(20, imported.gamepad.deadZonePercent)
            assertTrue(imported.gamepad.gyroEnabled)
            assertEquals(GameTechnicalProfile.TOUCH_ERGO, imported.touchTheme)
            assertEquals(saved, vm.uiState.value.controlExportSavedPath)
            assertFalse(vm.uiState.value.controlExportFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            pack.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `exporting the control profile without a pack fails without a file`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, null, "1.2.1")
            advanceUntilIdle()
            val saved = vm.exportControlProfileNow()
            assertNull(saved)
            assertNull(vm.uiState.value.controlExportSavedPath)
            assertTrue(vm.uiState.value.controlExportFailed)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `importing a control profile applies its layout and gamepad`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText(ControlProfileJson.encode(
                GameTechnicalProfile(
                    titleId = TITLE_ONE, gameVersion = "1.2.1",
                    touchProfile = GameTechnicalProfile.TOUCH_ERGO,
                    touchLayout = TouchLayout()
                        .withAdjust(TouchButton.A, TouchButtonAdjust(12, -8, 110)),
                    gamepad = GameTechnicalProfile(titleId = TITLE_ONE).gamepad
                        .copy(deadZonePercent = 20))).toString())
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            val status = vm.importControlProfileNow(file)
            assertEquals(ControlImportStatus.APPLIED, status)
            assertEquals(ControlImportStatus.APPLIED, vm.uiState.value.controlImportStatus)
            val profile = vm.uiState.value.gameProfile!!
            assertEquals(TouchButtonAdjust(12, -8, 110), profile.touchLayout.adjust(TouchButton.A))
            assertEquals(20, profile.gamepad.deadZonePercent)
            assertEquals(GameTechnicalProfile.TOUCH_ERGO, profile.touchProfile)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `importing a control profile from another game changes nothing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText(ControlProfileJson.encode(
                GameTechnicalProfile(
                    titleId = TITLE_TWO, gameVersion = "1.0.0",
                    touchLayout = TouchLayout()
                        .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100)))).toString())
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            val status = vm.importControlProfileNow(file)
            assertEquals(ControlImportStatus.WRONG_TITLE, status)
            assertEquals(ControlImportStatus.WRONG_TITLE, vm.uiState.value.controlImportStatus)
            assertTrue(vm.uiState.value.gameProfile!!.touchLayout.adjustments.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `importing a control profile from another version applies it with a warning`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText(ControlProfileJson.encode(
                GameTechnicalProfile(
                    titleId = TITLE_ONE, gameVersion = "9.9.9",
                    touchLayout = TouchLayout()
                        .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100)))).toString())
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            val status = vm.importControlProfileNow(file)
            assertEquals(ControlImportStatus.APPLIED_VERSION_WARNING, status)
            assertEquals(
                ControlImportStatus.APPLIED_VERSION_WARNING,
                vm.uiState.value.controlImportStatus)
            assertEquals(
                TouchButtonAdjust(12, 0, 100),
                vm.uiState.value.gameProfile!!.touchLayout.adjust(TouchButton.A))
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `importing a file that is not a control profile changes nothing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText("esto no es json")
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            val status = vm.importControlProfileNow(file)
            assertEquals(ControlImportStatus.INVALID, status)
            assertEquals(ControlImportStatus.INVALID, vm.uiState.value.controlImportStatus)
            assertTrue(vm.uiState.value.gameProfile!!.touchLayout.adjustments.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `importing an oversized file changes nothing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText("x".repeat(70_000))
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            val status = vm.importControlProfileNow(file)
            assertEquals(ControlImportStatus.INVALID, status)
            assertTrue(vm.uiState.value.gameProfile!!.touchLayout.adjustments.isEmpty())
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `dismissing the import status clears it`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dir = Files.createTempDirectory("controls-import-test").toFile()
        val vm = testVm()
        try {
            val file = File(dir, "other-controls.json")
            file.writeText(ControlProfileJson.encode(
                GameTechnicalProfile(titleId = TITLE_ONE, gameVersion = "1.2.1")).toString())
            vm.open(TITLE_ONE, dir, "1.2.1")
            advanceUntilIdle()
            assertEquals(ControlImportStatus.APPLIED, vm.importControlProfileNow(file))
            assertEquals(ControlImportStatus.APPLIED, vm.uiState.value.controlImportStatus)
            vm.dismissControlImportStatus()
            assertNull(vm.uiState.value.controlImportStatus)
        } finally {
            vm.close(TITLE_ONE)
            advanceUntilIdle()
            Dispatchers.resetMain()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `each game keeps its own controls when switching games`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = testVm()
        try {
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            val first = vm.uiState.value.gameProfile!!
            vm.updateProfile(first.copy(touchLayout = TouchLayout()
                .withAdjust(TouchButton.A, TouchButtonAdjust(12, 0, 100))))
            advanceUntilIdle()
            vm.open(TITLE_TWO, File("/games/two"), "1.0.0")
            advanceUntilIdle()
            assertTrue(vm.uiState.value.gameProfile!!.touchLayout.adjustments.isEmpty())
            vm.open(TITLE_ONE, File("/games/one"), "1.2.1")
            advanceUntilIdle()
            assertEquals(
                TouchButtonAdjust(12, 0, 100),
                vm.uiState.value.gameProfile!!.touchLayout.adjust(TouchButton.A))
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

