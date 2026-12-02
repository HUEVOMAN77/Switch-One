package com.nx.android.data

import com.nx.android.domain.BootOutcome
import com.nx.android.domain.BootStage
import com.nx.android.domain.FatalKind
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Las pruebas del analizador de fallos (Fase 3): lo que dice del último
 * arranque un paquete con un registro de verdad, un registro viejo, o un
 * evento de fallo de preparación. Corre en la JVM con paquetes temporales.
 */
class BootFailureAnalyzerTest {

    private val titleId = "0100000000000000"
    private val startedAt = 1_700_000_000_000L
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("boot-failure-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun packWithLog(text: String, logTime: Long): File {
        val pack = File(root, "pack").also { it.mkdirs() }
        File(pack, "log.txt").apply {
            writeText(text)
            setLastModified(logTime)
        }
        return pack
    }

    private fun nxHomeWithEvent(kind: String, eventTime: Long): File {
        val home = File(root, "nxhome")
        val dir = File(File(home, "gamespec"), titleId).also { it.mkdirs() }
        File(dir, "events.jsonl").writeText(
            "{\"ts\": $eventTime, \"kind\": \"$kind\", \"detail\": \"x\"}\n")
        return home
    }

    private val fullLog = """
        [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
        [dm]     0.100s [vk] GPU Adreno (TM) 642L (vendor 0x5143, device 0x1234), Vulkan 1.1.0, driver 1.2.3 (0x456)
        [dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 1234 shaders (10 zstd-compressed), 5.0 MB; SPIR-V 4.0 MB stored, 6.0 MB decompressed
        [dm]     2.000s [vk] prewarm: 500 recorded pipelines on 4 threads
        [dm]     4.000s [vk] swapchain 1920x1080 format 44, 3 images
        [dm]    10.000s [vk] replay up to present 600: draws 123, skipped (no program 0, no target 0, no pipeline 0), passes 5, clears folded 0, dispatches 0, pipelines 10; presents shown 600, no image 0, never drawn 0; uniform updates landed 0 (superseded 0, shadows 0, CPU reads racing a GPU write 0), same targets kept 0, most draws in one pass 10
        [dm]    11.000s host returned 0
    """.trimIndent()

    @Test
    fun `presents line means the boot was good`() {
        val pack = packWithLog(fullLog, startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 30_000L, crashed = false, nxHome = null)
        assertEquals(BootStage.READY, result.stage)
        assertEquals(BootOutcome.OK, result.outcome)
        assertTrue(result.presentsSeen)
        assertTrue(result.logFresh)
        assertTrue(result.deviceReady)
        assertTrue(result.graceful)
        assertEquals(FatalKind.NONE, result.fatalKind)
    }

    @Test
    fun `stale log means the host never started, short exit is abandoned`() {
        val pack = packWithLog(fullLog, startedAt - 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 30_000L, crashed = false, nxHome = null)
        assertFalse(result.logFresh)
        assertEquals(BootStage.REQUESTED, result.stage)
        assertEquals(BootOutcome.ABANDONED, result.outcome)
    }

    @Test
    fun `stale log and a long prepare means stalled`() {
        val pack = packWithLog(fullLog, startedAt - 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 700_000L, crashed = false, nxHome = null)
        assertEquals(BootOutcome.STALLED, result.outcome)
    }

    @Test
    fun `crash in the shaders stage is crashed at shaders`() {
        val pack = packWithLog("""
            [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
            [dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed
            [dm]     2.000s [vk] prewarm: 500 recorded pipelines on 4 threads
        """.trimIndent(), startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 60_000L, crashed = true, nxHome = null)
        assertEquals(BootStage.SHADERS, result.stage)
        assertEquals(BootOutcome.CRASHED, result.outcome)
    }

    @Test
    fun `long stall in shaders without a crash is stalled`() {
        val pack = packWithLog("""
            [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
            [dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed
            [dm]     2.000s [vk] prewarm: 500 recorded pipelines on 4 threads
        """.trimIndent(), startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 400_000L, crashed = false, nxHome = null)
        assertEquals(BootStage.SHADERS, result.stage)
        assertEquals(BootOutcome.STALLED, result.outcome)
    }

    @Test
    fun `short exit in shaders is abandoned, not a failure`() {
        val pack = packWithLog("""
            [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
            [dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed
        """.trimIndent(), startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 60_000L, crashed = false, nxHome = null)
        assertEquals(BootStage.SHADERS, result.stage)
        assertEquals(BootOutcome.ABANDONED, result.outcome)
    }

    @Test
    fun `launch failed event means failed`() {
        val pack = packWithLog("", startedAt + 1000L)
        val home = nxHomeWithEvent("launch_failed", startedAt + 100L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 5_000L, crashed = false, nxHome = home)
        assertTrue(result.launchFailed)
        assertEquals(BootOutcome.FAILED, result.outcome)
    }

