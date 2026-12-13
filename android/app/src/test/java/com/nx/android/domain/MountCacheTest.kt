package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Modo Montaje, Fase 5: la caché visible y borrable de Configuración y las
 * capturas pendientes al tocar Jugar. Puro Kotlin + java.io: corre en la
 * JVM con carpetas sintéticas, sin dumps reales.
 */
class MountCacheTest {

    private fun write(file: File, bytes: Int): File {
        file.parentFile.mkdirs()
        file.writeBytes(ByteArray(bytes))
        return file
    }

    private fun mountedGame(root: File): GameEntry {
        val pack = File(root, "ports/Juego-data")
        val work = File(root, "work/0100000000AAA000_build")
        write(File(pack, "tex_transcode_cache/tex.bin"), 300)
        write(File(pack, "captured_shaders/0123456789abcdef.bin"), 50)
        write(File(work, "extract/v0/ExeFS/main"), 200)
        write(File(work, "android/captured_shaders/fedcba9876543210.bin"), 50)
        write(File(root, "work/universal-shader-cache/bundles/x.dmsv"), 400)
        return GameEntry(
            titleId = "0100000000AAA000",
            pack = Ported(
                pack = pack, host = File(pack, "host/libdmhost.so"), icon = null,
                titleId = "0100000000AAA000", romfsMount = "/juegos/juego.nsp",
            ),
            work = work,
            sourcePath = "/juegos/juego.nsp",
        )
    }

    @Test
    fun `breakdown counts only mounted cache and clear frees it`() {
        val root = Files.createTempDirectory("mount-cache").toFile()
        val game = mountedGame(root)
        val icons = File(root, "kyvren-montaje-iconos")
        write(File(icons, "0100000000AAA000.jpg"), 10)
        // Un juego clásico no es caché: su extracción es su RomFS.
        val classicWork = File(root, "work/0100000000BBB000_build")
        write(File(classicWork, "extract/v0/RomFS/data.bin"), 9999)
        val classic = GameEntry(
            titleId = "0100000000BBB000",
            pack = Ported(
                pack = File(root, "ports/Clasico-data"),
                host = File(root, "ports/Clasico-data/host/libdmhost.so"),
                icon = null, titleId = "0100000000BBB000",
            ),
            work = classicWork, sourcePath = null,
        )

        val roots = MountCache.roots(listOf(game, classic), icons)
        val breakdown = MountCache.breakdown(roots)
        assertEquals(400L, breakdown.sharedShaders)
        assertEquals(300L, breakdown.textures)
        assertEquals(100L, breakdown.captures)
        assertEquals(200L, breakdown.modules)
        assertEquals(10L, breakdown.icons)
        assertEquals(1010L, breakdown.total)

        assertEquals(1010L, MountCache.clear(roots))
        assertEquals(0L, MountCache.breakdown(roots).total)
        // Lo clásico y el paquete quedan intactos.
        assertTrue(File(classicWork, "extract/v0/RomFS/data.bin").isFile)
        assertTrue(game.pack!!.pack.isDirectory)
    }

    @Test
    fun `pending captures are newer than the bundle`() {
        val root = Files.createTempDirectory("mount-captures").toFile()
        val pack = File(root, "Juego-data")
        val bundle = write(File(pack, "shaders.dmsv"), 10)
        val capture = write(File(pack, "captured_shaders/0123456789abcdef.bin"), 10)
        bundle.setLastModified(2_000_000)
        capture.setLastModified(1_000_000)
        assertFalse(MountCache.pendingCaptures(pack))   // ya traducida
        capture.setLastModified(3_000_000)
        assertTrue(MountCache.pendingCaptures(pack))    // capturada jugando
        // Sin bundle, una captura siempre está pendiente; basura no cuenta.
        bundle.delete()
        assertTrue(MountCache.pendingCaptures(pack))
        capture.delete()
        write(File(pack, "captured_shaders/notas.txt"), 10)
        assertFalse(MountCache.pendingCaptures(pack))
    }

