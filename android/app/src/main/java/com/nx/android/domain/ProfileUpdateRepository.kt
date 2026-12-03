package com.nx.android.domain

/**
 * El repositorio de actualizaciones de perfiles (Fase 7 de "Fases 1 a
 * 10", Parte A): el estado, la allowlist y los archivos de metadatos
 * verificados de la versión actual y de la anterior.
 *
 * La implementación de verdad ([ProfileUpdateRepositoryImpl]) guarda
 * todo en las preferencias, como la base local de la Fase 4 y las
 * pruebas de la Fase 5: un solo objeto JSON por clave, sin archivos
 * sueltos. [inMemory] es la versión en memoria que usan las pruebas y
 * que el ViewModel trae por defecto cuando nadie le pasa otra.
 */
interface ProfileUpdateRepository {

    /** El estado completo (versión actual y anterior, estado, fuentes). */
    fun state(): ProfileUpdateState

    /** La allowlist vigente (la guardada, o la por defecto si no hay ninguna). */
    fun sources(): List<ProfileSource>

    /** Guarda una allowlist nueva (solo se acepta si trae al menos una fuente válida). */
    fun setSources(sources: List<ProfileSource>)

    /**
     * Aplica un índice ya descargado con sus archivos.
     *
     * Verifica antes de guardar nada: el índice tiene que pasar
     * [ProfileUpdate.verifyIndex], ser más nuevo que la versión actual,
     * y cada archivo tiene que pasar [ProfileUpdate.verifyFile] contra
     * el índice. Si algo no verifica, no se cambia nada y el estado
     * queda en [ProfileUpdateStatus.VERIFY_FAILED] con la razón en
     * [ProfileUpdateState.lastError]. Si verifica, la versión actual
     * pasa a ser la anterior (índice y archivos) y la nueva pasa a ser
     * la actual. Devuelve si se aplicó.
     */
    fun applyIndex(index: ProfileIndex, files: Map<String, String>): Boolean

    /**
     * Vuelve a la versión anterior (índice y archivos), y deja la actual
     * como anterior: se puede volver atrás y volver a adelantar. Sin
     * versión anterior no hace nada y devuelve false.
     */
    fun rollback(): Boolean

    /** Anota una revisión: cuándo se hizo y si la red llegó a las fuentes. */
    fun recordCheck(at: Long, connected: Boolean)

    /**
     * Anota que una revisión llegó a las fuentes pero el índice que
     * trajeron no se pudo leer ni verificar (Fase 7b): el estado queda
     * en [ProfileUpdateStatus.VERIFY_FAILED] con la razón, sin tocar
     * la versión actual. La razón es la palabra del repositorio
     * (`hash_mismatch`).
     */
    fun recordVerifyFailed(at: Long, reason: String)

    /** El texto guardado de un archivo de metadatos de la versión actual, o null. */
    fun currentFileText(name: String): String?

    companion object {
        /** Una implementación en memoria (pruebas y valor por defecto del ViewModel). */
        fun inMemory(): ProfileUpdateRepository = InMemoryProfileUpdateRepository()
    }
}

/** En memoria: lo mismo que la implementación de verdad, sin preferencias. */
private class InMemoryProfileUpdateRepository : ProfileUpdateRepository {

    private var state = ProfileUpdateState(sources = ProfileSourcesJson.defaultSources())

    override fun state(): ProfileUpdateState = state

    override fun sources(): List<ProfileSource> = state.sources

    override fun setSources(sources: List<ProfileSource>) {
        if (sources.isEmpty()) return
        state = state.copy(sources = sources)
    }

    override fun applyIndex(index: ProfileIndex, files: Map<String, String>): Boolean {
        if (!ProfileUpdate.verifyIndex(index)) {
            state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "hash_mismatch")
            return false
        }
        if (index.version <= state.currentVersion) {
            state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "not_newer")
            return false
        }
        for (expected in index.files) {
            val bytes = files[expected.name]?.toByteArray(Charsets.UTF_8)
                ?: return fail("missing_file")
            if (!ProfileUpdate.verifyFile(bytes, expected)) return fail("hash_mismatch")
        }
        val kept = state
        state = state.copy(
            previousVersion = kept.currentVersion,
            previousIndexJson = kept.currentIndexJson,
            previousFiles = kept.currentFiles,
            currentVersion = index.version,
            currentIndexJson = ProfileIndexJson.encode(index),
            currentFiles = index.files.associate { it.name to (files[it.name] ?: "") },
            status = ProfileUpdateStatus.APPLIED,
            lastError = null,
            hasPrevious = true,
        )
        return true
    }

    private fun fail(reason: String): Boolean {
        state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = reason)
        return false
    }

    override fun rollback(): Boolean {
        if (!state.canRollback) return false
        val current = state
        state = current.copy(
            currentVersion = current.previousVersion,
            currentIndexJson = current.previousIndexJson,
            currentFiles = current.previousFiles,
            previousVersion = current.currentVersion,
            previousIndexJson = current.currentIndexJson,
            previousFiles = current.currentFiles,
            status = ProfileUpdateStatus.ROLLED_BACK,
            lastError = null,
            hasPrevious = true,
        )
        return true
    }

    override fun recordCheck(at: Long, connected: Boolean) {
        state = state.copy(
            lastCheckedAt = at,
            status = if (connected) ProfileUpdateStatus.CURRENT
                else ProfileUpdateStatus.CHECK_NOT_CONNECTED,
            lastError = if (connected) null else "not_connected",
        )
    }

    override fun recordVerifyFailed(at: Long, reason: String) {
        state = state.copy(
            lastCheckedAt = at,
            status = ProfileUpdateStatus.VERIFY_FAILED,
            lastError = reason,
        )
    }

    override fun currentFileText(name: String): String? = state.currentFiles[name]
}
