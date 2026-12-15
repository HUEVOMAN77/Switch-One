package com.nx.android.data

import android.content.Context
import com.nx.android.data.drivers.DriverFallbackStore
import com.nx.android.data.playback.PackEnvStore
import com.nx.android.domain.DrsPolicy
import com.nx.android.domain.RunSummary
import com.nx.android.domain.StubFix
import java.io.File
import java.io.RandomAccessFile

/**
 * El lado de archivos del bucle stub→arreglo (Sistema Dual, Fase 5): lee
 * del paquete lo que la tarjeta muestra (run-summary, registro, notas de
 * game.cfg, líneas ya aprobadas) y guarda la línea que el jugador aprobó
 * en `universal-user.tsv` dentro del paquete. El porter lee ese archivo
 * del paquete anterior al repreparar, valida cada línea contra
 * settings.tsv y el tope de 3, la aplica y la escribe de vuelta en el
 * paquete nuevo: la línea sobrevive a la repreparación sin tocar los
 * guardados, que viven por title ID fuera del paquete.
 */
object StubFixStore {

    data class Snapshot(
        val summary: RunSummary?,
        val logText: String,
        /** Las que cuentan para el tope: tabla aplicada + aprobadas por el jugador. */
        val existing: List<StubFix.Line>,
        val userLines: List<StubFix.Line>,
        val driverMarker: String?,
        val manualDriverRow: String?,
        val fpsTarget: Int?,
    )

    private const val LOG_TAIL_BYTES = 64L * 1024

    fun read(pack: File, titleId: String): Snapshot {
        val summary = listOf(RunSummary.FILE, RunSummary.PREV_FILE)
            .firstNotNullOfOrNull { name ->
                File(pack, name).takeIf { it.isFile }
                    ?.let { runCatching { RunSummary.parse(it.readText()) }.getOrNull() }
            }
        val logText = tail(File(pack, GameLog.FILE)) + tail(File(pack, GameLog.PREV_FILE))
        val userLines = File(pack, StubFix.USER_FILE).takeIf { it.isFile }
            ?.let { runCatching { StubFix.parseUserFile(it.readText(), titleId) }.getOrNull() }
            ?: emptyList()
        val tableLines = File(pack, "game.cfg").takeIf { it.isFile }
            ?.let { runCatching { StubFix.appliedTableLines(it.readText()) }.getOrNull() }
            ?: emptyList()
        // Una línea del jugador que repite la de la tabla cuenta una vez.
        val existing = tableLines + userLines.filter { user ->
            tableLines.none { it.kind == user.kind && it.key == user.key }
        }
        return Snapshot(
            summary = summary,
            logText = logText,
            existing = existing,
            userLines = userLines,
            driverMarker = runCatching { PackEnvStore.driverAuto(pack) }.getOrNull(),
            manualDriverRow = runCatching { PackEnvStore.current(pack).second }.getOrNull(),
            fpsTarget = settingsValue(pack, "fps_target")?.toIntOrNull(),
        )
    }

    /**
     * Guarda la propuesta aprobada: se valida de nuevo aquí (la pantalla
     * ya validó, pero el archivo manda) y solo entonces se escribe,
     * atómico. Devuelve el veredicto para decirlo en pantalla.
     */
    fun saveProposal(pack: File, titleId: String, proposal: StubFix.Proposal): StubFix.Verdict {
        val snapshot = read(pack, titleId)
        val verdict = StubFix.validate(titleId, snapshot.existing, proposal)
        if (verdict != StubFix.Verdict.Ok) return verdict
        val lines = snapshot.userLines + proposal.line
        val file = File(pack, StubFix.USER_FILE)
        val tmp = File(pack, StubFix.USER_FILE + ".new")
        tmp.writeText(StubFix.userFileText(titleId, lines), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(StubFix.userFileText(titleId, lines), Charsets.UTF_8)
            tmp.delete()
        }
        return StubFix.Verdict.Ok
    }

    /**
     * «Se ve mal» (KYVREN 1.2, Fase 1): apaga la resolución adaptativa en
     * este juego. Reemplaza cualquier línea DRS anterior del jugador (no la
     * duplica ni gasta otra del tope de 3), guarda `DM_DRS=off` en
     * `universal-user.tsv` para que sobreviva a la repreparación y lo aplica
     * ya mismo a `env.txt`: al próximo arranque la escala va a 1.0. Los
     * guardados, por title ID fuera del paquete, no se tocan.
     */
    fun saveDrsOff(pack: File, titleId: String): StubFix.Verdict {
        val snapshot = read(pack, titleId)
        val proposal = DrsPolicy.seVeMalProposal()
        val verdict = StubFix.validate(
            titleId, DrsPolicy.withoutDrsLines(snapshot.existing), proposal,
        )
        if (verdict != StubFix.Verdict.Ok) return verdict
        val lines = DrsPolicy.withoutDrsLines(snapshot.userLines) + proposal.line
        val file = File(pack, StubFix.USER_FILE)
        val tmp = File(pack, StubFix.USER_FILE + ".new")
        tmp.writeText(StubFix.userFileText(titleId, lines), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(StubFix.userFileText(titleId, lines), Charsets.UTF_8)
            tmp.delete()
        }
        applyDirect(pack, proposal.line)
        return StubFix.Verdict.Ok
    }

