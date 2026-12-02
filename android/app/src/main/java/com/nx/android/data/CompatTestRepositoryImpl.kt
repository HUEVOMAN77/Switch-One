package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_COMP_TEST
import com.nx.android.domain.CompatTestReport
import com.nx.android.domain.CompatTestRepository
import com.nx.android.domain.CompatTestSession
import com.nx.android.domain.CompatTestStore
import com.nx.android.domain.GameProfilePreset
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * La prueba automática de compatibilidad por juego, en las preferencias
 * de la app (Fase 5 de "Fases 1 a 10").
 *
 * El mecanismo es el mismo que el de los perfiles técnicos (Fase 1,
 * `lib.gameprofiles`), el libro de arranques (Fase 3, `lib.bootledger`),
 * el registro de la caché (Fase 1 de "Fases 1 a 10", `lib.shadercaches`)
 * y la base local (Fase 4, `lib.compatdb`): un solo objeto JSON en
 * [PrefsStore], con los informes y la sesión en marcha por Title ID. Un
 * JSON entero que no se entiende se lee como vacío (ningún juego pierde
 * sus informes por un vecino roto); un informe roto se salta sin tumbar
 * a los demás (ver [CompatTestStore]).
 *
 * Solo el proceso principal escribe aquí (al armar, observar y cerrar la
 * prueba): el proceso `:play` nunca toca las preferencias, así que no hay
 * dos procesos escribiendo lo mismo a la vez. Lo que se guarda es solo el
 * informe de la prueba (preajuste, resultado, etapa, tiempos, sombreadores,
 * memoria aproximada): nunca rutas completas ni datos del jugador. Nada
 * sale del teléfono: no hay nube ni envío en esta fase.
 */
@Singleton
class CompatTestRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : CompatTestRepository {

    private val store = CompatTestStore()

    init {
        try {
            store.load(prefs.json(LIB_COMP_TEST).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun sessionFor(titleId: String): CompatTestSession? = store.sessionFor(titleId)

    @Synchronized
    override fun saveSession(session: CompatTestSession) {
        store.putSession(session)
        persist()
    }

    @Synchronized
    override fun removeSession(titleId: String) {
        store.removeSession(titleId)
        persist()
    }

    @Synchronized
    override fun reportsFor(titleId: String): List<CompatTestReport> = store.reportsFor(titleId)

    @Synchronized
    override fun latestPerPreset(titleId: String): Map<GameProfilePreset, CompatTestReport> =
        store.latestPerPreset(titleId)

    @Synchronized
    override fun saveReport(report: CompatTestReport) {
        store.putReport(report)
        persist()
    }

    @Synchronized
    override fun clearReports(titleId: String) {
        store.clearReports(titleId)
        persist()
    }

    private fun persist() {
        prefs.putJson(LIB_COMP_TEST, JSONObject(store.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CompatTestDataModule {

    @Binds
    @Singleton
    abstract fun bindCompatTestRepository(
        impl: CompatTestRepositoryImpl,
    ): CompatTestRepository
}
