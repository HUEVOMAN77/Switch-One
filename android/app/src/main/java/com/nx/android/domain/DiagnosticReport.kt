package com.nx.android.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * El informe de diagnóstico de un juego (Fase 3): qué etapa falló, qué se
 * recuperó, las capacidades del teléfono (Fase 2) y la versión del juego,
 * en un texto que se puede ver y compartir.
 *
 * Sin datos privados por construcción: el informe solo recibe los datos que
 * se le pasan (nombre del juego, Title ID, versión, etapa, resultado, la
 * línea fatal ya saneada y las capacidades del teléfono), nunca rutas de
 * archivos, ni claves, ni nombres de archivos del jugador, ni datos de
 * partidas. Como cinturón extra, el texto final tapa cualquier cosa con
 * pinta de ruta (`/...`). Las etiquetas de etapa, resultado y acciones
 * vienen ya localizadas desde la pantalla (los recursos `safeboot_*`): este
 * constructor solo las coloca.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object DiagnosticReport {

    /**
     * El informe en texto. `verdictLabel` es null cuando no se calculó el
     * veredicto de compatibilidad (Fase 2) para este juego. `cacheStatus` y
     * `cacheSize` son la caché de sombreadores de este juego (Fase 1 de
     * "Fases 1 a 10"): null cuando no se inspeccionó, y entonces la línea
     * no sale (los informes viejos y sus pruebas no cambian).
     */
    fun build(
        gameName: String,
        titleId: String,
        gameVersion: String,
        entry: BootLedgerEntry,
        stageLabel: String,
        outcomeLabel: String,
        recoveryLabels: List<String>,
        model: String,
        androidRelease: String,
        gpuRenderer: String,
        vulkanVersion: String,
        totalRamBytes: Long,
        verdictLabel: String?,
        appVersion: String,
        cacheStatus: String? = null,
        cacheSize: String? = null,
    ): String {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val text = buildString {
            append("Informe de diagnóstico — Switch One\n")
            append("Juego: ").append(gameName.ifBlank { "—" }).append('\n')
            append("Title ID: ").append(titleId.ifBlank { "—" }).append('\n')
            append("Versión del juego: ").append(gameVersion.ifBlank { "—" }).append('\n')
            append('\n')
            if (entry.isEmpty) {
                append("Sin arranques registrados todavía.\n")
            } else {
                append("Último arranque: ")
                    .append(if (entry.lastStartedAt > 0) date.format(Date(entry.lastStartedAt)) else "—")
                    .append('\n')
                append("Etapa alcanzada: ").append(stageLabel).append('\n')
                append("Resultado: ").append(outcomeLabel).append('\n')
                append("Duración: ")
                    .append(if (entry.lastElapsedMs > 0) "${entry.lastElapsedMs / 1000} s" else "—")
                    .append('\n')
                append("Modo seguro: ").append(if (entry.lastSafeMode) "sí" else "no").append('\n')
                if (entry.lastFatalLine.isNotBlank()) {
                    append("Línea fatal: ").append(entry.lastFatalLine).append('\n')
                }
                if (entry.lastStage == BootStage.READY || entry.lastOutcome == BootOutcome.OK) {
                    append("El juego llegó a presentar imágenes.\n")
                }
                append('\n')
                append("Recuperación aplicada: ")
                    .append(if (recoveryLabels.isEmpty()) "ninguna" else recoveryLabels.joinToString(", "))
                    .append('\n')
                append("Recuperaciones seguidas sin arrancar bien: ")
                    .append(entry.consecutiveRecoveries).append('\n')
            }
            if (cacheStatus != null) {
                append("Caché de sombreadores: ").append(cacheStatus)
                if (cacheSize != null) append(" (").append(cacheSize).append(')')
                append('\n')
            }
            append('\n')
            append("Teléfono:\n")
            append("Modelo: ").append(model.ifBlank { "?" }).append('\n')
            append("Android: ").append(androidRelease.ifBlank { "?" }).append('\n')
            append("GPU: ").append(gpuRenderer.ifBlank { "?" }).append('\n')
            append("Vulkan: ").append(vulkanVersion.ifBlank { "?" }).append('\n')
            append("RAM: ").append(if (totalRamBytes > 0) "%.1f GB".format(totalRamBytes / 1073741824.0) else "?").append('\n')
            append("Veredicto de compatibilidad: ").append(verdictLabel ?: "sin comprobar").append('\n')
            append('\n')
            append("Switch One ").append(appVersion.ifBlank { "?" }).append('\n')
            append("Este informe no contiene rutas de archivos, claves ni datos de partidas.\n")
        }
        // Cinturón extra: nada con pinta de ruta ni ningún par clave=valor
        // sobrevive en el informe.
        return text
            .replace(Regex("/\\S*"), "…")
            .replace(
                Regex("(?i)\\b[\\w.-]*(key|token|secret|password|passwd|clave)[\\w.-]*\\s*=\\s*\\S+"),
                "…",
            )
    }
}
