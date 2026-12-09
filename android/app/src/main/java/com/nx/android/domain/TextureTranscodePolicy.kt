package com.nx.android.domain

/**
 * La transcodificación de texturas BC (ítem 1 de rendimiento): qué destino
 * le toca a un juego en este teléfono, a partir de lo que la sonda Vulkan
 * midió de verdad ([DeviceCapabilities]) y de la interfaz gráfica que el
 * juego usa.
 *
 * La regla es corta y no adivina nada:
 *
 * - Solo un juego que dibuja con NVN pasa por el host Vulkan, que es donde
 *   las texturas BC se transcodifican cuando la GPU no tiene BC
 *   (`nxnative/dm/android/gfx_vk_tex.c`, `tex_transcode_dst_for`). Un juego
 *   que dibuja con OpenGL usa el controlador GLES del teléfono para sus
 *   texturas y el pedido no aplica. Un juego que dibuja con Vulkan no se
 *   puede portar.
 * - Solo cuando la sonda midió que la GPU NO tiene compresión BC. Con BC
 *   nativo (Adreno, incluido el Nova 10 de Edward: Adreno 642L) no hay nada
 *   que transcodificar. Sin medir, no se decide: `null` es "no comprobado",
 *   nunca "no lo tiene".
 * - El destino se decide POR FORMATO, como el host
 *   (`nxnative/dm/gfx/tex/nvn_transcode.h`, `nvn_tex_transcode_dst`): BC7
 *   y BC6H van a ASTC 4x4, BC1 RGB, BC2, BC3, BC4 UNORM y BC5 UNORM van a
 *   ETC2 o EAC, y BC1 con alfa (RGBA) y BC4/BC5 con signo (SNORM) se
 *   siguen decodificando por CPU (no tienen destino que conserve su
 *   tamaño de bloque). La regla vieja "ASTC primero para todo" murió en
 *   la Fase 1 (R1: ASTC son 16 bytes por bloque y rompería el dibujo en
 *   texturas BC de 8 bytes); esta decisión no la trae de vuelta. Por eso
 *   el destino es un conjunto, no un solo formato: con ASTC y ETC2
 *   medidos (el caso de Mali, PowerVR y Xclipse sin BC) la decisión es
 *   MIXED — cada familia va a su destino — y con solo uno medido solo
 *   esa familia transcodifica y la otra sigue por CPU. Sin ASTC ni ETC2
 *   medidos, no hay destino: la decodificación por CPU sigue.
 * - BC6H va a ASTC 4x4 HDR solo si el controlador tiene
 *   `textureCompressionASTC_HDR`: la sonda de la app NO mide ese campo
 *   (solo ASTC LDR), así que esta predicción no lo garantiza; el host lo
 *   comprueba al arrancar (`V.has_astc_hdr`) y deja BC6H en CPU si no lo
 *   hay. Además ASTC HDR no representa valores negativos (los fija a 0).
 *
 * Lo que esta decisión NO es:
 *
 * - No es la decisión del host. El host vuelve a decidir al arrancar con el
 *   controlador ACTIVO (el del sistema o el Turnip que el juego tenga
 *   elegido): la sonda solo mide el controlador del sistema, así que esta
 *   predicción vale para ese controlador. En el detalle del juego la línea
 *   solo se muestra cuando el juego corre con el controlador del sistema.
 * - No es una promesa de rendimiento. No hay medición de antes/después en
 *   ningún teléfono: el transcodificador está en el host desde las Fases
 *   1–4 (con caché en disco desde la Fase 4: la primera vez cada textura
 *   tarda más porque se codifica, la segunda sale de la caché), pero el
 *   framerate real en Mali/Dimensity sigue sin medirse. Lo que se decide
 *   aquí es el destino, no la mejora.
 * - No toca el selector automático ([ConfigSelector], ítem 3) ni el chequeo
 *   de compatibilidad ([DeviceCapabilityCheck]): la transcodificación es
 *   una opción por juego, no un preajuste ni un veredicto.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object TextureTranscodePolicy {

    /** A dónde van las texturas BC de este juego en este teléfono. */
    enum class Target {
        /** No se transcodifica: BC nativo, sin medir, sin destino, o el juego no es NVN. */
        OFF,
        /** Solo BC7 y BC6H transcodifican (a ASTC 4x4); BC1–BC5 siguen por CPU. */
        ASTC,
        /** Solo BC1–BC5 transcodifican (a ETC2 o EAC); BC7 y BC6H siguen por CPU. */
        ETC2,
        /** BC7 y BC6H van a ASTC y BC1–BC5 van a ETC2 o EAC (cada familia a su destino). */
        MIXED,
    }

    /** Por qué salió ese destino (la línea que el detalle del juego muestra). */
    enum class Reason {
        /** La GPU comprime BC de forma nativa: nada que transcodificar. */
        BC_NATIVE,
        /** La compresión BC todavía no está medida (o el destino no se midió). */
        UNKNOWN,
        /** Sin BC nativo, pero tampoco ASTC ni ETC2: la CPU sigue decodificando. */
        NO_TARGET,
        /** El juego dibuja con OpenGL: el controlador del teléfono maneja sus texturas. */
        GL_GAME,
        /** El juego dibuja con otra interfaz que no es NVN (Vulkan: no se puede portar). */
        OTHER_API,
        /** El destino es ASTC (solo BC7 y BC6H; BC1–BC5 siguen por CPU). */
        ASTC,
        /** El destino es ETC2 o EAC (solo BC1–BC5; BC7 y BC6H siguen por CPU). */
        ETC2,
        /** Cada familia va a su destino: BC7 y BC6H a ASTC, BC1–BC5 a ETC2 o EAC. */
        MIXED,
    }

    data class Decision(val target: Target, val reason: Reason)

    /**
     * El destino para este juego en este teléfono.
     *
     * [gameGraphics] es la interfaz del juego (`Ported.graphics`: "nvn",
     * "gl", "vulkan" o "" cuando el paquete no la trae); `null` o vacío es
     * "no se sabe todavía" y la decisión sale solo de las capacidades (el
     * porter aplica la puerta NVN al portar).
     *
     * La decisión es por familia de formatos, como el host: una familia sin
     * medir no se decide, y una familia sin destino medido sigue por CPU.
     */
    fun decide(caps: DeviceCapabilities, gameGraphics: String?): Decision =
        decide(caps.bcCompression, caps.astcCompression, caps.etc2Compression, gameGraphics)

    /**
     * La misma decisión, con las tres capacidades ya medidas (null = sin
     * medir, nunca "no lo tiene"): la usa el auto-perfil de porteo
     * ([ConfigSelector.portProfile]), que recibe las capacidades sueltas y
     * no el objeto entero.
     */
    fun decide(
        bcCompression: Boolean?,
        astcCompression: Boolean?,
        etc2Compression: Boolean?,
        gameGraphics: String?,
    ): Decision {
        when (gameGraphics?.trim()?.lowercase()) {
            "gl" -> return Decision(Target.OFF, Reason.GL_GAME)
            null, "", "nvn" -> { /* la decisión sale de las capacidades */ }
            else -> return Decision(Target.OFF, Reason.OTHER_API)
        }
        if (bcCompression == true) return Decision(Target.OFF, Reason.BC_NATIVE)
        if (bcCompression == null) return Decision(Target.OFF, Reason.UNKNOWN)
        // Sin BC nativo (medido): cada familia va a su destino.
        if (astcCompression == true && etc2Compression == true) return Decision(Target.MIXED, Reason.MIXED)
        if (astcCompression == true) return Decision(Target.ASTC, Reason.ASTC)
        if (etc2Compression == true) return Decision(Target.ETC2, Reason.ETC2)
        if (astcCompression == false && etc2Compression == false) {
            return Decision(Target.OFF, Reason.NO_TARGET)
        }
        // Una de las dos familias quedó sin medir: no se puede elegir.
        return Decision(Target.OFF, Reason.UNKNOWN)
    }
}
