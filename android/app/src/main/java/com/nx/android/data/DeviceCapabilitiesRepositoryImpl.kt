package com.nx.android.data

import android.content.Context
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.DeviceCapabilitiesRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Las capacidades de este teléfono, por el repositorio (Fase 2): la caché
 * ([DeviceCapabilitiesStore]) sobre las preferencias, con la sonda
 * ([DeviceCapsReader.readCapabilities]) detrás. La primera llamada sondea
 * (una vez por teléfono y controlador); las demás leen la caché.
 *
 * Nunca lanza: si la sonda o la caché fallan, devuelve las capacidades vacías
 * (todo "no se sabe") y el chequeo lo dice en vez de inventar un veredicto.
 */
@Singleton
class DeviceCapabilitiesRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    prefs: PrefsStore,
) : DeviceCapabilitiesRepository {

    private val store = DeviceCapabilitiesStore(prefs)

    override fun capabilities(): DeviceCapabilities =
        runCatching { store.get(context) }.getOrDefault(DeviceCapabilities())

    override fun refresh(): DeviceCapabilities =
        runCatching { store.refresh(context) }.getOrDefault(DeviceCapabilities())
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceCapabilitiesDataModule {

    @Binds
    @Singleton
    abstract fun bindDeviceCapabilitiesRepository(
        impl: DeviceCapabilitiesRepositoryImpl,
    ): DeviceCapabilitiesRepository
}
