package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * La prueba automática de compatibilidad (Fase 5 de "Fases 1 a 10"): una
 * prueba controlada por juego que arranca el juego una sola vez y observa
 * el arranque, sin tocar los controles ni jugar por el jugador.
 *
 * Lo que registra (siempre lo mismo, para los tres preajustes, para que los
 * informes se puedan comparar): si apareció la primera imagen, el tiempo
 * de arranque, los sombreadores compilados, la memoria aproximada, si hubo
 * cierre y en qué etapa falló.
 *
 * De dónde sale cada dato (nada inventado, todo de lo que ya existe):
 * - La primera imagen y la etapa: el registro del host (`log.txt`), leído
 *   con [BootLogParser] (Fase 3 anterior). "Primera imagen" es la primera
 *   línea `replay up to present` con algo dibujado ([BootStage.READY]):
 *   el host no escribe ninguna línea de "primer present" (ver NOTAS.md de
 *   la Fase 3), así que la hora de la primera imagen es la hora de esa
 *   línea, en segundos desde que arrancó el proceso.
 * - Los sombreadores compilados: las líneas del host que SÍ existen
 *   (verificadas en `nxnative/dm/android/gfx_vk_exec_pipelines.inc`,
 *   rama `arm`): `prewarm: X of Y pipelines` (el precalentamiento, cada
 *   500 o al terminar) y `N graphics pipelines` (cada 200 pipelines
 *   construidos). El número es el mayor de los dos: pipelines
 *   construidos (precalentados + en caliente), no un contador exacto de
 *   sombreadores sueltos.
 * - La memoria aproximada: la caída de la RAM libre entre antes de
 *   arrancar y cuando se cerró la prueba (MemoryReader, Fase 2 de este
 *   plan). Es aproximada: es lo que bajó la RAM libre del teléfono, no
 *   la memoria propia del proceso del juego (ese dato no llega a la app).
 * - El cierre y la etapa: el libro de arranques ([BootLedgerEntry], Fase
 *   3 anterior) y su clase de fallo ([FatalKind]).
 * - La caché de sombreadores: cuánto creció `vk_pipeline_cache.bin` de
 *   este juego durante la prueba (Fase 1 de este plan).
 *
 * La prueba NO juega: solo arranca el juego y observa. No toca los
 * controles, no pulsa nada dentro del juego y no envía nada por Internet:
 * el informe se guarda solo en el teléfono (ver [CompatTestRepository]).
 *
 * Tiempo máximo y cancelación (ver NOTAS.md):
 * - La prueba dura como mucho [MAX_DURATION_MS] (60 segundos): pasado
 *   ese tiempo se cierra sola con el resultado [CompatTestOutcome.TIMED_OUT]
 *   y lo observado hasta ahí. El tiempo máximo lo corta la OBSERVACIÓN y
 *   el informe: no mata el proceso del juego (no hay ninguna vía
 *   verificada para detener el proceso `:play` desde el proceso
 *   principal; el juego se cierra como siempre, por el jugador, y esa
 *   salida la registra el flujo normal de la Fase 3/4, sin reescribir el
 *   informe ya cerrado).
 * - La prueba se puede cancelar en cualquier momento
 *   (GameDetailViewModel.cancelCompatTest): cancelar solo deja de
 *   observar. No se guarda informe (como un intento abandonado en la
 *   Fase 4: salir no es fallar), no se borra nada y el juego sigue
 *   corriendo como siempre, sin tocar.
 *
 * El informe tiene el mismo formato para los tres preajustes: un solo tipo
 * de dato ([CompatTestReport]) y una sola forma de mostrarlo (la sección
 * de la prueba dibuja las mismas filas para Compatibilidad, Equilibrado y
 * Calidad). Se guardan los 3 últimos informes por preajuste y juego (9
 * como mucho por juego): comparar es leer los tres últimos, uno por
 * preajuste.
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM.
 * Un informe viejo o roto nunca tumba a los demás (cada informe se
 * decodifica por su cuenta y el que falla se salta).
 */

