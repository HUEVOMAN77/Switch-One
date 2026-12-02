package com.nx.android.domain

import java.security.MessageDigest
import java.util.Locale
import org.json.JSONObject

/**
 * La caché de sombreadores de UN juego (Fase 1 de "Fases 1 a 10"): una caché
 * por Title ID, con su propia clave, su tamaño, su estado y su limpieza.
 *
 * Amplía la Fase 3, no la duplica: la recuperación ya borraba
 * `vk_pipeline_cache.bin` de ese juego al fallar en sombreadores (ver
 * [com.nx.android.data.BootFailureAnalyzer.clearPipelineCache]); aquí ese
 * archivo tiene gestión propia: se ve su tamaño, se limpia solo el de ese
 * juego, se reconstruye jugando, se detecta si está dañado y se invalida
 * cuando cambia lo que la hace válida. La limpieza de la Fase 3 sigue
 * llamando al mismo borrado de siempre.
 *
 * Qué es la caché, verificado en el host (rama `arm`,
 * `nxnative/dm/android/gfx_vk_pipeline_cache.inc`): el host guarda por
 * paquete (`DM_ROOT`) un solo archivo, `vk_pipeline_cache.bin`, con los
 * pipelines de Vulkan ya compilados, como mucho 256 MB. El archivo lleva
 * una cabecera propia de 136 bytes: magia `DMVKPC1`, esquema, ABI,
 * vendedor/dispositivo/controlador/API de Vulkan, los UUID del dispositivo
 * y del controlador, la cadena `nx2android`, el tamaño del contenido y el
 * SHA-256 del contenido. Al arrancar, el host la ignora si la magia no
 * cuadra, si la identidad no es la del dispositivo y el controlador de
 * ahora, si el tamaño no cuadra o si el SHA-256 no cuadra ("vk: ignored
 * incompatible or corrupt pipeline cache") y crea una vacía. Los archivos
 * viejos sin cabecera (solo la cabecera v1 de Vulkan: 32, 1, vendedor,
 * dispositivo, UUID) se aceptan y se migran al próximo guardado. Cada
 * guardado reescribe el archivo entero por `<archivo>.tmp` + renombre, así
 * que un `.tmp` que quede es un guardado interrumpido, nunca una caché.
 *
 * Qué puede comprobar la app desde Kotlin y qué no:
 * - SÍ: que el archivo exista y su tamaño; la estructura de la cabecera
 *   (magia, esquema, ABI, tamaño del contenido, tamaño total); la
 *   integridad del contenido (SHA-256 del contenido contra el de la
 *   cabecera); si es formato viejo (cabecera v1 de Vulkan sin cabecera
 *   propia); y si quedó un `.tmp` sin terminar.
 * - NO: si la identidad de la cabecera (vendedor, dispositivo, controlador,
 *   API, UUID) es la del dispositivo de ahora: esos valores viven en las
 *   propiedades físicas de Vulkan y desde Kotlin no hay API pública para
 *   leerlos (haría falta JNI, igual que las extensiones de la Fase 2). Esa
 *   comprobación la hace el host al arrancar y es él quien ignora el
 *   archivo si no cuadra. La app la aproxima con la clave guardada: si la
 *   GPU, el controlador o la versión de Switch One cambiaron desde que se
 *   guardó la caché, la caché es de otro dispositivo o controlador aunque
 *   su SHA-256 esté bien.
 *
 * La clave (`ShaderCacheKey`) tiene dos mitades: la del host (GPU,
 * controlador elegido para el juego, versión de Switch One: si cambia, el
 * host ignora el archivo) y la de la app (versión del juego, preajuste,
 * modo de sombreadores, resolución dinámica: si cambia, el host puede
 * reusar parte del archivo, así que es solo un aviso). Nada se borra solo:
 * una caché obsoleta o dañada se borra cuando el jugador lo pide, o cuando
 * la recuperación de la Fase 3 ya lo hacía (fallo en sombreadores).
 *
 * El paquete de sombreadores (`shaders.dmsv`) NO es la caché: es del juego,
 * viene del port, y borrarlo dejaría al juego sin dibujar nada. Tampoco se
 * tocan nunca las partidas guardadas (viven fuera del paquete) ni los
 * archivos de otros juegos: cada juego tiene su propio archivo en su
 * propio paquete.
 *
 * Puro Kotlin, sin Android (salvo `MessageDigest`, que está en la JVM y en
 * Android): el modelo, su JSON y la validación de la cabecera se prueban
 * en la JVM. La lectura del archivo vive en
 * [com.nx.android.data.ShaderCacheManager].
 */
