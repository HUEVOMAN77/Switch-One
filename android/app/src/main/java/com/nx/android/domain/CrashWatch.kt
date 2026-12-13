package com.nx.android.domain

/**
 * Vigilancia del registro del host mientras el juego corre: la línea
 * `[dm] CRASH sig=…` que dm/host/crash.c escribe antes del volcado.
 * GameActivity lee lo que se agregó a log.txt y, si aparece esa línea,
 * muestra el motivo sobre la superficie con «Compartir registro» y
 * «Salir del juego», en vez de dejar la pantalla negra en silencio
 * mientras el proceso termina (o queda colgado en el volcado).
 *
 * Puro Kotlin sin Android: las pruebas corren en la JVM.
 */
object CrashWatch {

    data class Crash(val signal: Int, val pc: String?, val line: String)

    private val CRASH = Regex("""CRASH sig=(\d+)(?:\s+addr=\S+)?(?:\s+pc=(\S+))?""")

    /** El primer crash en este pedazo de registro, o null. */
    fun find(text: String): Crash? {
        for (line in text.lineSequence()) {
            val m = CRASH.find(line) ?: continue
            // La línea del manejador, no una mención en otro contexto:
            // crash.c la escribe con el prefijo [dm] al principio.
            if (!line.trimStart().startsWith("[dm] CRASH sig=")) continue
            return Crash(
                signal = m.groupValues[1].toIntOrNull() ?: 0,
                pc = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() },
                line = line.trim(),
            )
        }
        return null
    }

    /** El motivo visible, en español, con la salida que actúa. */
    fun reason(crash: Crash, knownWarning: String? = null): String {
        val where = crash.pc?.let { " en $it" } ?: ""
        val base = "El juego se cerró por un fallo (señal ${crash.signal}$where) " +
            "antes de poder seguir. Compartí el registro para que se pueda " +
            "diagnosticar, o salí del juego."
        return if (knownWarning.isNullOrBlank()) base else "$base\n\n$knownWarning"
    }
}
