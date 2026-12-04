// Ruta en el repo: android/app/src/main/java/com/nx/android/data/DeviceCapsReader.kt
package com.nx.android.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nx.android.data.drivers.Drivers
import com.nx.android.domain.CompatibilityCheck
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.drivers.Driver
import com.nx.android.game.Native
import java.io.File

/**
 * Lo que este teléfono tiene, para el chequeo de compatibilidad: la versión de
 * Vulkan del sistema, si hay un Turnip instalado, la RAM y el espacio libre.
 *
 * Se lee una sola vez por pantalla (Builds, detalle del juego, biblioteca) y se
 * pasa hacia abajo: leerlo es barato, pero no hace falta repetirlo en cada fila.
 *
 * La versión de Vulkan sale del PackageManager, que es la forma oficial de
 * preguntarlo sin abrir un contexto de Vulkan: `FEATURE_VULKAN_HARDWARE_VERSION`
 * con la versión pedida dice si el teléfono la tiene o una mayor. Si el teléfono
 * no reporta ni 1.1, la versión queda en 0 y el chequeo lo dice ("no se pudo
 * comprobar") en vez de inventar un número.
 *
 * El espacio libre es el del almacenamiento privado de la app (filesDir), que es
 * donde van el trabajo del port y el paquete cuando el destino es interno. Si el
 * jugador porta a una tarjeta SD, el espacio de la tarjeta no se mira: el chequeo
 * lo dice en sus notas, no en la pantalla.
 *
 * Cada lectura va con red: si algo falla, ese dato queda en su valor neutro
 * (0 / false) y el chequeo lo trata como "no se sabe", nunca como un veredicto.
 *
 * Fase 2: además de [read] (que sigue igual, barato, para las pantallas de
 * siempre), [readCapabilities] lee TODO lo que la app puede saber del teléfono
 * sin código nativo (modelo, Android, ABI, GPU por GLES, Vulkan, memoria,
 * pantalla) en un [DeviceCapabilities]. La sonda cara (la GPU por EGL) solo se
 * hace ahí, y su resultado se cachea en [DeviceCapabilitiesStore]: las
 * pantallas que solo necesitan lo de siempre siguen llamando a [read].
 *
 * Lo que NO se lee aquí (y por qué): las extensiones y funciones de Vulkan
 * (`VK_KHR_dynamic_rendering`, compresión BC, ...) no tienen API pública de
 * Java; leerlas pide JNI contra `libvulkan.so`. Esa sonda existe ahora:
 * [readCapabilities] llama a `Native.probeVulkanCaps()` (la declaración la
 * pone el bloque nativo en [com.nx.android.game.Native]) y llena esos
 * campos con lo que devuelve; si la sonda no está (biblioteca vieja sin el
 * símbolo, biblioteca sin cargar, JSON nulo o roto), los campos quedan en
 * null ("no comprobado") y todo lo demás se lee como siempre. Los límites
 * que la sonda mide (`maxImageDimension2D`, ...) se parsean pero no se
 * persisten: el modelo no tiene campos para ellos en esta fase.
 *
 * La identidad ([readIdentity]) también corre la sonda Vulkan: la huella
 * ([DeviceCapabilities.fingerprint]) incluye los resultados de la sonda, así
 * que comparar una identidad sin sonda con una caché con sonda no acertaría
 * nunca. La sonda Vulkan es solo instancia y enumeración (sin crear
 * dispositivo ni contexto): barata, y distinta de la sonda GLES cara, que
 * la identidad sigue sin correr.
 */
object DeviceCapsReader {

    /**
     * Interruptor de la sonda Vulkan nativa (2026-12-03, crash al abrir el
     * detalle): en false, [probeVulkan] no toca JNI y devuelve null, y las
     * capacidades quedan en "no comprobado" — el comportamiento de antes de
     * la Prioridad 2. Poner en true solo para medirla en el teléfono con el
     * logcat a mano (ver NOTAS.md en crash-detalle-ajustes): si al abrir un
     * detalle la app se cierra con la sonda prendida y abre con la sonda
     * apagada, el fallo es nativo y el tombstone dice en qué línea de C.
     */
    private const val PROBE_ENABLED = false

