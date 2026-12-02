package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del parser del registro de arranque (Fase 3): cada línea del
 * host que marca una etapa, cada clase de fallo fatal, y lo que NO se puede
 * saber de un registro (vacío, basura, sin presents dibujados).
 *
 * Las líneas son las del host tal como están en el código (rama `arm`):
 * `NX2A host on Android:`, `GPU ... (vendor ...)`, `shader bundle ...`,
 * `prewarm: ...`, `swapchain ... images`, `replay up to present ...`,
 * `FATAL ...`, `[dm] CRASH sig=`, `watchdog: no progress`.
 */
class BootLogParserTest {

    private fun log(vararg lines: String) = lines.joinToString("\n")

    @Test
    fun `empty log means nothing is known`() {
        val trace = BootLogParser.parse("")
        assertEquals(BootStage.REQUESTED, trace.stage)
        assertEquals(FatalKind.NONE, trace.fatalKind)
        assertFalse(trace.deviceReady)
        assertEquals(0L, trace.presents)
        assertFalse(trace.gracefulExit)
    }

    @Test
    fun `garbage log means nothing is known`() {
        val trace = BootLogParser.parse("hello\nworld\n[dm] something else\n")
        assertEquals(BootStage.REQUESTED, trace.stage)
        assertEquals(FatalKind.NONE, trace.fatalKind)
    }

