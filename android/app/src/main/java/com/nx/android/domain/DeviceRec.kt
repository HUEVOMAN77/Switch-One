// Ruta en el repo: android/app/src/main/java/com/nx/android/domain/DeviceRec.kt
package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Las recomendaciones por dispositivo (Fase 6 de "Fases 1 a 10"): qué
 * conviene para ESTE juego en ESTE teléfono, cuando el historial local lo
 * respalda.
 *
 * El problema que resuelve (PDF del plan, §7): sin esta fase, dos teléfonos
 * con Vulkan 1.1 reciben exactamente la misma configuración. El selector de
 * la Fase 3 ya mira la GPU, el Vulkan, la memoria, la pantalla y el último
 * arranque, pero no distingue un teléfono que ya arrancó bien este juego en
 * Equilibrado de otro que falló en Equilibrado: esta fase lo EXTENDE con
 * reglas por dispositivo basadas en historial, no lo duplica. La decisión
 * del selector sigue siendo la base ([DeviceRecs.Input.base]); las reglas
 * solo la afinan cuando hay respaldo local, y nunca la suben por encima de
 * la última configuración que funcionó (`lastWorking`, el techo de la Fase
 * 3).
 *
 * La regla de oro, sin excepciones: una recomendación solo se muestra si
 * hay al menos un resultado local que la respalde (un informe de la prueba
 * de la Fase 5, el registro de la Fase 4 o el último arranque del libro de
 * la Fase 3). Sin historial no hay recomendación: la pantalla lo dice así
 * (`devrec_no_recommendations`) y la recomendación del selector sigue
 * valiendo. Nada se sugiere por teoría.
 *
 * Las reglas SON DATOS, no condiciones dispersas en el código: viven en
 * JSON ([DeviceRecRulesJson.DEFAULT_JSON], y en el archivo editable
 * `assets/device_recommendation_rules.json`, que la pantalla lee con
 * prioridad y que tiene el mismo contenido). El motor ([DeviceRecs]) solo
 * interpreta ese JSON: cambiar una regla, añadir una familia de GPU o
 * subir un mínimo de RAM no toca el código. Cada regla trae su condición
 * (familia de GPU, Vulkan, Turnip, memoria, resolución), su recomendación
 * y su razón; el usuario ve la razón y el respaldo de cada recomendación
 * (`devrec_reason_*`, `devrec_evidence_*`).
 *
 * Qué puede sugerir una regla (las del plan, §7.2):
 * - Un preajuste (con su resolución, FPS y presentación de la tabla de la
 *   Fase 3): Equilibrado cuando el historial dice que ahí arrancó bien,
 *   Compatibilidad cuando dice que ahí falló.
 * - Solo la presentación (FIFO): cuando hay parpadeo anotado.
 * - Solo la caché de sombreadores (mantenerla activada): cuando el último
 *   intento se cerró compilando sombreadores.
 * La "menor resolución" es la del preajuste recomendado (75% en
 * Compatibilidad, 85% en Equilibrado, 100% en Calidad): la recomendación
 * muestra el % explícito, y aplicar pone el preajuste, como en el
 * selector (el % numérico no se escribe en el paquete; ver NOTAS.md de la
 * Fase 3).
 *
 * Prioridad y conflictos: las reglas se evalúan en el orden del JSON. La
 * primera regla de preajuste que dispara (con respaldo) fija el
 * preajuste; las demás reglas de preajuste que disparen no se listan (su
 * recomendación no se aplicó). Los ajustes sueltos (presentación, caché)
 * se suman todos. Cuando dos evidencias se contradicen (un fallo viejo en
 * Equilibrado y un último arranque bueno), manda el fallo: la regla de
 * fallo tiene prioridad en el JSON y la lectura es conservadora.
 *
 * Puro Kotlin, sin Android, salvo el JSON: las pruebas corren en la JVM.
 * Una regla rota en el JSON se salta sin tumbar a las demás, y un JSON que
 * no se entiende da cero reglas (cero recomendaciones, nunca un
 * preajuste inventado).
 */

/** Qué cambia una recomendación por dispositivo. */
enum class DeviceRecKind {
    /** Cambia el preajuste (y con él, su resolución, FPS y presentación). */
    PRESET,
    /** Cambia solo la presentación (FIFO, por parpadeo). */
    PRESENTATION,
    /** Cambia solo la caché de sombreadores (mantenerla activada). */
    SHADER_CACHE,
}

