package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuFamilyTest {

    @Test
    fun `adreno renderers map to adreno`() {
        assertEquals(GpuFamily.ADRENO, GpuFamily.fromRenderer("Adreno (TM) 642L"))
        assertEquals(GpuFamily.ADRENO, GpuFamily.fromRenderer("Adreno (TM) 830"))
        assertEquals(GpuFamily.ADRENO, GpuFamily.fromRenderer("Adreno (TM) 725"))
        assertEquals(GpuFamily.ADRENO, GpuFamily.fromRenderer("Qualcomm Adreno 650"))
    }

    @Test
    fun `mali renderers map to mali`() {
        assertEquals(GpuFamily.MALI, GpuFamily.fromRenderer("Mali-G710 MC10"))
        assertEquals(GpuFamily.MALI, GpuFamily.fromRenderer("Mali-G78"))
        assertEquals(GpuFamily.MALI, GpuFamily.fromRenderer("ARM Mali-G57 MC2"))
    }

    @Test
    fun `powervr xclipse and nvidia renderers map to their family`() {
        assertEquals(GpuFamily.POWERVR, GpuFamily.fromRenderer("PowerVR Rogue GE8320"))
        assertEquals(GpuFamily.XCLIPSE, GpuFamily.fromRenderer("Xclipse 940"))
        assertEquals(GpuFamily.NVIDIA, GpuFamily.fromRenderer("NVIDIA Tegra X1"))
    }

    @Test
    fun `an unknown renderer is other and a missing one is unknown`() {
        assertEquals(GpuFamily.OTHER, GpuFamily.fromRenderer("SomethingElse GPU 9000"))
        assertEquals(GpuFamily.UNKNOWN, GpuFamily.fromRenderer(""))
        assertEquals(GpuFamily.UNKNOWN, GpuFamily.fromRenderer(null))
    }

    @Test
    fun `adreno generation is the first digit of the model`() {
        assertEquals(6, GpuFamily.adrenoGeneration("Adreno (TM) 642L"))
        assertEquals(6, GpuFamily.adrenoGeneration("Adreno (TM) 650"))
        assertEquals(7, GpuFamily.adrenoGeneration("Adreno (TM) 725"))
        assertEquals(7, GpuFamily.adrenoGeneration("Adreno (TM) 750"))
        assertEquals(8, GpuFamily.adrenoGeneration("Adreno (TM) 830"))
        assertEquals(0, GpuFamily.adrenoGeneration("Mali-G710 MC10"))
        assertEquals(0, GpuFamily.adrenoGeneration(""))
        assertEquals(0, GpuFamily.adrenoGeneration(null))
    }

    @Test
    fun `only adreno supports the turnip route`() {
        assertTrue(GpuFamily.ADRENO.supportsTurnip)
        assertFalse(GpuFamily.MALI.supportsTurnip)
        assertFalse(GpuFamily.POWERVR.supportsTurnip)
        assertFalse(GpuFamily.XCLIPSE.supportsTurnip)
        assertFalse(GpuFamily.UNKNOWN.supportsTurnip)
        assertFalse(GpuFamily.OTHER.supportsTurnip)
    }

    @Test
    fun `only adreno can get vulkan 13 from a driver, the rest need the system driver`() {
        assertFalse(GpuFamily.ADRENO.vulkan13NeedsSystemDriver)
        assertTrue(GpuFamily.MALI.vulkan13NeedsSystemDriver)
        assertTrue(GpuFamily.POWERVR.vulkan13NeedsSystemDriver)
        assertTrue(GpuFamily.XCLIPSE.vulkan13NeedsSystemDriver)
        assertTrue(GpuFamily.UNKNOWN.vulkan13NeedsSystemDriver)
    }
}
