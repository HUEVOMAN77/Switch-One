package com.nx.android.domain

/**
 * El administrador inteligente de memoria (Fase 2 de "Fases 1 a 10"): lo
 * que este teléfono tiene libre ahora mismo, cuánto ocupan las cachés de
 * los juegos y qué preajuste conviene antes de arrancar un juego.
 *
 * Qué consulta (lo lee [com.nx.android.data.MemoryReader], la pantalla lo
 * arma en un [MemorySnapshot]) y qué decide (esto, puro Kotlin):
 * - La RAM libre ahora (`availMem`) y la RAM total: si queda poca libre,
 *   el juego puede cerrarse o ir lento, así que se recomienda el preajuste
 *   de Compatibilidad, EXPLICANDO la razón (poca RAM libre, poca RAM en
 *   total, poco espacio, Android marcando poca memoria).
 * - El espacio libre: si queda poco, también se recomienda Compatibilidad
 *   (el juego necesita sitio para su caché y sus partidas) y se ofrece
 *   limpiar la caché de este juego.
 * - El tamaño de las cachés: la de este juego y la suma de todos los juegos
 *   (el registro de la Fase 1). Una caché grande, o muchas cachés que
 *   suman mucho, es motivo para ofrecer limpieza selectiva, nunca para
 *   borrar a ciegas.
 * - Los temporales: el `.tmp` que deja un guardado interrumpido de la
 *   caché (Fase 1). No hay más temporales que ese: el host escribe la
 *   caché por `<archivo>.tmp` + renombre, y la caché misma tiene su tope
 *   de 256 MB en el host. La limpieza lo borra junto con la caché.
 *
 * Lo que NUNCA hace:
 * - Terminar procesos de otras apps ni tocar su memoria: Android decide
 *   qué se queda en RAM; la app solo mira sus propios números.
 * - Borrar datos personales automáticamente: la limpieza es solo la caché
 *   de sombreadores de ESTE juego (y su `.tmp`), siempre con confirmación
 *   del jugador, y es la misma limpieza de la Fase 1
 *   ([com.nx.android.data.ShaderCacheManager.clear]).
 * - Cambiar la configuración de otros juegos: la recomendación solo toca
 *   el perfil del juego abierto, y solo si el jugador la acepta.
 *
 * Un 0 es "no se pudo leer", nunca "no hay": ninguna razón se dispara con
 * un dato desconocido. La recomendación es eso, una recomendación: el
 * jugador puede aceptarla o no, y el botón de ejecutar no lee este
 * resultado (igual que el chequeo de compatibilidad y el diagnóstico de
 * capacidades, que solo informan).
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object MemoryCheck {

    /** Poca RAM libre para arrancar un juego de Switch (1 GB). */
    const val LOW_FREE_RAM_BYTES = 1L * 1024 * 1024 * 1024

    /** Poca RAM en total para un port de Switch (la misma marca que el chequeo). */
    const val LOW_TOTAL_RAM_BYTES = CompatibilityCheck.LOW_RAM_BYTES

    /** Poco espacio libre para jugar (medio GB: la caché y las partidas necesitan sitio). */
    const val LOW_SPACE_BYTES = 512L * 1024 * 1024

    /** Una caché grande para un solo juego: vale la pena ofrecer limpiarla. */
    const val LARGE_CACHE_BYTES = 128L * 1024 * 1024

    /** Muchas cachés entre todos los juegos: vale la pena ofrecer limpiar. */
    const val LARGE_TOTAL_CACHES_BYTES = 512L * 1024 * 1024

    /**
     * La razón de una recomendación o de una oferta de limpieza: una sola
     * cosa cada una, para que la pantalla la explique en una línea.
     */
    enum class Reason {
        /** Queda poca RAM libre ahora mismo. */
        LOW_FREE_RAM,
        /** Android marca el teléfono con poca memoria ahora mismo. */
        LOW_MEMORY_FLAG,
        /** Este teléfono tiene poca RAM en total. */
        LOW_TOTAL_RAM,
        /** Queda poco espacio libre. */
        LOW_SPACE,
        /** La caché de este juego es grande. */
        LARGE_CACHE,
        /** Las cachés de todos los juegos suman mucho. */
        LARGE_TOTAL_CACHES,
    }

    /**
     * La recomendación para este juego en este momento.
     *
     * @param recommendedPreset el preajuste que conviene (Compatibilidad),
     *   o null cuando no hay nada que recomendar (memoria suficiente, o el
     *   perfil ya es ese preajuste, o no hay perfil todavía).
     * @param reasons las razones encontradas (las de preajuste y las de
     *   limpieza, en orden: primero la RAM, luego el espacio, luego las
     *   cachés). Vacía cuando no hay nada que decir.
     * @param suggestCleanup si vale la pena ofrecer limpiar la caché de
     *   este juego (hay algo que borrar y el espacio aprieta o las cachés
     *   son grandes).
     * @param cleanupBytes lo que liberaría limpiar la caché de este juego
     *   (su archivo más su `.tmp` si quedó uno).
     */
    data class Advice(
        val recommendedPreset: GameProfilePreset?,
        val reasons: List<Reason>,
        val suggestCleanup: Boolean,
        val cleanupBytes: Long,
    )

    /**
     * La recomendación para este juego con la memoria de ahora.
     *
     * @param snapshot la memoria, el espacio y las cachés de ahora.
     * @param currentPreset el preajuste actual de este juego (null cuando
     *   todavía no hay perfil: sin perfil no hay nada que cambiar).
     */
    fun advise(snapshot: MemorySnapshot, currentPreset: GameProfilePreset?): Advice {
        val reasons = mutableListOf<Reason>()
        if (snapshot.availRamBytes > 0 && snapshot.availRamBytes < LOW_FREE_RAM_BYTES) {
            reasons += Reason.LOW_FREE_RAM
        }
        if (snapshot.lowMemory) reasons += Reason.LOW_MEMORY_FLAG
        if (snapshot.totalRamBytes > 0 && snapshot.totalRamBytes < LOW_TOTAL_RAM_BYTES) {
            reasons += Reason.LOW_TOTAL_RAM
        }
        if (snapshot.freeSpaceBytes > 0 && snapshot.freeSpaceBytes < LOW_SPACE_BYTES) {
            reasons += Reason.LOW_SPACE
        }
        if (snapshot.thisGameCacheBytes > LARGE_CACHE_BYTES) {
            reasons += Reason.LARGE_CACHE
        }
        if (snapshot.totalCachesBytes > LARGE_TOTAL_CACHES_BYTES) {
            reasons += Reason.LARGE_TOTAL_CACHES
        }
        val cleanupBytes = snapshot.thisGameCacheBytes + snapshot.tempBytes
        val presetPressure = reasons.any {
            it == Reason.LOW_FREE_RAM || it == Reason.LOW_MEMORY_FLAG ||
                it == Reason.LOW_TOTAL_RAM || it == Reason.LOW_SPACE
        }
        val recommendedPreset =
            if (presetPressure && currentPreset != null &&
                currentPreset != GameProfilePreset.COMPATIBILITY
            ) {
                GameProfilePreset.COMPATIBILITY
            } else {
                null
            }
        val cleanupPressure = reasons.any {
            it == Reason.LOW_SPACE || it == Reason.LARGE_CACHE ||
                it == Reason.LARGE_TOTAL_CACHES
        }
        return Advice(
            recommendedPreset = recommendedPreset,
            reasons = reasons,
            suggestCleanup = cleanupBytes > 0L && cleanupPressure,
            cleanupBytes = cleanupBytes,
        )
    }

    /**
     * Lo que suman las cachés de todos los juegos, por sus registros (Fase
     * 1: cada registro guarda el tamaño de su última inspección). Un juego
     * sin registro no suma: es una aproximación por abajo, y el tamaño real
     * puede ir por detrás de lo jugado hasta el último guardado del host.
     */
    fun totalCacheBytes(records: Collection<ShaderCacheRecord>): Long =
        records.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

