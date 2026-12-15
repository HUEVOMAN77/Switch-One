package com.nx.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/**
 * The tool's saved settings: every key in one place, and the path the whole UI reads (the keys file) as
 * observable state — a write goes to disk at once, a read is a Compose read. The key names and their meanings
 * are the old app's, unchanged: an update keeps its settings.
 */
@Singleton
class PrefsStore @Inject constructor(@ApplicationContext ctx: Context) {

    companion object {
        // the prefs file's name (the app's own settings, one file)
        const val NAME = "nx2a"
        // the old app's key, unchanged
        const val KEYS = "keys"
        // the imported firmware package (a zip): its file name; the unpacked copy is in the app's own folder
        const val FIRMWARE = "firmware"
        // the old app's global port options: a game without its own config keeps them as the defaults
        const val LEGACY_TOUCH = "touch"
        const val LEGACY_FPS60 = "fps60"
        const val LEGACY_EXPERIMENTAL = "experimental"
        // the app's own language: "" follows the phone, "zh" and "en" are the player's own choice
        const val LANG = "lang"
        // the library's memory
        const val LIB_CONFIGS = "lib.configs"
        // the last folder a game file was picked from (the file picker starts
        // there instead of /storage every time; one folder, the latest)
        const val LAST_GAME_FOLDER = "lib.last_game_folder"
        // the last game files picked, most recent first (a JSON array of paths,
        // at most 5; the picker page shows them so the player taps the game)
        const val LAST_GAME_FILES = "lib.last_game_files"
        // title ID → the game's technical profile (Phase 1: preset, resolution, FPS, presentation, shaders, touch)
        const val LIB_GAME_PROFILES = "lib.gameprofiles"
        // the device capabilities, cached and versioned (Phase 2: one JSON object)
        const val LIB_DEVICE_CAPS = "lib.devicecaps"
        // title ID → the boot ledger (Phase 3: last boot stage, outcome, recoveries)
        const val LIB_BOOT_LEDGER = "lib.bootledger"
        // title ID → the shader cache record (Phase 1 of "Fases 1 a 10": key, size, date, structure)
        const val LIB_SHADER_CACHES = "lib.shadercaches"
        // el precalentamiento de sombreadores tras el porteo (ítem 2 de rendimiento):
        // prendido por defecto; apagarlo deja el porteo como antes (nada se arma)
        const val PRECACHE_ENABLED = "precache.enabled"
        // title ID → the local compatibility record (Phase 4 of "Fases 1 a 10": last result, setup used, boot time)
        const val LIB_COMPAT_DB = "lib.compatdb"
        // title ID → the audio error record (Phase 10 of "Fases 1 a 10": audio errors, newest first, at most 20)
        const val LIB_AUDIO_ERRORS = "lib.audioerrors"
        // the automatic compatibility tests (Phase 5 of "Fases 1 a 10": running session + saved reports per title ID)
        const val LIB_COMP_TEST = "lib.comptest"
        // the profile updates (Phase 7 of "Fases 1 a 10", Part A: current and previous index + files, status, sources)
        const val LIB_PROFILE_UPDATE = "lib.profileupdate"
        // the translation and mod search (Phase 7 of "Fases 1 a 10", Part B: history, pending notices, sources on)
        const val LIB_MOD_SEARCH = "lib.modsearch"
        // the translation and mod search: on by default (Settings turns it off; same key the repository reads)
        const val MODSEARCH_ENABLED = "modsearch.enabled"
        const val LIB_PORTS = "lib.ports"
        // title ID → the data pack's path the last time it was seen (for the storage page's "out of reach")
        const val LIB_PACKS = "lib.packs"
        // title ID → the source file the game was last built from (for the rebuild button)
        const val LIB_SOURCES = "lib.sources"
        // the imported packs: the folder's path → the game it holds (the path is its identity)
        const val LIB_IMPORTED = "lib.imported"
        const val LIB_MEMORIES_MIGRATED = "lib.memories.migrated"
        // title ID → how many times the game was exported as an APK (the versionCode offset: a later export
        // installs over an earlier one)
        const val LIB_EXPORTS = "lib.exports"
        // the guided setup
        const val OB_STEP = "ob.step"
        const val OB_LATER = "ob.later"
        const val OB_COMPLETED = "ob.completed"
        // the open-source notice: the player has seen it (once is enough)
        const val OSS_NOTICE_SHOWN = "oss.notice.shown"
        // the port: the interruption marker and the history
        const val PORT_RUNNING = "port.running"
        const val PLAYER_LAST_START = "player.lastStart"
        // the running game's identity: the ledger reads it back on a cold start (PLAYER_LAST_START is
        // the crash detection's own marker and is not touched by the ledger)
        const val PLAYER_TITLE_ID = "player.titleId"
        const val PLAYER_NAME = "player.name"
        const val PORT_STARTED_AT = "port.startedAt"
        const val PORT_HISTORY = "port.history"
        const val PORT_COMPLETED = "port.completed"
        // the performance HUD: the two lines and what the performance one shows
        const val HUD_STATS = "hud.stats"
        const val HUD_DEVICE = "hud.device"
        const val HUD_FIELDS = "hud.fields"
        const val HUD_TEMP_F = "hud.temp.f"
        // the file provider: the app's own folders are handed to the file managers (on by default)
        const val FILE_PROVIDER = "file.provider"
        // the assistant's in-game entry: the slim handle on the game screen's left edge (on by default)
        const val AGENT_BADGE = "agent.badge"
        // Switch One: the in-game FPS counter (the runtime's own one, top left, white, small; on by default)
        const val FPS_COUNTER = "fps.counter"
        // KYVREN Sistema Dual Fase 3: el Modo Turbo (núcleos grandes + reloj GPU
        // cuando hace falta + pistas ADPF); prendido por defecto, el OFF se respeta
        const val TURBO_MODE = "turbo.mode"
        // KYVREN: el driver Vulkan universal de Configuración, para todos
        // los juegos. Ausente = automático (como hoy), "" = el del
        // sistema, una ruta = ese driver. La elección por juego gana
        // sobre esta; esta gana sobre el automático (AutoDriver).
        const val GLOBAL_DRIVER = "driver.global"
        // KYVREN EmuFlow: generacion de frames 30->60 propia sin
        // Lossless.dll y modos graficos Speed/Normal/Quality.
        // Default apagado/Normal: calidad intacta como hoy.
        const val EMUFLOW = "emuflow.enabled"
        const val GFX_MODE = "gfx.mode"
        // Vulkan 1.1 rapido para todos: barreras estrechas + CB_DRAWS.
        // Default prendido; vuelta atras por juego con vk11.off.<title>.
        const val VK11_FAST = "vk11.fast"
        fun vk11OffKey(titleId: String) = "vk11.off." + titleId.uppercase()
        // Cache de descriptor sets entre submissions para todos:
        // menos CPU por frame. Default prendido; vuelta atras por
        // juego con xsetcache.off.<title>.
        const val XSETCACHE = "xsetcache.enabled"
        fun xsetcacheOffKey(titleId: String) = "xsetcache.off." + titleId.uppercase()
        // Rendimiento para todos los juegos: shader cache PLUS por
        // driver y compartido, dirty-hot, presupuesto de pipelines
        // sincronos, afinidad a nucleos grandes y presupuesto
        // termico. Default prendido; vuelta atras por juego.
        const val PERF_ALL = "perf.all"
        fun perfAllOffKey(titleId: String) = "perf.off." + titleId.uppercase()
    }

