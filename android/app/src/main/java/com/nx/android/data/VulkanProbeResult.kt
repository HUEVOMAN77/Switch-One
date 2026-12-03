// Ruta en el repo: android/app/src/main/java/com/nx/android/data/VulkanProbeResult.kt
package com.nx.android.data

import com.nx.android.domain.DeviceCapabilities
import org.json.JSONArray
import org.json.JSONObject

/**
 * El resultado de la sonda Vulkan nativa (Prioridad 2): lo que
 * `Native.probeVulkanCaps()` devuelve como JSON, ya leído a Kotlin. (La
 * declaración la pone el bloque nativo en `Native`.)
 *
 * Es una data class pura (sin Android): se prueba en la JVM. Solo refleja lo
 * que la sonda midió; no decide nada. Lo que la app persiste de aquí es solo
 * una parte ([DeviceCapabilities]: las extensiones, los 6 tri-estado y la
 * clase del controlador); la versión exacta, el nombre del dispositivo, la
 * versión del controlador y los límites se parsean y quedan disponibles,
 * pero esta fase no los guarda en el modelo (ver NOTAS.md).
 *
 * Regla de "probed": el lado nativo devuelve `null` cuando no puede sondear,
 * así que un JSON que se entiende ES un sondeo que corrió. La clave
 * `"probed"` del JSON es solo lo que el JSON dice de sí mismo (y se lleva
 * por fidelidad al contrato); el lector no la usa como puerta: si el bloque
 * nativo llega a devolver `{"probed": false}` con JSON en vez de `null`,
 * habrá que cambiar el lector a `probe?.takeIf { it.probed }` (ver NOTAS.md).
 *
 * Los 6 tri-estado (`dynamicRendering`, `timelineSemaphore`,
 * `imagelessFramebuffer`, `bcCompression`, `astcCompression`,
 * `etc2Compression`) son las funciones que solo la sonda nativa comprueba;
 * ETC2 es el destino de reserva de la transcodificación de texturas BC
 * ([com.nx.android.domain.TextureTranscodePolicy]) cuando no hay ASTC.
 */
data class VulkanProbeResult(
    /** La sonda dice que midió (false cuando la clave falta o no es booleana). */
    val probed: Boolean = false,
    /** La versión exacta de Vulkan (VK_API_VERSION: mayor<<22 | menor<<12 | parche); 0 = no se midió. */
    val api: Int = 0,
    /** La clase del controlador ("qualcomm", "turnip", "mali", "panvk", "xclipse", "powervr"); "" = desconocido. */
    val driver: String = "",
    /** La versión del controlador como texto (la que reporta Vulkan); "" = no se midió. */
    val driverVersion: String = "",
    /** El nombre del dispositivo Vulkan (`VkPhysicalDeviceProperties.deviceName`); "" = no se midió. */
    val deviceName: String = "",
    /** Las extensiones del dispositivo que la sonda enumeró (vacío = no se midieron). */
    val extensions: Set<String> = emptySet(),
    /** Renderizado dinámico (`VkPhysicalDeviceVulkan13Features.dynamicRendering` o la extensión en 1.1/1.2). */
    val dynamicRendering: Boolean? = null,
    /** Semáforos de línea de tiempo (`timelineSemaphore`). */
    val timelineSemaphore: Boolean? = null,
    /** Imageless framebuffers (`imagelessFramebuffer`). */
    val imagelessFramebuffer: Boolean? = null,
    /** Compresión de texturas BC (`textureCompressionBC`). */
    val bcCompression: Boolean? = null,
    /** Compresión de texturas ASTC LDR (`textureCompressionASTC_LDR`). */
    val astcCompression: Boolean? = null,
    /** Compresión de texturas ETC2 (`textureCompressionETC2`). */
    val etc2Compression: Boolean? = null,
    /** Límite de Vulkan `maxImageDimension2D`; 0 = no se midió. No se persiste en esta fase. */
    val maxImageDimension2D: Int = 0,
    /** Límite de Vulkan `maxMemoryAllocationCount`; 0 = no se midió. No se persiste en esta fase. */
    val maxMemoryAllocationCount: Int = 0,
    /** La sonda del controlador Turnip, cuando la hay (mismo formato, un nivel); null cuando no hay. */
    val turnip: VulkanProbeResult? = null,
)

