package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_SHADER_CACHES
import com.nx.android.domain.ShaderCacheMap
import com.nx.android.domain.ShaderCacheRecord
import com.nx.android.domain.ShaderCacheRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * El registro de la caché por juego, en las preferencias de la app (Fase 1
 * de "Fases 1 a 10").
 *
 * El mecanismo es el mismo que el de los perfiles técnicos (Fase 1,
 * `GameTechnicalProfileRepositoryImpl` con `lib.gameprofiles`) y el libro
 * de arranques (Fase 3, `BootLedgerRepositoryImpl` con `lib.bootledger`):
 * un solo objeto JSON en [PrefsStore], con una entrada por Title ID. Un
 * JSON entero que no se entiende se lee como vacío (ningún juego pierde su
 * registro por un vecino roto); una entrada rota se salta y ese juego queda
 * sin registro (ver [ShaderCacheMap]).
 *
 * Solo el proceso principal escribe aquí (al abrir el detalle y al limpiar
 * la caché): el proceso `:play` nunca toca las preferencias, así que no hay
 * dos procesos escribiendo lo mismo a la vez. Lo que se guarda es solo la
 * última inspección (clave, tamaño, fecha, estructura): nunca rutas
 * completas ni datos del jugador.
 */
@Singleton
class ShaderCacheRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : ShaderCacheRepository {

    private val records = ShaderCacheMap()

    init {
        try {
            records.load(prefs.json(LIB_SHADER_CACHES).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun recordFor(titleId: String): ShaderCacheRecord? = records.get(titleId)

    @Synchronized
    override fun allRecords(): List<ShaderCacheRecord> =
        records.keys().mapNotNull { records.get(it) }

    @Synchronized
    override fun save(record: ShaderCacheRecord) {
        records.put(record)
        persist()
    }

    @Synchronized
    override fun remove(titleId: String) {
        records.remove(titleId)
        persist()
    }

    private fun persist() {
        prefs.putJson(LIB_SHADER_CACHES, JSONObject(records.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ShaderCacheDataModule {

    @Binds
    @Singleton
    abstract fun bindShaderCacheRepository(
        impl: ShaderCacheRepositoryImpl,
    ): ShaderCacheRepository
}
