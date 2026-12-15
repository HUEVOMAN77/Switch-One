package com.nx.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/**
 * The game's runtime log: the host's log in the data pack, the one of the run before it, and the bundle
 * that goes out to another app (the device, the game and the logs).
 */
class GameLogTest {

    private fun tmp(): File = Files.createTempDirectory("nx2a-log").toFile()

    /** a pack whose game has run: the host's log is in it */
    private fun packWithLog(body: String): File {
        val pack = tmp()
        File(pack, "log.txt").writeText(body)
        return pack
    }

    /** the entries of a bundle: its name and what is in it */
    private fun entries(zip: File): Map<String, String> = ZipFile(zip).use { z ->
        z.entries().toList().associate { it.name to z.getInputStream(it).readBytes().toString(Charsets.UTF_8) }
    }

    @Test
    fun theLogIsInThePack() {
        val pack = tmp()
        assertNull("a game that never ran has no log", GameLog.inPack(pack))
        val log = File(pack, "log.txt")
        log.writeText("[dm] NX2A host on Android\n")
        assertEquals(log, GameLog.inPack(pack))
    }

    @Test
    fun theRunBeforeTheLastOneIsThereToo() {
        val pack = tmp()
        assertNull("a game that ran once has no previous log", GameLog.previousInPack(pack))
        File(pack, "log.txt").writeText("[dm] the second run\n")
        val prev = File(pack, "log.prev.txt")
        prev.writeText("[dm] the first run\n")
        assertEquals(prev, GameLog.previousInPack(pack))
        assertEquals(listOf("log.txt" to File(pack, "log.txt"), "log.prev.txt" to prev), GameLog.logs(pack))
    }

    @Test
    fun aGameThatNeverRanHasNoLogToShare() {
        val dest = tmp()
        assertNull(GameLog.bundle("device: test\n", "Hades", "game: Hades\n", tmp(), dest))
        assertEquals("nothing is written", 0, dest.listFiles()?.size ?: 0)
    }

    @Test
    fun theRebuildOfThatPackIsInItsLogs() {
        val pack = tmp()
        assertNull("a pack that never needed a rebuild has none", GameLog.rebuildInPack(pack))
        val rebuild = File(pack, "rebuild.log")
        rebuild.writeText("[RED] the runtime rebuild failed\n")
        assertEquals(rebuild, GameLog.rebuildInPack(pack))
        assertEquals(listOf("rebuild.log" to rebuild), GameLog.logs(pack))
    }

    @Test
    fun aGameThatFailedItsRebuildStillHasSomethingToShare() {
        val pack = tmp()
        File(pack, "rebuild.log").writeText("[RED] the runtime rebuild failed\n")
        val dest = tmp()
        val zip = GameLog.bundle("device: test\n", "Hades", "game: Hades\n", pack, dest)
        assertNotNull("the rebuild is a log to share", zip)
        val in_ = entries(zip!!)
        assertTrue("the rebuild is in it: ${in_.keys}", in_.containsKey("rebuild.log"))
        assertTrue("the rebuild is in it", in_["rebuild.log"]!!.contains("the runtime rebuild failed"))
        assertTrue("the game never ran, so there is no host log: ${in_.keys}", !in_.containsKey("log.txt"))
    }

    @Test
    fun theBundleHoldsTheDeviceTheGameAndBothLogs() {
        val pack = packWithLog("[dm] the last run\n")
        File(pack, "log.prev.txt").writeText("[dm] the run before it\n")
        val dest = tmp()
        val zip = GameLog.bundle("phone: Xiaomi 23117RK66C\n", "Hades", GameLog.facts("Hades", "0100000000010000", "1.0.0", "playable"), pack, dest)
        assertNotNull(zip)
        assertEquals(File(dest, "Hades-log.zip"), zip)
        val in_ = entries(zip!!)
        assertTrue("the device's facts are in it: ${in_.keys}", in_.containsKey("device.txt"))
        assertTrue("the device's facts are in it", in_["device.txt"]!!.contains("Xiaomi 23117RK66C"))
        assertTrue("the game's facts are in it: ${in_.keys}", in_.containsKey("game.txt"))
        assertTrue("the game's facts are in it", in_["game.txt"]!!.contains("title id: 0100000000010000"))
        assertTrue("the last run is in it: ${in_.keys}", in_.containsKey("log.txt"))
        assertTrue("the last run is in it", in_["log.txt"]!!.contains("the last run"))
        assertTrue("the run before it is in it: ${in_.keys}", in_.containsKey("log.prev.txt"))
        assertTrue("the run before it is in it", in_["log.prev.txt"]!!.contains("the run before it"))
    }

    @Test
    fun aGameWithoutAPreviousRunStillSharesItsLastOne() {
        val pack = packWithLog("[dm] the first run\n")
        val dest = tmp()
        val zip = GameLog.bundle("device: test\n", "Hades", "game: Hades\n", pack, dest)
        assertNotNull(zip)
        val in_ = entries(zip!!)
        assertTrue("the last run is in it: ${in_.keys}", in_.containsKey("log.txt"))
        assertTrue("there is no previous run in it: ${in_.keys}", !in_.containsKey("log.prev.txt"))
    }

