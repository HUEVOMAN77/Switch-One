package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del informe de compatibilidad (Fase 8 de "Fases 1 a
 * 10"): la redacción, el nombre del archivo y el armado del texto con
 * datos de cada fuente y sin una fuente. Trazadas a mano contra
 * [CompatReport] y [CompatReportBuilder]: los valores con secretos son
 * inventados y evidentes (`CLAVE_INVENTADA`, `TOKEN_INVENTADO`), nunca
 * datos reales.
 */
class CompatReportTest {

    /** Mediodía UTC del 2026-12-03: la fecha cae en diciembre en cualquier zona horaria habitual. */
    private val AT = 1796011200000L

    private fun labels() = CompatReportLabels(
        header = "Compatibility report — Switch One",
        game = "Game",
        titleId = "Title ID",
        gameVersion = "Game version",
        generated = "Generated",
        deviceTitle = "Phone",
        model = "Model",
        android = "Android",
        gpu = "GPU",
        vulkan = "Vulkan",
        ram = "RAM",
        verdict = "Compatibility verdict",
        profileTitle = "Settings used",
        preset = "Preset",
        lastWorking = "Last working setup",
        bootTitle = "Last boot",
        stage = "Stage reached",
        outcome = "Result",
        duration = "Duration",
        safeMode = "Safe mode",
        fatalLine = "Fatal line",
        recovery = "Recovery applied",
        yes = "yes",
        no = "no",
        recordTitle = "Last recorded result",
        result = "Result",
        recorded = "Recorded",
        bootTime = "Boot time",
        issues = "Graphics issues",
        testsTitle = "Compatibility tests",
        firstImage = "First image",
        shaders = "Shaders",
        presents = "Frames shown",
        memoryApprox = "Memory (approx.)",
        cacheGrowth = "Cache growth",
        cacheTitle = "Shader cache",
        cacheStatus = "Status",
        cacheSize = "Size",
        memoryTitle = "Memory",
        freeRam = "Free RAM",
        freeSpace = "Free space",
        modsTitle = "Translations and mods",
        search = "Last search",
        installed = "Installed",
        logTitle = "Game log",
        source = "Source",
        none = "none",
        noData = "No data recorded yet.",
        notPromise = "This is the last recorded result, not a promise.",
        noSecrets = "This report has no file paths, keys or save data.",
    )

    private fun fullInput(includeMods: Boolean = true, includeLogs: Boolean = false) =
        CompatReportInput(
            gameName = "Juego Inventado",
            titleId = "0100ab0000010000",
            gameVersion = "1.2.1",
            appVersion = "1.0.3a",
            generatedAt = AT,
            labels = labels(),
            device = CompatReportDevice(
                model = "Teléfono Inventado",
                androidRelease = "13",
                gpuRenderer = "GPU Inventada",
                vulkanVersion = "1.1",
                totalRamBytes = 8L * 1024 * 1024 * 1024,
                verdictLabel = "Compatible",
                probedAt = AT,
                sourceName = "Phone",
            ),
            profile = CompatReportProfile(
                presetLabel = "Compatibility",
                lastWorkingPresetLabel = "Balanced",
                modifiedAt = AT,
                sourceName = "Settings used",
            ),
            boot = CompatReportBoot(
                stageLabel = "ready",
                outcomeLabel = "started fine",
                startedAt = AT,
                elapsedMs = 45_000L,
                safeMode = false,
                // Secreto metido a propósito en la línea fatal: el informe lo tapa.
                fatalLine = "fatal prod.keys=CLAVE_INVENTADA",
                recoveryLabels = listOf("safe preset"),
                sourceName = "Last boot",
            ),
            record = CompatReportRecord(
                outcomeLabel = "Boots fine",
                recordedAt = AT,
                bootTimeLabel = "45 s",
                gpu = "GPU Inventada",
                presetLabel = "Compatibility",
                gameVersion = "1.2.1",
                issueLabels = emptyList(),
                sourceName = "Last recorded result",
            ),
            tests = listOf(
                CompatReportTrial(
                    presetLabel = "Compatibility",
                    outcomeLabel = "Booted fine",
                    stageLabel = "ready",
                    firstImageLabel = "12 s",
                    bootTimeLabel = "45 s",
                    shadersLabel = "1234 of 2000",
                    presents = 60L,
                    memoryLabel = "1.2 GB",
                    cacheGrowthLabel = "3.1 MB",
                    fatalLine = "",
                    endedAt = AT,
                ),
                CompatReportTrial(
                    presetLabel = "Quality",
                    outcomeLabel = "Did not boot",
                    stageLabel = "shaders",
                    firstImageLabel = null,
                    bootTimeLabel = "30 s",
                    shadersLabel = "500",
                    presents = 0L,
                    memoryLabel = null,
                    cacheGrowthLabel = null,
                    fatalLine = "shader error",
                    endedAt = AT,
                ),
            ),
            cache = CompatReportCache(
                statusLabel = "Up to date",
                sizeLabel = "48.2 MB",
                lastModifiedAt = AT,
                sourceName = "Shader cache",
            ),
            memory = CompatReportMemory(
                freeRamLabel = "2.0 GB",
                totalRamLabel = "8.0 GB",
                freeSpaceLabel = "10.0 GB",
                reasonLabels = listOf("Little free RAM right now."),
                readAt = AT,
                sourceName = "Memory",
            ),
            mods = CompatReportMods(
                lastSearchAt = AT,
                results = listOf(
                    CompatReportMod(
                        name = "Traducción Inventada",
                        author = "Autora Inventada",
                        sourceDomain = "nexusmods.com",
                        matchLabel = "Verified",
                        statusLabel = null,
                    ),
                ),
                installed = listOf(
                    CompatReportMod(
                        name = "Traducción Instalada",
                        author = "Autora Inventada",
                        sourceDomain = "nexusmods.com",
                        matchLabel = "Verified",
                        statusLabel = "installed",
                    ),
                ),
                sourceName = "Translations and mods",
            ),
            includeMods = includeMods,
            includeLogs = includeLogs,
            logText = if (includeLogs) {
                "replay up to present: frame drawn\n" +
                    "failed to open /storage/emulated/0/Android/data/fake/prod.keys\n" +
                    "api_token=TOKEN_INVENTADO\n" +
                    "hash 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            } else {
                ""
            },
        )

    @Test
    fun `redact hides a prod keys pair`() {
        val redacted = CompatReport.redact("failed to open prod.keys=CLAVE_INVENTADA")
        // El par clave=valor entero se tapa: ni la clave ni su valor sobreviven.
        assertFalse(redacted.contains("CLAVE_INVENTADA"))
        assertFalse(redacted.contains("prod.keys"))
        assertTrue(redacted.contains("…"))
        assertTrue(redacted.startsWith("failed to open "))
    }

    @Test
    fun `redact hides an absolute storage path`() {
        val redacted = CompatReport.redact(
            "open /storage/emulated/0/Android/data/fake/log.txt failed")
        assertFalse(redacted.contains("/storage"))
        assertFalse(redacted.contains("emulated"))
        assertTrue(redacted.contains("…"))
        assertTrue(redacted.startsWith("open "))
    }

    @Test
    fun `redact hides a token pair and a bearer token`() {
        val pair = CompatReport.redact("auth api_token=TOKEN_INVENTADO done")
        assertFalse(pair.contains("TOKEN_INVENTADO"))
        assertTrue(pair.contains("…"))
        val bearer = CompatReport.redact("Authorization: Bearer TOKEN_SECRETO_INVENTADO")
        assertFalse(bearer.contains("TOKEN_SECRETO_INVENTADO"))
        assertTrue(bearer.contains("…"))
    }

    @Test
    fun `redact hides a 64 hex hash but keeps a title id`() {
        val hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        assertEquals(64, hash.length)
        val redacted = CompatReport.redact("sha256 $hash end")
        assertFalse(redacted.contains(hash))
        assertTrue(redacted.contains("…"))
        // Un Title ID (16 hex) no es un hash de 64: sale intacto.
        assertEquals("0100000000010000",
            CompatReport.redact("0100000000010000"))
    }

    @Test
    fun `redact leaves a clean log line intact`() {
        val clean = "replay up to present: frame drawn"
        assertEquals(clean, CompatReport.redact(clean))
        val cleanTitle = "game 0100000000010000 version 1.2.1"
        assertEquals(cleanTitle, CompatReport.redact(cleanTitle))
    }

    @Test
    fun `fileName uses the title id and the date`() {
        val name = CompatReport.fileName("0100ab0000010000", AT)
        // El Title ID en mayúsculas, la fecha con forma yyyy-MM-dd-HHmm y .txt.
        assertTrue(name.matches(Regex("0100AB0000010000-\\d{4}-\\d{2}-\\d{2}-\\d{4}\\.txt")))
        assertEquals("juego-", CompatReport.fileName("", AT).substring(0, 6))
        assertEquals("juego-", CompatReport.fileName("   ", AT).substring(0, 6))
    }

    @Test
    fun `build with full data contains every section and no secrets`() {
        val text = CompatReportBuilder.build(fullInput(includeLogs = true))

        // Cabecera e identidad.
        assertTrue(text.contains("Compatibility report — Switch One"))
        assertTrue(text.contains("Game: Juego Inventado"))
        assertTrue(text.contains("Title ID: 0100ab0000010000"))
        assertTrue(text.contains("Game version: 1.2.1"))
        assertTrue(text.contains("Generated: 2026-12-"))
        // La fecha lleva forma yyyy-MM-dd HH:mm en cualquier zona horaria.
        assertTrue(text.contains(Regex("Generated: \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")))

        // El teléfono (Fase 2).
        assertTrue(text.contains("Model: Teléfono Inventado"))
        assertTrue(text.contains("GPU: GPU Inventada"))
        assertTrue(text.contains("Vulkan: 1.1"))
        assertTrue(text.contains("RAM: 8"))
        assertTrue(text.contains("Compatibility verdict: Compatible"))
        assertTrue(text.contains("Source: Phone, 2026-12-"))

        // La configuración (Fase 1) y el último arranque (Fase 3).
        assertTrue(text.contains("Preset: Compatibility"))
        assertTrue(text.contains("Last working setup: Balanced"))
        assertTrue(text.contains("Stage reached: ready"))
        assertTrue(text.contains("Result: started fine"))
        assertTrue(text.contains("Duration: 45 s"))
        assertTrue(text.contains("Safe mode: no"))
        assertTrue(text.contains("Recovery applied: safe preset"))

        // El registro local (Fase 4) y las pruebas (Fase 5).
        assertTrue(text.contains("Result: Boots fine"))
        assertTrue(text.contains("Boot time: 45 s"))
        assertTrue(text.contains("Graphics issues: none"))
        assertTrue(text.contains("Preset: Compatibility — Booted fine"))
        assertTrue(text.contains("Preset: Quality — Did not boot"))
        assertTrue(text.contains("Shaders: 1234 of 2000"))
        assertTrue(text.contains("Frames shown: 60"))
        assertTrue(text.contains("Memory (approx.): 1.2 GB"))
        assertTrue(text.contains("Fatal line: shader error"))

        // La caché (Fase 1 de este plan), la memoria (Fase 2) y los mods (Fase 7).
        assertTrue(text.contains("Status: Up to date"))
        assertTrue(text.contains("Size: 48.2 MB"))
        assertTrue(text.contains("Free RAM: 2.0 GB"))
        assertTrue(text.contains("Little free RAM right now."))
        assertTrue(text.contains("Last search: 2026-12-"))
        assertTrue(text.contains("Traducción Inventada — Autora Inventada (nexusmods.com) — Verified"))
        assertTrue(text.contains("Installed:"))
        assertTrue(text.contains("Traducción Instalada (nexusmods.com) — installed"))

        // El registro completo (pedido explícitamente) con su línea limpia.
        assertTrue(text.contains("Game log"))
        assertTrue(text.contains("replay up to present: frame drawn"))

        // Pie: el último resultado, no una promesa; sin secretos.
        assertTrue(text.contains("Switch One 1.0.3a"))
        assertTrue(text.contains("This is the last recorded result, not a promise."))
        assertTrue(text.contains("This report has no file paths, keys or save data."))

        // Nada de lo metido a propósito sobrevive: ni la clave de la línea
        // fatal, ni la ruta, ni el token, ni el hash del registro.
        assertFalse(text.contains("CLAVE_INVENTADA"))
        assertFalse(text.contains("prod.keys"))
        assertFalse(text.contains("/storage"))
        assertFalse(text.contains("TOKEN_INVENTADO"))
        assertFalse(text.contains("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
        // Ningún "null" literal se cuela por un dato que falta.
        assertFalse(text.contains("null"))
    }

    @Test
    fun `build with no data says so and does not crash`() {
        val text = CompatReportBuilder.build(
            CompatReportInput(
                gameName = "Juego Inventado",
                titleId = "0100ab0000010000",
                gameVersion = "",
                appVersion = "1.0.3a",
                generatedAt = AT,
                labels = labels(),
            )
        )
        assertTrue(text.contains("Compatibility report — Switch One"))
        assertTrue(text.contains("Game version: —"))
        // Cada sección sin fuente dice que no hay datos (la de mods
        // también: sin búsqueda no hay nada que contar).
        assertTrue(text.contains("No data recorded yet."))
        assertTrue(text.contains("Translations and mods"))
        // Sin registro pedido no hay sección de registro.
        assertFalse(text.contains("Game log"))
        assertTrue(text.contains("This is the last recorded result, not a promise."))
        assertFalse(text.contains("null"))
    }

    @Test
    fun `build with only some sources keeps the rest as no data`() {
        val input = fullInput().copy(
            boot = null, record = null, tests = emptyList(), cache = null,
            memory = null, mods = null)
        val text = CompatReportBuilder.build(input)
        // Lo que hay sale; lo que falta dice que no hay datos.
        assertTrue(text.contains("Model: Teléfono Inventado"))
        assertTrue(text.contains("Preset: Compatibility"))
        assertTrue(text.contains("No data recorded yet."))
        assertFalse(text.contains("Last boot\nResult:"))
        assertFalse(text.contains("null"))
    }

    @Test
    fun `build without mods skips the mods section`() {
        val withMods = CompatReportBuilder.build(fullInput(includeMods = true))
        assertTrue(withMods.contains("Translations and mods"))
        assertTrue(withMods.contains("Traducción Inventada"))
        val withoutMods = CompatReportBuilder.build(fullInput(includeMods = false))
        assertFalse(withoutMods.contains("Translations and mods"))
        assertFalse(withoutMods.contains("Traducción Inventada"))
        assertFalse(withoutMods.contains("Traducción Instalada"))
    }

    @Test
    fun `build without logs skips the log section`() {
        val withLogs = CompatReportBuilder.build(fullInput(includeLogs = true))
        assertTrue(withLogs.contains("Game log"))
        assertTrue(withLogs.contains("replay up to present: frame drawn"))
        val withoutLogs = CompatReportBuilder.build(fullInput(includeLogs = false))
        assertFalse(withoutLogs.contains("Game log"))
        assertFalse(withoutLogs.contains("replay up to present"))
    }

    // ---- Fase 10 de "Fases 1 a 10": el audio ----

    private fun audioLabels() = labels().copy(
        audioTitle = "Audio",
        audioErrors = "Audio errors",
        audioSounding = "sounding",
        audioSilent = "silent",
    )

    private fun audioInput(errors: List<CompatReportAudioError>) =
        fullInput().copy(
            labels = audioLabels(),
            audio = CompatReportAudio(errors = errors, sourceName = "Audio"),
        )

    @Test
    fun `build with audio errors lists them with what was sounding`() {
        val input = audioInput(listOf(
            CompatReportAudioError(
                at = AT, kindLabel = "No sound",
                detail = "no DeviceSink in the command list", soundingLabel = "sounding"),
            CompatReportAudioError(
                at = AT + 1000L, kindLabel = "Audio device stopped answering",
                detail = "the device has not called back", soundingLabel = "silent"),
            CompatReportAudioError(
                at = AT + 2000L, kindLabel = "Second renderer",
                detail = "", soundingLabel = null),
        ))
        val text = CompatReportBuilder.build(input)
        assertTrue(text.contains("Audio"))
        assertTrue(text.contains("Audio errors: 3"))
        assertTrue(text.contains("No sound"))
        assertTrue(text.contains("no DeviceSink in the command list"))
        assertTrue(text.contains("(sounding)"))
        assertTrue(text.contains("Audio device stopped answering"))
        assertTrue(text.contains("(silent)"))
        assertTrue(text.contains("Second renderer"))
        assertTrue(text.contains("Source: Audio, 2026-12-"))
        assertFalse(text.contains("null"))
    }

    @Test
    fun `build without audio skips the audio section`() {
        val text = CompatReportBuilder.build(fullInput())
        assertFalse(text.contains("Audio errors"))
        // La palabra "Audio" solo sale en la sección de audio.
        assertFalse(text.contains("Audio"))
    }

    @Test
    fun `build with more than five audio errors shows only five`() {
        val errors = (1..6).map { i ->
            CompatReportAudioError(
                at = AT + i * 1000L, kindLabel = "Audio error $i",
                detail = "detail $i", soundingLabel = null)
        }
        val text = CompatReportBuilder.build(audioInput(errors))
        assertTrue(text.contains("Audio errors: 6"))
        assertTrue(text.contains("Audio error 1"))
        assertTrue(text.contains("Audio error 5"))
        assertFalse(text.contains("Audio error 6"))
    }

    @Test
    fun `build with no audio errors says zero`() {
        val text = CompatReportBuilder.build(audioInput(emptyList()))
        assertTrue(text.contains("Audio errors: 0"))
        assertFalse(text.contains("null"))
    }
}
