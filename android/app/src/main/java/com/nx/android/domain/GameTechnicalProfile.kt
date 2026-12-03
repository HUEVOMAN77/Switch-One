package com.nx.android.domain

import org.json.JSONObject

/**
 * El perfil técnico de UN juego (Fase 1): sus ajustes de ejecución, guardados por
 * Title ID, no una sola configuración global.
 *
 * No confundir con [com.nx.android.data.library.GameProfile]: ese es el perfil que
 * la app trae para el juego (su `android.tsv`: estado, gráficos, lo que pide); este
 * es lo que el jugador eligió para ese juego en este teléfono. Por eso el nombre
 * es otro: dos `GameProfile` en paquetes distintos solo traerían confusiones.
 *
 * Qué hace cada campo en el teléfono (verificado en el código, no inventado):
 * - [resolutionScale]: la resolución dinámica del host (`DM_DYN_SCALE`, env.txt:
 *   `low`/`medium`/`high` o un número; `0` o sin fila = apagada). En vivo.
 * - [fpsLimit]: el límite de FPS (`fps_target=` en settings.txt, vía
 *   FpsTargetSettings; el pin del gobernador `fps_pin=` sigue al mismo valor).
 * - [presentationMode]: cómo se presenta la imagen (`stretch=` en settings.txt:
 *   0 = ajustada a la proporción, 1 = llena la pantalla estirando).
 * - [shaderMode]: cuándo se compilan los sombreadores (`DM_VK_COMPUTE_WARM_MAX`,
 *   env.txt: precalentar = 256, bajo demanda = 0, seguir el perfil = sin fila).
 * - [shaderCache]: reusar la caché de sombreadores guardada. Guardado y mostrado;
 *   aplicarlo necesita que el interruptor del host (`DM_VK_NOPCACHE`) pase de
 *   depuración a perfil (Fase 2): hoy no se escribe en el paquete.
 * - [vulkan11Fallback]: intentar con el Vulkan 1.1 del sistema aunque el perfil del
 *   juego pida Vulkan 1.3. No cambia el veredicto del chequeo de compatibilidad:
 *   solo añade la nota en el detalle del juego.
 * - [advancedFeatures]: funciones avanzadas prendidas. Hoy es un solo interruptor
 *   real: `DM_GPU_TURBO=auto` en env.txt (relojes altos de GPU mientras el juego
 *   va justo de GPU).
 * - [touchProfile]: el paquete de controles táctiles del juego (`ergo`, `uni2celes`
 *   u otro de `nxnative/dm/android/themes/themes.tsv`). El porter lo mete en el
 *   paquete al portar y el host lo lee en su primer fotograma: cambiarlo aquí
 *   vale en el próximo port, no en caliente.
 * - [touchLayout]: la posición y el tamaño de los botones táctiles de este
 *   juego (Fase 9 de "Fases 1 a 10"): desplazamientos y escala sobre el tema
 *   base, no un tema nuevo. Guardado por juego; el arte lo dibuja el tema.
 * - [gamepad]: los ajustes del mando de este juego (Fase 9): mapeo de
 *   botones, zona muerta y escala de las palancas, vibración y giroscopio.
 *   Guardado por juego; el host todavía no lo lee.
 * - [audio]: los ajustes de audio de este juego (Fase 10 de "Fases 1 a
 *   10"): volumen, fotogramas de recuperación del renderizador y búferes
 *   de audio de los vídeos. Guardado por juego; los dos ajustes del
 *   renderizador se escriben en env.txt (el aplicador) y valen en el
 *   próximo arranque; el volumen lo lee el host cuando lo exponga.
 * - [modifiedAt]: cuándo se guardó este perfil por última vez (milisegundos desde
 *   la época; 0 = todavía no se guardó nunca, es el recomendado sin tocar).
 * - [lastWorking]: la última configuración que el jugador marcó como funcional
 *   (una copia de los ajustes, sin anidar otra `lastWorking` dentro).
 * - [quality]: la configuración de Calidad guardada aparte (Fase 3 de "Fases 1
 *   a 10"): los ajustes de Calidad que el jugador quiso conservar, sin tocar
 *   la estable ni la actual. Como [lastWorking], solo ajustes, sin anidar.
 * - [experimental]: la configuración experimental guardada aparte (Fase 3 de
 *   "Fases 1 a 10"): los ajustes que el jugador está probando. Nunca se
 *   escribe encima de [lastWorking]: probar algo experimental no borra la
 *   última que funcionó. Como [lastWorking], solo ajustes, sin anidar.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM. Un perfil viejo o
 * inválido nunca rompe nada: [GameTechnicalProfileJson.decode] devuelve valores
 * seguros (el preajuste de Compatibilidad) para todo lo que falte o no se entienda.
 */

