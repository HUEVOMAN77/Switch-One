package com.nx.android.domain

import org.json.JSONObject

/**
 * Los controles de UN juego (Fase 9 de "Fases 1 a 10"): su perfil táctil
 * propio (posición y tamaño por botón, sobre el tema base), su mando
 * Bluetooth (mapeo, sensibilidad, vibración y giroscopio) y el
 * importar/exportar de ese perfil en JSON.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM. Los códigos de
 * botón físico y los bits de fuente son los valores de
 * `android.view.KeyEvent` y `android.view.InputDevice` (constantes
 * copiadas como números, no importadas: este archivo no toca Android).
 *
 * Qué hace cada pieza en el teléfono (y qué NO hace todavía):
 * - El tema táctil (`touchProfile`, Fase 1) lo elige el porter al portar y
 *   el host lo lee en su primer fotograma. Esta fase solo resuelve cuál
 *   se usa ([TouchTheme.effectiveTheme]) y guarda la elección por juego.
 * - Los ajustes de posición y tamaño son desplazamientos y escala SOBRE el
 *   tema base: el arte de los botones lo dibuja el tema
 *   (`nxnative/dm/android/themes/`, ergo + uni2celes) y sus PNG se
 *   regeneran con `devtools/theme_render.py`. Sin regenerar los PNG el
 *   arte no cambia; los ajustes se guardan aquí para que el host los
 *   aplique sobre el tema.
 * - El mapeo del mando, la vibración y el giroscopio se guardan por juego
 *   en el perfil técnico. El host todavía no los lee: son el ajuste
 *   guardado que el host leerá cuando se conecte (como la caché de la
 *   Fase 1 del primer plan, que se guardaba antes de aplicarse). La
 *   pantalla lo dice en la ayuda de cada fila.
 * - La detección del mando conectado (`GamepadProbe`, en `data`) usa
 *   `InputManager`/`InputDevice` y no toca el perfil: conectar o
 *   desconectar un mando nunca pierde los ajustes guardados.
 */

/** Los botones táctiles que el editor puede mover y cambiar de tamaño. */
enum class TouchButton {
    LEFT_STICK, RIGHT_STICK, DPAD,
    A, B, X, Y,
    L, R, ZL, ZR, L3, R3,
    MINUS, PLUS, MENU,
}

/**
 * El ajuste de UN botón táctil sobre el tema base: desplazamiento en dp
 * (positivo = a la derecha / hacia abajo) y escala en tanto por ciento
 * (100 = el tamaño del tema). Los topes son los del editor: ni un botón
 * se sale de la pantalla ni se vuelve inusable.
 */
data class TouchButtonAdjust(
    val offsetXdp: Int = 0,
    val offsetYdp: Int = 0,
    val scalePercent: Int = 100,
) {

    companion object {
        /** El desplazamiento máximo en cualquier dirección (dp). */
        const val MAX_OFFSET_DP = 80

        /** La escala mínima y máxima (tanto por ciento). */
        const val MIN_SCALE_PERCENT = 50
        const val MAX_SCALE_PERCENT = 150

        /** El paso del editor al mover (dp) y al cambiar el tamaño (%). */
        const val OFFSET_STEP_DP = 4
        const val SCALE_STEP_PERCENT = 5
    }

    /** Sin tocar: en su sitio y a su tamaño. */
    val isDefault: Boolean get() = offsetXdp == 0 && offsetYdp == 0 && scalePercent == 100

    /** El mismo ajuste con todo dentro de sus topes. */
    fun sanitized(): TouchButtonAdjust = copy(
        offsetXdp = offsetXdp.coerceIn(-MAX_OFFSET_DP, MAX_OFFSET_DP),
        offsetYdp = offsetYdp.coerceIn(-MAX_OFFSET_DP, MAX_OFFSET_DP),
        scalePercent = scalePercent.coerceIn(MIN_SCALE_PERCENT, MAX_SCALE_PERCENT),
    )
}

/**
 * La posición y el tamaño de los botones táctiles de un juego: solo los
 * botones que el jugador tocó (los demás usan el tema tal cual). Un mapa
 * vacío es el tema sin tocar.
 */