/**
 * Cómo terminó la prueba (no confundir con [BootOutcome]: esto es el
 * resultado de LA PRUEBA, aquello es cómo terminó el arranque).
 */
enum class CompatTestOutcome {
    /** El juego llegó a presentar imágenes con algo dibujado. */
    PASSED,
    /** El arranque se cerró, se atascó o falló antes de presentar. */
    FAILED,
    /** Pasaron los 60 segundos sin que el juego llegara a presentar (y sin
     *  que el proceso terminara): la prueba se cerró sola. */
    TIMED_OUT,
}

/**
 * El informe de UNA prueba: los mismos campos para los tres preajustes.
 * Un 0 en un tiempo o un conteo es "no se observó" (nunca se llegó ahí),
 * salvo [bootMs], que siempre es el tiempo hasta que se cerró la prueba.
 */
data class CompatTestReport(
    val titleId: String,
    /** El preajuste con el que se probó (la configuración que se compara). */
    val preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
    /** La versión del juego cuando se probó (foto, no viva). */
    val gameVersion: String = "",
    /** La GPU con la que se probó (`GL_RENDERER`). */
    val gpu: String = "",
    /** Cuándo se pidió el arranque (la clave de unión con el libro de la
     *  Fase 3 y con el registro de la Fase 4: el mismo arranque). */
    val startedAt: Long = 0L,
    /** Cuándo se cerró la prueba (READY observado, fin del proceso o 60 s). */
    val endedAt: Long = 0L,
    val outcome: CompatTestOutcome = CompatTestOutcome.FAILED,
    /** La última etapa alcanzada cuando se cerró la prueba. */
    val stage: BootStage = BootStage.REQUESTED,
    /** Milisegundos desde que arrancó el proceso hasta la primera imagen
     *  dibujada (0 = no hubo primera imagen). */
    val firstImageMs: Long = 0L,
    /** Milisegundos desde que se pidió el arranque hasta que se cerró la
     *  prueba (llegar a READY, fin del proceso o 60 segundos). */
    val bootMs: Long = 0L,
    /** Pipelines construidos según el registro (prewarm + en caliente):
     *  el mayor entre el progreso de prewarm y el contador de pipelines.
     *  0 = no se vio ninguno en el registro. */
    val shadersCompiled: Long = 0L,
    /** Pipelines que el prewarm tenía que hacer en total (0 = no se supo:
     *  la línea de progreso no apareció). */
    val shadersTotal: Long = 0L,
    /** Imágenes presentadas con algo dibujado (0 = ninguna). */
    val presents: Long = 0L,
    /** RAM libre que se consumió durante la prueba, en bytes (caída de la
     *  RAM libre entre antes y después; aproximada, ver la cabecera). */
    val memoryApproxBytes: Long = 0L,
    /** La memoria se pudo leer antes y después (si no, [memoryApproxBytes]
     *  es 0 y no se sabe nada). */
    val memoryKnown: Boolean = false,
    /** Cuánto creció `vk_pipeline_cache.bin` de este juego durante la
     *  prueba, en bytes (0 = no creció o no se supo). */
    val cacheGrowthBytes: Long = 0L,
    /** Había poca memoria según Android cuando se cerró la prueba. */
    val lowMemory: Boolean = false,
    /** Qué clase de fallo fatal dijo el registro (NONE si no dijo ninguno). */
    val fatalKind: FatalKind = FatalKind.NONE,
    /** La primera línea fatal, saneada (sin rutas), o vacía. */
    val fatalLine: String = "",
) {

    /** Hubo primera imagen dibujada. */
    val firstImageSeen: Boolean get() = firstImageMs > 0L
}

/**
 * Una prueba en marcha: lo que se guardó al armarla, más lo último
 * observado en vivo (lo vivo solo vive en memoria: se guarda al armar y
 * se vuelve a guardar al cerrar; los ticks no escriben en disco).
 */
