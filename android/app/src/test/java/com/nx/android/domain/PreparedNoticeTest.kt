package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PreparedNoticeTest {

    @Test
    fun formatBytesEnEspanol() {
        assertEquals("900 B", PreparedNotice.formatBytes(900))
        assertEquals("12 KB", PreparedNotice.formatBytes(12 * 1024))
        assertEquals("320 MB", PreparedNotice.formatBytes(320L * 1024 * 1024))
        assertEquals("1,5 GB", PreparedNotice.formatBytes(3L * 1024 * 1024 * 1024 / 2))
    }

    @Test
    fun mensajeConLosDosTamanos() {
        val msg = PreparedNotice.message(21L * 1024 * 1024 * 1024, 17L * 1024 * 1024 * 1024)
        assertTrue(msg.startsWith("El paquete ya contiene todo el juego; podés borrar o mover el archivo original"))
        assertTrue(msg.contains("original: 21 GB"))
        assertTrue(msg.contains("paquete: 17 GB"))
    }

    @Test
    fun packBytesSumaElRomfsReferenciadoSinDuplicar() {
        val root = Files.createTempDirectory("kyvren-notice").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            val romfs = File(root, "romfs_zstd").apply { mkdirs() }
            File(romfs, "big.bin").writeBytes(ByteArray(2048))
            File(pack, "game.cfg").writeBytes(ByteArray(100))
            File(pack, "env.txt").writeText("DM_ROMFS=${romfs.absolutePath}\nDM_ROMFS_ZSTD=1\n")
            val envBytes = File(pack, "env.txt").length()
            assertEquals(100 + envBytes + 2048, PreparedNotice.packBytes(pack))

            // RomFS dentro del paquete: no se cuenta dos veces.
            val inside = File(pack, "RomFS").apply { mkdirs() }
            File(inside, "a.bin").writeBytes(ByteArray(500))
            File(pack, "env.txt").writeText("DM_ROMFS=${inside.absolutePath}\n")
            val env2 = File(pack, "env.txt").length()
            assertEquals(100 + env2 + 500, PreparedNotice.packBytes(pack))
        } finally {
            root.deleteRecursively()
        }
    }
}