data class TouchLayout(
    val adjustments: Map<TouchButton, TouchButtonAdjust> = emptyMap(),
) {

    /** El ajuste de un botón (el del tema cuando no se tocó). */
    fun adjust(button: TouchButton): TouchButtonAdjust =
        adjustments[button] ?: TouchButtonAdjust()

    /**
     * Este diseño con un botón ajustado (saneado; si vuelve a su valor por
     * defecto, se quita del mapa: no se guarda lo que es igual al tema).
     */
    fun withAdjust(button: TouchButton, adjust: TouchButtonAdjust): TouchLayout {
        val clean = adjust.sanitized()
        val next = adjustments.toMutableMap()
        if (clean.isDefault) next.remove(button) else next[button] = clean
        return copy(adjustments = next)
    }

    /** Este diseño con un botón vuelto al tema. */
    fun resetButton(button: TouchButton): TouchLayout =
        copy(adjustments = adjustments - button)

    /** El tema sin tocar (todos los botones en su sitio). */
    fun resetAll(): TouchLayout = TouchLayout()

    /** Solo los ajustes que no son el tema, para guardar. */
    fun encode(): JSONObject {
        val o = JSONObject()
        adjustments.forEach { (button, adjust) ->
            val clean = adjust.sanitized()
            if (!clean.isDefault) {
                o.put(button.name, JSONObject()
                    .put("x", clean.offsetXdp)
                    .put("y", clean.offsetYdp)
                    .put("s", clean.scalePercent))
            }
        }
        return o
    }

    companion object {
        /** Lee un diseño; lo que falte, sobre o no se entienda es el tema. */
        fun decode(o: JSONObject?): TouchLayout {
            if (o == null) return TouchLayout()
            val map = HashMap<TouchButton, TouchButtonAdjust>()
            for (key in o.keys()) {
                val button = runCatching { TouchButton.valueOf(key) }.getOrNull() ?: continue
                val entry = runCatching { o.getJSONObject(key) }.getOrNull() ?: continue
                val adjust = TouchButtonAdjust(
                    offsetXdp = entry.optInt("x", 0),
                    offsetYdp = entry.optInt("y", 0),
                    scalePercent = entry.optInt("s", 100),
                ).sanitized()
                if (!adjust.isDefault) map[button] = adjust
            }
            return TouchLayout(map)
        }
    }
}

/**
 * Qué tema táctil se usa de verdad (Fase 9): la elección guardada manda;
 * en automático, el juego que trae su propio paquete lo usa y los demás
 * usan ergo (la regla del porter: un juego sin fila en `themes.tsv` usa
 * ergo). Hoy el único juego con paquete propio que esta fase conoce es
 * UNDER NIGHT IN-BIRTH II Sys:Celes (uni2celes); un juego con su propio
 * paquete en `themes.tsv` (smbwonder y los demás) sigue usando su paquete
 * cuando la elección es automática: la fila de paquete de la Fase 1 es la
 * que manda al portar, esta función solo resuelve entre ergo y uni2celes.
 */
object TouchTheme {

    /** UNDER NIGHT IN-BIRTH II Sys:Celes, el juego del paquete uni2celes. */
    const val UNDER_NIGHT_TITLE_ID = "0100BD401D18A000"

    /**
     * El tema efectivo: la elección guardada cuando es un paquete válido,
     * uni2celes para UNDER NIGHT en automático, ergo para los demás en
     * automático. Una elección inválida es automática.
     */
    fun effectiveTheme(choice: String, titleId: String): String {
        if (choice != GameTechnicalProfile.TOUCH_AUTO &&
            GameTechnicalProfile.validTouchProfile(choice)) {
            return choice
        }
        if (titleId.uppercase() == UNDER_NIGHT_TITLE_ID) {
            return GameTechnicalProfile.TOUCH_UNI2CELES
        }
        return GameTechnicalProfile.TOUCH_ERGO
    }
}

/** Las acciones del juego a las que se puede asignar un botón físico. */
enum class GameAction {
    A, B, X, Y,
    L, R, ZL, ZR, L3, R3,
    MINUS, PLUS, MENU,
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
}

/**
 * Los botones físicos de un mando, con los valores de
 * `android.view.KeyEvent` (KEYCODE_DPAD_UP = 19, KEYCODE_BUTTON_A = 96,
 * y así). Las etiquetas son los nombres que traen los mandos, iguales en
 * los dos idiomas.
 */
object PhysicalButton {
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val BUTTON_A = 96
    const val BUTTON_B = 97
    const val BUTTON_C = 98
    const val BUTTON_X = 99
    const val BUTTON_Y = 100
    const val BUTTON_Z = 101
    const val BUTTON_L1 = 102
    const val BUTTON_R1 = 103
    const val BUTTON_L2 = 104
    const val BUTTON_R2 = 105
    const val BUTTON_THUMBL = 106
    const val BUTTON_THUMBR = 107
    const val BUTTON_START = 108
    const val BUTTON_SELECT = 109
    const val BUTTON_MODE = 110

