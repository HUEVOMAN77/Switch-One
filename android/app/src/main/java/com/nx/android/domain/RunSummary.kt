package com.nx.android.domain

import org.json.JSONObject

/**
 * El resumen de una corrida (KYVREN 1.1 «Sistema Dual», Fase 0): lo que el host
 * midió de verdad en esa partida y dejó en `run-summary.json` dentro del
 * paquete del juego, junto al registro. Es la fuente de las fases siguientes
 * (FPS por build ID, reglas de driver, tarjeta de diagnóstico): se decide con
 * corridas medidas, no con suposiciones.
 *
 * Puro Kotlin sin Android, salvo el JSON (como [BootLedgerEntry]): las pruebas
 * corren en la JVM. Un resumen roto, de otro esquema o a medias devuelve null:
 * nunca tumba la app ni inventa un número. Campo que el host no pudo medir
 * (GPU sin Vulkan, temperatura que el teléfono no deja leer, fps sin frames)
 * va nulo aquí también.
 *
 * Sin datos personales: ni rutas, ni nombres de archivo del jugador, ni
 * claves. El driver va por nombre corto («system» o la librería), el modo
 * dice si el juego se leyó del archivo original (`mount`) o del paquete
 * clásico (`package`), y el desenlace dice cómo terminó la corrida que se
 * conoce: `running` es la última copia periódica de una partida que murió sin
 * despedirse (salir del menú mata el proceso), no un «salió bien».
 */
data class RunSummary(
    val outcome: String,
    val titleId: String?,
    val mode: String,
    val mainBuildId: String?,
    val gameVersion: String?,
    val deviceModel: String?,
    val soc: String?,
    val platform: String?,
    val android: String?,
    val ramTotalGb: Double?,
    val gpu: String?,
    val driverLibrary: String?,
    val driverName: String?,
    val frames: Long,
    val spanS: Double,
    val fpsMean: Double?,
    val fpsMin: Double?,
    val frametimeP95Ms: Long?,
    val pauses: Long,
    val ramPeakMb: Double?,
    val thermalSocPeakC: Int?,
    val thermalBatteryPeakC: Int?,
    val capturedShadersPending: Long,
    val stubsCalled: List<StubCall>,
    val stubsCalledTotal: Int,
    val importsMissing: List<String>,
    val importsMissingTotal: Int,
) {
    data class StubCall(val name: String, val calls: Long)

    /** La corrida fue en Modo Montaje (leyendo del archivo original). */
    val mounted: Boolean get() = mode == "mount"

    /** Hubo frames de verdad: los fps de este resumen se pueden citar. */
    val measured: Boolean get() = frames > 1 && fpsMean != null

    companion object {
        const val FILE = "run-summary.json"
        const val PREV_FILE = "run-summary.prev.json"
        const val SCHEMA = 1

        /** El resumen de ese JSON, o null si no es un resumen válido de este esquema. */
        fun parse(text: String): RunSummary? = try {
            val o = JSONObject(text)
            if (o.optInt("schema", -1) != SCHEMA) null else {
                val device = o.optJSONObject("device")
                val driver = o.optJSONObject("driver")
                val thermal = o.optJSONObject("thermal_peak_c")
                RunSummary(
                    outcome = o.optString("outcome", "running"),
                    titleId = o.strOrNull("title_id"),
                    mode = o.optString("mode", "package"),
                    mainBuildId = o.strOrNull("main_build_id"),
                    gameVersion = o.strOrNull("game_version"),
                    deviceModel = device?.strOrNull("model"),
                    soc = device?.strOrNull("soc"),
                    platform = device?.strOrNull("platform"),
                    android = device?.strOrNull("android"),
                    ramTotalGb = device?.doubleOrNull("ram_total_gb"),
                    gpu = device?.strOrNull("gpu"),
                    driverLibrary = driver?.strOrNull("library"),
                    driverName = driver?.strOrNull("name"),
                    frames = o.optLong("frames", 0),
                    spanS = o.optDouble("span_s", 0.0),
                    fpsMean = o.doubleOrNull("fps_mean"),
                    fpsMin = o.doubleOrNull("fps_min"),
                    frametimeP95Ms = o.longOrNull("frametime_p95_ms"),
                    pauses = o.optLong("pauses", 0),
                    ramPeakMb = o.doubleOrNull("ram_peak_mb"),
                    thermalSocPeakC = thermal?.intOrNull("soc"),
                    thermalBatteryPeakC = thermal?.intOrNull("battery"),
                    capturedShadersPending = o.optLong("captured_shaders_pending", 0),
                    stubsCalled = o.optJSONArray("stubs_called")?.let { arr ->
                        (0 until arr.length()).mapNotNull { i ->
                            arr.optJSONObject(i)?.let { s ->
                                s.strOrNull("name")?.let { StubCall(it, s.optLong("calls", 0)) }
                            }
                        }
                    } ?: emptyList(),
                    stubsCalledTotal = o.optInt("stubs_called_total", 0),
                    importsMissing = o.optJSONArray("imports_missing")?.let { arr ->
                        (0 until arr.length()).mapNotNull { i -> arr.optString(i).ifEmpty { null } }
                    } ?: emptyList(),
                    importsMissingTotal = o.optInt("imports_missing_total", 0),
                )
            }
        } catch (_: Exception) {
            null
        }

        private fun JSONObject.strOrNull(key: String): String? =
            if (isNull(key)) null else optString(key).ifEmpty { null }

        private fun JSONObject.doubleOrNull(key: String): Double? =
            if (isNull(key) || !has(key)) null else optDouble(key).takeUnless { it.isNaN() }

        private fun JSONObject.longOrNull(key: String): Long? =
            if (isNull(key) || !has(key)) null else optLong(key)

        private fun JSONObject.intOrNull(key: String): Int? =
            if (isNull(key) || !has(key)) null else optInt(key)
    }
}