object ShaderCacheHeader {

    /** La cabecera propia del host: 136 bytes (`pcache_header`). */
    const val HEADER_SIZE = 136

    /** El contenido como mucho: 256 MB (`PCACHE_MAX_BYTES`). */
    const val MAX_BYTES = 256L * 1024 * 1024

    /** La magia de la cabecera: `DMVKPC1` + NUL (8 bytes). */
    val MAGIC = byteArrayOf(0x44, 0x4D, 0x56, 0x4B, 0x50, 0x43, 0x31, 0x00)

    /** El esquema de la cabecera que escribe el host (`schema = 1`). */
    const val SCHEMA = 1

    /** La ABI de la cabecera que escribe el host (`PCACHE_ABI = 1`). */
    const val ABI = 1

    /** El tamaño mínimo de un contenido válido (la cabecera v1 de Vulkan: 32). */
    const val MIN_BYTES = 32L

    /** La longitud de la cabecera v1 de Vulkan (`headerLength = 32`). */
    const val VULKAN_HEADER_LENGTH = 32

    /** La versión de la cabecera v1 de Vulkan (`VK_PIPELINE_CACHE_HEADER_VERSION_ONE = 1`). */
    const val VULKAN_HEADER_VERSION_ONE = 1

    /** Lo que dice la cabecera de un archivo (sin leer el contenido). */
    sealed interface Parsed {
        /** Cabecera propia válida en estructura: falta comprobar el SHA-256. */
        data class Envelope(val payloadBytes: Long, val digest: ByteArray) : Parsed {
            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (other !is Envelope) return false
                return payloadBytes == other.payloadBytes && digest.contentEquals(other.digest)
            }

            override fun hashCode(): Int =
                31 * payloadBytes.hashCode() + digest.contentHashCode()
        }

        /** Formato viejo: solo la cabecera v1 de Vulkan, sin cabecera propia. */
        object Legacy : Parsed

        /** No es una caché válida: magia, esquema, ABI o tamaños no cuadran. */
        data class Invalid(val reason: String) : Parsed
    }

    private fun u32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun u64(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = value or ((bytes[offset + i].toLong() and 0xFF) shl (8 * i))
        }
        return value
    }

    /**
     * La cabecera de `head` (los primeros bytes del archivo, como mucho
     * [HEADER_SIZE]) contra el tamaño total del archivo. No lee el
     * contenido: el SHA-256 se comprueba aparte ([sha256]).
     */
    fun parse(head: ByteArray, fileSize: Long): Parsed {
        if (head.size < MIN_BYTES.toInt() || fileSize < MIN_BYTES) {
            return Parsed.Invalid("short")
        }
        if (head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            if (head.size < HEADER_SIZE) return Parsed.Invalid("short")
            if (u32(head, 8) != SCHEMA) return Parsed.Invalid("schema")
            if (u32(head, 12) != ABI) return Parsed.Invalid("abi")
            val payloadBytes = u64(head, 96)
            if (payloadBytes < MIN_BYTES || payloadBytes > MAX_BYTES) {
                return Parsed.Invalid("bytes")
            }
            if (fileSize != HEADER_SIZE + payloadBytes) return Parsed.Invalid("size")
            return Parsed.Envelope(payloadBytes, head.copyOfRange(104, 136))
        }
        if (u32(head, 0) == VULKAN_HEADER_LENGTH &&
            u32(head, 4) == VULKAN_HEADER_VERSION_ONE &&
            fileSize in MIN_BYTES..MAX_BYTES
        ) {
            return Parsed.Legacy
        }
        return Parsed.Invalid("magic")
    }

    /** El SHA-256 de unos bytes (el de la cabecera es el del contenido). */
    fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)
}