/** La razón de una recomendación: una sola cosa cada una, para que la
 *  pantalla la explique en una línea. */
enum class DeviceRecReason(val key: String) {
    /** El juego ya arrancó bien en Equilibrado en este teléfono. */
    GOOD_HISTORY("good_history"),
    /** El juego falló en un preajuste más alto en este teléfono. */
    FAILED_ABOVE("failed_above"),
    /** Hay parpadeo anotado en este juego. */
    FLICKER("flicker"),
    /** El último intento se cerró compilando sombreadores. */
    SHADER_CRASH("shader_crash"),
    /** El último intento se quedó en pantalla negra. */
    BLACK_SCREEN("black_screen"),
    /** El último arranque fue bueno en este teléfono. */
    GOOD_BOOT("good_boot");

    companion object {
        fun fromKey(key: String): DeviceRecReason? =
            values().firstOrNull { it.key == key }
    }
}

/** Qué respaldo local muestra la pantalla junto a la recomendación. */
enum class DeviceRecEvidenceKind {
    /** Pruebas de la Fase 5 que pasaron en ese preajuste (o más alto). */
    PASSED_TESTS,
    /** Pruebas de la Fase 5 que fallaron en un preajuste más alto. */
    FAILED_TESTS,
    /** El último resultado registrado de la Fase 4. */
    RECORD_OUTCOME,
    /** Una incidencia anotada en el registro de la Fase 4. */
    ISSUE,
    /** El último arranque del libro fue bueno. */
    GOOD_BOOT,
}

/**
 * El respaldo local de una recomendación: qué resultado concreto la
 * sostiene, para que la pantalla lo enseñe (nunca un número sin origen).
 */
data class DeviceRecEvidence(
    val kind: DeviceRecEvidenceKind,
    /** El preajuste del que hablan las pruebas (PASSED_TESTS, FAILED_TESTS). */
    val preset: GameProfilePreset? = null,
    /** Cuántos resultados locales la respaldan (pruebas + registro). */
    val count: Int = 0,
    /** El resultado del registro (RECORD_OUTCOME). */
    val outcome: CompatDbOutcome? = null,
    /** La incidencia anotada (ISSUE). */
    val issue: CompatGraphicsIssue? = null,
)

/** Qué versión de Vulkan pide una regla. */
enum class DeviceRecVulkan {
    /** Cualquier versión (también sin leer). */
    ANY,
    /** Vulkan 1.1 del sistema (versión leída y menor que 1.3). */
    V11,
    /** Vulkan 1.3 del sistema (versión leída y 1.3 o más). */
    V13_PLUS,
    /** La versión no se pudo leer. */
    UNKNOWN,
}

/** Si la regla pide Turnip instalado o elegido, o lo contrario. */
enum class DeviceRecTurnip {
    /** Da igual si hay Turnip o no. */
    ANY,
    /** Solo cuando hay un Turnip (vale como Vulkan 1.3 para este juego). */
    YES,
    /** Solo cuando NO hay Turnip. */
    NO,
}

/** Qué evidencia local exige una regla para disparar. */
enum class DeviceRecEvidenceNeed {
    /** Al menos [DeviceRecRule.minCount] pruebas que pasaron (o un
     *  registro bueno) en ese preajuste o más alto. */
    PASSED_AT_OR_ABOVE,
    /** Al menos [DeviceRecRule.minCount] pruebas que fallaron (o un
     *  registro de cierre) en un preajuste más alto que ese. */
    FAILED_ABOVE,
    /** El registro de la Fase 4 tiene ese resultado. */
    RECORD_OUTCOME,
    /** El registro de la Fase 4 tiene esa incidencia anotada. */
    ISSUE,
    /** El último arranque del libro fue bueno. */
    GOOD_BOOT,
}

/**
 * UNA regla por dispositivo, como dato (una fila del JSON). Un 0 en un
 * mínimo o un máximo es "sin esa condición": una regla sin condición de
 * RAM dispara en cualquier teléfono con RAM desconocida, y una con
 * mínimo o máximo de RAM NO dispara si la RAM no se pudo leer (un dato
 * desconocido nunca satisface un mínimo ni un máximo).
 */
