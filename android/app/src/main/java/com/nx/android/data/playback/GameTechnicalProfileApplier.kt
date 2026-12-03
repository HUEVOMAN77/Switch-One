package com.nx.android.data.playback

import com.nx.android.data.FpsPinSettings
import com.nx.android.data.FpsTargetSettings
import com.nx.android.domain.AudioSettings
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.PresentationMode
import com.nx.android.domain.ResolutionScale
import java.io.File

/**
 * Aplica el perfil técnico de un juego a su paquete (Fase 1): escribe solo las
 * filas que el host lee de verdad, y solo las que este objeto posee.
 *
 * - settings.txt (lo que el host lee al arrancar; FpsTargetSettings/FpsPinSettings
 *   ya escribían dos de estas filas): `fps_target=` (el límite), `fps_pin=` (el
 *   pin del gobernador, que sigue al mismo valor) y `stretch=` (la presentación:
 *   0 = ajustada a la proporción, 1 = llena la pantalla estirando, según
 *   `DM_VK_STRETCH` en `nxnative/dm/settings.tsv`).
 * - env.txt (filas de anulación, añadidas después de las del perfil, como hace
 *   [PackEnvStore]: en la lectura secuencial del host la última fila manda):
 *   `DM_DYN_SCALE=` (la resolución dinámica), `DM_VK_COMPUTE_WARM_MAX=` (los
 *   sombreadores), `DM_GPU_TURBO=auto` (las funciones avanzadas),
 *   `DM_AUDREN_CATCHUP_FRAMES=` (los fotogramas de recuperación del
 *   renderizador, Fase 10) y `DM_MOVIE_AUDIO_SLOTS=` (los búferes de audio
 *   de los vídeos, Fase 10). Quitar una fila es volver a seguir el perfil
 *   del juego: un ajuste de audio en null no escribe su fila (y si el
 *   paquete ya trae una —el perfil del juego la puso al portar— se quita
 *   al aplicar; el detalle siembra el valor del paquete en el perfil nuevo
 *   para que no se pierda, igual que hace con la resolución dinámica).
 *
 * Lo que NO se escribe aquí (guardado en el perfil, pendiente de Fase 2):
 * - La caché de sombreadores: su interruptor (`DM_VK_NOPCACHE`) es solo de
 *   depuración; `settings.tsv` dice que hay que ascenderlo a perfil primero.
 * - El perfil táctil: el porter mete el paquete de controles al portar; cambiarlo
 *   vale en el próximo port, no escribiendo en el paquete.
 * - El fallback Vulkan 1.1: no es una fila del host; solo añade la nota en el
 *   detalle del juego cuando el chequeo dice que no corre.
 * - El volumen por juego (Fase 10): el host no tiene ninguna fila de
 *   volumen; el ajuste queda guardado en el perfil para cuando lo lea.
 *
 * Sin Android (solo `java.io.File`): las pruebas corren en la JVM, con paquetes
 * de mentira en directorios temporales. [apply] nunca lanza: si el paquete no
 * está o no se puede escribir, devuelve false y el perfil guardado queda como
 * registro (el próximo guardado lo reintenta).
 */
object GameTechnicalProfileApplier {

    /** Las filas de env.txt que este objeto posee (las demás no se tocan). */
    private val ENV_KEYS = setOf("DM_DYN_SCALE", "DM_VK_COMPUTE_WARM_MAX", "DM_GPU_TURBO",
        AudioSettings.CATCHUP_ENV_KEY, AudioSettings.MOVIE_SLOTS_ENV_KEY)

    /** El pin del gobernador para un límite: el mismo valor (0 = sin pin). */
    fun fpsPinFor(fpsLimit: Int): Int = when (fpsLimit) {
        30 -> 30
        60 -> 60
        else -> 0
    }

    /** La presentación que el paquete tiene ahora (sin fila = ajustada, el defecto). */
    fun readStretch(pack: File): Boolean = settingsValue(pack, "stretch")?.toIntOrNull() == 1