/** El estado de la caché de un juego, tal como se le muestra al jugador. */
enum class ShaderCacheStatus {
    /** No hay archivo: se crea la primera vez que se juega. */
    MISSING,
    /** El archivo está bien y es de la clave actual. */
    OK,
    /** El archivo está bien pero es de otra GPU, controlador o versión de la app. */
    STALE_DEVICE,
    /** El archivo está bien pero es de otra versión del juego o de otro perfil. */
    STALE_PROFILE,
    /** El archivo no pasa sus propias comprobaciones (magia, tamaños o SHA-256). */
    CORRUPT,
    /** Formato viejo sin cabecera propia: el host lo revisa al arrancar. */
    LEGACY,
    /** No se pudo revisar (sin paquete o no se pudo leer). */
    UNKNOWN,
}

/**
 * La clave de una caché: todo lo que hace que una caché sea de este juego,
 * en este teléfono, con este controlador, esta versión de la app y este
 * perfil. Dos juegos nunca comparten clave (el Title ID va dentro); dos
 * claves iguales son la misma caché.
 */
data class ShaderCacheKey(
    val titleId: String,
    val gameVersion: String,
    val gpuRenderer: String,
    val driverLabel: String,
    val runtimeVersion: String,
    val preset: GameProfilePreset,
    val shaderMode: ShaderMode,
    val resolutionScale: ResolutionScale,
) {

    companion object {
        /** El controlador del sistema (cuando el juego no tiene uno elegido). */
        const val SYSTEM_DRIVER = "system"

        /** La clave de un juego con su perfil técnico actual. */
        fun forGame(
            titleId: String,
            gameVersion: String,
            gpuRenderer: String,
            driverLabel: String,
            runtimeVersion: String,
            profile: GameTechnicalProfile,
        ) = ShaderCacheKey(
            titleId = titleId,
            gameVersion = gameVersion,
            gpuRenderer = gpuRenderer,
            driverLabel = driverLabel,
            runtimeVersion = runtimeVersion,
            preset = profile.preset,
            shaderMode = profile.shaderMode,
            resolutionScale = profile.resolutionScale,
        )
    }

    /** La mitad del host: GPU, controlador y versión de la app. */
    fun sameHost(other: ShaderCacheKey): Boolean =
        gpuRenderer == other.gpuRenderer &&
            driverLabel == other.driverLabel &&
            runtimeVersion == other.runtimeVersion

    /** La mitad de la app: versión del juego y perfil gráfico. */
    fun sameApp(other: ShaderCacheKey): Boolean =
        gameVersion == other.gameVersion &&
            preset == other.preset &&
            shaderMode == other.shaderMode &&
            resolutionScale == other.resolutionScale

    /** La clave en una línea (para comparar y para el registro, nunca se muestra). */
    fun toKeyString(): String = listOf(
        titleId, gameVersion, gpuRenderer, driverLabel, runtimeVersion,
        preset.name, shaderMode.name, resolutionScale.name,
    ).joinToString("|")
}

/**
 * Lo que se guarda por juego: la clave a la que pertenece el archivo que
 * había, su tamaño y su fecha, y si su estructura estaba bien (OK, formato
 * viejo o dañada). La obsolescencia (de otro dispositivo o de otro perfil)
 * NO se guarda: se calcula al leer, comparando la clave guardada con la
 * actual, así que si el jugador vuelve a la GPU o al perfil de antes, la
 * caché vuelve a estar al día sin tocar nada.
 */
