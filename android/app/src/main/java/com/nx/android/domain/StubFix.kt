package com.nx.android.domain

import org.json.JSONObject

/**
 * El bucle stub→arreglo de KYVREN (Sistema Dual, Fase 5): la tarjeta de
 * diagnóstico por juego y la propuesta de una excepción de una línea.
 *
 * Edward revirtió el 2026-12-12 su decisión de la mañana de quitar la IA
 * local («Con IA: conectá el asistente»), así que esta fase conecta el
 * asistente OpenAI-compatible que ya vive en el código compartido
 * (`agent/`, la clave la escribe Edward en la app y queda en el teléfono;
 * nunca viaja por chat ni se guarda en el repo). El asistente lee el
 * run-summary de la Fase 0, el registro de stubs y los casos que calzan, y
 * PROPONE una línea; este archivo es el juez determinista: la IA propone,
 * el código dispone. Nada se aplica sin el toque del jugador, y una
 * propuesta que no pasa [validate] se rechaza con el motivo en español,
 * nunca se «arregla» en silencio.
 *
 * Sin asistente configurado o sin red, la tarjeta sigue útil: las reglas
 * deterministas de [deterministicProposal] salen de firmas conocidas del
 * registro y de la tabla de excepciones con evidencia, y el jugador puede
 * escribir su propia línea, que pasa por la misma validación.
 *
 * Puro Kotlin sin Android ni archivos, salvo el JSON (como [RunSummary]):
 * las pruebas corren en la JVM con fixtures sintéticos; desde aquí no se
 * llama a ningún proveedor.
 */
object StubFix {

    /** El archivo del paquete donde viven las líneas que el jugador aprobó. */
    const val USER_FILE = "universal-user.tsv"

    /** El tope de la capa universal: más de 3 líneas es un perfil disfrazado. */
    const val MAX_LINES = 3

    /** De dónde salió una propuesta: se dice en pantalla, sin disfraz. */
    enum class Source(val label: String) {
        ASSISTANT("Propuesta del asistente"),
        RULE("Propuesta por regla conocida"),
        USER("Tu excepción"),
    }

    /** Una línea de excepción: el mismo formato de `porter/universal_exceptions.tsv`. */
    data class Line(val kind: String, val value: String, val reason: String) {
        /** Lo que la línea fija, para duplicados: el interruptor, la clave o el SDK. */
        val key: String
            get() = if (kind == "env" || kind == "cfg") value.substringBefore('=') else kind

        fun tsv(titleId: String): String = "$titleId\t$kind\t$value\t$reason"
    }

    data class Proposal(val line: Line, val source: Source)

    /** La respuesta segura cuando no hay arreglo de una línea que proponer. */
    data class NoFix(val reason: String, val source: Source)

    sealed interface Answer {
        data class Fix(val proposal: Proposal) : Answer
        data class Safe(val noFix: NoFix) : Answer
    }

    sealed interface Verdict {
        data object Ok : Verdict
        data class Rejected(val why: String) : Verdict
    }

