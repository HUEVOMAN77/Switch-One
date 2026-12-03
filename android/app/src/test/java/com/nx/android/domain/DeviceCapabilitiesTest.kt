package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El modelo de capacidades y su JSON. Ampliado por la Prioridad 2 (sonda
 * Vulkan JNI): el esquema pasa a 2, el modelo gana `vulkanDriverKind`
 * (clave JSON `"vkdrv"`) y la huella incluye los resultados de la sonda.
 * Los tests viejos quedan tal cual; los nuevos son los del final.
 */
class DeviceCapabilitiesTest {

    private val full = DeviceCapabilities(
        manufacturer = "HUAWEI",
        model = "NCO-LX3",
        hardware = "qcom",
        androidRelease = "13",
        sdkInt = 33,
        abis = listOf("arm64-v8a", "armeabi-v7a"),
        glVendor = "Qualcomm",
        glRenderer = "Adreno (TM) 642L",
        glVersion = "OpenGL ES 3.2 V@512.0",
        glMaxTextureSize = 16384,
        vulkanVersion = CompatibilityCheck.VULKAN_1_1,
        vulkanLevel = 0,
        turnipInstalled = true,
        turnipNames = listOf("Turnip Gen8 V39"),
        vulkanDriverKind = "turnip",
        vulkanExtensionsProbed = true,
        vulkanExtensions = setOf("VK_KHR_timeline_semaphore"),
        dynamicRendering = false,
        timelineSemaphore = true,
        imagelessFramebuffer = false,
        bcCompression = true,
        astcCompression = true,
        etc2Compression = true,
        totalRamBytes = 8L * 1024 * 1024 * 1024,
        freeSpaceBytes = 20L * 1024 * 1024 * 1024,
        screenWidthPx = 1080,
        screenHeightPx = 2340,
        screenDensityDpi = 480,
        probedAt = 1_700_000_000_000L,
    )

    @Test
    fun `a full round trip through json keeps every field`() {
        val decoded = DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(full))

