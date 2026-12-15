package com.nx.android.data.drivers

import android.content.Context
import com.nx.android.R
import com.nx.android.domain.drivers.Driver
import com.nx.android.domain.drivers.DriverNote
import com.nx.android.domain.drivers.DriverRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 一个可以拿到的驱动：叫什么、在哪儿、给哪一家的 GPU */
/**
 * App 能拿到的驱动：Adreno-Tools-Drivers 的 release v39 的三个构建，加上 Turnip 710 的两个构建
 * （通用版与专为 Switch 模拟器调优的版本），各自有固定的地址。
 *
 * 不去问 GitHub「最近有什么」：未认证的 API 每个地址每小时只给 60 次，手机在同一个出口地址后面，
 * 列表页常常打不开；固定的地址不会。版本要更新，就换一个地址。
 */
object DriverCatalog {

    private const val BASE = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v39/"
    private const val STEVEN_R4 = "https://github.com/StevenMXZ/Adreno-Tools-Drivers/releases/download/v27-r4/"
    private const val TURNIP_710 = "https://github.com/Vauzi-17/710/releases/download/4.6/"
    private const val TURNIP_710_48 = "https://github.com/Vauzi-17/710/releases/download/4.8/"
    private const val TURNIP_710_47 = "https://github.com/Vauzi-17/710/releases/download/4.7/"
    // El repositorio de referencia de drivers AdrenoTools para emuladores Android:
    // K11MCH1 (KIMCHI) publica ahí los Turnip compilados desde Mesa y los Qualcomm
    // extraídos, en formato AdrenoTools (.zip con meta.json + .so).
    private const val KIMCHI = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/"