    val prefs: SharedPreferences = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** prod.keys 的路径：库的发起前提、设置页、引导都读它；picker 与引导写它（一份，就是这一个） */
    var keys by mutableStateOf(prefs.getString(KEYS, "") ?: "")
        private set

    fun writeKeys(path: String) {
        keys = path.trim()
        prefs.edit().putString(KEYS, keys).apply()
    }

    // ---- 通用读写（引导与库的记忆；键名见常量） ----

    fun str(key: String, def: String = ""): String = prefs.getString(key, def) ?: def

    fun bool(key: String, def: Boolean = false): Boolean = prefs.getBoolean(key, def)

    fun put(key: String, value: String?) = prefs.edit().putString(key, value).apply()

    fun put(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

    /** El driver universal: null = automático, "" = sistema, ruta = ese driver. */
    fun globalDriver(): String? =
        if (prefs.contains(GLOBAL_DRIVER)) prefs.getString(GLOBAL_DRIVER, "") ?: "" else null

    fun setGlobalDriver(driver: String?) {
        if (driver == null) prefs.edit().remove(GLOBAL_DRIVER).apply()
        else prefs.edit().putString(GLOBAL_DRIVER, driver).apply()
    }

    // ---- JSON（历史、按游戏配置、产物映射） ----

    fun json(key: String): JSONObject = try {
        JSONObject(prefs.getString(key, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    fun putJson(key: String, o: JSONObject) = prefs.edit().putString(key, o.toString()).apply()

    fun array(key: String): JSONArray = try {
        JSONArray(prefs.getString(key, "[]") ?: "[]")
    } catch (e: Exception) {
        JSONArray()
    }

    fun putArray(key: String, a: JSONArray) = prefs.edit().putString(key, a.toString()).apply()
}
