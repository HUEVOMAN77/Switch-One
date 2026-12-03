package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * El registro de errores de audio de UN juego (Fase 10 de "Fases 1 a 10"):
 * qué falló de audio, cuándo, y qué estaba sonando si se supo. Vive en las
 * preferencias, en un solo objeto JSON (`lib.audioerrors`, como
 * `lib.bootledger` de la Fase 3): una entrada por Title ID, el mapa entero
 * en memoria. Solo lo escribe el proceso principal (al volver de un juego):
 * el proceso `:play` nunca toca las preferencias.
 *
 * Dos fuentes, y solo dos:
 * - El registro del host (`log.txt`): [AudioErrorScanner] lee las líneas
 *   de audio que el host escribe de verdad (`hle_audio.c`,
 *   `hle_audren.c`, rama `arm`, `e818d975`). Una línea que no está en esa
 *   lista no es un error de audio, por mucho que suene a ello.
 * - La sesión de audio ([AudioSessionEvent]): una pausa o un bloqueo sin
 *   reanudación ni cierre después, con el proceso ya ido
 *   ([AudioErrorKind.SESSION_INTERRUPTED]). No es un fallo del host: es
 *   la interrupción de la sesión, y es la que dispara la oferta de
 *   reanudar en la biblioteca.
 *
 * La entrada es solo del juego: ni rutas, ni nombres de archivos del
 * jugador, ni claves. El detalle de un error es la línea del host ya
 * saneada ([BootLogParser.sanitize]: sin rutas, 200 caracteres como mucho).
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM.
 * Un registro viejo o roto nunca tumba a los demás (cada entrada se
 * decodifica por su cuenta y la que falla vuelve al registro vacío de ese
 * juego).
 */

/** La clase de error de audio. Son etiquetas fijas, no texto libre. */
enum class AudioErrorKind {
    /** El juego no tiene sonido (sin DeviceSink, o frecuencia no válida). */
    NO_SOUND,
    /** El renderizador de audio no se abrió (`OpenAudioRenderer` falló). */
    RENDERER_OPEN_FAILED,
    /** Un segundo renderizador: el host solo lleva uno. */
    SECOND_RENDERER,
    /** El búfer de trabajo del juego es menor que lo que pide el servicio. */
    WORK_BUFFER,
    /** Un comando de la lista de comandos del renderizador está mal formado. */
    MALFORMED_COMMAND,
    /** La salida de audio no arrancó (o no volvió tras un reinicio de medios). */
    OUTPUT_START_FAILED,
    /** El dispositivo dejó de llamar: el sumidero silencioso cubre mientras. */
    DEVICE_STALL,
    /** Al reanudar, la salida de audio se negó a arrancar (sigue reintentando). */
    RESUME_FAILED,
    /** La sesión se pausó o se bloqueó y no volvió (el proceso ya no está). */
    SESSION_INTERRUPTED,
}

/** Un error de audio registrado: cuándo, qué clase, y qué estaba sonando. */
data class AudioError(
    /** Cuándo pasó (milisegundos desde la época). */
    val at: Long,
    val kind: AudioErrorKind,
    /** La línea del host, ya saneada (sin rutas), o vacía. */
    val detail: String = "",
    /** Qué estaba sonando cuando pasó, si se supo: true = sonaba,
     *  false = en silencio, null = no se supo. */
    val sounding: Boolean? = null,
)

/** El registro de errores de audio de UN juego: los últimos primero. */
data class AudioErrorLog(
    val titleId: String,
    val errors: List<AudioError> = emptyList(),
) {

    companion object {
        /** Cuántos errores guarda un juego, como mucho. */
        const val MAX_ERRORS = 20
    }

    val isEmpty: Boolean get() = errors.isEmpty()

    /**
     * Este registro con unos errores nuevos delante (los últimos primero).
     * Dentro de la tanda, un mismo error (misma clase y mismo detalle) se
     * anota una sola vez (el registro del host repite la misma línea); un
     * error que vuelve en otra sesión se anota otra vez, con su fecha.
     */
    fun withErrors(new: List<AudioError>): AudioErrorLog {
        if (new.isEmpty()) return this
        val batch = new.distinctBy { it.kind to it.detail }
        return copy(errors = (batch + errors)
            .sortedByDescending { it.at }.take(MAX_ERRORS))
    }

    /** Este registro vacío (el jugador lo borró). */
    fun cleared(): AudioErrorLog = copy(errors = emptyList())
}