data class CompatTestSession(
    val titleId: String,
    val preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
    val gameVersion: String = "",
    val gpu: String = "",
    /** Cuándo se pidió el arranque (el arranque que observa esta prueba). */
    val startedAt: Long = 0L,
    /** Cuándo se cierra sola la prueba (startedAt + [CompatTest.MAX_DURATION_MS]). */
    val deadlineMs: Long = 0L,
    /** La RAM libre antes de arrancar (bytes; 0 = no se pudo leer). */
    val freeRamBeforeBytes: Long = 0L,
    /** El tamaño de `vk_pipeline_cache.bin` antes de arrancar (bytes). */
    val cacheBytesBefore: Long = 0L,
    /** La última etapa observada en vivo (REQUESTED hasta que el registro
     *  diga otra cosa). */
    val lastStage: BootStage = BootStage.REQUESTED,
    /** La primera imagen observada en vivo (milisegundos desde que arrancó
     *  el proceso; 0 = todavía no). */
    val lastFirstImageMs: Long = 0L,
    /** Imágenes con algo dibujado observadas en vivo. */
    val lastPresents: Long = 0L,
    /** Sombreadores compilados observados en vivo (mayor visto). */
    val lastShadersCompiled: Long = 0L,
    /** Total de prewarm observado en vivo (0 = no se supo todavía). */
    val lastShadersTotal: Long = 0L,
) {

    /** No hay ninguna prueba armada. */
    val isEmpty: Boolean get() = startedAt == 0L

    /** La prueba pasó de su tiempo máximo sin cerrarse. */
    fun isExpired(now: Long): Boolean = startedAt != 0L && now >= deadlineMs
}

/** Lo que dice el registro del host en un momento dado (lo vivo). */
data class CompatTestSignals(
    val stage: BootStage,
    val fatalKind: FatalKind,
    val fatalLine: String,
    /** Milisegundos desde que arrancó el proceso hasta la primera imagen
     *  dibujada (0 = no hubo). */
    val firstImageMs: Long,
    /** Imágenes presentadas con algo dibujado. */
    val presents: Long,
    /** Pipelines construidos según el registro (prewarm + en caliente). */
    val shadersCompiled: Long,
    /** Pipelines que el prewarm tenía que hacer en total (0 = no se supo). */
    val shadersTotal: Long,
    /** El juego llegó a presentar imágenes con algo dibujado. */
    val reachedReady: Boolean,
)

/** El informe en JSON (un juego, una lista): lo que guarda el repositorio. */
object CompatTestJson {

    fun encodeReport(r: CompatTestReport): JSONObject = JSONObject()
        .put("title", r.titleId)
        .put("preset", r.preset.name)
        .put("ver", r.gameVersion)
        .put("gpu", r.gpu)
        .put("started", r.startedAt)
        .put("ended", r.endedAt)
        .put("outcome", r.outcome.name)
        .put("stage", r.stage.name)
        .put("firstImage", r.firstImageMs)
        .put("bootMs", r.bootMs)
        .put("shaders", r.shadersCompiled)
        .put("shadersTotal", r.shadersTotal)
        .put("presents", r.presents)
        .put("memApprox", r.memoryApproxBytes)
        .put("memKnown", r.memoryKnown)
        .put("cacheGrowth", r.cacheGrowthBytes)
        .put("lowMemory", r.lowMemory)
        .put("fatalKind", r.fatalKind.name)
        .put("fatalLine", r.fatalLine)