data class DeviceRecRule(
    /** Clave estable de la regla (se enseña en los tests, no en la pantalla). */
    val id: String,
    val kind: DeviceRecKind,
    /** La familia de GPU que pide (null = cualquiera). */
    val gpu: GpuFamily? = null,
    val vulkan: DeviceRecVulkan = DeviceRecVulkan.ANY,
    val turnip: DeviceRecTurnip = DeviceRecTurnip.ANY,
    /** RAM total mínima en GB (0 = sin mínimo). */
    val minTotalRamGb: Int = 0,
    /** RAM total máxima en GB, exclusiva (0 = sin máximo). */
    val maxTotalRamGb: Int = 0,
    /** Resolución máxima de pantalla en megapíxeles (0 = sin máximo). */
    val maxScreenMp: Int = 0,
    val evidence: DeviceRecEvidenceNeed,
    /** El preajuste de la evidencia (PASSED_AT_OR_ABOVE, FAILED_ABOVE). */
    val evidencePreset: GameProfilePreset? = null,
    /** El resultado del registro que pide (RECORD_OUTCOME). */
    val evidenceOutcome: CompatDbOutcome? = null,
    /** La incidencia que pide (ISSUE). */
    val evidenceIssue: CompatGraphicsIssue? = null,
    /** Cuántos resultados locales hacen falta (1 por defecto). */
    val minCount: Int = 1,
    /** El preajuste que recomienda (solo PRESET). */
    val preset: GameProfilePreset? = null,
    /** La resolución en % (0 = la de la tabla de ese preajuste). */
    val resolutionPercent: Int = 0,
    /** El límite de FPS (0 = sin límite; -1 = el de la tabla de ese preajuste). */
    val fpsLimit: Int = -1,
    /** La presentación que recomienda (null = la de la tabla). */
    val presentation: ConfigSelector.Presentation? = null,
    /** La caché de sombreadores (null = la de la tabla). */
    val shaderCache: Boolean? = null,
    val reason: DeviceRecReason,
)

/**
 * Una recomendación por dispositivo que sí se muestra: la regla que la
 * dio, qué cambia y con qué respaldo. Los campos de valor son los que de
 * verdad se aplicaron (después del techo estable): si la regla pedía
 * Equilibrado y el techo lo bajó a Compatibilidad, aquí va
 * Compatibilidad, no Equilibrado.
 */
data class DeviceRec(
    val ruleId: String,
    val kind: DeviceRecKind,
    /** El preajuste recomendado (solo PRESET; null en los ajustes sueltos). */
    val preset: GameProfilePreset?,
    /** La resolución recomendada, en % (null cuando no cambia). */
    val resolutionPercent: Int?,
    /** El límite de FPS recomendado, 0 = sin límite (null cuando no cambia). */
    val fpsLimit: Int?,
    /** La presentación recomendada (null cuando no cambia). */
    val presentation: ConfigSelector.Presentation?,
    /** La caché de sombreadores recomendada (null cuando no cambia). */
    val shaderCache: Boolean?,
    val reason: DeviceRecReason,
    val evidence: DeviceRecEvidence,
)

/** Las reglas como JSON: el formato editable y su lectura. */
object DeviceRecRulesJson {

