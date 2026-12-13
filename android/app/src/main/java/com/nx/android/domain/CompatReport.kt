package com.nx.android.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * El informe de compatibilidad de un juego (Fase 8 de "Fases 1 a 10"):
 * un texto por juego que junta lo que ya existe — el libro de arranques
 * de la Fase 3, la base local de la Fase 4, los informes de pruebas de la
 * Fase 5, la última configuración funcional de la Fase 1, las capacidades
 * del teléfono de la Fase 2, la caché de la Fase 1 de este plan, la memoria
 * de la Fase 2 de este plan y el resultado de la búsqueda de mods y
 * traducciones de la Fase 7 — en un texto claro que el jugador revisa
 * antes de compartir, guarda como archivo y comparte con `ACTION_SEND`
 * (el mismo mecanismo que el informe de diagnóstico de la Fase 3).
 *
 * No copia los datos a otro sitio: cada sección se arma en el momento
 * desde los repositorios que ya existen (la pantalla pasa los datos y
 * las etiquetas ya localizadas, como hace `DiagnosticReport.build`).
 *
 * Redacción obligatoria, por construcción:
 * - Solo Title ID, versión del juego, modelo del teléfono, GPU, Vulkan,
 *   preajuste y resultados. Sin claves (`prod.keys`, claves de API), sin
 *   rutas personales completas, sin tokens ni secretos, sin hashes de
 *   archivos del juego que identifiquen su copia: el informe nunca
 *   recibe un hash, una ruta ni una clave, y como cinturón extra el
 *   texto final tapa cualquier cosa con pinta de ruta, cualquier par
 *   `clave=valor` sospechoso, cualquier token `Bearer` y cualquier
 *   cadena de 64 hex (un hash). Es el mismo cinturón que
 *   `DiagnosticReport` (rutas y pares `clave=valor`), más el `Bearer`
 *   y el hash de 64 hex.
 * - Cada sección dice de dónde sale y cuándo se tomó (su `sourceName`
 *   y su fecha): el informe es el último resultado registrado, nunca
 *   una promesa (el pie lo dice así, como la Fase 4).
 * - Una fuente que falta no tumba el informe: su sección dice que
 *   todavía no hay datos (`labels.noData`) y el resto sale igual.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object CompatReport {

    /** La carpeta de informes dentro del paquete del juego. */
    const val REPORTS_DIR = "reports"

    private val PATH = Regex("/\\S*")
    private val KEY_VALUE =
        Regex("(?i)\\b[\\w.-]*(key|token|secret|password|passwd|clave)[\\w.-]*\\s*=\\s*\\S+")
    private val BEARER = Regex("(?i)\\bbearer\\s+\\S+")
    private val HASH64 = Regex("\\b[0-9a-fA-F]{64}\\b")

    /**
     * El texto saneado: sin rutas, sin pares `clave=valor` sospechosos,
     * sin tokens `Bearer` y sin hashes de 64 hex. Un texto limpio sale
     * intacto (sin `/`, sin `=`, sin `Bearer`, sin 64 hex seguidos).
     * Ojo: una barra suelta también se tapa (como en
     * `DiagnosticReport`): las etiquetas del informe no usan "y/o" ni
     * fracciones con barra.
     */
    fun redact(text: String): String = text
        .replace(PATH, "…")
        .replace(KEY_VALUE, "…")
        .replace(BEARER, "…")
        .replace(HASH64, "…")

    /**
     * El nombre del archivo del informe: Title ID + fecha y hora
     * (`0100000000010000-2026-12-03-2130.txt`). Un Title ID vacío o
     * sin letras ni números se guarda como `juego`.
     */
    fun fileName(titleId: String, now: Long): String {
        val clean = titleId.uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .ifEmpty { "juego" }
        val date = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(now))
        return "$clean-$date.txt"
    }
}

