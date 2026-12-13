package com.nx.android.feature.kyvren

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nx.android.domain.MountEntry
import com.nx.android.domain.MountFile
import com.nx.android.domain.MountLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lo propio de KYVREN que la biblioteca compartida no guarda: favoritos, historial de juego,
 * fondo elegido y contadores de logros. Vive en su propio archivo de preferencias ("kyvren"),
 * separado del "nx2a" compartido, porque es identidad de esta app y no del motor.
 *
 * Los logros son solo hechos registrables de verdad (juegos agregados, jugados, favoritos,
 * fondo puesto): nada de logros dentro de los juegos, que la capa no puede saber.
 */
class KyvrenStore(context: Context) {

    private val prefs = context.getSharedPreferences("kyvren", Context.MODE_PRIVATE)
    private val filesDir: File = context.filesDir

    /** titleIds marcados como favoritos, en el orden en que se marcaron. */
    var favorites by mutableStateOf(readStrings(KEY_FAVORITES))
        private set

    /** Historial de juego: lo último jugado primero. */
    var history by mutableStateOf(readHistory())
        private set

    /** Fondo de la zona derecha: "franjas", "nubes", "negro" o "propio" (imagen del usuario). */
    var backgroundMode by mutableStateOf(prefs.getString(KEY_BACKGROUND, BG_STRIPES) ?: BG_STRIPES)
        private set

    /** Cuántas veces se lanzó un juego desde KYVREN (hecho, para Logros). */
    var launches by mutableStateOf(prefs.getInt(KEY_LAUNCHES, 0))
        private set

    /**
     * Modo Montaje (Fase 2): la carpeta de juegos elegida y lo que el último
     * escaneo identificó en ella, guardado para no re-escanear todo al abrir.
     * Las miniaturas viven en [mountIconDir] (unos KB por juego); ningún
     * paquete ni RomFS extraído.
     */
    var mountFolder by mutableStateOf(prefs.getString(KEY_MOUNT_FOLDER, "") ?: "")
        private set

    var mountFiles by mutableStateOf(MountLibrary.decodeFiles(prefs.getString(KEY_MOUNT_FILES, null)))
        private set

    /**
     * El aviso de elegir carpeta al entrar se muestra una sola vez: si
     * Edward lo cierra (o entra a elegir y cancela), no se insiste en cada
     * apertura. Elegir carpeta sigue en Inicio y en Configuración.
     */
    var folderPromptDismissed by mutableStateOf(
        prefs.getBoolean(KEY_FOLDER_PROMPT_DISMISSED, false)
    )
        private set

    /** Los juegos de la carpeta, agrupados base primero con update/DLC adjuntos. */
    val mountEntries: List<MountEntry> get() = MountLibrary.group(mountFiles)

    // update*, no set*: una función setMountFolder chocaría en la JVM con el setter
    // generado de la propiedad mountFolder (platform declaration clash al compilar).
    fun updateMountFolder(path: String) {
        mountFolder = path
        prefs.edit().putString(KEY_MOUNT_FOLDER, path).apply()
    }

    fun updateFolderPromptDismissed(dismissed: Boolean) {
        folderPromptDismissed = dismissed
        prefs.edit().putBoolean(KEY_FOLDER_PROMPT_DISMISSED, dismissed).apply()
    }

    fun updateMountFiles(files: List<MountFile>) {
        mountFiles = files
        prefs.edit().putString(KEY_MOUNT_FILES, MountLibrary.encodeFiles(files)).apply()
    }

    /** Un archivo que se movió: la entrada lo sigue sin perder nombre ni icono. */
    fun relocateMountFile(oldPath: String, newPath: String) {
        updateMountFiles(MountLibrary.relocate(mountFiles, oldPath, newPath))
    }

    /** Dónde quedan las miniaturas de la biblioteca de carpeta (sandbox de KYVREN). */
    fun mountIconDir(): File = File(filesDir, "kyvren-montaje-iconos").apply { mkdirs() }

    data class HistoryEntry(val titleId: String, val name: String, val at: Long)