    @Test
    fun `host boot line reaches runtime`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.001s nx2android 1.0 (test), release host, game 0100000000000000 | device Test",
            "[dm]     0.002s NX2A host on Android: files /x, RomFS /y, saves /z",
        ))
        assertEquals(BootStage.RUNTIME, trace.stage)
        assertFalse(trace.deviceReady)
    }

    @Test
    fun `gpu line means the device is ready`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.100s [vk] GPU Adreno (TM) 642L (vendor 0x5143, device 0x1234), Vulkan 1.1.0, driver 1.2.3 (0x456)",
        ))
        assertTrue(trace.deviceReady)
        assertEquals(BootStage.RUNTIME, trace.stage)
    }

    @Test
    fun `device summary line also means the device is ready`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.100s [vk] Test, Vulkan 1.1, driver 0x1; timeline semaphores no, BC yes, ASTC yes, geometry shaders yes, nullDescriptor yes, custom border colours no, depth clip control no, transform feedback no; pipeline cache 1234 bytes",
        ))
        assertTrue(trace.deviceReady)
    }

    @Test
    fun `shader bundle and prewarm reach the shaders stage`() {
        val trace = BootLogParser.parse(log(
            "[dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 1234 shaders (10 zstd-compressed), 5.0 MB; SPIR-V 4.0 MB stored, 6.0 MB decompressed",
            "[dm]     2.000s [vk] prewarm: 500 recorded pipelines on 4 threads",
            "[dm]     3.000s [vk] prewarm: 500 of 500 pipelines",
        ))
        assertEquals(BootStage.SHADERS, trace.stage)
        assertTrue(trace.shaderBundleSeen)
        assertTrue(trace.prewarmSeen)
        assertEquals(1.0, trace.stageSeconds[BootStage.SHADERS]!!, 0.001)
    }

    @Test
    fun `swapchain line reaches first image`() {
        val trace = BootLogParser.parse(log(
            "[dm]     4.000s [vk] swapchain 1920x1080 format 44, 3 images",
        ))
        assertEquals(BootStage.FIRST_IMAGE, trace.stage)
        assertTrue(trace.swapchainSeen)
    }

    @Test
    fun `presents line reaches ready`() {
        val trace = BootLogParser.parse(log(
            "[dm]    10.000s [vk] replay up to present 600: draws 123, skipped (no program 0, no target 0, no pipeline 0), passes 5, clears folded 0, dispatches 0, pipelines 10; presents shown 600, no image 0, never drawn 0; uniform updates landed 0 (superseded 0, shadows 0, CPU reads racing a GPU write 0), same targets kept 0, most draws in one pass 10",
        ))
        assertEquals(BootStage.READY, trace.stage)
        assertEquals(600L, trace.presents)
        assertEquals(0L, trace.neverDrawn)
    }

    @Test
    fun `all presents undrawn is not ready`() {
        // El juego presentó 600 veces sin dibujar nada (pantalla negra): la
        // etapa se queda en primera imagen, no es un arranque bueno.
        val trace = BootLogParser.parse(log(
            "[dm]     4.000s [vk] swapchain 1920x1080 format 44, 3 images",
            "[dm]    10.000s [vk] replay up to present 600: draws 0, skipped (no program 600, no target 0, no pipeline 0), passes 0, clears folded 0, dispatches 0, pipelines 0; presents shown 600, no image 0, never drawn 600; uniform updates landed 0 (superseded 0, shadows 0, CPU reads racing a GPU write 0), same targets kept 0, most draws in one pass 0",
        ))
        assertEquals(BootStage.FIRST_IMAGE, trace.stage)
        assertEquals(600L, trace.presents)
        assertEquals(600L, trace.neverDrawn)
    }

    @Test
    fun `fatal device line classifies as device`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.500s [vk] GPU Test (vendor 0x5143, device 0x1), Vulkan 1.1.0, driver 1.0.0 (0x1)",
            "[dm]     0.600s FATAL [vk] the device has neither dynamic rendering nor imageless framebuffers with render pass 2: passes cannot be begun",
        ))
        assertEquals(FatalKind.DEVICE, trace.fatalKind)
        assertEquals(BootStage.RUNTIME, trace.stage)
        assertTrue(trace.fatalLine.contains("neither dynamic rendering"))
    }

    @Test
    fun `fatal shader bundle lines mark the bundle bad`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.500s [vk] [RED] no shader bundle at /somewhere/shaders.dmsv: nothing will be drawn",
        ))
        assertTrue(trace.bundleBad)
        assertEquals(FatalKind.NONE, trace.fatalKind)
        // El host llegó a buscar el paquete: la etapa es sombreadores.
        assertEquals(BootStage.SHADERS, trace.stage)
        // Una línea [RED] no fatal no deja línea fatal guardada (y si la
        // dejara, no llevaría la ruta).
        assertEquals("", trace.fatalLine)
    }

    @Test
    fun `crash signal line classifies as crash signal`() {
        val trace = BootLogParser.parse(log(
            "[dm]     5.000s [vk] swapchain 1920x1080 format 44, 3 images",
            "[dm] CRASH sig=11 sp=0x1234 thread 0x56 'test'",
        ))
        assertEquals(FatalKind.CRASH_SIGNAL, trace.fatalKind)
        assertEquals(BootStage.FIRST_IMAGE, trace.stage)
    }

    @Test
    fun `watchdog line classifies as watchdog`() {
        val trace = BootLogParser.parse(log(
            "[dm]    30.000s [RED] watchdog: no progress since second 15, stuck at tick 42 / stage present frame",
        ))
        assertEquals(FatalKind.WATCHDOG, trace.fatalKind)
    }

    @Test
    fun `swapchain failure is a present fatal, not first image`() {
        val trace = BootLogParser.parse(log(
            "[dm]     4.000s [vk] [RED] swapchain creation failed: -2",
        ))
        assertEquals(FatalKind.PRESENT, trace.fatalKind)
        assertEquals(BootStage.REQUESTED, trace.stage)
        assertFalse(trace.swapchainSeen)
    }

    @Test
    fun `graceful exit line is recorded`() {
        val trace = BootLogParser.parse(log(
            "[dm]    10.000s [vk] replay up to present 600: draws 1, skipped (no program 0, no target 0, no pipeline 0), passes 1, clears folded 0, dispatches 0, pipelines 1; presents shown 600, no image 0, never drawn 0; uniform updates landed 0 (superseded 0, shadows 0, CPU reads racing a GPU write 0), same targets kept 0, most draws in one pass 1",
            "[dm]    11.000s host returned 0",
        ))
        assertTrue(trace.gracefulExit)
        assertEquals(BootStage.READY, trace.stage)
    }

    @Test
    fun `first present marker is recognised for a future host`() {
        val trace = BootLogParser.parse(log(
            "[dm]     4.000s [vk] swapchain 1920x1080 format 44, 3 images",
            "[dm]     4.100s [vk] first present",
        ))
        assertEquals(BootStage.FIRST_IMAGE, trace.stage)
        assertEquals(1L, trace.presents)
    }

    @Test
    fun `stage never goes backwards`() {
        val trace = BootLogParser.parse(log(
            "[dm]    10.000s [vk] replay up to present 600: draws 1, skipped (no program 0, no target 0, no pipeline 0), passes 1, clears folded 0, dispatches 0, pipelines 1; presents shown 600, no image 0, never drawn 0; uniform updates landed 0 (superseded 0, shadows 0, CPU reads racing a GPU write 0), same targets kept 0, most draws in one pass 1",
            "[dm]    11.000s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed",
        ))
        assertEquals(BootStage.READY, trace.stage)
    }

    @Test
    fun `fatal line is sanitised and capped`() {
        val longPath = "/storage/emulated/0/" + "a".repeat(300)
        val trace = BootLogParser.parse(log(
            "[dm]     0.500s FATAL [vk] something failed at $longPath",
        ))
        assertFalse(trace.fatalLine.contains("/storage"))
        assertFalse(trace.fatalLine.contains("aaa"))
        assertTrue(trace.fatalLine.length <= BootLogParser.MAX_FATAL_LINE_CHARS)
    }

    @Test
    fun `stage seconds come from the log timestamps`() {
        val trace = BootLogParser.parse(log(
            "[dm]     0.500s NX2A host on Android: files /x, RomFS /y, saves /z",
            "[dm]     1.500s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed",
            "[dm]     2.500s [vk] swapchain 1920x1080 format 44, 3 images",
        ))
        assertEquals(0.5, trace.stageSeconds[BootStage.RUNTIME]!!, 0.001)
        assertEquals(1.5, trace.stageSeconds[BootStage.SHADERS]!!, 0.001)
        assertEquals(2.5, trace.stageSeconds[BootStage.FIRST_IMAGE]!!, 0.001)
    }
}