/** Todas las etiquetas del informe, ya localizadas (las pasa la pantalla). */
data class CompatReportLabels(
    val header: String,
    val game: String,
    val titleId: String,
    val gameVersion: String,
    val generated: String,
    val deviceTitle: String,
    val model: String,
    val android: String,
    val gpu: String,
    val vulkan: String,
    val ram: String,
    val verdict: String,
    val profileTitle: String,
    val preset: String,
    val lastWorking: String,
    val bootTitle: String,
    val stage: String,
    val outcome: String,
    val duration: String,
    val safeMode: String,
    val fatalLine: String,
    val recovery: String,
    val yes: String,
    val no: String,
    val recordTitle: String,
    val result: String,
    val recorded: String,
    val bootTime: String,
    val issues: String,
    val testsTitle: String,
    val firstImage: String,
    val shaders: String,
    val presents: String,
    val memoryApprox: String,
    val cacheGrowth: String,
    val cacheTitle: String,
    val cacheStatus: String,
    val cacheSize: String,
    val memoryTitle: String,
    val freeRam: String,
    val freeSpace: String,
    val modsTitle: String,
    val search: String,
    val installed: String,
    val logTitle: String,
    val source: String,
    val none: String,
    val noData: String,
    val notPromise: String,
    val noSecrets: String,
    /** El audio (Fase 10): título de la sección y sus etiquetas. */
    val audioTitle: String = "",
    val audioErrors: String = "",
    val audioSounding: String = "",
    val audioSilent: String = "",
)

/** El teléfono (Fase 2): modelo, Android, GPU, Vulkan, RAM y veredicto. */
data class CompatReportDevice(
    val model: String,
    val androidRelease: String,
    val gpuRenderer: String,
    val vulkanVersion: String,
    val totalRamBytes: Long,
    val verdictLabel: String?,
    /** Cuándo se sondearon las capacidades. */
    val probedAt: Long,
    /** De dónde sale: el título de la sección, ya localizado. */
    val sourceName: String,
)

/** La configuración del juego (Fase 1): preajuste y última funcional. */
data class CompatReportProfile(
    val presetLabel: String,
    val lastWorkingPresetLabel: String?,
    /** Cuándo se guardó este perfil por última vez. */
    val modifiedAt: Long,
    val sourceName: String,
)

/** El último arranque (Fase 3): etapa, resultado, duración y recuperación. */
data class CompatReportBoot(
    val stageLabel: String,
    val outcomeLabel: String,
    val startedAt: Long,
    val elapsedMs: Long,
    val safeMode: Boolean,
    /** La línea fatal, ya saneada por el analizador (sin rutas). */
    val fatalLine: String,
    val recoveryLabels: List<String>,
    val sourceName: String,
)

/** El último resultado registrado (Fase 4): la foto fechada del intento. */
data class CompatReportRecord(
    val outcomeLabel: String,
    val recordedAt: Long,
    /** El tiempo de arranque ya en texto corto ("45 s"), null si no se supo. */
    val bootTimeLabel: String?,
    val gpu: String,
    val presetLabel: String,
    val gameVersion: String,
    val issueLabels: List<String>,
    val sourceName: String,
)

/** El informe de UNA prueba (Fase 5): el mismo formato para los tres preajustes. */
data class CompatReportTrial(
    val presetLabel: String,
    val outcomeLabel: String,
    val stageLabel: String,
    /** La primera imagen ya en texto corto, null si no hubo. */
    val firstImageLabel: String?,
    /** El tiempo de arranque ya en texto corto, null si no se supo. */
    val bootTimeLabel: String?,
    /** Los sombreadores ya en texto ("1234 of 2000" o "1234"). */
    val shadersLabel: String,
    val presents: Long,
    /** La memoria aproximada ya en texto, null si no se supo. */
    val memoryLabel: String?,
    /** Cuánto creció la caché ya en texto, null si no creció o no se supo. */
    val cacheGrowthLabel: String?,
    /** La primera línea fatal, ya saneada (sin rutas), o vacía. */
    val fatalLine: String,
    val endedAt: Long,
)

/** La caché de sombreadores de este juego (Fase 1 de este plan). */
data class CompatReportCache(
    val statusLabel: String,
    /** El tamaño ya en texto, null cuando no hay archivo que medir. */
    val sizeLabel: String?,
    val lastModifiedAt: Long,
    val sourceName: String,
)

/** La memoria de ahora mismo (Fase 2 de este plan). */
data class CompatReportMemory(
    val freeRamLabel: String,
    val totalRamLabel: String,
    val freeSpaceLabel: String,
    /** Las razones de la recomendación, ya en texto (frases enteras). */
    val reasonLabels: List<String>,
    /** Cuándo se leyó la memoria (al abrir el detalle). */
    val readAt: Long,
    val sourceName: String,
)

/** Un resultado de la búsqueda de mods (Fase 7): nombre, autor, origen y verificación. */
data class CompatReportMod(
    val name: String,
    val author: String,
    /** Solo el dominio de la fuente (p. ej. "nexusmods.com"): nunca la URL entera. */
    val sourceDomain: String,
    /** El resultado de la verificación, ya localizado (verificado / incompatible / sin verificar). */
    val matchLabel: String,
    /** El estado en el historial, ya localizado (aceptado / instalado / ...), null si no está. */
    val statusLabel: String?,
)

