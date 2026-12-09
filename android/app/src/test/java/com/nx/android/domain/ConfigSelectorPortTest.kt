// Ruta en el repo: android/app/src/test/java/com/nx/android/domain/ConfigSelectorPortTest.kt
package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El auto-perfil de porteo (ítem 3 de rendimiento): [ConfigSelector.portProfile].
 *
 * Puro Kotlin, sin Android: corre en la JVM, como [ConfigSelectorTest].
 * Cada caso fija las entradas y la salida entera (controlador, alias,
 * multihilo, poca memoria, preajuste con resolución y razones): la decisión
 * es reproducible y la pantalla la muestra tal cual.
 */
class ConfigSelectorPortTest {

    private val turnip = ConfigSelector.PortTurnipDriver(
        label = "Turnip Gen8 V39",
        libraryPath = "/data/user/0/com.nx.android/files/drivers/Turnip_Gen8_V39/libvulkan_freedreno.so",
    )

    /** Un teléfono como el de Edward: Adreno 642L, Vulkan 1.1, 8 GB, 8 núcleos, 1080x2400. */
    private fun nova10Input() = ConfigSelector.PortInput(
        gpuFamily = GpuFamily.ADRENO,
        vulkanVersion = CompatibilityCheck.VULKAN_1_1,
        memory = MemorySnapshot(
            availRamBytes = 4 * GB,
            totalRamBytes = 8 * GB,
            freeSpaceBytes = 20 * GB,
        ),
        cpuCores = 8,
        screenWidthPx = 1080,
        screenHeightPx = 2400,
    )

