package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/** Persistencia: retomar lo ya porteado sin re-portear. */
class PreparedPackReuseTest {

    @get:Rule val tmp = TemporaryFolder()

    private val tid = "0100000000010000"

    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun makePack(stamp: Boolean = true, runtime: Boolean = true): Pair<File, File> {
        val root = tmp.newFolder()
        val pack = File(root, "juego-data").apply { mkdirs() }
        File(pack, "mods").mkdirs()
        File(pack, "mods/main").writeBytes(byteArrayOf(1))
        val romfs = File(root, "romfs").apply { mkdirs() }
        File(romfs, "archivo").writeBytes(byteArrayOf(1))
        File(pack, "shaders.dmsv").writeBytes("bundle".toByteArray())
        File(pack, "game.cfg").writeText("heap=1\n")
        val env = "# porter\nDM_LANG=es\nDM_ROMFS=${romfs.absolutePath}\nDM_ROMFS_ZSTD=1\n"
        File(pack, "env.txt").writeText(env)
        File(pack, "nx2a-data.json").writeText(
            """{"title_id":"$tid","name":"Juego","shaders":true,"universal":true}""")
        val runtimeDir = File(root, "runtimes/${tid.lowercase()}")
        if (runtime) {
            runtimeDir.mkdirs()
            File(runtimeDir, "libdmhost.so").writeBytes(byteArrayOf(1))
            for (hook in listOf("libhook_impl.so", "libmain_hook.so",
                    "libfile_redirect_hook.so", "libgsl_alloc_hook.so")) {
                File(runtimeDir, hook).writeBytes(byteArrayOf(1))
            }
            File(runtimeDir, "build.json").writeText(
                """{"profile_h":"","romfs":"${romfs.absolutePath}","env_stamp":"env1"}""")
        }
        if (stamp) {
            File(pack, PreparedPackReuse.STAMP_FILE).writeText(
                """{"schema":1,"title_id":"$tid","host_key":"h1","shader_key":"s1",""" +
                    """"env_stamp":"env1","env_core_sha256":"${sha(PreparedPackReuse.envCoreText(env))}",""" +
                    """"game_cfg_sha256":"${sha("heap=1\n")}",""" +
                    """"sizes":{"shaders.dmsv":6,"romfs.kvpk":0},"mods_files":1}""")
        }
        return pack to runtimeDir
    }

    @Test fun paqueteValidoSeRetoma() {
        val (pack, runtime) = makePack()
        assertEquals(PreparedPackReuse.Verdict.REUSE,
            PreparedPackReuse.verify(pack, tid, runtime, "env1").verdict)
    }

    @Test fun filasDelJugadorNoInvalidan() {
        val (pack, runtime) = makePack()
        File(pack, "env.txt").appendText("DM_VK_DRIVER=/drivers/turnip.so\nDM_MENU_BUTTON=0\n")
        assertEquals(PreparedPackReuse.Verdict.REUSE,
            PreparedPackReuse.verify(pack, tid, runtime, "env1").verdict)
    }

