package com.nx.android.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nx.android.data.drivers.Drivers
import com.nx.android.domain.CompatibilityCheck
import com.nx.android.domain.DeviceCapabilities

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
 * Java; leerlas pide JNI contra `libvulkan.so` (ver NOTAS.md). Esos campos
 * quedan en null ("no comprobado") hasta que exista esa sonda, y el chequeo
 * los trata como "no se sabe", nunca como que faltan.
 */
object DeviceCapsReader {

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
     * La lectura completa (Fase 2): todo lo que la app puede saber del teléfono
     * sin código nativo. Cada dato va con red, como en [read]: lo que no se
     * puede leer queda en su neutro (vacío / 0 / null = "no se sabe").
     *
     * La sonda de la GPU ([GlRendererProbe]) corre aquí: es la única parte
     * cara, y su resultado vive en la caché ([DeviceCapabilitiesStore]), así
     * que el teléfono se sondea una vez, no en cada pantalla.
     */
    fun readCapabilities(context: Context): DeviceCapabilities {
        val pm = context.packageManager
        val vulkan = vulkanVersion(pm)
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
     * Si cambia el modelo, el Android, la versión de Vulkan o los Turnip
     * instalados, la huella cambia y la caché se invalida.
     */
    fun readIdentity(context: Context): String {
        val pm = context.packageManager
        val drivers = runCatching { Drivers.list(context) }.getOrDefault(emptyList())
        return DeviceCapabilities(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            vulkanVersion = vulkanVersion(pm),
            turnipNames = drivers.map { it.label },
        ).fingerprint()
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