    fun decodeReport(o: JSONObject): CompatTestReport? = try {
        CompatTestReport(
            titleId = o.optString("title", ""),
            preset = o.optString("preset", "").let {
                runCatching { GameProfilePreset.valueOf(it) }.getOrDefault(GameProfilePreset.COMPATIBILITY)
            },
            gameVersion = o.optString("ver", ""),
            gpu = o.optString("gpu", ""),
            startedAt = o.optLong("started", 0L),
            endedAt = o.optLong("ended", 0L),
            outcome = o.optString("outcome", "").let {
                // La lectura prudente: un resultado que no se entiende nunca
                // se lee como que el juego arrancó bien.
                runCatching { CompatTestOutcome.valueOf(it) }.getOrDefault(CompatTestOutcome.FAILED)
            },
            stage = o.optString("stage", "").let {
                runCatching { BootStage.valueOf(it) }.getOrDefault(BootStage.REQUESTED)
            },
            firstImageMs = o.optLong("firstImage", 0L).coerceAtLeast(0L),
            bootMs = o.optLong("bootMs", 0L).coerceAtLeast(0L),
            shadersCompiled = o.optLong("shaders", 0L).coerceAtLeast(0L),
            shadersTotal = o.optLong("shadersTotal", 0L).coerceAtLeast(0L),
            presents = o.optLong("presents", 0L).coerceAtLeast(0L),
            memoryApproxBytes = o.optLong("memApprox", 0L).coerceAtLeast(0L),
            memoryKnown = o.optBoolean("memKnown", false),
            cacheGrowthBytes = o.optLong("cacheGrowth", 0L).coerceAtLeast(0L),
            lowMemory = o.optBoolean("lowMemory", false),
            fatalKind = o.optString("fatalKind", "").let {
                runCatching { FatalKind.valueOf(it) }.getOrDefault(FatalKind.NONE)
            },
            fatalLine = o.optString("fatalLine", ""),
        )
    } catch (_: Exception) {
        null
    }

    fun encodeSession(s: CompatTestSession): JSONObject = JSONObject()
        .put("title", s.titleId)
        .put("preset", s.preset.name)
        .put("ver", s.gameVersion)
        .put("gpu", s.gpu)
        .put("started", s.startedAt)
        .put("deadline", s.deadlineMs)
        .put("freeRamBefore", s.freeRamBeforeBytes)
        .put("cacheBefore", s.cacheBytesBefore)
        .put("lastStage", s.lastStage.name)
        .put("lastFirstImage", s.lastFirstImageMs)
        .put("lastPresents", s.lastPresents)
        .put("lastShaders", s.lastShadersCompiled)
        .put("lastShadersTotal", s.lastShadersTotal)

    fun decodeSession(o: JSONObject): CompatTestSession? = try {
        CompatTestSession(
            titleId = o.optString("title", ""),
            preset = o.optString("preset", "").let {
                runCatching { GameProfilePreset.valueOf(it) }.getOrDefault(GameProfilePreset.COMPATIBILITY)
            },
            gameVersion = o.optString("ver", ""),
            gpu = o.optString("gpu", ""),
            startedAt = o.optLong("started", 0L),
            deadlineMs = o.optLong("deadline", 0L),
            freeRamBeforeBytes = o.optLong("freeRamBefore", 0L).coerceAtLeast(0L),
            cacheBytesBefore = o.optLong("cacheBefore", 0L).coerceAtLeast(0L),
            lastStage = o.optString("lastStage", "").let {
                runCatching { BootStage.valueOf(it) }.getOrDefault(BootStage.REQUESTED)
            },
            lastFirstImageMs = o.optLong("lastFirstImage", 0L).coerceAtLeast(0L),
            lastPresents = o.optLong("lastPresents", 0L).coerceAtLeast(0L),
            lastShadersCompiled = o.optLong("lastShaders", 0L).coerceAtLeast(0L),
            lastShadersTotal = o.optLong("lastShadersTotal", 0L).coerceAtLeast(0L),
        )
    } catch (_: Exception) {
        null
    }
}

/**
 * Los informes y las sesiones en marcha de todos los juegos, en memoria.
 * Como [CompatDbMap] (Fase 4): un JSON entero que no se entiende se lee
 * como vacío, y un informe roto se salta sin tumbar a los demás. Por juego
 * se guardan como mucho [CompatTest.MAX_PER_PRESET] informes por
 * preajuste (los últimos): comparar es leer los tres últimos, uno por
 * preajuste, y el teléfono no acumula informes viejos sin fin.
 */
class CompatTestStore {

    private val reports = HashMap<String, ArrayList<CompatTestReport>>()
    private val sessions = HashMap<String, CompatTestSession>()

    fun reportsFor(titleId: String): List<CompatTestReport> =
        reports[titleId]?.sortedByDescending { it.startedAt } ?: emptyList()