    @Test fun paqueteViejoSinSelloSeRetomaPorEstructura() {
        val (pack, runtime) = makePack(stamp = false)
        assertEquals(PreparedPackReuse.Verdict.REUSE,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
    }

    @Test fun sinRuntimeSoloHost() {
        val (pack, runtime) = makePack(runtime = false)
        assertEquals(PreparedPackReuse.Verdict.HOST_ONLY,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
    }

    @Test fun entornoNuevoSoloHost() {
        val (pack, runtime) = makePack()
        assertEquals(PreparedPackReuse.Verdict.HOST_ONLY,
            PreparedPackReuse.verify(pack, tid, runtime, "env2").verdict)
    }

    @Test fun gameCfgTocadoReprepara() {
        val (pack, runtime) = makePack()
        File(pack, "game.cfg").writeText("heap=2\n")
        assertEquals(PreparedPackReuse.Verdict.REPREPARE,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
    }

    @Test fun bundleAusenteReprepara() {
        val (pack, runtime) = makePack()
        File(pack, "shaders.dmsv").delete()
        assertEquals(PreparedPackReuse.Verdict.REPREPARE,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
    }

    @Test fun adoptarSellaPaqueteViejoSinSello() {
        val (pack, runtime) = makePack(stamp = false)
        assertTrue(PreparedPackReuse.adopt(pack, tid, runtime))
        val stamp = org.json.JSONObject(
            File(pack, PreparedPackReuse.STAMP_FILE).readText())
        assertEquals(1, stamp.getInt("schema"))
        assertEquals(tid, stamp.getString("title_id"))
        assertTrue(stamp.has("host_key"))
        assertTrue(stamp.has("shader_key"))
        // env_stamp sale del marcador del runtime, como el sello del porter.
        assertEquals("env1", stamp.getString("env_stamp"))
        assertEquals(sha(PreparedPackReuse.envCoreText(
            File(pack, "env.txt").readText())), stamp.getString("env_core_sha256"))
        assertEquals(sha("heap=1\n"), stamp.getString("game_cfg_sha256"))
        assertEquals(6L, stamp.getJSONObject("sizes").getLong("shaders.dmsv"))
        assertEquals(0L, stamp.getJSONObject("sizes").getLong("romfs.kvpk"))
        assertEquals(1, stamp.getInt("mods_files"))
        assertFalse(File(pack, PreparedPackReuse.STAMP_FILE + ".part").exists())
        // Sellado, sigue verificando REUSE y no se vuelve a sellar.
        assertEquals(PreparedPackReuse.Verdict.REUSE,
            PreparedPackReuse.verify(pack, tid, runtime, "env1").verdict)
        assertFalse(PreparedPackReuse.adopt(pack, tid, runtime))
    }

    @Test fun adoptarSinRuntimeSellaIgual() {
        val (pack, runtime) = makePack(stamp = false, runtime = false)
        assertEquals(PreparedPackReuse.Verdict.HOST_ONLY,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
        assertTrue(PreparedPackReuse.adopt(pack, tid, runtime))
        assertEquals(PreparedPackReuse.Verdict.HOST_ONLY,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
    }

    @Test fun adoptarNoSellaPaqueteImperfecto() {
        val (pack, runtime) = makePack(stamp = false)
        File(pack, "shaders.dmsv").delete()
        assertEquals(PreparedPackReuse.Verdict.REPREPARE,
            PreparedPackReuse.verify(pack, tid, runtime).verdict)
        assertFalse(PreparedPackReuse.adopt(pack, tid, runtime))
        assertFalse(File(pack, PreparedPackReuse.STAMP_FILE).exists())
    }

    @Test fun escaneoAdoptaPorManifiestoAunqueNoEsteEnBiblioteca() {
        val (pack, runtime) = makePack(stamp = false)
        val ports = pack.parentFile!!
        val attempted = mutableSetOf<String>()
        val found = PreparedPackReuse.existingPackTitleIds(
            listOf(ports), runtime.parentFile, attempted)
        assertEquals(setOf(tid), found)
        // La adopción de paso lo selló.
        assertTrue(File(pack, PreparedPackReuse.STAMP_FILE).isFile)
    }

    @Test fun escaneoCuentaPaqueteImperfectoComoExistente() {
        // REPREPARE igual bloquea la cola de fondo: existe en disco.
        val (pack, runtime) = makePack(stamp = false)
        File(pack, "shaders.dmsv").delete()
        val attempted = mutableSetOf<String>()
        val found = PreparedPackReuse.existingPackTitleIds(
            listOf(pack.parentFile!!), runtime.parentFile, attempted)
        assertEquals(setOf(tid), found)
        assertFalse(File(pack, PreparedPackReuse.STAMP_FILE).exists())
        // Segundo escaneo: sigue existiendo y no re-verifica para adoptar.
        val again = PreparedPackReuse.existingPackTitleIds(
            listOf(pack.parentFile!!), runtime.parentFile, attempted)
        assertEquals(setOf(tid), again)
        assertEquals(1, attempted.size)
    }

    @Test fun manifiestoMandaSobreNombreDeCarpeta() {
        val (pack, _) = makePack(stamp = false)
        assertEquals(tid, PreparedPackReuse.manifestTitleId(pack))
        val sinManifiesto = File(pack.parentFile, "otro-data").apply { mkdirs() }
        assertNull(PreparedPackReuse.manifestTitleId(sinManifiesto))
    }

    @Test fun buscarPaqueteExistentePorManifiesto() {
        val (pack, _) = makePack(stamp = false)
        assertEquals(pack, PreparedPackReuse.findExistingPack(
            listOf(pack.parentFile!!), tid.lowercase()))
        assertNull(PreparedPackReuse.findExistingPack(
            listOf(pack.parentFile!!), "0100000000020000"))
        assertNull(PreparedPackReuse.findExistingPack(
            listOf(pack.parentFile!!), "no-es-un-title-id"))
    }

    @Test fun limpiezaSoloTemporalesExactos() {
        val root = tmp.newFolder()
        val ports = File(root, "ports").apply { mkdirs() }
        val work = File(root, "work").apply { mkdirs() }
        // Temporales que sí caen.
        val packPartial = File(ports, "juego-data.partial").apply { mkdirs() }
        File(packPartial, "env.txt").writeBytes(ByteArray(100))
        val extract = File(work, "0100000000010000_build/extract").apply { mkdirs() }
        File(extract, "v0.partial").apply { mkdirs() }
        File(extract, "v0.partial/RomFS.bin").writeBytes(ByteArray(50))
        File(extract, "suelto.partial").writeBytes(ByteArray(10))
        // Lo que nunca se toca: paquete, guardados, contenedor, checkpoint.
        val pack = File(ports, "juego-data").apply { mkdirs() }
        File(pack, "romfs.kvpk").writeBytes(ByteArray(70))
        File(pack, "saves").mkdirs()
        File(pack, "saves/partida").writeBytes(ByteArray(30))
        File(extract, "v0").mkdirs()
        File(extract, "v0/RomFS.bin").writeBytes(ByteArray(60))
        val checkpoint = File(work, "0100000000010000_build/android").apply { mkdirs() }
        File(checkpoint, "shaders.dmsv.partial").writeBytes(ByteArray(40))
        val freed = PreparedPackReuse.cleanupPartials(listOf(ports), work)
        assertEquals(160L, freed)
        assertFalse(packPartial.exists())
        assertFalse(File(extract, "v0.partial").exists())
        assertFalse(File(extract, "suelto.partial").exists())
        assertTrue(File(pack, "romfs.kvpk").isFile)
        assertTrue(File(pack, "saves/partida").isFile)
        assertTrue(File(extract, "v0/RomFS.bin").isFile)
        assertTrue(File(checkpoint, "shaders.dmsv.partial").isFile)
    }

    @Test fun limpiezaNoBorraSiHayPortCorriendo() {
        val root = tmp.newFolder()
        val ports = File(root, "ports").apply { mkdirs() }
        val packPartial = File(ports, "juego-data.partial").apply { mkdirs() }
        File(packPartial, "env.txt").writeBytes(ByteArray(100))
        val freed = PreparedPackReuse.cleanupPartials(listOf(ports), null) { false }
        assertEquals(0L, freed)
        assertTrue(packPartial.isDirectory)
    }

    @Test fun espacioNecesarioEsBaseMasPisoAntiCongelamiento() {
        // Piso duro de 1,5 GB: el mismo que vigila el porter durante
        // toda la preparación (prep_guard.py FLOOR_FREE_BYTES).
        val gb = 1024L * 1024 * 1024
        val piso = 1536L * 1024 * 1024
        assertEquals(piso, PreparedPackReuse.neededBytes(0))
        assertEquals(2 * gb + piso, PreparedPackReuse.neededBytes(2 * gb))
        assertEquals(piso, PreparedPackReuse.neededBytes(-5))
    }
}
