package com.nx.android.data.playback

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las filas de languages.txt son `código<TAB>nombre` (M9): una línea sin tabulador
 * se salta en vez de reventar el detalle del juego.
 */
class PackEnvStoreLanguagesTest {

    @Test
    fun `una línea sin tabulador se salta`() {
        val pack = Files.createTempDirectory("nx2a-pack").toFile().apply { mkdirs() }
        File(pack, "languages.txt").writeText(
            "en-US\tEnglish\nsin-tab\n" +
                "es-MX\tEspañol\n" +
                "\tSin código\n",
            Charsets.UTF_8,
        )
        assertEquals(
            listOf("en-US" to "English", "es-MX" to "Español"),
            PackEnvStore.languages(pack),
        )
    }

    @Test
    fun `sin tabulador en ninguna línea no hay idiomas, no un fallo`() {
        val pack = Files.createTempDirectory("nx2a-pack").toFile().apply { mkdirs() }
        File(pack, "languages.txt").writeText("en-US\nes-MX\n", Charsets.UTF_8)
        assertTrue(PackEnvStore.languages(pack).isEmpty())
    }

    @Test
    fun `un nombre vacío vale el código`() {
        val pack = Files.createTempDirectory("nx2a-pack").toFile().apply { mkdirs() }
        File(pack, "languages.txt").writeText("en-US\t\n", Charsets.UTF_8)
        assertEquals(listOf("en-US" to "en-US"), PackEnvStore.languages(pack))
    }
}