    /** El último informe de cada preajuste (para comparar los tres). */
    fun latestPerPreset(titleId: String): Map<GameProfilePreset, CompatTestReport> {
        val out = HashMap<GameProfilePreset, CompatTestReport>()
        for (report in reportsFor(titleId)) {
            out.putIfAbsent(report.preset, report)
        }
        return out
    }

    fun sessionFor(titleId: String): CompatTestSession? = sessions[titleId]

    fun putReport(report: CompatTestReport) {
        if (report.titleId.isEmpty()) return
        val list = reports.getOrPut(report.titleId) { ArrayList() }
        list += report
        // Solo los últimos por preajuste: los viejos se olvidan solos.
        val kept = ArrayList<CompatTestReport>()
        for (preset in GameProfilePreset.values()) {
            kept += list.filter { it.preset == preset }
                .sortedByDescending { it.startedAt }
                .take(CompatTest.MAX_PER_PRESET)
        }
        reports[report.titleId] = kept
    }

    fun clearReports(titleId: String) {
        reports.remove(titleId)
    }

    fun putSession(session: CompatTestSession) {
        if (session.titleId.isEmpty()) return
        sessions[session.titleId] = session
    }

    fun removeSession(titleId: String) {
        sessions.remove(titleId)
    }

    fun load(jsonString: String) {
        reports.clear()
        sessions.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        root.optJSONObject("reports")?.let { byGame ->
            for (key in byGame.keys()) {
                val array = runCatching { byGame.getJSONArray(key) }.getOrNull() ?: continue
                for (i in 0 until array.length()) {
                    val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
                    CompatTestJson.decodeReport(item)?.let { putReport(it) }
                }
            }
        }
        root.optJSONObject("sessions")?.let { byGame ->
            for (key in byGame.keys()) {
                val item = runCatching { byGame.getJSONObject(key) }.getOrNull() ?: continue
                CompatTestJson.decodeSession(item)?.let { sessions[key] = it.copy(titleId = key) }
            }
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        val byGame = JSONObject()
        reports.forEach { (key, list) ->
            byGame.put(key, JSONArray(list.map { CompatTestJson.encodeReport(it) }))
        }
        root.put("reports", byGame)
        val sess = JSONObject()
        sessions.forEach { (key, s) -> sess.put(key, CompatTestJson.encodeSession(s)) }
        root.put("sessions", sess)
        return root.toString()
    }
}

/**
 * La lógica de la prueba (pura, sin reloj salvo el `now` que se pasa:
 * mismas entradas, misma salida).
 */
object CompatTest {

    /** La prueba dura como mucho 60 segundos: pasado ese tiempo se corta sola. */
    const val MAX_DURATION_MS = 60_000L

    /** Cada cuánto se mira el registro mientras el juego corre (5 segundos). */
    const val POLL_MS = 5_000L

    /** Informes que se guardan por preajuste y juego (los últimos). */
    const val MAX_PER_PRESET = 3

    private val PREWARM_PROGRESS = Regex("prewarm:\\s*(\\d+)\\s+of\\s+(\\d+)\\s+pipelines")
    private val PREWARM_RECORDED = Regex("prewarm:\\s*(\\d+)\\s+pipelines recorded")
    private val PREWARM_TOTAL = Regex("prewarm:\\s*(\\d+)\\s+recorded pipelines")
    private val PIPELINES_BUILT = Regex("(\\d+)\\s+graphics pipelines")