    /**
     * El límite de FPS que el paquete tiene ahora, o null cuando ni settings.txt
     * (`fps_target=`) ni env.txt (`DM_FPS_TARGET`) dicen nada: entonces manda el
     * perfil del juego y no hay nada que sembrar.
     */
    fun readFpsLimit(pack: File): Int? {
        if (settingsValue(pack, "fps_target") == null && envValue(pack, "DM_FPS_TARGET") == null) return null
        return FpsTargetSettings.read(pack)
    }

    /**
     * La resolución dinámica que el paquete tiene ahora, o null cuando env.txt no
     * trae `DM_DYN_SCALE`: entonces manda el perfil del juego.
     */
    fun readDynScale(pack: File): ResolutionScale? = when (envValue(pack, "DM_DYN_SCALE")?.trim()) {
        "0" -> ResolutionScale.OFF
        "low" -> ResolutionScale.LOW
        "medium" -> ResolutionScale.MEDIUM
        "high" -> ResolutionScale.HIGH
        // Un número es la escala mínima (0.5..0.95): sin nivel con nombre, no se siembra.
        null -> null
        else -> null
    }

    /**
     * Los fotogramas de recuperación del renderizador que el paquete tiene
     * ahora (`DM_AUDREN_CATCHUP_FRAMES`), o null cuando env.txt no trae la
     * fila o trae un valor fuera de tope: entonces manda el valor del host.
     * (Fase 10: para sembrar el perfil nuevo con lo que el paquete ya hace.)
     */
    fun readAudrenCatchupFrames(pack: File): Int? =
        envValue(pack, AudioSettings.CATCHUP_ENV_KEY)?.trim()?.toIntOrNull()
            ?.takeIf { AudioSettings.validCatchupFrames(it) }

    /**
     * Los búferes de audio de los vídeos que el paquete tiene ahora
     * (`DM_MOVIE_AUDIO_SLOTS`), o null cuando env.txt no trae la fila o trae
     * un valor fuera de tope: entonces manda el máximo del decodificador.
     * (Fase 10: para sembrar el perfil nuevo con lo que el paquete ya hace.)
     */
    fun readMovieAudioSlots(pack: File): Int? =
        envValue(pack, AudioSettings.MOVIE_SLOTS_ENV_KEY)?.trim()?.toIntOrNull()
            ?.takeIf { AudioSettings.validMovieAudioSlots(it) }

    /** Escribe el perfil en el paquete. false = no se pudo (nunca lanza). */
    fun apply(pack: File, profile: GameTechnicalProfile): Boolean {
        if (!pack.isDirectory) return false
        return runCatching {
            FpsTargetSettings.write(pack, profile.fpsLimit)
            FpsPinSettings.write(pack, fpsPinFor(profile.fpsLimit))
            writeSettingsRow(pack, "stretch", if (profile.presentationMode == PresentationMode.FILL) 1 else 0)
            writeEnvRows(pack, profile)
            true
        }.getOrDefault(false)
    }

    /**
     * Las filas de env.txt del perfil: cada una se escribe o se quita (quitarla es
     * volver a seguir el perfil del juego). Las demás filas del archivo —las del
     * perfil, los comentarios— quedan en su sitio.
     */
    private fun writeEnvRows(pack: File, profile: GameTechnicalProfile) {
        val rest = envLines(pack).filter { splitRow(it).first !in ENV_KEYS }.toMutableList()
        rest.add("DM_DYN_SCALE=${profile.resolutionScale.dynScaleValue}")
        profile.shaderMode.warmMaxValue?.let { rest.add("DM_VK_COMPUTE_WARM_MAX=$it") }
        if (profile.advancedFeatures) rest.add("DM_GPU_TURBO=auto")
        // Fase 10: los ajustes de audio del renderizador (null = sin fila:
        // el valor del host; se leen al arrancar, así que valen en el
        // próximo arranque). El volumen no se escribe: el host no tiene
        // ninguna fila de volumen por juego.
        profile.audio.audrenCatchupFrames?.let {
            rest.add("${AudioSettings.CATCHUP_ENV_KEY}=$it")
        }
        profile.audio.movieAudioSlots?.let {
            rest.add("${AudioSettings.MOVIE_SLOTS_ENV_KEY}=$it")
        }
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