    /** Todos los botones físicos que el editor ofrece, en orden. */
    val ALL = listOf(
        DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
        BUTTON_A, BUTTON_B, BUTTON_C, BUTTON_X, BUTTON_Y, BUTTON_Z,
        BUTTON_L1, BUTTON_R1, BUTTON_L2, BUTTON_R2,
        BUTTON_THUMBL, BUTTON_THUMBR,
        BUTTON_START, BUTTON_SELECT, BUTTON_MODE,
    )

    /** El nombre del botón físico, como lo trae el mando. */
    fun label(code: Int): String = when (code) {
        DPAD_UP -> "D-pad ↑"
        DPAD_DOWN -> "D-pad ↓"
        DPAD_LEFT -> "D-pad ←"
        DPAD_RIGHT -> "D-pad →"
        BUTTON_A -> "A"
        BUTTON_B -> "B"
        BUTTON_C -> "C"
        BUTTON_X -> "X"
        BUTTON_Y -> "Y"
        BUTTON_Z -> "Z"
        BUTTON_L1 -> "L1"
        BUTTON_R1 -> "R1"
        BUTTON_L2 -> "L2"
        BUTTON_R2 -> "R2"
        BUTTON_THUMBL -> "L3"
        BUTTON_THUMBR -> "R3"
        BUTTON_START -> "Start"
        BUTTON_SELECT -> "Select"
        BUTTON_MODE -> "Mode"
        else -> "?"
    }
}

/**
 * Qué botón físico es cada acción del juego (un botón físico, una sola
 * acción: dos acciones nunca comparten el mismo botón). El mapa por
 * defecto es el estándar de Android (A es A, L1 es L, Start es +, y así).
 */
data class GamepadMapping(
    val assignments: Map<Int, GameAction> = DEFAULT_MAP,
) {

    companion object {
        /** El mapeo estándar: cada botón físico es la acción de su nombre. */
        val DEFAULT_MAP: Map<Int, GameAction> = mapOf(
            PhysicalButton.BUTTON_A to GameAction.A,
            PhysicalButton.BUTTON_B to GameAction.B,
            PhysicalButton.BUTTON_X to GameAction.X,
            PhysicalButton.BUTTON_Y to GameAction.Y,
            PhysicalButton.BUTTON_L1 to GameAction.L,
            PhysicalButton.BUTTON_R1 to GameAction.R,
            PhysicalButton.BUTTON_L2 to GameAction.ZL,
            PhysicalButton.BUTTON_R2 to GameAction.ZR,
            PhysicalButton.BUTTON_THUMBL to GameAction.L3,
            PhysicalButton.BUTTON_THUMBR to GameAction.R3,
            PhysicalButton.BUTTON_START to GameAction.PLUS,
            PhysicalButton.BUTTON_SELECT to GameAction.MINUS,
            PhysicalButton.BUTTON_MODE to GameAction.MENU,
            PhysicalButton.DPAD_UP to GameAction.DPAD_UP,
            PhysicalButton.DPAD_DOWN to GameAction.DPAD_DOWN,
            PhysicalButton.DPAD_LEFT to GameAction.DPAD_LEFT,
            PhysicalButton.DPAD_RIGHT to GameAction.DPAD_RIGHT,
        )

        /** El botón físico estándar de una acción (el del mapeo por defecto). */
        fun defaultKeyFor(action: GameAction): Int =
            DEFAULT_MAP.entries.firstOrNull { it.value == action }?.key
                ?: PhysicalButton.BUTTON_A

        /** Lee un mapeo; lo que falte se completa con el estándar. */
        fun decode(o: JSONObject?): GamepadMapping {
            if (o == null) return GamepadMapping()
            val map = HashMap<Int, GameAction>()
            for (key in o.keys()) {
                val code = key.toIntOrNull() ?: continue
                if (code !in PhysicalButton.ALL) continue
                val action = runCatching { GameAction.valueOf(o.optString(key, "")) }.getOrNull()
                    ?: continue
                map[code] = action
            }
            return GamepadMapping(map).sanitized()
        }
    }

    /** La acción de un botón físico (null cuando no está asignado). */
    fun actionFor(keyCode: Int): GameAction? = assignments[keyCode]

    /** El botón físico de una acción (null cuando no está asignada). */
    fun keyCodeFor(action: GameAction): Int? =
        assignments.entries.firstOrNull { it.value == action }?.key

    /**
     * Este mapeo con un botón físico asignado a una acción, o null cuando
     * no se puede: un botón que no existe, o un botón que ya es otra
     * acción (la pantalla enseña cuál, para que el jugador lo libere
     * primero). Si la acción ya tenía otro botón, ese queda libre.
     */
    fun assign(keyCode: Int, action: GameAction): GamepadMapping? {
        if (keyCode !in PhysicalButton.ALL) return null
        val owner = assignments[keyCode]
        if (owner != null && owner != action) return null
        val next = assignments.toMutableMap()
        next.entries.removeAll { it.value == action }
        next[keyCode] = action
        return copy(assignments = next)
    }

    /** El mapeo estándar. */
    fun reset(): GamepadMapping = GamepadMapping()

    /**
     * El mismo mapeo con todo válido: solo botones que existen, una sola
     * acción por botón, y cada acción sin botón se completa con el
     * estándar (una acción sin botón no se podría pulsar). Si el botón
     * estándar de una acción ya lo tiene otra (un archivo importado a
     * medias), esa acción queda sin asignar — la pantalla lo enseña con
     * su valor por defecto — en vez de robarle el botón a la otra.
     */
    fun sanitized(): GamepadMapping {
        val kept = LinkedHashMap<Int, GameAction>()
        val seenActions = HashSet<GameAction>()
        // En el orden de los botones físicos: el primero que pide una
        // acción se la queda; los demás que la pidan se descartan.
        PhysicalButton.ALL.forEach { code ->
            val action = assignments[code] ?: return@forEach
            if (action !in seenActions) {
                seenActions += action
                kept[code] = action
            }
        }
        DEFAULT_MAP.forEach { (code, action) ->
            if (action !in seenActions && code !in kept) {
                kept[code] = action
                seenActions += action
            }
        }
        return copy(assignments = kept)
    }

    /** El mapeo en JSON: el código del botón físico es la clave. */
    fun encode(): JSONObject {
        val o = JSONObject()
        assignments.forEach { (code, action) -> o.put(code.toString(), action.name) }
        return o
    }
}