    /**
     * Aplica la línea ya mismo sobre el paquete, para el caso en que no
     * hay archivo del juego para repreparar: `env` va a env.txt y `cfg` a
     * game.cfg, que el host lee al arrancar. `sdk` no se puede: su NRO se
     * conserva al repreparar, así que devuelve false y la pantalla lo dice.
     */
    fun applyDirect(pack: File, line: StubFix.Line): Boolean = when (line.kind) {
        "env" -> replaceRow(File(pack, "env.txt"), line.value)
        "cfg" -> File(pack, "game.cfg").takeIf { it.isFile }
            ?.let { replaceRow(it, line.value) } ?: false
        else -> false
    }

    /** Quita la elección manual de driver para que la regla automática mande al arrancar. */
    fun clearManualDriver(pack: File) = setManualDriver(pack, null)

    /**
     * La fila de driver de este juego, tal cual está en env.txt: null es
     * automático (KYVREN elige el Turnip de la GPU al arrancar), "" es el
     * driver del sistema elegido a propósito, y una ruta es el driver que
     * el jugador eligió. La elección manual gana siempre sobre el
     * automático (AutoDriver.decide), así que esto es todo lo que la
     * pantalla necesita leer y escribir.
     */
    fun manualDriver(pack: File): String? = PackEnvStore.current(pack).second

    /** La fila actual la puso el driver universal, no una elección de este juego. */
    fun manualDriverIsGlobal(pack: File): Boolean = PackEnvStore.driverGlobalApplied(pack)

    /** La fila actual la puso el automático, no una elección de este juego. */
    fun manualDriverIsAuto(pack: File): Boolean = PackEnvStore.driverAutoApplied(pack)

    /**
     * El motivo guardado del último respaldo de driver de este juego
     * (DriverFallback), en español, o vacío si nunca falló uno.
     */
    fun driverFallbackReason(pack: File): String =
        runCatching { DriverFallbackStore.readRecord(pack).reason }.getOrDefault("")

    /**
     * Fija el driver de este juego (null = automático, "" = sistema, ruta =
     * ese driver). Elegir a mano un driver que ya había cerrado este juego
     * lo saca de los fallados: es una decisión explícita de probarlo otra
     * vez, con el respaldo detrás. Elegir automático o sistema no borra
     * los fallados: el automático sigue sin reelegir solo el que falló.
     */
    fun setManualDriver(pack: File, driver: String?) {
        val lang = PackEnvStore.current(pack).first
        PackEnvStore.set(pack, lang, driver)
        if (!driver.isNullOrBlank()) {
            runCatching { DriverFallbackStore.clearFailed(pack, driver) }
        }
    }

    /**
     * Los casos conocidos que calzan con este juego, de la base que ya
     * viaja en la app (`case-index.tsv` del asistente): filas cuyo ID es
     * este título, recortadas a lo que sirve para proponer. Sin casos,
     * texto vacío: no se inventa ninguno.
     */
    fun cases(context: Context, titleId: String): String = runCatching {
        val path = "nx2a/agent/dot-agents/skills/port-failures/references/case-index.tsv"
        val rows = mutableListOf<String>()
        context.assets.open(path).bufferedReader().useLines { lines ->
            val header = lines.firstOrNull()?.split('\t') ?: return@useLines
            val gameAt = header.indexOf("game")
            val idsAt = header.indexOf("ids")
            val switchesAt = header.indexOf("switches")
            val titleAt = header.indexOf("title")
            val summaryAt = header.indexOf("summary")
            for (raw in lines) {
                if (rows.size >= 3) break
                val parts = raw.split('\t')
                val ids = parts.getOrNull(idsAt).orEmpty()
                if (!ids.contains(titleId, ignoreCase = true)) continue
                rows += listOf(
                    parts.getOrNull(gameAt).orEmpty(),
                    parts.getOrNull(switchesAt).orEmpty(),
                    parts.getOrNull(titleAt).orEmpty(),
                    parts.getOrNull(summaryAt).orEmpty().take(300),
                ).filter { it.isNotBlank() }.joinToString(" · ")
            }
        }
        rows.joinToString("\n") { "- $it" }
    }.getOrDefault("")

    private fun tail(file: File): String {
        if (!file.isFile) return ""
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                val from = maxOf(0L, len - LOG_TAIL_BYTES)
                raf.seek(from)
                val buf = ByteArray((len - from).toInt())
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    private fun settingsValue(pack: File, key: String): String? {
        val file = File(pack, "settings.txt")
        if (!file.isFile) return null
        var value: String? = null
        runCatching {
            file.readLines().forEach { line ->
                val k = line.substringBefore('=').trim()
                if (k == key) value = line.substringAfter('=', "").trim()
            }
        }
        return value
    }

    /** Reemplaza la fila de esa clave (o la agrega al final), atómico, sin tocar el resto. */
    private fun replaceRow(file: File, row: String): Boolean = runCatching {
        val key = row.substringBefore('=')
        val rest = (if (file.isFile) file.readText().split('\n') else emptyList())
            .map { it.trimEnd('\r') }
            .filter { it.isNotEmpty() && it.substringBefore('=').trim() != key }
        val body = (rest + row + "").joinToString("\n")
        val tmp = File(file.parentFile, file.name + ".new")
        tmp.writeText(body, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(body, Charsets.UTF_8)
            tmp.delete()
        }
        true
    }.getOrDefault(false)
}
