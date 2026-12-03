// Ruta en el repo: android/app/src/main/java/com/nx/android/data/DeviceCapabilitiesStore.kt
package com.nx.android.data

import android.content.Context
import com.nx.android.data.PrefsStore.Companion.LIB_DEVICE_CAPS
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.DeviceCapabilitiesJson

/**
 * Las capacidades del teléfono, cacheadas y versionadas (Fase 2).
 *
 * El mecanismo es el mismo que el de los perfiles técnicos por juego (Fase 1):
 * un solo objeto JSON en [PrefsStore], clave [LIB_DEVICE_CAPS]. Se guarda la
 * sonda entera ([DeviceCapabilities]) con su esquema y su huella; la próxima
 * vez se lee la caché sin volver a sondear, salvo que algo haya cambiado:
 *
 * - otro esquema (`schemaVersion != 2`): la caché es de otra versión, se
 *   vuelve a sondear (la migración de esquema es volver a sondear: la sonda
 *   es barata una vez y siempre puede repetirse). Una caché de esquema 1
 *   (sin sonda Vulkan) se vuelve a sondear una vez y nunca se reutiliza
 *   como si tuviera sonda;
 * - otra huella ([DeviceCapabilities.fingerprint]): cambió el modelo, el
 *   Android, la versión de Vulkan, los Turnip instalados o los resultados
 *   de la sonda Vulkan (clase del controlador, funciones, extensiones);
 * - JSON roto o vacío: como si no hubiera caché.
 *
 * La huella no incluye la GPU GLES (leerla es la sonda cara que la caché
 * evita) ni la RAM ni el espacio libre (cambian solos y se vuelven a leer en
 * cada sonda completa; el chequeo viejo los lee en cada pantalla de todas
 * formas). Un cambio de controlador del sistema sin cambio de Android SÍ
 * invalida ahora la caché: la huella incluye los resultados de la sonda y
 * [DeviceCapsReader.readIdentity] corre la sonda Vulkan para compararla
 * (antes, sin sonda, ese cambio no se notaba). [refresh] sigue existiendo
 * para forzar el re-sondeo a mano (para el día en que haya un botón de
 * "volver a comprobar" en Ajustes, y para cuando la sonda no pueda correr
 * y la huella no note el cambio).
 *
 * Solo hardware y versiones; nada personal y nada que salga del teléfono.
 */
class DeviceCapabilitiesStore(private val prefs: PrefsStore) {

    /**
     * Las capacidades: de la caché si sigue valiendo, si no de una sonda
     * nueva (que se guarda). Nunca lanza: si hasta la sonda falla, devuelve
     * las capacidades vacías (todo "no se sabe").
     */
    @Synchronized
    fun get(context: Context): DeviceCapabilities {
        val cached = cached()
        if (cached != null && cached.schemaVersion == DeviceCapabilities.SCHEMA_VERSION) {
            val identity = runCatching { DeviceCapsReader.readIdentity(context) }.getOrNull()
            if (identity != null && identity == cached.fingerprint()) return cached
        }
        return refresh(context)
    }

    /** La caché tal cual, sin sondear: null si no hay nada guardado. */
    @Synchronized
    fun cached(): DeviceCapabilities? {
        val raw = prefs.str(LIB_DEVICE_CAPS, "")
        if (raw.isBlank()) return null
        // Un JSON roto decodifica a capacidades vacías (nunca lanza): get() lo
        // nota por la huella y vuelve a sondear.
        return DeviceCapabilitiesJson.decodeString(raw)
    }

    /** Vuelve a sondear el teléfono y guarda el resultado. Nunca lanza. */
    @Synchronized
    fun refresh(context: Context): DeviceCapabilities {
        val fresh = runCatching { DeviceCapsReader.readCapabilities(context) }
            .getOrDefault(DeviceCapabilities())
        runCatching { prefs.put(LIB_DEVICE_CAPS, DeviceCapabilitiesJson.encode(fresh).toString()) }
        return fresh
    }
}