/** La búsqueda de mods y traducciones (Fase 7) y lo instalado de ella. */
data class CompatReportMods(
    val lastSearchAt: Long,
    /** Los resultados de la última búsqueda de este juego. */
    val results: List<CompatReportMod>,
    /** Lo instalado (o aceptado) de este juego, del historial. */
    val installed: List<CompatReportMod>,
    val sourceName: String,
)

/** Un error de audio (Fase 10): cuándo, qué clase y qué estaba sonando. */
data class CompatReportAudioError(
    val at: Long,
    /** La clase del error, ya localizada. */
    val kindLabel: String,
    /** La línea del host, ya saneada (sin rutas), o vacía. */
    val detail: String,
    /** Qué estaba sonando, ya localizado ("sonaba" / "en silencio"), null si no se supo. */
    val soundingLabel: String?,
)

/** Los errores de audio de este juego (Fase 10). */
data class CompatReportAudio(
    /** Los errores, los últimos primero (vacío = ninguno registrado). */
    val errors: List<CompatReportAudioError>,
    val sourceName: String,
)

/**
 * Todo lo que lleva el informe. Las etiquetas vienen ya localizadas; los
 * datos, de los repositorios que ya existen. Cada sección es null cuando
 * no hay datos de esa fuente (su sección dice que no hay datos). `mods`
 * solo se incluye cuando `includeMods` es verdad y hay algo que contar;
 * el registro completo (`logText`) solo cuando `includeLogs` es verdad
 * (por defecto no: solo el resumen).
 */
data class CompatReportInput(
    val gameName: String,
    val titleId: String,
    val gameVersion: String,
    val appVersion: String,
    val generatedAt: Long,
    val labels: CompatReportLabels,
    val device: CompatReportDevice? = null,
    val profile: CompatReportProfile? = null,
    val boot: CompatReportBoot? = null,
    val record: CompatReportRecord? = null,
    val tests: List<CompatReportTrial> = emptyList(),
    val cache: CompatReportCache? = null,
    val memory: CompatReportMemory? = null,
    val mods: CompatReportMods? = null,
    /** Los errores de audio de este juego (Fase 10): null cuando la sección
     *  no se incluye (los informes viejos no la traen). */
    val audio: CompatReportAudio? = null,
    val includeMods: Boolean = true,
    val includeLogs: Boolean = false,
    val logText: String = "",
)

/** El informe armado (puro: mismas entradas, misma salida). */
object CompatReportBuilder {

    private val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun dateOf(at: Long): String =
        if (at > 0L) date.format(Date(at)) else "—"

    private fun formatRam(bytes: Long): String =
        if (bytes > 0L) "%.1f GB".format(bytes / 1073741824.0) else "?"

