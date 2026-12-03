package com.nx.android.domain

import com.nx.android.data.library.GameProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCapabilityCheckTest {

    private val GB = 1024L * 1024 * 1024

    /** Un teléfono fuerte: Vulkan 1.3 de fábrica, 8 GB, Adreno 830. */
    private fun strong() = DeviceCapabilities(
        manufacturer = "LENOVO",
        model = "TB322FC",
        androidRelease = "16",
        sdkInt = 36,
        abis = listOf("arm64-v8a"),
        glRenderer = "Adreno (TM) 830",
        vulkanVersion = CompatibilityCheck.VULKAN_1_3,
        totalRamBytes = 12 * GB,
        freeSpaceBytes = 50 * GB,
        screenWidthPx = 1600,
        screenHeightPx = 2560,
        screenDensityDpi = 320,
    )

    /** El Nova 10 de Edward: Vulkan 1.1, 8 GB, Adreno 642L, Turnip instalado. */
    private fun nova10() = DeviceCapabilities(
        manufacturer = "HUAWEI",
        model = "NCO-LX3",
        androidRelease = "13",
        sdkInt = 33,
        abis = listOf("arm64-v8a", "armeabi-v7a"),
        glRenderer = "Adreno (TM) 642L",
        vulkanVersion = CompatibilityCheck.VULKAN_1_1,
        turnipInstalled = true,
        turnipNames = listOf("Turnip Gen8 V39"),
        totalRamBytes = 8 * GB,
        freeSpaceBytes = 20 * GB,
        screenWidthPx = 1080,
        screenHeightPx = 2340,
        screenDensityDpi = 480,
    )

    /** Un teléfono Mali con Vulkan 1.1 de fábrica y Turnip instalado (que no le vale). */
    private fun mali11() = DeviceCapabilities(
        manufacturer = "SAMSUNG",
        model = "SM-S918B",
        androidRelease = "14",
        sdkInt = 34,
        abis = listOf("arm64-v8a"),
        glRenderer = "Mali-G710 MC10",
        vulkanVersion = CompatibilityCheck.VULKAN_1_1,
        turnipInstalled = true,
        turnipNames = listOf("Turnip Gen8 V39"),
        totalRamBytes = 8 * GB,
        freeSpaceBytes = 20 * GB,
    )

    private fun playable(vararg requires: String) =
        GameProfile(status = "playable", graphics = "vulkan", requires = requires.toList())

    private fun tech(fallback: Boolean = false) =
        GameTechnicalProfile.recommended("0100000000000000").copy(vulkan11Fallback = fallback)

    @Test
    fun `a strong phone with a plain playable game is compatible with quality`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertEquals(GameProfilePreset.QUALITY, r.recommendedPreset)
    }

    @Test
    fun `a mid phone with vulkan 13 and 6 gb is compatible with balanced`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), strong().copy(totalRamBytes = 6 * GB))

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertEquals(GameProfilePreset.BALANCED, r.recommendedPreset)
    }

    @Test
    fun `vulkan 13 on a 1_1 adreno with turnip needs compatibility mode`() {
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), nova10())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
        assertEquals("system_driver", r.missing.single().blockedPath)
        assertEquals("1.1", r.missing.single().detail)
        assertTrue(DeviceCapabilityCheck.Note.TURNIP_ONLY in r.notes)
        assertEquals(GameProfilePreset.COMPATIBILITY, r.recommendedPreset)
    }

    @Test
    fun `vulkan 13 on a 1_1 adreno with the turnip picked for the game also needs compatibility mode`() {
        val noTurnip = nova10().copy(turnipInstalled = false, turnipNames = emptyList())
        val r = DeviceCapabilityCheck.check(
            playable("vulkan13"), tech(), noTurnip, selectedDriverIsTurnip = true,
        )

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
    }

    @Test
    fun `vulkan 13 on a 1_1 mali with turnip installed is not compatible`() {
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), mali11())

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
        assertTrue(DeviceCapabilityCheck.Note.TURNIP_NOT_FOR_GPU in r.notes)
        assertEquals(GameProfilePreset.COMPATIBILITY, r.recommendedPreset)
    }

    @Test
    fun `vulkan 13 on a 1_1 adreno without turnip but with the fallback is compatibility mode`() {
        val noTurnip = nova10().copy(turnipInstalled = false, turnipNames = emptyList())
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(fallback = true), noTurnip)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertTrue(DeviceCapabilityCheck.Note.TRY_VULKAN11 in r.notes)
    }

    @Test
    fun `vulkan 13 on a 1_1 adreno without turnip and without the fallback is not compatible`() {
        val noTurnip = nova10().copy(turnipInstalled = false, turnipNames = emptyList())
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(fallback = false), noTurnip)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
    }

    @Test
    fun `vulkan 13 with an unreadable vulkan version is limited and unverified`() {
        val unknown = nova10().copy(vulkanVersion = 0, turnipInstalled = false, turnipNames = emptyList())
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), unknown)

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertEquals(listOf("vulkan13", "dynamic_rendering"), r.unverified)
    }

    @Test
    fun `vulkan 13 on a phone with native 1_3 passes clean`() {
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
    }

    @Test
    fun `an unknown gpu with turnip installed is compatibility mode, not incompatible`() {
        val unknownGpu = nova10().copy(glRenderer = "")
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), unknownGpu)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertEquals(listOf("turnip_match"), r.unverified.filter { it == "turnip_match" })
        assertTrue(DeviceCapabilityCheck.Note.UNKNOWN_GPU in r.notes)
    }

    @Test
    fun `a probed turnip driver removes the turnip match warning`() {
        // Prioridad 2: si la sonda confirmó que el controlador activo es
        // Turnip, la ruta Turnip ya está verificada y `turnip_match` no va
        // a `unverified` (decirlo sería falso con datos reales). La GPU
        // sigue sin identificarse: la nota UNKNOWN_GPU se mantiene.
        val probed = nova10().copy(glRenderer = "", vulkanDriverKind = "turnip")
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), probed)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertTrue("turnip_match" !in r.unverified)
        assertTrue(DeviceCapabilityCheck.Note.UNKNOWN_GPU in r.notes)
    }

    @Test
    fun `bcn without bc compression is limited with the cpu decode path`() {
        val noBc = strong().copy(bcCompression = false)
        val r = DeviceCapabilityCheck.check(playable("bcn"), tech(), noBc)

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertEquals(listOf("bc"), r.missing.map { it.id })
        assertEquals("gpu_textures", r.missing.single().blockedPath)
    }

    @Test
    fun `bcn with bc compression unchecked stays compatible and notes it`() {
        val r = DeviceCapabilityCheck.check(playable("bcn"), tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertEquals(listOf("bc"), r.unverified)
    }

    @Test
    fun `bcn with bc compression confirmed passes clean`() {
        val withBc = strong().copy(bcCompression = true)
        val r = DeviceCapabilityCheck.check(playable("bcn"), tech(), withBc)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.unverified.isEmpty())
    }

    @Test
    fun `no dynamic rendering and no imageless framebuffers is not compatible`() {
        val bare = nova10().copy(
            turnipInstalled = false, turnipNames = emptyList(),
            dynamicRendering = false, imagelessFramebuffer = false,
        )
        val r = DeviceCapabilityCheck.check(playable(), tech(), bare)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("dynamic_rendering"), r.missing.map { it.id })
        assertEquals("passes", r.missing.single().blockedPath)
    }

    @Test
    fun `no dynamic rendering but imageless framebuffers passes with a note`() {
        val imageless = nova10().copy(
            turnipInstalled = false, turnipNames = emptyList(),
            dynamicRendering = false, imagelessFramebuffer = true,
        )
        val r = DeviceCapabilityCheck.check(playable(), tech(), imageless)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(DeviceCapabilityCheck.Note.IMAGELESS_ONLY in r.notes)
    }

    @Test
    fun `an unprobed 1_1 phone is limited on the passes requirement, never incompatible`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), nova10())

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertEquals(listOf("dynamic_rendering"), r.unverified)
    }

    @Test
    fun `a gl game skips the vulkan rules entirely`() {
        val gl = GameProfile(status = "playable", graphics = "gl", requires = listOf("vulkan13", "bcn"))
        val r = DeviceCapabilityCheck.check(gl, tech(), nova10())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertTrue(r.unverified.isEmpty())
    }

    @Test
    fun `little ram is limited with the ram entry`() {
        val lowRam = strong().copy(totalRamBytes = 3 * GB)
        val r = DeviceCapabilityCheck.check(playable(), tech(), lowRam)

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertEquals(listOf("ram"), r.missing.map { it.id })
        assertEquals("smooth_play", r.missing.single().blockedPath)
        assertEquals("3 GB / 4 GB", r.missing.single().detail)
        assertEquals(GameProfilePreset.COMPATIBILITY, r.recommendedPreset)
    }

    @Test
    fun `a 32 bit only phone is not compatible`() {
        val no64 = strong().copy(abis = listOf("armeabi-v7a"))
        val r = DeviceCapabilityCheck.check(playable(), tech(), no64)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("arm64"), r.missing.map { it.id })
    }

    @Test
    fun `not enough space to port is not compatible, tight space is limited`() {
        val noRoom = DeviceCapabilityCheck.check(
            playable(), tech(), strong(), gameFileSizeBytes = 60 * GB,
        )
        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, noRoom.verdict)
        assertEquals(listOf("space"), noRoom.missing.map { it.id })
        assertEquals("port", noRoom.missing.single().blockedPath)

        val tight = DeviceCapabilityCheck.check(
            playable(), tech(), strong(), gameFileSizeBytes = 30 * GB,
        )
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, tight.verdict)
        assertEquals("port_workspace", tight.missing.single().blockedPath)
    }

    @Test
    fun `no profile is limited with its note`() {
        val r = DeviceCapabilityCheck.check(null, tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertTrue(DeviceCapabilityCheck.Note.NO_PROFILE in r.notes)
    }

    @Test
    fun `wip boots and experimental profiles are limited with their notes`() {
        val wip = DeviceCapabilityCheck.check(playable().copy(status = "wip"), tech(), strong())
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, wip.verdict)
        assertTrue(DeviceCapabilityCheck.Note.WIP in wip.notes)

        val boots = DeviceCapabilityCheck.check(playable().copy(status = "boots"), tech(), strong())
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, boots.verdict)
        assertTrue(DeviceCapabilityCheck.Note.BOOTS in boots.notes)

        val experimental = DeviceCapabilityCheck.check(playable(), tech(), strong(), experimental = true)
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, experimental.verdict)
        assertTrue(DeviceCapabilityCheck.Note.EXPERIMENTAL in experimental.notes)
    }

    @Test
    fun `a mali phone carries its rendering note without changing the verdict`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), mali11().copy(vulkanVersion = CompatibilityCheck.VULKAN_1_3))

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(DeviceCapabilityCheck.Note.MALI_RENDERING in r.notes)
    }

    @Test
    fun `an adreno 6xx carries its note without changing the verdict`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), nova10().copy(vulkanVersion = CompatibilityCheck.VULKAN_1_3, turnipInstalled = false))

        assertTrue(DeviceCapabilityCheck.Note.ADRENO_6XX in r.notes)
    }

    @Test
    fun `the worst finding wins`() {
        val bad = nova10().copy(
            turnipInstalled = false, turnipNames = emptyList(), totalRamBytes = 3 * GB,
        )
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), bad)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("vulkan13", "ram"), r.missing.map { it.id })
    }

    @Test
    fun `the device only recommendation follows the phone`() {
        assertEquals(GameProfilePreset.COMPATIBILITY, DeviceCapabilityCheck.recommendPreset(nova10()))
        assertEquals(GameProfilePreset.QUALITY, DeviceCapabilityCheck.recommendPreset(strong()))
        assertEquals(
            GameProfilePreset.BALANCED,
            DeviceCapabilityCheck.recommendPreset(strong().copy(totalRamBytes = 6 * GB)),
        )
        assertEquals(
            GameProfilePreset.COMPATIBILITY,
            DeviceCapabilityCheck.recommendPreset(strong().copy(glRenderer = "")),
        )
        assertEquals(
            GameProfilePreset.COMPATIBILITY,
            DeviceCapabilityCheck.recommendPreset(strong().copy(vulkanVersion = CompatibilityCheck.VULKAN_1_1)),
        )
    }

    @Test
    fun `the game aware recommendation follows the verdict`() {
        assertEquals(
            GameProfilePreset.COMPATIBILITY,
            DeviceCapabilityCheck.recommendPreset(nova10(), playable("vulkan13"), tech()),
        )
        assertEquals(
            GameProfilePreset.QUALITY,
            DeviceCapabilityCheck.recommendPreset(strong(), playable(), tech()),
        )
    }

    @Test
    fun `an unknown require token is ignored, not a failure`() {
        val r = DeviceCapabilityCheck.check(playable("something_new"), tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
    }

    // ---- Prioridad 2: lo que cambia cuando la sonda ya corrió ----
    //
    // Trazado a mano contra `DeviceCapabilityCheck.check` (arm @ 0f98ed16):
    // los pases se dan por buenos si `hasVulkan13` o `dynamicRendering == true`;
    // si `imagelessFramebuffer == true`, solo queda la nota IMAGELESS_ONLY; si
    // los dos son `false`, INCOMPATIBLE con `dynamic_rendering` en `passes`;
    // en cualquier otro caso (uno o los dos en null), `unverified` con
    // `dynamic_rendering` y LIMITED. La BC solo se mira si el juego pide
    // `bcn`: `false` es LIMITED con `bc` en `gpu_textures`, `null` es solo
    // `unverified`, `true` no pesa. El chequeo no lee `timelineSemaphore` ni
    // `astcCompression`: esos dos campos se guardan, pero no deciden nada.

    @Test
    fun `una sonda con renderizado dinamico confirmado quita el limited en un 1_1`() {
        val sondeado = nova10().copy(dynamicRendering = true)
        val r = DeviceCapabilityCheck.check(playable(), tech(), sondeado)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertTrue("dynamic_rendering" !in r.unverified)
    }

    @Test
    fun `una sonda completa en un 1_1 con turnip deja el vulkan13 en modo compatibilidad sin limited por pases`() {
        val sondeado = nova10().copy(dynamicRendering = true)
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), sondeado)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPAT_MODE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
        assertTrue(r.unverified.isEmpty())
        assertTrue(DeviceCapabilityCheck.Note.TURNIP_ONLY in r.notes)
    }

    @Test
    fun `una sonda completa en un 1_1 sin turnip y sin fallback no es compatible solo por el vulkan13`() {
        val sondeado = nova10().copy(
            turnipInstalled = false, turnipNames = emptyList(), dynamicRendering = true,
        )
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), sondeado)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("vulkan13"), r.missing.map { it.id })
    }

    @Test
    fun `sin renderizado dinamico ni imageless aunque haya turnip no es compatible`() {
        val bare = nova10().copy(dynamicRendering = false, imagelessFramebuffer = false)
        val r = DeviceCapabilityCheck.check(playable(), tech(), bare)

        assertEquals(DeviceCapabilityCheck.Verdict.INCOMPATIBLE, r.verdict)
        assertEquals(listOf("dynamic_rendering"), r.missing.map { it.id })
        assertEquals("passes", r.missing.single().blockedPath)
    }

    @Test
    fun `un falso y un desconocido en los pases es limited y nunca incompatible`() {
        val soloDynNo = nova10().copy(dynamicRendering = false, imagelessFramebuffer = null)
        val r1 = DeviceCapabilityCheck.check(playable(), tech(), soloDynNo)
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r1.verdict)
        assertTrue(r1.missing.isEmpty())
        assertTrue("dynamic_rendering" in r1.unverified)

        val soloImgNo = nova10().copy(dynamicRendering = null, imagelessFramebuffer = false)
        val r2 = DeviceCapabilityCheck.check(playable(), tech(), soloImgNo)
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r2.verdict)
        assertTrue(r2.missing.isEmpty())
        assertTrue("dynamic_rendering" in r2.unverified)
    }

    @Test
    fun `un 1_3 sin sondear es compatible porque el nucleo trae los pases`() {
        val r = DeviceCapabilityCheck.check(playable(), tech(), strong())

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertTrue(r.unverified.isEmpty())
    }

    @Test
    fun `el turnip solo no quita el limited por pases sin comprobar`() {
        val conTurnip = DeviceCapabilityCheck.check(playable(), tech(), nova10())
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, conTurnip.verdict)
        assertEquals(listOf("dynamic_rendering"), conTurnip.unverified)

        val sinTurnip = DeviceCapabilityCheck.check(
            playable(), tech(), nova10().copy(turnipInstalled = false, turnipNames = emptyList()),
        )
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, sinTurnip.verdict)
        assertEquals(listOf("dynamic_rendering"), sinTurnip.unverified)
    }

    @Test
    fun `una sonda fallida con version cero es limited y una sonda corrida con pases es compatible`() {
        val fallida = nova10().copy(vulkanVersion = 0, turnipInstalled = false, turnipNames = emptyList())
        val r1 = DeviceCapabilityCheck.check(playable(), tech(), fallida)
        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r1.verdict)
        assertTrue(r1.missing.isEmpty())
        assertTrue("dynamic_rendering" in r1.unverified)

        val corrida = fallida.copy(dynamicRendering = true)
        val r2 = DeviceCapabilityCheck.check(playable(), tech(), corrida)
        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r2.verdict)
        assertTrue(r2.unverified.isEmpty())
    }

    @Test
    fun `una sonda corrida con version cero y vulkan13 pedido es limited solo por la version`() {
        val caps = nova10().copy(
            vulkanVersion = 0, turnipInstalled = false, turnipNames = emptyList(),
            dynamicRendering = true,
        )
        val r = DeviceCapabilityCheck.check(playable("vulkan13"), tech(), caps)

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertEquals(listOf("vulkan13"), r.unverified)
    }

    @Test
    fun `bcn sin bc en un 1_1 sondeado es limited solo por las texturas`() {
        val caps = nova10().copy(dynamicRendering = true, bcCompression = false)
        val r = DeviceCapabilityCheck.check(playable("bcn"), tech(), caps)

        assertEquals(DeviceCapabilityCheck.Verdict.LIMITED, r.verdict)
        assertEquals(listOf("bc"), r.missing.map { it.id })
        assertEquals("gpu_textures", r.missing.single().blockedPath)
        assertTrue("dynamic_rendering" !in r.unverified)
        assertTrue("dynamic_rendering" !in r.missing.map { it.id })
    }

    @Test
    fun `bcn con bc sin comprobar en un 1_1 sondeado es compatible y solo queda no verificado`() {
        val sinComprobar = nova10().copy(dynamicRendering = true, bcCompression = null)
        val r1 = DeviceCapabilityCheck.check(playable("bcn"), tech(), sinComprobar)
        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r1.verdict)
        assertTrue(r1.missing.isEmpty())
        assertEquals(listOf("bc"), r1.unverified)

        val conBc = nova10().copy(dynamicRendering = true, bcCompression = true)
        val r2 = DeviceCapabilityCheck.check(playable("bcn"), tech(), conBc)
        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r2.verdict)
        assertTrue(r2.unverified.isEmpty())
    }

    @Test
    fun `la sonda no cambia nada en un juego gl ni con todo en falso`() {
        val gl = GameProfile(status = "playable", graphics = "gl", requires = listOf("vulkan13", "bcn"))
        val caps = nova10().copy(dynamicRendering = false, imagelessFramebuffer = false, bcCompression = false)
        val r = DeviceCapabilityCheck.check(gl, tech(), caps)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertTrue(r.unverified.isEmpty())
    }

    @Test
    fun `timeline y astc no los usa el chequeo hoy`() {
        // Pin: el chequeo solo lee dynamicRendering, imagelessFramebuffer y
        // bcCompression. Si una regla futura usa timeline o ASTC, este test
        // tiene que cambiar con ella, no antes.
        val caps = strong().copy(timelineSemaphore = false, astcCompression = false)
        val r = DeviceCapabilityCheck.check(playable(), tech(), caps)

        assertEquals(DeviceCapabilityCheck.Verdict.COMPATIBLE, r.verdict)
        assertTrue(r.missing.isEmpty())
        assertTrue(r.unverified.isEmpty())
    }
}
