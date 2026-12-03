package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_AUDIO_ERRORS
import com.nx.android.domain.AudioError
import com.nx.android.domain.AudioErrorLog
import com.nx.android.domain.AudioErrorLogMap
import com.nx.android.domain.AudioErrorRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * El registro de errores de audio por juego, en las preferencias de la
 * app (Fase 10 de "Fases 1 a 10").
 *
 * El mecanismo es el mismo que el del libro de arranques (Fase 3,
 * `BootLedgerRepositoryImpl` con `lib.bootledger`): un solo objeto JSON
 * en [PrefsStore], con una entrada por Title ID. Se eligió este y no un
 * archivo por juego porque es el que la app ya usa para lo mismo (un
 * valor por juego, leído al abrir el detalle), no hay que añadir
 * dependencias, y el mapa entero vive en memoria: leer un registro no
 * toca el disco.
 *
 * Solo el proceso principal escribe aquí (al volver de un juego): el
 * proceso `:play` nunca toca las preferencias, así que no hay dos
 * procesos escribiendo lo mismo a la vez. Un JSON entero que no se
 * entiende se lee como vacío (ningún juego pierde su registro por un
 * vecino roto); una entrada rota vuelve al registro vacío de ese juego
 * (ver [AudioErrorLogMap]).
 */
@Singleton
class AudioErrorRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : AudioErrorRepository {

    private val logs = AudioErrorLogMap()

    init {
        try {
            logs.load(prefs.json(LIB_AUDIO_ERRORS).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun errorsFor(titleId: String): List<AudioError> =
        logs.get(titleId)?.errors ?: emptyList()

    @Synchronized
    override fun record(titleId: String, errors: List<AudioError>) {
        if (titleId.isBlank() || errors.isEmpty()) return
        val current = logs.get(titleId) ?: AudioErrorLog(titleId)
        logs.put(current.withErrors(errors))
        persist()
    }

    @Synchronized
    override fun clear(titleId: String) {
        if (titleId.isBlank()) return
        logs.put(AudioErrorLog(titleId))
        persist()
    }

    private fun persist() {
        prefs.putJson(LIB_AUDIO_ERRORS, JSONObject(logs.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AudioErrorDataModule {

    @Binds
    @Singleton
    abstract fun bindAudioErrorRepository(
        impl: AudioErrorRepositoryImpl,
    ): AudioErrorRepository
}
