package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_MOD_SEARCH
import com.nx.android.data.PrefsStore.Companion.MODSEARCH_ENABLED
import com.nx.android.domain.ModInstallRecord
import com.nx.android.domain.ModInstallStatus
import com.nx.android.domain.ModSearchEntry
import com.nx.android.domain.ModSearchHistory
import com.nx.android.domain.ModSearchHistoryStore
import com.nx.android.domain.ModSearchNotice
import com.nx.android.domain.ModSearchRepository
import com.nx.android.domain.ModSearchResult
import com.nx.android.domain.ModSearchResultJson
import com.nx.android.domain.ModSourceId
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * La búsqueda de traducciones y mods, en las preferencias de la app
 * (Fase 7 de "Fases 1 a 10", Parte B).
 *
 * El mecanismo es el mismo que el de las pruebas (Fase 5,
 * `CompatTestRepositoryImpl` con `lib.comptest`): el historial en un
 * solo objeto JSON ([ModSearchHistoryStore], clave [LIB_MOD_SEARCH]),
 * el aviso pendiente por Title ID en el mismo objeto, y los
 * interruptores en sus propias claves. El interruptor general es la
 * misma clave que Ajustes lee ([MODSEARCH_ENABLED]): apagarlo en
 * Ajustes apaga la búsqueda aquí también. Un JSON entero que no se
 * entiende se lee como vacío (el historial se pierde, los mods
 * instalados no: esos viven en su capa, `mods/<titleId>/`, y se siguen
 * viendo en la pestaña Mods).
 *
 * Solo el proceso principal escribe aquí (al buscar, aceptar, instalar
 * o desinstalar): el proceso `:play` nunca toca las preferencias. Lo
 * que se guarda son solo metadatos de la búsqueda (nombres, autores,
 * Title ID, versiones, hashes, fechas): nunca rutas completas, ni
 * claves, ni archivos del juego.
 */
@Singleton
class ModSearchRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : ModSearchRepository {

    private val store = ModSearchHistoryStore()
    private val notices = HashMap<String, ModSearchNotice>()
    private var sourcesOn: MutableSet<ModSourceId> = ModSourceId.values().toMutableSet()

    init {
        load()
    }

    @Synchronized
    override fun enabled(): Boolean = prefs.bool(MODSEARCH_ENABLED, true)

    @Synchronized
    override fun setEnabled(on: Boolean) {
        prefs.put(MODSEARCH_ENABLED, on)
    }

    @Synchronized
    override fun sourcesEnabled(): Set<ModSourceId> = sourcesOn.toSet()

    @Synchronized
    override fun setSourceEnabled(source: ModSourceId, on: Boolean) {
        if (on) sourcesOn += source else sourcesOn -= source
        persist()
    }

    @Synchronized
    override fun history(): ModSearchHistory = store.history()

    @Synchronized
    override fun lastSearchAt(titleId: String): Long = store.lastSearchAt(titleId)

    @Synchronized
    override fun lastResultsFor(titleId: String): List<ModSearchResult> =
        store.lastResultsFor(titleId)

    @Synchronized
    override fun recordSearch(entry: ModSearchEntry, results: List<ModSearchResult>) {
        store.putSearch(entry, results)
        persist()
    }

    @Synchronized
    override fun recordInstall(record: ModInstallRecord) {
        store.putInstall(record)
        persist()
    }

    @Synchronized
    override fun updateInstall(resultId: String, status: ModInstallStatus, at: Long): ModInstallRecord? {
        val updated = store.updateInstall(resultId, status, at)
        if (updated != null) persist()
        return updated
    }

    @Synchronized
    override fun markInstalled(resultId: String, zipName: String, zipSha256: String, at: Long): ModInstallRecord? {
        val updated = store.markInstalled(resultId, zipName, zipSha256, at)
        if (updated != null) persist()
        return updated
    }

    @Synchronized
    override fun clearHistory() {
        store.clear()
        persist()
    }

    @Synchronized
    override fun noticeFor(titleId: String): ModSearchNotice? = notices[titleId]

    @Synchronized
    override fun setNotice(notice: ModSearchNotice) {
        notices[notice.titleId] = notice
        persist()
    }

    @Synchronized
    override fun clearNotice(titleId: String) {
        if (notices.remove(titleId) != null) persist()
    }

    private fun load() {
        val root = runCatching { prefs.json(LIB_MOD_SEARCH) }.getOrNull() ?: JSONObject()
        store.load(root.optString("history", "{}"))
        root.optJSONObject("notices")?.let { byGame ->
            for (key in byGame.keys()) {
                val item = runCatching { byGame.getJSONObject(key) }.getOrNull() ?: continue
                val result = item.optJSONObject("result")
                    ?.let { ModSearchResultJson.decodeObject(it) } ?: continue
                val source = ModSourceId.fromKey(item.optString("source")) ?: result.source
                notices[key] = ModSearchNotice(
                    titleId = key,
                    source = source,
                    result = result,
                    totalFound = item.optInt("totalFound", 1),
                    foundAt = item.optLong("foundAt", 0L),
                )
            }
        }
        root.optJSONArray("sourcesOn")?.let { array ->
            val on = HashSet<ModSourceId>()
            for (i in 0 until array.length()) {
                ModSourceId.fromKey(array.optString(i))?.let { on += it }
            }
            if (on.isNotEmpty()) sourcesOn = on
        }
    }

    private fun persist() {
        val noticesObject = JSONObject()
        for ((titleId, notice) in notices) {
            noticesObject.put(titleId, JSONObject().apply {
                put("source", notice.source.name)
                put("result", JSONObject(ModSearchResultJson.encode(notice.result)))
                put("totalFound", notice.totalFound)
                put("foundAt", notice.foundAt)
            })
        }
        val sourcesArray = JSONArray()
        for (source in sourcesOn) sourcesArray.put(source.name)
        val root = JSONObject().apply {
            put("history", store.toJson())
            put("notices", noticesObject)
            put("sourcesOn", sourcesArray)
        }
        prefs.putJson(LIB_MOD_SEARCH, root)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ModSearchDataModule {

    @Binds
    @Singleton
    abstract fun bindModSearchRepository(
        impl: ModSearchRepositoryImpl,
    ): ModSearchRepository
}
