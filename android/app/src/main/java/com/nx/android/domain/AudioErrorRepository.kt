package com.nx.android.domain

/**
 * El registro de errores de audio por juego (Fase 10 de "Fases 1 a 10"):
 * la interfaz vive en `domain` para que el ViewModel se pruebe con un
 * falso en la JVM (como `BootLedgerRepository` en la Fase 3 y
 * `CompatDbRepository` en la Fase 4).
 *
 * Solo el proceso principal escribe aquí (al volver de un juego): el
 * proceso `:play` nunca toca las preferencias. La interfaz es síncrona
 * como las del perfil y el libro: el mapa entero vive en memoria y leer
 * un registro no toca el disco.
 */
interface AudioErrorRepository {

    /** Los errores de audio de este juego, los últimos primero (o vacío). */
    fun errorsFor(titleId: String): List<AudioError>

    /** Añade errores al registro de este juego (nada si la lista está vacía). */
    fun record(titleId: String, errors: List<AudioError>)

    /** Olvida el registro de este juego (el jugador lo borró). */
    fun clear(titleId: String)

    companion object {
        /** Una implementación en memoria (pruebas y valor por defecto del ViewModel). */
        fun inMemory(): AudioErrorRepository = InMemoryAudioErrorRepository()
    }
}

/** En memoria: lo mismo que la implementación de verdad, sin preferencias. */
private class InMemoryAudioErrorRepository : AudioErrorRepository {

    private val logs = AudioErrorLogMap()

    override fun errorsFor(titleId: String): List<AudioError> =
        logs.get(titleId)?.errors ?: emptyList()

    override fun record(titleId: String, errors: List<AudioError>) {
        if (titleId.isBlank() || errors.isEmpty()) return
        val current = logs.get(titleId) ?: AudioErrorLog(titleId)
        logs.put(current.withErrors(errors))
    }

    override fun clear(titleId: String) {
        if (titleId.isBlank()) return
        logs.put(AudioErrorLog(titleId))
    }
}
