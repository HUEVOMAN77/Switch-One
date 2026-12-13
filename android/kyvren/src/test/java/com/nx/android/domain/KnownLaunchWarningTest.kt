package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El aviso previo y la vigilancia de crash (Ori base 1.0.0, Nova 10,
 * 2026-12-13): la base sin actualización avisa en español antes de
 * lanzar y dice cómo asociar la 1.2.1; la 1.2.1 no avisa; y la línea
 * CRASH real del registro se convierte en motivo visible, nunca en
 * pantalla negra silenciosa. Nada de esto prueba el teléfono.
 */
class KnownLaunchWarningTest {

    @Test
    fun oriBaseWarnsInSpanishAndNamesTheUpdate() {
        val text = KnownLaunchWarning.forGame("01008DD013200000", "1.0.0")
        assertTrue(text != null)
        assertTrue(text!!.contains("1.2.1"))
        assertTrue(text.contains("misma carpeta"))
    }

    @Test
    fun oriUpdatedAndOtherGamesDoNotWarn() {
        assertNull(KnownLaunchWarning.forGame("01008DD013200000", "1.2.1"))
        assertNull(KnownLaunchWarning.forGame("010015100B514000", "1.0.0")) // Wonder
        assertNull(KnownLaunchWarning.forGame(null, "1.0.0"))
        assertNull(KnownLaunchWarning.forGame("01008DD013200000", null))
    }

    @Test
    fun crashLineFromTheRealLogBecomesAVisibleReason() {
        val log = "[dm]     2.573s [RED] fs rom failure summary: 32 failures so far\n" +
            "[dm] CRASH sig=11 addr=0 pc=main+0x3deb0 lr=main+0x3df24 sp=0x7454450a20\n"
        val crash = CrashWatch.find(log)
        assertTrue(crash != null)
        assertEquals(11, crash!!.signal)
        assertEquals("main+0x3deb0", crash.pc)
        val reason = CrashWatch.reason(
            crash, KnownLaunchWarning.forGame("01008DD013200000", "1.0.0"))
        assertTrue(reason.contains("señal 11"))
        assertTrue(reason.contains("Compartí el registro"))
        assertTrue(reason.contains("1.2.1"))
    }

    @Test
    fun ordinaryLogLinesAreNotACrash() {
        assertNull(CrashWatch.find("[dm] pacing: target 30 fps\n[dm] [vk] GPU Adreno\n"))
        assertNull(CrashWatch.find("the docs mention CRASH sig=11 as an example\n"))
    }
}