/**
 * La versión de Vulkan como "mayor.menor" ("?" si no se midió): igual que
 * [DeviceCapabilities.vulkanVersionString] — el parche no se muestra, como
 * en el resto de la pantalla (una 1.3.204 se ve como "1.3").
 */
fun VulkanProbeResult.vulkanVersionString(): String = when {
    api == 0 -> "?"
    else -> "${api shr 22}.${(api shr 12) and 0x3ff}"
}

/**
 * La clase del controlador, normalizada: minúsculas y sin espacios. Solo
 * valen las clases que el propio host conoce (`gfx_vk_quirks.c`,
 * `vk_driver_kind()`); cualquier otro valor ("unknown", ausente, basura)
 * es "" = desconocido, que es la convención del modelo
 * ([DeviceCapabilities.vulkanDriverKind]).
 */
fun normalizeVulkanDriverKind(raw: String?): String {
    val v = raw?.trim()?.lowercase().orEmpty()
    return if (v in DeviceCapabilities.VULKAN_DRIVER_KINDS) v else ""
}

/**
 * El JSON de la sonda a [VulkanProbeResult], o null si no se entiende.
 *
 * Defensivo total, nunca lanza: un JSON inválido, un JSON que no es un
 * objeto, una clave ausente o un valor con el tipo equivocado dejan ese
 * campo en su neutro (null / vacío / 0 / false) y el resto se lee igual.
 * Un booleano que no es booleano es null ("no comprobado"), no false: un
 * `0` o un `"true"` en una función no es una medición, es un dato roto.
 * Lo mismo para los números: solo valen números JSON (una cadena "4096"
 * no es una medición). El `turnip` anidado se lee un solo nivel: un
 * `turnip` dentro de un `turnip` se ignora (queda en null).
 */
fun parseVulkanProbeJson(json: String?): VulkanProbeResult? {
    if (json.isNullOrBlank()) return null
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    return runCatching { parseProbeObject(root, depth = 0) }.getOrNull()
}

private fun parseProbeObject(o: JSONObject, depth: Int): VulkanProbeResult = VulkanProbeResult(
    probed = (o.opt("probed") as? Boolean) ?: false,
    api = (o.opt("api") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
    driver = normalizeVulkanDriverKind(o.opt("driver") as? String),
    driverVersion = (o.opt("driverVersion") as? String).orEmpty(),
    deviceName = (o.opt("deviceName") as? String).orEmpty(),
    extensions = o.optExtensionSet("extensions"),
    dynamicRendering = o.optTri("dynamicRendering"),
    timelineSemaphore = o.optTri("timelineSemaphore"),
    imagelessFramebuffer = o.optTri("imagelessFramebuffer"),
    bcCompression = o.optTri("bcCompression"),
    astcCompression = o.optTri("astcCompression"),
    etc2Compression = o.optTri("etc2Compression"),
    maxImageDimension2D = (o.opt("maxImageDimension2D") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
    maxMemoryAllocationCount = (o.opt("maxMemoryAllocationCount") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
    turnip = if (depth < 1) {
        (o.opt("turnip") as? JSONObject)?.let { nested ->
            runCatching { parseProbeObject(nested, depth + 1) }.getOrNull()
        }
    } else {
        null
    },
)

/** Un tri-estado del JSON: true / false, o null si la clave falta o no es booleana. */
private fun JSONObject.optTri(key: String): Boolean? {
    if (!has(key)) return null
    return opt(key) as? Boolean
}

/** Un conjunto de cadenas del JSON: solo las cadenas no vacías; cualquier otra forma es vacío. */
private fun JSONObject.optExtensionSet(key: String): Set<String> {
    val array = opt(key) as? JSONArray ?: return emptySet()
    val out = LinkedHashSet<String>()
    for (i in 0 until array.length()) {
        val s = array.opt(i) as? String
        if (!s.isNullOrBlank()) out += s
    }
    return out
}