data class ShaderCacheRecord(
    val titleId: String,
    val key: ShaderCacheKey,
    val sizeBytes: Long,
    val lastModifiedAt: Long,
    /** La estructura del archivo: OK, LEGACY o CORRUPT (nunca STALE_*). */
    val structural: ShaderCacheStatus,
    val lastSeenAt: Long,
) {
    init {
        require(structural in setOf(
            ShaderCacheStatus.OK, ShaderCacheStatus.LEGACY, ShaderCacheStatus.CORRUPT,
        )) { "structural must be OK, LEGACY or CORRUPT" }
    }
}

/** El registro en JSON (un juego, un objeto). */
object ShaderCacheRecordJson {

    fun encode(r: ShaderCacheRecord): JSONObject = JSONObject()
        .put("title", r.titleId)
        .put("ver", r.key.gameVersion)
        .put("gpu", r.key.gpuRenderer)
        .put("driver", r.key.driverLabel)
        .put("runtime", r.key.runtimeVersion)
        .put("preset", r.key.preset.name)
        .put("shader", r.key.shaderMode.name)
        .put("res", r.key.resolutionScale.name)
        .put("size", r.sizeBytes)
        .put("mtime", r.lastModifiedAt)
        .put("structural", r.structural.name)
        .put("seen", r.lastSeenAt)

    fun decode(o: JSONObject): ShaderCacheRecord? = try {
        val structural = runCatching {
            ShaderCacheStatus.valueOf(o.optString("structural", ""))
        }.getOrNull() ?: return null
        if (structural !in setOf(
                ShaderCacheStatus.OK, ShaderCacheStatus.LEGACY, ShaderCacheStatus.CORRUPT,
            )
        ) return null
        ShaderCacheRecord(
            titleId = o.optString("title", ""),
            key = ShaderCacheKey(
                titleId = o.optString("title", ""),
                gameVersion = o.optString("ver", ""),
                gpuRenderer = o.optString("gpu", ""),
                driverLabel = o.optString("driver", ShaderCacheKey.SYSTEM_DRIVER),
                runtimeVersion = o.optString("runtime", ""),
                preset = o.optString("preset", "").let {
                    runCatching { GameProfilePreset.valueOf(it) }
                        .getOrDefault(GameProfilePreset.COMPATIBILITY)
                },
                shaderMode = o.optString("shader", "").let {
                    runCatching { ShaderMode.valueOf(it) }.getOrDefault(ShaderMode.ON_DEMAND)
                },
                resolutionScale = o.optString("res", "").let {
                    runCatching { ResolutionScale.valueOf(it) }.getOrDefault(ResolutionScale.LOW)
                },
            ),
            sizeBytes = o.optLong("size", 0L),
            lastModifiedAt = o.optLong("mtime", 0L),
            structural = structural,
            lastSeenAt = o.optLong("seen", 0L),
        ).takeIf { it.titleId.isNotEmpty() }
    } catch (_: Exception) {
        null
    }
}

/**
 * Los registros de todos los juegos, en memoria (clave: Title ID). Puro
 * valor, sin Android: el repositorio lo carga de las preferencias y lo
 * vuelve a guardar. Una entrada rota no tumba a las demás: se salta y ese
 * juego queda sin registro (se vuelve a inspeccionar al abrirlo).
 */
class ShaderCacheMap {

    private val records = HashMap<String, ShaderCacheRecord>()

    fun get(titleId: String): ShaderCacheRecord? = records[titleId]

    fun has(titleId: String): Boolean = records.containsKey(titleId)

    fun put(record: ShaderCacheRecord) {
        if (record.titleId.isEmpty()) return
        records[record.titleId] = record
    }

    fun remove(titleId: String) {
        records.remove(titleId)
    }

