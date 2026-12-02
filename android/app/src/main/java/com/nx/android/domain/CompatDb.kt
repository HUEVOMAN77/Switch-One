package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * La base local de compatibilidad (Fase 4 de "Fases 1 a 10"): un registro
 * por juego (por Title ID) con lo que pasó la última vez que se probó en
 * ESTE teléfono.
 *
 * No es otra copia del libro de arranques ni del perfil técnico: los UNE.
 * El libro ([BootLedgerEntry] de la Fase 3 anterior) ya guarda la etapa, el
 * resultado, el tiempo y la clase de fallo del último arranque, y el perfil
 * ([GameTechnicalProfile] de la Fase 1) ya guarda la última configuración
 * que funcionó (`lastWorking`). Esta base no copia ninguno de los dos: el
 * registro guarda solo lo que ninguno guarda, y apunta a los dos por el
 * Title ID y por el arranque que describe:
 *
 * - [CompatDbEntry.bootStartedAt] es la clave de unión: el arranque del
 *   libro que describe este registro. Si el libro trae otro arranque
 *   ([BootLedgerEntry.lastStartedAt] distinto), el registro es de un
 *   arranque anterior y hay que volver a derivarlo ([CompatDb.derive]).
 * - El resultado ([CompatDbOutcome]) es información nueva: el libro dice
 *   "se cerró en sombreadores", la base dice "cierre durante shaders".
 * - La GPU ([CompatDbEntry.gpu]) es nueva por juego: las capacidades del
 *   teléfono ([DeviceCapabilities]) son del teléfono, no de cada juego.
 * - El preajuste usado, la versión del juego y el tiempo de arranque son
 *   una foto fechada de ese intento: el perfil puede cambiar después y el
 *   libro se sobrescribe con el próximo arranque; la foto queda.
 * - Las incidencias gráficas ([CompatGraphicsIssue]) son nuevas: las anota
 *   el jugador, el libro no las conoce.
 * - La última configuración que funcionó NO se copia: el registro guarda
 *   solo su preajuste en el momento del registro
 *   ([CompatDbEntry.lastWorkingPreset], un apunte fechado). La que vale es
 *   la del perfil en vivo (`profile.lastWorking`): si cambia después, la
 *   recomendación es la nueva, no la foto vieja.
 *
 * Vive en las preferencias, en un solo objeto JSON (`lib.compatdb`, como
 * `lib.gameprofiles` y `lib.bootledger`): una entrada por Title ID, el mapa
 * entero en memoria. Solo lo escribe el proceso principal (al abrir el
 * detalle y al anotar incidencias): el proceso `:play` nunca toca las
 * preferencias. La entrada es solo del juego: ni rutas, ni nombres de
 * archivos del jugador, ni claves.
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM.
 * Un registro viejo o roto nunca tumba a los demás (cada entrada se
 * decodifica por su cuenta y la que falla vuelve al registro vacío de ese
 * juego).
 */

/**
 * El resultado del último intento registrado, en los seis estados mínimos
 * del plan. Es el ÚLTIMO resultado, no un veredicto sobre el teléfono: la
 * pantalla lo dice así (ver `compatdb_disclaimer`).
 */
enum class CompatDbOutcome {
    /** El juego arrancó y llegó a presentar imágenes. */
    RUNS_WELL,
    /** Arrancó, pero con limitaciones: necesitó modo seguro, una
     *  recuperación, o tiene incidencias gráficas anotadas. */
    LIMITED,
    /** Llegó a crear la ventana y ahí se quedó: nada que presentar. */
    BLACK_SCREEN,
    /** Se cerró (o se atascó) mientras se compilaban o precalentaban
     *  sombreadores. */
    CRASH_DURING_SHADERS,
    /** Se cerró con poca memoria: la presión de memoria es un dato del
     *  momento del registro, no una prueba de que el cierre fuera por
     *  memoria (ver [CompatDb.classify]). */
    CRASH_MEMORY,
    /** El último intento no arrancó: el dispositivo no sirve, el paquete
     *  de sombreadores está roto, o el arranque falló sin causa concreta.
     *  No es "nunca va a correr": es "esta vez no arrancó". */
    NOT_COMPATIBLE,
}

/**
 * Las incidencias gráficas que el jugador puede anotar en un registro. Son
 * etiquetas fijas, no texto libre: no entra nada que el jugador escriba
 * (ni rutas, ni claves, ni nada personal) en la base.
 */
enum class CompatGraphicsIssue(val key: String) {
    /** La imagen parpadea. */
    FLICKER("flicker"),
    /** Faltan texturas (huecos, piezas invisibles). */
    MISSING_TEXTURES("missing_textures"),
    /** Los colores salen mal. */
    WRONG_COLORS("wrong_colors");