/** La intensidad de la vibración del mando (apagado o tres niveles). */
enum class VibrationLevel { OFF, LOW, MEDIUM, HIGH }

/**
 * Los ajustes del mando de un juego: su mapeo, la sensibilidad de las
 * palancas (zona muerta y escala) y la vibración, más el giroscopio del
 * teléfono cuando lo hay. Guardados por juego en el perfil técnico.
 */
data class GamepadSettings(
    val mapping: GamepadMapping = GamepadMapping(),
    val deadZonePercent: Int = DEFAULT_DEAD_ZONE_PERCENT,
    val stickScalePercent: Int = 100,
    val vibration: VibrationLevel = VibrationLevel.MEDIUM,
    val gyroEnabled: Boolean = false,
    val gyroSensitivityPercent: Int = 100,
) {

    companion object {
        /** La zona muerta por defecto (tanto por ciento del recorrido). */
        const val DEFAULT_DEAD_ZONE_PERCENT = 10

        /** La zona muerta va de 0 a 50 (más de la mitad no deja jugar). */
        const val MAX_DEAD_ZONE_PERCENT = 50

        /** La escala de las palancas y del giroscopio: de 50 a 150 %. */
        const val MIN_SENSITIVITY_PERCENT = 50
        const val MAX_SENSITIVITY_PERCENT = 150

        /** Lee los ajustes; lo que falte o no se entienda es el valor seguro. */
        fun decode(o: JSONObject?): GamepadSettings {
            if (o == null) return GamepadSettings()
            return GamepadSettings(
                mapping = GamepadMapping.decode(o.optJSONObject("map")),
                deadZonePercent = o.optInt("dead", DEFAULT_DEAD_ZONE_PERCENT),
                stickScalePercent = o.optInt("scale", 100),
                vibration = o.optString("vib", "").let {
                    runCatching { VibrationLevel.valueOf(it) }.getOrDefault(VibrationLevel.MEDIUM)
                },
                gyroEnabled = o.optBoolean("gyro", false),
                gyroSensitivityPercent = o.optInt("gyroSens", 100),
            ).sanitized()
        }
    }

    /** Los mismos ajustes con todo dentro de sus topes. */
    fun sanitized(): GamepadSettings = copy(
        mapping = mapping.sanitized(),
        deadZonePercent = deadZonePercent.coerceIn(0, MAX_DEAD_ZONE_PERCENT),
        stickScalePercent = stickScalePercent.coerceIn(
            MIN_SENSITIVITY_PERCENT, MAX_SENSITIVITY_PERCENT),
        gyroSensitivityPercent = gyroSensitivityPercent.coerceIn(
            MIN_SENSITIVITY_PERCENT, MAX_SENSITIVITY_PERCENT),
    )

    /** Los ajustes en JSON. */
    fun encode(): JSONObject = JSONObject()
        .put("map", mapping.encode())
        .put("dead", deadZonePercent)
        .put("scale", stickScalePercent)
        .put("vib", vibration.name)
        .put("gyro", gyroEnabled)
        .put("gyroSens", gyroSensitivityPercent)
}