    fun keys(): Set<String> = records.keys.toSet()

    fun load(jsonString: String) {
        records.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        for (key in root.keys()) {
            val entry = runCatching { root.getJSONObject(key) }.getOrNull() ?: continue
            val decoded = runCatching { ShaderCacheRecordJson.decode(entry) }.getOrNull() ?: continue
            if (decoded != null) records[key] = decoded.copy(titleId = key)
        }
    }

    fun toJson(): String {
        val root = JSONObject()
        records.forEach { (key, record) -> root.put(key, ShaderCacheRecordJson.encode(record)) }
        return root.toString()
    }
}

/**
 * Lo que se sabe de la caché de un juego en este momento (para la pantalla
 * y para el informe): su estado, su tamaño, la clave a la que pertenece el
 * archivo y si quedó un guardado sin terminar. `record` es lo que hay que
 * persistir (null cuando no hay archivo: no hay nada que guardar).
 */
data class ShaderCacheInfo(
    val titleId: String,
    val status: ShaderCacheStatus,
    val sizeBytes: Long,
    val lastModifiedAt: Long,
    /** La clave del archivo (null cuando no hay archivo o no se pudo leer). */
    val key: ShaderCacheKey?,
    val tmpLeftover: Boolean,
    val record: ShaderCacheRecord?,
) {

    companion object {
        /** Sin archivo: no hay nada que guardar. */
        fun missing(titleId: String, tmpLeftover: Boolean = false) = ShaderCacheInfo(
            titleId = titleId,
            status = ShaderCacheStatus.MISSING,
            sizeBytes = 0L,
            lastModifiedAt = 0L,
            key = null,
            tmpLeftover = tmpLeftover,
            record = null,
        )

        /** Sin paquete o sin lectura: no se sabe nada. */
        fun unknown(titleId: String) = ShaderCacheInfo(
            titleId = titleId,
            status = ShaderCacheStatus.UNKNOWN,
            sizeBytes = 0L,
            lastModifiedAt = 0L,
            key = null,
            tmpLeftover = false,
            record = null,
        )

        /** La última inspección guardada, tal como quedó (se revalida al abrir). */
        fun fromRecord(record: ShaderCacheRecord, now: Long) = ShaderCacheInfo(
            titleId = record.titleId,
            status = record.structural,
            sizeBytes = record.sizeBytes,
            lastModifiedAt = record.lastModifiedAt,
            key = record.key,
            tmpLeftover = false,
            record = record.copy(lastSeenAt = now),
        )
    }
}

/**
 * El estado final de un archivo cuya estructura es `structural` y cuya
 * clave guardada es `fileKey`, frente a la clave actual (`currentKey`).
 * La estructura manda: un archivo dañado es CORRUPT aunque la clave
 * coincida. Después manda el host (el archivo es de otra GPU, controlador
 * o versión: el host lo ignora) y por último la app (otra versión del
 * juego o de perfil: el host puede reusarlo en parte).
 */
fun shaderCacheStatusFor(
    structural: ShaderCacheStatus,
    fileKey: ShaderCacheKey,
    currentKey: ShaderCacheKey,
): ShaderCacheStatus = when {
    structural == ShaderCacheStatus.CORRUPT -> ShaderCacheStatus.CORRUPT
    !fileKey.sameHost(currentKey) -> ShaderCacheStatus.STALE_DEVICE
    !fileKey.sameApp(currentKey) -> ShaderCacheStatus.STALE_PROFILE
    else -> structural
}

/** Un tamaño en bytes, en texto corto ("48.2 MB", "936 KB", "512 B"). */
fun formatCacheSize(bytes: Long): String = when {
    bytes < 0L -> "?"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024 -> "%.1f KB".format(Locale.US, bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(Locale.US, bytes / (1024.0 * 1024))
    else -> "%.1f GB".format(Locale.US, bytes / (1024.0 * 1024 * 1024))
}