    @Test
    fun theNameIsSafeInAFileName() {
        assertEquals("Hades-log.zip", GameLog.shareName("Hades"))
        assertEquals("Super_Mario_Odyssey-log.zip", GameLog.shareName("Super Mario Odyssey"))
        assertEquals("A_B-log.zip", GameLog.shareName("A/B"))
        assertEquals("game-log.zip", GameLog.shareName(""))
    }

    @Test
    fun anOlderBundleIsReplaced() {
        val pack = packWithLog("[dm] the second run\n")
        val dest = tmp()
        File(dest, "Hades-log.zip").writeText("[dm] the first run\n")
        val zip = GameLog.bundle("device: test\n", "Hades", "game: Hades\n", pack, dest)
        assertNotNull(zip)
        assertTrue("the new bundle is there", entries(zip!!)["log.txt"]!!.contains("the second run"))
        assertEquals("only the bundle is in the folder", 1, dest.listFiles()?.size ?: 0)
    }

    @Test
    fun theBundleGoesIntoAFolderThatIsNotThereYet() {
        val pack = packWithLog("[dm] hello\n")
        val dest = File(tmp(), "nx2android")
        val zip = GameLog.bundle("device: test\n", "Hades", "game: Hades\n", pack, dest)
        assertNotNull(zip)
        assertTrue(dest.isDirectory)
        assertTrue(zip!!.isFile)
    }

    @Test
    fun aPrepareFailureWithoutPackStillSharesAFile() {
        // Ori detenido en «rewrite»: sin paquete no hay log del host, pero
        // el botón debe producir un archivo con el motivo y los stage logs.
        val work = tmp()
        val logs = File(File(work, "01008DD013200000_build"), "logs")
        logs.mkdirs()
        File(logs, "rewrite.log").writeText("[RED] rewrite stopped\n")
        val dest = tmp()
        val zip = GameLog.failureBundle(
            "device: test\n", "Ori", GameLog.facts("Ori", "01008DD013200000", "", ""),
            "No se pudo preparar. Motivo:\nSe detuvo en: rewrite.\n",
            null, work, "01008DD013200000", dest,
        )
        assertNotNull("a visible failure always produces a file", zip)
        val in_ = entries(zip!!)
        assertTrue(in_.containsKey("motivo.txt"))
        assertTrue(in_["motivo.txt"]!!.contains("rewrite"))
        assertTrue(
            "stage logs travel: ${in_.keys}",
            in_.containsKey("stage-logs/01008DD013200000_build/rewrite.log"),
        )
    }

    @Test
    fun theFailureBundleCarriesLogsRunSummaryAndMountMarker() {
        val pack = packWithLog("[dm] mount failed\n")
        File(pack, "run-summary.json").writeText("{\"mode\":\"package\",\"frames\":383}")
        File(pack, "kyvren-montaje-fallo.txt")
            .writeText("huella\nmount: IVFC with 7 levels\n")
        val dest = tmp()
        val zip = GameLog.failureBundle(
            "device: test\n", "Wonder",
            GameLog.facts("Wonder", "0100F2C0115B6000", "1.2.1", ""),
            "Motivo del lector: mount: IVFC with 7 levels\n",
            pack, null, "0100F2C0115B6000", dest,
        )
        assertNotNull(zip)
        val in_ = entries(zip!!)
        assertTrue(in_.containsKey("log.txt"))
        assertTrue(in_["run-summary.json"]!!.contains("383"))
        assertTrue(in_["kyvren-montaje-fallo.txt"]!!.contains("IVFC"))
        assertTrue(in_["motivo.txt"]!!.contains("IVFC"))
    }

    @Test
    fun emptyShaderStageLogsStillTravelInTheFailureBundle() {
        // La etapa de shaders murió antes de su primera línea: el archivo
        // vacío es la única prueba de que arrancó, y tiene que viajar.
        val work = tmp()
        val logs = File(File(work, "0100309016E7A000_build"), "logs")
        logs.mkdirs()
        File(logs, "android_shaders.log").writeText("")
        File(logs, "shader_split.log").writeText("")
        File(logs, "shaders-etapa.log")
            .writeText("shaders-stage: phase=translate workers=4 batch=256 MemAvailable=3000MB temp=63C\n")
        val dest = tmp()
        val zip = GameLog.failureBundle(
            "device: test\n", "Kimetsu", GameLog.facts("Kimetsu", "0100309016E7A000", "", ""),
            "Se detuvo en: shaders.\n",
            null, work, "0100309016E7A000", dest,
        )
        assertNotNull(zip)
        val in_ = entries(zip!!)
        assertTrue(
            "empty shader logs travel: ${in_.keys}",
            in_.containsKey("stage-logs/0100309016E7A000_build/android_shaders.log"),
        )
        assertTrue(in_.containsKey("stage-logs/0100309016E7A000_build/shader_split.log"))
        assertTrue(
            in_["stage-logs/0100309016E7A000_build/shaders-etapa.log"]!!
                .contains("workers=4"),
        )
    }

    @Test
    fun theGamesFactsSayWhoItIs() {
        val facts = GameLog.facts("歧路旅人0", "01001300232F4000", "1.0.5", "playable")
        assertTrue(facts.contains("game: 歧路旅人0"))
        assertTrue(facts.contains("title id: 01001300232F4000"))
        assertTrue(facts.contains("version: 1.0.5"))
        assertTrue(facts.contains("profile status: playable"))
    }
}
