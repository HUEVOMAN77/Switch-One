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
 *   las texturas BC se decodifican por CPU cuando la GPU no tiene BC
 *   (`nxnative/dm/android/gfx_vk_tex.c`, `bc_decode`). Un juego que dibuja
 *   con OpenGL usa el controlador GLES del teléfono para sus texturas y el
 *   pedido no aplica. Un juego que dibuja con Vulkan no se puede portar.
 * - Solo cuando la sonda midió que la GPU NO tiene compresión BC. Con BC
 *   nativo (Adreno, incluido el Nova 10 de Edward: Adreno 642L) no hay nada
 *   que transcodificar. Sin medir, no se decide: `null` es "no comprobado",
 *   nunca "no lo tiene".
 * - El destino es ASTC cuando la sonda midió ASTC LDR, y ETC2 cuando midió
 *   ETC2 y no ASTC. ASTC va primero: bloque 4x4 como BC, con alfa, y es el
 *   formato que Mali, PowerVR y Xclipse traen junto a BC ausente; ETC2 es
 *   el destino de reserva. Sin ASTC ni ETC2 medidos, no hay destino: la
 *   decodificación por CPU sigue.
 *
 * Lo que esta decisión NO es:
 *
 * - No es la decisión del host. El host vuelve a decidir al arrancar con el
 *   controlador ACTIVO (el del sistema o el Turnip que el juego tenga
 *   elegido): la sonda solo mide el controlador del sistema, así que esta
 *   predicción vale para ese controlador. En el detalle del juego la línea
 *   solo se muestra cuando el juego corre con el controlador del sistema.
 * - No es una promesa de rendimiento. No hay medición de antes/después en
 *   ningún teléfono: el transcodificador no está en el host todavía
 *   (`nxnative/dm/gfx/tex/nvn_transcode.h` es el punto de inserción y hoy
 *   devuelve "no disponible", con lo que el host sigue decodificando por
 *   CPU). Lo que se decide aquí es el destino, no la mejora.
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
        /** BC a ASTC 4x4 (el destino preferido cuando la GPU lo tiene). */
        ASTC,
        /** BC a ETC2 (el destino de reserva cuando no hay ASTC). */
        ETC2,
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
        /** El destino es ASTC. */
        ASTC,
        /** El destino es ETC2. */
        ETC2,
    }

    data class Decision(val target: Target, val reason: Reason)

    /**
     * El destino para este juego en este teléfono.
     *
     * [gameGraphics] es la interfaz del juego (`Ported.graphics`: "nvn",
     * "gl", "vulkan" o "" cuando el paquete no la trae); `null` o vacío es
     * "no se sabe todavía" y la decisión sale solo de las capacidades (el
     * porter aplica la puerta NVN al portar).
     */
    fun decide(caps: DeviceCapabilities, gameGraphics: String?): Decision {
        when (gameGraphics?.trim()?.lowercase()) {
            "gl" -> return Decision(Target.OFF, Reason.GL_GAME)
            null, "", "nvn" -> { /* la decisión sale de las capacidades */ }
            else -> return Decision(Target.OFF, Reason.OTHER_API)
        }
        if (caps.bcCompression == true) return Decision(Target.OFF, Reason.BC_NATIVE)
        if (caps.bcCompression == null) return Decision(Target.OFF, Reason.UNKNOWN)
        // Sin BC nativo (medido): el destino es el primer formato medido.
        if (caps.astcCompression == true) return Decision(Target.ASTC, Reason.ASTC)
        if (caps.etc2Compression == true) return Decision(Target.ETC2, Reason.ETC2)
        if (caps.astcCompression == false && caps.etc2Compression == false) {
            return Decision(Target.OFF, Reason.NO_TARGET)
        }
        // Uno de los dos destinos quedó sin medir: no se puede elegir.
        return Decision(Target.OFF, Reason.UNKNOWN)
    }
}
