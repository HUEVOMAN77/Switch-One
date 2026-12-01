package com.nx.android.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import com.nx.android.data.drivers.Drivers
import com.nx.android.domain.CompatibilityCheck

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
}
