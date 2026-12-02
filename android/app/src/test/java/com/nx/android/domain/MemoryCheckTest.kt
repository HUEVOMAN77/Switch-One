package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCheckTest {

    private val GB = 1024L * 1024 * 1024
    private val MB = 1024L * 1024

    /** Teléfono sobrado (8 GB, 4 GB libres, 10 GB de espacio) y sin cachés. */
    private fun fine() = MemorySnapshot(
        availRamBytes = 4 * GB,
        totalRamBytes = 8 * GB,
        lowMemory = false,
        freeSpaceBytes = 10 * GB,
        thisGameCacheBytes = 0L,
        totalCachesBytes = 0L,
        tempBytes = 0L,
    )

    @Test
    fun `enough memory recommends nothing`() {
        val advice = MemoryCheck.advise(fine(), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
        assertFalse(advice.suggestCleanup)
        assertEquals(0L, advice.cleanupBytes)
    }

    @Test
    fun `free RAM under 1 GB recommends Compatibility with the reason`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 512 * MB), GameProfilePreset.QUALITY)
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_FREE_RAM), advice.reasons)
        assertFalse(advice.suggestCleanup)
    }

    @Test
    fun `free RAM at exactly 1 GB does not trigger`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 1 * GB), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
    }

    @Test
    fun `unknown free RAM never recommends`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 0L), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
    }

    @Test
    fun `the low memory flag recommends Compatibility`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 2 * GB, lowMemory = true),
            GameProfilePreset.BALANCED)
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_MEMORY_FLAG), advice.reasons)
    }

    @Test
    fun `total RAM under 4 GB recommends Compatibility`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 2 * GB, totalRamBytes = 3 * GB),
            GameProfilePreset.QUALITY)
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_TOTAL_RAM), advice.reasons)
    }

    @Test
    fun `total RAM of exactly 4 GB does not trigger`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 2 * GB, totalRamBytes = 4 * GB),
            GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
    }

    @Test
    fun `unknown total RAM never recommends`() {
        val advice = MemoryCheck.advise(
            fine().copy(totalRamBytes = 0L), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
    }

    @Test
    fun `free space under 512 MB recommends Compatibility`() {
        val advice = MemoryCheck.advise(
            fine().copy(freeSpaceBytes = 256 * MB), GameProfilePreset.QUALITY)
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_SPACE), advice.reasons)
        // Sin caché de este juego no hay nada que limpiar: la oferta no sale.
        assertFalse(advice.suggestCleanup)
        assertEquals(0L, advice.cleanupBytes)
    }

    @Test
    fun `free space at exactly 512 MB does not trigger`() {
        val advice = MemoryCheck.advise(
            fine().copy(freeSpaceBytes = 512 * MB), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
    }

    @Test
    fun `a large cache of this game offers cleanup but no preset change`() {
        val advice = MemoryCheck.advise(
            fine().copy(thisGameCacheBytes = 200 * MB), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LARGE_CACHE), advice.reasons)
        assertTrue(advice.suggestCleanup)
        assertEquals(200 * MB, advice.cleanupBytes)
    }

    @Test
    fun `a cache at exactly 128 MB does not offer cleanup`() {
        val advice = MemoryCheck.advise(
            fine().copy(thisGameCacheBytes = 128 * MB), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
        assertFalse(advice.suggestCleanup)
    }

    @Test
    fun `large total caches offer cleanup when this game has a cache`() {
        val advice = MemoryCheck.advise(
            fine().copy(thisGameCacheBytes = 50 * MB, totalCachesBytes = 600 * MB),
            GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LARGE_TOTAL_CACHES), advice.reasons)
        assertTrue(advice.suggestCleanup)
        assertEquals(50 * MB, advice.cleanupBytes)
    }

    @Test
    fun `large total caches offer nothing when this game has no cache`() {
        val advice = MemoryCheck.advise(
            fine().copy(thisGameCacheBytes = 0L, totalCachesBytes = 600 * MB),
            GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LARGE_TOTAL_CACHES), advice.reasons)
        assertFalse(advice.suggestCleanup)
        assertEquals(0L, advice.cleanupBytes)
    }

    @Test
    fun `low space with a cache offers cleanup`() {
        val advice = MemoryCheck.advise(
            fine().copy(freeSpaceBytes = 256 * MB, thisGameCacheBytes = 100 * MB),
            GameProfilePreset.BALANCED)
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_SPACE), advice.reasons)
        assertTrue(advice.suggestCleanup)
        assertEquals(100 * MB, advice.cleanupBytes)
    }

    @Test
    fun `several pressures combine in order`() {
        val advice = MemoryCheck.advise(
            MemorySnapshot(
                availRamBytes = 512 * MB,
                totalRamBytes = 3 * GB,
                lowMemory = true,
                freeSpaceBytes = 256 * MB,
            ),
            GameProfilePreset.QUALITY,
        )
        assertEquals(GameProfilePreset.COMPATIBILITY, advice.recommendedPreset)
        assertEquals(
            listOf(
                MemoryCheck.Reason.LOW_FREE_RAM,
                MemoryCheck.Reason.LOW_MEMORY_FLAG,
                MemoryCheck.Reason.LOW_TOTAL_RAM,
                MemoryCheck.Reason.LOW_SPACE,
            ),
            advice.reasons,
        )
        assertFalse(advice.suggestCleanup)
    }

    @Test
    fun `a Compatibility preset already set is not recommended again`() {
        val advice = MemoryCheck.advise(
            fine().copy(availRamBytes = 512 * MB), GameProfilePreset.COMPATIBILITY)
        assertNull(advice.recommendedPreset)
        // La presión se sigue registrando, aunque no haya nada que cambiar.
        assertEquals(listOf(MemoryCheck.Reason.LOW_FREE_RAM), advice.reasons)
    }

    @Test
    fun `no profile yet recommends nothing`() {
        val advice = MemoryCheck.advise(fine().copy(availRamBytes = 512 * MB), null)
        assertNull(advice.recommendedPreset)
        assertEquals(listOf(MemoryCheck.Reason.LOW_FREE_RAM), advice.reasons)
    }

    @Test
    fun `temp bytes add to what cleanup frees`() {
        val advice = MemoryCheck.advise(
            fine().copy(
                freeSpaceBytes = 256 * MB,
                thisGameCacheBytes = 100 * MB,
                tempBytes = 5 * MB,
            ),
            GameProfilePreset.BALANCED,
        )
        assertTrue(advice.suggestCleanup)
        assertEquals(105 * MB, advice.cleanupBytes)
    }

    @Test
    fun `unknown everything recommends nothing`() {
        val advice = MemoryCheck.advise(MemorySnapshot(), GameProfilePreset.QUALITY)
        assertNull(advice.recommendedPreset)
        assertTrue(advice.reasons.isEmpty())
        assertFalse(advice.suggestCleanup)
        assertEquals(0L, advice.cleanupBytes)
    }

    @Test
    fun `totalCacheBytes sums the records`() {
        assertEquals(
            60 * MB,
            MemoryCheck.totalCacheBytes(
                listOf(cacheRecord("0100000000010000", 48 * MB),
                    cacheRecord("0100000000018000", 12 * MB)),
            ),
        )
        assertEquals(0L, MemoryCheck.totalCacheBytes(emptyList()))
    }

    @Test
    fun `totalCacheBytes ignores a negative size`() {
        assertEquals(
            48 * MB,
            MemoryCheck.totalCacheBytes(
                listOf(cacheRecord("0100000000010000", 48 * MB),
                    cacheRecord("0100000000018000", -5L)),
            ),
        )
    }

    private fun cacheRecord(titleId: String, sizeBytes: Long) = ShaderCacheRecord(
        titleId = titleId,
        key = ShaderCacheKey(
            titleId = titleId, gameVersion = "1.2.1",
            gpuRenderer = "Adreno (TM) 642L", driverLabel = ShaderCacheKey.SYSTEM_DRIVER,
            runtimeVersion = "0.4.1", preset = GameProfilePreset.COMPATIBILITY,
            shaderMode = ShaderMode.ON_DEMAND, resolutionScale = ResolutionScale.LOW),
        sizeBytes = sizeBytes,
        lastModifiedAt = 1_700_000_000_000L,
        structural = ShaderCacheStatus.OK,
        lastSeenAt = 1_700_000_100_000L,
    )
}
