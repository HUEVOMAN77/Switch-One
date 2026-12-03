package com.nx.android.data

import com.nx.android.domain.PacingChoice
import java.io.File
import kotlin.math.roundToInt

/**
 * La escala de render y la súper resolución de UN juego, en su paquete
 * (Ítem 4 de rendimiento). Escribe solo las filas que el host lee de verdad
 * y solo las que este objeto posee:
 *
 * - env.txt `DM_DYN_SCALE=` (el número de [PacingChoice.dynScaleValue]:
 *   `0.75`, `0.85`, `0` para 100%). En auto no se toca: manda el nivel con
 *   nombre que el aplicador del perfil escribió antes. Si la fila ya existe
 *   (la escribió el aplicador, o un % explícito anterior), se quita y se
 *   vuelve a poner al final: en la lectura secuencial del host la última
 *   fila manda, y así nunca quedan dos `DM_DYN_SCALE=` (el lector del
 *   aplicador lee la primera y mentiría sobre la que está en vigor).
 * - settings.txt `sr=` (la súper resolución SGSR del menú de pausa, el
 *   mismo renglón que el menú escribe: 1 prendida, 0 apagada). En auto no se
 *   toca: manda el menú del juego.
 * - settings.txt `sharpness=` (0..100, solo cuando SGSR está prendida: con
 *   SGSR apagada no se toca, para no ensuciar el archivo con un valor que el
 *   host no va a leer).
 *
 * El límite de FPS NO se escribe aquí: es del perfil técnico
 * (`fps_target=` / `fps_pin=`, el aplicador). La presentación tampoco: el
 * host siempre presenta con FIFO y no hay fila para cambiarla.
 *
 * Sin Android (solo `java.io.File`): las pruebas corren en la JVM, con
 * paquetes de mentira en directorios temporales. [apply] nunca lanza: si el
 * paquete no está o no se puede escribir, devuelve false y la elección
 * guardada queda como registro (el próximo arranque lo reintenta).
 */
object PacingScaleSettings {

    /** Las filas de env.txt que este objeto posee (las demás no se tocan). */
    private val ENV_KEYS = setOf("DM_DYN_SCALE")

    /** Escribe la elección en el paquete. false = no se pudo (nunca lanza). */
    fun apply(pack: File, choice: PacingChoice): Boolean {
        if (!pack.isDirectory) return false
        return runCatching {
            val safe = choice.sanitized()
            safe.dynScaleValue()?.let { writeEnvRow(pack, "DM_DYN_SCALE", it) }
            when (safe.superResolution) {
                true -> {
                    writeSettingsRow(pack, "sr", 1)
                    safe.sharpness?.let { writeSettingsRow(pack, "sharpness", it) }
                }
                false -> writeSettingsRow(pack, "sr", 0)
                null -> { /* seguir el menú: no se toca nada */ }
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Lo que el paquete tiene ahora: el % numérico (`0.75` = 75, `0` =
     * 100%), o null en la escala cuando manda un nivel con nombre
     * (`low`/`medium`/`high`) o no hay fila: eso es del perfil, no un
     * número, y no se siembra como elección explícita.
     */
    fun read(pack: File): PacingChoice {
        val scale = when (val v = envValue(pack, "DM_DYN_SCALE")?.trim()) {
            null -> null
            "0" -> 100
            "low", "medium", "high" -> null
            else -> v.toDoubleOrNull()?.let { (it * 100).roundToInt() }
                ?.takeIf { it in PacingChoice.MIN_SCALE_PERCENT..100 }
        }
        val sr = when (settingsValue(pack, "sr")?.trim()) {
            "1" -> true
            "0" -> false
            else -> null
        }
        val sharp = settingsValue(pack, "sharpness")?.trim()?.toIntOrNull()
            ?.takeIf { it in 0..100 }
        return PacingChoice(scale, sr, sharp)
    }

    /** Una fila de env.txt (se quita la vieja y se pone al final: manda la última). */
    private fun writeEnvRow(pack: File, key: String, value: String) {
        val rest = envLines(pack).filter { splitRow(it).first != key }.toMutableList()
        rest.add("$key=$value")
        writeAtomically(File(pack, "env.txt"), rest)
    }

    /** Una fila de settings.txt (0 también se escribe: el valor explícito manda). */
    private fun writeSettingsRow(pack: File, key: String, value: Int) {
        val rest = settingsLines(pack).filter { splitRow(it).first != key }.toMutableList()
        rest.add("$key=$value")
        writeAtomically(File(pack, "settings.txt"), rest)
    }

    /** Temporal + renombre, como PackEnvStore y SettingsTxt: o todo o nada. */
    private fun writeAtomically(target: File, rows: List<String>) {
        val tmp = File(target.parentFile, "${target.name}.new")
        tmp.writeText((rows + "").joinToString("\n"), Charsets.UTF_8)   // trailing newline, as the host writes it
        if (!tmp.renameTo(target)) {
            target.writeText((rows + "").joinToString("\n"), Charsets.UTF_8)   // a replace-in-place refusal: write directly
            tmp.delete()
        }
    }

    /** El valor de una clave de settings.txt; sin esa fila = null. */
    private fun settingsValue(pack: File, key: String): String? {
        for (l in settingsLines(pack)) {
            val (k, v) = splitRow(l)
            if (k == key) return v.trim()
        }
        return null
    }

    /** El valor de una clave de env.txt; sin esa fila = null. */
    private fun envValue(pack: File, key: String): String? {
        for (l in envLines(pack)) {
            val (k, v) = splitRow(l)
            if (k == key) return v.trim()
        }
        return null
    }

    private fun settingsLines(pack: File): List<String> = lines(File(pack, "settings.txt"))

    private fun envLines(pack: File): List<String> = lines(File(pack, "env.txt"))

    private fun lines(f: File): List<String> =
        try { f.readText(Charsets.UTF_8).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() } }
        catch (e: Exception) { emptyList() }

    private fun splitRow(l: String): Pair<String, String> {
        val i = l.indexOf('=')
        return if (i <= 0) "" to "" else l.substring(0, i) to l.substring(i + 1)
    }
}
