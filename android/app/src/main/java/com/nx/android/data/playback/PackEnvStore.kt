package com.nx.android.data.playback

import com.nx.android.domain.playback.EnvSwitchChoice
import java.io.File

/**
 * A data pack's run options: the game's language, the Vulkan driver, the run switches and the external display,
 * as env.txt rows (most are read by the host at its start; NX2A_EXTERNAL_DISPLAY is the app's own, read when the
 * game starts). The options come from the pack's lists (languages.txt, drivers.txt); writing
 * replaces only the rows it owns, everything else (the profile's rows, the comments) stays. Free of Android, so
 * the tests run on the JVM.
 */
internal object PackEnvStore {

    /** The pack's languages (languages.txt rows of `code<TAB>name`), code first */
    fun languages(pack: File): List<Pair<String, String>> =
        text(File(pack, "languages.txt")).mapNotNull { l ->
            // M9: una línea sin tabulador hacía reventar la desestructuración
            // (IndexOutOfBoundsException) al abrir el detalle del juego. Una fila
            // es `código<TAB>nombre`: sin tabulador no es una fila y se salta.
            val parts = l.split('\t', limit = 2)
            if (parts.size < 2) return@mapNotNull null
            val code = parts[0].trim()
            if (code.isEmpty()) return@mapNotNull null
            code to parts[1].trim().ifEmpty { code }
        }

    /** The pack's Vulkan drivers (drivers.txt names, kept when the pack really carries the file) */
    fun drivers(pack: File): List<String> {
        val dir = File(pack, "drivers")
        return text(File(pack, "drivers.txt")).map { it.trim() }.filter { it.isNotEmpty() && File(dir, it).isFile }
    }

    /**
     * The driver's field: the device's own driver, the drivers the app has installed, the ones the pack carries.
     * Every choice is a value (what goes into env.txt) and a name (what the player reads): the installed drivers
     * live in the app's own folder and are named by their path, the pack's by their file name. The device's own
     * driver has no name here - the app names it in its own words, in the language the player reads.
     * Free of Android, so the tests run on the JVM.
     */
    fun driverChoices(pack: File, installed: List<Pair<String, String>>): List<Pair<String, String?>> =
        listOf("" to null) + installed + drivers(pack).map { it to it }

