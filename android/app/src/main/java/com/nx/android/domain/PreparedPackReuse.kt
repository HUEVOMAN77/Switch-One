package com.nx.android.domain

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Retomar un paquete ya preparado sin re-portear (KYVREN, persistencia).
 *
 * Al instalar otra versión encima el paquete sigue en disco y la biblioteca
 * lo reconoce por su manifiesto; nada se juzga por versión de la app ni por
 * el sello del entorno. Regla dura (2026-12-15, Kimetsu se repreparó solo
 * tras instalar encima y comió el espacio): un paquete existente en disco
 * para un title ID NUNCA se reprepara en la cola de fondo, aunque el
 * veredicto sea REPREPARE o el estado no sea DONE. La repreparación es
 * solo la reparación explícita que Edward toca. El veredicto de acá ya no
 * decide si la cola reprepara; decide si un paquete viejo sin sello se
 * puede adoptar sellándolo ([adopt]) y qué se le dice a Edward:
 *
 * - [Verdict.REUSE]: el paquete está entero, jugar directo.
 * - [Verdict.HOST_ONLY]: el paquete está entero y solo falta el runtime o
 *   es de otro entorno/perfil; el lanzamiento lo reconstruye solo
 *   (rebuild-runtime), sin re-portear.
 * - [Verdict.REPREPARE]: problema estructural (manifiesto de otro juego,
 *   RomFS ausente, bundle ausente, sello que no coincide). Ni así se toca
 *   solo: queda como está hasta que Edward pida repararlo.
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
            val cfgHash = if (cfg.isFile) sha256File(cfg) else ""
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

    /**
     * Margen de espacio que la guarda previa a preparar exige además del
     * dump base: el piso duro anti-congelamiento (1,5 GB), el mismo que
     * vigila el porter durante toda la preparación (prep_guard.py). Con
     * 1 GB la cuenta ya consumía el margen y cualquier escritura extra
     * llevaba el almacenamiento a cero y congelaba el teléfono.
     */
    const val SPACE_MARGIN_BYTES: Long = 1536L * 1024 * 1024

    /**
     * Espacio que una preparación puede llegar a pedir: el tamaño del dump
     * base + 1,5 GB de margen. Vale igual para repreparar con paquete ya
     * existente: la extracción y el contenedor nuevo conviven con el
     * paquete viejo hasta verificar, así que no se descuenta nada.
     */
    fun neededBytes(baseBytes: Long): Long {
        val base = baseBytes.coerceAtLeast(0)
        return if (base > Long.MAX_VALUE - SPACE_MARGIN_BYTES) Long.MAX_VALUE
        else base + SPACE_MARGIN_BYTES
    }

    /**
     * El title ID que nombra el manifiesto de un paquete (en mayúsculas), o
     * null si no hay manifiesto legible o no nombra un title ID válido. Es
     * la identidad de adopción: el nombre de la carpeta no manda.
     */
    fun manifestTitleId(pack: File): String? = try {
        JSONObject(File(pack, "nx2a-data.json").readText(Charsets.UTF_8))
            .optString("title_id")
            .takeIf { it.matches(Regex("[0-9A-Fa-f]{16}")) }
            ?.uppercase()
    } catch (_: Exception) {
        null
    }

    /**
     * Adopción al abrir/encolar: escanea los `*-data` de [portsDirs] por su
     * manifiesto y devuelve los title ID (mayúsculas) que YA tienen paquete
     * en disco, aunque la biblioteca todavía no los traiga en su lista.
     * Todo paquete encontrado bloquea la repreparación automática, entero o
     * imperfecto. De paso, un paquete sin sello que verifica REUSE/HOST_ONLY
     * se adopta sellándolo ([adopt]), una sola vez por sesión y paquete
     * ([adoptAttempted] guarda las rutas ya intentadas: un REPREPARE sin
     * sello no se re-verifica en cada encolado).
     */
    fun existingPackTitleIds(
        portsDirs: List<File>,
        runtimesRoot: File? = null,
        adoptAttempted: MutableSet<String>? = null,
    ): Set<String> {
        val found = LinkedHashSet<String>()
        for (dir in portsDirs) {
            val packs = try {
                dir.listFiles()
            } catch (_: Exception) {
                null
            } ?: continue
            for (pack in packs) {
                if (!pack.isDirectory || !pack.name.endsWith("-data")) continue
                val titleId = manifestTitleId(pack) ?: continue
                found += titleId
                if (File(pack, STAMP_FILE).isFile) continue
                val path = runCatching { pack.canonicalPath }
                    .getOrDefault(pack.absolutePath)
                if (adoptAttempted != null && !adoptAttempted.add(path)) continue
                adopt(
                    pack, titleId,
                    runtimeDir = runtimesRoot?.let { File(it, titleId.lowercase()) },
                )
            }
        }
        return found
    }

    /**
     * La carpeta `*-data` de [portsDirs] cuyo manifiesto nombra [titleId],
     * o null si no hay paquete en disco para ese juego. Para Jugar desde
     * una tarjeta de carpeta cuando la biblioteca todavía no trajo el
     * paquete: se entra por el paquete adoptado, nunca se reprepara.
     */
    fun findExistingPack(portsDirs: List<File>, titleId: String): File? {
        if (!titleId.matches(Regex("[0-9A-Fa-f]{16}"))) return null
        for (dir in portsDirs) {
            val packs = try {
                dir.listFiles()
            } catch (_: Exception) {
                null
            } ?: continue
            for (pack in packs) {
                if (!pack.isDirectory || !pack.name.endsWith("-data")) continue
                if (manifestTitleId(pack).equals(titleId, ignoreCase = true)) {
                    return pack
                }
            }
        }
        return null
    }

    /**
     * Adopta un paquete viejo sin [STAMP_FILE]: si verifica REUSE u
     * HOST_ONLY, lo sella con el mismo preparacion.json que escribe
     * porter/pack_reuse.py `stamp_pack` (schema, title_id, host_key,
     * shader_key, env_stamp, env_core_sha256, game_cfg_sha256, sizes,
     * mods_files), atómico vía `.part` + rename con fsync. Un paquete
     * REPREPARE no se sella (sellar lo imperfecto lo haría pasar por
     * verificado) y un sello ya presente nunca se pisa. Las claves de
     * host/shaders que la app no conoce quedan vacías, como los defaults
     * del porter; `verify` no las juzga. Devuelve true solo si el sello
     * quedó escrito y el paquete sigue verificando con él.
     */
    fun adopt(
        pack: File,
        titleId: String,
        runtimeDir: File? = null,
        hostKey: String = "",
        shaderKey: String = "",
        envStamp: String = "",
    ): Boolean {
        if (File(pack, STAMP_FILE).exists()) return false
        val verdict = verify(pack, titleId, runtimeDir).verdict
        if (verdict == Verdict.REPREPARE) return false
        val effectiveEnvStamp = envStamp.ifBlank {
            val marker = runtimeDir?.let { File(it, "build.json") }
            try {
                if (marker == null) "" else JSONObject(
                    marker.readText(Charsets.UTF_8)
                ).optString("env_stamp")
            } catch (_: Exception) {
                ""
            }
        }
        val stamp = try {
            val envText = try {
                File(pack, "env.txt").readText(Charsets.UTF_8)
            } catch (_: Exception) {
                ""
            }
            val cfg = File(pack, "game.cfg")
            JSONObject()
                .put("schema", 1)
                .put("title_id", titleId.uppercase())
                .put("host_key", hostKey)
                .put("shader_key", shaderKey)
                .put("env_stamp", effectiveEnvStamp)
                .put("env_core_sha256", sha256(envCoreText(envText)))
                .put("game_cfg_sha256", if (cfg.isFile) sha256File(cfg) else "")
                .put(
                    "sizes", JSONObject()
                        .put("shaders.dmsv", size(File(pack, "shaders.dmsv")))
                        .put("romfs.kvpk", size(File(pack, "romfs.kvpk")))
                )
                .put("mods_files", modsFiles(pack))
        } catch (_: Exception) {
            return false
        }
        val pending = File(pack, "$STAMP_FILE.part")
        val dest = File(pack, STAMP_FILE)
        val written = stamp.toString(2) + "\n"
        try {
            FileOutputStream(pending).use { out ->
                out.write(written.toByteArray(Charsets.UTF_8))
                out.flush()
                out.channel.force(true)
            }
            if (dest.exists()) {
                pending.delete()
                return false
            }
            try {
                Files.move(pending.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                if (!pending.renameTo(dest)) {
                    pending.delete()
                    return false
                }
            }
        } catch (_: Exception) {
            runCatching { pending.delete() }
            return false
        }
        // Si algo cambió entre verificar y sellar, el sello nuevo no debe
        // convertir el paquete en REPREPARE: se retira y queda como estaba
        // (sin sello se juzga por estructura, y la cola igual no lo toca).
        if (verify(pack, titleId, runtimeDir).verdict == Verdict.REPREPARE) {
            // Solo se retira si sigue siendo el sello que acabamos de
            // escribir, nunca uno ajeno que haya aparecido en el medio.
            runCatching {
                if (dest.readText(Charsets.UTF_8) == written) dest.delete()
            }
            return false
        }
        return true
    }

    /**
     * Limpieza segura de temporales de una preparación interrumpida, al
     * abrir y sin port corriendo ([canDelete] se re-chequea antes de cada
     * borrado). Solo dos patrones exactos: `*-data.partial` en los puertos
     * (el paquete a medias de datapack) y work/<juego>/extract/…partial (la
     * extracción a medias). Nunca guardados, paquetes `*-data`,
     * contenedores ni checkpoints de shaders: ninguno matchea el patrón.
     * Un enlace simbólico se borra como enlace, sin seguirlo. Devuelve los
     * bytes realmente liberados.
     */
    fun cleanupPartials(
        portsDirs: List<File>,
        workRoot: File?,
        canDelete: () -> Boolean = { true },
    ): Long {
        val targets = LinkedHashMap<String, File>()
        fun offer(file: File) {
            val key = runCatching { file.canonicalPath }
                .getOrDefault(file.absolutePath)
            targets.putIfAbsent(key, file)
        }
        for (dir in portsDirs) {
            val entries = try {
                dir.listFiles()
            } catch (_: Exception) {
                null
            } ?: continue
            entries.filter {
                it.name.endsWith("-data.partial") &&
                    it.name.removeSuffix(".partial").length > "-data".length
            }.forEach(::offer)
        }
        if (workRoot != null) {
            val works = try {
                workRoot.listFiles()
            } catch (_: Exception) {
                null
            } ?: emptyArray()
            for (work in works) {
                if (!work.isDirectory || Files.isSymbolicLink(work.toPath())) continue
                val extract = File(work, "extract")
                if (!extract.isDirectory || Files.isSymbolicLink(extract.toPath())) continue
                val entries = try {
                    extract.listFiles()
                } catch (_: Exception) {
                    null
                } ?: continue
                entries.filter {
                    it.name.endsWith(".partial") && it.name.length > ".partial".length
                }.forEach(::offer)
            }
        }
        var freed = 0L
        for (target in targets.values) {
            if (!canDelete()) break
            val before = treeBytes(target)
            deleteTree(target)
            val after = if (target.exists() || Files.isSymbolicLink(target.toPath())) {
                treeBytes(target)
            } else {
                0L
            }
            freed += (before - after).coerceAtLeast(0)
        }
        return freed
    }

    /** Bytes de un archivo o árbol, sin seguir enlaces simbólicos. */
    private fun treeBytes(root: File): Long {
        if (Files.isSymbolicLink(root.toPath())) return 0L
        if (root.isFile) return size(root)
        if (!root.isDirectory) return 0L
        var total = 0L
        val children = try {
            root.listFiles()
        } catch (_: Exception) {
            null
        } ?: return 0L
        for (child in children) total += treeBytes(child)
        return total
    }

    /** Borra un árbol sin seguir enlaces simbólicos (el enlace cae solo). */
    private fun deleteTree(root: File) {
        try {
            if (Files.isSymbolicLink(root.toPath()) || !root.isDirectory) {
                root.delete()
                return
            }
            val children = try {
                root.listFiles()
            } catch (_: Exception) {
                null
            } ?: emptyArray()
            for (child in children) deleteTree(child)
            root.delete()
        } catch (_: Exception) {
            // Best-effort: lo que no se pudo borrar queda para la próxima.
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

    /** Hash en streaming, espejo de pack_reuse._file_sha256. */
    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
