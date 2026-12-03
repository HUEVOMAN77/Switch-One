package com.nx.android.data

import com.nx.android.data.PrefsStore.Companion.LIB_PROFILE_UPDATE
import com.nx.android.domain.ProfileIndex
import com.nx.android.domain.ProfileIndexJson
import com.nx.android.domain.ProfileSource
import com.nx.android.domain.ProfileSourcesJson
import com.nx.android.domain.ProfileUpdate
import com.nx.android.domain.ProfileUpdateRepository
import com.nx.android.domain.ProfileUpdateState
import com.nx.android.domain.ProfileUpdateStatus
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * Las actualizaciones de perfiles por juego, en las preferencias de la
 * app (Fase 7 de "Fases 1 a 10", Parte A).
 *
 * El mecanismo es el mismo que el de la base local (Fase 4,
 * `CompatDbRepositoryImpl` con `lib.compatdb`) y las pruebas (Fase 5,
 * `CompatTestRepositoryImpl` con `lib.comptest`): un solo objeto JSON
 * en [PrefsStore] (clave [LIB_PROFILE_UPDATE]), con la versión actual
 * y la anterior (índice y archivos), el estado, la última revisión y
 * la allowlist. Un JSON entero que no se entiende se lee como vacío
 * (la versión actual vuelve a ser la de la app, sin perder nada: los
 * archivos de metadatos de la app siguen en assets y en los valores por
 * defecto).
 *
 * Solo el proceso principal escribe aquí (al aplicar un índice o al
 * volver atrás): el proceso `:play` nunca toca las preferencias. Lo
 * que se guarda son solo metadatos (versiones, índices y JSON pequeños):
 * nunca rutas, ni claves, ni archivos del juego.
 */
@Singleton
class ProfileUpdateRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
) : ProfileUpdateRepository {

    private var state: ProfileUpdateState = load()

    @Synchronized
    override fun state(): ProfileUpdateState = state

    @Synchronized
    override fun sources(): List<ProfileSource> = state.sources

    @Synchronized
    override fun setSources(sources: List<ProfileSource>) {
        if (sources.isEmpty()) return
        state = state.copy(sources = sources)
        persist()
    }

    @Synchronized
    override fun applyIndex(index: ProfileIndex, files: Map<String, String>): Boolean {
        if (!ProfileUpdate.verifyIndex(index)) {
            state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "hash_mismatch")
            persist()
            return false
        }
        if (index.version <= state.currentVersion) {
            state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "not_newer")
            persist()
            return false
        }
        for (expected in index.files) {
            val bytes = files[expected.name]?.toByteArray(Charsets.UTF_8)
            if (bytes == null) {
                state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "missing_file")
                persist()
                return false
            }
            if (!ProfileUpdate.verifyFile(bytes, expected)) {
                state = state.copy(status = ProfileUpdateStatus.VERIFY_FAILED, lastError = "hash_mismatch")
                persist()
                return false
            }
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
        persist()
        return true
    }

    @Synchronized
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
        persist()
        return true
    }

    @Synchronized
    override fun recordCheck(at: Long, connected: Boolean) {
        state = state.copy(
            lastCheckedAt = at,
            status = if (connected) ProfileUpdateStatus.CURRENT
                else ProfileUpdateStatus.CHECK_NOT_CONNECTED,
            lastError = if (connected) null else "not_connected",
        )
        persist()
    }

    @Synchronized
    override fun recordVerifyFailed(at: Long, reason: String) {
        state = state.copy(
            lastCheckedAt = at,
            status = ProfileUpdateStatus.VERIFY_FAILED,
            lastError = reason,
        )
        persist()
    }

    @Synchronized
    override fun currentFileText(name: String): String? = state.currentFiles[name]

    private fun load(): ProfileUpdateState {
        val root = runCatching { prefs.json(LIB_PROFILE_UPDATE) }.getOrNull() ?: JSONObject()
        val sources = ProfileSourcesJson.decode(root.optString("sources", ""))
            .takeIf { it.isNotEmpty() } ?: ProfileSourcesJson.defaultSources()
        return ProfileUpdateState(
            currentVersion = root.optInt("currentVersion", 0),
            currentIndexJson = root.optString("currentIndex", ""),
            currentFiles = filesObject(root.optJSONObject("currentFiles")),
            previousVersion = root.optInt("previousVersion", 0),
            previousIndexJson = root.optString("previousIndex", ""),
            previousFiles = filesObject(root.optJSONObject("previousFiles")),
            status = runCatching {
                ProfileUpdateStatus.valueOf(root.optString("status", "IDLE"))
            }.getOrDefault(ProfileUpdateStatus.IDLE),
            lastCheckedAt = root.optLong("lastCheckedAt", 0L),
            lastError = root.optString("lastError", "").takeIf { it.isNotEmpty() },
            sources = sources,
            hasPrevious = root.optBoolean("hasPrevious", false),
        )
    }

    private fun filesObject(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = HashMap<String, String>()
        for (key in o.keys()) {
            out[key] = o.optString(key)
        }
        return out
    }

    private fun persist() {
        val root = JSONObject().apply {
            put("currentVersion", state.currentVersion)
            put("currentIndex", state.currentIndexJson)
            put("currentFiles", JSONObject(state.currentFiles))
            put("previousVersion", state.previousVersion)
            put("previousIndex", state.previousIndexJson)
            put("previousFiles", JSONObject(state.previousFiles))
            put("status", state.status.name)
            put("lastCheckedAt", state.lastCheckedAt)
            put("lastError", state.lastError ?: "")
            put("hasPrevious", state.hasPrevious)
            put("sources", ProfileSourcesJson.encode(state.sources))
        }
        prefs.putJson(LIB_PROFILE_UPDATE, root)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileUpdateDataModule {

    @Binds
    @Singleton
    abstract fun bindProfileUpdateRepository(
        impl: ProfileUpdateRepositoryImpl,
    ): ProfileUpdateRepository
}
