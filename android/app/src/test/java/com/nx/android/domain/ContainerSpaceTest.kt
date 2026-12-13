package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * KYVREN 1.3, Fase 4: espacio real medido, total de contenedores, caché
 * desechable y textos de respaldo. Puro Kotlin + java.io: corre en la JVM
 * con carpetas sintéticas, sin dumps reales.
 */
class ContainerSpaceTest {

    private fun write(file: File, bytes: Int): File {
        file.parentFile.mkdirs()
        file.writeBytes(ByteArray(bytes))
        return file
    }

    private fun game(root: File, withContainer: Boolean = true): GameEntry {
        val pack = File(root, "ports/Juego-data")
        val work = File(root, "work/0100000000AAA000_build")
        if (withContainer) write(File(pack, "romfs.kvpk"), 1000)
        write(File(pack, "shaders.dmsv"), 200)
        write(File(pack, "vk_pipeline_cache.bin"), 50)
        write(File(pack, "captured_shaders/0123456789abcdef.bin"), 30)
        write(File(pack, "tex_transcode_cache/tex.bin"), 40)
        write(File(pack, "mods/parche.bin"), 60)
        write(File(pack, "game.cfg"), 10)
        write(File(pack, "saves/partida.bin"), 999)
        write(File(work, "extract/v0/ExeFS/main.nso"), 300)
        write(File(work, "extract/v0/RomFS/datos.bin"), 500)
        write(File(root, "juegos/juego.nsp"), 5000)
        return GameEntry(
            titleId = "0100000000AAA000",
            pack = Ported(
                pack = pack,
                host = File(pack, "host/libdmhost.so"),
                icon = null,
                titleId = "0100000000AAA000",
            ),
            work = work,
            sourcePath = File(root, "juegos/juego.nsp").absolutePath,
        )
    }

    @Test
    fun `measure counts container modules shaders and rest, saves excluded`() {
        val root = Files.createTempDirectory("container-space").toFile()
        val b = ContainerSpace.measure(game(root))
        assertTrue(b.containerReady)
        assertEquals(1000L, b.container)
        // mods/ 60 + ExeFS/main.nso 300
        assertEquals(360L, b.modules)
        // shaders.dmsv 200 + pipeline 50 + capturas 30 + texturas 40
        assertEquals(320L, b.shaders)
        // game.cfg 10 + extracción anterior 500: ocupa de verdad y se dice
        assertEquals(510L, b.other)
        assertEquals(999L, b.savesExcluded)
        assertEquals(2190L, b.total)
    }

    @Test
    fun `original is not part of the game space and is listed apart`() {
        val root = Files.createTempDirectory("container-original").toFile()
        val entry = game(root)
        assertEquals(5000L, ContainerSpace.originalsBytes(entry))
        assertEquals(1, ContainerSpace.originals(entry).size)
        assertTrue(ContainerSpace.containerVerified(entry))
    }

    @Test
    fun `without container there is no verified offer`() {
        val root = Files.createTempDirectory("container-none").toFile()
        val entry = game(root, withContainer = false)
        assertFalse(ContainerSpace.containerVerified(entry))
        assertFalse(ContainerSpace.measure(entry).containerReady)
        assertEquals(0L, ContainerSpace.measure(entry).container)
    }

    @Test
    fun `container totals count each verified container once`() {
        val root = Files.createTempDirectory("container-totals").toFile()
        val entry = game(root)
        val totals = ContainerSpace.containerTotals(listOf(entry, entry))
        assertEquals(1, totals.count)
        assertEquals(1000L, totals.bytes)
    }

    @Test
    fun `clearing disposable cache never touches container modules or saves`() {
        val root = Files.createTempDirectory("container-cache").toFile()
        val entry = game(root)
        val icons = File(root, "kyvren-montaje-iconos")
        write(File(icons, "0100000000AAA000.jpg"), 20)
        write(File(root, "work/universal-shader-cache/bundle.dmsv"), 70)
        val roots = ContainerSpace.disposableRoots(listOf(entry), icons)
        // capturas 30 + texturas 40 + pipeline 50 + miniaturas 20 + compartida 70
        assertEquals(210L, ContainerSpace.disposableBytes(roots))
        val freed = ContainerSpace.clearDisposable(roots)
        assertEquals(210L, freed)
        assertEquals(0L, ContainerSpace.disposableBytes(roots))
        val pack = entry.pack!!.pack
        assertTrue(File(pack, "romfs.kvpk").isFile)
        assertTrue(File(pack, "shaders.dmsv").isFile)
        assertTrue(File(pack, "mods/parche.bin").isFile)
        assertTrue(File(pack, "saves/partida.bin").isFile)
        assertTrue(File(root, "juegos/juego.nsp").isFile)
    }

    @Test
    fun `texts name preparation and container, never another method`() {
        val offer = ContainerSpace.backupOfferText("Juego", 5000, 1, false)
        assertTrue(offer.contains("contenedor"))
        assertTrue(offer.contains("jugar una vez"))
        val keep = ContainerSpace.keepOriginalText()
        assertTrue(keep.contains("método anterior"))
        val detail = ContainerSpace.detailText(
            ContainerSpace.Breakdown(
                container = 1000, modules = 360, shaders = 320, other = 510,
                savesExcluded = 999, containerReady = true,
            ),
            originalBytes = 5000,
        )
        assertTrue(detail.startsWith("Espacio real que ocupa este juego"))
        for (text in listOf(offer, detail)) {
            assertFalse(text.contains("KVPK"))
            assertFalse(text.contains("montaje"))
            assertFalse(text.contains("comprimido"))
        }
    }
}
