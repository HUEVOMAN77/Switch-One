package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fase 1: la política DRS de la app. Corre en la JVM (no en este entorno). */
class DrsPolicyTest {

    @Test fun `sin valor el default es auto`() {
        assertEquals(DrsPolicy.Mode.AUTO, DrsPolicy.modeOf(null))
        assertEquals(DrsPolicy.Mode.AUTO, DrsPolicy.modeOf(""))
        assertEquals(DrsPolicy.Mode.AUTO, DrsPolicy.modeOf("auto"))
    }

    @Test fun `off y fijo se reconocen en ingles y espanol`() {
        assertEquals(DrsPolicy.Mode.OFF, DrsPolicy.modeOf("off"))
        assertEquals(DrsPolicy.Mode.FIXED, DrsPolicy.modeOf("fixed:0.75"))
        assertEquals(DrsPolicy.Mode.FIXED, DrsPolicy.modeOf("fijo:0.75"))
        assertEquals(DrsPolicy.Mode.FIXED, DrsPolicy.modeOf("0.75"))
        assertEquals(DrsPolicy.Mode.AUTO, DrsPolicy.modeOf("turbo"))
    }

    @Test fun `se ve mal guarda DM_DRS off y valida`() {
        val proposal = DrsPolicy.seVeMalProposal()
        assertEquals("DM_DRS=off", proposal.line.value)
        assertEquals(
            StubFix.Verdict.Ok,
            StubFix.validate("0100000000000000", emptyList(), proposal),
        )
    }

    @Test fun `se ve mal reemplaza la eleccion anterior de DRS`() {
        val existing = listOf(
            StubFix.Line("env", "DM_DRS=auto", "motivo anterior del jugador"),
            StubFix.Line("env", "DM_GPU_TURBO=need", "otro motivo del jugador"),
        )
        val kept = DrsPolicy.withoutDrsLines(existing)
        assertEquals(1, kept.size)
        assertFalse(DrsPolicy.isOffForGame(existing))
        assertTrue(DrsPolicy.isOffForGame(listOf(DrsPolicy.seVeMalProposal().line)))
    }
}
