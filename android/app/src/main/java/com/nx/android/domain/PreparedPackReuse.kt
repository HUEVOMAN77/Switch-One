package com.nx.android.domain

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Retomar un paquete ya preparado sin re-portear (KYVREN, persistencia).
 *
 * Al instalar otra versión encima el paquete sigue en disco y la biblioteca
 * lo reconoce por su manifiesto; nada se juzga por versión de la app ni por
 * el sello del entorno. El veredicto de acá es el que la cola automática
 * consulta antes de encolar y antes de arrancar un trabajo de fondo:
 *
 * - [Verdict.REUSE]: el paquete está entero, jugar directo.
 * - [Verdict.HOST_ONLY]: el paquete está entero y solo falta el runtime o
 *   es de otro entorno/perfil; el lanzamiento lo reconstruye solo
 *   (rebuild-runtime), sin re-portear.
 * - [Verdict.REPREPARE]: problema estructural (manifiesto de otro juego,
 *   RomFS ausente, bundle ausente, sello que no coincide).
 *
 * El sello (preparacion.json, porter/pack_reuse.py) guarda el hash de las
 * filas de env.txt que no son del jugador, el de game.cfg, los tamaños de
 * shaders.dmsv/romfs.kvpk y el conteo de módulos. Las filas del jugador
 * (idioma, driver, interruptores: las que PackEnvStore reescribe) quedan
 * fuera del hash: cambiar el driver no invalida el paquete. Un paquete
 * viejo sin sello se juzga solo por estructura, nunca se invalida por no
 * tener un archivo nuevo. Solo integridad barata: hashear un bundle de
 * 1 GB en cada apertura sería peor que el problema; el contenido grande ya
 * lo verificó la preparación.
 *
 * Free of Android, so the tests run on the JVM.
 */
object PreparedPackReuse {

    enum class Verdict { REUSE, HOST_ONLY, REPREPARE }

    data class Result(val verdict: Verdict, val problems: List<String> = emptyList())

    const val STAMP_FILE = "preparacion.json"

    /** Las filas de env.txt que la app reescribe por el jugador (PackEnvStore). */
    val PLAYER_ENV_KEYS = setOf(
        "DM_LANG", "DM_VK_DRIVER", "DM_VK_MT_REPLAY", "DM_MENU_BUTTON",
        "DM_MOVIE_FAST", "NX2A_EXTERNAL_DISPLAY", "NX2A_DRIVER_GLOBAL",
        "NX2A_DRIVER_AUTO_APPLIED",
        // Las que la app escribe en cada arranque (TurboSettings,
        // PacingScaleSettings): jugar no invalida el paquete.
        "DM_TURBO", "DM_DYN_SCALE",
    )

    private val HOOKS = listOf(
        "libhook_impl.so", "libmain_hook.so", "libfile_redirect_hook.so",
        "libgsl_alloc_hook.so",
    )