/** Los tres preajustes: lo más seguro, intermedio, y lo que más pide al teléfono. */
enum class GameProfilePreset { COMPATIBILITY, BALANCED, QUALITY }

/**
 * La resolución dinámica del host (`DM_DYN_SCALE`): apagada usa la resolución
 * completa; `low`/`medium`/`high` son los niveles del host (escala mínima 0.85 /
 * 0.70 / 0.50 contra el 90% / 85% / 80% del tiempo de fotograma).
 */
enum class ResolutionScale(val dynScaleValue: String) {
    OFF("0"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
}

/** Cómo se presenta la imagen: ajustada a su proporción, o llenando la pantalla. */
enum class PresentationMode { FIT, FILL }

/**
 * Cuándo se compilan los sombreadores (`DM_VK_COMPUTE_WARM_MAX`): seguir lo que
 * diga el perfil del juego, precalentar al inicio (256), o compilar cada uno
 * cuando aparece (0).
 */
enum class ShaderMode(val warmMaxValue: Int?) {
    FOLLOW(null),
    PRELOAD(256),
    ON_DEMAND(0),
}

data class GameTechnicalProfile(
    val titleId: String,
    val gameVersion: String = "",
    val preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
    val resolutionScale: ResolutionScale = ResolutionScale.LOW,
    val fpsLimit: Int = FPS_LIMIT_SAFE, // 0 = la del juego, 30, 60
    val presentationMode: PresentationMode = PresentationMode.FIT,
    val shaderMode: ShaderMode = ShaderMode.ON_DEMAND,
    val shaderCache: Boolean = true,
    val vulkan11Fallback: Boolean = true,
    val advancedFeatures: Boolean = false,
    val touchProfile: String = TOUCH_AUTO,
    /** La posición y el tamaño de los botones táctiles de este juego (Fase 9). */
    val touchLayout: TouchLayout = TouchLayout(),
    /** Los ajustes del mando de este juego (Fase 9). */
    val gamepad: GamepadSettings = GamepadSettings(),
    /** Los ajustes de audio de este juego (Fase 10 de "Fases 1 a 10"). */
    val audio: AudioSettings = AudioSettings(),
    val modifiedAt: Long = 0L,
    val lastWorking: GameTechnicalProfile? = null,
    /** La configuración de Calidad guardada aparte (solo ajustes, sin anidar). */
    val quality: GameTechnicalProfile? = null,
    /** La configuración experimental guardada aparte (solo ajustes, sin anidar). */
    val experimental: GameTechnicalProfile? = null,
) {

    companion object {
        /** El límite de FPS seguro cuando el guardado trae otro valor (30). */
        const val FPS_LIMIT_SAFE = 30

        /** Los límites que el host entiende (`fps_target=` / `fps_pin=`). */
        val FPS_LIMITS = intArrayOf(0, 30, 60)

        /** El paquete de controles del juego según `themes.tsv`; sin fila, `ergo`. */
        const val TOUCH_AUTO = "auto"

        /** El diseño ergonómico sencillo (el de los juegos sin fila en `themes.tsv`). */
        const val TOUCH_ERGO = "ergo"

        /** El diseño de UNDER NIGHT IN-BIRTH II Sys:Celes. */
        const val TOUCH_UNI2CELES = "uni2celes"

        /**
         * Los paquetes de controles que existen en `nxnative/dm/android/themes/`
         * (rama `arm`, 5e9601a3): `ergo`, `uni2celes` y uno por juego con fila en
         * `themes.tsv`. Si se añade un paquete nuevo, se añade aquí su nombre.
         */
        val TOUCH_PACKS = setOf(
            TOUCH_ERGO, TOUCH_UNI2CELES,
            "smo", "graveyardkeeper2", "taleseternia", "octopath0", "silksong",
            "smbwonder", "plarceus", "celeste", "advancewars", "unielatclr",
            "13sentinels", "blasphemous2", "neotwewy", "monstertrain",
            "unicornoverlord", "xc3", "metroiddread", "captaintoad", "dkcreturns",
            "hades2", "papermarioorigami", "mariovsdk", "ffresonanceasian",
            "castlevania", "papermariottyd", "zeldatotk", "viractal",
        )

        /** Un paquete de controles vale si es `auto` o uno de los que existen. */
        fun validTouchProfile(value: String) = value == TOUCH_AUTO || value in TOUCH_PACKS

        /** El límite de FPS vale si es uno de los que el host entiende. */
        fun validFpsLimit(value: Int) = value in FPS_LIMITS

        /**
         * El perfil recomendado para un juego sin perfil guardado: el preajuste de
         * Compatibilidad, que es el más seguro. `lastWorking` queda en null hasta
         * que el jugador marque una configuración como funcional.
         *
         * Fase 2: el preajuste se puede pedir (DeviceCapabilityCheck lo calcula
         * por las capacidades del teléfono); sin pedirlo, es Compatibilidad,
         * como antes. Las llamadas viejas no cambian.
         */
        fun recommended(
            titleId: String,
            gameVersion: String = "",
            preset: GameProfilePreset = GameProfilePreset.COMPATIBILITY,
        ) = GameTechnicalProfile(titleId = titleId, gameVersion = gameVersion)
            .withPreset(preset)
    }

    /** Este perfil con los valores de un preajuste (identidad, `lastWorking`
     *  y controles intactos: cambiar de preajuste no mueve los botones, no
     *  toca el mando ni el audio; solo el tema táctil vuelve a automático,
     *  como en la Fase 1). */
    fun withPreset(preset: GameProfilePreset): GameTechnicalProfile = when (preset) {
        GameProfilePreset.COMPATIBILITY -> copy(
            preset = preset,
            resolutionScale = ResolutionScale.LOW,
            fpsLimit = 30,
            presentationMode = PresentationMode.FIT,
            shaderMode = ShaderMode.ON_DEMAND,
            shaderCache = true,
            vulkan11Fallback = true,
            advancedFeatures = false,
            touchProfile = TOUCH_AUTO,
        )
        GameProfilePreset.BALANCED -> copy(
            preset = preset,
            resolutionScale = ResolutionScale.MEDIUM,
            fpsLimit = 60,
            presentationMode = PresentationMode.FIT,
            shaderMode = ShaderMode.FOLLOW,
            shaderCache = true,
            vulkan11Fallback = false,
            advancedFeatures = false,
            touchProfile = TOUCH_AUTO,
        )
        GameProfilePreset.QUALITY -> copy(
            preset = preset,
            resolutionScale = ResolutionScale.OFF,
            fpsLimit = 0,
            presentationMode = PresentationMode.FIT,
            shaderMode = ShaderMode.PRELOAD,
            shaderCache = true,
            vulkan11Fallback = false,
            advancedFeatures = true,
            touchProfile = TOUCH_AUTO,
        )
    }

    /** El mismo perfil con todo lo inválido vuelto a valores seguros. */
    fun sanitized(): GameTechnicalProfile = copy(
        fpsLimit = if (validFpsLimit(fpsLimit)) fpsLimit else FPS_LIMIT_SAFE,
        touchProfile = if (validTouchProfile(touchProfile)) touchProfile else TOUCH_AUTO,
        touchLayout = TouchLayout(touchLayout.adjustments
            .mapValues { it.value.sanitized() }.filterValues { !it.isDefault }),
        gamepad = gamepad.sanitized(),
        audio = audio.sanitized(),
        // Las guardadas no anidan: la copia guardada no lleva otra dentro.
        lastWorking = lastWorking?.copy(
            quality = null, experimental = null, lastWorking = null)?.sanitizedShallow(),
        quality = quality?.copy(
            quality = null, experimental = null, lastWorking = null)?.sanitizedShallow(),
        experimental = experimental?.copy(
            quality = null, experimental = null, lastWorking = null)?.sanitizedShallow(),
    )

    private fun sanitizedShallow(): GameTechnicalProfile = copy(
        fpsLimit = if (validFpsLimit(fpsLimit)) fpsLimit else FPS_LIMIT_SAFE,
        touchProfile = if (validTouchProfile(touchProfile)) touchProfile else TOUCH_AUTO,
        touchLayout = TouchLayout(touchLayout.adjustments.mapValues { it.value.sanitized() }
            .filterValues { !it.isDefault }),
        gamepad = gamepad.sanitized(),
        audio = audio.sanitized(),
    )
}

/**
 * El perfil en JSON (un juego, un objeto): lo que guarda el repositorio por
 * Title ID. Puro valor, sin Android.
 *
 * Un perfil viejo no trae las claves nuevas: cada una que falte lee su valor
 * seguro (el del recomendado), así que una migración incompleta nunca deja un
 * perfil roto. Un JSON que no se entiende entero devuelve el recomendado.
 */
object GameTechnicalProfileJson {

