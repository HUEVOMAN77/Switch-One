package com.nx.android.data

import java.io.File

/**
 * The game's runtime log: the host writes its whole stderr into `log.txt` in the game's data pack
 * (front_player.c's host_start_common), and the run before it into `log.prev.txt` — the host renames the log
 * at every start, so a crash's backtrace is in the one before the last. The app's own runtime rebuild for
 * that pack goes into `rebuild.log`. The app shares those as a bundle: the device's facts, the game's facts
 * and the logs.
 */
object GameLog {

    /** the host's log in the data pack: the last run */
    const val FILE = "log.txt"

    /** the run before that (the host renames the log at every start) */
    const val PREV_FILE = "log.prev.txt"

    /** the app's own log of the runtime rebuild it did for this pack (the newest attempt) */
    const val REBUILD_FILE = "rebuild.log"

    /** the run summary (Fase 0): what the host measured in the last run, beside the log */
    const val SUMMARY_FILE = "run-summary.json"

    /** the run before that (the host rotates it at every start, like the log) */
    const val PREV_SUMMARY_FILE = "run-summary.prev.json"

    /** the log of the last run in that pack, or null when the game has never run */
    fun inPack(pack: File): File? = File(pack, FILE).takeIf { it.isFile }

    /** the log of the run before the last one: a crash's backtrace is in here */
    fun previousInPack(pack: File): File? = File(pack, PREV_FILE).takeIf { it.isFile }

    /** the log of the last runtime rebuild, or null when this pack never needed one */
    fun rebuildInPack(pack: File): File? = File(pack, REBUILD_FILE).takeIf { it.isFile }

    /** the shader stage's logs: shared even when empty (see [stageLogs]) */
    val SHADER_STAGE_LOGS = setOf(
        "shader_split.log", "android_shaders.log", "android_shaders_capture.log",
        "shaders-etapa.log", "etapa-actual.txt",
    )

    /** the name the shared bundle carries: the game's own name, safe in a file name */
    fun shareName(game: String): String = "${SaveBackup.sanitize(game).ifEmpty { "game" }}-log.zip"

    /** The game's own facts for the bundle (the game, its identity, the version it was built at) */
    fun facts(game: String, titleId: String, version: String, status: String): String =
        "game: $game\ntitle id: $titleId\nversion: $version\nprofile status: $status\n"

    /**
     * The logs in that pack: the last run, the run before it, and the runtime rebuild the app did for it.
     *
     * The rebuild belongs to the game, not to the app: a game that failed to start after a rebuild has no
     * host log at all, and that rebuild is the only thing that says why.
     */
    fun logs(pack: File): List<Pair<String, File>> = listOfNotNull(
        inPack(pack)?.let { FILE to it },
        previousInPack(pack)?.let { PREV_FILE to it },
        rebuildInPack(pack)?.let { REBUILD_FILE to it },
        File(pack, SUMMARY_FILE).takeIf { it.isFile }?.let { SUMMARY_FILE to it },
        File(pack, PREV_SUMMARY_FILE).takeIf { it.isFile }?.let { PREV_SUMMARY_FILE to it },
        // El marcador del guardián de montaje: el motivo del lector, en el
        // paquete, para que el registro compartido lo lleve siempre.
        File(pack, "kyvren-montaje-fallo.txt").takeIf { it.isFile }
            ?.let { "kyvren-montaje-fallo.txt" to it },
    )

    /**
     * The porter's stage logs of this game (<work>/<title ID>_build/logs):
     * where a preparation that stopped (Ori en «rewrite») left its reason.
     * A game with no pack yet has no host log, but it has these.
     */
    fun stageLogs(workRoot: File, titleId: String): List<Pair<String, File>> {
        if (titleId.isBlank()) return emptyList()
        val folders = listOf(
            File(workRoot, "${titleId.uppercase()}_build"),
            File(workRoot, "${titleId.lowercase()}_build"),
        ).distinctBy { it.absolutePath }
        val out = mutableListOf<Pair<String, File>>()
        for (folder in folders) {
            val logs = File(folder, "logs")
            // Los logs de la etapa de shaders viajan aunque estén vacíos: un
            // android_shaders.log de 0 bytes prueba que la etapa arrancó y
            // murió antes de su primera línea, y sin el archivo el registro
            // compartido no decía ni eso (2026-12-15).
            val files = logs.listFiles()
                ?.filter { it.isFile && (it.length() > 0 || it.name in SHADER_STAGE_LOGS) }
                ?.sortedBy { it.name } ?: continue
            for (f in files) out.add("stage-logs/${folder.name}/${f.name}" to f)
        }
        return out
    }

    /**
     * The bundle in dest: the device, the game and the logs of that pack.
     * Null when the pack has no log at all: there is nothing to share.
     *
     * @param device the device's and the app's own facts as text
     * @param game the game's own name (the bundle's file name carries it)
     * @param facts the game's own facts as text
     */
    fun bundle(device: String, game: String, facts: String, pack: File, dest: File): File? =
        LogBundle.gameBundle(device, facts, logs(pack), dest, shareName(game))

    /**
     * The bundle of a visible failure: always a file. The pack's logs and
     * run summary when there is a pack, the porter's stage logs of this
     * game, the app's own log, and the failure's reason as motivo.txt.
     * [pack] may be null (the game never got prepared) and [workRoot] may
     * not exist: the zip still carries device, game and reason.
     */
    fun failureBundle(
        device: String,
        game: String,
        facts: String,
        reason: String,
        pack: File?,
        workRoot: File?,
        titleId: String,
        dest: File,
    ): File? {
        val logs = mutableListOf<Pair<String, File>>()
        if (pack != null) logs += logs(pack)
        if (workRoot != null) logs += stageLogs(workRoot, titleId)
        AppLog.logFile()?.takeIf { it.isFile && it.length() > 0 }
            ?.let { logs += "app-log.txt" to it }
        return LogBundle.failureBundle(device, facts, reason, logs, dest, shareName(game))
    }
}
