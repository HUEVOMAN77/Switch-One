package com.nx.android.domain

import com.nx.android.data.library.GameProfile
import com.nx.android.domain.CompatibilityCheck.DeviceCaps
import com.nx.android.domain.CompatibilityCheck.Reason
import com.nx.android.domain.CompatibilityCheck.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

/** El chequeo de compatibilidad: el veredicto de cada combinación de perfil y teléfono */
class CompatibilityCheckTest {

    private val gb = 1024L * 1024 * 1024

    private fun profile(
        status: String = "playable",
        requires: List<String> = emptyList(),
    ) = GameProfile(status = status, requires = requires)

    private fun caps(
        vulkan: Int = CompatibilityCheck.VULKAN_1_3,
        turnip: Boolean = false,
        ramGb: Long = 8,
        freeGb: Long = 50,
    ) = DeviceCaps(
        vulkanVersion = vulkan,
        turnipInstalled = turnip,
        totalRamBytes = ramGb * gb,
        freeSpaceBytes = freeGb * gb,
    )

    @Test
    fun `playable con Vulkan 1.3 corre`() {
        val r = CompatibilityCheck.check(profile(), null, caps())
        assertEquals(Verdict.OK, r.verdict)
        assertEquals(Reason.PLAYABLE, r.reason)
    }

    @Test
    fun `Vulkan 1.3 pedido y telefono con 1.1 sin Turnip no corre`() {
        val r = CompatibilityCheck.check(
            profile(requires = listOf("vulkan13")), null,
            caps(vulkan = CompatibilityCheck.VULKAN_1_1),
        )
        assertEquals(Verdict.NO, r.verdict)
        assertEquals(Reason.NO_VULKAN13, r.reason)
    }

    @Test
    fun `Vulkan 1.3 pedido y Turnip instalado puede correr`() {
        val r = CompatibilityCheck.check(
            profile(requires = listOf("vulkan13")), null,
            caps(vulkan = CompatibilityCheck.VULKAN_1_1, turnip = true),
        )
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.TURNIP_ONLY, r.reason)
    }

    @Test
    fun `Vulkan 1.3 pedido y controlador Turnip elegido puede correr`() {
        val r = CompatibilityCheck.check(
            profile(requires = listOf("vulkan13")), null,
            caps(vulkan = CompatibilityCheck.VULKAN_1_1),
            selectedDriverIsTurnip = true,
        )
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.TURNIP_ONLY, r.reason)
    }

    @Test
    fun `Vulkan 1.3 pedido y version sin leer no se puede comprobar`() {
        val r = CompatibilityCheck.check(
            profile(requires = listOf("vulkan13")), null,
            caps(vulkan = 0),
        )
        assertEquals(Verdict.UNKNOWN, r.verdict)
        assertEquals(Reason.UNKNOWN_VULKAN, r.reason)
    }

    @Test
    fun `sin perfil es un intento a ciegas`() {
        val r = CompatibilityCheck.check(null, null, caps())
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.NO_PROFILE, r.reason)
    }

    @Test
    fun `perfil en curso puede correr pero sin probar`() {
        val r = CompatibilityCheck.check(profile(status = "wip"), null, caps())
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.WIP, r.reason)
    }

    @Test
    fun `perfil que solo arranca puede correr pero sin probar`() {
        val r = CompatibilityCheck.check(profile(status = "boots"), null, caps())
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.BOOTS, r.reason)
    }

    @Test
    fun `port experimental puede correr pero sin probar`() {
        val r = CompatibilityCheck.check(profile(status = "experimental"), null, caps())
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.EXPERIMENTAL, r.reason)
    }

    @Test
    fun `poca RAM puede ir lento`() {
        val r = CompatibilityCheck.check(profile(), null, caps(ramGb = 3))
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.LOW_RAM, r.reason)
    }

    @Test
    fun `sin espacio para el archivo no se puede portar`() {
        val r = CompatibilityCheck.check(
            profile(), null, caps(freeGb = 2),
            gameFileSizeBytes = 4 * gb,
        )
        assertEquals(Verdict.NO, r.verdict)
        assertEquals(Reason.NO_SPACE, r.reason)
    }

    @Test
    fun `espacio justo puede faltar al portar`() {
        val r = CompatibilityCheck.check(
            profile(), null, caps(freeGb = 6),
            gameFileSizeBytes = 4 * gb,
        )
        assertEquals(Verdict.MAYBE, r.verdict)
        assertEquals(Reason.LOW_SPACE, r.reason)
    }

    @Test
    fun `el no manda sobre el puede: Vulkan 1.3 sin Turnip y perfil en curso`() {
        val r = CompatibilityCheck.check(
            profile(status = "wip", requires = listOf("vulkan13")), null,
            caps(vulkan = CompatibilityCheck.VULKAN_1_1),
        )
        assertEquals(Verdict.NO, r.verdict)
        assertEquals(Reason.NO_VULKAN13, r.reason)
    }

    @Test
    fun `sin espacio el port no se mira: el detalle no pide tamano`() {
        // En el detalle del juego el archivo base no se conoce: el espacio no se mira.
        val r = CompatibilityCheck.check(profile(), null, caps(freeGb = 0))
        assertEquals(Verdict.OK, r.verdict)
    }
}
