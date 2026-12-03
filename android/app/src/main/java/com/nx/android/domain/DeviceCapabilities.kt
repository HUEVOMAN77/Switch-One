// Ruta en el repo: android/app/src/main/java/com/nx/android/domain/DeviceCapabilities.kt
package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * Lo que este teléfono tiene (Fase 2): el modelo, la versión de Android, la
 * ABI, la GPU, la versión de Vulkan, la memoria, la pantalla y, cuando se
 * pudo comprobar, las extensiones y funciones de Vulkan que el host necesita.
 *
 * Qué se puede leer desde la app sin código nativo nuevo, y qué no (verificado,
 * no inventado; el detalle está en NOTAS.md):
 *
 * - SÍ desde Kotlin: el modelo y la versión de Android (`Build`), las ABI
 *   (`Build.SUPPORTED_ABIS`), la RAM (`ActivityManager`), el espacio libre, la
 *   resolución y la densidad de pantalla (`DisplayMetrics`), la versión de
 *   Vulkan (`PackageManager.FEATURE_VULKAN_HARDWARE_VERSION`, 1.1 o 1.3: es la
 *   forma oficial sin abrir un contexto de Vulkan), si hay un Turnip instalado
 *   (`Drivers.list`), y la GPU (`GL_RENDERER` / `GL_VENDOR` por EGL con un
 *   contexto pbuffer, `GlRendererProbe`: GLES, no Vulkan, pero el nombre de la
 *   GPU es el mismo).
 * - NO desde Kotlin: las extensiones de Vulkan (`VK_KHR_dynamic_rendering`,
 *   `VK_KHR_timeline_semaphore`, ...), las funciones (`dynamicRendering`,
 *   `textureCompressionBC`, ...) y los límites y formatos de Vulkan
 *   (`maxImageDimension2D`, ...). No hay API pública de Java para enumerarlas:
 *   hay que llamar a `libvulkan.so` por JNI (`vkEnumerateDeviceExtension-
 *   Properties`, `vkGetPhysicalDeviceFeatures2`, `vkGetPhysicalDevice-
 *   Properties`). Esa sonda existe ahora (`Native.probeVulkanCaps()` →
 *   [com.nx.android.data.VulkanProbeResult], la declaración la pone el
 *   bloque nativo): cuando corre, llena los campos de abajo; cuando no
 *   corre (o no puede), quedan en `null` (o vacíos), y `null` significa
 *   "no comprobado", nunca "no lo tiene". El
 *   chequeo ([DeviceCapabilityCheck]) trata lo no comprobado como "no se
 *   sabe" (nota, veredicto con limitaciones como mucho), nunca como un
 *   veredicto de "no compatible".
 * - La sonda mide también los límites (`maxImageDimension2D`, ...) y la
 *   versión exacta del controlador, pero el modelo NO tiene campos para
 *   ellos en esta fase: se parsean y quedan disponibles, no se persisten
 *   (ver NOTAS.md). La versión de Vulkan sí se afina: cuando la sonda
 *   corre, `vulkanVersion` es la versión exacta que midió (1.2 incluida);
 *   si no, sigue siendo la gruesa de PackageManager (1.1 o 1.3).
 *
 * Lo que sí se puede inferir sin sonda, y el chequeo lo hace: en un teléfono
 * con Vulkan 1.3, el renderizado dinámico y los imageless framebuffers son
 * funciones del núcleo (el host mismo los lee de `VkPhysicalDeviceVulkan13-
 * Features`); en uno con Vulkan 1.1, el host activa las extensiones 1.2/1.3
 * cuando el controlador las trae (`gfx_vk_core.c`: "A Vulkan 1.1 or 1.2
 * device ... has what the replay uses from 1.2 / 1.3 as extensions"), así que
 * sin sonda no se puede afirmar ni negar: queda "no comprobado".
 *
 * Privacidad: esto es solo hardware y versiones (modelo, Android, GPU,
 * Vulkan, RAM, pantalla). No se guarda nada personal: ni claves, ni rutas
 * completas de juegos, ni archivos del jugador. Tampoco se envía a Internet:
 * la sonda y la caché son locales.
 *
 * Puro Kotlin, sin Android, salvo los valores que lee el lector: el modelo,
 * su JSON y su huella se prueban en la JVM.
 */
data class DeviceCapabilities(
    /** La versión del esquema del JSON guardado (2). Otra versión = volver a sondear. Una caché de esquema 1 (sin sonda) se vuelve a sondear una vez y nunca se reutiliza como si tuviera sonda. */
    val schemaVersion: Int = SCHEMA_VERSION,
    // ---- El teléfono (Build) ----
    val manufacturer: String = "",
    val model: String = "",
    val hardware: String = "", // Build.HARDWARE (la placa/SoC, p. ej. "qcom")
    val androidRelease: String = "",
    val sdkInt: Int = 0,
    val abis: List<String> = emptyList(), // Build.SUPPORTED_ABIS
    // ---- La GPU (sonda GLES, sin JNI) ----
    val glVendor: String = "",
    val glRenderer: String = "",
    val glVersion: String = "",
    val glMaxTextureSize: Int = 0, // límite GLES, no de Vulkan: solo orientativo
    // ---- Vulkan (PackageManager + Turnip instalado) ----
    val vulkanVersion: Int = 0, // 0 = no se pudo leer; si no, la versión exacta de la sonda (1.1, 1.2, 1.3.x) o la gruesa de PackageManager (0x00401000 = 1.1, 0x00403000 = 1.3)
    val vulkanLevel: Int = -1, // FEATURE_VULKAN_HARDWARE_LEVEL: -1 = no se sabe, 0 o 1
    val turnipInstalled: Boolean = false,
    val turnipNames: List<String> = emptyList(), // etiquetas ("Turnip Gen8 V39"), sin rutas
    // ---- Vulkan, solo con sonda nativa (null = no comprobado) ----
    val vulkanExtensionsProbed: Boolean = false,
    val vulkanExtensions: Set<String> = emptySet(),
    val dynamicRendering: Boolean? = null,
    val timelineSemaphore: Boolean? = null,
    val imagelessFramebuffer: Boolean? = null,
    val bcCompression: Boolean? = null,
    val astcCompression: Boolean? = null,
    val etc2Compression: Boolean? = null,
    // ---- Vulkan, solo con sonda nativa: la clase del controlador ----
    /** La clase del controlador Vulkan activo ("qualcomm", "turnip", "mali", "panvk", "xclipse", "powervr"); "" = desconocido. Solo con sonda nativa: distingue el controlador del fabricante de un Turnip, que `turnipInstalled` (hay un Turnip instalado) no distingue. */
    val vulkanDriverKind: String = "",
    // ---- Memoria y pantalla ----
    val totalRamBytes: Long = 0L,
    val freeSpaceBytes: Long = 0L,
    val screenWidthPx: Int = 0,
    val screenHeightPx: Int = 0,
    val screenDensityDpi: Int = 0,
    /** Cuándo se sondeó por última vez (milisegundos desde la época; 0 = nunca). */
    val probedAt: Long = 0L,
) {

    companion object {
        const val SCHEMA_VERSION = 2

        /**
         * Las clases de controlador Vulkan que el propio host conoce
         * (`gfx_vk_quirks.c`, `vk_driver_kind()`). Es el único sitio donde
         * vive la lista: la sonda la usa para normalizar y el JSON para
         * validar lo que lee de la caché.
         */
        val VULKAN_DRIVER_KINDS = setOf(
            "qualcomm", "turnip", "mali", "panvk", "xclipse", "powervr",
        )

        /** Poca RAM para un port de Switch (la misma que el chequeo de la Fase 1). */
        const val LOW_RAM_BYTES = CompatibilityCheck.LOW_RAM_BYTES
    }

    /** La familia de la GPU, por el nombre del controlador GLES. */
    val gpuFamily: GpuFamily get() = GpuFamily.fromRenderer(glRenderer)

    /** La generación de un Adreno (6, 7, 8...), 0 si no es Adreno o no se leyó. */
    val adrenoGeneration: Int get() = GpuFamily.adrenoGeneration(glRenderer)

    /** El sistema mismo tiene Vulkan 1.3 (sin Turnip). */
    val hasVulkan13: Boolean get() = vulkanVersion >= CompatibilityCheck.VULKAN_1_3

    /** Se pudo leer alguna versión de Vulkan (1.1, 1.2 o 1.3). */
    val vulkanKnown: Boolean get() = vulkanVersion != 0

    /** La versión de Vulkan en texto ("1.1", "1.3", "?"). */
    fun vulkanVersionString(): String = when {
        vulkanVersion == 0 -> "?"
        else -> "${vulkanVersion shr 22}.${(vulkanVersion shr 12) and 0x3ff}"
    }

    /** El teléfono es de 64 bits (arm64-v8a entre sus ABI). */
    val hasArm64: Boolean get() = "arm64-v8a" in abis

    /** Se leyeron las ABI (lista vacía = no se sabe, no "es de 32 bits"). */
    val abisKnown: Boolean get() = abis.isNotEmpty()

    /** La densidad de pantalla en factor (160 dpi = 1.0); 0 cuando no se leyó. */
    val screenDensity: Float get() = if (screenDensityDpi > 0) screenDensityDpi / 160f else 0f

    /**
     * La huella del teléfono y su controlador: lo que, si cambia, invalida la
     * caché (com.nx.android.data.DeviceCapabilitiesStore). Son solo campos
     * baratos (Build, PackageManager y la lista de Turnip) más los
     * resultados de la sonda Vulkan: si sondeó, la clase del controlador,
     * los 6 tri-estado y un hash barato del conjunto de extensiones
     * ordenado. La GPU GLES no entra porque leerla es la sonda cara que la
     * caché evita; un cambio de controlador del sistema sin cambio de
     * Android SÍ invalida ahora la caché (la sonda lo nota: cambian las
     * extensiones o la clase del controlador), siempre que la sonda corra.
     *
     * El hash es el `hashCode()` de la lista de extensiones ordenada y unida
     * por comas: determinista en la JVM y barato, y la huella no crece con
     * el número de extensiones (una lista de 100 extensiones son ~2 KB que
     * aquí son 8 caracteres). Una colisión de hash solo dejaría una caché
     * vieja hasta el próximo `refresh()`: nunca un veredicto roto, porque
     * la caché guarda los valores, no la huella.
     *
     * Ojo: como la huella incluye la sonda, quien la compare tiene que
     * sondear también ([com.nx.android.data.DeviceCapsReader.readIdentity]
     * corre la sonda Vulkan, no la GLES). Si no lo hiciera, la caché no
     * acertaría nunca y se volvería a sondear en cada lectura.
     */
    fun fingerprint(): String = listOf(
        manufacturer, model, androidRelease, sdkInt.toString(),
        vulkanVersion.toString(16), turnipNames.joinToString(","),
        vulkanExtensionsProbed.toString(), vulkanDriverKind,
        triChar(dynamicRendering), triChar(timelineSemaphore),
        triChar(imagelessFramebuffer), triChar(bcCompression),
        triChar(astcCompression), triChar(etc2Compression),
        vulkanExtensions.sorted().joinToString(",").hashCode().toString(16),
    ).joinToString("|")

    /** Un tri-estado como un carácter para la huella: "-" = no comprobado, "0" = no, "1" = sí. */
    private fun triChar(value: Boolean?): String = when (value) {
        null -> "-"
        false -> "0"
        true -> "1"
    }

    /** Lo que el chequeo viejo (Fase 1) necesita: la misma lectura, sin volver a sondear. */
    fun toDeviceCaps(): CompatibilityCheck.DeviceCaps = CompatibilityCheck.DeviceCaps(
        vulkanVersion = vulkanVersion,
        turnipInstalled = turnipInstalled,
        totalRamBytes = totalRamBytes,
        freeSpaceBytes = freeSpaceBytes,
    )
}

/**
 * Las capacidades en JSON (lo que guarda la caché). Como en la Fase 1: cada
 * clave que falte lee su valor seguro (vacío / 0 / null = no comprobado), así
 * que un guardado viejo o incompleto nunca deja capacidades rotas. Un JSON
 * que no se entiende entero devuelve las capacidades vacías.
 */
object DeviceCapabilitiesJson {

    fun encode(c: DeviceCapabilities): JSONObject = JSONObject()
        .put("v", c.schemaVersion)
        .put("mf", c.manufacturer)
        .put("mo", c.model)
        .put("hw", c.hardware)
        .put("ar", c.androidRelease)
        .put("sdk", c.sdkInt)
        .put("abis", JSONArray(c.abis))
        .put("glv", c.glVendor)
        .put("glr", c.glRenderer)
        .put("glver", c.glVersion)
        .put("glmax", c.glMaxTextureSize)
        .put("vk", c.vulkanVersion)
        .put("vkl", c.vulkanLevel)
        .put("turnip", c.turnipInstalled)
        .put("tnames", JSONArray(c.turnipNames))
        .put("vxp", c.vulkanExtensionsProbed)
        .put("vx", JSONArray(c.vulkanExtensions.toList()))
        .put("dyn", tri(c.dynamicRendering))
        .put("tl", tri(c.timelineSemaphore))
        .put("img", tri(c.imagelessFramebuffer))
        .put("bc", tri(c.bcCompression))
        .put("astc", tri(c.astcCompression))
        .put("etc2", tri(c.etc2Compression))
        .put("vkdrv", c.vulkanDriverKind)
        .put("ram", c.totalRamBytes)
        .put("free", c.freeSpaceBytes)
        .put("sw", c.screenWidthPx)
        .put("sh", c.screenHeightPx)
        .put("dpi", c.screenDensityDpi)
        .put("at", c.probedAt)

    /** Un booleano que puede no saberse: -1 = no comprobado, 0 = no, 1 = sí. */
    private fun tri(value: Boolean?): Int = when (value) {
        null -> -1
        false -> 0
        true -> 1
    }

    private fun untri(value: Int): Boolean? = when (value) {
        0 -> false
        1 -> true
        else -> null
    }

    fun decode(o: JSONObject): DeviceCapabilities = try {
        DeviceCapabilities(
            schemaVersion = o.optInt("v", DeviceCapabilities.SCHEMA_VERSION),
            manufacturer = o.optString("mf", ""),
            model = o.optString("mo", ""),
            hardware = o.optString("hw", ""),
            androidRelease = o.optString("ar", ""),
            sdkInt = o.optInt("sdk", 0),
            abis = o.optJSONArray("abis")?.toStringList() ?: emptyList(),
            glVendor = o.optString("glv", ""),
            glRenderer = o.optString("glr", ""),
            glVersion = o.optString("glver", ""),
            glMaxTextureSize = o.optInt("glmax", 0),
            vulkanVersion = o.optInt("vk", 0),
            vulkanLevel = o.optInt("vkl", -1),
            turnipInstalled = o.optBoolean("turnip", false),
            turnipNames = o.optJSONArray("tnames")?.toStringList() ?: emptyList(),
            vulkanExtensionsProbed = o.optBoolean("vxp", false),
            vulkanExtensions = o.optJSONArray("vx")?.toStringList()?.toSet() ?: emptySet(),
            dynamicRendering = if (o.has("dyn")) untri(o.optInt("dyn", -1)) else null,
            timelineSemaphore = if (o.has("tl")) untri(o.optInt("tl", -1)) else null,
            imagelessFramebuffer = if (o.has("img")) untri(o.optInt("img", -1)) else null,
            bcCompression = if (o.has("bc")) untri(o.optInt("bc", -1)) else null,
            astcCompression = if (o.has("astc")) untri(o.optInt("astc", -1)) else null,
            etc2Compression = if (o.has("etc2")) untri(o.optInt("etc2", -1)) else null,
            // Una caché vieja (esquema 1) no trae "vkdrv": queda en "" =
            // desconocido, y el esquema 1 ya la invalida de todas formas.
            // Un valor que no sea una clase conocida no se guarda.
            vulkanDriverKind = o.optString("vkdrv", "").let {
                if (it in DeviceCapabilities.VULKAN_DRIVER_KINDS) it else ""
            },
            totalRamBytes = o.optLong("ram", 0L),
            freeSpaceBytes = o.optLong("free", 0L),
            screenWidthPx = o.optInt("sw", 0),
            screenHeightPx = o.optInt("sh", 0),
            screenDensityDpi = o.optInt("dpi", 0),
            probedAt = o.optLong("at", 0L),
        )
    } catch (_: Exception) {
        DeviceCapabilities()
    }

    fun decodeString(jsonString: String): DeviceCapabilities {
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return DeviceCapabilities()
        return decode(root)
    }

    private fun JSONArray.toStringList(): List<String> {
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val s = optString(i, "")
            if (s.isNotEmpty()) out += s
        }
        return out
    }
}