    @Test
    fun `old launch failed event does not count`() {
        val pack = packWithLog("", startedAt + 1000L)
        val home = nxHomeWithEvent("launch_failed", startedAt - 100_000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 5_000L, crashed = false, nxHome = home)
        assertFalse(result.launchFailed)
        assertEquals(BootOutcome.ABANDONED, result.outcome)
    }

    @Test
    fun `broken shader bundle is a bundle fatal`() {
        val pack = packWithLog("""
            [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
            [dm]     0.500s [vk] [RED] no shader bundle at /x/shaders.dmsv: nothing will be drawn
        """.trimIndent(), startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 60_000L, crashed = false, nxHome = null)
        assertEquals(FatalKind.SHADER_BUNDLE, result.fatalKind)
        // El host llegó a buscar el paquete: la etapa es sombreadores.
        assertEquals(BootStage.SHADERS, result.stage)
    }

    @Test
    fun `generic fatal in shaders with the bundle open is a shader compile fatal`() {
        val pack = packWithLog("""
            [dm]     0.001s NX2A host on Android: files /x, RomFS /y, saves /z
            [dm]     1.000s [vk] shader bundle /x/shaders.dmsv: version 2, 10 shaders (0 zstd-compressed), 1.0 MB; SPIR-V 1.0 MB stored, 1.0 MB decompressed
            [dm]     2.000s [vk] prewarm: 500 recorded pipelines on 4 threads
            [dm]     3.000s FATAL [vk] something went wrong while compiling
        """.trimIndent(), startedAt + 1000L)
        val result = BootFailureAnalyzer.analyze(
            pack, titleId, startedAt, startedAt + 60_000L, crashed = false, nxHome = null)
        assertEquals(FatalKind.SHADER_COMPILE, result.fatalKind)
        assertEquals(BootStage.SHADERS, result.stage)
    }

    @Test
    fun `clear pipeline cache only deletes the pipeline cache`() {
        val pack = File(root, "pack").also { it.mkdirs() }
        File(pack, "vk_pipeline_cache.bin").writeText("cache")
        File(pack, "shaders.dmsv").writeText("shaders")
        File(pack, "log.txt").writeText("log")
        assertTrue(BootFailureAnalyzer.clearPipelineCache(pack))
        assertFalse(File(pack, "vk_pipeline_cache.bin").exists())
        assertTrue(File(pack, "shaders.dmsv").exists())
        assertTrue(File(pack, "log.txt").exists())
        // La segunda vez ya no hay nada que borrar.
        assertFalse(BootFailureAnalyzer.clearPipelineCache(pack))
        assertFalse(BootFailureAnalyzer.clearPipelineCache(null))
    }

    @Test
    fun `clear pipeline cache also deletes an unfinished save`() {
        val pack = File(root, "pack").also { it.mkdirs() }
        File(pack, "vk_pipeline_cache.bin").writeText("cache")
        File(pack, "vk_pipeline_cache.bin.tmp").writeText("half written")
        File(pack, "shaders.dmsv").writeText("shaders")
        assertTrue(BootFailureAnalyzer.clearPipelineCache(pack))
        assertFalse(File(pack, "vk_pipeline_cache.bin").exists())
        assertFalse(File(pack, "vk_pipeline_cache.bin.tmp").exists())
        assertTrue(File(pack, "shaders.dmsv").exists())
    }

    @Test
    fun `read bounded keeps the head and the tail of a big log`() {
        val pack = File(root, "pack").also { it.mkdirs() }
        val file = File(pack, "log.txt")
        val headMarker = "HEAD-MARKER shader bundle"
        val tailMarker = "TAIL-MARKER fatal line"
        val filler = "x".repeat(1024)
        file.bufferedWriter().use { out ->
            out.write(headMarker + "\n")
            repeat(6000) { out.write(filler + "\n") }
            out.write(tailMarker + "\n")
        }
        assertTrue(file.length() > BootFailureAnalyzer.MAX_LOG_BYTES)
        val text = BootFailureAnalyzer.readBounded(file)
        assertTrue(text.contains(headMarker))
        assertTrue(text.contains(tailMarker))
        assertTrue(text.length <= BootFailureAnalyzer.MAX_LOG_BYTES + 16)
    }

    @Test
    fun `no pack and no home is no data`() {
        val result = BootFailureAnalyzer.analyze(
            null, titleId, startedAt, startedAt + 5_000L, crashed = false, nxHome = null)
        assertFalse(result.logFresh)
        assertEquals(BootStage.REQUESTED, result.stage)
        assertEquals(BootOutcome.ABANDONED, result.outcome)
    }
}