/** El registro en JSON (un juego, un objeto). */
object AudioErrorLogJson {

    fun encode(log: AudioErrorLog): JSONObject {
        val o = JSONObject()
            .put("title", log.titleId)
            .put("errors", JSONArray(log.errors.map { error ->
                JSONObject()
                    .put("at", error.at)
                    .put("kind", error.kind.name)
                    .put("detail", error.detail)
                    .put("sound", when (error.sounding) {
                        true -> 1
                        false -> 0
                        null -> -1
                    })
            }))
        return o
    }

    fun decode(o: JSONObject): AudioErrorLog = try {
        AudioErrorLog(
            titleId = o.optString("title", ""),
            errors = o.optJSONArray("errors")?.let { array ->
                val out = ArrayList<AudioError>()
                for (i in 0 until array.length()) {
                    val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
                    val kind = runCatching {
                        AudioErrorKind.valueOf(item.optString("kind", ""))
                    }.getOrNull() ?: continue
                    out += AudioError(
                        at = item.optLong("at", 0L),
                        kind = kind,
                        detail = item.optString("detail", ""),
                        sounding = when (item.optInt("sound", -1)) {
                            1 -> true
                            0 -> false
                            else -> null
                        },
                    )
                }
                out.sortedByDescending { it.at }.take(AudioErrorLog.MAX_ERRORS)
            } ?: emptyList(),
        )
    } catch (_: Exception) {
        AudioErrorLog(titleId = o.optString("title", ""))
    }
}

/** Los registros de todos los juegos, en memoria (clave: Title ID). */
class AudioErrorLogMap {

    private val logs = HashMap<String, AudioErrorLog>()

    fun get(titleId: String): AudioErrorLog? = logs[titleId]

    fun put(log: AudioErrorLog) {
        if (log.titleId.isEmpty()) return
        logs[log.titleId] = log
    }

    fun keys(): Set<String> = logs.keys.toSet()

    fun load(jsonString: String) {
        logs.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        for (key in root.keys()) {
            val entry = runCatching { root.getJSONObject(key) }.getOrNull() ?: continue
            val decoded = runCatching { AudioErrorLogJson.decode(entry) }.getOrNull()
                ?: AudioErrorLog(titleId = key)
            logs[key] = decoded.copy(titleId = key)
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        logs.forEach { (key, log) -> root.put(key, AudioErrorLogJson.encode(log)) }
        return root.toString()
    }
}

// ---- La sesión de audio: pausa, reanudación, bloqueo y cierre ----

/** Lo que le pasó a la sesión de audio del juego (un evento, una línea). */
enum class AudioSessionEventKind(val key: String) {
    /** El juego pasó a segundo plano (onPause). */
    PAUSED("paused"),
    /** El juego volvió a primer plano (onResume). */
    RESUMED("resumed"),
    /** La pantalla se bloqueó. */
    SCREEN_OFF("screen_off"),
    /** La pantalla se desbloqueó. */
    SCREEN_ON("screen_on"),
    /** El jugador cerró el juego por las buenas (salida del menú). */
    ENDED("ended");

    companion object {
        fun fromKey(key: String): AudioSessionEventKind? =
            values().firstOrNull { it.key == key }
    }
}

/** Un evento de la sesión de audio: cuándo y qué. */
data class AudioSessionEvent(
    val at: Long,
    val kind: AudioSessionEventKind,
)

/** La sesión de audio de un juego, leída de sus eventos. */
object AudioSessionLog {

