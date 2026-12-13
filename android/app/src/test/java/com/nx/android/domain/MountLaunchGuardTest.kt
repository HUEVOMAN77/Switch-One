package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Blindaje de lanzamiento del Modo Montaje: la evidencia de que un montaje
 * falla en el host (marcador de la comprobación previa o línea del
 * registro) bloquea el lanzamiento a pantalla negra solo mientras describe
 * los mismos dumps y claves; montado bien o caído a la carpeta extraída no
 * bloquea. Puro Kotlin: corre en la JVM, sin dumps reales.
 */
class MountLaunchGuardTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun packWithEnv(mount: String, keys: String): File {
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText(
            "DM_LANG=es\nDM_ROMFS_MOUNT=$mount\nDM_MOUNT_KEYS=$keys\n"
        )
        return pack
    }

    @Test
    fun `the host log failure line is read with its reason`() {
        val dump = "/juegos/base.nsp:/juegos/update.nsp"
        val log = "[RED] fs: DM_ROMFS_MOUNT $dump could not be mounted: " +
            "mount: ExeFS master hash mismatch -- and there is no extracted " +
            "RomFS folder at /pack/romfs to fall back to: rom reads will answer not found\n"
        val failure = MountLaunchGuard.parseLogFailure(log, dump)
        assertEquals("mount: ExeFS master hash mismatch", failure?.reason)
        assertEquals(dump, failure?.dumpList)
        assertTrue(MountLaunchGuard.logMentionsMount(log, dump))
    }

    @Test
    fun `a mount that fell back to the folder does not block`() {
        val dump = "/juegos/base.nsp"
        val log = "[RED] fs: DM_ROMFS_MOUNT $dump could not be mounted: " +
            "mount: damaged -- rom falls back to the extracted folder /pack/romfs\n"
        assertNull(MountLaunchGuard.parseLogFailure(log, dump))
        assertTrue(MountLaunchGuard.logMentionsMount(log, dump))
    }

    @Test
    fun `a later mounted line clears an earlier failure`() {
        val dump = "/juegos/base.nsp"
        val log = "[RED] fs: DM_ROMFS_MOUNT $dump could not be mounted: x " +
            "-- and there is no extracted RomFS folder at /p/romfs to fall back to\n" +
            "fs: rom mounted from the original dump $dump -- title 0100\n"
        assertNull(MountLaunchGuard.parseLogFailure(log, dump))
    }

    @Test
    fun `evidence for another dump list does not count`() {
        val log = "[RED] fs: DM_ROMFS_MOUNT /juegos/otro.nsp could not be mounted: x " +
            "-- and there is no extracted RomFS folder at /p/romfs to fall back to\n"
        assertNull(MountLaunchGuard.parseLogFailure(log, "/juegos/base.nsp"))
        assertFalse(MountLaunchGuard.logMentionsMount(log, "/juegos/base.nsp"))
    }

    @Test
    fun `recorded failure is known until the dump or the keys change`() {
        val dump = tmp.newFile("base.nsp").apply { writeText("dump") }
        val keys = tmp.newFile("prod.keys").apply { writeText("keys") }
        val pack = packWithEnv(dump.absolutePath, keys.absolutePath)

        assertNull(
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)
        )
        MountLaunchGuard.recordFailure(
            pack, dump.absolutePath, keys.absolutePath, "mount: master hash"
        )
        assertEquals(
            "mount: master hash",
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)?.reason,
        )

        // El dump cambió después del fallo: la evidencia ya no lo describe.
        dump.writeText("dump distinto, mas largo")
        dump.setLastModified(System.currentTimeMillis() + 60_000)
        assertNull(
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)
        )
    }

    @Test
    fun `log evidence is known, and a newer dump retires it`() {
        val dump = tmp.newFile("base.nsp").apply { writeText("dump") }
        val keys = tmp.newFile("prod.keys").apply { writeText("keys") }
        val pack = packWithEnv(dump.absolutePath, keys.absolutePath)
        val log = File(pack, "log.txt")
        log.writeText(
            "[RED] fs: DM_ROMFS_MOUNT ${dump.absolutePath} could not be mounted: " +
                "mount: ExeFS master hash mismatch -- and there is no extracted " +
                "RomFS folder at /p/romfs to fall back to: rom reads will answer not found\n"
        )
        val at = System.currentTimeMillis()
        dump.setLastModified(at - 10_000)
        keys.setLastModified(at - 10_000)
        log.setLastModified(at)
        assertEquals(
            "mount: ExeFS master hash mismatch",
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)?.reason,
        )

        dump.setLastModified(at + 10_000)
        assertNull(
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)
        )
    }

    @Test
    fun `the ok marker matches only the same dumps keys and host`() {
        val dump = tmp.newFile("base.nsp").apply { writeText("dump") }
        val keys = tmp.newFile("prod.keys").apply { writeText("keys") }
        val host = tmp.newFile("libdmhost.so").apply { writeText("host") }
        val pack = packWithEnv(dump.absolutePath, keys.absolutePath)

        MountLaunchGuard.recordFailure(pack, dump.absolutePath, keys.absolutePath, "x")
        MountLaunchGuard.recordOk(
            pack, dump.absolutePath, keys.absolutePath, host.absolutePath
        )
        assertTrue(
            MountLaunchGuard.okMatches(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath
            )
        )
        // Montó bien: el fallo registrado ya no manda.
        assertNull(
            MountLaunchGuard.knownFailure(pack, dump.absolutePath, keys.absolutePath)
        )
        // Un host nuevo (lector corregido) se vuelve a comprobar una vez.
        host.writeText("host corregido, mas largo")
        host.setLastModified(System.currentTimeMillis() + 60_000)
        assertFalse(
            MountLaunchGuard.okMatches(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath
            )
        )
    }

    @Test
    fun `a failure from an older reader does not condemn the game to the package`() {
        val dump = tmp.newFile("base.nsp").apply { writeText("dump") }
        val keys = tmp.newFile("prod.keys").apply { writeText("keys") }
        val host = tmp.newFile("libdmhost.so").apply { writeText("lector viejo") }
        val pack = packWithEnv(dump.absolutePath, keys.absolutePath)

        MountLaunchGuard.recordFailure(
            pack, dump.absolutePath, keys.absolutePath,
            "mount: ExeFS master hash mismatch", host.absolutePath,
        )
        assertEquals(
            "mount: ExeFS master hash mismatch",
            MountLaunchGuard.knownFailure(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath,
            )?.reason,
        )

        // Lector corregido: otro host, la evidencia vieja ya no manda y el
        // montaje se reintenta (la comprobación previa protege el arranque).
        host.writeText("lector corregido, mas largo")
        host.setLastModified(System.currentTimeMillis() + 60_000)
        assertNull(
            MountLaunchGuard.knownFailure(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath,
            )
        )
    }

    @Test
    fun `log evidence retires when the host is newer than the log`() {
        val dump = tmp.newFile("base.nsp").apply { writeText("dump") }
        val keys = tmp.newFile("prod.keys").apply { writeText("keys") }
        val host = tmp.newFile("libdmhost.so").apply { writeText("host") }
        val pack = packWithEnv(dump.absolutePath, keys.absolutePath)
        val log = File(pack, "log.txt")
        log.writeText(
            "[RED] fs: DM_ROMFS_MOUNT ${dump.absolutePath} could not be mounted: " +
                "mount: ExeFS master hash mismatch -- and there is no extracted " +
                "RomFS folder at /p/romfs to fall back to: rom reads will answer not found\n"
        )
        val at = System.currentTimeMillis()
        dump.setLastModified(at - 10_000)
        keys.setLastModified(at - 10_000)
        log.setLastModified(at)
        host.setLastModified(at - 10_000)
        assertEquals(
            "mount: ExeFS master hash mismatch",
            MountLaunchGuard.knownFailure(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath,
            )?.reason,
        )

        host.setLastModified(at + 10_000)
        assertNull(
            MountLaunchGuard.knownFailure(
                pack, dump.absolutePath, keys.absolutePath, host.absolutePath,
            )
        )
    }

    @Test
    fun `env rows and the fallback folder read like the host reads them`() {
        val romfs = tmp.newFolder("extraido")
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText(
            "DM_ROMFS_MOUNT=/juegos/base.nsp\n" +
                "DM_MOUNT_KEYS=/claves/prod.keys\n" +
                "DM_ROMFS=${romfs.absolutePath}\n"
        )
        assertEquals("/juegos/base.nsp", MountLaunchGuard.envValue(pack, "DM_ROMFS_MOUNT"))
        assertEquals("/claves/prod.keys", MountLaunchGuard.envValue(pack, "DM_MOUNT_KEYS"))
        assertEquals(romfs.absolutePath, MountLaunchGuard.fallbackFolder(pack)?.absolutePath)

        // Sin fila DM_ROMFS y sin carpeta romfs en el paquete: no hay respaldo.
        val bare = packWithEnv("/juegos/base.nsp", "/claves/prod.keys")
        assertNull(MountLaunchGuard.fallbackFolder(bare))
        File(bare, "romfs").mkdirs()
        assertEquals(
            File(bare, "romfs").absolutePath,
            MountLaunchGuard.fallbackFolder(bare)?.absolutePath,
        )
    }

    @Test
    fun `a valid classic backup is found even when the shared marker lies`() {
        // El clásico válido: su env.txt nombra la extracción presente. El
        // romfsAt que trae (marcador compartido reescrito por la
        // preparación montada) apunta a una carpeta que ya no está: antes
        // romfsMissing lo escondía y el guardián decía que no había
        // respaldo teniéndolo en disco.
        val romfs = tmp.newFolder("extraido")
        val classic = tmp.newFolder("Wonder-data")
        File(classic, "env.txt").writeText("DM_ROMFS=${romfs.absolutePath}\n")
        val mounted = tmp.newFolder("WonderMontado-data")
        val candidate = MountLaunchGuard.ClassicCandidate(
            classic, "0100F2C0115B6000", "", "/ya/no/esta/RomFS",
        )
        val picked = MountLaunchGuard.pickClassicBackup(
            listOf(candidate), "0100f2c0115b6000", mounted,
        )
        assertEquals(classic.absolutePath, picked?.pack?.absolutePath)
        assertEquals(
            romfs.absolutePath,
            MountLaunchGuard.classicRomfsFolder(classic, "/ya/no/esta")?.absolutePath,
        )
    }

    @Test
    fun `a classic whose romfs was pruned is not a playable backup`() {
        val classic = tmp.newFolder("Wonder-data")
        File(classic, "env.txt").writeText("DM_ROMFS=/podado/RomFS\n")
        val mounted = tmp.newFolder("WonderMontado-data")
        assertNull(
            MountLaunchGuard.pickClassicBackup(
                listOf(
                    MountLaunchGuard.ClassicCandidate(
                        classic, "0100F2C0115B6000", "", "",
                    )
                ),
                "0100F2C0115B6000", mounted,
            )
        )
        // Ni el propio paquete montado ni otro juego cuentan como respaldo.
        val romfs = tmp.newFolder("romfs-ok")
        File(mounted, "env.txt").writeText("DM_ROMFS=${romfs.absolutePath}\n")
        assertNull(
            MountLaunchGuard.pickClassicBackup(
                listOf(
                    MountLaunchGuard.ClassicCandidate(
                        mounted, "0100F2C0115B6000", "", "",
                    ),
                    MountLaunchGuard.ClassicCandidate(
                        classic, "0100000000010000", "", romfs.absolutePath,
                    ),
                ),
                "0100F2C0115B6000", mounted,
            )
        )
    }

    @Test
    fun `the classic request from the blocked screen round trips once`() {
        val dir = tmp.newFolder("nx2a")
        assertNull(MountLaunchGuard.takeClassicRequest(dir))
        assertTrue(
            MountLaunchGuard.writeClassicRequest(
                dir,
                MountLaunchGuard.ClassicRequest(
                    "0100F2C0115B6000", "Wonder", "/juegos/wonder.xci",
                ),
            )
        )
        val request = MountLaunchGuard.takeClassicRequest(dir)
        assertEquals("0100F2C0115B6000", request?.titleId)
        assertEquals("Wonder", request?.name)
        assertEquals("/juegos/wonder.xci", request?.basePath)
        // Consumido: no se reprepara en cada vuelta a la biblioteca.
        assertNull(MountLaunchGuard.takeClassicRequest(dir))
    }

    @Test
    fun `blocked text never claims there is no backup when there is one`() {
        val withBackup = MountLaunchGuard.blockedText("mount: IVFC with 7 levels", true)
        assertTrue(withBackup.contains("IVFC with 7 levels"))
        assertTrue(withBackup.contains("paquete clásico"))
        assertFalse(withBackup.contains("no hay paquete clásico de respaldo"))
        val without = MountLaunchGuard.blockedText("mount: IVFC with 7 levels", false)
        assertTrue(without.contains("no hay paquete clásico de respaldo"))
    }

    @Test
    fun `player texts are one clear Spanish line or message`() {
        assertTrue(MountLaunchGuard.classicFallbackText().contains("paquete clásico"))
        assertTrue(MountLaunchGuard.folderFallbackText().contains("carpeta extraída"))
        val text = MountLaunchGuard.failureText("mount: master hash")
        assertTrue(text.contains("pantalla negra"))
        assertTrue(text.contains("mount: master hash"))
        assertTrue(text.contains("paquete clásico"))
    }
}