    fun build(input: CompatReportInput): String {
        val labels = input.labels
        val text = buildString {
            append(labels.header).append('\n')
            append(labels.game).append(": ")
                .append(input.gameName.ifBlank { "—" }).append('\n')
            append(labels.titleId).append(": ")
                .append(input.titleId.ifBlank { "—" }).append('\n')
            append(labels.gameVersion).append(": ")
                .append(input.gameVersion.ifBlank { "—" }).append('\n')
            append(labels.generated).append(": ")
                .append(dateOf(input.generatedAt)).append('\n')

            // El teléfono (Fase 2): modelo, Android, GPU, Vulkan, RAM, veredicto.
            append('\n')
            append(labels.deviceTitle).append('\n')
            val device = input.device
            if (device == null) {
                append(labels.noData).append('\n')
            } else {
                append(labels.model).append(": ")
                    .append(device.model.ifBlank { "?" }).append('\n')
                append(labels.android).append(": ")
                    .append(device.androidRelease.ifBlank { "?" }).append('\n')
                append(labels.gpu).append(": ")
                    .append(device.gpuRenderer.ifBlank { "?" }).append('\n')
                append(labels.vulkan).append(": ")
                    .append(device.vulkanVersion.ifBlank { "?" }).append('\n')
                append(labels.ram).append(": ")
                    .append(formatRam(device.totalRamBytes)).append('\n')
                append(labels.verdict).append(": ")
                    .append(device.verdictLabel ?: "—").append('\n')
                append(labels.source).append(": ").append(device.sourceName)
                    .append(", ").append(dateOf(device.probedAt)).append('\n')
            }

            // La configuración del juego (Fase 1).
            append('\n')
            append(labels.profileTitle).append('\n')
            val profile = input.profile
            if (profile == null) {
                append(labels.noData).append('\n')
            } else {
                append(labels.preset).append(": ")
                    .append(profile.presetLabel).append('\n')
                append(labels.lastWorking).append(": ")
                    .append(profile.lastWorkingPresetLabel ?: labels.none).append('\n')
                append(labels.source).append(": ").append(profile.sourceName)
                    .append(", ").append(dateOf(profile.modifiedAt)).append('\n')
            }

            // El último arranque (Fase 3).
            append('\n')
            append(labels.bootTitle).append('\n')
            val boot = input.boot
            if (boot == null || boot.startedAt == 0L) {
                append(labels.noData).append('\n')
            } else {
                append(labels.stage).append(": ")
                    .append(boot.stageLabel).append('\n')
                append(labels.outcome).append(": ")
                    .append(boot.outcomeLabel).append('\n')
                append(labels.duration).append(": ")
                    .append(if (boot.elapsedMs > 0L) "${boot.elapsedMs / 1000} s" else "—")
                    .append('\n')
                append(labels.safeMode).append(": ")
                    .append(if (boot.safeMode) labels.yes else labels.no).append('\n')
                if (boot.fatalLine.isNotBlank()) {
                    append(labels.fatalLine).append(": ")
                        .append(boot.fatalLine).append('\n')
                }
                append(labels.recovery).append(": ")
                    .append(if (boot.recoveryLabels.isEmpty()) labels.none
                    else boot.recoveryLabels.joinToString(", "))
                    .append('\n')
                append(labels.source).append(": ").append(boot.sourceName)
                    .append(", ").append(dateOf(boot.startedAt)).append('\n')
            }

            // El último resultado registrado (Fase 4).
            append('\n')
            append(labels.recordTitle).append('\n')
            val record = input.record
            if (record == null || record.recordedAt == 0L) {
                append(labels.noData).append('\n')
            } else {
                append(labels.result).append(": ")
                    .append(record.outcomeLabel).append('\n')
                append(labels.recorded).append(": ")
                    .append(dateOf(record.recordedAt)).append('\n')
                append(labels.bootTime).append(": ")
                    .append(record.bootTimeLabel ?: "—").append('\n')
                append(labels.gpu).append(": ")
                    .append(record.gpu.ifBlank { "—" }).append('\n')
                append(labels.preset).append(": ")
                    .append(record.presetLabel).append('\n')
                append(labels.gameVersion).append(": ")
                    .append(record.gameVersion.ifBlank { "—" }).append('\n')
                append(labels.issues).append(": ")
                    .append(if (record.issueLabels.isEmpty()) labels.none
                    else record.issueLabels.joinToString(", "))
                    .append('\n')
                append(labels.source).append(": ").append(record.sourceName)
                    .append(", ").append(dateOf(record.recordedAt)).append('\n')
            }

            // Las pruebas automáticas (Fase 5): el último informe por preajuste.
            append('\n')
            append(labels.testsTitle).append('\n')
            if (input.tests.isEmpty()) {
                append(labels.noData).append('\n')
            } else {
                for (test in input.tests) {
                    append(labels.preset).append(": ")
                        .append(test.presetLabel).append(" — ")
                        .append(test.outcomeLabel).append(", ")
                        .append(labels.stage).append(": ")
                        .append(test.stageLabel)
                    test.firstImageLabel?.let {
                        append(", ").append(labels.firstImage).append(": ").append(it)
                    }
                    test.bootTimeLabel?.let {
                        append(", ").append(labels.bootTime).append(": ").append(it)
                    }
                    append(", ").append(labels.shaders).append(": ")
                        .append(test.shadersLabel)
                    append(", ").append(labels.presents).append(": ")
                        .append(test.presents.toString())
                    test.memoryLabel?.let {
                        append(", ").append(labels.memoryApprox).append(": ").append(it)
                    }
                    test.cacheGrowthLabel?.let {
                        append(", ").append(labels.cacheGrowth).append(": ").append(it)
                    }
                    if (test.fatalLine.isNotBlank()) {
                        append(", ").append(labels.fatalLine).append(": ")
                            .append(test.fatalLine)
                    }
                    append('\n')
                }
                val lastTestAt = input.tests.maxOfOrNull { it.endedAt } ?: 0L
                append(labels.source).append(": ").append(labels.testsTitle)
                    .append(", ").append(dateOf(lastTestAt)).append('\n')
            }

            // La caché de sombreadores (Fase 1 de este plan).
            append('\n')
            append(labels.cacheTitle).append('\n')
            val cache = input.cache
            if (cache == null) {
                append(labels.noData).append('\n')
            } else {
                append(labels.cacheStatus).append(": ")
                    .append(cache.statusLabel).append('\n')
                append(labels.cacheSize).append(": ")
                    .append(cache.sizeLabel ?: "—").append('\n')
                append(labels.source).append(": ").append(cache.sourceName)
                    .append(", ").append(dateOf(cache.lastModifiedAt)).append('\n')
            }

            // La memoria de ahora mismo (Fase 2 de este plan).
            append('\n')
            append(labels.memoryTitle).append('\n')
            val memory = input.memory
            if (memory == null) {
                append(labels.noData).append('\n')
            } else {
                append(labels.freeRam).append(": ")
                    .append(memory.freeRamLabel).append('\n')
                append(labels.ram).append(": ")
                    .append(memory.totalRamLabel).append('\n')
                append(labels.freeSpace).append(": ")
                    .append(memory.freeSpaceLabel).append('\n')
                for (reason in memory.reasonLabels) {
                    append("· ").append(reason).append('\n')
                }
                append(labels.source).append(": ").append(memory.sourceName)
                    .append(", ").append(dateOf(memory.readAt)).append('\n')
            }

            // Las traducciones y mods (Fase 7): solo si hay algo que contar.
            if (input.includeMods) {
                append('\n')
                append(labels.modsTitle).append('\n')
                val mods = input.mods
                if (mods == null || (mods.results.isEmpty() && mods.installed.isEmpty())) {
                    append(labels.noData).append('\n')
                } else {
                    if (mods.lastSearchAt > 0L) {
                        append(labels.search).append(": ")
                            .append(dateOf(mods.lastSearchAt)).append('\n')
                    }
                    for (result in mods.results) {
                        append("· ").append(result.name)
                        if (result.author.isNotBlank()) {
                            append(" — ").append(result.author)
                        }
                        append(" (").append(result.sourceDomain).append(") — ")
                            .append(result.matchLabel)
                        result.statusLabel?.let { append(" — ").append(it) }
                        append('\n')
                    }
                    if (mods.installed.isNotEmpty()) {
                        append(labels.installed).append(":").append('\n')
                        for (installed in mods.installed) {
                            append("· ").append(installed.name)
                            append(" (").append(installed.sourceDomain).append(")")
                            installed.statusLabel?.let { append(" — ").append(it) }
                            append('\n')
                        }
                    }
                    append(labels.source).append(": ").append(mods.sourceName)
                        .append(", ").append(dateOf(mods.lastSearchAt)).append('\n')
                }
            }

            // El audio (Fase 10): los errores registrados de este juego.
            // Solo cuando se pasa: un informe sin audio no trae la sección.
            val audio = input.audio
            if (audio != null) {
                append('\n')
                append(labels.audioTitle).append('\n')
                append(labels.audioErrors).append(": ")
                    .append(audio.errors.size.toString()).append('\n')
                for (error in audio.errors.take(5)) {
                    append("· ").append(dateOf(error.at)).append(" — ")
                        .append(error.kindLabel)
                    if (error.detail.isNotBlank()) {
                        append(" — ").append(error.detail)
                    }
                    error.soundingLabel?.let { append(" (").append(it).append(")") }
                    append('\n')
                }
                val lastAudioAt = audio.errors.maxOfOrNull { it.at } ?: input.generatedAt
                append(labels.source).append(": ").append(audio.sourceName)
                    .append(", ").append(dateOf(lastAudioAt)).append('\n')
            }

            // El registro completo del juego: solo si el jugador lo pide.
            if (input.includeLogs && input.logText.isNotBlank()) {
                append('\n')
                append(labels.logTitle).append('\n')
                append(input.logText.trimEnd()).append('\n')
                append(labels.source).append(": ").append(labels.logTitle)
                    .append(", ").append(dateOf(input.generatedAt)).append('\n')
            }

            append('\n')
            append("Switch One ").append(input.appVersion.ifBlank { "?" }).append('\n')
            append(labels.notPromise).append('\n')
            append(labels.noSecrets).append('\n')
        }
        // Cinturón extra: nada con pinta de ruta, ningún par clave=valor,
        // ningún token Bearer ni ningún hash de 64 hex sobrevive.
        return CompatReport.redact(text)
    }
}
