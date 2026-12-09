package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Los últimos archivos de juego ([RecentGameFiles]): el más reciente
 * primero, sin repetidos, 5 como mucho, y solo los que todavía existen.
 *
 * Puro Kotlin, sin Android: corre en la JVM.
 */
class RecentGameFilesTest {

    @Test
    fun `push puts the newest first without duplicates and caps at five`() {
        val pushed = RecentGameFiles.push(
            listOf("/a/game1.nsp", "/a/game2.nsp", "/a/game3.nsp", "/a/game4.nsp", "/a/game5.nsp"),
            "/a/game3.nsp",
        )
        assertEquals(
            listOf("/a/game3.nsp", "/a/game1.nsp", "/a/game2.nsp", "/a/game4.nsp", "/a/game5.nsp"),
            pushed,
        )

        val capped = RecentGameFiles.push(pushed, "/a/game6.nsp")
        assertEquals(5, capped.size)
        assertEquals("/a/game6.nsp", capped.first())
        assertTrue("/a/game5.nsp" !in capped)
    }

    @Test
    fun `existing keeps only the files that are still on storage`() {
        val dir = File.createTempFile("nx2a-recent", "").let { f ->
            f.delete(); f.mkdirs(); f
        }
        val kept = File(dir, "game.nsp").apply { writeText("") }

        val found = RecentGameFiles.existing(
            listOf(kept.absolutePath, File(dir, "deleted.xci").absolutePath)
        )

        assertEquals(listOf(kept), found)
    }
}
