package com.nx.android.domain

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Las actualizaciones de perfiles (Fase 7 de "Fases 1 a 10", Parte A):
 * solo metadatos de perfiles, recomendaciones y reglas, por HTTPS, desde
 * fuentes permitidas, con verificación y vuelta atrás.
 *
 * Qué es cada cosa:
 * - La fuente ([ProfileSource]) es un origen HTTPS de la allowlist: por
 *   defecto solo los releases de Switch One (ver
 *   [ProfileSourcesJson.DEFAULT_JSON]). La lista es editable (datos, no
 *   código): el repositorio guarda la lista vigente y la pantalla la
 *   enseña. El catálogo de build packs del proyecto original NO es una
 *   fuente de Switch One y no aparece aquí.
 * - El índice ([ProfileIndex]) es un JSON pequeño con la versión, la fecha
 *   y, por cada archivo de metadatos, su nombre, su tamaño y su SHA-256.
 *   El índice se verifica a sí mismo: [ProfileUpdate.verifyIndex]
 *   recomputa el hash canónico de la versión, la fecha y la lista de
 *   archivos y lo compara con el [ProfileIndex.indexSha256] que trae. Un
 *   índice tocado (una entrada cambiada, añadida o quitada) no pasa la
 *   verificación y no se aplica nada.
 * - Cada archivo se verifica al guardarse: su SHA-256 y su tamaño tienen
 *   que coincidir con lo que el índice dice ([ProfileUpdate.verifyFile]).
 *   Un archivo que no coincide no se guarda.
 * - La versión anterior se conserva: aplicar guarda la actual como
 *   anterior (índice y archivos), y volver atrás las intercambia (se
 *   puede volver atrás y volver a adelantar). La versión 0 es la que trae
 *   la app (assets y valores por defecto): nunca se descarga.
 * - Una actualización de perfiles NO descarga juegos, claves ni archivos
 *   del runtime: solo los metadatos que el índice lista. Los archivos son
 *   JSON pequeños (como mucho [ProfileUpdate.MAX_FILE_BYTES] cada uno);
 *   el paquete grande de perfiles de siempre ([ProfilesPackage], medio
 *   gigabyte de tablas de sombreadores) sigue su propio camino
 *   ([ProfilesDownloader]) y no lo toca esta fase.
 *
 * Lo que NO verifica esta fase (límite honesto): el hash del índice
 * demuestra integridad (nadie tocó el índice sin romperlo), no
 * autenticidad: la confianza en el origen es HTTPS más la allowlist.
 * No hay verificación de firma criptográfica porque la app no tiene
 * infraestructura de claves públicas; si Switch One publica una clave,
 * el campo `signature` del índice está reservado para ella y la
 * verificación se añade sin cambiar el formato. La descarga por red
 * (el cliente HTTPS por fuente) tampoco está en esta fase: el
 * repositorio recibe el índice y los archivos ya descargados (ver
 * [ProfileUpdateRepository.applyIndex]) y los verifica antes de
 * guardarlos.
 *
 * Puro Kotlin, sin Android, salvo el JSON y `java.security`: las pruebas
 * corren en la JVM. Un índice o una fuente rotos nunca tumban a los
 * demás (cada entrada se decodifica por su cuenta y la que falla se
 * salta; un índice roto es un índice que no se aplica).
 */

/** El nombre del archivo de reglas de recomendaciones por dispositivo. */
const val DEVICE_REC_RULES_FILE = "device_recommendation_rules.json"

/**
 * Una fuente permitida de actualizaciones de perfiles: un origen HTTPS
 * de la allowlist, con su nombre para la pantalla.
 */
data class ProfileSource(
    val id: String,
    val name: String,
    /** La base HTTPS del origen (sin ruta de archivo ni credenciales). */
    val baseUrl: String,
    /** De dónde es: los releases de Switch One, u otra fuente del jugador. */
    val kind: ProfileSourceKind = ProfileSourceKind.CUSTOM,
)

enum class ProfileSourceKind(val key: String) {
    /** Los releases de Switch One (la fuente por defecto, la única inicial). */
    SWITCH_ONE("switch_one"),
    /** Otra fuente HTTPS que el jugador añadió a la allowlist. */
    CUSTOM("custom");

    companion object {
        fun fromKey(key: String): ProfileSourceKind =
            values().firstOrNull { it.key == key } ?: CUSTOM
    }
}

/**
 * La allowlist de fuentes, en JSON: un array de fuentes. El mismo
 * contenido vive en `assets/profile_update_sources.json` (editable sin
 * tocar código) y en [DEFAULT_JSON] (el respaldo): mantener los dos
 * iguales, como las reglas de recomendaciones ([DeviceRecRulesJson]).
 */