    /**
     * Las reglas por defecto, en el orden en que se evalúan (la primera
     * de preajuste que dispara manda). El mismo contenido vive en
     * `assets/device_recommendation_rules.json`: si ese archivo existe y
     * se entiende, la pantalla lo usa; si no, usa este. Mantener los dos
     * iguales (el test `DeviceRecTest` lo comprueba contra el archivo).
     *
     * 1. `good-history-balanced`: Adreno, Vulkan 1.1 sin Turnip, 6 GB o
     *    más de RAM total, y al menos una prueba que pasó (o un registro
     *    bueno) en Equilibrado o más alto → Equilibrado.
     * 2. `low-ram-compat`: Vulkan 1.1 sin Turnip, menos de 6 GB de RAM
     *    total, y al menos un fallo en un preajuste más alto que
     *    Compatibilidad → Compatibilidad.
     * 3. `fifo-after-flicker`: parpadeo anotado → presentación FIFO.
     * 4. `cache-after-shader-crash`: último intento cerrado compilando
     *    sombreadores → mantener la caché activada.
     * 5. `compat-after-black-screen`: último intento en pantalla negra →
     *    Compatibilidad con FIFO.
     * 6. `balanced-after-good-boot`: Vulkan 1.1 sin Turnip y último
     *    arranque bueno → Equilibrado.
     */
    const val DEFAULT_JSON = """
[
  {
    "id": "good-history-balanced",
    "kind": "preset",
    "gpu": "ADRENO",
    "vulkan": "1.1",
    "turnip": "no",
    "minRamGb": 6,
    "evidence": "passed_at_or_above",
    "evidencePreset": "BALANCED",
    "minCount": 1,
    "preset": "BALANCED",
    "reason": "good_history"
  },
  {
    "id": "low-ram-compat",
    "kind": "preset",
    "gpu": "ANY",
    "vulkan": "1.1",
    "turnip": "no",
    "maxRamGb": 6,
    "evidence": "failed_above",
    "evidencePreset": "COMPATIBILITY",
    "minCount": 1,
    "preset": "COMPATIBILITY",
    "reason": "failed_above"
  },
  {
    "id": "fifo-after-flicker",
    "kind": "presentation",
    "gpu": "ANY",
    "vulkan": "any",
    "turnip": "any",
    "evidence": "issue",
    "evidenceIssue": "flicker",
    "presentation": "FIFO",
    "reason": "flicker"
  },
  {
    "id": "cache-after-shader-crash",
    "kind": "shader_cache",
    "gpu": "ANY",
    "vulkan": "any",
    "turnip": "any",
    "evidence": "record",
    "evidenceOutcome": "CRASH_DURING_SHADERS",
    "shaderCache": true,
    "reason": "shader_crash"
  },
  {
    "id": "compat-after-black-screen",
    "kind": "preset",
    "gpu": "ANY",
    "vulkan": "any",
    "turnip": "any",
    "evidence": "record",
    "evidenceOutcome": "BLACK_SCREEN",
    "preset": "COMPATIBILITY",
    "presentation": "FIFO",
    "reason": "black_screen"
  },
  {
    "id": "balanced-after-good-boot",
    "kind": "preset",
    "gpu": "ANY",
    "vulkan": "1.1",
    "turnip": "no",
    "evidence": "good_boot",
    "preset": "BALANCED",
    "reason": "good_boot"
  }
]
"""

    /** Las reglas por defecto, ya leídas. */
    fun defaultRules(): List<DeviceRecRule> = decode(DEFAULT_JSON)

    /** Las reglas de un JSON (un array de reglas). Un JSON que no se
     *  entiende da cero reglas; una regla rota se salta sin tumbar a
     *  las demás. */
    fun decode(jsonString: String): List<DeviceRecRule> {
        val array = runCatching { JSONArray(jsonString) }.getOrNull() ?: return emptyList()
        val out = ArrayList<DeviceRecRule>()
        for (i in 0 until array.length()) {
            val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
            decodeRule(item)?.let { out += it }
        }
        return out
    }

    /** Las reglas en JSON (el mismo formato que [DeviceRecRulesJson.DEFAULT_JSON]). */
    fun encode(rules: List<DeviceRecRule>): String {
        val array = JSONArray()
        rules.forEach { array.put(encodeRule(it)) }
        return array.toString(2)
    }