    /**
     * Los interruptores `env` que una excepción puede fijar: los de alcance
     * `profile` en `nxnative/dm/settings.tsv` (los que un perfil probado
     * puede declarar), con su tipo. Los de alcance porter/app/debug quedan
     * fuera a propósito: son rutas, claves y herramientas de diagnóstico,
     * no arreglos de un juego, y una propuesta que los nombre se rechaza
     * aquí antes de tocar el paquete. El porter vuelve a validar contra
     * settings.tsv al repreparar (`settings_registry.check_env`).
     */
    val ENV_SWITCHES: Map<String, String> = mapOf(
        "DM_ADAPTIVE_FPS" to "bool",
        "DM_ADAPT_OPMODE_RESET" to "bool",
        "DM_ADAPT_UP_PCT" to "int",
        "DM_ASYNC_PIPELINES" to "bool",
        "DM_AUDREN_CATCHUP_FRAMES" to "int",
        "DM_DISPLAY_SIZE" to "str",
        "DM_DRS" to "str",
        "DM_DRS_MAX" to "float",
        "DM_DRS_MIN" to "float",
        "DM_DRS_TARGET_FPS" to "int",
        "DM_DYN_FPS" to "int",
        "DM_DYN_SCALE" to "str",
        "DM_FPS_HOLD" to "str",
        "DM_FPS_PIN" to "int",
        "DM_FPS_TARGET" to "int",
        "DM_GL_STRAY_SEMI" to "bool",
        "DM_GL_SWAP_INTERVAL" to "int",
        "DM_GPU_TURBO" to "str",
        "DM_LAN" to "bool",
        "DM_MOVIE_AUDIO_SLOTS" to "int",
        "DM_MOVIE_FAST" to "bool",
        "DM_MOVIE_TRUST_FRAME_BUFFER" to "bool",
        "DM_NGC_CHINA_PASSTHROUGH" to "bool",
        "DM_NGC_CONTENT_VERSION" to "int",
        "DM_NVN_ACQ_REPLAYED" to "bool",
        "DM_NVN_ASYNC" to "bool",
        "DM_NVN_CPU_NO_ACCESS_IMAGE_FIRST_USE" to "bool",
        "DM_NVN_CPU_TEX2D_FIRST_USE" to "bool",
        "DM_ONLINE_SDK" to "bool",
        "DM_PIN_REPLAY" to "str",
        "DM_STEADY_REALTIME" to "bool",
        "DM_SWKBD_SETTLE_MS" to "int",
        "DM_TOUCH" to "int",
        "DM_TOUCH_DOCKED" to "str",
        "DM_TOUCH_STATES" to "int",
        "DM_VK_ASYNC_PIPE" to "bool",
        "DM_VK_BC_DRAW" to "int",
        "DM_VK_CB_DRAWS" to "int",
        "DM_VK_COMPUTE_WARM_MAX" to "int",
        "DM_VK_CUBE_WIDEN" to "bool",
        "DM_VK_DEFER_CLEAR" to "bool",
        "DM_VK_FDZ" to "bool",
        "DM_VK_FMT_4444" to "bool",
        "DM_VK_GS_SPLIT" to "bool",
        "DM_VK_LIN_COPY_BACK" to "bool",
        "DM_VK_MT_REPLAY" to "bool",
        "DM_VK_PASSTHROUGH" to "bool",
        "DM_VK_PASS_SPLIT" to "int",
        "DM_VK_PASS_SPLIT_DEPTH" to "bool",
        "DM_VK_SCALED_FETCH" to "bool",
        "DM_VK_SETSPLIT" to "bool",
        "DM_VK_STRETCH" to "bool",
        "DM_VK_SYNC_PIPE_MS" to "int",
        "DM_VK_SYNC_PIPE_SPAN_MS" to "int",
        "DM_VK_UBO_COMPONENT" to "bool",
        "DM_VK_UBWC" to "int",
        "DM_VK_WINDOW_GAME_RATE" to "bool",
        "DM_VK_X_CUTANY" to "bool",
        "DM_VK_X_FENCES" to "bool",
        "DM_VK_X_FLAT_VS" to "str",
        "DM_VK_ZC_CHUNK_MB" to "int",
        "DM_VK_ZEROCOPY_MAX_MB" to "int",
        "DM_YIELD_BACKOFF" to "str",
    )

    /**
     * Las claves `cfg` que una excepción puede fijar: las de comportamiento
     * de `porter/universal.py` CFG_EXCEPTION_KEYS. Identidad y memoria se
     * deducen de los archivos del juego y quedan fuera, como en el porter.
     */
    val CFG_KEYS: Set<String> = setOf(
        "sock_loopback", "small_vpool_sparse", "present_interval", "core_preempt",
        "alloc_big_align", "fps_target", "fps_ceiling", "fps_hold", "shared_font",
        "pad_layout", "op_mode", "perf_mode", "feedback_snap", "alpha_from_red",
        "tex_flush_upload", "render_cond", "tex_dirty_upload", "tex_dyn_slots",
        "tex_cpu_uncached", "gpu_timestamps", "gpu_tick_rate", "vconv_range",
        "order_keep", "android_tbuf_2d_row", "device_api",
    )

