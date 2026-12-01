package com.nx.android.domain

import com.nx.android.data.library.GameProfile

/**
 * El chequeo de compatibilidad de Switch One: antes de portar un juego (y antes de
 * ejecutarlo), la app dice si ese juego va a correr en ESTE teléfono o no.
 *
 * Es una predicción con dos datos: lo que el perfil del juego pide (su `android.tsv`:
 * `requires vulkan13`, el estado del perfil) y lo que este teléfono tiene (la versión
 * de Vulkan del sistema, si hay un Turnip instalado, la RAM y el espacio libre).
 * No es una garantía: un juego que pasa el chequeo igual puede fallar por otras
 * razones (un shader que falta, un archivo dañado), y uno que no lo pasa puede
 * correr igual si se le pone el controlador adecuado.
 *
 * Las reglas, en orden de importancia (la peor manda):
 * - Vulkan 1.3: si el perfil lo pide y el sistema no lo tiene, el juego no arranca
 *   con el controlador del sistema. Con un Turnip instalado (o elegido para este
 *   juego) puede correr, pero no es seguro: es un "puede". Si ni siquiera se pudo
 *   leer la versión de Vulkan del teléfono, el chequeo no se pronuncia.
 * - Perfil: sin perfil el port es un intento a ciegas; en curso, solo arranca o
 *   experimental son "puede correr, pero sin probar".
 * - RAM: por debajo de 4 GB el juego puede ir lento o cerrarse (los perfiles se
 *   probaron en teléfonos de 8 GB o más; la app ya tiene su opción de poca memoria
 *   para portar en máquinas justas).
 * - Espacio (solo al portar, cuando se conoce el archivo base): si no cabe ni el
 *   archivo, no se puede portar; si cabe justo, puede faltar espacio para el
 *   trabajo y el paquete (el port necesita más o menos el doble del archivo base).
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object CompatibilityCheck {

    /** La versión de Vulkan como la reporta Android (FEATURE_VULKAN_HARDWARE_VERSION). */
    const val VULKAN_1_1 = 0x00401000
    const val VULKAN_1_3 = 0x00403000

    /** Poca RAM para un port de Switch. */
    const val LOW_RAM_BYTES = 4L * 1024 * 1024 * 1024

    /** Lo que este teléfono tiene (lo lee DeviceCapsReader, una sola vez por pantalla). */
    data class DeviceCaps(
        val vulkanVersion: Int = 0, // 0 = no se pudo leer
        val turnipInstalled: Boolean = false,
        val totalRamBytes: Long = 0L,
        val freeSpaceBytes: Long = 0L,
    ) {
        /** El sistema mismo tiene Vulkan 1.3 (sin Turnip). */
        val hasVulkan13: Boolean get() = vulkanVersion >= VULKAN_1_3

        /** Se pudo leer alguna versión de Vulkan (1.1 o 1.3). */
        val vulkanKnown: Boolean get() = vulkanVersion != 0
    }

    /** El veredicto: sí, puede, no, o no se pudo comprobar. */
    enum class Verdict { OK, MAYBE, NO, UNKNOWN }

    /** El motivo del veredicto: una sola razón, la peor de las que aplican. */
    enum class Reason {
        PLAYABLE, NO_VULKAN13, TURNIP_ONLY, UNKNOWN_VULKAN,
        NO_PROFILE, WIP, BOOTS, EXPERIMENTAL, LOW_RAM, LOW_SPACE, NO_SPACE,
    }

    data class Result(val verdict: Verdict, val reason: Reason)

    /**
     * El chequeo de un juego en este teléfono.
     *
     * @param profile el perfil del juego (null cuando la app no tiene ninguno)
     * @param info lo que el porter leyó del archivo (null en la biblioteca, donde no se leyó)
     * @param caps lo que este teléfono tiene
     * @param gameFileSizeBytes el tamaño del archivo base, solo al portar (null = no se mira el espacio)
     * @param selectedDriverIsTurnip el controlador elegido para este juego es un Turnip instalado
     * @param experimental el port ya hecho fue experimental (la biblioteca lo sabe por el paquete)
     */
    fun check(
        profile: GameProfile?,
        info: GameInfo?,
        caps: DeviceCaps,
        gameFileSizeBytes: Long? = null,
        selectedDriverIsTurnip: Boolean = false,
        experimental: Boolean = false,
    ): Result {
        val findings = mutableListOf<Result>()

        // Vulkan 1.3: lo pide el perfil, ¿lo tiene el teléfono?
        if (profile?.requires?.contains("vulkan13") == true) {
            when {
                caps.hasVulkan13 -> { /* el sistema mismo lo tiene: nada que decir */ }
                caps.turnipInstalled || selectedDriverIsTurnip ->
                    findings += Result(Verdict.MAYBE, Reason.TURNIP_ONLY)
                !caps.vulkanKnown ->
                    findings += Result(Verdict.UNKNOWN, Reason.UNKNOWN_VULKAN)
                else -> findings += Result(Verdict.NO, Reason.NO_VULKAN13)
            }
        }

        // El estado del perfil: lo que el perfil mismo dice de lo probado que está.
        when {
            profile == null -> findings += Result(Verdict.MAYBE, Reason.NO_PROFILE)
            profile.status == "wip" -> findings += Result(Verdict.MAYBE, Reason.WIP)
            profile.status == "boots" -> findings += Result(Verdict.MAYBE, Reason.BOOTS)
            profile.status == "experimental" || info?.experimental == true || experimental ->
                findings += Result(Verdict.MAYBE, Reason.EXPERIMENTAL)
        }

        // RAM: muy poca para un port de Switch.
        if (caps.totalRamBytes > 0 && caps.totalRamBytes < LOW_RAM_BYTES) {
            findings += Result(Verdict.MAYBE, Reason.LOW_RAM)
        }

        // Espacio: solo al portar, cuando se conoce el archivo base.
        if (gameFileSizeBytes != null && gameFileSizeBytes > 0 && caps.freeSpaceBytes > 0) {
            when {
                caps.freeSpaceBytes < gameFileSizeBytes ->
                    findings += Result(Verdict.NO, Reason.NO_SPACE)
                caps.freeSpaceBytes < gameFileSizeBytes * 2 ->
                    findings += Result(Verdict.MAYBE, Reason.LOW_SPACE)
            }
        }

        if (findings.isEmpty()) return Result(Verdict.OK, Reason.PLAYABLE)
        // La peor manda: un "no" antes que un "no se sabe", y ese antes que un "puede".
        return findings.firstOrNull { it.verdict == Verdict.NO }
            ?: findings.firstOrNull { it.verdict == Verdict.UNKNOWN }
            ?: findings.firstOrNull { it.verdict == Verdict.MAYBE }
            ?: Result(Verdict.OK, Reason.PLAYABLE)
    }
}