    /**
     * The rows' current values (DM_LANG, DM_VK_DRIVER), null when the row is absent.
     *
     * The driver's row has three states: absent (null) — the player never picked a driver, an empty value ("") —
     * the player picked the device's own driver, and a value — the player picked that driver. The host reads an
     * empty value as no driver at all (the device's own one), so the difference between absent and empty is the
     * app's own: absent is where the default goes, empty is a choice the app keeps.
     */
    fun current(pack: File): Pair<String?, String?> {
        var lang: String? = null; var drv: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == "DM_LANG") lang = v else if (k == "DM_VK_DRIVER") drv = v
        }
        return lang to drv
    }

    /**
     * A three-state switch row: no row means "follow the profile", `1` is on, `0` is off. Any other value
     * reads as "follow" so the panel never invents a choice the host would not understand.
     */
    private fun switch(pack: File, key: String): EnvSwitchChoice {
        // Gana la última fila, como en la lectura secuencial del host y en
        // current(): con filas duplicadas, la primera es la pisada.
        var found: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == key) found = v
        }
        return when (found?.trim()) {
            "1" -> EnvSwitchChoice.ON
            "0" -> EnvSwitchChoice.OFF
            else -> EnvSwitchChoice.FOLLOW
        }
    }

    fun mtReplay(pack: File): EnvSwitchChoice = switch(pack, "DM_VK_MT_REPLAY")
    fun menuButton(pack: File): EnvSwitchChoice = switch(pack, "DM_MENU_BUTTON")
    fun movieFast(pack: File): EnvSwitchChoice = switch(pack, "DM_MOVIE_FAST")

    /**
     * The external display (NX2A_EXTERNAL_DISPLAY): the row absent = off, `1` = on. Two states are enough —
     * there is no profile value to follow (the porter never writes the row, so following it would be off
     * anyway); the app reads the row itself when the game starts (which window the game draws to is the
     * app's decision). The key stays out of the DM_ namespace on purpose: the core's settings registry
     * (dm_settings.c) wants a settings.tsv row for every DM_ name and warns [RED] otherwise, and nothing
     * in the core reads this app-owned row; NX2A_ is the app's own namespace.
     */
    /**
     * The auto-driver request (Sistema Dual Fase 1): NX2A_DRIVER_AUTO in env.txt,
     * written by the porter when porter/driver_rules.tsv has a rule for this game
     * ("turnip" today). The app's own namespace, like NX2A_EXTERNAL_DISPLAY: the
     * core reads nothing of it, GameActivity acts on it at launch, and a manual
     * DM_VK_DRIVER row always wins over it. Absent = no rule.
     */
    fun driverAuto(pack: File): String? {
        var found: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == "NX2A_DRIVER_AUTO") found = v.trim()
        }
        return found
    }

    /**
     * La fila DM_VK_DRIVER la escribió la app al aplicar el driver
     * universal de Configuración (NX2A_DRIVER_GLOBAL=1, namespace de la
     * app como NX2A_DRIVER_AUTO): no es elección por juego, así que si el
     * universal cambia o se quita, la fila se reemplaza o se retira en el
     * próximo arranque. Cualquier escritura manual o automática la quita.
     */
    fun driverGlobalApplied(pack: File): Boolean {
        var found: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == "NX2A_DRIVER_GLOBAL") found = v.trim()
        }
        return found == "1"
    }

    /** Escribe el driver universal en este paquete, con su marcador. */
    fun setGlobalDriver(pack: File, driver: String) =
        set(pack, current(pack).first, driver, mtReplay(pack), menuButton(pack),
            movieFast(pack), externalDisplay(pack), globalMarker = true)

    /**
     * La fila DM_VK_DRIVER la escribió la app al aplicar el driver
     * automático (NX2A_DRIVER_AUTO_APPLIED=1, mismo namespace de la app):
     * no es elección del jugador, así que el próximo arranque vuelve a
     * decidir (AutoDriver) y la pantalla lo muestra como automático, no
     * como manual. Sin este marcador, la fila del automático se leía como
     * manual para siempre y un driver que cerraba el juego quedaba fijo.
     * Cualquier escritura manual o universal la quita.
     */
    fun driverAutoApplied(pack: File): Boolean {
        var found: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == "NX2A_DRIVER_AUTO_APPLIED") found = v.trim()
        }
        return found == "1"
    }

    /** Escribe el driver automático en este paquete, con su marcador. */
    fun setAutoDriver(pack: File, driver: String) =
        set(pack, current(pack).first, driver, mtReplay(pack), menuButton(pack),
            movieFast(pack), externalDisplay(pack), autoMarker = true)

    fun externalDisplay(pack: File): Boolean {
        var found: String? = null
        for (l in lines(pack)) {
            val (k, v) = splitRow(l)
            if (k == "NX2A_EXTERNAL_DISPLAY") found = v.trim()
        }
        return found == "1"
    }

    /**
     * The default driver: writes [driver] into the pack's row when the row is not there at all (the player never
     * picked one). An empty row — the player picked the device's own driver — is left alone: the default never
     * takes that choice back.
     */
    fun ensureDriverDefault(pack: File, driver: String) {
        val (lang, drv) = current(pack)
        if (drv != null) return
        set(pack, lang, driver)
    }

    /** Sets the language and driver rows, leaving the switch rows as they were. */
    fun set(pack: File, lang: String?, driver: String?) =
        set(pack, lang, driver, mtReplay(pack), menuButton(pack), movieFast(pack), externalDisplay(pack))

    /** Sets all rows; a caller that only changes one switch keeps the current values of the others. */
    fun set(pack: File, lang: String?, driver: String?, replay: EnvSwitchChoice) =
        set(pack, lang, driver, replay, menuButton(pack), movieFast(pack), externalDisplay(pack))

    /** The three switches without the external display: the panel's older callers (tests, defaults). */
    fun set(pack: File, lang: String?, driver: String?, replay: EnvSwitchChoice,
            menuButton: EnvSwitchChoice, movieFast: EnvSwitchChoice) =
        set(pack, lang, driver, replay, menuButton, movieFast, externalDisplay(pack))

    /**
     * Sets the rows (null removes one, an empty driver writes an empty row); the file's other lines keep their
     * places. A switch row is dropped when it follows the profile, and appended as `1`/`0` for an explicit choice
     * so it overrides an earlier profile row in the host's sequential env parsing. The external display is a plain
     * boolean: on writes `1`, off drops the row (the row's absence is off — nothing else writes it).
     */
    fun set(pack: File, lang: String?, driver: String?, replay: EnvSwitchChoice,
            menuButton: EnvSwitchChoice, movieFast: EnvSwitchChoice, external: Boolean,
            globalMarker: Boolean = false, autoMarker: Boolean = false) {
        val owned = setOf("DM_LANG", "DM_VK_DRIVER", "DM_VK_MT_REPLAY", "DM_MENU_BUTTON", "DM_MOVIE_FAST", "NX2A_EXTERNAL_DISPLAY", "NX2A_DRIVER_GLOBAL", "NX2A_DRIVER_AUTO_APPLIED")
        val rest = lines(pack).filter { l -> splitRow(l).first !in owned }.toMutableList()
        lang?.let { rest.add("DM_LANG=$it") }
        driver?.let { rest.add("DM_VK_DRIVER=$it") }
        for ((key, value) in listOf(
            "DM_VK_MT_REPLAY" to replay, "DM_MENU_BUTTON" to menuButton, "DM_MOVIE_FAST" to movieFast,
        )) {
            when (value) {
                EnvSwitchChoice.ON -> rest.add("$key=1")
                EnvSwitchChoice.OFF -> rest.add("$key=0")
                EnvSwitchChoice.FOLLOW -> Unit
            }
        }
        if (external) rest.add("NX2A_EXTERNAL_DISPLAY=1")
        if (globalMarker) rest.add("NX2A_DRIVER_GLOBAL=1")
        if (autoMarker) rest.add("NX2A_DRIVER_AUTO_APPLIED=1")
        val env = File(pack, "env.txt")
        val tmp = File(pack, "env.txt.new")
        tmp.writeText((rest + "").joinToString("\n"), Charsets.UTF_8)   // trailing newline, as the porter wrote it
        if (!tmp.renameTo(env)) {
            env.writeText((rest + "").joinToString("\n"), Charsets.UTF_8)   // a replace-in-place refusal: write directly
            tmp.delete()
        }
    }

    private fun lines(pack: File): List<String> =   // env.txt: the rows and the porter's comments, both (set() only rewrites its own rows)
        try { File(pack, "env.txt").readText(Charsets.UTF_8).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() } }
        catch (e: Exception) { emptyList() }

    private fun text(f: File): List<String> =
        try { f.readText(Charsets.UTF_8).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() && !it.startsWith("#") } }
        catch (e: Exception) { emptyList() }

    private fun splitRow(l: String): Pair<String, String> {
        val i = l.indexOf('=')
        return if (i <= 0) "" to "" else l.substring(0, i) to l.substring(i + 1)
    }
}
