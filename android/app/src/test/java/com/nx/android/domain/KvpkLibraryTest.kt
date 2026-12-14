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
 * Paquete comprimido propio (KVPK): detección por env/manifiesto/archivo
 * con tamaño real, estado «Listo · comprimido», decisión del guardián de
 * lanzamiento y evidencia de la comprobación previa con huella. Puro
 * Kotlin: corre en la JVM, sin dumps reales (el .kvpk es un archivo
 * sintético; la validez profunda la comprueba el host al jugar).
 */
class KvpkLibraryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun packWithKvpk(bytes: Int = 2048): File {
        val pack = tmp.newFolder()
        val kvpk = File(pack, KvpkLibrary.FILE_NAME)
        kvpk.writeBytes(ByteArray(bytes) { 7 })
        File(pack, "env.txt").writeText(
            "DM_LANG=es\n${KvpkLibrary.ENV_KEY}=${kvpk.absolutePath}\n"
        )
        return pack
    }

    @Test
    fun `a pack with env and kvpk is ready with its real size`() {
        val pack = packWithKvpk(3 * 1024 * 1024)
        val info = KvpkLibrary.detect(pack)
        assertEquals(KvpkLibrary.Kind.READY, info.kind)
        assertEquals(3L * 1024 * 1024, info.bytes)
        assertEquals("Listo · comprimido · 3 MB", KvpkLibrary.statusText(info))
    }

    @Test
    fun `a relative env path resolves against the pack`() {
        val pack = tmp.newFolder()
        File(pack, KvpkLibrary.FILE_NAME).writeBytes(ByteArray(10) { 1 })
        File(pack, "env.txt").writeText("${KvpkLibrary.ENV_KEY}=romfs.kvpk\n")
        val info = KvpkLibrary.detect(pack)
        assertTrue(info.ready)
        assertEquals(10L, info.bytes)
    }

    @Test
    fun `the file inside the pack alone is detected`() {
        val pack = tmp.newFolder()
        File(pack, KvpkLibrary.FILE_NAME).writeBytes(ByteArray(42) { 1 })
        val info = KvpkLibrary.detect(pack)
        assertTrue(info.ready)
        assertEquals(42L, info.bytes)
    }

    @Test
    fun `the manifest path is used when env has no row`() {
        val pack = tmp.newFolder()
        val outside = File(tmp.newFolder("work"), "romfs.kvpk")
        outside.writeBytes(ByteArray(99) { 1 })
        val info = KvpkLibrary.detect(pack, outside.absolutePath)
        assertTrue(info.ready)
        assertEquals(99L, info.bytes)
    }

    @Test
    fun `declared but missing or empty is broken with an exact reason`() {
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText(
            "${KvpkLibrary.ENV_KEY}=${File(pack, "romfs.kvpk").absolutePath}\n"
        )
        val missing = KvpkLibrary.detect(pack)
        assertEquals(KvpkLibrary.Kind.BROKEN, missing.kind)
        assertTrue(missing.reason!!.contains("ya no está"))
        assertEquals("Comprimido · no se puede leer", KvpkLibrary.statusText(missing))

        File(pack, KvpkLibrary.FILE_NAME).writeBytes(ByteArray(0))
        val empty = KvpkLibrary.detect(pack)
        assertEquals(KvpkLibrary.Kind.BROKEN, empty.kind)
        assertTrue(empty.reason!!.contains("vacío"))
    }

    @Test
    fun `a classic pack has no compressed state`() {
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText("DM_ROMFS=/work/extract/RomFS\n")
        val info = KvpkLibrary.detect(pack)
        assertEquals(KvpkLibrary.Kind.NONE, info.kind)
        assertNull(KvpkLibrary.statusText(info))
    }

    @Test
    fun `a verified NXZR container pack is ready, not a failed preparation`() {
        // FighterZ 2026-12-14: pedir contenedor produce NXZR, no
        // romfs.kvpk; sin reconocerlo la UI decía «No se pudo preparar
        // el contenedor» sobre un paquete entero.
        val pack = tmp.newFolder()
        val tree = File(tmp.newFolder("work"), "romfs_nxzr/v0")
        tree.mkdirs()
        File(pack, "env.txt").writeText(
            "DM_ROMFS=${tree.absolutePath}\nDM_ROMFS_ZSTD=1\n"
        )
        File(pack, "nx2a-data.json").writeText(
            "{\"romfs_container\": {\"tree\": \"${tree.absolutePath}\", " +
                "\"bytes\": 1234567}}"
        )
        val info = KvpkLibrary.detect(pack)
        assertTrue(info.ready)
        assertTrue(info.compressed)
        assertEquals(1234567L, info.bytes)
    }

    @Test
    fun `a declared NXZR container whose tree is gone is broken`() {
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText(
            "DM_ROMFS=${File(tmp.root, "gone").absolutePath}\nDM_ROMFS_ZSTD=1\n"
        )
        val info = KvpkLibrary.detect(pack)
        assertEquals(KvpkLibrary.Kind.BROKEN, info.kind)
        assertTrue(info.reason!!.contains("ya no está"))
    }

    @Test
    fun `the guard plays direct without a known failure`() {
        val info = KvpkLibrary.detect(packWithKvpk())
        assertEquals(
            KvpkLibrary.LaunchDecision.PLAY_COMPRESSED,
            KvpkLibrary.decide(info, null, hasClassicBackup = false, hasFolderFallback = false),
        )
    }

    @Test
    fun `the guard falls to the classic backup then the folder then blocks`() {
        val info = KvpkLibrary.detect(packWithKvpk())
        val failure = "kvpk: bloque corrupto"
        assertEquals(
            KvpkLibrary.LaunchDecision.PLAY_CLASSIC_BACKUP,
            KvpkLibrary.decide(info, failure, hasClassicBackup = true, hasFolderFallback = true),
        )
        assertEquals(
            KvpkLibrary.LaunchDecision.PLAY_FOLDER_FALLBACK,
            KvpkLibrary.decide(info, failure, hasClassicBackup = false, hasFolderFallback = true),
        )
        assertEquals(
            KvpkLibrary.LaunchDecision.BLOCKED,
            KvpkLibrary.decide(info, failure, hasClassicBackup = false, hasFolderFallback = false),
        )
    }

    @Test
    fun `a broken kvpk blocks even without a recorded failure`() {
        val pack = tmp.newFolder()
        File(pack, "env.txt").writeText("${KvpkLibrary.ENV_KEY}=romfs.kvpk\n")
        val info = KvpkLibrary.detect(pack)
        assertEquals(
            KvpkLibrary.LaunchDecision.BLOCKED,
            KvpkLibrary.decide(info, null, hasClassicBackup = false, hasFolderFallback = false),
        )
        assertEquals(
            KvpkLibrary.LaunchDecision.PLAY_CLASSIC_BACKUP,
            KvpkLibrary.decide(info, null, hasClassicBackup = true, hasFolderFallback = false),
        )
    }

    @Test
    fun `recorded failure is known until the kvpk or the host changes`() {
        val pack = packWithKvpk()
        val info = KvpkLibrary.detect(pack)
        val host = File(tmp.newFolder(), "libdmhost.so").apply {
            writeBytes(ByteArray(8) { 1 })
        }
        assertNull(KvpkLibrary.knownFailure(pack, info, host.absolutePath))
        KvpkLibrary.recordFailure(pack, info.file!!, host.absolutePath, "kvpk: hash")
        assertEquals(
            "kvpk: hash",
            KvpkLibrary.knownFailure(pack, info, host.absolutePath),
        )
        // Otro host (lector actualizado): la evidencia vieja no condena.
        val newerHost = File(tmp.newFolder(), "libdmhost.so").apply {
            writeBytes(ByteArray(9) { 1 })
        }
        assertNull(KvpkLibrary.knownFailure(pack, info, newerHost.absolutePath))
        // KVPK rehecho (otro tamaño): tampoco.
        info.file!!.writeBytes(ByteArray(4096) { 3 })
        val redone = KvpkLibrary.detect(pack)
        assertNull(KvpkLibrary.knownFailure(pack, redone, host.absolutePath))
        // Probar de nuevo olvida la evidencia.
        KvpkLibrary.recordFailure(pack, redone.file!!, host.absolutePath, "kvpk: hash")
        KvpkLibrary.clearFailure(pack)
        assertNull(KvpkLibrary.knownFailure(pack, redone, host.absolutePath))
    }

    @Test
    fun `the ok marker matches only the same kvpk and host`() {
        val pack = packWithKvpk()
        val info = KvpkLibrary.detect(pack)
        assertFalse(KvpkLibrary.okMatches(pack, info.file!!, "/host/libdmhost.so"))
        KvpkLibrary.recordOk(pack, info.file!!, "/host/libdmhost.so")
        assertTrue(KvpkLibrary.okMatches(pack, info.file!!, "/host/libdmhost.so"))
        assertFalse(KvpkLibrary.okMatches(pack, info.file!!, "/otro/libdmhost.so"))
        // Registrar un fallo borra el OK, y al revés.
        KvpkLibrary.recordFailure(pack, info.file!!, "/host/libdmhost.so", "kvpk: hash")
        assertFalse(KvpkLibrary.okMatches(pack, info.file!!, "/host/libdmhost.so"))
        assertEquals(
            "kvpk: hash",
            KvpkLibrary.knownFailure(pack, info, "/host/libdmhost.so"),
        )
    }

    @Test
    fun `recovered bytes are exact and never negative in the notice`() {
        val gb = 1024L * 1024 * 1024
        assertEquals(2 * gb, KvpkLibrary.recoveredBytes(5 * gb, 3 * gb))
        assertEquals(0L, KvpkLibrary.recoveredBytes(3 * gb, 5 * gb))
        val estimate = KvpkLibrary.estimateText(5 * gb)
        assertTrue(estimate.contains("5 GB"))
        assertTrue(estimate.contains("exacta"))
    }

    @Test
    fun `blocked texts carry the exact reason and the classic way out`() {
        val withBackup = KvpkLibrary.blockedText("kvpk: bloque 12", true)
        assertTrue(withBackup.contains("kvpk: bloque 12"))
        assertTrue(withBackup.contains("paquete clásico de respaldo"))
        assertFalse(withBackup.contains("no hay paquete clásico de respaldo"))
        val without = KvpkLibrary.blockedText("kvpk: bloque 12", false)
        assertTrue(without.contains("no hay paquete clásico de respaldo"))
        assertTrue(without.contains("pantalla negra"))
        assertTrue(without.contains("guardados"))
        assertTrue(KvpkLibrary.classicFallbackText().contains("paquete clásico"))
        assertTrue(KvpkLibrary.folderFallbackText().contains("carpeta extraída"))
    }

    @Test
    fun `a compressed pack is not a classic backup`() {
        val romfs = tmp.newFolder("extraido")
        val compressed = tmp.newFolder("Wonder-data")
        val kvpk = File(compressed, KvpkLibrary.FILE_NAME)
        kvpk.writeBytes(ByteArray(16) { 1 })
        // Aunque su carpeta extraída siga presente, caer a él sería caer
        // al mismo KVPK que falló.
        File(compressed, "env.txt").writeText(
            "DM_ROMFS=${romfs.absolutePath}\n" +
                "${KvpkLibrary.ENV_KEY}=${kvpk.absolutePath}\n"
        )
        val current = tmp.newFolder("WonderComprimido-data")
        assertNull(
            MountLaunchGuard.pickClassicBackup(
                listOf(
                    MountLaunchGuard.ClassicCandidate(
                        compressed, "0100F2C0115B6000", "", romfs.absolutePath,
                    )
                ),
                "0100F2C0115B6000", current,
            )
        )
    }

    @Test
    fun `a classic request from a compressed block round trips without a base`() {
        val dir = tmp.newFolder("nx2a")
        assertTrue(
            MountLaunchGuard.writeClassicRequest(
                dir,
                MountLaunchGuard.ClassicRequest(
                    "0100F2C0115B6000", "Wonder", "", fromCompressed = true,
                ),
            )
        )
        val request = MountLaunchGuard.takeClassicRequest(dir)
        assertEquals("0100F2C0115B6000", request?.titleId)
        assertEquals("", request?.basePath)
        assertTrue(request!!.fromCompressed)
        assertNull(MountLaunchGuard.takeClassicRequest(dir))
    }
}