/** Qué pasó al importar un perfil de controles. */
enum class ControlImportStatus {
    /** Se aplicó tal cual (mismo juego, misma versión). */
    APPLIED,
    /** Se aplicó, pero el archivo es de otra versión del juego. */
    APPLIED_VERSION_WARNING,
    /** No se aplicó: el archivo es de otro juego. */
    WRONG_TITLE,
    /** No se aplicó: el archivo no se entiende. */
    INVALID,
}

/** El resultado de importar: el estado y, cuando se aplica, los ajustes. */
data class ControlImportResult(
    val status: ControlImportStatus,
    val touchLayout: TouchLayout = TouchLayout(),
    val gamepad: GamepadSettings = GamepadSettings(),
    val touchTheme: String = GameTechnicalProfile.TOUCH_AUTO,
)

/**
 * El perfil de controles en JSON (un juego, un objeto): lo que se exporta
 * a `<paquete>/controls/<Title ID>-controls.json` y se comparte, y lo que
 * se importa desde un archivo. Lleva el Title ID, la versión del juego y
 * el tema, para no aplicar a ciegas el perfil de otro juego.
 */
object ControlProfileJson {

    /** La carpeta de perfiles de controles dentro del paquete del juego. */
    const val CONTROLS_DIR = "controls"

    /** Un archivo de importación mayor que esto no se lee (no es un perfil). */
    const val MAX_IMPORT_BYTES = 65536

    /** `<Title ID>-controls.json` (Title ID en mayúsculas, solo letras y números). */
    fun fileName(titleId: String): String {
        val clean = titleId.uppercase().filter { it.isLetterOrDigit() }.ifEmpty { "juego" }
        return "$clean-controls.json"
    }

    /** El perfil de controles de un perfil técnico, en JSON. */
    fun encode(profile: GameTechnicalProfile): JSONObject = JSONObject()
        .put("title", profile.titleId)
        .put("ver", profile.gameVersion)
        .put("theme", profile.touchProfile)
        .put("layout", profile.touchLayout.encode())
        .put("pad", profile.gamepad.encode())

    /**
     * Lee un perfil importado y lo verifica contra el juego abierto: el
     * Title ID tiene que ser el mismo (si no, no se aplica nada) y la
     * versión, cuando las dos se saben y no coinciden, se aplica con aviso.
     * Un archivo que no se entiende no se aplica.
     */
    fun decode(
        text: String,
        expectedTitleId: String,
        expectedVersion: String,
    ): ControlImportResult {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return ControlImportResult(ControlImportStatus.INVALID)
        val titleId = root.optString("title", "")
        if (titleId.isBlank()) return ControlImportResult(ControlImportStatus.INVALID)
        if (titleId.uppercase() != expectedTitleId.uppercase()) {
            return ControlImportResult(ControlImportStatus.WRONG_TITLE)
        }
        val version = root.optString("ver", "")
        val versionWarning = version.isNotBlank() && expectedVersion.isNotBlank() &&
            version != expectedVersion
        val theme = root.optString("theme", GameTechnicalProfile.TOUCH_AUTO).let {
            if (GameTechnicalProfile.validTouchProfile(it)) it else GameTechnicalProfile.TOUCH_AUTO
        }
        return ControlImportResult(
            status = if (versionWarning) ControlImportStatus.APPLIED_VERSION_WARNING
            else ControlImportStatus.APPLIED,
            touchLayout = TouchLayout.decode(root.optJSONObject("layout")),
            gamepad = GamepadSettings.decode(root.optJSONObject("pad")),
            touchTheme = theme,
        )
    }
}

/**
 * Si una fuente de entrada es un mando: los bits de
 * `android.view.InputDevice` (SOURCE_GAMEPAD = 1024, SOURCE_JOYSTICK =
 * 16777216). Un teclado (SOURCE_KEYBOARD = 257) no es un mando.
 */
object GamepadSources {
    const val SOURCE_GAMEPAD = 1024
    const val SOURCE_JOYSTICK = 16777216
    const val SOURCE_KEYBOARD = 257

    /** La fuente trae botones de mando o palanca de mando. */
    fun isGamepadSources(sources: Int): Boolean =
        (sources and SOURCE_GAMEPAD) != 0 || (sources and SOURCE_JOYSTICK) != 0
}