    @Test
    fun `classic leftover measures extracted romfs and delete keeps saves modules shaders`() {
        val root = Files.createTempDirectory("mount-classic").toFile()
        val pack = File(root, "ports/Juego-data")
        val work = File(root, "work/0100000000AAA000_build")
        write(File(work, "extract/v0/RomFS/data.bin"), 1000)
        write(File(work, "extract/v0/ExeFS/main"), 200)
        write(File(work, "android/romfs_zstd/v0/data.bin"), 300)
        write(File(work, "aoc/0/dlc.bin"), 400)
        write(File(pack, "mods/main"), 50)
        write(File(pack, "shaders.dmsv"), 60)
        write(File(pack, "saves/backup.bin"), 70)
        write(File(pack, "sysdata/0100000000001000/font.bin"), 80)
        File(pack, "env.txt").apply {
            parentFile.mkdirs()
            writeText(
                "DM_ROMFS=${File(work, "extract/v0/RomFS").absolutePath}\n" +
                    "DM_ROMFS_MOUNT=/juegos/juego.nsp\nDM_AOC_OWNED=0\n"
            )
        }
        val leftover = MountCache.classicLeftover(work, pack)
        // RomFS extraído + zstd + aoc montado; DM_ROMFS no duplica.
        assertEquals(1700L, leftover.bytes)

        val deleted = MountCache.deleteClassicLeftover(leftover, work, pack)
        assertEquals(1700L, deleted.freedBytes)
        assertTrue(deleted.failed.isEmpty())
        assertFalse(File(work, "extract/v0/RomFS").exists())
        assertFalse(File(work, "android/romfs_zstd").exists())
        assertFalse(File(work, "aoc").exists())
        // Guardados, módulos, shaders, sysdata y ExeFS intactos.
        assertTrue(File(pack, "saves/backup.bin").isFile)
        assertTrue(File(pack, "mods/main").isFile)
        assertTrue(File(pack, "shaders.dmsv").isFile)
        assertTrue(File(pack, "sysdata/0100000000001000/font.bin").isFile)
        assertTrue(File(work, "extract/v0/ExeFS/main").isFile)
        // env.txt ya no nombra la carpeta borrada; el montaje sigue.
        val env = File(pack, "env.txt").readText()
        assertFalse(env.contains("DM_ROMFS="))
        assertTrue(env.contains("DM_ROMFS_MOUNT=/juegos/juego.nsp"))
    }

    @Test
    fun `classic leftover keeps aoc when dlc is not mounted`() {
        val root = Files.createTempDirectory("mount-classic-aoc").toFile()
        val pack = File(root, "ports/Juego-data")
        val work = File(root, "work/0100000000AAA000_build")
        write(File(work, "extract/v0/RomFS/data.bin"), 100)
        write(File(work, "aoc/0/dlc.bin"), 400)
        File(pack, "env.txt").apply { parentFile.mkdirs(); writeText("DM_ROMFS_MOUNT=/juegos/juego.nsp\n") }
        assertEquals(100L, MountCache.classicLeftover(work, pack).bytes)
        // Para medir el clásico antes de convertir sí se puede incluir.
        assertEquals(500L, MountCache.classicLeftover(work, pack, includeAoc = true).bytes)
    }

    @Test
    fun `disposable cache trims oldest first to the cap`() {
        val root = Files.createTempDirectory("mount-trim").toFile()
        val game = mountedGame(root)
        val icons = File(root, "kyvren-montaje-iconos")
        val old = write(File(icons, "old.jpg"), 100)
        old.setLastModified(1_000_000)
        val roots = MountCache.roots(listOf(game), icons)
        // Desechable: capturas 100 + texturas 300 + miniaturas 100 = 500.
        assertEquals(500L, MountCache.disposableBytes(MountCache.breakdown(roots)))
        val freed = MountCache.trimDisposable(roots, capBytes = 450)
        assertEquals(100L, freed)   // la miniatura vieja, lo más viejo
        assertFalse(old.exists())
        // Módulos y shaders compartidos no se tocan al recortar.
        val after = MountCache.breakdown(roots)
        assertEquals(200L, after.modules)
        assertEquals(400L, after.sharedShaders)
        // Dentro del techo no se borra nada.
        assertEquals(0L, MountCache.trimDisposable(roots, capBytes = 10_000))
    }
}