    private fun decodeRule(o: JSONObject): DeviceRecRule? = try {
        val id = o.optString("id", "")
        if (id.isEmpty()) return null
        val kind = when (o.optString("kind", "")) {
            "preset" -> DeviceRecKind.PRESET
            "presentation" -> DeviceRecKind.PRESENTATION
            "shader_cache" -> DeviceRecKind.SHADER_CACHE
            else -> return null
        }
        val gpu = o.optString("gpu", "ANY").let {
            if (it == "ANY" || it.isEmpty()) null
            else runCatching { GpuFamily.valueOf(it) }.getOrNull() ?: return null
        }
        val vulkan = when (o.optString("vulkan", "any")) {
            "any", "" -> DeviceRecVulkan.ANY
            "1.1" -> DeviceRecVulkan.V11
            "1.3+" -> DeviceRecVulkan.V13_PLUS
            "unknown" -> DeviceRecVulkan.UNKNOWN
            else -> return null
        }
        val turnip = when (o.optString("turnip", "any")) {
            "any", "" -> DeviceRecTurnip.ANY
            "yes" -> DeviceRecTurnip.YES
            "no" -> DeviceRecTurnip.NO
            else -> return null
        }
        val evidence = when (o.optString("evidence", "")) {
            "passed_at_or_above" -> DeviceRecEvidenceNeed.PASSED_AT_OR_ABOVE
            "failed_above" -> DeviceRecEvidenceNeed.FAILED_ABOVE
            "record" -> DeviceRecEvidenceNeed.RECORD_OUTCOME
            "issue" -> DeviceRecEvidenceNeed.ISSUE
            "good_boot" -> DeviceRecEvidenceNeed.GOOD_BOOT
            else -> return null
        }
        val reason = DeviceRecReason.fromKey(o.optString("reason", "")) ?: return null
        // Una regla de preajuste sin preajuste no recomienda nada.
        val preset = o.optString("preset", "").let {
            if (it.isEmpty()) null else runCatching { GameProfilePreset.valueOf(it) }.getOrNull()
        }
        if (kind == DeviceRecKind.PRESET && preset == null) return null
        DeviceRecRule(
            id = id,
            kind = kind,
            gpu = gpu,
            vulkan = vulkan,
            turnip = turnip,
            minTotalRamGb = o.optInt("minRamGb", 0).coerceAtLeast(0),
            maxTotalRamGb = o.optInt("maxRamGb", 0).coerceAtLeast(0),
            maxScreenMp = o.optInt("maxScreenMp", 0).coerceAtLeast(0),
            evidence = evidence,
            evidencePreset = o.optString("evidencePreset", "").let {
                if (it.isEmpty()) null else runCatching { GameProfilePreset.valueOf(it) }.getOrNull()
            },
            evidenceOutcome = o.optString("evidenceOutcome", "").let {
                if (it.isEmpty()) null else runCatching { CompatDbOutcome.valueOf(it) }.getOrNull()
            },
            evidenceIssue = o.optString("evidenceIssue", "").let {
                if (it.isEmpty()) null else CompatGraphicsIssue.fromKey(it)
            },
            minCount = o.optInt("minCount", 1).coerceAtLeast(1),
            preset = preset,
            resolutionPercent = o.optInt("resolution", 0).coerceAtLeast(0),
            fpsLimit = o.optInt("fps", -1),
            presentation = o.optString("presentation", "").let {
                if (it.isEmpty()) null else runCatching {
                    ConfigSelector.Presentation.valueOf(it)
                }.getOrNull()
            },
            shaderCache = if (o.has("shaderCache")) o.optBoolean("shaderCache") else null,
            reason = reason,
        )
    } catch (_: Exception) {
        null
    }

    private fun encodeRule(rule: DeviceRecRule): JSONObject {
        val o = JSONObject()
            .put("id", rule.id)
            .put("kind", when (rule.kind) {
                DeviceRecKind.PRESET -> "preset"
                DeviceRecKind.PRESENTATION -> "presentation"
                DeviceRecKind.SHADER_CACHE -> "shader_cache"
            })
            .put("gpu", rule.gpu?.name ?: "ANY")
            .put("vulkan", when (rule.vulkan) {
                DeviceRecVulkan.ANY -> "any"
                DeviceRecVulkan.V11 -> "1.1"
                DeviceRecVulkan.V13_PLUS -> "1.3+"
                DeviceRecVulkan.UNKNOWN -> "unknown"
            })
            .put("turnip", when (rule.turnip) {
                DeviceRecTurnip.ANY -> "any"
                DeviceRecTurnip.YES -> "yes"
                DeviceRecTurnip.NO -> "no"
            })
            .put("evidence", when (rule.evidence) {
                DeviceRecEvidenceNeed.PASSED_AT_OR_ABOVE -> "passed_at_or_above"
                DeviceRecEvidenceNeed.FAILED_ABOVE -> "failed_above"
                DeviceRecEvidenceNeed.RECORD_OUTCOME -> "record"
                DeviceRecEvidenceNeed.ISSUE -> "issue"
                DeviceRecEvidenceNeed.GOOD_BOOT -> "good_boot"
            })
            .put("minCount", rule.minCount)
            .put("reason", rule.reason.key)
        if (rule.minTotalRamGb > 0) o.put("minRamGb", rule.minTotalRamGb)
        if (rule.maxTotalRamGb > 0) o.put("maxRamGb", rule.maxTotalRamGb)
        if (rule.maxScreenMp > 0) o.put("maxScreenMp", rule.maxScreenMp)
        rule.evidencePreset?.let { o.put("evidencePreset", it.name) }
        rule.evidenceOutcome?.let { o.put("evidenceOutcome", it.name) }
        rule.evidenceIssue?.let { o.put("evidenceIssue", it.key) }
        rule.preset?.let { o.put("preset", it.name) }
        if (rule.resolutionPercent > 0) o.put("resolution", rule.resolutionPercent)
        if (rule.fpsLimit >= 0) o.put("fps", rule.fpsLimit)
        rule.presentation?.let { o.put("presentation", it.name) }
        rule.shaderCache?.let { o.put("shaderCache", it) }
        return o
    }
}