object ProfileSourcesJson {

    /**
     * Las fuentes por defecto: solo los releases de Switch One. Ninguna
     * otra fuente viene prendida: añadir una es una acción explícita del
     * jugador, no un valor por defecto.
     */
    const val DEFAULT_JSON = """
[
  {
    "id": "switch-one-releases",
    "name": "Switch One",
    "baseUrl": "https://github.com/HUEVOMAN77/Switch-One",
    "kind": "switch_one"
  }
]
"""

    fun decode(jsonString: String): List<ProfileSource> {
        val out = ArrayList<ProfileSource>()
        val array = runCatching { JSONArray(jsonString) }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
            val source = decodeOne(item) ?: continue
            if (!seen.add(source.id)) continue
            out += source
        }
        return out
    }

    /** Una fuente válida, o null: solo HTTPS, sin credenciales, sin ruta con `..`, id y nombre con algo. */
    fun decodeOne(o: JSONObject): ProfileSource? {
        val id = o.optString("id").trim()
        val name = o.optString("name").trim()
        val baseUrl = o.optString("baseUrl").trim()
        if (id.isEmpty() || name.isEmpty() || baseUrl.isEmpty()) return null
        if (!ProfileUpdate.isHttpsOrigin(baseUrl)) return null
        return ProfileSource(id, name, baseUrl, ProfileSourceKind.fromKey(o.optString("kind")))
    }

    fun encode(sources: List<ProfileSource>): String {
        val array = JSONArray()
        for (source in sources) {
            array.put(JSONObject().apply {
                put("id", source.id)
                put("name", source.name)
                put("baseUrl", source.baseUrl)
                put("kind", source.kind.key)
            })
        }
        return array.toString()
    }

    /** Las fuentes por defecto, decodificadas (nunca vacías: el JSON es de esta fase). */
    fun defaultSources(): List<ProfileSource> = decode(DEFAULT_JSON)
}

/** Un archivo de metadatos del índice: nombre, SHA-256 y tamaño esperado. */
data class ProfileIndexFile(
    val name: String,
    /** El SHA-256 del contenido, en minúsculas, 64 hex. */
    val sha256: String,
    val sizeBytes: Long,
)

/**
 * El índice de una actualización de perfiles: versión, fecha, archivos
 * y su propio hash ([indexSha256]), que es el hash canónico de todo lo
 * demás (ver [ProfileUpdate.indexHash]): cambiar cualquier cosa del
 * índice sin cambiar ese hash lo deja inválido.
 */
data class ProfileIndex(
    /** La versión del índice: un número que solo sube (0 = la de la app). */
    val version: Int,
    /** Cuándo se publicó el índice (milisegundos desde la época). */
    val publishedAt: Long,
    /** Los archivos de metadatos, por nombre (sin duplicados). */
    val files: List<ProfileIndexFile> = emptyList(),
    /** El hash canónico del índice (ver [ProfileUpdate.indexHash]). */
    val indexSha256: String = "",
    /** La firma del índice, si el origen la publica (reservado: esta fase no la verifica). */
    val signature: String = "",
)

object ProfileIndexJson {

    fun encode(index: ProfileIndex): String {
        val files = JSONArray()
        for (file in index.files) {
            files.put(JSONObject().apply {
                put("name", file.name)
                put("sha256", file.sha256)
                put("sizeBytes", file.sizeBytes)
            })
        }
        return JSONObject().apply {
            put("version", index.version)
            put("publishedAt", index.publishedAt)
            put("files", files)
            put("indexSha256", index.indexSha256)
            put("signature", index.signature)
        }.toString()
    }

    /** Un índice decodificado, o null cuando el JSON no se entiende o no trae versión ni hash. */
    fun decode(jsonString: String): ProfileIndex? {
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        val version = root.optInt("version", 0)
        val indexSha256 = root.optString("indexSha256").trim().lowercase()
        if (version <= 0 || indexSha256.isEmpty()) return null
        val files = ArrayList<ProfileIndexFile>()
        val seen = HashSet<String>()
        val array = root.optJSONArray("files") ?: return null
        for (i in 0 until array.length()) {
            val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
            val name = item.optString("name").trim()
            val sha256 = item.optString("sha256").trim().lowercase()
            val sizeBytes = item.optLong("sizeBytes", -1L)
            if (name.isEmpty() || name.contains("..") || name.contains("/") || name.contains("\\")) continue
            if (!ProfileUpdate.isSha256Hex(sha256) || sizeBytes < 0L) continue
            if (!seen.add(name)) continue
            files += ProfileIndexFile(name, sha256, sizeBytes)
        }
        return ProfileIndex(
            version = version,
            publishedAt = root.optLong("publishedAt", 0L),
            files = files,
            indexSha256 = indexSha256,
            signature = root.optString("signature"),
        )
    }
}