    companion object {
        fun fromKey(key: String): CompatGraphicsIssue? =
            values().firstOrNull { it.key == key }
    }
}

/**
 * El registro de compatibilidad de UN juego: la foto fechada de su último
 * intento registrado.
 */
data class CompatDbEntry(
    val titleId: String,
    /** La versión del juego cuando se registró el intento (foto, no viva). */
    val gameVersion: String = "",
    /** La GPU con la que se probó (`GL_RENDERER`, p. ej. "Adreno (TM) 642L"). */
    val gpu: String = "",
    /** El preajuste que llevaba el juego en ese intento (foto, no vivo). */
    val preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
    /** El resultado de ese intento, en los seis estados. */
    val outcome: CompatDbOutcome = CompatDbOutcome.NOT_COMPATIBLE,
    /** Cuándo se pidió el arranque que describe (la clave de unión con el libro). */
    val bootStartedAt: Long = 0L,
    /** Cuánto duró ese arranque, de pedirlo a terminar (milisegundos; 0 = no se supo). */
    val bootElapsedMs: Long = 0L,
    /** Las incidencias gráficas anotadas para ese intento. */
    val graphicsIssues: List<CompatGraphicsIssue> = emptyList(),
    /** Había poca memoria cuando se registró el intento (contexto de la
     *  clasificación: con poca memoria, un cierre se lee como cierre por
     *  memoria). */
    val memoryPressure: Boolean = false,
    /** El preajuste de la última configuración que funcionó cuando se
     *  registró el intento (un apunte fechado: la que vale es la del perfil
     *  en vivo, `profile.lastWorking`). */
    val lastWorkingPreset: GameProfilePreset? = null,
    /** Cuándo se guardó este registro (milisegundos desde la época). */
    val recordedAt: Long = 0L,
) {

    /** No hay ningún intento registrado todavía. */
    val isEmpty: Boolean get() = bootStartedAt == 0L

    /** Este registro describe el último arranque que trae el libro. */
    fun isCurrentFor(ledger: BootLedgerEntry): Boolean =
        bootStartedAt != 0L && ledger.lastStartedAt == bootStartedAt

    /** Este registro con una incidencia anotada (o quitada, si ya estaba). */
    fun withToggledIssue(issue: CompatGraphicsIssue): CompatDbEntry = copy(
        graphicsIssues = if (issue in graphicsIssues) graphicsIssues - issue else graphicsIssues + issue,
    )
}

/**
 * El registro en JSON (un juego, un objeto): lo que guarda el repositorio
 * por Title ID. Como en las fases anteriores: cada clave que falte lee su
 * valor seguro, así que un guardado viejo o incompleto nunca deja un
 * registro roto. Un valor de resultado que no se entiende se lee como
 * [CompatDbOutcome.NOT_COMPATIBLE] (la lectura prudente: nunca prometer
 * que un juego corre por un dato que no se entiende).
 */
object CompatDbJson {

    fun encode(e: CompatDbEntry): JSONObject {
        val o = JSONObject()
            .put("title", e.titleId)
            .put("ver", e.gameVersion)
            .put("gpu", e.gpu)
            .put("preset", e.preset.name)
            .put("outcome", e.outcome.name)
            .put("started", e.bootStartedAt)
            .put("elapsed", e.bootElapsedMs)
            .put("issues", JSONArray(e.graphicsIssues.map { it.key }))
            .put("memPressure", e.memoryPressure)
            .put("recorded", e.recordedAt)
        e.lastWorkingPreset?.let { o.put("lastWorking", it.name) }
        return o
    }

    fun decode(o: JSONObject): CompatDbEntry = try {
        CompatDbEntry(
            titleId = o.optString("title", ""),
            gameVersion = o.optString("ver", ""),
            gpu = o.optString("gpu", ""),
            preset = o.optString("preset", "").let {
                runCatching { GameProfilePreset.valueOf(it) }.getOrDefault(GameProfilePreset.COMPATIBILITY)
            },
            outcome = o.optString("outcome", "").let {
                runCatching { CompatDbOutcome.valueOf(it) }.getOrDefault(CompatDbOutcome.NOT_COMPATIBLE)
            },
            bootStartedAt = o.optLong("started", 0L),
            bootElapsedMs = o.optLong("elapsed", 0L).coerceAtLeast(0L),
            graphicsIssues = o.optJSONArray("issues")?.let { array ->
                val out = ArrayList<CompatGraphicsIssue>()
                for (i in 0 until array.length()) {
                    CompatGraphicsIssue.fromKey(array.optString(i, ""))?.let { out += it }
                }
                out
            } ?: emptyList(),
            memoryPressure = o.optBoolean("memPressure", false),
            lastWorkingPreset = o.optString("lastWorking", "").let {
                if (it.isEmpty()) null else runCatching { GameProfilePreset.valueOf(it) }.getOrNull()
            },
            recordedAt = o.optLong("recorded", 0L),
        )
    } catch (_: Exception) {
        CompatDbEntry(titleId = o.optString("title", ""))
    }
}