    fun encode(p: GameTechnicalProfile): JSONObject {
        val o = encodeSettings(p)
        p.lastWorking?.let { o.put("last", encodeSettings(it)) }
        p.quality?.let { o.put("q", encodeSettings(it)) }
        p.experimental?.let { o.put("exp", encodeSettings(it)) }
        return o
    }

    /** Los ajustes sin `lastWorking`: así se guarda también la copia interna. */
    fun encodeSettings(p: GameTechnicalProfile): JSONObject = JSONObject()
        .put("title", p.titleId)
        .put("ver", p.gameVersion)
        .put("preset", p.preset.name)
        .put("res", p.resolutionScale.name)
        .put("fps", p.fpsLimit)
        .put("present", p.presentationMode.name)
        .put("shader", p.shaderMode.name)
        .put("cache", p.shaderCache)
        .put("vk11", p.vulkan11Fallback)
        .put("adv", p.advancedFeatures)
        .put("touch", p.touchProfile)
        .put("tlayout", p.touchLayout.encode())
        .put("pad", p.gamepad.encode())
        .put("audio", p.audio.encode())
        .put("mod", p.modifiedAt)

    fun decode(o: JSONObject): GameTechnicalProfile = try {
        decodeSettings(o).copy(
            lastWorking = o.optJSONObject("last")?.let { runCatching { decodeSettings(it) }.getOrNull() },
            quality = o.optJSONObject("q")?.let { runCatching { decodeSettings(it) }.getOrNull() },
            experimental = o.optJSONObject("exp")?.let { runCatching { decodeSettings(it) }.getOrNull() },
        ).sanitized()
    } catch (_: Exception) {
        GameTechnicalProfile.recommended(o.optString("title", ""))
    }

