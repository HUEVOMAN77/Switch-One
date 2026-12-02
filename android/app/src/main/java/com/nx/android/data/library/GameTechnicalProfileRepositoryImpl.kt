package com.nx.android.data.library

import com.nx.android.data.PrefsStore
import com.nx.android.data.PrefsStore.Companion.LIB_GAME_PROFILES
import com.nx.android.domain.DeviceCapabilityCheck
import com.nx.android.domain.DeviceCapabilitiesRepository
import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.GameTechnicalProfileMap
import com.nx.android.domain.library.GameTechnicalProfileRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * Los perfiles técnicos por juego, en las preferencias de la app (Fase 1).
 *
 * El mecanismo es el mismo que el de la configuración por juego que ya existe
 * (GameConfigRepositoryImpl con `lib.configs`): un solo objeto JSON en
 * [PrefsStore], con una entrada por Title ID. Se eligió este y no DataStore ni
 * un archivo por juego porque es el que la app ya usa para lo mismo (un valor
 * por juego, leído al abrir el detalle), no hay que añadir dependencias, y el
 * mapa entero vive en memoria como en `GameConfigRepositoryImpl`: leer un perfil
 * no toca el disco.
 *
 * Un JSON entero que no se entiende se lee como vacío (ningún juego pierde su
 * perfil por un vecino roto); una entrada rota vuelve al recomendado de ese
 * juego (ver [GameTechnicalProfileMap]).
 */
@Singleton
class GameTechnicalProfileRepositoryImpl @Inject constructor(
    private val prefs: PrefsStore,
    /** Las capacidades de este teléfono (Fase 2): el preajuste de un perfil nuevo. */
    private val deviceCapabilities: DeviceCapabilitiesRepository,
) : GameTechnicalProfileRepository {

    private val profiles = GameTechnicalProfileMap()

    init {
        try {
            profiles.load(prefs.json(LIB_GAME_PROFILES).toString())
        } catch (_: Exception) { }
    }

    @Synchronized
    override fun has(titleId: String): Boolean = profiles.has(titleId)

    /**
     * El perfil de un juego; si no hay uno guardado, el recomendado PARA ESTE
     * TELÉFONO (Fase 2: [DeviceCapabilityCheck.recommendPreset] por las
     * capacidades; en un teléfono justo, Compatibilidad; en uno fuerte,
     * Calidad). Un perfil guardado no se toca: la recomendación solo siembra
     * el primero, y el jugador puede cambiar el preajuste siempre.
     */
    @Synchronized
    override fun profileFor(titleId: String, gameVersion: String): GameTechnicalProfile {
        val stored = profiles.get(titleId)
            ?: return GameTechnicalProfile.recommended(titleId, gameVersion, recommendedPreset())
        return if (stored.gameVersion != gameVersion) stored.copy(gameVersion = gameVersion) else stored
    }

    /** El preajuste recomendado para este teléfono (Compatibilidad si no se sabe). */
    private fun recommendedPreset(): GameProfilePreset = runCatching {
        DeviceCapabilityCheck.recommendPreset(deviceCapabilities.capabilities())
    }.getOrDefault(GameProfilePreset.COMPATIBILITY)

    @Synchronized
    override fun save(profile: GameTechnicalProfile) {
        val stamped = profile.sanitized().copy(modifiedAt = System.currentTimeMillis())
        profiles.put(stamped)
        persist()
    }

    @Synchronized
    override fun restoreRecommended(titleId: String, gameVersion: String): GameTechnicalProfile {
        val kept = profiles.get(titleId)?.lastWorking
        val restored = GameTechnicalProfile.recommended(titleId, gameVersion).copy(lastWorking = kept)
        save(restored)
        return profiles.get(titleId) ?: restored
    }

    @Synchronized
    override fun restoreLastWorking(titleId: String): GameTechnicalProfile? {
        val current = profiles.get(titleId) ?: return null
        val working = current.lastWorking ?: return null
        val restored = working.copy(
            titleId = titleId,
            gameVersion = current.gameVersion,
            lastWorking = current.lastWorking,
        )
        save(restored)
        return profiles.get(titleId)
    }

    @Synchronized
    override fun markWorking(titleId: String) {
        val current = profiles.get(titleId) ?: return
        // La copia guardada lleva solo los ajustes (sin otra `lastWorking` dentro).
        save(current.copy(lastWorking = current.copy(lastWorking = null)))
    }

    private fun persist() {
        prefs.putJson(LIB_GAME_PROFILES, JSONObject(profiles.toJson()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class GameTechnicalProfileDataModule {

    @Binds
    @Singleton
    abstract fun bindGameTechnicalProfileRepository(
        impl: GameTechnicalProfileRepositoryImpl,
    ): GameTechnicalProfileRepository
}