    /**
     * Lo que dice el registro del host en este momento: la etapa y la
     * primera imagen las saca [BootLogParser] (Fase 3); los sombreadores,
     * de las líneas de prewarm y de pipelines que el host sí escribe
     * (ver la cabecera). Nunca lanza: un registro vacío da la etapa
     * [BootStage.REQUESTED] y ceros.
     */
    fun parseLog(logText: String): CompatTestSignals {
        val trace = runCatching { BootLogParser.parse(logText) }.getOrDefault(BootTrace.empty())
        var prewarmDone = 0L
        var prewarmTotal = 0L
        for (m in PREWARM_PROGRESS.findAll(logText)) {
            val done = m.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
            val total = m.groupValues.getOrNull(2)?.toLongOrNull() ?: 0L
            if (done > prewarmDone) prewarmDone = done
            if (total > prewarmTotal) prewarmTotal = total
        }
        if (prewarmTotal == 0L) {
            for (m in PREWARM_TOTAL.findAll(logText)) {
                val total = m.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
                if (total > prewarmTotal) prewarmTotal = total
            }
        }
        if (prewarmTotal == 0L) {
            for (m in PREWARM_RECORDED.findAll(logText)) {
                val total = m.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
                if (total > prewarmTotal) prewarmTotal = total
            }
        }
        var built = 0L
        for (m in PIPELINES_BUILT.findAll(logText)) {
            val n = m.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
            if (n > built) built = n
        }
        val presents = if (trace.neverDrawn < trace.presents) trace.presents else 0L
        val firstImageMs = trace.stageSeconds[BootStage.READY]
            ?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) } ?: 0L
        val reachedReady = trace.stage == BootStage.READY && presents > 0L
        return CompatTestSignals(
            stage = trace.stage,
            fatalKind = trace.fatalKind,
            fatalLine = trace.fatalLine,
            firstImageMs = firstImageMs,
            presents = presents,
            shadersCompiled = maxOf(prewarmDone, built),
            shadersTotal = prewarmTotal,
            reachedReady = reachedReady,
        )
    }

    /**
     * La sesión con lo observado en este tick (para la pantalla: la etapa,
     * la primera imagen, los sombreadores). No toca la RAM ni la caché:
     * eso solo se mide al cerrar la prueba.
     */
    fun observed(session: CompatTestSession, signals: CompatTestSignals): CompatTestSession =
        session.copy(
            // La etapa nunca retrocede: una lectura vacía (el registro
            // todavía no existe o se leyó a medias) no borra lo visto.
            lastStage = if (signals.stage.ordinal > session.lastStage.ordinal) {
                signals.stage
            } else {
                session.lastStage
            },
            lastFirstImageMs = if (signals.firstImageMs > 0L) signals.firstImageMs else session.lastFirstImageMs,
            lastPresents = maxOf(session.lastPresents, signals.presents),
            lastShadersCompiled = maxOf(session.lastShadersCompiled, signals.shadersCompiled),
            lastShadersTotal = maxOf(session.lastShadersTotal, signals.shadersTotal),
        )

    /**
     * El informe de una prueba que terminó porque el juego llegó a
     * presentar (READY observado en vivo): la prueba se cierra en ese
     * momento, sin esperar a que el jugador salga del juego. `bootMs` es
     * desde que se pidió el arranque hasta que se observó READY.
     */
    fun finishReady(
        session: CompatTestSession,
        signals: CompatTestSignals,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
    ): CompatTestReport = buildReport(
        session = session,
        outcome = CompatTestOutcome.PASSED,
        stage = BootStage.READY,
        signals = signals,
        bootMs = (now - session.startedAt).coerceAtLeast(0L),
        cacheBytesNow = cacheBytesNow,
        freeRamNowBytes = freeRamNowBytes,
        lowMemoryNow = lowMemoryNow,
        now = now,
    )

    /**
     * El informe de una prueba que se cerró sola a los 60 segundos: el
     * juego seguía sin presentar (y sin terminar). El informe trae la
     * etapa alcanzada y lo observado hasta ahí; el juego NO se toca (ver
     * la cabecera): si el jugador sigue jugando y sale después, esa salida
     * la registra el flujo normal (Fase 3/4) sin reescribir este informe.
     */
    fun finishTimeout(
        session: CompatTestSession,
        signals: CompatTestSignals,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
    ): CompatTestReport = buildReport(
        session = session,
        outcome = CompatTestOutcome.TIMED_OUT,
        stage = signals.stage,
        signals = signals,
        bootMs = MAX_DURATION_MS,
        cacheBytesNow = cacheBytesNow,
        freeRamNowBytes = freeRamNowBytes,
        lowMemoryNow = lowMemoryNow,
        now = now,
    )

    /**
     * El informe de una prueba que terminó porque el proceso del juego
     * terminó (el libro ya trae su final). Devuelve null cuando no hay
     * informe que hacer:
     * - El libro no es de este arranque (otro arranque lo pisó): null, no
     *   es la prueba que se estaba observando.
     * - El jugador salió antes de que se pudiera decir nada
     *   ([BootOutcome.ABANDONED]) o todavía no hay final
     *   ([BootOutcome.UNKNOWN]): null, salir no es fallar (igual que la
     *   Fase 4: un intento abandonado no crea informe).
     * - [BootOutcome.OK] → [CompatTestOutcome.PASSED]; cierre, atasco o
     *   fallo ([BootOutcome.CRASHED], [BootOutcome.STALLED],
     *   [BootOutcome.FAILED]) → [CompatTestOutcome.FAILED].
     */
    fun finishFromLedger(
        session: CompatTestSession,
        ledger: BootLedgerEntry,
        signals: CompatTestSignals,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
    ): CompatTestReport? {
        if (ledger.titleId != session.titleId) return null
        if (ledger.lastStartedAt != session.startedAt) return null
        val outcome = when (ledger.lastOutcome) {
            BootOutcome.OK -> CompatTestOutcome.PASSED
            BootOutcome.CRASHED, BootOutcome.STALLED, BootOutcome.FAILED -> CompatTestOutcome.FAILED
            BootOutcome.ABANDONED, BootOutcome.UNKNOWN -> return null
        }
        return buildReport(
            session = session,
            outcome = outcome,
            stage = ledger.lastStage,
            signals = signals,
            bootMs = ledger.lastElapsedMs.takeIf { it > 0L }
                ?: (now - session.startedAt).coerceAtLeast(0L),
            cacheBytesNow = cacheBytesNow,
            freeRamNowBytes = freeRamNowBytes,
            lowMemoryNow = lowMemoryNow,
            now = now,
            fatalKind = ledger.lastFatalKind,
            fatalLine = ledger.lastFatalLine,
        )
    }

    private fun buildReport(
        session: CompatTestSession,
        outcome: CompatTestOutcome,
        stage: BootStage,
        signals: CompatTestSignals,
        bootMs: Long,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
        fatalKind: FatalKind = signals.fatalKind,
        fatalLine: String = signals.fatalLine,
    ): CompatTestReport {
        val memoryKnown = session.freeRamBeforeBytes > 0L && freeRamNowBytes > 0L
        return CompatTestReport(
            titleId = session.titleId,
            preset = session.preset,
            gameVersion = session.gameVersion,
            gpu = session.gpu,
            startedAt = session.startedAt,
            endedAt = now,
            outcome = outcome,
            stage = stage,
            firstImageMs = maxOf(session.lastFirstImageMs, signals.firstImageMs),
            bootMs = bootMs,
            shadersCompiled = maxOf(session.lastShadersCompiled, signals.shadersCompiled),
            shadersTotal = maxOf(session.lastShadersTotal, signals.shadersTotal),
            presents = maxOf(session.lastPresents, signals.presents),
            memoryApproxBytes = if (memoryKnown) {
                (session.freeRamBeforeBytes - freeRamNowBytes).coerceAtLeast(0L)
            } else {
                0L
            },
            memoryKnown = memoryKnown,
            cacheGrowthBytes = (cacheBytesNow - session.cacheBytesBefore).coerceAtLeast(0L),
            lowMemory = lowMemoryNow,
            fatalKind = fatalKind,
            fatalLine = fatalLine,
        )
    }

    /**
     * El tiempo de arranque en texto corto ("45 s", "2 min 30 s"): el mismo
     * formato que la Fase 4 ([CompatDb.formatBootTime]), para que el
     * informe se lea igual en los tres preajustes.
     */
    fun formatDuration(ms: Long): String? = CompatDb.formatBootTime(ms)
}