    fun read(context: Context): CompatibilityCheck.DeviceCaps {
        val pm = context.packageManager
        val vulkan = when {
            runCatching {
                pm.hasSystemFeature(
                    PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
                    CompatibilityCheck.VULKAN_1_3,
                )
            }.getOrDefault(false) -> CompatibilityCheck.VULKAN_1_3
            runCatching {
                pm.hasSystemFeature(
                    PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
                    CompatibilityCheck.VULKAN_1_1,
                )
            }.getOrDefault(false) -> CompatibilityCheck.VULKAN_1_1
            else -> 0
        }
        val mem = ActivityManager.MemoryInfo()
        runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.getMemoryInfo(mem)
        }
        val turnip = runCatching { Drivers.list(context) }.getOrDefault(emptyList()).isNotEmpty()
        val free = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
        return CompatibilityCheck.DeviceCaps(
            vulkanVersion = vulkan,
            turnipInstalled = turnip,
            totalRamBytes = mem.totalMem,
            freeSpaceBytes = free,
        )
    }

    /**
     * La lectura completa (Fase 2 + sonda Vulkan): todo lo que la app puede
     * saber del teléfono, con la sonda nativa donde Kotlin no llega. Cada
     * dato va con red, como en [read]: lo que no se puede leer queda en su
     * neutro (vacío / 0 / null = "no se sabe").
     *
     * La sonda de la GPU ([GlRendererProbe]) corre aquí: es la única parte
     * cara, y su resultado vive en la caché ([DeviceCapabilitiesStore]), así
     * que el teléfono se sondea una vez, no en cada pantalla. La sonda
     * Vulkan ([probeVulkan]) corre también aquí: si devuelve un JSON
     * válido, llena los 8 campos de sonda (`vulkanExtensionsProbed`,
     * `vulkanExtensions`, los 6 tri-estado), la clase del controlador
     * (`vulkanDriverKind`) y la versión exacta (`vulkanVersion`, solo si la
     * sonda trae una `api` mayor que 0; si no, conserva la de
     * PackageManager). Si devuelve null o el JSON no se entiende, los
     * campos de sonda quedan en null/false/vacío y todo lo demás se lee
     * como hoy.
     */
    fun readCapabilities(context: Context): DeviceCapabilities {
        val pm = context.packageManager
        val probe = probeVulkan()
        val vulkan = probe?.api?.takeIf { it > 0 } ?: vulkanVersion(pm)
        val level = runCatching {
            when {
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL, 1) -> 1
                pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL) -> 0
                else -> -1
            }
        }.getOrDefault(-1)
        val mem = ActivityManager.MemoryInfo()
        runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.getMemoryInfo(mem)
        }
        val drivers = runCatching { Drivers.list(context) }.getOrDefault(emptyList())
        val free = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
        val metrics = runCatching { context.resources.displayMetrics }.getOrNull()
        val gl = runCatching { GlRendererProbe.probe() }.getOrNull()
        return DeviceCapabilities(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            glVendor = gl?.vendor.orEmpty(),
            glRenderer = gl?.renderer.orEmpty(),
            glVersion = gl?.version.orEmpty(),
            glMaxTextureSize = gl?.maxTextureSize ?: 0,
            vulkanVersion = vulkan,
            vulkanLevel = level,
            turnipInstalled = drivers.isNotEmpty(),
            turnipNames = drivers.map { it.label },
            // M5: un JSON que se entiende pero dice probed=false no es un sondeo
            // que corrió: antes se marcaba como sondeado igual y la huella de la
            // caché ya no coincidía con la de un intento sin sonda.
            vulkanExtensionsProbed = probe?.probed == true,
            vulkanExtensions = probe?.extensions ?: emptySet(),
            dynamicRendering = probe?.dynamicRendering,
            timelineSemaphore = probe?.timelineSemaphore,
            imagelessFramebuffer = probe?.imagelessFramebuffer,
            bcCompression = probe?.bcCompression,
            astcCompression = probe?.astcCompression,
            etc2Compression = probe?.etc2Compression,
            vulkanDriverKind = probe?.driver.orEmpty(),
            totalRamBytes = mem.totalMem,
            freeSpaceBytes = free,
            screenWidthPx = metrics?.widthPixels ?: 0,
            screenHeightPx = metrics?.heightPixels ?: 0,
            screenDensityDpi = metrics?.densityDpi ?: 0,
            probedAt = System.currentTimeMillis(),
        )
    }

    /**
     * La identidad barata del teléfono y su controlador (Fase 2): lo que la
     * caché compara para saber si sigue valiendo, sin la sonda cara de la GPU.
     * Si cambia el modelo, el Android, la versión de Vulkan, los Turnip
     * instalados o los resultados de la sonda Vulkan, la huella cambia y la
     * caché se invalida.
     *
     * Corre la sonda Vulkan ([probeVulkan]), no la GLES: la huella incluye
     * los resultados de la sonda, y sin ellos la comparación no acertaría
     * nunca (la caché con sonda nunca sería igual a una identidad sin sonda).
     * La sonda Vulkan es barata (instancia y enumeración, sin dispositivo ni
     * contexto); la cara sigue siendo la GLES, que aquí no corre.
     */
    fun readIdentity(context: Context): String {
        val pm = context.packageManager
        val drivers = runCatching { Drivers.list(context) }.getOrDefault(emptyList())
        val probe = probeVulkan()
        return DeviceCapabilities(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            vulkanVersion = probe?.api?.takeIf { it > 0 } ?: vulkanVersion(pm),
            turnipNames = drivers.map { it.label },
            // M5: un JSON que se entiende pero dice probed=false no es un sondeo
            // que corrió: antes se marcaba como sondeado igual y la huella de la
            // caché ya no coincidía con la de un intento sin sonda.
            vulkanExtensionsProbed = probe?.probed == true,
            vulkanExtensions = probe?.extensions ?: emptySet(),
            dynamicRendering = probe?.dynamicRendering,
            timelineSemaphore = probe?.timelineSemaphore,
            imagelessFramebuffer = probe?.imagelessFramebuffer,
            bcCompression = probe?.bcCompression,
            astcCompression = probe?.astcCompression,
            etc2Compression = probe?.etc2Compression,
            vulkanDriverKind = probe?.driver.orEmpty(),
        ).fingerprint()
    }

    /**
     * La sonda Vulkan nativa, si está disponible y mide algo. Nunca lanza:
     * si la biblioteca no está cargada o no trae el símbolo (biblioteca
     * vieja), si devuelve null o si el JSON no se entiende, es null y los
     * campos de sonda quedan en "no comprobado". Un JSON que se entiende es
     * un sondeo que corrió (el lado nativo devuelve null cuando no puede
     * sondear); la clave `"probed"` del JSON no se usa como puerta aquí
     * (ver [parseVulkanProbeJson]).
     *
     * DESACTIVADA por [PROBE_ENABLED] (2026-12-03): la sonda nunca devolvió
     * un resultado en el Nova 10 y abrir el detalle de un juego —que la
     * corre en cada apertura vía `DeviceCapabilitiesStore.get()` →
     * `readIdentity()`— cerraba la app de inmediato, cada vez. Un fallo
     * nativo (segfault en libvkprobe.so o en el controlador) no lo atrapa
     * ningún runCatching: mata el proceso sin dejar rastro en Java, y por
     * eso los arreglos Java (A1/A2/A3 de la auditoría) no lo movieron.
     */
    private fun probeVulkan(): VulkanProbeResult? {
        if (!PROBE_ENABLED) return null
        val json = runCatching { Native.probeVulkanCaps() }.getOrNull() ?: return null
        return runCatching { parseVulkanProbeJson(json) }.getOrNull()
    }

    /**
     * La sonda del Turnip instalado, bajo demanda (mejoras mejores, ítem 2):
     * mide el controlador de la ruta que se le pase (una .so de
     * [Drivers.list] o de `GameConfig.vulkanDriver`) con la misma sonda
     * nativa que [probeVulkan], pero a través de adrenotools — el mismo
     * camino por el que el host carga ese controlador al jugar — y devuelve
     * el mismo [VulkanProbeResult]. Nunca lanza: ruta vacía, archivo que no
     * existe, sonda sin símbolo o JSON roto son null.
     *
     * Efímera: no toca la caché ([DeviceCapabilitiesStore]) ni el modelo:
     * el detalle del juego y Ajustes la muestran tal cual se midió y se
     * olvida al salir de la pantalla. Tampoco cambia el veredicto del
     * chequeo: solo explica si ese Turnip trae lo que el host necesita.
     */
    fun probeDriver(path: String): VulkanProbeResult? {
        if (path.isBlank()) return null
        if (!File(path).isFile) return null
        val json = runCatching { Native.probeVulkanCapsForDriverSafe(path) }.getOrNull() ?: return null
        return runCatching { parseVulkanProbeJson(json) }.getOrNull()
    }

    /**
     * Qué Turnip probar en el detalle de un juego: el elegido en sus opciones
     * de ejecución ([selectedDriver]) cuando sigue instalado; si no, el primero
     * de la lista ([installed] viene ordenada por etiqueta, como
     * [Drivers.list]); null cuando no hay ningún Turnip instalado. Una ruta
     * elegida que ya no está instalada no se prueba a ciegas: se prueba el
     * primero instalado, y la pantalla muestra la etiqueta de ese, no la de
     * la ruta vieja.
     */
    fun turnipProbePath(selectedDriver: String, installed: List<Driver>): String? {
        if (selectedDriver.isNotBlank() &&
            installed.any { it.library.absolutePath == selectedDriver }) return selectedDriver
        return installed.firstOrNull()?.library?.absolutePath
    }

    /** La versión de Vulkan por PackageManager (1.3, 1.1, o 0 si no se pudo leer). */
    private fun vulkanVersion(pm: PackageManager): Int = when {
        runCatching {
            pm.hasSystemFeature(
                PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
                CompatibilityCheck.VULKAN_1_3,
            )
        }.getOrDefault(false) -> CompatibilityCheck.VULKAN_1_3
        runCatching {
            pm.hasSystemFeature(
                PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
                CompatibilityCheck.VULKAN_1_1,
            )
        }.getOrDefault(false) -> CompatibilityCheck.VULKAN_1_1
        else -> 0
    }
}