    val RELEASES = listOf(
        // El orden de esta lista ES el orden de preferencia del automático
        // entre los drivers genéricos (AutoDriver.releaseFor toma el
        // primero que cubre la generación): primero el probado en la
        // Adreno 642L de Edward (Turnip 710 v4.6, Mesa 27, FighterZ y
        // Wonder corriendo con él), después su familia, y al final los
        // sin probar en esa GPU. Poner primero un genérico sin probar lo
        // convierte en el automático de todos los juegos: pasó con el
        // Turnip v26.0.0 R8 de KIMCHI (librería vulkan.ad07xx.so, meta
        // «Compiled from Source + unsupported gpu hacks»), que el
        // automático descargó para FighterZ en la 642L y lo cerró con
        // señal 11; por eso tampoco lleva compatible642L: su propio
        // paquete dice que es para otra generación con trucos, no que
        // soporte la 642L. Sigue en el catálogo para elegirlo a mano.
        // Vauzi-17/710: la familia probada en la 642L, v4.6 primero.
        DriverRelease("Turnip-710-720-722-v4.6.zip", "Turnip 710 v4.6", "710 720 & 722 v4.6",
            DriverNote.GPU_6XX_7XX_8XX, TURNIP_710 + "Turnip-710-720-722-v4.6.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        DriverRelease("Turnip-710-720-722-v4.7.zip", "Turnip 710 v4.7", "710 720 & 722 v4.7",
            DriverNote.GPU_6XX_7XX_8XX, TURNIP_710_47 + "Turnip-710-720-722-v4.7.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        DriverRelease("Turnip-710-720-722-v4.8.zip", "Turnip 710 v4.8", "710 720 & 722 v4.8",
            DriverNote.GPU_6XX_7XX_8XX, TURNIP_710_48 + "Turnip-710-720-722-v4.8.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        DriverRelease("Turnip-710-720-722-v4.8-unified.zip", "Turnip 710 v4.8 Unified", "710 720 & 722 v4.8-unified",
            DriverNote.GPU_6XX_7XX_8XX, TURNIP_710_48 + "Turnip-710-720-722-v4.8-unified.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        // StevenMXZ/Adreno-Tools-Drivers: Turnip v27.0.0 R4 unificado 6xx/7xx/8xx.
        DriverRelease("Turnip_v27.0.0-R4-Unified.zip", "Turnip 27.0.0 R4 Unified", "Turnip v27.0.0 Uni",
            DriverNote.GPU_6XX_7XX_8XX, STEVEN_R4 + "Turnip_v27.0.0-R4-Unified.zip",
            repo = "StevenMXZ/Adreno-Tools-Drivers", compatible642L = true),
        // K11MCH1/AdrenoToolsDrivers: Turnip v26.0.0 R8 (ad07xx, ver arriba).
        DriverRelease("Turnip_v26.0.0_R8.zip", "Turnip v26.0.0 R8 (KIMCHI)", "Mesa Turnip driver v26.0.0 - R8",
            DriverNote.GPU_6XX_7XX_8XX, KIMCHI + "Turnip_v26.0.0_R8.zip",
            repo = "K11MCH1/AdrenoToolsDrivers"),
        DriverRelease("Turnip_v26.0.0_R8_Gmem.zip", "Turnip v26.0.0 R8 Gmem (KIMCHI)", "Mesa Turnip driver v26.0.0 - R8 GMEM",
            DriverNote.GPU_6XX_7XX_8XX, KIMCHI + "Turnip_v26.0.0_R8_Gmem.zip",
            repo = "K11MCH1/AdrenoToolsDrivers"),
        DriverRelease("Turnip_v26.0.0_R8_Sysmem.zip", "Turnip v26.0.0 R8 Sysmem (KIMCHI)", "Mesa Turnip driver v26.0.0 - R8 SYSMEM",
            DriverNote.GPU_6XX_7XX_8XX, KIMCHI + "Turnip_v26.0.0_R8_Sysmem.zip",
            repo = "K11MCH1/AdrenoToolsDrivers"),
        // Los afinados para emulador de Switch (Gen7 los prefiere) y el resto.
        DriverRelease("Turnip-710-720-722-v4.8-sw.zip", "Turnip 710 v4.8 (Switch)", "710 720 & 722 v4.8-sw",
            DriverNote.GPU_7XX_8XX_SWITCH, TURNIP_710_48 + "Turnip-710-720-722-v4.8-sw.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        DriverRelease("Turnip-710-720-722-v4.6-sw.zip", "Turnip 710 v4.6 (Switch)", "710 720 & 722 v4.6-sw",
            DriverNote.GPU_7XX_8XX_SWITCH, TURNIP_710 + "Turnip-710-720-722-v4.6-sw.zip",
            repo = "Vauzi-17/710", compatible642L = true),
        DriverRelease("Turnip_v27.0.0-R4.zip", "Turnip 27.0.0 R4", "Turnip v27.0.0-R4",
            DriverNote.GPU_7XX, STEVEN_R4 + "Turnip_v27.0.0-R4.zip",
            repo = "StevenMXZ/Adreno-Tools-Drivers"),
        DriverRelease("Turnip_Gen8_V39.zip", "Turnip Gen8 V39", "Turnip Gen8 V39",
            DriverNote.GPU_8XX, BASE + "Turnip_Gen8_V39.zip",
            repo = "StevenMXZ/Adreno-Tools-Drivers"),
        DriverRelease("Turnip_v27.0.0-R2.zip", "Turnip 27.0.0-R2", "Turnip 27.0.0-R2",
            DriverNote.GPU_7XX, BASE + "Turnip_v27.0.0-R2.zip",
            repo = "StevenMXZ/Adreno-Tools-Drivers"),
        DriverRelease("Turnip_v27.0.0-R2-Oneui.zip", "Turnip 27.0.0-R2 (OneUI)", "Turnip 27.0.0-R2-Oneui",
            DriverNote.GPU_7XX_ONE_UI, BASE + "Turnip_v27.0.0-R2-Oneui.zip",
            repo = "StevenMXZ/Adreno-Tools-Drivers"),
    )

    /** 内置的那个（assets 里，不用网络） */
    val SHIPPED = RELEASES.first { it.file == "Turnip_Gen8_V39.zip" }

    /**
     * 下载一个驱动并装好。进度从 0 到 1。下载写进 cache 里的 .part 文件，装好了才算数——
     * 装坏了不会在 App 的目录里留下半个驱动。
     */
    suspend fun download(context: Context, release: DriverRelease, onProgress: (Float) -> Unit): Result<Driver> =
        withContext(Dispatchers.IO) {
            val tmp = File(File(context.cacheDir, "driver_download"), release.file + ".part")
            runCatching {
                tmp.parentFile?.mkdirs()
                val conn = (URL(release.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 60000
                    setRequestProperty("User-Agent", "nx2android")
                }
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: 0L
                    conn.inputStream.use { input ->
                        tmp.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                tmp.inputStream().use { Drivers.install(context, it).getOrThrow() }
            }.also { tmp.delete() }
        }
}