/**
 * Los registros de todos los juegos, en memoria (clave: Title ID). Como
 * [GameTechnicalProfileMap] (Fase 1) y [BootLedgerMap] (Fase 3): un JSON
 * entero que no se entiende se lee como vacío, y una entrada rota vuelve
 * al registro vacío de ese juego.
 */
class CompatDbMap {

    private val entries = HashMap<String, CompatDbEntry>()

    fun get(titleId: String): CompatDbEntry? = entries[titleId]

    fun has(titleId: String): Boolean = entries.containsKey(titleId)

    fun put(entry: CompatDbEntry) {
        if (entry.titleId.isEmpty()) return
        entries[entry.titleId] = entry
    }

    fun remove(titleId: String) {
        entries.remove(titleId)
    }

    fun keys(): Set<String> = entries.keys.toSet()

    fun values(): List<CompatDbEntry> = entries.values.toList()

    fun load(jsonString: String) {
        entries.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        for (key in root.keys()) {
            val entry = runCatching { root.getJSONObject(key) }.getOrNull() ?: continue
            val decoded = runCatching { CompatDbJson.decode(entry) }.getOrNull()
                ?: CompatDbEntry(titleId = key)
            entries[key] = decoded.copy(titleId = key)
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        entries.forEach { (key, entry) -> root.put(key, CompatDbJson.encode(entry)) }
        return root.toString()
    }
}

/**
 * La clasificación y la derivación del registro (puras, sin reloj salvo el
 * `now` que se pasa: mismas entradas, misma salida).
 */
object CompatDb {

    /**
     * El resultado de un arranque, por lo que dice el libro y el contexto
     * del momento. El orden es fijo y manda el primero que encaje (la causa
     * más concreta gana):
     *
     * 1. Sin arranque registrado, sin resultado, o el jugador salió antes
     *    de que se pudiera decir nada ([BootOutcome.ABANDONED]): null, no
     *    hay resultado que registrar. Salir no es fallar.
     * 2. [BootOutcome.OK]: [CompatDbOutcome.RUNS_WELL], salvo que hiciera
     *    falta el modo seguro, una recuperación, o haya incidencias
     *    gráficas anotadas: [CompatDbOutcome.LIMITED]. La presión de
     *    memoria no cambia un arranque bueno: si arrancó bien, arrancó.
     * 3. Fallo de dispositivo ([FatalKind.DEVICE]): [CompatDbOutcome.NOT_COMPATIBLE].
     *    Bajar ajustes no lo arregla: es el controlador o el teléfono.
     * 4. Paquete de sombreadores roto ([FatalKind.SHADER_BUNDLE]):
     *    [CompatDbOutcome.NOT_COMPATIBLE]. Tampoco lo arreglan los ajustes:
     *    hay que volver a portar el juego.
     * 5. Fallo compilando sombreadores ([FatalKind.SHADER_COMPILE]) o
     *    cierre en la etapa de sombreadores:
     *    [CompatDbOutcome.CRASH_DURING_SHADERS].
     * 6. Cierre o atasco con poca memoria (`memoryPressure`):
     *    [CompatDbOutcome.CRASH_MEMORY]. Es una lectura, no una prueba: la
     *    presión se mide al registrar (RAM libre, marca de poca memoria,
     *    RAM total, espacio, los umbrales de [MemoryCheck]), no en el
     *    instante del cierre, y un cierre con poca memoria pudo tener otra
     *    causa. Por eso la pantalla no dice "se cerró POR memoria" como un
     *    hecho, sino "cierre por memoria" como último resultado registrado.
     * 7. Fallo de swapchain ([FatalKind.PRESENT]) o cierre en la etapa de
     *    primera imagen: [CompatDbOutcome.BLACK_SCREEN]. La ventana se
     *    creó y nunca llegó una imagen que presentar.
     * 8. Cierre después de presentar (etapa [BootStage.READY]):
     *    [CompatDbOutcome.LIMITED]. El juego sí arrancó; se cerró jugando.
     * 9. Lo demás (el arranque falló sin causa concreta, o no llegó a
     *    arrancar el host): [CompatDbOutcome.NOT_COMPATIBLE]. Es "esta vez
     *    no arrancó", no "nunca va a correr".
     *
     * `memoryPressure` es "había poca memoria al registrar", no "el cierre
     * fue por memoria": lo calcula quien llama con [MemoryCheck.advise]
     * (las razones de poca memoria), igual que el selector de la Fase 3.
     */
    fun classify(
        entry: BootLedgerEntry,
        memoryPressure: Boolean,
        graphicsIssues: List<CompatGraphicsIssue>,
    ): CompatDbOutcome? {
        if (entry.isEmpty || entry.lastOutcome == BootOutcome.UNKNOWN) return null
        if (entry.lastOutcome == BootOutcome.ABANDONED) return null
        if (entry.lastOutcome == BootOutcome.OK) {
            return if (graphicsIssues.isNotEmpty() || entry.lastSafeMode ||
                entry.consecutiveRecoveries > 0
            ) {
                CompatDbOutcome.LIMITED
            } else {
                CompatDbOutcome.RUNS_WELL
            }
        }
        if (entry.lastFatalKind == FatalKind.DEVICE) return CompatDbOutcome.NOT_COMPATIBLE
        if (entry.lastFatalKind == FatalKind.SHADER_BUNDLE) return CompatDbOutcome.NOT_COMPATIBLE
        if (entry.lastFatalKind == FatalKind.SHADER_COMPILE ||
            (entry.lastStage == BootStage.SHADERS &&
                (entry.lastOutcome == BootOutcome.CRASHED ||
                    entry.lastOutcome == BootOutcome.STALLED ||
                    entry.lastOutcome == BootOutcome.FAILED))
        ) {
            return CompatDbOutcome.CRASH_DURING_SHADERS
        }
        if ((entry.lastOutcome == BootOutcome.CRASHED || entry.lastOutcome == BootOutcome.STALLED) &&
            memoryPressure
        ) {
            return CompatDbOutcome.CRASH_MEMORY
        }
        if (entry.lastFatalKind == FatalKind.PRESENT ||
            (entry.lastStage == BootStage.FIRST_IMAGE &&
                (entry.lastOutcome == BootOutcome.CRASHED ||
                    entry.lastOutcome == BootOutcome.STALLED ||
                    entry.lastOutcome == BootOutcome.FAILED))
        ) {
            return CompatDbOutcome.BLACK_SCREEN
        }
        if (entry.lastStage == BootStage.READY) return CompatDbOutcome.LIMITED
        return CompatDbOutcome.NOT_COMPATIBLE
    }

