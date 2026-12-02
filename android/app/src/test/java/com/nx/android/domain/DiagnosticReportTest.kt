package com.nx.android.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del informe de diagnóstico (Fase 3): lleva lo que el jugador
 * necesita para contar el fallo, y no lleva nada privado.
 */
class DiagnosticReportTest {

    private val titleId = "0100000000000000"

    private fun entry() = BootLedgerEntry(
        titleId = titleId,
        lastStartedAt = 1_700_000_000_000L,
        lastStage = BootStage.SHADERS,
        lastOutcome = BootOutcome.CRASHED,
        lastEndedAt = 1_700_000_010_000L,
        lastElapsedMs = 10_000L,
        lastFatalKind = FatalKind.SHADER_COMPILE,
        lastFatalLine = "FATAL [vk] failed to compile /storage/emulated/0/Android/data/com.example/files/secret.shader",
        lastReadyAt = 0L,
        lastSafeMode = false,
        consecutiveRecoveries = 1,
        totalRecoveries = 2,
        lastRecoveryAt = 1_700_000_005_000L,
        lastRecoveryActions = listOf(RecoveryAction.LOWERED_RESOLUTION, RecoveryAction.FPS_30),
    )

    @Test
    fun `report carries the stage, outcome, version and phone caps`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry(),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = listOf("resolución baja", "30 FPS"),
            model = "HUAWEI NCO-LX3",
            androidRelease = "13",
            gpuRenderer = "Adreno (TM) 642L",
            vulkanVersion = "1.1",
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            verdictLabel = "Compatible con limitaciones",
            appVersion = "0.4.1",
        )
        assertTrue(text.contains("Mi juego"))
        assertTrue(text.contains(titleId))
        assertTrue(text.contains("1.2.1"))
        assertTrue(text.contains("sombreadores"))
        assertTrue(text.contains("se cerró de forma inesperada"))
        assertTrue(text.contains("resolución baja"))
        assertTrue(text.contains("30 FPS"))
        assertTrue(text.contains("HUAWEI NCO-LX3"))
        assertTrue(text.contains("Adreno (TM) 642L"))
        assertTrue(text.contains("1.1"))
        assertTrue(text.contains("8.0 GB"))
        assertTrue(text.contains("Compatible con limitaciones"))
        assertTrue(text.contains("0.4.1"))
        assertTrue(text.contains("10 s"))
    }

    @Test
    fun `report never carries a full path`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry(),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = emptyList(),
            model = "HUAWEI NCO-LX3",
            androidRelease = "13",
            gpuRenderer = "Adreno (TM) 642L",
            vulkanVersion = "1.1",
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            verdictLabel = null,
            appVersion = "0.4.1",
        )
        assertFalse(text.contains("/storage"))
        assertFalse(text.contains("secret.shader"))
        assertFalse(text.contains("com.example"))
    }

    @Test
    fun `report has no keys or secrets`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry().copy(lastFatalLine = "FATAL [vk] auth failed, api_key=abc123 at /x/prod.keys"),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = emptyList(),
            model = "",
            androidRelease = "",
            gpuRenderer = "",
            vulkanVersion = "",
            totalRamBytes = 0L,
            verdictLabel = null,
            appVersion = "0.4.1",
        )
        assertFalse(text.contains("abc123"))
        assertFalse(text.contains("/x/"))
    }

    @Test
    fun `empty caps show question marks, not blanks`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry(),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = emptyList(),
            model = "",
            androidRelease = "",
            gpuRenderer = "",
            vulkanVersion = "",
            totalRamBytes = 0L,
            verdictLabel = null,
            appVersion = "0.4.1",
        )
        assertTrue(text.contains("?"))
    }

    @Test
    fun `report without an entry says no boot was recorded`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = BootLedgerEntry(titleId = titleId),
            stageLabel = "?",
            outcomeLabel = "?",
            recoveryLabels = emptyList(),
            model = "HUAWEI NCO-LX3",
            androidRelease = "13",
            gpuRenderer = "Adreno (TM) 642L",
            vulkanVersion = "1.1",
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            verdictLabel = null,
            appVersion = "0.4.1",
        )
        assertTrue(text.contains("Mi juego"))
        assertTrue(text.contains("Sin arranques registrados"))
        assertFalse(text.contains("sombreadores"))
    }

    @Test
    fun `report carries the shader cache status and size when inspected`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry(),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = emptyList(),
            model = "HUAWEI NCO-LX3",
            androidRelease = "13",
            gpuRenderer = "Adreno (TM) 642L",
            vulkanVersion = "1.1",
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            verdictLabel = null,
            appVersion = "0.4.1",
            cacheStatus = "Al día para este teléfono, este controlador y este perfil.",
            cacheSize = "48.2 MB",
        )
        assertTrue(text.contains("Caché de sombreadores: Al día para este teléfono, este controlador y este perfil. (48.2 MB)"))
    }

    @Test
    fun `report without a cache inspection has no cache line`() {
        val text = DiagnosticReport.build(
            gameName = "Mi juego",
            titleId = titleId,
            gameVersion = "1.2.1",
            entry = entry(),
            stageLabel = "sombreadores",
            outcomeLabel = "se cerró de forma inesperada",
            recoveryLabels = emptyList(),
            model = "HUAWEI NCO-LX3",
            androidRelease = "13",
            gpuRenderer = "Adreno (TM) 642L",
            vulkanVersion = "1.1",
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            verdictLabel = null,
            appVersion = "0.4.1",
        )
        assertFalse(text.contains("Caché de sombreadores"))
    }
}
