package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * El escaneo de la carpeta de juegos ([GameFolderScanner]): qué dumps hay
 * en la carpeta, agrupados por title ID, con la base primero.
 *
 * Puro Kotlin, sin Android: corre en la JVM. Los archivos son nombres
 * vacíos en carpetas temporales, no dumps reales.
 */
class GameFolderScannerTest {

    private fun tmpDir(): File = File.createTempFile("nx2a-folderscan", "").let { f ->
        f.delete(); f.mkdirs(); f
    }

    private fun touch(dir: File, name: String): File {
        val f = File(dir, name)
        f.parentFile?.mkdirs()
        f.writeText("")
        return f
    }

    @Test
    fun `a folder groups base update and dlc by title id, base first`() {
        val dir = tmpDir()
        val upd = touch(dir, "Hollow Knight Silksong [010013C00E930000][v1.0.1].nsp")
        val base = touch(dir, "Hollow Knight Silksong [010013C00E930000][v0].nsp")
        val dlc = touch(dir, "Silksong DLC [010013C00E930001][v0].nsp")

        val found = GameFolderScanner.scan(dir)

        assertEquals(2, found.size)
        val game = found.first { it.titleId == "010013C00E930000" }
        assertEquals("Hollow Knight Silksong", game.name)
        assertEquals(listOf(base, upd), game.files)
        val dlcGame = found.first { it.titleId == "010013C00E930001" }
        assertEquals(listOf(dlc), dlcGame.files)
    }

    @Test
    fun `files without a title id in the name get their own unidentified group`() {
        val dir = tmpDir()
        val a = touch(dir, "Hades II.xci")
        val b = touch(dir, "Ori and the Blind Forest.nsp")

        val found = GameFolderScanner.scan(dir)

        assertEquals(2, found.size)
        assertTrue(found.all { it.titleId == null })
        assertEquals(listOf(a), found.first { it.name == "Hades II" }.files)
        assertEquals(listOf(b), found.first { it.name == "Ori and the Blind Forest" }.files)
    }

    @Test
    fun `non dump files are ignored and subfolders are entered two levels deep`() {
        val dir = tmpDir()
        touch(dir, "readme.txt")
        touch(dir, "cover.jpg")
        touch(dir, "updates/Game [0100000000010000][v1.0.0].nsp")
        touch(dir, "updates/nested/Game [0100000000010000][v1.0.1].nsp")
        touch(dir, "updates/nested/deep/Game [0100000000010000][v1.0.2].nsp")

        val found = GameFolderScanner.scan(dir)

        assertEquals(1, found.size)
        assertEquals(2, found[0].files.size)
        assertTrue(found[0].files.none { it.name.contains("v1.0.2") })
    }

    @Test
    fun `hidden folders are not entered and a missing folder scans empty`() {
        val dir = tmpDir()
        touch(dir, ".hidden/Game [0100000000010000][v0].nsp")
        touch(dir, "Game [0100000000010000][v0].nsp")

        val found = GameFolderScanner.scan(dir)
        assertEquals(1, found.size)
        assertEquals(1, found[0].files.size)

        assertTrue(GameFolderScanner.scan(File(dir, "no-such-folder")).isEmpty())
        assertTrue(GameFolderScanner.scan(touch(dir, "not-a-folder.nsp")).isEmpty())
    }

    @Test
    fun `versions compare numerically, so v1 dot 9 comes before v1 dot 10, base first`() {
        val dir = tmpDir()
        val v110 = touch(dir, "Game [0100000000010000][v1.10].nsp")
        val v2 = touch(dir, "Game [0100000000010000][v2].nsp")
        val v19 = touch(dir, "Game [0100000000010000][v1.9].nsp")
        val base = touch(dir, "Game [0100000000010000][v0].nsp")

        val found = GameFolderScanner.scan(dir)
        assertEquals(listOf(base, v19, v110, v2), found.single().files)
    }

    @Test
    fun `same version files fall back to the lowercase name`() {
        val dir = tmpDir()
        val b = touch(dir, "Game B [0100000000010000][v1].nsp")
        val a = touch(dir, "Game A [0100000000010000][v1].nsp")

        val found = GameFolderScanner.scan(dir)
        assertEquals(listOf(a, b), found.single().files)
    }

    @Test
    fun `version tags order the files and an untagged file counts as the base`() {
        assertEquals(listOf(1, 0, 1), GameFolderScanner.versionOf("Game [v1.0.1].nsp"))
        assertEquals(listOf(0), GameFolderScanner.versionOf("Game [v0].nsp"))
        assertNull(GameFolderScanner.versionOf("Game.nsp"))

        val dir = tmpDir()
        val upd = touch(dir, "Game [0100000000010000][v1.0.1].nsp")
        val base = touch(dir, "Game [0100000000010000].nsp")

        val found = GameFolderScanner.scan(dir)
        assertEquals(listOf(base, upd), found.single().files)
    }
}
