package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_COMPAT_DB
import com.nx.android.domain.CompatDbEntry
import com.nx.android.domain.CompatDbMap
import com.nx.android.domain.CompatDbRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * La base local de compatibilidad por juego, en las preferencias de la app
 * (Fase 4 de "Fases 1 a 10").
 *
 * El mecanismo es el mismo que el de los perfiles técnicos (Fase 1,
 * `GameTechnicalProfileRepositoryImpl` con `lib.gameprofiles`), el libro de
 * arranques (Fase 3, `BootLedgerRepositoryImpl` con `lib.bootledger`) y el
 * registro de la caché (Fase 1 de "Fases 1 a 10",
 * `ShaderCacheRepositoryImpl` con `lib.shadercaches`): un solo objeto JSON
 * en [PrefsStore], con una entrada por Title ID. Un JSON entero que no se
 * entiende se lee como vacío (ningún juego pierde su registro por un vecino
 * roto); una entrada rota vuelve al registro vacío de ese juego (ver
 * [CompatDbMap]).
 *
 * Solo el proceso principal escribe aquí (al abrir el detalle y al anotar
 * incidencias): el proceso `:play` nunca toca las preferencias, así que no
 * hay dos procesos escribiendo lo mismo a la vez. Lo que se guarda es solo
 * la foto del último intento (versión, GPU, preajuste, resultado, tiempo,
 * incidencias): nunca rutas completas ni datos del jugador.
 */
@Singleton
class CompatDbRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : CompatDbRepository {

    private val records = CompatDbMap()

    init {
        try {
            records.load(prefs.json(LIB_COMPAT_DB).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun recordFor(titleId: String): CompatDbEntry? = records.get(titleId)

    @Synchronized
    override fun allRecords(): List<CompatDbEntry> = records.values()

    @Synchronized
    override fun save(record: CompatDbEntry) {
        records.put(record)
        persist()
    }

    @Synchronized
    override fun remove(titleId: String) {
        records.remove(titleId)
        persist()
    }

    private fun persist() {
        prefs.putJson(LIB_COMPAT_DB, JSONObject(records.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CompatDbDataModule {

    @Binds
    @Singleton
    abstract fun bindCompatDbRepository(
        impl: CompatDbRepositoryImpl,
    ): CompatDbRepository
}
