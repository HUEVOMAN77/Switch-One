package com.nx.android.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
        vulkanExtensionsProbed = true,
        vulkanExtensions = setOf("VK_KHR_timeline_semaphore"),
        dynamicRendering = false,
        timelineSemaphore = true,
        imagelessFramebuffer = false,
        bcCompression = true,
        astcCompression = true,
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
        assertFalse(decoded.vulkanExtensionsProbed)
        assertTrue(decoded.vulkanExtensions.isEmpty())
        assertNull(decoded.dynamicRendering)
        assertNull(decoded.timelineSemaphore)
        assertNull(decoded.imagelessFramebuffer)
        assertNull(decoded.bcCompression)
        assertNull(decoded.astcCompression)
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
}
