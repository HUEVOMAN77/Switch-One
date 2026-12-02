package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigSelectorTest {

    @Test
    fun `the PDF example - Adreno Vulkan 1_1 and low memory - is Compatibility 75 percent 30 FPS FIFO shaders on advanced off`() {
        val decision = ConfigSelector.select(ConfigSelector.Input(
            gpuFamily = GpuFamily.ADRENO,
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
            turnipAvailable = false,
            memory = MemorySnapshot(
                availRamBytes = 512 * MB,
                totalRamBytes = 8 * GB,
                freeSpaceBytes = 20 * GB,
            ),
            screenWidthPx = 1080,
            screenHeightPx = 2400,
        ))

        assertEquals(GameProfilePreset.COMPATIBILITY, decision.preset)
        assertEquals(75, decision.resolutionPercent)
        assertEquals(30, decision.fpsLimit)
        assertEquals(ConfigSelector.Presentation.FIFO, decision.presentation)
        assertTrue(decision.shaderCache)
        assertEquals(false, decision.advancedFeatures)
        assertEquals(
            listOf(ConfigSelector.Reason.VULKAN_11, ConfigSelector.Reason.LOW_MEMORY),
            decision.reasons,
        )
    }

    @Test
    fun `the same inputs always give the same decision`() {
        val input = ConfigSelector.Input(
            gpuFamily = GpuFamily.ADRENO,
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
            memory = MemorySnapshot(availRamBytes = 512 * MB, totalRamBytes = 8 * GB),
            screenWidthPx = 1080,
            screenHeightPx = 2400,
        )

        assertEquals(ConfigSelector.select(input), ConfigSelector.select(input))
        assertEquals(
            ConfigSelector.select(input).reasons,
            ConfigSelector.select(input).reasons,
        )
    }

    @Test
    fun `a strong phone with nothing holding it back is Quality 100 percent no FPS limit Immediate advanced on`() {
        val decision = ConfigSelector.select(strongInput())

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertEquals(100, decision.resolutionPercent)
        assertEquals(0, decision.fpsLimit)
        assertEquals(ConfigSelector.Presentation.IMMEDIATE, decision.presentation)
        assertTrue(decision.shaderCache)
        assertTrue(decision.advancedFeatures)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `Vulkan 1_1 alone drops one step to Balanced`() {
        val decision = ConfigSelector.select(strongInput().copy(
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(85, decision.resolutionPercent)
        assertEquals(60, decision.fpsLimit)
        assertEquals(ConfigSelector.Presentation.MAILBOX, decision.presentation)
        assertTrue(decision.shaderCache)
        assertEquals(false, decision.advancedFeatures)
        assertEquals(listOf(ConfigSelector.Reason.VULKAN_11), decision.reasons)
    }

    @Test
    fun `a Turnip removes the Vulkan 1_1 pressure`() {
        val decision = ConfigSelector.select(strongInput().copy(
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
            turnipAvailable = true,
        ))

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `an unread Vulkan version is cautious and drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(vulkanVersion = 0))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.UNKNOWN_VULKAN), decision.reasons)
    }

    @Test
    fun `little free RAM drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            memory = MemorySnapshot(
                availRamBytes = 512 * MB,
                totalRamBytes = 8 * GB,
                freeSpaceBytes = 20 * GB,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.LOW_MEMORY), decision.reasons)
    }

    @Test
    fun `free RAM exactly at 1 GB does not press`() {
        val decision = ConfigSelector.select(strongInput().copy(
            memory = MemorySnapshot(
                availRamBytes = 1 * GB,
                totalRamBytes = 8 * GB,
                freeSpaceBytes = 20 * GB,
            ),
        ))

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `little total RAM drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            memory = MemorySnapshot(
                availRamBytes = 4 * GB,
                totalRamBytes = 3 * GB,
                freeSpaceBytes = 20 * GB,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.LOW_MEMORY), decision.reasons)
    }

    @Test
    fun `little free space drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            memory = MemorySnapshot(
                availRamBytes = 4 * GB,
                totalRamBytes = 8 * GB,
                freeSpaceBytes = 256 * MB,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.LOW_MEMORY), decision.reasons)
    }

    @Test
    fun `Android flagging low memory drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            memory = MemorySnapshot(
                availRamBytes = 4 * GB,
                totalRamBytes = 8 * GB,
                freeSpaceBytes = 20 * GB,
                lowMemory = true,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.LOW_MEMORY), decision.reasons)
    }

    @Test
    fun `unread memory presses nothing`() {
        val decision = ConfigSelector.select(strongInput().copy(memory = MemorySnapshot()))

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `a big screen drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            screenWidthPx = 1440,
            screenHeightPx = 3120,
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.BIG_SCREEN), decision.reasons)
    }

    @Test
    fun `a 1080p screen and exactly 3 million pixels press nothing`() {
        val phone = ConfigSelector.select(strongInput().copy(
            screenWidthPx = 1080,
            screenHeightPx = 2400,
        ))
        assertEquals(GameProfilePreset.QUALITY, phone.preset)
        assertTrue(phone.reasons.isEmpty())

        val boundary = ConfigSelector.select(strongInput().copy(
            screenWidthPx = 1500,
            screenHeightPx = 2000,
        ))
        assertEquals(GameProfilePreset.QUALITY, boundary.preset)
        assertTrue(boundary.reasons.isEmpty())
    }

    @Test
    fun `an unread screen presses nothing`() {
        val decision = ConfigSelector.select(strongInput().copy(
            screenWidthPx = 0,
            screenHeightPx = 0,
        ))

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `a crashed last boot drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.CRASHED,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.BOOT_FAILURES), decision.reasons)
    }

    @Test
    fun `a stalled boot with recoveries behind it drops one step`() {
        val decision = ConfigSelector.select(strongInput().copy(
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.STALLED,
                consecutiveRecoveries = 1,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.BOOT_FAILURES), decision.reasons)
    }

    @Test
    fun `a failed boot drops one step even without recoveries`() {
        val decision = ConfigSelector.select(strongInput().copy(
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.FAILED,
            ),
        ))

        assertEquals(GameProfilePreset.BALANCED, decision.preset)
        assertEquals(listOf(ConfigSelector.Reason.BOOT_FAILURES), decision.reasons)
    }

    @Test
    fun `an abandoned boot and a good boot press nothing`() {
        val abandoned = ConfigSelector.select(strongInput().copy(
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.ABANDONED,
            ),
        ))
        assertEquals(GameProfilePreset.QUALITY, abandoned.preset)
        assertTrue(abandoned.reasons.isEmpty())

        val good = ConfigSelector.select(strongInput().copy(
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.OK,
                lastReadyAt = 2000L,
            ),
        ))
        assertEquals(GameProfilePreset.QUALITY, good.preset)
        assertTrue(good.reasons.isEmpty())
    }

    @Test
    fun `a game never booted presses nothing`() {
        val never = ConfigSelector.select(strongInput().copy(boot = null))
        assertEquals(GameProfilePreset.QUALITY, never.preset)
        assertTrue(never.reasons.isEmpty())

        val empty = ConfigSelector.select(strongInput().copy(boot = BootLedgerEntry(titleId = TITLE)))
        assertEquals(GameProfilePreset.QUALITY, empty.preset)
        assertTrue(empty.reasons.isEmpty())
    }

    @Test
    fun `an unidentified GPU drops one step, a known other GPU presses nothing`() {
        val unknown = ConfigSelector.select(strongInput().copy(gpuFamily = GpuFamily.UNKNOWN))
        assertEquals(GameProfilePreset.BALANCED, unknown.preset)
        assertEquals(listOf(ConfigSelector.Reason.UNKNOWN_GPU), unknown.reasons)

        val other = ConfigSelector.select(strongInput().copy(gpuFamily = GpuFamily.OTHER))
        assertEquals(GameProfilePreset.QUALITY, other.preset)
        assertTrue(other.reasons.isEmpty())
    }

    @Test
    fun `the last working setup is the ceiling`() {
        val balancedStable = GameTechnicalProfile.recommended(TITLE)
            .copy(lastWorking = GameTechnicalProfile.recommended(TITLE)
                .withPreset(GameProfilePreset.BALANCED))
        val capped = ConfigSelector.select(strongInput().copy(currentProfile = balancedStable))

        assertEquals(GameProfilePreset.BALANCED, capped.preset)
        assertEquals(listOf(ConfigSelector.Reason.CAPPED_BY_STABLE), capped.reasons)

        val compatStable = GameTechnicalProfile.recommended(TITLE)
            .copy(lastWorking = GameTechnicalProfile.recommended(TITLE)
                .withPreset(GameProfilePreset.COMPATIBILITY))
        val floored = ConfigSelector.select(strongInput().copy(currentProfile = compatStable))

        assertEquals(GameProfilePreset.COMPATIBILITY, floored.preset)
        assertEquals(75, floored.resolutionPercent)
        assertEquals(listOf(ConfigSelector.Reason.CAPPED_BY_STABLE), floored.reasons)
    }

    @Test
    fun `a Quality stable setup does not cap anything`() {
        val qualityStable = GameTechnicalProfile.recommended(TITLE)
            .copy(lastWorking = GameTechnicalProfile.recommended(TITLE)
                .withPreset(GameProfilePreset.QUALITY))
        val decision = ConfigSelector.select(strongInput().copy(currentProfile = qualityStable))

        assertEquals(GameProfilePreset.QUALITY, decision.preset)
        assertTrue(decision.reasons.isEmpty())
    }

    @Test
    fun `the ceiling adds no reason when the pressures already sit below it`() {
        val balancedStable = GameTechnicalProfile.recommended(TITLE)
            .copy(lastWorking = GameTechnicalProfile.recommended(TITLE)
                .withPreset(GameProfilePreset.BALANCED))
        val decision = ConfigSelector.select(ConfigSelector.Input(
            gpuFamily = GpuFamily.ADRENO,
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
            memory = MemorySnapshot(availRamBytes = 512 * MB, totalRamBytes = 8 * GB),
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            currentProfile = balancedStable,
        ))

        assertEquals(GameProfilePreset.COMPATIBILITY, decision.preset)
        assertEquals(
            listOf(ConfigSelector.Reason.VULKAN_11, ConfigSelector.Reason.LOW_MEMORY),
            decision.reasons,
        )
    }

    @Test
    fun `the floor is Compatibility and the reasons always come in the same order`() {
        val decision = ConfigSelector.select(ConfigSelector.Input(
            gpuFamily = GpuFamily.UNKNOWN,
            vulkanVersion = CompatibilityCheck.VULKAN_1_1,
            memory = MemorySnapshot(
                availRamBytes = 512 * MB,
                totalRamBytes = 3 * GB,
                freeSpaceBytes = 256 * MB,
                lowMemory = true,
            ),
            screenWidthPx = 1440,
            screenHeightPx = 3120,
            boot = BootLedgerEntry(
                titleId = TITLE,
                lastStartedAt = 1000L,
                lastOutcome = BootOutcome.CRASHED,
                consecutiveRecoveries = 2,
            ),
        ))

        assertEquals(GameProfilePreset.COMPATIBILITY, decision.preset)
        assertEquals(75, decision.resolutionPercent)
        assertEquals(
            listOf(
                ConfigSelector.Reason.VULKAN_11,
                ConfigSelector.Reason.LOW_MEMORY,
                ConfigSelector.Reason.BIG_SCREEN,
                ConfigSelector.Reason.BOOT_FAILURES,
                ConfigSelector.Reason.UNKNOWN_GPU,
            ),
            decision.reasons,
        )
    }

    /** Un teléfono fuerte: Adreno, Vulkan 1.3, 8 GB, pantalla 1080x2400, sin historial. */
    private fun strongInput() = ConfigSelector.Input(
        gpuFamily = GpuFamily.ADRENO,
        vulkanVersion = CompatibilityCheck.VULKAN_1_3,
        turnipAvailable = false,
        memory = MemorySnapshot(
            availRamBytes = 4 * GB,
            totalRamBytes = 8 * GB,
            freeSpaceBytes = 20 * GB,
        ),
        screenWidthPx = 1080,
        screenHeightPx = 2400,
    )

    private companion object {
        const val TITLE = "0100000000010000"
        const val MB = 1024L * 1024
        const val GB = 1024L * 1024 * 1024
    }
}
