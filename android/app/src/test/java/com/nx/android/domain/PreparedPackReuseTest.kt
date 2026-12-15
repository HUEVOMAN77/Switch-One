package com.nx.android.domain

import org.junit.Assert.assertEquals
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
}
