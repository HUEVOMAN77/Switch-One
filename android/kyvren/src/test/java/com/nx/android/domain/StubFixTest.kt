package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El bucle stub→arreglo (Sistema Dual, Fase 5) con fixtures sintéticos:
 * un fallo conocido produce una propuesta aplicable, la validación
 * determinista rechaza lo que no debe pasar (interruptor fuera de lista,
 * duplicado, cuarto arreglo), la tarjeta muestra datos reales del
 * summary y el prompt/receta no llevan rutas ni claves. Sin llamadas a
 * ningún proveedor: la respuesta del asistente es texto de fixture.
 * Aquí no se compila Kotlin (sin JDK): lo corre Manus al compilar.
 */
class StubFixTest {

    private val tid = "0100BB8017F24000"

    private fun summary(outcome: String = "crashed"): RunSummary = RunSummary.parse(
        """
        {"schema": 1, "outcome": "$outcome", "title_id": "$tid", "mode": "mount",
         "main_build_id": "0123456789abcdef0123456789abcdef", "game_version": "1.0",
         "device": {"model": "NCO-LX3", "soc": "Snapdragon 778G", "platform": "lahaina",
                    "android": "13", "ram_total_gb": 7.45, "gpu": "Adreno (TM) 642L"},
         "driver": {"library": "system", "name": "QCOM 512.530.0"},
         "frames": 12, "span_s": 1.0, "fps_mean": 12.0, "fps_min": 4.0,
         "frametime_p95_ms": 90, "pauses": 0, "ram_peak_mb": 900.0,
         "thermal_peak_c": {"soc": 80, "battery": 40},
         "captured_shaders_pending": 2,
         "stubs_called": [{"name": "nn::oe::GetDesiredLanguage", "calls": 5}],
         "stubs_called_total": 1, "imports_missing": ["nnProfilerRecordHeartbeat"],
         "imports_missing_total": 1}
        """.trimIndent()
    )!!

    private fun proposal(kind: String, value: String, reason: String = "evidencia de la corrida") =
        StubFix.Proposal(StubFix.Line(kind, value, reason), StubFix.Source.ASSISTANT)

    @Test
    fun knownFailureProducesApplicableProposal() {
        val log = "host: an online SDK (Epic Online Services), not loaded\n"
        val found = StubFix.deterministicProposal(tid, log, emptyList())
        assertEquals("sdk", found?.line?.kind)
        assertEquals("online_sdk=1", found?.line?.value)
        assertEquals(
            StubFix.Verdict.Ok,
            StubFix.validate(tid, emptyList(), found!!),
        )
        // Ya aplicada: la regla no la propone de nuevo.
        assertNull(
            StubFix.deterministicProposal(
                tid, log, listOf(StubFix.Line("sdk", "online_sdk=1", "ya está")),
            )
        )
    }

    @Test
    fun tableLineIsProposedOnlyWhenThePackLacksIt() {
        val known = StubFix.deterministicProposal(tid, "", emptyList())
        assertEquals("online_sdk=1", known?.line?.value)
        assertNull(StubFix.deterministicProposal("0100000000010000", "", emptyList()))
    }

    @Test
    fun validationRejectsWhatMustNotPass() {
        // Interruptor fuera de la lista profile (ruta/clave/diagnóstico).
        val path = StubFix.validate(tid, emptyList(), proposal("env", "DM_MOUNT_KEYS=/sdcard/k"))
        assertTrue(path is StubFix.Verdict.Rejected)
        // Valor de otro tipo.
        assertTrue(
            StubFix.validate(tid, emptyList(), proposal("env", "DM_MOVIE_FAST=quizás"))
                is StubFix.Verdict.Rejected
        )
        // Clave de identidad en cfg.
        assertTrue(
            StubFix.validate(tid, emptyList(), proposal("cfg", "title_id=0100000000000000"))
                is StubFix.Verdict.Rejected
        )
        // Sin motivo.
        assertTrue(
            StubFix.validate(tid, emptyList(), proposal("sdk", "online_sdk=1", ""))
                is StubFix.Verdict.Rejected
        )
        // Duplicado.
        val existing = listOf(StubFix.Line("env", "DM_MOVIE_FAST=1", "ya está"))
        assertTrue(
            StubFix.validate(tid, existing, proposal("env", "DM_MOVIE_FAST=0"))
                is StubFix.Verdict.Rejected
        )
        // Cuarto arreglo: el tope es 3 contando lo que ya hay.
        val three = listOf(
            StubFix.Line("env", "DM_MOVIE_FAST=1", "a"),
            StubFix.Line("cfg", "fps_target=30", "b"),
            StubFix.Line("sdk", "online_sdk=1", "c"),
        )
        val fourth = StubFix.validate(tid, three, proposal("env", "DM_LAN=1"))
        assertTrue(fourth is StubFix.Verdict.Rejected)
        assertTrue((fourth as StubFix.Verdict.Rejected).why.contains("tope"))
    }

