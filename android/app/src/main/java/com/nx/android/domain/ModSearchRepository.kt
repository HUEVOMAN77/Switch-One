package com.nx.android.domain

/**
 * El repositorio de la búsqueda de traducciones y mods (Fase 7 de
 * "Fases 1 a 10", Parte B): si la función está prendida, qué fuentes
 * están prendidas, el historial y el aviso pendiente por juego.
 *
 * La implementación de verdad ([ModSearchRepositoryImpl]) guarda todo
 * en las preferencias, como la base local de la Fase 4 y las pruebas de
 * la Fase 5: el historial en un solo objeto JSON
 * ([ModSearchHistoryStore]), el aviso pendiente por Title ID en otro, y
 * los interruptores en sus propias claves. [inMemory] es la versión en
 * memoria que usan las pruebas y que el ViewModel trae por defecto
 * cuando nadie le pasa otra.
 *
 * Nada de aquí toca la red: el aviso y el historial los alimenta el
 * cliente ([ModSearchClient]) cuando exista, o la pantalla cuando el
 * jugador acepta, instala o desinstala. El interruptor general vive en
 * la misma clave que Ajustes lee ([PrefsStore.MODSEARCH_ENABLED] en la
 * implementación): apagarlo en Ajustes apaga la búsqueda aquí también.
 */
interface ModSearchRepository {

    /** La búsqueda está prendida (Ajustes; prendida por defecto). */
    fun enabled(): Boolean

    fun setEnabled(on: Boolean)

    /** Las fuentes prendidas (por defecto, las 4). */
    fun sourcesEnabled(): Set<ModSourceId>

    fun setSourceEnabled(source: ModSourceId, on: Boolean)

    /** El historial completo (búsquedas, instalaciones, últimos resultados). */
    fun history(): ModSearchHistory

    /** Cuándo se buscó por última vez para un juego (0 = nunca). */
    fun lastSearchAt(titleId: String): Long

    /** Los resultados de la última búsqueda de un juego. */
    fun lastResultsFor(titleId: String): List<ModSearchResult>

    /** Anota una búsqueda con sus resultados (reemplaza los últimos de ese juego). */
    fun recordSearch(entry: ModSearchEntry, results: List<ModSearchResult>)

    /** Anota una aceptación o una instalación. */
    fun recordInstall(record: ModInstallRecord)

    /** Cambia el estado de una instalación anotada (desinstalar, restaurar). */
    fun updateInstall(resultId: String, status: ModInstallStatus, at: Long): ModInstallRecord?

    /**
     * Marca una aceptación como instalada, con el archivo que se
     * instaló y cuándo (Fase 7b: solo cuando la importación terminó
     * bien). Null cuando ese resultado no está en el historial.
     */
    fun markInstalled(resultId: String, zipName: String, zipSha256: String, at: Long): ModInstallRecord?

    /** Limpia el historial (búsquedas, instalaciones y últimos resultados). */
    fun clearHistory()

    /** El aviso pendiente de un juego, o null. */
    fun noticeFor(titleId: String): ModSearchNotice?

    /** Guarda el aviso pendiente de un juego (reemplaza al viejo, si lo hay). */
    fun setNotice(notice: ModSearchNotice)

    /** Quita el aviso pendiente de un juego. */
    fun clearNotice(titleId: String)

    companion object {
        /** Una implementación en memoria (pruebas y valor por defecto del ViewModel). */
        fun inMemory(): ModSearchRepository = InMemoryModSearchRepository()
    }
}

/** En memoria: lo mismo que la implementación de verdad, sin preferencias. */
private class InMemoryModSearchRepository : ModSearchRepository {

    private var enabled = true
    private val sourcesOn = ModSourceId.values().toMutableSet()
    private val store = ModSearchHistoryStore()
    private val notices = HashMap<String, ModSearchNotice>()

    override fun enabled(): Boolean = enabled

    override fun setEnabled(on: Boolean) {
        enabled = on
    }

    override fun sourcesEnabled(): Set<ModSourceId> = sourcesOn.toSet()

    override fun setSourceEnabled(source: ModSourceId, on: Boolean) {
        if (on) sourcesOn += source else sourcesOn -= source
    }

    override fun history(): ModSearchHistory = store.history()

    override fun lastSearchAt(titleId: String): Long = store.lastSearchAt(titleId)

    override fun lastResultsFor(titleId: String): List<ModSearchResult> = store.lastResultsFor(titleId)

    override fun recordSearch(entry: ModSearchEntry, results: List<ModSearchResult>) {
        store.putSearch(entry, results)
    }

    override fun recordInstall(record: ModInstallRecord) {
        store.putInstall(record)
    }

    override fun updateInstall(resultId: String, status: ModInstallStatus, at: Long): ModInstallRecord? =
        store.updateInstall(resultId, status, at)

    override fun markInstalled(resultId: String, zipName: String, zipSha256: String, at: Long): ModInstallRecord? =
        store.markInstalled(resultId, zipName, zipSha256, at)

    override fun clearHistory() {
        store.clear()
    }

    override fun noticeFor(titleId: String): ModSearchNotice? = notices[titleId]

    override fun setNotice(notice: ModSearchNotice) {
        notices[notice.titleId] = notice
    }

    override fun clearNotice(titleId: String) {
        notices.remove(titleId)
    }
}
