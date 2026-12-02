package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * El libro de arranques (Fase 3): un renglón por juego (por Title ID) con lo
 * que pasó en su último arranque y cuántas recuperaciones lleva seguidas.
 * Es el registro que pide la fase: qué etapa alcanzó el juego, cómo terminó,
 * qué se recuperó y qué había antes de la recuperación (para deshacerlo).
 *
 * Vive en las preferencias, en un solo objeto JSON (`lib.bootledger`, como
 * `lib.gameprofiles` de la Fase 1): una entrada por Title ID, el mapa entero
 * en memoria. Solo lo escribe el proceso principal (al lanzar, al volver de
 * un juego y al recuperar/deshacer): el proceso `:play` nunca toca las
 * preferencias, así que no hay dos procesos escribiendo lo mismo a la vez.
 *
 * La entrada es solo del juego: ni rutas, ni nombres de archivos del
 * jugador, ni claves. La línea fatal se guarda ya saneada (sin rutas, ver
 * [BootLogParser.sanitize]).
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM. Un
 * renglón viejo o roto nunca tumba a los demás (cada entrada se decodifica
 * por su cuenta y la que falla vuelve a los valores seguros de ese juego).
 */
data class BootLedgerEntry(
    val titleId: String,
    /** Cuándo se pidió el último arranque (milisegundos desde la época). */
    val lastStartedAt: Long = 0L,
    /** La última etapa alcanzada en ese arranque. */
    val lastStage: BootStage = BootStage.REQUESTED,
    /** Cómo terminó ese arranque. */
    val lastOutcome: BootOutcome = BootOutcome.UNKNOWN,
    /** Cuándo terminó (0 = sigue sin saberse). */
    val lastEndedAt: Long = 0L,
    /** Cuánto duró el arranque, de pedirlo a terminar (milisegundos). */
    val lastElapsedMs: Long = 0L,
    /** Qué clase de fallo fatal dijo el registro (NONE si no dijo ninguno). */
    val lastFatalKind: FatalKind = FatalKind.NONE,
    /** La primera línea fatal, saneada (sin rutas), o vacía. */
    val lastFatalLine: String = "",
    /** Cuándo llegó un arranque a estar listo por última vez (0 = nunca). */
    val lastReadyAt: Long = 0L,
    /** El último arranque lanzado fue en modo seguro. */
    val lastSafeMode: Boolean = false,
    /** Recuperaciones automáticas seguidas sin un arranque bueno. */
    val consecutiveRecoveries: Int = 0,
    /** Recuperaciones automáticas en total (solo informativo). */
    val totalRecoveries: Int = 0,
    /** Cuándo se hizo la última recuperación (0 = nunca). */
    val lastRecoveryAt: Long = 0L,
    /** Qué se cambió en la última recuperación (para el informe y el detalle). */
    val lastRecoveryActions: List<RecoveryAction> = emptyList(),
    /** El jugador deshizo la última recuperación: no se aplica sola otra vez. */
    val recoveryDeclined: Boolean = false,
    /** Cuándo se armó el modo seguro (0 = no armado). */
    val safeModeArmedAt: Long = 0L,
    /** El perfil que había antes de la última recuperación (para deshacerla). */
    val preRecovery: GameTechnicalProfile? = null,
) {

    /** No hay ningún arranque registrado todavía. */
    val isEmpty: Boolean get() = lastStartedAt == 0L

    /** Hay una recuperación que deshacer. */
    val canUndoRecovery: Boolean get() = preRecovery != null

    /** Este renglón con un arranque recién pedido (etapa: solicitado). */
    fun withAttempt(startedAt: Long, safeMode: Boolean): BootLedgerEntry = copy(
        lastStartedAt = startedAt,
        lastStage = BootStage.REQUESTED,
        lastOutcome = BootOutcome.UNKNOWN,
        lastEndedAt = 0L,
        lastElapsedMs = 0L,
        lastFatalKind = FatalKind.NONE,
        lastFatalLine = "",
        lastSafeMode = safeMode,
        safeModeArmedAt = 0L,
    )

    /** Este renglón con el final de su arranque (solo vale para ese arranque). */
    fun withEnd(
        startedAt: Long,
        stage: BootStage,
        outcome: BootOutcome,
        endedAt: Long,
        elapsedMs: Long,
        fatalKind: FatalKind,
        fatalLine: String,
    ): BootLedgerEntry {
        // Un final viejo no pisa un arranque nuevo: el trabajo que analiza un
        // arranque en segundo plano puede terminar después de que el jugador
        // ya lanzó el juego otra vez (ver MainActivity).
        if (lastStartedAt != 0L && lastStartedAt != startedAt) return this
        val good = outcome == BootOutcome.OK
        return copy(
            lastStage = stage,
            lastOutcome = outcome,
            lastEndedAt = endedAt,
            lastElapsedMs = elapsedMs,
            lastFatalKind = fatalKind,
            lastFatalLine = fatalLine,
            lastReadyAt = if (good) endedAt else lastReadyAt,
            // Un arranque bueno reinicia la racha (y el rechazo: el jugador
            // ya vio que con otros ajustes sí arranca).
            consecutiveRecoveries = if (good) 0 else consecutiveRecoveries,
            recoveryDeclined = if (good) false else recoveryDeclined,
        )
    }

    /** Este renglón con una recuperación aplicada (guarda lo que había antes). */
    fun withRecovery(
        preRecoveryProfile: GameTechnicalProfile,
        actions: List<RecoveryAction>,
        at: Long,
    ): BootLedgerEntry = copy(
        consecutiveRecoveries = consecutiveRecoveries + 1,
        totalRecoveries = totalRecoveries + 1,
        lastRecoveryAt = at,
        lastRecoveryActions = actions,
        preRecovery = preRecoveryProfile.copy(lastWorking = null),
    )

    /** Este renglón sin la recuperación que se deshizo (y sin volver a aplicar sola). */
    fun withoutRecovery(): BootLedgerEntry = copy(
        preRecovery = null,
        recoveryDeclined = true,
    )
}