    /** Decodifica un objeto sin `lastWorking` (el de fuera o el de dentro). */
    fun decodeSettings(o: JSONObject): GameTechnicalProfile = GameTechnicalProfile(
        titleId = o.optString("title", ""),
        gameVersion = o.optString("ver", ""),
        preset = o.optString("preset", "").let {
            runCatching { GameProfilePreset.valueOf(it) }.getOrDefault(GameProfilePreset.COMPATIBILITY)
        },
        resolutionScale = o.optString("res", "").let {
            runCatching { ResolutionScale.valueOf(it) }.getOrDefault(ResolutionScale.LOW)
        },
        fpsLimit = o.optInt("fps", GameTechnicalProfile.FPS_LIMIT_SAFE),
        presentationMode = o.optString("present", "").let {
            runCatching { PresentationMode.valueOf(it) }.getOrDefault(PresentationMode.FIT)
        },
        shaderMode = o.optString("shader", "").let {
            runCatching { ShaderMode.valueOf(it) }.getOrDefault(ShaderMode.ON_DEMAND)
        },
        shaderCache = o.optBoolean("cache", true),
        vulkan11Fallback = o.optBoolean("vk11", true),
        advancedFeatures = o.optBoolean("adv", false),
        touchProfile = o.optString("touch", GameTechnicalProfile.TOUCH_AUTO),
        touchLayout = TouchLayout.decode(o.optJSONObject("tlayout")),
        gamepad = GamepadSettings.decode(o.optJSONObject("pad")),
        audio = AudioSettings.decode(o.optJSONObject("audio")),
        modifiedAt = o.optLong("mod", 0L),
    )
}

/**
 * Los perfiles de todos los juegos, en memoria (clave: Title ID). Puro valor, sin
 * Android: el repositorio lo carga de las preferencias y lo vuelve a guardar.
 *
 * Un JSON entero que no se entiende se lee como vacío (ningún juego pierde su
 * perfil por un vecino roto: cada entrada se decodifica por su cuenta y la que
 * falla vuelve al recomendado de esa clave).
 */
class GameTechnicalProfileMap {

    private val profiles = HashMap<String, GameTechnicalProfile>()

    fun get(titleId: String): GameTechnicalProfile? = profiles[titleId]

    fun has(titleId: String): Boolean = profiles.containsKey(titleId)

    fun put(profile: GameTechnicalProfile) {
        if (profile.titleId.isEmpty()) return
        profiles[profile.titleId] = profile
    }

    fun keys(): Set<String> = profiles.keys.toSet()

    fun load(jsonString: String) {
        profiles.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        for (key in root.keys()) {
            val entry = runCatching { root.getJSONObject(key) }.getOrNull() ?: continue
            val decoded = runCatching { GameTechnicalProfileJson.decode(entry) }.getOrNull()
                ?: GameTechnicalProfile.recommended(key)
            profiles[key] = decoded.copy(titleId = key)
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        profiles.forEach { (key, profile) -> root.put(key, GameTechnicalProfileJson.encode(profile)) }
        return root.toString()
    }
}