/** El estado de la actualización de perfiles que la pantalla enseña. */
enum class ProfileUpdateStatus {
    /** Nada que decir todavía: no se revisó ni se aplicó nada. */
    IDLE,
    /** La versión actual es la última conocida: no hay nada nuevo. */
    CURRENT,
    /** Hay una versión más nueva verificada y lista para aplicar. */
    NEWER_AVAILABLE,
    /** La revisión no se pudo hacer: la red con las fuentes no está conectada en esta versión. */
    CHECK_NOT_CONNECTED,
    /** La última aplicación salió bien (la anterior quedó guardada). */
    APPLIED,
    /** Se volvió a la versión anterior. */
    ROLLED_BACK,
    /** El índice o un archivo no pasó la verificación: no se cambió nada. */
    VERIFY_FAILED,
}

/**
 * El estado completo de la actualización de perfiles: la versión actual
 * y la anterior (con sus índices y sus archivos), el estado, cuándo se
 * revisó por última vez y por qué falló lo último que falló.
 */
data class ProfileUpdateState(
    val currentVersion: Int = 0,
    val currentIndexJson: String = "",
    val currentFiles: Map<String, String> = emptyMap(),
    val previousVersion: Int = 0,
    val previousIndexJson: String = "",
    val previousFiles: Map<String, String> = emptyMap(),
    val status: ProfileUpdateStatus = ProfileUpdateStatus.IDLE,
    val lastCheckedAt: Long = 0L,
    /** La razón legible por máquina del último fallo (`not_connected`, `hash_mismatch`, `too_big`, `not_newer`). */
    val lastError: String? = null,
    val sources: List<ProfileSource> = emptyList(),
    /** Hay una versión anterior guardada a la que volver (incluida la 0, la que trae la app). */
    val hasPrevious: Boolean = false,
) {
    /** La versión anterior existe y se puede volver a ella. */
    val canRollback: Boolean get() = hasPrevious
}

object ProfileUpdate {

    /** Lo más grande que puede medir un archivo de metadatos (512 KiB: son JSON pequeños). */
    const val MAX_FILE_BYTES = 512L * 1024L

    /** El SHA-256 de unos bytes, en minúsculas, 64 hex. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** El SHA-256 de un archivo (se lee por trozos: el archivo puede pesar lo que pese). */
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Un hash con forma de SHA-256: 64 hex en minúsculas. */
    fun isSha256Hex(text: String): Boolean =
        text.length == 64 && text.all { it in '0'..'9' || it in 'a'..'f' }

    /**
     * Una URL de origen válida: `https://` con host, sin usuario ni
     * contraseña, sin ruta que suba (`..`). Solo orígenes, no URLs de
     * archivo: la allowlist dice de dónde viene el índice, no qué
     * archivo concreto.
     */
    fun isHttpsOrigin(url: String): Boolean {
        val text = url.trim()
        if (!text.startsWith("https://")) return false
        val rest = text.removePrefix("https://")
        if (rest.isEmpty() || rest.contains("..") || rest.contains("@") ||
            rest.contains("?") || rest.contains("#") || rest.contains("\\")
        ) return false
        val host = rest.substringBefore("/").substringBefore(":")
        return host.isNotEmpty() && host.contains(".")
    }

    /**
     * El hash canónico de un índice: versión, fecha y archivos
     * (`nombre=sha256=tamaño`, ordenados por nombre, separados por `;`).
     * Es lo que [ProfileIndex.indexSha256] tiene que traer.
     */
    fun indexHash(version: Int, publishedAt: Long, files: List<ProfileIndexFile>): String {
        val body = buildString {
            append(version).append("|").append(publishedAt).append("|")
            files.sortedBy { it.name }.joinTo(this, ";") {
                "${it.name}=${it.sha256}=${it.sizeBytes}"
            }
        }
        return sha256Hex(body.toByteArray(Charsets.UTF_8))
    }

    /** El índice verifica: su hash es el que toca para su contenido. */
    fun verifyIndex(index: ProfileIndex): Boolean {
        if (index.version <= 0 || index.files.isEmpty()) return false
        if (!isSha256Hex(index.indexSha256)) return false
        return indexHash(index.version, index.publishedAt, index.files) == index.indexSha256
    }

    /** Un archivo verifica contra el índice: tamaño y SHA-256 exactos. */
    fun verifyFile(bytes: ByteArray, expected: ProfileIndexFile): Boolean {
        if (bytes.size.toLong() != expected.sizeBytes) return false
        if (bytes.size.toLong() > MAX_FILE_BYTES) return false
        return sha256Hex(bytes) == expected.sha256
    }
}
