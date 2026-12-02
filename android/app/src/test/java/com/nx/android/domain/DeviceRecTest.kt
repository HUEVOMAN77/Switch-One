package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las recomendaciones por dispositivo (Fase 6 de "Fases 1 a 10"). Puro
 * Kotlin: el teléfono, el historial y la decisión del selector son de
 * mentira, con los valores reales de las fases anteriores (Vulkan 1.1 =
 * 0x00401000, Adreno 642L, RAM de 4 y 8 GB, la tabla de la Fase 3).
 *
 * La prueba que manda el plan (§7.3): dos teléfonos con Vulkan 1.1
 * reciben recomendaciones distintas — uno con más RAM e historial bueno
 * recibe Equilibrado y otro con menos RAM e historial de fallos recibe
 * Compatibilidad — y ninguna recomendación se muestra sin respaldo local.
 */
class DeviceRecTest {

    private val titleId = "010015100B514000"

    /** Vulkan 1.1 del sistema (la misma constante que lee el selector). */
    private val vulkan11 = 0x00401000

    private val gb = 1L * 1024 * 1024 * 1024

    /** La decisión del selector de la Fase 3 para un preajuste (su tabla). */
    private fun selectorDecision(
        preset: GameProfilePreset,
        reasons: List<ConfigSelector.Reason> = emptyList(),
    ): ConfigSelector.Decision = when (preset) {
        GameProfilePreset.COMPATIBILITY -> ConfigSelector.Decision(
            preset = preset, resolutionPercent = 75, fpsLimit = 30,
            presentation = ConfigSelector.Presentation.FIFO,
            shaderCache = true, advancedFeatures = false, reasons = reasons,
        )
        GameProfilePreset.BALANCED -> ConfigSelector.Decision(
            preset = preset, resolutionPercent = 85, fpsLimit = 60,
            presentation = ConfigSelector.Presentation.MAILBOX,
            shaderCache = true, advancedFeatures = false, reasons = reasons,
        )
        GameProfilePreset.QUALITY -> ConfigSelector.Decision(
            preset = preset, resolutionPercent = 100, fpsLimit = 0,
            presentation = ConfigSelector.Presentation.IMMEDIATE,
            shaderCache = true, advancedFeatures = true, reasons = reasons,
        )
    }

    private fun report(
        preset: GameProfilePreset,
        outcome: CompatTestOutcome,
        startedAt: Long = 1_000L,
    ) = CompatTestReport(
        titleId = titleId,
        preset = preset,
        outcome = outcome,
        startedAt = startedAt,
        endedAt = startedAt + 20_000L,
    )

    private fun record(
        outcome: CompatDbOutcome,
        preset: GameProfilePreset,
        issues: List<CompatGraphicsIssue> = emptyList(),
    ) = CompatDbEntry(
        titleId = titleId,
        preset = preset,
        outcome = outcome,
        bootStartedAt = 1_000L,
        graphicsIssues = issues,
        recordedAt = 2_000L,
    )

    private fun input(
        base: ConfigSelector.Decision = selectorDecision(
            GameProfilePreset.COMPATIBILITY,
            listOf(ConfigSelector.Reason.VULKAN_11, ConfigSelector.Reason.LOW_MEMORY),
        ),
        gpuFamily: GpuFamily = GpuFamily.ADRENO,
        vulkanVersion: Int = vulkan11,
        turnipAvailable: Boolean = false,
        totalRamBytes: Long = 8L * gb,
        record: CompatDbEntry? = null,
        reports: List<CompatTestReport> = emptyList(),
        lastBootOk: Boolean = false,
        lastWorkingPreset: GameProfilePreset? = null,
        rules: List<DeviceRecRule> = DeviceRecRulesJson.defaultRules(),
    ) = DeviceRecs.Input(
        base = base,
        gpuFamily = gpuFamily,
        vulkanVersion = vulkanVersion,
        turnipAvailable = turnipAvailable,
        totalRamBytes = totalRamBytes,
        screenPixels = 1080L * 2400L,
        record = record,
        reports = reports,
        lastBootOk = lastBootOk,
        lastWorkingPreset = lastWorkingPreset,
        rules = rules,
    )

    @Test
    fun defaultJsonParsesToSixRulesInOrder() {
        val rules = DeviceRecRulesJson.defaultRules()
        assertEquals(6, rules.size)
        assertEquals(
            listOf(
                "good-history-balanced",
                "low-ram-compat",
                "fifo-after-flicker",
                "cache-after-shader-crash",
                "compat-after-black-screen",
                "balanced-after-good-boot",
            ),
            rules.map { it.id },
        )
    }