    private val TITLE_ID = Regex("[0-9A-Fa-f]{16}")
    private val SAFE_VALUE = Regex("[A-Za-z0-9_.,:+-]{1,64}")
    private val INT_VALUE = Regex("-?[0-9]{1,9}")
    private val FLOAT_VALUE = Regex("-?([0-9]+\\.?[0-9]*|\\.[0-9]+)")

    /**
     * La validación determinista de una propuesta antes de aplicarla:
     * formato de excepción válido, interruptor/clave permitidos con valor
     * de su tipo, motivo presente y legible, sin duplicar lo que el juego
     * ya tiene y sin pasar el tope de [MAX_LINES] líneas por juego.
     * [existing] son las líneas que ya cuentan para el tope: las de la
     * tabla con evidencia ya aplicadas a este paquete más las que el
     * jugador ya aprobó.
     */
    fun validate(titleId: String, existing: List<Line>, proposal: Proposal): Verdict {
        val line = proposal.line
        if (!TITLE_ID.matches(titleId)) {
            return Verdict.Rejected("Este juego no tiene un ID válido para guardar una excepción.")
        }
        if (line.kind !in setOf("env", "cfg", "sdk")) {
            return Verdict.Rejected(
                "El tipo «${line.kind}» no es una excepción válida: solo env, cfg o sdk."
            )
        }
        val reason = line.reason.trim()
        if (reason.length < 8 || reason.length > 240 || reason.any { it == '\t' || it == '\n' }) {
            return Verdict.Rejected(
                "La propuesta no trae un motivo claro y corto: sin motivo no se aplica nada."
            )
        }
        when (line.kind) {
            "env" -> {
                val key = line.value.substringBefore('=')
                val value = line.value.substringAfter('=', "")
                val type = ENV_SWITCHES[key]
                    ?: return Verdict.Rejected(
                        "El interruptor $key no está en la lista que una excepción puede fijar " +
                            "(solo los que un perfil probado puede declarar)."
                    )
                val valueOk = when (type) {
                    "bool" -> value == "0" || value == "1"
                    "int" -> INT_VALUE.matches(value)
                    "float" -> FLOAT_VALUE.matches(value)
                    else -> SAFE_VALUE.matches(value)
                }
                if (!valueOk) {
                    return Verdict.Rejected("El valor «$value» no es válido para $key ($type).")
                }
            }
            "cfg" -> {
                val key = line.value.substringBefore('=')
                val value = line.value.substringAfter('=', "")
                if (key !in CFG_KEYS) {
                    return Verdict.Rejected(
                        "La clave $key no es de comportamiento: identidad y memoria se deducen " +
                            "de los archivos del juego, no se fijan a mano."
                    )
                }
                if (!SAFE_VALUE.matches(value)) {
                    return Verdict.Rejected("El valor «$value» no es válido para $key.")
                }
            }
            "sdk" -> if (line.value != "online_sdk=1") {
                return Verdict.Rejected("La única línea sdk válida es online_sdk=1.")
            }
        }
        if (existing.any { it.kind == line.kind && it.key == line.key }) {
            return Verdict.Rejected(
                "Este juego ya tiene una línea para ${line.key}: no se duplica."
            )
        }
        if (existing.size >= MAX_LINES) {
            return Verdict.Rejected(
                "Este juego ya tiene $MAX_LINES líneas de excepción, el tope de la capa " +
                    "universal: un cuarto arreglo pide corregir la capa, no otra línea."
            )
        }
        return Verdict.Ok
    }