    fun verify(
        pack: File,
        titleId: String,
        runtimeDir: File? = null,
        currentEnvStamp: String = "",
    ): Result {
        val manifest = try {
            JSONObject(File(pack, "nx2a-data.json").readText(Charsets.UTF_8))
        } catch (_: Exception) {
            return Result(Verdict.REPREPARE,
                listOf("el paquete no tiene un manifiesto legible (nx2a-data.json)"))
        }
        val manifestId = manifest.optString("title_id")
        if (!manifestId.equals(titleId, ignoreCase = true) ||
            !manifestId.matches(Regex("[0-9A-Fa-f]{16}"))
        ) {
            return Result(Verdict.REPREPARE,
                listOf("el manifiesto del paquete no nombra este juego"))
        }

        val problems = mutableListOf<String>()
        val hostProblems = mutableListOf<String>()
        val envText = try {
            File(pack, "env.txt").readText(Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        if (envText.isEmpty()) problems += "al paquete le falta env.txt"
        val rows = envText.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

        // De dónde lee rom el host: una sola fuente presente alcanza.
        val kvpk = envValue(rows, "DM_ROMFS_KVPK")
        val romfs = envValue(rows, "DM_ROMFS")
        val mount = envValue(rows, "DM_ROMFS_MOUNT")
        val containerTree = manifest.optJSONObject("romfs_container")
            ?.optString("tree")?.takeIf { it.isNotEmpty() }
        val romOk = (kvpk != null && size(File(kvpk)) > 0) ||
            (romfs != null && File(romfs).isDirectory) ||
            (mount != null && mount.split(':').filter { it.isNotEmpty() }
                .all { File(it).isFile }) ||
            (containerTree != null && File(containerTree).isDirectory) ||
            File(pack, "RomFS").isDirectory ||
            size(File(pack, "romfs.kvpk")) > 0
        if (!romOk) problems += "no se encuentra el RomFS/contenedor de este paquete"

        val modsFiles = modsFiles(pack)
        if (modsFiles == 0) problems += "al paquete le faltan los módulos reescritos (mods/)"
        if (manifest.optBoolean("shaders", false) &&
            size(File(pack, "shaders.dmsv")) == 0L
        ) problems += "al paquete le falta el bundle de shaders (shaders.dmsv)"
        if (manifest.optBoolean("universal", false) &&
            size(File(pack, "game.cfg")) == 0L
        ) problems += "al paquete universal le falta game.cfg"

        val stamp = try {
            JSONObject(File(pack, STAMP_FILE).readText(Charsets.UTF_8))
                .takeIf { it.optInt("schema", -1) == 1 }
        } catch (_: Exception) {
            null
        }
        if (stamp != null) {
            if (!stamp.optString("title_id").equals(titleId, ignoreCase = true)) {
                problems += "el sello de preparación es de otro juego"
            }
            if (stamp.optString("env_core_sha256") != sha256(envCoreText(envText))) {
                problems += "env.txt cambió desde la preparación " +
                    "(fuera de las filas del jugador)"
            }
            val cfg = File(pack, "game.cfg")
            val cfgHash = if (cfg.isFile) sha256(cfg.readBytes()) else ""
            if (stamp.optString("game_cfg_sha256") != cfgHash) {
                problems += "game.cfg cambió desde la preparación"
            }
            val sizes = stamp.optJSONObject("sizes")
            if (sizes != null) {
                for (name in listOf("shaders.dmsv", "romfs.kvpk")) {
                    if (sizes.has(name) && sizes.optLong(name, -1L) != size(File(pack, name))) {
                        problems += "$name cambió de tamaño desde la preparación"
                    }
                }
            }
            if (stamp.has("mods_files") && stamp.optInt("mods_files", -1) != modsFiles) {
                problems += "los módulos del paquete cambiaron desde la preparación"
            }
        }

        // El runtime: en el paquete (formato viejo) o en runtimes/<title ID>.
        // Que falte o sea de otro entorno no es re-portear.
        if (size(File(pack, "host/libdmhost.so")) == 0L) {
            val marker = runtimeDir?.let { dir ->
                try {
                    JSONObject(File(dir, "build.json").readText(Charsets.UTF_8))
                } catch (_: Exception) {
                    null
                }
            }
            val complete = runtimeDir != null && marker != null &&
                size(File(runtimeDir, "libdmhost.so")) > 0 &&
                HOOKS.all { size(File(runtimeDir, it)) > 0 }
            if (!complete) {
                hostProblems += "falta el runtime o su marcador: se reconstruye al jugar"
            } else {
                val markerProfile = marker!!.optString("profile_h")
                val packProfile = manifest.optString("profile_h")
                if (markerProfile.isNotEmpty() && packProfile.isNotEmpty() &&
                    markerProfile != packProfile
                ) {
                    hostProblems += "el runtime es de otra preparación: se reconstruye al jugar"
                }
                val markerEnv = marker.optString("env_stamp")
                if (markerEnv.isNotEmpty() && currentEnvStamp.isNotEmpty() &&
                    markerEnv != currentEnvStamp
                ) {
                    hostProblems += "el entorno cambió desde que se compiló el host: " +
                        "solo el host se reconstruye al jugar"
                }
            }
        }

        return when {
            problems.isNotEmpty() -> Result(Verdict.REPREPARE, problems)
            hostProblems.isNotEmpty() -> Result(Verdict.HOST_ONLY, hostProblems)
            else -> Result(Verdict.REUSE)
        }
    }

    /** env.txt sin las filas del jugador: lo que la preparación escribió. */
    fun envCoreText(text: String): String {
        val kept = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            .filter { it.startsWith("#") || keyOf(it) !in PLAYER_ENV_KEYS }
        return if (kept.isEmpty()) "" else kept.joinToString("\n") + "\n"
    }

    private fun keyOf(row: String): String =
        if ('=' in row) row.substringBefore('=').trim() else ""

    private fun envValue(rows: List<String>, key: String): String? {
        var found: String? = null
        for (row in rows) {
            if (!row.startsWith("#") && keyOf(row) == key) {
                found = row.substringAfter('=').trim()
            }
        }
        return found
    }

    private fun size(file: File): Long = try {
        if (file.isFile) file.length() else 0L
    } catch (_: Exception) {
        0L
    }

    private fun modsFiles(pack: File): Int {
        val mods = File(pack, "mods")
        if (!mods.isDirectory) return 0
        return try {
            mods.walkTopDown().count { it.isFile }
        } catch (_: Exception) {
            0
        }
    }

    private fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