    @Test
    fun `a game that needs Vulkan 1_3 packs the installed Turnip on a 1_1 phone`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                profileRequiresVulkan13 = true,
                turnipDrivers = listOf(turnip),
            )
        )

        assertEquals(ConfigSelector.PortDriver.TURNIP, decision.driver)
        assertEquals(turnip.libraryPath, decision.driverLibraryPath)
        assertEquals(turnip.label, decision.driverLabel)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.REQUIRES_VULKAN13))
        // El Turnip elegido cuenta como Vulkan 1.3 para este juego: el
        // selector ya no baja el preajuste por Vulkan 1.1.
        assertEquals(GameProfilePreset.QUALITY, decision.runtime.preset)
        assertEquals(100, decision.runtime.resolutionPercent)
        assertFalse(decision.runtime.reasons.contains(ConfigSelector.Reason.VULKAN_11))
    }

    @Test
    fun `a game that needs Vulkan 1_3 without an installed Turnip stays Auto and says so`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(profileRequiresVulkan13 = true)
        )

        assertEquals(ConfigSelector.PortDriver.AUTO, decision.driver)
        assertEquals("", decision.driverLibraryPath)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.NO_TURNIP_INSTALLED))
        // Sin Turnip, el selector baja un paso por Vulkan 1.1 (de Calidad a
        // Equilibrado), no al suelo: nada más frena a este juego.
        assertEquals(GameProfilePreset.BALANCED, decision.runtime.preset)
        assertEquals(85, decision.runtime.resolutionPercent)
        assertTrue(decision.runtime.reasons.contains(ConfigSelector.Reason.VULKAN_11))
    }

    @Test
    fun `a phone whose own driver is Vulkan 1_3 uses the system driver even when the profile asks for it`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                vulkanVersion = CompatibilityCheck.VULKAN_1_3,
                profileRequiresVulkan13 = true,
                turnipDrivers = listOf(turnip),
            )
        )

        assertEquals(ConfigSelector.PortDriver.SYSTEM, decision.driver)
        assertEquals("", decision.driverLibraryPath)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.VULKAN_13_SYSTEM))
        assertEquals(GameProfilePreset.QUALITY, decision.runtime.preset)
    }

    @Test
    fun `a probe that proves the system driver cannot run the host packs Turnip`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                vulkanProbed = true,
                dynamicRendering = false,
                imagelessFramebuffer = false,
                turnipDrivers = listOf(turnip),
            )
        )

        assertEquals(ConfigSelector.PortDriver.TURNIP, decision.driver)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.PROBE_NO_DYNAMIC_RENDERING))
    }

    @Test
    fun `an unprobed phone never packs Turnip on a guess`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                vulkanProbed = false,
                dynamicRendering = null,
                imagelessFramebuffer = null,
                turnipDrivers = listOf(turnip),
            )
        )

        // Sin sonda no hay prueba: Auto, y el selector baja por Vulkan 1.1.
        assertEquals(ConfigSelector.PortDriver.AUTO, decision.driver)
        assertFalse(decision.reasons.contains(ConfigSelector.PortReason.PROBE_NO_DYNAMIC_RENDERING))
        assertTrue(decision.runtime.reasons.contains(ConfigSelector.Reason.VULKAN_11))
    }

    @Test
    fun `Turnip cannot help a Mali phone that needs Vulkan 1_3`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                gpuFamily = GpuFamily.MALI,
                profileRequiresVulkan13 = true,
                turnipDrivers = listOf(turnip),
            )
        )

        assertEquals(ConfigSelector.PortDriver.AUTO, decision.driver)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.NO_TURNIP_FOR_GPU))
    }

    @Test
    fun `multithread replay is on with 8 cores and 8 GB, off with 4 cores`() {
        val strong = ConfigSelector.portProfile(nova10Input())
        assertTrue(strong.mtReplay)
        assertTrue(strong.reasons.contains(ConfigSelector.PortReason.MT_CORES))

        val weak = ConfigSelector.portProfile(nova10Input().copy(cpuCores = 4))
        assertFalse(weak.mtReplay)
        assertTrue(weak.reasons.contains(ConfigSelector.PortReason.MT_OFF_NO_SIGNAL))
    }

    @Test
    fun `multithread replay is off when the cores or the RAM cannot be read`() {
        val unknown = ConfigSelector.portProfile(nova10Input().copy(cpuCores = 0))
        assertFalse(unknown.mtReplay)

        val noRam = ConfigSelector.portProfile(
            nova10Input().copy(memory = MemorySnapshot(totalRamBytes = 0L))
        )
        assertFalse(noRam.mtReplay)
    }

    @Test
    fun `the alias headroom is always Auto, whatever the hardware says`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(profileRequiresVulkan13 = true, turnipDrivers = listOf(turnip))
        )

        assertEquals(ALIAS_AUTO, decision.aliasHeadroom)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.ALIAS_AUTO_PORTER))
    }

    @Test
    fun `low memory turns the low memory mode on`() {
        val decision = ConfigSelector.portProfile(
            nova10Input().copy(
                memory = MemorySnapshot(
                    availRamBytes = 512 * MB,
                    totalRamBytes = 8 * GB,
                    freeSpaceBytes = 20 * GB,
                )
            )
        )

        assertTrue(decision.lowMem)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.LOW_MEMORY))
        assertTrue(decision.runtime.reasons.contains(ConfigSelector.Reason.LOW_MEMORY))
    }

    @Test
    fun `the same inputs always give the same port decision`() {
        val input = nova10Input().copy(
            profileRequiresVulkan13 = true,
            turnipDrivers = listOf(turnip),
        )

        assertEquals(ConfigSelector.portProfile(input), ConfigSelector.portProfile(input))
        assertEquals(
            ConfigSelector.portProfile(input).reasons,
            ConfigSelector.portProfile(input).reasons,
        )
    }

    // ---- Transcodificación automática (teléfonos sin BC) ----

    /** Un teléfono Mali sin BC (como un Helio G99): la misma RAM y núcleos que el Nova 10. */
    private fun maliInput() = nova10Input().copy(
        gpuFamily = GpuFamily.MALI,
        vulkanVersion = CompatibilityCheck.VULKAN_1_3,
        bcCompression = false,
        astcCompression = true,
        etc2Compression = true,
        profileGraphics = "nvn",
    )

    @Test
    fun `a Mali phone without BC transcodes automatically and says so`() {
        val decision = ConfigSelector.portProfile(maliInput())

        assertTrue(decision.textureTranscode)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.TEX_AUTO_ON))
    }

    @Test
    fun `a Mali phone with only ASTC still transcodes the BC7 family`() {
        val decision = ConfigSelector.portProfile(
            maliInput().copy(etc2Compression = false)
        )

        assertTrue(decision.textureTranscode)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.TEX_AUTO_ON))
    }

    @Test
    fun `a Mali phone with only ETC2 still transcodes the BC1-BC5 family`() {
        val decision = ConfigSelector.portProfile(
            maliInput().copy(astcCompression = false)
        )

        assertTrue(decision.textureTranscode)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.TEX_AUTO_ON))
    }

    @Test
    fun `a phone with native BC never transcodes`() {
        val decision = ConfigSelector.portProfile(
            maliInput().copy(bcCompression = true)
        )

        assertFalse(decision.textureTranscode)
        assertFalse(decision.reasons.contains(ConfigSelector.PortReason.TEX_AUTO_ON))
        assertFalse(decision.reasons.contains(ConfigSelector.PortReason.TEX_OFF_UNKNOWN))
        assertFalse(decision.reasons.contains(ConfigSelector.PortReason.TEX_OFF_NO_TARGET))
    }

    @Test
    fun `an unmeasured phone does not transcode on a guess`() {
        val decision = ConfigSelector.portProfile(nova10Input())

        assertFalse(decision.textureTranscode)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.TEX_OFF_UNKNOWN))
    }

    @Test
    fun `a phone without BC and without any destination stays on the CPU decode`() {
        val decision = ConfigSelector.portProfile(
            maliInput().copy(astcCompression = false, etc2Compression = false)
        )

        assertFalse(decision.textureTranscode)
        assertTrue(decision.reasons.contains(ConfigSelector.PortReason.TEX_OFF_NO_TARGET))
    }

    @Test
    fun `an OpenGL game never transcodes, even on a phone without BC`() {
        val decision = ConfigSelector.portProfile(
            maliInput().copy(profileGraphics = "gl")
        )

        assertFalse(decision.textureTranscode)
        assertFalse(decision.reasons.contains(ConfigSelector.PortReason.TEX_AUTO_ON))
    }

    private companion object {
        const val MB = 1024L * 1024
        const val GB = 1024L * 1024 * 1024
    }
}