    @Test
    fun assistantReplyIsReadWithDistrust() {
        val fix = StubFix.parseAssistantReply(
            "Claro: {\"kind\":\"env\",\"value\":\"DM_MOVIE_AUDIO_SLOTS=32\"," +
                "\"reason\":\"su reproductor usa un anillo de 32\"} listo"
        )
        assertTrue(fix is StubFix.Answer.Fix)
        assertEquals(
            "DM_MOVIE_AUDIO_SLOTS=32",
            (fix as StubFix.Answer.Fix).proposal.line.value,
        )
        val safe = StubFix.parseAssistantReply(
            "{\"kind\":\"ninguno\",\"value\":\"\",\"reason\":\"sin evidencia suficiente\"}"
        )
        assertTrue(safe is StubFix.Answer.Safe)
        assertNull(StubFix.parseAssistantReply("probá con DM_LAN=1 y suerte"))
        assertNull(StubFix.parseAssistantReply("{\"kind\":\"env\"}"))
    }

    @Test
    fun cardShowsRealDataAndActingButtons() {
        val card = StubFix.card(
            titleId = tid,
            summary = summary(),
            logText = "an online SDK (Epic Online Services), not loaded",
            driverRuleMarker = "turnip",
            manualDriverRow = "",
            fpsTarget = 30,
            firmwareImported = false,
            hasUserLines = true,
        )
        val text = card.limits.joinToString("\n")
        assertTrue(text.contains("fallo"))
        assertTrue(text.contains("12.0 fps"))
        assertTrue(text.contains("QCOM 512.530.0"))
        assertTrue(text.contains("Tope de fps conocido: 30"))
        assertTrue(text.contains("nn::oe::GetDesiredLanguage"))
        assertTrue(text.contains("80 °C"))
        assertTrue(StubFix.Action.AUTO_DRIVER in card.actions)
        assertTrue(StubFix.Action.REPREPARE_SHADERS in card.actions)
        assertTrue(StubFix.Action.SHARE_LOG in card.actions)
        assertTrue(StubFix.Action.SHARE_RECIPE in card.actions)
        assertTrue(StubFix.Action.DELETE in card.actions)
    }

    @Test
    fun cardWithoutRunInventsNothing() {
        val card = StubFix.card(
            titleId = "0100000000010000",
            summary = null,
            logText = "",
            driverRuleMarker = null,
            manualDriverRow = null,
            fpsTarget = null,
            firmwareImported = true,
            hasUserLines = false,
        )
        assertTrue(card.limits.single().contains("Todavía no hay una corrida medida"))
        assertFalse(StubFix.Action.AUTO_DRIVER in card.actions)
        assertTrue(StubFix.Action.SHARE_LOG in card.actions)
    }

    @Test
    fun promptAndRecipeCarryNoPathsOrKeys() {
        val (system, user) = StubFix.assistantPrompt(
            titleId = tid,
            gameName = "Juego de prueba",
            summary = summary(),
            logExcerpt = "abrió /storage/emulated/0/switch/prod.keys con api_key=secreto123",
            casesExcerpt = "- caso conocido",
            existing = emptyList(),
        )
        assertTrue(system.contains("SOLO con un objeto JSON"))
        assertTrue(user.contains("nn::oe::GetDesiredLanguage"))
        assertFalse(user.contains("/storage"))
        assertFalse(user.contains("secreto123"))
        val recipe = StubFix.recipe(
            "Juego de prueba", tid, summary(),
            listOf(StubFix.Line("sdk", "online_sdk=1", "su SDK en línea")),
        )
        assertTrue(recipe.contains("online_sdk=1"))
        assertTrue(recipe.contains("0123456789abcdef"))
        assertFalse(recipe.contains("api_key"))
    }

    @Test
    fun userFileRoundTripsAndTableNotesCount() {
        val lines = listOf(StubFix.Line("env", "DM_MOVIE_AUDIO_SLOTS=32", "anillo de 32"))
        val parsed = StubFix.parseUserFile(StubFix.userFileText(tid, lines), tid)
        assertEquals(lines, parsed)
        assertTrue(StubFix.parseUserFile("roto\n", tid).isEmpty())
        val notes = StubFix.appliedTableLines(
            "# exception: env DM_AUDREN_CATCHUP_FRAMES=200 (evidencia)\n" +
                "# user: cfg fps_target=30 (jugador)\nuniversal=on\n"
        )
        assertEquals(1, notes.size)
        assertEquals("DM_AUDREN_CATCHUP_FRAMES", notes[0].key)
    }
}