    @Test
    fun rulesRoundTripThroughJson() {
        val rules = DeviceRecRulesJson.defaultRules()
        val decoded = DeviceRecRulesJson.decode(DeviceRecRulesJson.encode(rules))
        assertEquals(rules, decoded)
    }

    @Test
    fun brokenJsonGivesNoRulesAndBrokenRuleIsSkipped() {
        assertEquals(emptyList<DeviceRecRule>(), DeviceRecRulesJson.decode("{broken"))
        assertEquals(emptyList<DeviceRecRule>(), DeviceRecRulesJson.decode(""))
        val mixed = """
            [
              { "id": "bad-rule", "kind": "nope", "evidence": "good_boot", "reason": "good_boot" },
              {
                "id": "good-rule", "kind": "preset", "gpu": "ANY",
                "vulkan": "any", "turnip": "any", "evidence": "good_boot",
                "preset": "BALANCED", "reason": "good_boot"
              }
            ]
        """.trimIndent()
        val rules = DeviceRecRulesJson.decode(mixed)
        assertEquals(listOf("good-rule"), rules.map { it.id })
    }

    @Test
    fun twoVulkan11PhonesGetDifferentRecommendations() {
        // Teléfono A: Adreno, Vulkan 1.1, 8 GB de RAM, y el juego ya
        // arrancó bien en Equilibrado (una prueba que pasó + un registro
        // bueno). El selector, con poca RAM libre ahora, decía
        // Compatibilidad: el historial lo sube a Equilibrado.
        val phoneA = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertEquals(1, phoneA.recommendations.size)
        assertEquals("good-history-balanced", phoneA.recommendations[0].ruleId)
        assertEquals(DeviceRecKind.PRESET, phoneA.recommendations[0].kind)
        assertEquals(GameProfilePreset.BALANCED, phoneA.recommendations[0].preset)
        assertEquals(GameProfilePreset.BALANCED, phoneA.refined.preset)
        assertEquals(85, phoneA.refined.resolutionPercent)
        assertEquals(60, phoneA.refined.fpsLimit)
        assertEquals(ConfigSelector.Presentation.MAILBOX, phoneA.refined.presentation)
        // El respaldo son los dos resultados locales: la prueba y el registro.
        assertEquals(DeviceRecEvidenceKind.PASSED_TESTS, phoneA.recommendations[0].evidence.kind)
        assertEquals(2, phoneA.recommendations[0].evidence.count)

        // Teléfono B: Adreno, Vulkan 1.1, 4 GB de RAM, y el juego falló
        // en Equilibrado (una prueba que falló + un registro de cierre
        // por memoria). Recibe Compatibilidad.
        val phoneB = DeviceRecs.recommend(input(
            totalRamBytes = 4L * gb,
            record = record(CompatDbOutcome.CRASH_MEMORY, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.FAILED)),
            lastBootOk = false,
            lastWorkingPreset = null,
        ))
        assertEquals(1, phoneB.recommendations.size)
        assertEquals("low-ram-compat", phoneB.recommendations[0].ruleId)
        assertEquals(DeviceRecKind.PRESET, phoneB.recommendations[0].kind)
        assertEquals(GameProfilePreset.COMPATIBILITY, phoneB.recommendations[0].preset)
        assertEquals(GameProfilePreset.COMPATIBILITY, phoneB.refined.preset)
        assertEquals(75, phoneB.refined.resolutionPercent)
        assertEquals(30, phoneB.refined.fpsLimit)
        assertEquals(ConfigSelector.Presentation.FIFO, phoneB.refined.presentation)
        assertEquals(DeviceRecEvidenceKind.FAILED_TESTS, phoneB.recommendations[0].evidence.kind)
        assertEquals(2, phoneB.recommendations[0].evidence.count)

