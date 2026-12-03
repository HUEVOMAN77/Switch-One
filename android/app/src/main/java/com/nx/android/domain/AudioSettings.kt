package com.nx.android.domain

import org.json.JSONObject

/**
 * Los ajustes de audio de UN juego (Fase 10 de "Fases 1 a 10"): volumen,
 * recuperación del renderizador y búferes de audio de los vídeos. Viven
 * dentro del perfil técnico ([GameTechnicalProfile]), por Title ID, sin
 * repositorio ni Hilt nuevos (el mismo patrón que los controles de la
 * Fase 9).
 *
 * Qué hace cada campo en el teléfono (verificado en el registro del host,
 * `nxnative/dm/settings.tsv`, rama `arm`, `e818d975`; no inventado):
 * - [volumePercent]: volumen de este juego, 0–100 %, 100 por defecto.
 *   Guardado por juego; el host NO tiene ningún interruptor de volumen
 *   por juego (no hay ninguna fila `DM_*` de volumen en el registro), así
 *   que hoy no cambia el sonido: queda guardado para cuando el host lo
 *   lea (como el mapeo de la Fase 9). La pantalla lo dice así.
 * - [audrenCatchupFrames]: `DM_AUDREN_CATCHUP_FRAMES` (env.txt), ámbito
 *   `profile`, se lee al arrancar. Cuántos fotogramas de recuperación
 *   rinde el hilo de actualización cuando nada se rindió desde la última
 *   actualización; sin fila, siempre. Para juegos que actualizan varias
 *   veces por evento del renderizador y suenan con voces en bucle
 *   (Fire Emblem: Three Houses usa 200, según el registro). Null = sin
 *   fila (el valor del host). Tope de la app: 0–1000 (el host no
 *   documenta un máximo; 1000 es un tope generoso de la app, no del host).
 * - [movieAudioSlots]: `DM_MOVIE_AUDIO_SLOTS` (env.txt), ámbito
 *   `profile`, se lee al arrancar. Búferes de salida de audio de un vídeo
 *   con sonido: de 4 hasta el máximo del decodificador. Null = sin fila
 *   (el máximo del decodificador). Tope de la app: 4–64 (el máximo del
 *   decodificador no está documentado; 64 es un tope de la app).
 *
 * Lo que el backend NO expone (y por eso no se ofrece aquí, aunque el
 * plan lo nombre): frecuencia de muestreo, tamaño de búfer y latencia en
 * milisegundos. La salida del renderizador es fija: estéreo int16 a
 * 48 kHz (lo dice la fila `DM_AUDREN_DUMP` del registro). Las filas de
 * audio restantes (`DM_AUDIO`, `DM_AUDIO_DUMP`, `DM_AUDIO_MUTE`,
 * `DM_AUDREN_DUMP`, `DM_AUDREN_TRACE`, `DM_DBG_AU_FRAMES`) son de
 * depuración: un perfil de juego no puede ponerlas (`settings.tsv`).
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM.
 * Un guardado viejo o roto nunca deja los ajustes rotos: [decode] devuelve
 * valores seguros para todo lo que falte o no se entienda.
 */
data class AudioSettings(
    /** Volumen de este juego, 0–100 % (100 = como el juego lo trae). */
    val volumePercent: Int = VOLUME_DEFAULT,
    /** Fotogramas de recuperación del renderizador; null = el valor del host. */
    val audrenCatchupFrames: Int? = null,
    /** Búferes de audio de los vídeos; null = el máximo del decodificador. */
    val movieAudioSlots: Int? = null,
) {

    companion object {
        /** Las filas de env.txt que estos ajustes poseen (el aplicador las escribe). */
        const val CATCHUP_ENV_KEY = "DM_AUDREN_CATCHUP_FRAMES"
        const val MOVIE_SLOTS_ENV_KEY = "DM_MOVIE_AUDIO_SLOTS"

        const val VOLUME_MIN = 0
        const val VOLUME_MAX = 100
        const val VOLUME_DEFAULT = 100
        /** El paso del selector de volumen en la pantalla. */
        const val VOLUME_STEP = 5

        const val CATCHUP_MIN = 0
        const val CATCHUP_MAX = 1000
        /** Las opciones que ofrece el selector (además del valor del host). */
        val CATCHUP_OPTIONS = intArrayOf(0, 50, 100, 200, 500, 1000)

        const val MOVIE_SLOTS_MIN = 4
        const val MOVIE_SLOTS_MAX = 64
        /** Las opciones que ofrece el selector (además del máximo). */
        val MOVIE_SLOTS_OPTIONS = intArrayOf(4, 8, 16, 32, 64)

        fun validVolume(value: Int) = value in VOLUME_MIN..VOLUME_MAX
        fun validCatchupFrames(value: Int?) = value == null || value in CATCHUP_MIN..CATCHUP_MAX
        fun validMovieAudioSlots(value: Int?) = value == null || value in MOVIE_SLOTS_MIN..MOVIE_SLOTS_MAX

        /** Lee un objeto JSON (o null: un perfil viejo sin audio). */
        fun decode(o: JSONObject?): AudioSettings {
            if (o == null) return AudioSettings()
            return try {
                AudioSettings(
                    volumePercent = o.optInt("vol", VOLUME_DEFAULT),
                    audrenCatchupFrames = if (o.isNull("catch")) null
                    else o.optInt("catch", -1).takeIf { it >= 0 },
                    movieAudioSlots = if (o.isNull("mslots")) null
                    else o.optInt("mslots", -1).takeIf { it >= 0 },
                ).sanitized()
            } catch (_: Exception) {
                AudioSettings()
            }
        }
    }

    /** Estos ajustes con todo lo inválido vuelto a valores seguros. */
    fun sanitized(): AudioSettings = copy(
        volumePercent = volumePercent.coerceIn(VOLUME_MIN, VOLUME_MAX),
        audrenCatchupFrames = audrenCatchupFrames?.coerceIn(CATCHUP_MIN, CATCHUP_MAX),
        movieAudioSlots = movieAudioSlots?.coerceIn(MOVIE_SLOTS_MIN, MOVIE_SLOTS_MAX),
    )

    /** Los ajustes en JSON (un objeto): lo que guarda el perfil por juego. */
    fun encode(): JSONObject {
        val o = JSONObject().put("vol", volumePercent)
        audrenCatchupFrames?.let { o.put("catch", it) }
        movieAudioSlots?.let { o.put("mslots", it) }
        return o
    }
}