/**
 * La memoria y las cachés en un momento dado (lo que la pantalla muestra y
 * lo que [MemoryCheck.advise] decide). Un 0 es "no se pudo leer": ninguna
 * decisión se toma con un dato desconocido.
 *
 * @param availRamBytes la RAM libre ahora (`ActivityManager.MemoryInfo.availMem`).
 * @param totalRamBytes la RAM total del teléfono (`totalMem`).
 * @param lowMemory Android marca el teléfono con poca memoria (`lowMemory`).
 * @param freeSpaceBytes el espacio libre donde guarda la app (`filesDir.usableSpace`).
 * @param thisGameCacheBytes el tamaño de la caché de sombreadores de este
 *   juego (su última inspección, Fase 1).
 * @param totalCachesBytes la suma de las cachés de todos los juegos
 *   ([MemoryCheck.totalCacheBytes]).
 * @param tempBytes el tamaño del `.tmp` sin terminar de este juego (0 si
 *   no quedó ninguno).
 */
data class MemorySnapshot(
    val availRamBytes: Long = 0L,
    val totalRamBytes: Long = 0L,
    val lowMemory: Boolean = false,
    val freeSpaceBytes: Long = 0L,
    val thisGameCacheBytes: Long = 0L,
    val totalCachesBytes: Long = 0L,
    val tempBytes: Long = 0L,
)