/**
 * El motor de recomendaciones por dispositivo (puro, sin reloj ni azar:
 * mismas entradas, misma salida).
 */
object DeviceRecs {

    private const val GB_BYTES = 1L * 1024 * 1024 * 1024

    /** Un registro de cierre (Fase 4) que cuenta como fallo para una regla. */
    private val CRASH_OUTCOMES = setOf(
        CompatDbOutcome.CRASH_DURING_SHADERS,
        CompatDbOutcome.CRASH_MEMORY,
        CompatDbOutcome.BLACK_SCREEN,
        CompatDbOutcome.NOT_COMPATIBLE,
    )

    /**
     * Todo lo que el motor mira, ya leído por otras fases. Un 0 es "no se
     * pudo leer": ninguna condición de mínimo o máximo se satisface con un
     * dato desconocido.
     *
     * @param base la decisión del selector de la Fase 3 (la base que se afina).
     * @param gpuFamily la familia de la GPU (`GL_RENDERER`).
     * @param vulkanVersion la versión de Vulkan del sistema (0 = no se pudo leer).
     * @param turnipAvailable hay un Turnip instalado o elegido para este juego.
     * @param totalRamBytes la RAM total del teléfono (0 = no se leyó).
     * @param screenPixels los píxeles de la pantalla (ancho por alto; 0 = no se leyó).
     * @param record el registro de la Fase 4 de este juego (null = sin intentos).
     * @param reports los informes de pruebas de la Fase 5 de este juego.
     * @param lastBootOk el último arranque del libro fue bueno, sin recuperaciones.
     * @param lastWorkingPreset el preajuste de la última configuración que
     *   funcionó (null = sin estable: sin techo).
     * @param rules las reglas como datos (por defecto, las del JSON).
     */
    data class Input(
        val base: ConfigSelector.Decision,
        val gpuFamily: GpuFamily = GpuFamily.UNKNOWN,
        val vulkanVersion: Int = 0,
        val turnipAvailable: Boolean = false,
        val totalRamBytes: Long = 0L,
        val screenPixels: Long = 0L,
        val record: CompatDbEntry? = null,
        val reports: List<CompatTestReport> = emptyList(),
        val lastBootOk: Boolean = false,
        val lastWorkingPreset: GameProfilePreset? = null,
        val rules: List<DeviceRecRule> = DeviceRecRulesJson.defaultRules(),
    )

    /** La decisión afinada y las recomendaciones que se muestran. */
    data class Result(
        /** La decisión del selector con los ajustes respaldados aplicados. */
        val refined: ConfigSelector.Decision,
        /** Las recomendaciones (vacía = sin respaldo local, no se muestra nada). */
        val recommendations: List<DeviceRec>,
    )

    /** La decisión afinada y sus recomendaciones (vacía sin respaldo local). */
    fun recommend(input: Input): Result {
        // Un registro vacío es como no tener registro: no respalda nada.
        val record = input.record?.takeIf { !it.isEmpty }
        val clean = input.copy(record = record)
        // Primero se recogen las reglas que disparan CON respaldo, en el
        // orden del JSON; después se aplican: primero el preajuste (solo
        // la primera regla de preajuste que dispara lo fija; las demás no
        // se listan porque su recomendación no se aplicó) y después los
        // ajustes sueltos (presentación, caché), que siempre van encima de
        // la tabla del preajuste, disparen antes o después que él.
        val firing = ArrayList<Pair<DeviceRecRule, DeviceRecEvidence>>()
        for (rule in clean.rules) {
            if (!matchesDevice(rule, clean)) continue
            val evidence = backingEvidence(rule, clean) ?: continue
            firing += rule to evidence
        }
        var refined = input.base
        var presetSet = false
        val recs = ArrayList<DeviceRec>()
        for ((rule, evidence) in firing) {
            if (rule.kind != DeviceRecKind.PRESET) continue
            if (presetSet || rule.preset == null) continue
            refined = applyPresetRule(refined, rule, clean.lastWorkingPreset)
            presetSet = true
            recs += DeviceRec(
                ruleId = rule.id,
                kind = rule.kind,
                preset = refined.preset,
                resolutionPercent = refined.resolutionPercent,
                fpsLimit = refined.fpsLimit,
                presentation = refined.presentation,
                shaderCache = refined.shaderCache,
                reason = rule.reason,
                evidence = evidence,
            )
        }
        for ((rule, evidence) in firing) {
            when (rule.kind) {
                DeviceRecKind.PRESET -> Unit
                DeviceRecKind.PRESENTATION -> {
                    val presentation = rule.presentation ?: continue
                    refined = refined.copy(presentation = presentation)
                    recs += DeviceRec(
                        ruleId = rule.id,
                        kind = rule.kind,
                        preset = null,
                        resolutionPercent = null,
                        fpsLimit = null,
                        presentation = presentation,
                        shaderCache = null,
                        reason = rule.reason,
                        evidence = evidence,
                    )
                }
                DeviceRecKind.SHADER_CACHE -> {
                    val shaderCache = rule.shaderCache ?: continue
                    refined = refined.copy(shaderCache = shaderCache)
                    recs += DeviceRec(
                        ruleId = rule.id,
                        kind = rule.kind,
                        preset = null,
                        resolutionPercent = null,
                        fpsLimit = null,
                        presentation = null,
                        shaderCache = shaderCache,
                        reason = rule.reason,
                        evidence = evidence,
                    )
                }
            }
        }
        return Result(refined = refined, recommendations = recs)
    }

