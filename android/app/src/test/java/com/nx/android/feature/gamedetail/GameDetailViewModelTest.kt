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

import com.nx.android.domain.GameTechnicalProfile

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
com.nx.android.appstate.ExportState(), FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles)

            val second = GameDetailViewModel(SavedStateHandle(), FakeSaveRepository(), FakeSaveIo(), options, FakeExportService(), 
com.nx.android.appstate.ExportState(), FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles)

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
            Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, FakeProfileRepository())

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
            Gamespec.Presence(home), { _ -> null }, FakeProfileRepository(),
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
            FakeApkMetaStore(), Gamespec.Presence(File("/nx2a_no_case_here")), { _ -> null }, profiles)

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
            FakeProfileRepository())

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
            FakeProfileRepository())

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
            val kept = stored[titleId]?.lastWorking
            val restored = GameTechnicalProfile.recommended(titleId, gameVersion).copy(lastWorking = kept)
            save(restored)
            return stored[titleId]!!
        }

        override fun restoreLastWorking(titleId: String): GameTechnicalProfile? {
            val current = stored[titleId] ?: return null
            val working = current.lastWorking ?: return null
            val restored = working.copy(
                titleId = titleId, gameVersion = current.gameVersion, lastWorking = current.lastWorking)
            save(restored)
            return stored[titleId]
        }

        override fun markWorking(titleId: String) {
            val current = stored[titleId] ?: return
            save(current.copy(lastWorking = current.copy(lastWorking = null)))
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


    private companion object {

        const val TITLE_ONE = "0100000000010000"

        const val TITLE_TWO = "0100000000018000"

    }

}

