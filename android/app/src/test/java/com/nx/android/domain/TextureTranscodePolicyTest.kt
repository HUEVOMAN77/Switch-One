package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La decisión de transcodificación de texturas BC (ítem 1 de rendimiento):
 * a partir de lo medido por la sonda, nunca de un nombre ni de un supuesto.
 *
 * Los casos cubren el teléfono de Edward (Adreno 642L: BC nativo, no hay
 * nada que transcodificar), las GPUs sin BC (Mali, PowerVR, Xclipse), el
 * destino por familia de formatos (Fase 5: BC7/BC6H a ASTC, BC1–BC5 a
 * ETC2 o EAC, cada familia a su destino), lo sin medir (nunca se adivina)
 * y la puerta por interfaz gráfica (solo NVN pasa por el host Vulkan).
 */
class TextureTranscodePolicyTest {

    private fun caps(
        bc: Boolean?,
        astc: Boolean? = null,
        etc2: Boolean? = null,
        renderer: String = "",
    ) = DeviceCapabilities(
        bcCompression = bc,
        astcCompression = astc,
        etc2Compression = etc2,
        glRenderer = renderer,
    )

    private fun decide(
        bc: Boolean?,
        astc: Boolean? = null,
        etc2: Boolean? = null,
        graphics: String? = "nvn",
        renderer: String = "",
    ) = TextureTranscodePolicy.decide(caps(bc, astc, etc2, renderer), graphics)

    @Test
    fun `el telefono de edward tiene bc nativo y no transcodifica`() {
        // Huawei Nova 10, Adreno 642L, Vulkan 1.1: BC nativo medido, ASTC
        // también. El ítem 1 no cambia nada en este teléfono.
        val d = decide(bc = true, astc = true, etc2 = true, renderer = "Adreno (TM) 642L")

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.BC_NATIVE, d.reason)
    }

    @Test
    fun `una mali sin bc transcodifica cada familia a su destino`() {
        // Mali-G710: sin BC, con ASTC y ETC2. La decisión ya no es "ASTC
        // primero para todo" (Fase 5, R1): BC7/BC6H van a ASTC y BC1–BC5
        // van a ETC2 o EAC, cada familia a su destino.
        val d = decide(bc = false, astc = true, etc2 = true, renderer = "Mali-G710 MC10")

        assertEquals(TextureTranscodePolicy.Target.MIXED, d.target)
        assertEquals(TextureTranscodePolicy.Reason.MIXED, d.reason)
    }

    @Test
    fun `solo astc transcodifica solo bc7 y bc6h`() {
        // ASTC medido, ETC2 medido como ausente: solo la familia BC7/BC6H
        // transcodifica; BC1–BC5 sigue por CPU.
        val d = decide(bc = false, astc = true, etc2 = false, renderer = "Mali-G57 MC2")

        assertEquals(TextureTranscodePolicy.Target.ASTC, d.target)
        assertEquals(TextureTranscodePolicy.Reason.ASTC, d.reason)
    }

    @Test
    fun `una powervr sin bc y sin etc2 medido transcodifica a astc`() {
        val d = decide(bc = false, astc = true, etc2 = null, renderer = "PowerVR Rogue GE8320")

        assertEquals(TextureTranscodePolicy.Target.ASTC, d.target)
        assertEquals(TextureTranscodePolicy.Reason.ASTC, d.reason)
    }

    @Test
    fun `sin astc pero con etc2 el destino es etc2`() {
        val d = decide(bc = false, astc = false, etc2 = true, renderer = "Mali-G57 MC2")

        assertEquals(TextureTranscodePolicy.Target.ETC2, d.target)
        assertEquals(TextureTranscodePolicy.Reason.ETC2, d.reason)
    }

    @Test
    fun `con etc2 medido y astc sin medir el destino es etc2`() {
        val d = decide(bc = false, astc = null, etc2 = true)

        assertEquals(TextureTranscodePolicy.Target.ETC2, d.target)
        assertEquals(TextureTranscodePolicy.Reason.ETC2, d.reason)
    }

    @Test
    fun `sin astc ni etc2 no hay destino y la cpu sigue decodificando`() {
        val d = decide(bc = false, astc = false, etc2 = false)

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.NO_TARGET, d.reason)
    }

    @Test
    fun `sin medir bc no se decide nada aunque astc este medido`() {
        val d = decide(bc = null, astc = true, etc2 = true)

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.UNKNOWN, d.reason)
    }

    @Test
    fun `sin medir el destino no se decide aunque falte bc`() {
        val d = decide(bc = false, astc = null, etc2 = null)

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.UNKNOWN, d.reason)
    }

    @Test
    fun `nada medido es desconocido, no un no`() {
        val d = decide(bc = null, astc = null, etc2 = null)

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.UNKNOWN, d.reason)
    }

    @Test
    fun `un juego opengl no transcodifica aunque falte bc`() {
        val d = decide(bc = false, astc = true, etc2 = true, graphics = "gl")

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.GL_GAME, d.reason)
    }

    @Test
    fun `un juego vulkan no transcodifica porque no se puede portar`() {
        val d = decide(bc = false, astc = true, etc2 = true, graphics = "vulkan")

        assertEquals(TextureTranscodePolicy.Target.OFF, d.target)
        assertEquals(TextureTranscodePolicy.Reason.OTHER_API, d.reason)
    }

    @Test
    fun `sin grafica conocida la decision sale solo de las capacidades`() {
        val mixed = decide(bc = false, astc = true, etc2 = true, graphics = null)
        assertEquals(TextureTranscodePolicy.Target.MIXED, mixed.target)

        val vacia = decide(bc = false, astc = true, etc2 = true, graphics = "")
        assertEquals(TextureTranscodePolicy.Target.MIXED, vacia.target)

        val nativo = decide(bc = true, astc = true, etc2 = true, graphics = null)
        assertEquals(TextureTranscodePolicy.Target.OFF, nativo.target)
        assertEquals(TextureTranscodePolicy.Reason.BC_NATIVE, nativo.reason)
    }

    @Test
    fun `la grafica se lee sin importar mayusculas ni espacios`() {
        val d = decide(bc = false, astc = true, etc2 = true, graphics = " NVN ")

        assertEquals(TextureTranscodePolicy.Target.MIXED, d.target)
    }
}