    /** Si la regla vale para ESTE teléfono (su condición, sin el historial). */
    private fun matchesDevice(rule: DeviceRecRule, input: Input): Boolean {
        if (rule.gpu != null && rule.gpu != input.gpuFamily) return false
        when (rule.vulkan) {
            DeviceRecVulkan.ANY -> Unit
            DeviceRecVulkan.V11 -> {
                if (input.vulkanVersion == 0 ||
                    input.vulkanVersion >= CompatibilityCheck.VULKAN_1_3
                ) return false
            }
            DeviceRecVulkan.V13_PLUS -> {
                if (input.vulkanVersion < CompatibilityCheck.VULKAN_1_3) return false
            }
            DeviceRecVulkan.UNKNOWN -> {
                if (input.vulkanVersion != 0) return false
            }
        }
        when (rule.turnip) {
            DeviceRecTurnip.ANY -> Unit
            DeviceRecTurnip.YES -> if (!input.turnipAvailable) return false
            DeviceRecTurnip.NO -> if (input.turnipAvailable) return false
        }
        // Un dato desconocido (0) nunca satisface un mínimo ni un máximo.
        if (rule.minTotalRamGb > 0 &&
            (input.totalRamBytes <= 0L || input.totalRamBytes < rule.minTotalRamGb * GB_BYTES)
        ) return false
        if (rule.maxTotalRamGb > 0 &&
            (input.totalRamBytes <= 0L || input.totalRamBytes >= rule.maxTotalRamGb * GB_BYTES)
        ) return false
        if (rule.maxScreenMp > 0 &&
            (input.screenPixels <= 0L || input.screenPixels > rule.maxScreenMp * 1_000_000L)
        ) return false
        return true
    }

    /** El respaldo local de una regla, o null si no lo hay (entonces la
     *  regla no se muestra: sin respaldo no hay recomendación). */
    private fun backingEvidence(rule: DeviceRecRule, input: Input): DeviceRecEvidence? {
        return when (rule.evidence) {
            DeviceRecEvidenceNeed.PASSED_AT_OR_ABOVE -> {
                val preset = rule.evidencePreset ?: return null
                val count = passedCount(input, preset)
                if (count >= rule.minCount.coerceAtLeast(1)) {
                    DeviceRecEvidence(DeviceRecEvidenceKind.PASSED_TESTS, preset, count)
                } else {
                    null
                }
            }
            DeviceRecEvidenceNeed.FAILED_ABOVE -> {
                val preset = rule.evidencePreset ?: return null
                val count = failedCount(input, preset)
                if (count >= rule.minCount.coerceAtLeast(1)) {
                    DeviceRecEvidence(DeviceRecEvidenceKind.FAILED_TESTS, preset, count)
                } else {
                    null
                }
            }
            DeviceRecEvidenceNeed.RECORD_OUTCOME -> {
                val outcome = rule.evidenceOutcome ?: return null
                if (input.record?.outcome == outcome) {
                    DeviceRecEvidence(DeviceRecEvidenceKind.RECORD_OUTCOME, outcome = outcome, count = 1)
                } else {
                    null
                }
            }
            DeviceRecEvidenceNeed.ISSUE -> {
                val issue = rule.evidenceIssue ?: return null
                if (input.record?.graphicsIssues?.contains(issue) == true) {
                    DeviceRecEvidence(DeviceRecEvidenceKind.ISSUE, issue = issue, count = 1)
                } else {
                    null
                }
            }
            DeviceRecEvidenceNeed.GOOD_BOOT -> {
                if (input.lastBootOk) {
                    DeviceRecEvidence(DeviceRecEvidenceKind.GOOD_BOOT, count = 1)
                } else {
                    null
                }
            }
        }
    }