    /**
     * La última pausa o bloqueo sin reanudación ni cierre después, desde
     * `since` (el arranque que se mira). Null cuando no hay ninguna: la
     * sesión volvió sola, se cerró por las buenas, o nunca se pausó.
     * Un desbloqueo sin reanudación todavía no cierra la pausa (la
     * reanudación viene después); una salida limpia sí la cierra.
     */
    fun unresumedPauseSince(
        events: List<AudioSessionEvent>,
        since: Long,
    ): AudioSessionEvent? {
        var lastPause: AudioSessionEvent? = null
        for (event in events) {
            if (event.at < since) continue
            when (event.kind) {
                AudioSessionEventKind.PAUSED,
                AudioSessionEventKind.SCREEN_OFF -> lastPause = event
                AudioSessionEventKind.RESUMED,
                AudioSessionEventKind.ENDED -> lastPause = null
                AudioSessionEventKind.SCREEN_ON -> { /* todavía sin reanudar */ }
            }
        }
        return lastPause
    }
}

// ---- El escáner: los errores de audio del registro del host ----

/** Lo que el escáner sacó del registro: errores y si sonaba al final. */
data class AudioScanResult(
    val errors: List<AudioError>,
    /** Qué estaba sonando en la última línea de renderizado, si la hubo. */
    val sounding: Boolean?,
)

/**
 * Los errores de audio del registro del host (`log.txt`).
 *
 * Solo estas líneas son errores (todas de `hle_audio.c` o `hle_audren.c`,
 * rama `arm`, `e818d975`; la salida de Android pasa por la misma capa,
 * `audiotoolbox_aaudio.c`):
 * - `audren: no DeviceSink ...: the game will have no sound` → [NO_SOUND]
 * - `audren: renderer sample rate ... (the SDK takes 32000 or 48000):
 *   no sound` → [NO_SOUND]
 * - `audren: SDK OpenAudioRenderer failed ...` → [RENDERER_OPEN_FAILED]
 * - `audren: a second renderer (the host drives only one)`
 *   → [SECOND_RENDERER]
 * - `audren: the game's work buffer ... is below the service requirement
 *   ...` → [WORK_BUFFER]
 * - `audren: command ... in the command list is malformed ...`
 *   → [MALFORMED_COMMAND]
 * - `[RED] audio #N: the device has not called back for ... ms while
 *   playing: ...` → [DEVICE_STALL]
 * - `[RED] audio #N: the AudioUnit did not start ...` → [OUTPUT_START_FAILED]
 * - `[RED] audio #N: no AudioUnit after the media services reset ...`
 *   → [OUTPUT_START_FAILED]
 * - `audio resumed, an AudioUnit still refuses to start (retrying)`
 *   → [RESUME_FAILED]
 *
 * No son errores y no se anotan: `audio suspended ...` y `audio resumed
 * (the game runs again)` (la pausa y la vuelta normales), ni
 * `audren: rendered ... frames, ... of them not silent` (esa línea solo
 * dice si sonaba: es el "qué estaba sonando si se sabe"). Las líneas de
 * volcado (`DM_AUDREN_DUMP`, `DM_AUDIO_DUMP`) tampoco se miran: solo
 * existen con interruptores de depuración que la app nunca pone.
 *
 * La hora de cada error sale del sello `[dm] <segundos>s` de su línea
 * (el mismo que lee [BootLogParser]); una línea sin sello hereda la
 * última hora vista, o el arranque.
 */
object AudioErrorScanner {

    private val TIMESTAMP = Regex("^\\[dm\\]\\s+(\\d+(?:\\.\\d+)?)s\\s")
    private val RENDERED = Regex("audren: rendered \\d+ frames, (\\d+) of them not silent")

    fun scan(text: String, startedAt: Long): AudioScanResult {
        val errors = ArrayList<AudioError>()
        var sounding: Boolean? = null
        var lastAt = startedAt
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            TIMESTAMP.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { secs ->
                lastAt = startedAt + (secs * 1000).toLong()
            }
            RENDERED.find(line)?.let { match ->
                val nonSilent = match.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
                sounding = nonSilent > 0L
            }
            val kind = kindOf(line) ?: continue
            errors += AudioError(
                at = lastAt,
                kind = kind,
                detail = BootLogParser.sanitize(line),
                sounding = sounding,
            )
        }
        return AudioScanResult(errors, sounding)
    }

    private fun kindOf(line: String): AudioErrorKind? = when {
        "audren: no DeviceSink" in line && "no sound" in line -> AudioErrorKind.NO_SOUND
        "audren: renderer sample rate" in line -> AudioErrorKind.NO_SOUND
        "audren: SDK OpenAudioRenderer failed" in line -> AudioErrorKind.RENDERER_OPEN_FAILED
        "audren: a second renderer" in line -> AudioErrorKind.SECOND_RENDERER
        "audren: the game's work buffer" in line &&
            "below the service requirement" in line -> AudioErrorKind.WORK_BUFFER
        "audren: command" in line && "malformed" in line -> AudioErrorKind.MALFORMED_COMMAND
        "the device has not called back" in line -> AudioErrorKind.DEVICE_STALL
        "the AudioUnit did not start" in line -> AudioErrorKind.OUTPUT_START_FAILED
        "no AudioUnit after the media services reset" in line -> AudioErrorKind.OUTPUT_START_FAILED
        "audio resumed, an AudioUnit still refuses to start" in line -> AudioErrorKind.RESUME_FAILED
        else -> null
    }
}