    /**
     * El registro de un intento, derivado del libro y del perfil: la foto
     * fechada (versión, GPU, preajuste usado, tiempo, resultado) sin copiar
     * el libro ni el perfil. Devuelve null cuando el libro no trae un
     * resultado que registrar (ver [classify]): un intento abandonado no
     * crea ni pisa un registro (el último resultado conocido sigue siendo
     * el anterior).
     *
     * Las incidencias de un intento anterior no pasan al nuevo: cada
     * intento empieza sin incidencias anotadas (el jugador las anota de
     * nuevo si siguen ahí).
     *
     * @param now cuándo se registra (milisegundos desde la época).
     */
    fun derive(
        ledger: BootLedgerEntry,
        profile: GameTechnicalProfile?,
        gpu: String,
        memoryPressure: Boolean,
        now: Long,
    ): CompatDbEntry? {
        val outcome = classify(ledger, memoryPressure, emptyList()) ?: return null
        return CompatDbEntry(
            titleId = ledger.titleId,
            gameVersion = profile?.gameVersion ?: "",
            gpu = gpu,
            preset = profile?.preset ?: GameProfilePreset.COMPATIBILITY,
            outcome = outcome,
            bootStartedAt = ledger.lastStartedAt,
            bootElapsedMs = ledger.lastElapsedMs,
            graphicsIssues = emptyList(),
            memoryPressure = memoryPressure,
            lastWorkingPreset = profile?.lastWorking?.preset,
            recordedAt = now,
        )
    }

    /**
     * El mismo registro con el resultado recalculado tras anotar o quitar
     * una incidencia (una incidencia nueva en un juego que iniciaba bien lo
     * pasa a "con limitaciones"; quitar la última lo devuelve a "inicia
     * bien"). Si el libro ya no trae un resultado que clasificar (otro
     * arranque lo pisó y todavía no se derivó), el resultado se queda como
     * estaba: la incidencia se guarda igual.
     */
    fun reclassify(entry: CompatDbEntry, ledger: BootLedgerEntry): CompatDbEntry {
        val outcome = classify(ledger, entry.memoryPressure, entry.graphicsIssues) ?: return entry
        return entry.copy(outcome = outcome)
    }

    /**
     * El tiempo de arranque en texto corto ("45 s", "2 min 30 s", "1 min"):
     * null cuando no se supo (0 o menos). Puro, para que la pantalla no
     * tenga que formatear duraciones.
     */
    fun formatBootTime(elapsedMs: Long): String? {
        if (elapsedMs <= 0L) return null
        val totalSeconds = elapsedMs / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return when {
            minutes == 0L -> "$seconds s"
            seconds == 0L -> "$minutes min"
            else -> "$minutes min $seconds s"
        }
    }
}