    /** Pruebas que pasaron (o un registro bueno) en ese preajuste o más alto. */
    private fun passedCount(input: Input, preset: GameProfilePreset): Int {
        val level = levelOf(preset)
        var count = input.reports.count {
            it.outcome == CompatTestOutcome.PASSED && levelOf(it.preset) >= level
        }
        val record = input.record
        if (record != null &&
            (record.outcome == CompatDbOutcome.RUNS_WELL ||
                record.outcome == CompatDbOutcome.LIMITED) &&
            levelOf(record.preset) >= level
        ) {
            count += 1
        }
        return count
    }

    /** Pruebas que fallaron (o un registro de cierre) en un preajuste más alto. */
    private fun failedCount(input: Input, preset: GameProfilePreset): Int {
        val level = levelOf(preset)
        var count = input.reports.count {
            (it.outcome == CompatTestOutcome.FAILED ||
                it.outcome == CompatTestOutcome.TIMED_OUT) &&
                levelOf(it.preset) > level
        }
        val record = input.record
        if (record != null && record.outcome in CRASH_OUTCOMES &&
            levelOf(record.preset) > level
        ) {
            count += 1
        }
        return count
    }

    /**
     * La decisión con el preajuste de la regla: la tabla de la Fase 3 para
     * ese preajuste, los campos explícitos de la regla encima, y el techo
     * estable (`lastWorking`): la recomendación nunca pasa de la última
     * configuración que funcionó. Si el techo baja el preajuste, los
     * campos explícitos de la regla no se arrastran (eran para el
     * preajuste más alto).
     */
    private fun applyPresetRule(
        base: ConfigSelector.Decision,
        rule: DeviceRecRule,
        lastWorkingPreset: GameProfilePreset?,
    ): ConfigSelector.Decision {
        val wanted = rule.preset ?: return base
        val target = if (lastWorkingPreset != null &&
            levelOf(wanted) > levelOf(lastWorkingPreset)
        ) {
            lastWorkingPreset
        } else {
            wanted
        }
        var out = tableFor(target)
        if (target == wanted) {
            if (rule.resolutionPercent > 0) out = out.copy(resolutionPercent = rule.resolutionPercent)
            if (rule.fpsLimit >= 0) out = out.copy(fpsLimit = rule.fpsLimit)
            rule.presentation?.let { out = out.copy(presentation = it) }
            rule.shaderCache?.let { out = out.copy(shaderCache = it) }
        }
        return out.copy(reasons = base.reasons)
    }

    /** La tabla de la Fase 3 para un preajuste (la misma que
     *  [ConfigSelector]: 75%/30/FIFO, 85%/60/Mailbox, 100%/sin límite/
     *  Inmediato; sombreadores activados; avanzadas solo en Calidad). */
    private fun tableFor(preset: GameProfilePreset): ConfigSelector.Decision = when (preset) {
        GameProfilePreset.COMPATIBILITY -> ConfigSelector.Decision(
            preset = preset,
            resolutionPercent = 75,
            fpsLimit = 30,
            presentation = ConfigSelector.Presentation.FIFO,
            shaderCache = true,
            advancedFeatures = false,
            reasons = emptyList(),
        )
        GameProfilePreset.BALANCED -> ConfigSelector.Decision(
            preset = preset,
            resolutionPercent = 85,
            fpsLimit = 60,
            presentation = ConfigSelector.Presentation.MAILBOX,
            shaderCache = true,
            advancedFeatures = false,
            reasons = emptyList(),
        )
        GameProfilePreset.QUALITY -> ConfigSelector.Decision(
            preset = preset,
            resolutionPercent = 100,
            fpsLimit = 0,
            presentation = ConfigSelector.Presentation.IMMEDIATE,
            shaderCache = true,
            advancedFeatures = true,
            reasons = emptyList(),
        )
    }

    private fun levelOf(preset: GameProfilePreset): Int = when (preset) {
        GameProfilePreset.COMPATIBILITY -> 0
        GameProfilePreset.BALANCED -> 1
        GameProfilePreset.QUALITY -> 2
    }
}