/**
 * El renglón en JSON (un juego, un objeto): lo que guarda el repositorio por
 * Title ID. Como en la Fase 1: cada clave que falte lee su valor seguro, así
 * que un guardado viejo o incompleto nunca deja un renglón roto.
 */
object BootLedgerJson {

    fun encode(e: BootLedgerEntry): JSONObject {
        val o = JSONObject()
            .put("title", e.titleId)
            .put("started", e.lastStartedAt)
            .put("stage", e.lastStage.name)
            .put("outcome", e.lastOutcome.name)
            .put("ended", e.lastEndedAt)
            .put("elapsed", e.lastElapsedMs)
            .put("fatalKind", e.lastFatalKind.name)
            .put("fatalLine", e.lastFatalLine)
            .put("readyAt", e.lastReadyAt)
            .put("safeMode", e.lastSafeMode)
            .put("consec", e.consecutiveRecoveries)
            .put("total", e.totalRecoveries)
            .put("recAt", e.lastRecoveryAt)
            .put("recActions", JSONArray(e.lastRecoveryActions.map { it.name }))
            .put("declined", e.recoveryDeclined)
            .put("armedAt", e.safeModeArmedAt)
        e.preRecovery?.let { o.put("pre", GameTechnicalProfileJson.encodeSettings(it)) }
        return o
    }

    fun decode(o: JSONObject): BootLedgerEntry = try {
        BootLedgerEntry(
            titleId = o.optString("title", ""),
            lastStartedAt = o.optLong("started", 0L),
            lastStage = o.optString("stage", "").let {
                runCatching { BootStage.valueOf(it) }.getOrDefault(BootStage.REQUESTED)
            },
            lastOutcome = o.optString("outcome", "").let {
                runCatching { BootOutcome.valueOf(it) }.getOrDefault(BootOutcome.UNKNOWN)
            },
            lastEndedAt = o.optLong("ended", 0L),
            lastElapsedMs = o.optLong("elapsed", 0L),
            lastFatalKind = o.optString("fatalKind", "").let {
                runCatching { FatalKind.valueOf(it) }.getOrDefault(FatalKind.NONE)
            },
            lastFatalLine = o.optString("fatalLine", ""),
            lastReadyAt = o.optLong("readyAt", 0L),
            lastSafeMode = o.optBoolean("safeMode", false),
            consecutiveRecoveries = o.optInt("consec", 0).coerceAtLeast(0),
            totalRecoveries = o.optInt("total", 0).coerceAtLeast(0),
            lastRecoveryAt = o.optLong("recAt", 0L),
            lastRecoveryActions = o.optJSONArray("recActions")?.let { array ->
                val out = ArrayList<RecoveryAction>()
                for (i in 0 until array.length()) {
                    runCatching { RecoveryAction.valueOf(array.optString(i, "")) }.getOrNull()?.let { out += it }
                }
                out
            } ?: emptyList(),
            recoveryDeclined = o.optBoolean("declined", false),
            safeModeArmedAt = o.optLong("armedAt", 0L),
            preRecovery = o.optJSONObject("pre")?.let {
                runCatching { GameTechnicalProfileJson.decodeSettings(it) }.getOrNull()
            },
        )
    } catch (_: Exception) {
        BootLedgerEntry(titleId = o.optString("title", ""))
    }
}

/**
 * Los renglones de todos los juegos, en memoria (clave: Title ID). Como
 * [GameTechnicalProfileMap] (Fase 1): un JSON entero que no se entiende se lee
 * como vacío, y una entrada rota vuelve al renglón vacío de ese juego.
 */
class BootLedgerMap {

    private val entries = HashMap<String, BootLedgerEntry>()

    fun get(titleId: String): BootLedgerEntry? = entries[titleId]

    fun has(titleId: String): Boolean = entries.containsKey(titleId)

    fun put(entry: BootLedgerEntry) {
        if (entry.titleId.isEmpty()) return
        entries[entry.titleId] = entry
    }

    fun keys(): Set<String> = entries.keys.toSet()

    fun load(jsonString: String) {
        entries.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        for (key in root.keys()) {
            val entry = runCatching { root.getJSONObject(key) }.getOrNull() ?: continue
            val decoded = runCatching { BootLedgerJson.decode(entry) }.getOrNull()
                ?: BootLedgerEntry(titleId = key)
            entries[key] = decoded.copy(titleId = key)
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        entries.forEach { (key, entry) -> root.put(key, BootLedgerJson.encode(entry)) }
        return root.toString()
    }
}