        // Los dos teléfonos Vulkan 1.1 reciben recomendaciones distintas.
        assertFalse(phoneA.refined.preset == phoneB.refined.preset)
        assertFalse(phoneA.recommendations[0].ruleId == phoneB.recommendations[0].ruleId)
    }

    @Test
    fun noLocalHistoryGivesNoRecommendation() {
        // El mismo teléfono que el A, pero sin ningún resultado local:
        // sin registro, sin informes y sin último arranque bueno. No se
        // muestra nada, aunque el dispositivo encaje con las reglas.
        val result = DeviceRecs.recommend(input(totalRamBytes = 8L * gb))
        assertTrue(result.recommendations.isEmpty())
        assertEquals(GameProfilePreset.COMPATIBILITY, result.refined.preset)
    }

    @Test
    fun matchingDeviceWithoutEvidenceGivesNothing() {
        // Historial hay, pero no respalda Equilibrado: solo una prueba
        // que pasó en Compatibilidad (la regla pide Equilibrado o más).
        // Tampoco hay último arranque bueno: no dispara nada.
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.COMPATIBILITY),
            reports = listOf(report(GameProfilePreset.COMPATIBILITY, CompatTestOutcome.PASSED)),
            lastBootOk = false,
            lastWorkingPreset = GameProfilePreset.COMPATIBILITY,
        ))
        assertTrue(result.recommendations.isEmpty())
    }

    @Test
    fun flickerGivesFifoWithoutChangingPreset() {
        // Parpadeo anotado en un juego que inicia bien en Equilibrado:
        // la regla de historial respalda Equilibrado y la de parpadeo
        // añade FIFO, sin cambiar el preajuste.
        val result = DeviceRecs.recommend(input(
            base = selectorDecision(GameProfilePreset.BALANCED),
            totalRamBytes = 8L * gb,
            record = record(
                CompatDbOutcome.RUNS_WELL,
                GameProfilePreset.BALANCED,
                listOf(CompatGraphicsIssue.FLICKER),
            ),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertEquals(2, result.recommendations.size)
        assertEquals("good-history-balanced", result.recommendations[0].ruleId)
        assertEquals("fifo-after-flicker", result.recommendations[1].ruleId)
        assertEquals(DeviceRecKind.PRESENTATION, result.recommendations[1].kind)
        assertEquals(ConfigSelector.Presentation.FIFO, result.refined.presentation)
        assertEquals(GameProfilePreset.BALANCED, result.refined.preset)
        assertEquals(DeviceRecEvidenceKind.ISSUE, result.recommendations[1].evidence.kind)
        assertEquals(CompatGraphicsIssue.FLICKER, result.recommendations[1].evidence.issue)
    }

    @Test
    fun shaderCrashKeepsCacheOnWithoutChangingPreset() {
        // Último intento cerrado compilando sombreadores, en un teléfono
        // de 8 GB (la regla de poca RAM no vale aquí): solo se recomienda
        // mantener la caché activada; el preajuste no cambia.
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.CRASH_DURING_SHADERS, GameProfilePreset.BALANCED),
        ))
        assertEquals(1, result.recommendations.size)
        assertEquals("cache-after-shader-crash", result.recommendations[0].ruleId)
        assertEquals(DeviceRecKind.SHADER_CACHE, result.recommendations[0].kind)
        assertEquals(true, result.recommendations[0].shaderCache)
        assertEquals(true, result.refined.shaderCache)
        assertEquals(GameProfilePreset.COMPATIBILITY, result.refined.preset)
    }

    @Test
    fun blackScreenGivesCompatibilityWithFifo() {
        val result = DeviceRecs.recommend(input(
            base = selectorDecision(GameProfilePreset.BALANCED),
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.BLACK_SCREEN, GameProfilePreset.QUALITY),
        ))
        assertEquals(1, result.recommendations.size)
        assertEquals("compat-after-black-screen", result.recommendations[0].ruleId)
        assertEquals(GameProfilePreset.COMPATIBILITY, result.refined.preset)
        assertEquals(ConfigSelector.Presentation.FIFO, result.refined.presentation)
        assertEquals(75, result.refined.resolutionPercent)
        assertEquals(DeviceRecEvidenceKind.RECORD_OUTCOME, result.recommendations[0].evidence.kind)
        assertEquals(CompatDbOutcome.BLACK_SCREEN, result.recommendations[0].evidence.outcome)
    }

    @Test
    fun goodLastBootGivesBalancedWithoutAnyTest() {
        // Sin pruebas ni registro: solo el último arranque bueno basta
        // para la regla de arranque bueno (el libro es historial local).
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertEquals(1, result.recommendations.size)
        assertEquals("balanced-after-good-boot", result.recommendations[0].ruleId)
        assertEquals(GameProfilePreset.BALANCED, result.refined.preset)
        assertEquals(DeviceRecEvidenceKind.GOOD_BOOT, result.recommendations[0].evidence.kind)
    }

    @Test
    fun stableCapClampsTheRecommendation() {
        // El historial respalda Equilibrado, pero la última configuración
        // que funcionó es Compatibilidad: la recomendación no pasa del techo.
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.COMPATIBILITY,
        ))
        assertEquals(1, result.recommendations.size)
        assertEquals("good-history-balanced", result.recommendations[0].ruleId)
        assertEquals(GameProfilePreset.COMPATIBILITY, result.refined.preset)
        assertEquals(GameProfilePreset.COMPATIBILITY, result.recommendations[0].preset)
    }

    @Test
    fun turnipBlocksTheVulkan11Rules() {
        // Con Turnip, el teléfono ya no es "Vulkan 1.1 sin Turnip": las
        // reglas de Vulkan 1.1 no disparan, aunque el historial sea bueno.
        val result = DeviceRecs.recommend(input(
            base = selectorDecision(GameProfilePreset.BALANCED),
            totalRamBytes = 8L * gb,
            turnipAvailable = true,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertTrue(result.recommendations.isEmpty())
        assertEquals(GameProfilePreset.BALANCED, result.refined.preset)
    }

    @Test
    fun unknownGpuDoesNotFireAnAdrenoRule() {
        // La GPU no se pudo leer: la regla de Adreno no dispara. Tampoco
        // hay último arranque bueno, así que no hay ninguna recomendación.
        val result = DeviceRecs.recommend(input(
            gpuFamily = GpuFamily.UNKNOWN,
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = false,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertTrue(result.recommendations.isEmpty())
    }

    @Test
    fun unknownRamSatisfiesNoRamMinimum() {
        // La RAM total no se pudo leer (0): la regla que pide 6 GB o más
        // no dispara, pero la de arranque bueno (sin condición de RAM) sí.
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 0L,
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertEquals(1, result.recommendations.size)
        assertEquals("balanced-after-good-boot", result.recommendations[0].ruleId)
        assertEquals(GameProfilePreset.BALANCED, result.refined.preset)
    }

    @Test
    fun failureAtCompatibilityDoesNotBackLowering() {
        // El fallo fue EN Compatibilidad, no en un preajuste más alto:
        // no respalda bajar (ya se está en el suelo).
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 4L * gb,
            record = record(CompatDbOutcome.CRASH_MEMORY, GameProfilePreset.COMPATIBILITY),
            reports = listOf(report(GameProfilePreset.COMPATIBILITY, CompatTestOutcome.FAILED)),
            lastBootOk = false,
        ))
        assertTrue(result.recommendations.isEmpty())
    }

    @Test
    fun customRulesChangeBehaviorWithoutCodeChanges() {
        // Las reglas son datos: una regla nueva en JSON (solo para Mali,
        // Calidad con un arranque bueno) cambia el resultado sin tocar
        // el motor.
        val json = """
            [
              {
                "id": "mali-good-boot-quality",
                "kind": "preset",
                "gpu": "MALI",
                "vulkan": "any",
                "turnip": "any",
                "evidence": "good_boot",
                "preset": "QUALITY",
                "reason": "good_boot"
              }
            ]
        """.trimIndent()
        val rules = DeviceRecRulesJson.decode(json)
        assertEquals(1, rules.size)
        val mali = DeviceRecs.recommend(input(
            base = selectorDecision(GameProfilePreset.BALANCED),
            gpuFamily = GpuFamily.MALI,
            lastBootOk = true,
            rules = rules,
        ))
        assertEquals(1, mali.recommendations.size)
        assertEquals(GameProfilePreset.QUALITY, mali.refined.preset)
        val adreno = DeviceRecs.recommend(input(
            base = selectorDecision(GameProfilePreset.BALANCED),
            gpuFamily = GpuFamily.ADRENO,
            lastBootOk = true,
            rules = rules,
        ))
        assertTrue(adreno.recommendations.isEmpty())
    }

    @Test
    fun refinedDecisionKeepsTheSelectorReasons() {
        val base = selectorDecision(
            GameProfilePreset.COMPATIBILITY,
            listOf(ConfigSelector.Reason.VULKAN_11, ConfigSelector.Reason.LOW_MEMORY),
        )
        val result = DeviceRecs.recommend(input(
            base = base,
            totalRamBytes = 8L * gb,
            record = record(CompatDbOutcome.RUNS_WELL, GameProfilePreset.BALANCED),
            reports = listOf(report(GameProfilePreset.BALANCED, CompatTestOutcome.PASSED)),
            lastBootOk = true,
            lastWorkingPreset = GameProfilePreset.BALANCED,
        ))
        assertEquals(GameProfilePreset.BALANCED, result.refined.preset)
        assertEquals(
            listOf(ConfigSelector.Reason.VULKAN_11, ConfigSelector.Reason.LOW_MEMORY),
            result.refined.reasons,
        )
    }

    @Test
    fun emptyRecordBacksNothing() {
        // Un registro vacío (sin arranque) es como no tener registro:
        // aunque diga RUNS_WELL, no respalda nada.
        val empty = CompatDbEntry(titleId = titleId)
        assertTrue(empty.isEmpty)
        val result = DeviceRecs.recommend(input(
            totalRamBytes = 8L * gb,
            record = empty,
            lastBootOk = false,
        ))
        assertTrue(result.recommendations.isEmpty())
    }
}