        assertEquals(full, decoded)
    }

    @Test
    fun `decoding an empty object gives the safe defaults`() {
        val decoded = DeviceCapabilitiesJson.decode(JSONObject())

        assertEquals(DeviceCapabilities.SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals("", decoded.model)
        assertEquals(0, decoded.vulkanVersion)
        assertEquals(-1, decoded.vulkanLevel)
        assertFalse(decoded.turnipInstalled)
        assertEquals("", decoded.vulkanDriverKind)
        assertFalse(decoded.vulkanExtensionsProbed)
        assertTrue(decoded.vulkanExtensions.isEmpty())
        assertNull(decoded.dynamicRendering)
        assertNull(decoded.timelineSemaphore)
        assertNull(decoded.imagelessFramebuffer)
        assertNull(decoded.bcCompression)
        assertNull(decoded.astcCompression)
        assertNull(decoded.etc2Compression)
        assertEquals(0L, decoded.totalRamBytes)
        assertEquals(0, decoded.screenWidthPx)
        assertEquals(0L, decoded.probedAt)
    }

    @Test
    fun `garbage json decodes to empty capabilities without throwing`() {
        val decoded = DeviceCapabilitiesJson.decodeString("{not json")

        assertEquals(DeviceCapabilities(), decoded)
    }

    @Test
    fun `a stored schema version survives the round trip`() {
        val old = full.copy(schemaVersion = 0)

        assertEquals(0, DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(old)).schemaVersion)
    }

    @Test
    fun `the fingerprint changes with the phone or its drivers, not with the gl name`() {
        val base = full.fingerprint()

        assertEquals(base, full.copy(glRenderer = "Adreno (TM) 650").fingerprint())
        assertEquals(base, full.copy(totalRamBytes = 4L * 1024 * 1024 * 1024).fingerprint())
        assertEquals(base, full.copy(freeSpaceBytes = 1L).fingerprint())
        assertEquals(base, full.copy(probedAt = 0L).fingerprint())

        assertTrue(base != full.copy(model = "other").fingerprint())
        assertTrue(base != full.copy(androidRelease = "14").fingerprint())
        assertTrue(base != full.copy(vulkanVersion = CompatibilityCheck.VULKAN_1_3).fingerprint())
        assertTrue(base != full.copy(turnipNames = listOf("Turnip Gen8 V40")).fingerprint())
        assertTrue(base != full.copy(turnipInstalled = false, turnipNames = emptyList()).fingerprint())
    }

    @Test
    fun `the vulkan helpers read the version right`() {
        assertFalse(full.hasVulkan13)
        assertTrue(full.vulkanKnown)
        assertEquals("1.1", full.vulkanVersionString())

        val v13 = full.copy(vulkanVersion = CompatibilityCheck.VULKAN_1_3)
        assertTrue(v13.hasVulkan13)
        assertEquals("1.3", v13.vulkanVersionString())

        val unknown = full.copy(vulkanVersion = 0)
        assertFalse(unknown.hasVulkan13)
        assertFalse(unknown.vulkanKnown)
        assertEquals("?", unknown.vulkanVersionString())
    }

    @Test
    fun `the gpu family and the adreno generation come from the renderer`() {
        assertEquals(GpuFamily.ADRENO, full.gpuFamily)
        assertEquals(6, full.adrenoGeneration)

        val mali = full.copy(glRenderer = "Mali-G710 MC10")
        assertEquals(GpuFamily.MALI, mali.gpuFamily)
        assertEquals(0, mali.adrenoGeneration)

        val unknown = full.copy(glRenderer = "")
        assertEquals(GpuFamily.UNKNOWN, unknown.gpuFamily)
        assertEquals(0, unknown.adrenoGeneration)
    }

    @Test
    fun `arm64 is detected from the abis and an empty list means unknown`() {
        assertTrue(full.hasArm64)
        assertTrue(full.abisKnown)

        val no64 = full.copy(abis = listOf("armeabi-v7a"))
        assertFalse(no64.hasArm64)
        assertTrue(no64.abisKnown)

        val unknown = full.copy(abis = emptyList())
        assertFalse(unknown.hasArm64)
        assertFalse(unknown.abisKnown)
    }

    @Test
    fun `the screen density is dpi over 160 and zero when unread`() {
        assertEquals(3.0f, full.screenDensity, 0.001f)
        assertEquals(0f, full.copy(screenDensityDpi = 0).screenDensity, 0.001f)
    }

    @Test
    fun `toDeviceCaps carries what the old check needs`() {
        val caps = full.toDeviceCaps()

        assertEquals(CompatibilityCheck.VULKAN_1_1, caps.vulkanVersion)
        assertTrue(caps.turnipInstalled)
        assertEquals(full.totalRamBytes, caps.totalRamBytes)
        assertEquals(full.freeSpaceBytes, caps.freeSpaceBytes)
        assertTrue(caps.hasVulkan13.not())
        assertTrue(caps.vulkanKnown)
    }

    // ---- Prioridad 2: esquema 2, clase del controlador y huella de la sonda ----

    @Test
    fun `el esquema es 2`() {
        assertEquals(2, DeviceCapabilities.SCHEMA_VERSION)
        assertEquals(2, DeviceCapabilities().schemaVersion)
    }

    @Test
    fun `el json guarda y lee la clase del controlador con la clave vkdrv`() {
        val encoded = DeviceCapabilitiesJson.encode(full)
        assertEquals("turnip", encoded.getString("vkdrv"))
        assertEquals("turnip", DeviceCapabilitiesJson.decode(encoded).vulkanDriverKind)

        val qualcomm = full.copy(vulkanDriverKind = "qualcomm")
        assertEquals("qualcomm", DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(qualcomm)).vulkanDriverKind)

        val sinClase = DeviceCapabilities()
        assertEquals("", DeviceCapabilitiesJson.encode(sinClase).getString("vkdrv"))
        assertEquals("", DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(sinClase)).vulkanDriverKind)
    }

    @Test
    fun `la huella cambia con los resultados de la sonda`() {
        val base = full.fingerprint()

        // La clase del controlador: Turnip frente al controlador del sistema.
        assertTrue(base != full.copy(vulkanDriverKind = "qualcomm").fingerprint())
        assertTrue(base != full.copy(vulkanDriverKind = "").fingerprint())
        // Haber sondeado o no, aunque el resto sea igual.
        assertTrue(base != full.copy(vulkanExtensionsProbed = false).fingerprint())
        // Cada tri-estado: pasar de si a no, o de si/no a no comprobado.
        assertTrue(base != full.copy(dynamicRendering = true).fingerprint())
        assertTrue(base != full.copy(dynamicRendering = null).fingerprint())
        assertTrue(base != full.copy(timelineSemaphore = false).fingerprint())
        assertTrue(base != full.copy(timelineSemaphore = null).fingerprint())
        assertTrue(base != full.copy(imagelessFramebuffer = true).fingerprint())
        assertTrue(base != full.copy(imagelessFramebuffer = null).fingerprint())
        assertTrue(base != full.copy(bcCompression = false).fingerprint())
        assertTrue(base != full.copy(bcCompression = null).fingerprint())
        assertTrue(base != full.copy(astcCompression = false).fingerprint())
        assertTrue(base != full.copy(astcCompression = null).fingerprint())
        assertTrue(base != full.copy(etc2Compression = false).fingerprint())
        assertTrue(base != full.copy(etc2Compression = null).fingerprint())
        // El conjunto de extensiones: una más, una menos, otro orden no.
        assertTrue(base != full.copy(vulkanExtensions = setOf("VK_KHR_timeline_semaphore", "VK_KHR_dynamic_rendering")).fingerprint())
        assertTrue(base != full.copy(vulkanExtensions = emptySet()).fingerprint())
        assertEquals(base, full.copy(vulkanExtensions = setOf("VK_KHR_timeline_semaphore")).fingerprint())
    }

    @Test
    fun `la huella no cambia cuando solo cambia la fecha del sondeo`() {
        val base = full.fingerprint()

        assertEquals(base, full.copy(probedAt = 0L).fingerprint())
        assertEquals(base, full.copy(probedAt = 1_700_000_000_001L).fingerprint())
    }

    @Test
    fun `el tri-estado se guarda como -1 0 1`() {
        val nulo = full.copy(dynamicRendering = null)
        assertEquals(-1, DeviceCapabilitiesJson.encode(nulo).getInt("dyn"))
        assertNull(DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(nulo)).dynamicRendering)

        val no = full.copy(dynamicRendering = false)
        assertEquals(0, DeviceCapabilitiesJson.encode(no).getInt("dyn"))
        assertEquals(false, DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(no)).dynamicRendering)

        val si = full.copy(dynamicRendering = true)
        assertEquals(1, DeviceCapabilitiesJson.encode(si).getInt("dyn"))
        assertEquals(true, DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(si)).dynamicRendering)

        assertEquals(false, DeviceCapabilitiesJson.decode(JSONObject().put("dyn", 0)).dynamicRendering)
        assertEquals(true, DeviceCapabilitiesJson.decode(JSONObject().put("dyn", 1)).dynamicRendering)
        assertNull(DeviceCapabilitiesJson.decode(JSONObject().put("dyn", -1)).dynamicRendering)
        assertNull(DeviceCapabilitiesJson.decode(JSONObject().put("dyn", 7)).dynamicRendering)
    }

    @Test
    fun `un json viejo de esquema 1 sin campos de sonda se lee con valores seguros`() {
        val viejo = JSONObject()
            .put("v", 1)
            .put("mf", "HUAWEI")
            .put("mo", "NCO-LX3")
            .put("hw", "qcom")
            .put("ar", "13")
            .put("sdk", 33)
            .put("abis", org.json.JSONArray(listOf("arm64-v8a")))
            .put("vk", CompatibilityCheck.VULKAN_1_1)
            .put("vkl", 0)
            .put("turnip", true)
            .put("tnames", org.json.JSONArray(listOf("Turnip Gen8 V39")))
            .put("ram", 8L * 1024 * 1024 * 1024)
            .put("free", 20L * 1024 * 1024 * 1024)
            .put("sw", 1080)
            .put("sh", 2340)
            .put("dpi", 480)
            .put("at", 1_700_000_000_000L)

        val decoded = DeviceCapabilitiesJson.decode(viejo)

        // La versión guardada es la vieja: el Store la nota y vuelve a sondear.
        assertEquals(1, decoded.schemaVersion)
        assertTrue(decoded.schemaVersion != DeviceCapabilities.SCHEMA_VERSION)
        // Lo del teléfono se guarda; lo de la sonda queda en seguro.
        assertEquals("NCO-LX3", decoded.model)
        assertEquals(CompatibilityCheck.VULKAN_1_1, decoded.vulkanVersion)
        assertTrue(decoded.turnipInstalled)
        assertEquals("", decoded.vulkanDriverKind)
        assertFalse(decoded.vulkanExtensionsProbed)
        assertTrue(decoded.vulkanExtensions.isEmpty())
        assertNull(decoded.dynamicRendering)
        assertNull(decoded.timelineSemaphore)
        assertNull(decoded.imagelessFramebuffer)
        assertNull(decoded.bcCompression)
        assertNull(decoded.astcCompression)
        assertNull(decoded.etc2Compression)
    }

    @Test
    fun `un json viejo con los campos de sonda en neutro tambien se lee con valores seguros`() {
        val viejo = JSONObject()
            .put("v", 1)
            .put("mo", "NCO-LX3")
            .put("vxp", false)
            .put("vx", org.json.JSONArray())
            .put("dyn", -1)
            .put("tl", -1)
            .put("img", -1)
            .put("bc", -1)
            .put("astc", -1)
            .put("etc2", -1)

        val decoded = DeviceCapabilitiesJson.decode(viejo)

        assertEquals(1, decoded.schemaVersion)
        assertEquals("", decoded.vulkanDriverKind)
        assertFalse(decoded.vulkanExtensionsProbed)
        assertTrue(decoded.vulkanExtensions.isEmpty())
        assertNull(decoded.dynamicRendering)
        assertNull(decoded.timelineSemaphore)
        assertNull(decoded.imagelessFramebuffer)
        assertNull(decoded.bcCompression)
        assertNull(decoded.astcCompression)
        assertNull(decoded.etc2Compression)
    }

    @Test
    fun `el tri-estado etc2 se guarda como -1 0 1 con la clave etc2`() {
        val nulo = full.copy(etc2Compression = null)
        assertEquals(-1, DeviceCapabilitiesJson.encode(nulo).getInt("etc2"))
        assertNull(DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(nulo)).etc2Compression)

        val no = full.copy(etc2Compression = false)
        assertEquals(0, DeviceCapabilitiesJson.encode(no).getInt("etc2"))
        assertEquals(false, DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(no)).etc2Compression)

        val si = full.copy(etc2Compression = true)
        assertEquals(1, DeviceCapabilitiesJson.encode(si).getInt("etc2"))
        assertEquals(true, DeviceCapabilitiesJson.decode(DeviceCapabilitiesJson.encode(si)).etc2Compression)
    }
}