    /** Las líneas del archivo del jugador (`universal-user.tsv`), tolerante: lo roto se salta. */
    fun parseUserFile(text: String, titleId: String): List<Line> =
        text.lineSequence().mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            val parts = raw.split('\t').map { it.trim() }
            if (parts.size != 4) return@mapNotNull null
            if (!parts[0].equals(titleId, ignoreCase = true)) return@mapNotNull null
            Line(parts[1], parts[2], parts[3])
        }.toList()

    /** El archivo del jugador con sus líneas, en el formato que el porter lee. */
    fun userFileText(titleId: String, lines: List<Line>): String = buildString {
        append("# Excepciones de una línea aprobadas por el jugador en KYVREN (Sistema Dual Fase 5).\n")
        append("# Formato: title ID, tipo (env/cfg/sdk), valor, motivo. Máximo $MAX_LINES por juego\n")
        append("# contando la tabla con evidencia; el porter las valida y las aplica al repreparar.\n")
        lines.forEach { append(it.tsv(titleId.uppercase())).append('\n') }
    }

    /**
     * Las líneas de la tabla con evidencia que este paquete ya trae,
     * leídas de las notas que el porter deja en game.cfg
     * (`# exception: env DM_X=1 (motivo)`). Sirven para el tope y para no
     * duplicar; las notas `user:` no cuentan aquí porque ya están en el
     * archivo del jugador.
     */
    fun appliedTableLines(gameCfgText: String): List<Line> =
        gameCfgText.lineSequence().mapNotNull { raw ->
            val note = raw.trim().removePrefix("#").trim()
            if (!note.startsWith("exception:")) return@mapNotNull null
            val rest = note.removePrefix("exception:").trim()
            val kind = rest.substringBefore(' ')
            val value = rest.substringAfter(' ', "").substringBefore(" (").trim()
            if (kind !in setOf("env", "cfg", "sdk") || value.isEmpty()) null
            else Line(kind, value, "tabla con evidencia")
        }.toList()

    /**
     * La respuesta del asistente, leída con desconfianza: se busca el
     * primer objeto JSON del texto y se exige la forma pedida. Cualquier
     * otra cosa devuelve null y la tarjeta lo dice; nunca se adivina una
     * línea desde prosa.
     */
    fun parseAssistantReply(text: String): Answer? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = try {
            JSONObject(text.substring(start, end + 1))
        } catch (_: Exception) {
            return null
        }
        val kind = o.optString("kind").trim().lowercase()
        val reason = o.optString("reason").trim()
        if (kind == "ninguno" || kind == "none") {
            return if (reason.isEmpty()) null else Answer.Safe(NoFix(reason, Source.ASSISTANT))
        }
        val value = o.optString("value").trim()
        if (kind.isEmpty() || value.isEmpty() || reason.isEmpty()) return null
        return Answer.Fix(Proposal(Line(kind, value, reason), Source.ASSISTANT))
    }

    /**
     * Las líneas con evidencia de `porter/universal_exceptions.tsv` para
     * los juegos que la tabla conoce. Si un paquete viejo no las trae
     * aplicadas, la regla las propone tal cual: es la evidencia que ya
     * existe, no un arreglo inventado. El porter las aplica solo al
     * repreparar; proponerlas aquí cubre el paquete que quedó atrás.
     */
    val KNOWN_TABLE_LINES: Map<String, Line> = mapOf(
        "01001DC025BC4000" to Line(
            "env", "DM_AUDREN_CATCHUP_FRAMES=0",
            "Toy Story 3: su patrón de audio entra en bucle con los frames de recuperación",
        ),
        "010055D009F78000" to Line(
            "env", "DM_AUDREN_CATCHUP_FRAMES=200",
            "Fire Emblem: Three Houses: recuperación de audio solo en los primeros 200 frames",
        ),
        "0100B99019412000" to Line(
            "env", "DM_MOVIE_AUDIO_SLOTS=32",
            "Mario vs. Donkey Kong: su reproductor de película usa un anillo de 32 salidas",
        ),
        "0100BB8017F24000" to Line(
            "sdk", "online_sdk=1",
            "Shredder's Revenge: sin su SDK en línea propio toca un objeto nulo al arrancar",
        ),
        "0100BD401D18A000" to Line(
            "env", "DM_AUDREN_CATCHUP_FRAMES=200",
            "UNDER NIGHT IN-BIRTH II: recuperación de audio solo en los primeros 200 frames",
        ),
    )

    /** La firma del registro que gana la línea sdk, la misma de la recuperación del porter. */
    const val ONLINE_SDK_SIGNATURE = "an online SDK (Epic Online Services), not loaded"

    /**
     * La propuesta determinista, sin asistente: solo firmas conocidas del
     * registro y la tabla con evidencia. Sin firma ni caso conocido
     * devuelve null: la tarjeta dice que no hay arreglo conocido en vez
     * de inventar uno.
     */
    fun deterministicProposal(
        titleId: String,
        logText: String,
        existing: List<Line>,
    ): Proposal? {
        if (ONLINE_SDK_SIGNATURE in logText &&
            existing.none { it.kind == "sdk" }
        ) {
            return Proposal(
                Line(
                    "sdk", "online_sdk=1",
                    "El registro dice que el juego pide su SDK en línea y no se cargó",
                ),
                Source.RULE,
            )
        }
        val known = KNOWN_TABLE_LINES[titleId.uppercase()] ?: return null
        if (existing.any { it.kind == known.kind && it.key == known.key }) return null
        return Proposal(known, Source.RULE)
    }

    /** Lo que la tarjeta puede ofrecer tocar, según los datos reales de la corrida. */
    enum class Action {
        AUTO_DRIVER, TRY_FIX, IMPORT_FIRMWARE, SHARE_LOG, REPREPARE_SHADERS, SHARE_RECIPE, DELETE,
    }

    data class Card(
        /** «Qué lo limita», en español claro y solo con datos medidos o conocidos. */
        val limits: List<String>,
        val actions: List<Action>,
    )

    /**
     * La tarjeta de diagnóstico: qué limita a este juego según la
     * telemetría real de la última corrida y lo que el paquete declara.
     * Campo que no se midió no se afirma: sin summary se dice que todavía
     * no hay corrida medida, no se rellena con suposiciones.
     */
    fun card(
        titleId: String,
        summary: RunSummary?,
        logText: String,
        driverRuleMarker: String?,
        manualDriverRow: String?,
        fpsTarget: Int?,
        firmwareImported: Boolean,
        hasUserLines: Boolean,
    ): Card {
        val limits = mutableListOf<String>()
        val actions = mutableListOf<Action>()
        if (summary == null) {
            limits += "Todavía no hay una corrida medida de este juego: jugalo una vez y " +
                "la tarjeta va a decir qué lo limita con datos reales."
        } else {
            when (summary.outcome) {
                "crashed" -> limits += "La última corrida terminó en un fallo."
                "running" -> limits += "La última corrida quedó interrumpida (salir del menú " +
                    "cierra el juego sin despedirse): estos son los datos hasta ese momento."
                "exited", "shutdown" -> limits += "La última corrida salió por las buenas."
            }
            if (summary.measured) {
                val mean = summary.fpsMean?.let { "%.1f".format(it) }
                val min = summary.fpsMin?.let { "%.1f".format(it) }
                limits += "Velocidad medida: $mean fps de media" +
                    (if (min != null) ", mínimo $min fps" else "") +
                    (summary.frametimeP95Ms?.let { ", p95 de frame $it ms" } ?: "") + "."
            } else if (summary.frames <= 1) {
                limits += "La última corrida casi no presentó frames: falló antes de dibujar."
            }
            if (fpsTarget != null && fpsTarget > 0) {
                limits += "Tope de fps conocido: $fpsTarget (elegido en los ajustes del juego)."
            }
            val driver = summary.driverName ?: summary.driverLibrary
            if (driver != null) {
                limits += "Driver que cargó de verdad: $driver" +
                    (summary.gpu?.let { " en $it" } ?: "") + "."
            }
            if (driverRuleMarker == "turnip") {
                limits += if (manualDriverRow != null) {
                    "Hay una regla de driver automático (Turnip) para este juego, pero tu " +
                        "elección manual de driver gana y la regla no se aplica."
                } else {
                    "Hay una regla de driver automático (Turnip) para este juego: KYVREN " +
                        "selecciona el de tu GPU al arrancar."
                }
                actions += Action.AUTO_DRIVER
            }
            if (summary.stubsCalledTotal > 0) {
                val top = summary.stubsCalled.take(3)
                    .joinToString(", ") { "${it.name} (${it.calls})" }
                limits += "Servicios que el juego pidió y la capa no implementa todavía: " +
                    "${summary.stubsCalledTotal} en total" +
                    (if (top.isNotEmpty()) "; los más llamados: $top" else "") + "."
            }
            if (summary.importsMissingTotal > 0) {
                limits += "Funciones que el juego importa y no existen en la capa: " +
                    "${summary.importsMissingTotal}."
            }
            if (summary.capturedShadersPending > 0) {
                limits += "Shaders capturados jugando sin traducir: " +
                    "${summary.capturedShadersPending}. Al repreparar se traducen una vez " +
                    "y quedan en caché."
                actions += Action.REPREPARE_SHADERS
            }
            val ramPeak = summary.ramPeakMb
            val ramTotal = summary.ramTotalGb
            if (ramPeak != null && ramTotal != null && ramTotal > 0) {
                limits += "Memoria: pico de ${ramPeak.toInt()} MB de " +
                    "${"%.1f".format(ramTotal)} GB del teléfono."
            }
            val thermal = summary.thermalSocPeakC
            if (thermal != null && thermal >= 75) {
                limits += "Calor: el procesador llegó a $thermal °C en la corrida; " +
                    "con ese calor el teléfono baja relojes y el juego pierde velocidad."
            }
        }
        if (ONLINE_SDK_SIGNATURE in logText) {
            limits += "El registro dice que el juego pide su SDK en línea y no se cargó: " +
                "la línea online_sdk=1 es el arreglo conocido."
        }
        val firmware = FirmwareAssistant.knownFor(titleId)
        if (firmware != null && !firmwareImported) {
            limits += "Le falta el firmware de tu consola: ${firmware.withoutIt}. " +
                "KYVREN nunca lo descarga; se importa el volcado de tu propia consola."
            actions += Action.IMPORT_FIRMWARE
        }
        actions += Action.TRY_FIX
        actions += Action.SHARE_LOG
        if (hasUserLines) actions += Action.SHARE_RECIPE
        actions += Action.DELETE
        return Card(limits, actions.distinct())
    }

    /**
     * El texto que se le manda al asistente: el summary medido, los stubs,
     * un recorte saneado del registro y los casos que calzan. Sin rutas,
     * sin claves, sin contenido del juego: solo metadatos de la corrida.
     * La respuesta pedida es un solo objeto JSON, para poder validarla.
     */
    fun assistantPrompt(
        titleId: String,
        gameName: String,
        summary: RunSummary?,
        logExcerpt: String,
        casesExcerpt: String,
        existing: List<Line>,
    ): Pair<String, String> {
        val system = "Sos el asistente de KYVREN, una capa universal que corre juegos de " +
            "Switch en Android sin perfil. Proponés como máximo UNA excepción de una línea " +
            "para un juego, o ninguna si no hay evidencia. Respondés SOLO con un objeto JSON: " +
            "{\"kind\":\"env|cfg|sdk|ninguno\",\"value\":\"...\",\"reason\":\"motivo en " +
            "español claro, corto\"}. Para env, value es KEY=VALUE y KEY solo puede ser uno " +
            "de: " + ENV_SWITCHES.keys.joinToString(", ") + ". Para cfg, value es clave=valor " +
            "y la clave solo puede ser una de: " + CFG_KEYS.joinToString(", ") + ". Para sdk, " +
            "value es online_sdk=1. No inventes interruptores ni compatibilidad: si los datos " +
            "no alcanzan, kind=ninguno y decí por qué. El jugador decide si se aplica."
        val user = buildString {
            append("Juego: ").append(gameName).append(" (").append(titleId.uppercase()).append(")\n")
            if (summary == null) {
                append("Sin corrida medida todavía.\n")
            } else {
                append("Última corrida: desenlace=").append(summary.outcome)
                append(", modo=").append(summary.mode)
                summary.mainBuildId?.let { append(", build=").append(it) }
                summary.gameVersion?.let { append(", versión=").append(it) }
                summary.gpu?.let { append(", GPU=").append(it) }
                (summary.driverName ?: summary.driverLibrary)?.let {
                    append(", driver=").append(it)
                }
                append(", frames=").append(summary.frames)
                summary.fpsMean?.let { append(", fps_medio=").append("%.1f".format(it)) }
                summary.fpsMin?.let { append(", fps_min=").append("%.1f".format(it)) }
                summary.frametimeP95Ms?.let { append(", frametime_p95_ms=").append(it) }
                summary.ramPeakMb?.let { append(", ram_pico_mb=").append(it.toInt()) }
                append(", shaders_pendientes=").append(summary.capturedShadersPending)
                append('\n')
                if (summary.stubsCalled.isNotEmpty()) {
                    append("Stubs llamados (nombre: veces):\n")
                    summary.stubsCalled.take(40).forEach {
                        append("- ").append(it.name).append(": ").append(it.calls).append('\n')
                    }
                }
                if (summary.importsMissing.isNotEmpty()) {
                    append("Imports sin implementación:\n")
                    summary.importsMissing.take(40).forEach { append("- ").append(it).append('\n') }
                }
            }
            if (existing.isNotEmpty()) {
                append("Líneas que el juego ya tiene (no repetir; tope $MAX_LINES):\n")
                existing.forEach {
                    append("- ").append(it.kind).append(' ').append(it.value).append('\n')
                }
            }
            if (casesExcerpt.isNotBlank()) {
                append("Casos conocidos que calzan:\n").append(casesExcerpt.take(3000)).append('\n')
            }
            if (logExcerpt.isNotBlank()) {
                append("Recorte del registro (saneado):\n")
                    .append(sanitizeLog(logExcerpt).takeLast(6000)).append('\n')
            }
        }
        return system to user
    }

    private val PATH_LIKE = Regex("(/[^\\s:'\"]+)+")
    private val KEY_LIKE = Regex("(?i)(api[_-]?key|authorization|bearer|prod\\.keys)\\S*")

    /** El registro sin rutas ni nada parecido a una clave, antes de salir del teléfono. */
    fun sanitizeLog(text: String): String =
        KEY_LIKE.replace(PATH_LIKE.replace(text, "<ruta>"), "<clave>")

    /**
     * La receta para compartir cuando una línea funciona: solo metadatos
     * (título, build, línea, motivo y el desenlace medido si lo hay).
     * Nunca contenido del juego ni claves.
     */
    fun recipe(
        gameName: String,
        titleId: String,
        summary: RunSummary?,
        lines: List<Line>,
    ): String = buildString {
        append("Receta KYVREN (capa universal, excepción de una línea)\n")
        append("Juego: ").append(gameName).append(" (").append(titleId.uppercase()).append(")\n")
        summary?.mainBuildId?.let { append("Build: ").append(it).append('\n') }
        summary?.gameVersion?.let { append("Versión: ").append(it).append('\n') }
        lines.forEach { append(it.tsv(titleId)).append('\n') }
        if (summary != null && summary.measured) {
            append("Corrida medida tras el arreglo: desenlace ").append(summary.outcome)
            summary.fpsMean?.let { append(", ").append("%.1f".format(it)).append(" fps de media") }
            append(".\n")
        }
    }
}
