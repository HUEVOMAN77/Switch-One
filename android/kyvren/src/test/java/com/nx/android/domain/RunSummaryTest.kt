package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del resumen de corrida (Fase 0): el JSON que escribe el host
 * (`dm_run_summary.c`, esquema 1) se parsea entero, lo no medido queda nulo y
 * lo roto devuelve null sin tumbar nada. Vive en el módulo `:kyvren` porque
 * su tarea de test es la que recoge esta carpeta (los tests de
 * `android/app/src/test` no están conectados a este módulo; ver
 * docs/SISTEMA_DUAL.md).
 */
class RunSummaryTest {

    private val full = """
        {
          "schema": 1,
          "outcome": "exited",
          "title_id": "0100000000000000",
          "mode": "mount",
          "main_build_id": "0123456789abcdef0123456789abcdef",
          "game_version": "1.2.1",
          "device": {"model": "NCO-LX3", "soc": "Snapdragon 778G", "platform": "lahaina",
                     "android": "13", "ram_total_gb": 7.45, "gpu": "Adreno (TM) 642L"},
          "driver": {"library": "system", "name": "QCOM 512.530.0"},
          "frames": 3600, "span_s": 60.0,
          "fps_mean": 59.98, "fps_min": 20.0, "frametime_p95_ms": 17, "pauses": 1,
          "ram_peak_mb": 1234.5,
          "thermal_peak_c": {"soc": 71, "battery": 39},
          "captured_shaders_pending": 3,
          "stubs_called": [{"name": "_ZN2nn2fs8MountRomEPKc", "calls": 2}],
          "stubs_called_total": 1, "stubs_called_truncated": 0,
          "imports_missing": ["_ZN2nn2fs8MountRomEPKc", "nnProfilerRecordHeartbeat"],
          "imports_missing_total": 2, "imports_missing_truncated": 0
        }
    """.trimIndent()

    @Test
    fun `full summary parses with every measured field`() {
        val s = RunSummary.parse(full)!!
        assertEquals("exited", s.outcome)
        assertEquals("0100000000000000", s.titleId)
        assertTrue(s.mounted)
        assertEquals("0123456789abcdef0123456789abcdef", s.mainBuildId)
        assertEquals("1.2.1", s.gameVersion)
        assertEquals("Adreno (TM) 642L", s.gpu)
        assertEquals("system", s.driverLibrary)
        assertEquals(3600L, s.frames)
        assertTrue(s.measured)
        assertEquals(59.98, s.fpsMean!!, 0.001)
        assertEquals(17L, s.frametimeP95Ms)
        assertEquals(71, s.thermalSocPeakC)
        assertEquals(3L, s.capturedShadersPending)
        assertEquals(1, s.stubsCalled.size)
        assertEquals(2L, s.stubsCalled[0].calls)
        assertEquals(2, s.importsMissingTotal)
    }

    @Test
    fun `unmeasured fields stay null, never invented`() {
        val s = RunSummary.parse(
            """{"schema": 1, "outcome": "running", "title_id": null, "mode": "package",
                "main_build_id": null, "game_version": null,
                "device": {"model": null, "soc": null, "platform": null, "android": null,
                           "ram_total_gb": 0.0, "gpu": null},
                "driver": {"library": "system", "name": null},
                "frames": 0, "span_s": 0.0,
                "fps_mean": null, "fps_min": null, "frametime_p95_ms": null, "pauses": 0,
                "ram_peak_mb": 0.0,
                "thermal_peak_c": {"soc": null, "battery": null},
                "captured_shaders_pending": 0,
                "stubs_called": [], "stubs_called_total": 0, "stubs_called_truncated": 0,
                "imports_missing": [], "imports_missing_total": 0, "imports_missing_truncated": 0}"""
        )!!
        assertFalse(s.mounted)
        assertFalse(s.measured)
        assertNull(s.titleId)
        assertNull(s.gpu)
        assertNull(s.fpsMean)
        assertNull(s.thermalSocPeakC)
        assertTrue(s.stubsCalled.isEmpty())
    }

    @Test
    fun `broken or foreign json returns null`() {
        assertNull(RunSummary.parse(""))
        assertNull(RunSummary.parse("not json"))
        assertNull(RunSummary.parse("""{"schema": 2, "outcome": "exited"}"""))
        assertNull(RunSummary.parse("""{"outcome": "exited"}"""))
    }
}