    fun isFavorite(titleId: String): Boolean =
        favorites.any { it.equals(titleId, ignoreCase = true) }

    fun toggleFavorite(titleId: String) {
        favorites = if (isFavorite(titleId)) {
            favorites.filterNot { it.equals(titleId, ignoreCase = true) }
        } else {
            favorites + titleId
        }
        writeStrings(KEY_FAVORITES, favorites)
    }

    /** Se llama al tocar Jugar: el historial y el contador son hechos, no estimaciones. */
    fun notePlayed(titleId: String, name: String) {
        val now = System.currentTimeMillis()
        history = (listOf(HistoryEntry(titleId, name, now)) +
            history.filterNot { it.titleId.equals(titleId, ignoreCase = true) }).take(30)
        val arr = JSONArray()
        history.forEach {
            arr.put(JSONObject().put("t", it.titleId).put("n", it.name).put("a", it.at))
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
        launches += 1
        prefs.edit().putInt(KEY_LAUNCHES, launches).apply()
    }

    /**
     * Eliminar un juego por completo de KYVREN (Fase 5): fuera de la
     * carpeta montada, de favoritos y del historial. El archivo del juego
     * y los guardados no se tocan; el paquete lo borra la limpieza de la
     * biblioteca compartida.
     */
    fun forgetGame(titleId: String, mountKey: String?) {
        updateMountFiles(mountFiles.filterNot { file ->
            (mountKey != null && (file.appTitleId?.equals(titleId, ignoreCase = true) == true ||
                "path:${file.path}" == mountKey)) ||
                file.appTitleId?.equals(titleId, ignoreCase = true) == true
        })
        if (isFavorite(titleId)) {
            favorites = favorites.filterNot { it.equals(titleId, ignoreCase = true) }
            writeStrings(KEY_FAVORITES, favorites)
        }
        history = history.filterNot { it.titleId.equals(titleId, ignoreCase = true) }
        val arr = JSONArray()
        history.forEach {
            arr.put(JSONObject().put("t", it.titleId).put("n", it.name).put("a", it.at))
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun updateBackground(kind: String) {
        backgroundMode = kind
        prefs.edit().putString(KEY_BACKGROUND, kind).apply()
    }

    /** La imagen de fondo que el usuario eligió, copiada a la carpeta propia de la app. */
    fun customBackgroundFile(): File = File(filesDir, "kyvren-fondo")

    fun setCustomBackground(source: File): Boolean = try {
        source.inputStream().use { input ->
            customBackgroundFile().outputStream().use { output -> input.copyTo(output) }
        }
        updateBackground(BG_CUSTOM)
        true
    } catch (e: Exception) {
        false
    }

    private fun readStrings(key: String): List<String> = try {
        val arr = JSONArray(prefs.getString(key, "[]") ?: "[]")
        List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    } catch (e: Exception) {
        emptyList()
    }

    private fun writeStrings(key: String, values: List<String>) {
        val arr = JSONArray()
        values.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun readHistory(): List<HistoryEntry> = try {
        val arr = JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]")
        List(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            HistoryEntry(o.optString("t"), o.optString("n"), o.optLong("a"))
        }.filter { it.titleId.isNotBlank() }
            // Un historial viejo/corrupto con el mismo juego dos veces
            // crasheaba la fila de recientes (clave lazy duplicada).
            .distinctBy { it.titleId.uppercase() }
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val BG_STRIPES = "franjas"
        const val BG_CLOUDS = "nubes"
        const val BG_BLACK = "negro"
        const val BG_CUSTOM = "propio"
        private const val KEY_FAVORITES = "favoritos"
        private const val KEY_HISTORY = "historial"
        private const val KEY_BACKGROUND = "fondo"
        private const val KEY_LAUNCHES = "lanzamientos"
        private const val KEY_MOUNT_FOLDER = "carpeta_juegos"
        private const val KEY_MOUNT_FILES = "biblioteca_montaje"
        private const val KEY_FOLDER_PROMPT_DISMISSED = "aviso_carpeta_cerrado"
    }
}
