package com.nx.android.data

import com.nx.android.domain.AudioSessionEvent
import com.nx.android.domain.AudioSessionEventKind
import com.nx.android.domain.AudioSessionLog
import org.json.JSONObject
import java.io.File

/**
 * La sesión de audio de un juego, en su paquete (Fase 10 de "Fases 1 a
 * 10"): pausa, reanudación, bloqueo, desbloqueo y cierre, una línea por
 * evento (`audio-session.jsonl`, como `rebuild.log`: un archivo pequeño
 * del paquete, no de las preferencias).
 *
 * La escribe el proceso `:play` (GameActivity): ese proceso nunca toca
 * las preferencias, así que el archivo es el único sitio donde puede
 * dejar constancia de lo que pasó mientras el juego corría. El proceso
 * principal lo lee al volver del juego (MainActivity): si la última
 * pausa o bloqueo no tiene reanudación ni cierre después, el juego no
 * volvió solo.
 *
 * Solo se anota cuando el juego está corriendo (la actividad lo guarda
 * con ese cuidado): una pausa durante la carga no es una pausa del juego.
 * El archivo se acota a [MAX_EVENTS] líneas: una sesión larga no lo
 * deja crecer sin fin. Escribir o leer nunca lanza: si no se puede, la
 * sesión queda sin registrar y el juego sigue como si nada.
 */
object AudioSessionFile {

    /** El archivo de la sesión, dentro del paquete del juego. */
    const val FILE = "audio-session.jsonl"

    /** Cuántos eventos guarda el archivo, como mucho. */
    const val MAX_EVENTS = 100

    /** Añade un evento a la sesión de este paquete (sin lanzar). */
    fun append(pack: File, kind: AudioSessionEventKind, at: Long = System.currentTimeMillis()) {
        if (!pack.isDirectory) return
        runCatching {
            val file = File(pack, FILE)
            val lines = runCatching { file.readLines(Charsets.UTF_8) }
                .getOrDefault(emptyList())
                .filter { it.isNotBlank() }
                .takeLast(MAX_EVENTS - 1)
                .toMutableList()
            lines += JSONObject().put("ts", at).put("kind", kind.key).toString()
            file.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)
        }
    }

    /** Los eventos de este paquete desde `since` (por tiempo), o vacío. */
    fun eventsSince(pack: File, since: Long): List<AudioSessionEvent> {
        val file = File(pack, FILE)
        if (!file.isFile) return emptyList()
        val out = ArrayList<AudioSessionEvent>()
        runCatching {
            file.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                val at = obj.optLong("ts", 0L)
                if (at < since) return@forEachLine
                val kind = AudioSessionEventKind.fromKey(obj.optString("kind", "")) ?: return@forEachLine
                out += AudioSessionEvent(at, kind)
            }
        }
        return out
    }

    /**
     * La última pausa o bloqueo sin reanudación ni cierre después, desde
     * `since`. Null cuando no hay ninguna (ver [AudioSessionLog]).
     */
    fun unresumedPauseSince(pack: File, since: Long): AudioSessionEvent? =
        runCatching { AudioSessionLog.unresumedPauseSince(eventsSince(pack, since), since) }
            .getOrNull()
}
