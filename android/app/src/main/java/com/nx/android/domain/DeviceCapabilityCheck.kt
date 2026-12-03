// Ruta en el repo: android/app/src/main/java/com/nx/android/domain/DeviceCapabilityCheck.kt
package com.nx.android.domain

import com.nx.android.data.library.GameProfile

/**
 * La comparación de las capacidades del teléfono con lo que un juego pide
 * (Fase 2): los `requires` de su `android.tsv` (`bcn`, `vulkan13`: los únicos
 * dos documentados, `docs/ARCHITECTURE.md`, "Game profiles on Android") y el
 * perfil técnico del jugador (Fase 1, sobre todo su `vulkan11Fallback`).
 *
 * El veredicto, de peor a mejor (la peor manda, como en el chequeo de la
 * Fase 1):
 * - [Verdict.INCOMPATIBLE]: no compatible. Solo por motivos duros y
 *   verificados: el juego pide Vulkan 1.3 y no hay ni sistema 1.3 ni ruta de
 *   controlador que lo dé (en Mali/PowerVR/Xclipse Turnip no corre, así que
 *   un Turnip instalado no vale); el host no puede iniciar pases (ni
 *   renderizado dinámico ni imageless framebuffers con render pass 2: el host
 *   muere en arranque, `gfx_vk_core.c`: "the device has neither dynamic
 *   rendering nor imageless framebuffers with render pass 2: passes cannot be
 *   begun"); el teléfono no es de 64 bits; o no cabe ni el archivo base para
 *   portar.
 * - [Verdict.COMPAT_MODE]: requiere modo de compatibilidad. Corre, pero solo
 *   con el preajuste de Compatibilidad y por la ruta de compatibilidad: con
 *   Turnip en un Adreno, o intentándolo con el Vulkan 1.1 del sistema porque
 *   el jugador lo pidió (`vulkan11Fallback`).
 * - [Verdict.LIMITED]: compatible, con limitaciones. Corre, pero con algo en
 *   contra: poca RAM, poco espacio para el trabajo del port, sin perfil o con
 *   un perfil sin probar, texturas BC por CPU (más lento), o algo que no se
 *   pudo comprobar y que el host necesita (la versión de Vulkan, el
 *   renderizado dinámico).
 * - [Verdict.COMPATIBLE]: compatible. Nada en contra que se sepa.
 *
 * Lo no comprobado nunca da "no compatible": un `null` (la sonda nativa no
 * corrió o no pudo medir) es "no se sabe" y queda en [Result.unverified] con
 * su nota, no en [Result.missing]. Con datos reales de sonda, un `false`
 * verificado sí baja el veredicto donde corresponde: sin renderizado
 * dinámico ni imageless framebuffers, el host muere en arranque y es
 * [Verdict.INCOMPATIBLE]; sin BC, solo [Verdict.LIMITED] (el host decodifica
 * por CPU). La clase del controlador ([DeviceCapabilities.vulkanDriverKind])
 * solo se usa para no marcar como sin verificar una ruta Turnip que la
 * sonda ya confirmó; no cambia ningún veredicto por sí sola. Lo que falta
 * de verdad queda en [Result.missing]: una entrada por capacidad, con la
 * ruta que no se puede usar (`blockedPath`) y el detalle, para el
 * diagnóstico. Ni el veredicto ni el diagnóstico impiden nunca iniciar un
 * juego: esto solo informa y recomienda; el botón de ejecutar no lee este
 * resultado.
 *
 * Los juegos con `graphics = "gl"` (p. ej. FM24 Touch) dibujan con el GLES
 * del teléfono (`gl_android.c`), no con Vulkan: las reglas de Vulkan no les
 * aplican. Los de `graphics = "nvn"` (o sin dato) sí: el host reescribe NVN
 * sobre Vulkan.
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
object DeviceCapabilityCheck {

    /** El veredicto de la comparación (4 niveles, de peor a mejor en el código). */
    enum class Verdict { COMPATIBLE, LIMITED, COMPAT_MODE, INCOMPATIBLE }

    /**
     * Una capacidad que falta, para el diagnóstico: qué falta (`id`), qué ruta
     * no se puede usar por ello (`blockedPath`: `system_driver`,
     * `gpu_textures`, `passes`, `smooth_play`, `port`, `port_workspace`,
     * `run`) y el detalle (`detail`: "1.1", "3 GB / 4 GB"...). Solo lo
     * confirmado: lo no comprobado va a [Result.unverified], no aquí. No
     * lleva nada personal: ni rutas de juegos ni nombres de archivos.
     */
    data class MissingCapability(val id: String, val blockedPath: String, val detail: String = "")

    /**
     * Una nota del diagnóstico (un texto en los recursos, no aquí): el estado
     * del perfil, la ruta de compatibilidad que se usará, o lo que se sabe de
     * la familia de GPU de este teléfono.
     */
    enum class Note {
        NO_PROFILE, WIP, BOOTS, EXPERIMENTAL,
        TURNIP_ONLY, TRY_VULKAN11, TURNIP_NOT_FOR_GPU,
        MALI_RENDERING, POWERVR_UNTESTED, XCLIPSE_UNTESTED, UNKNOWN_GPU,
        ADRENO_6XX, IMAGELESS_ONLY,
    }

    data class Result(
        val verdict: Verdict,
        val missing: List<MissingCapability>,
        val unverified: List<String>, // ids de capacidades no comprobadas ("bc", "dynamic_rendering"...)
        val recommendedPreset: GameProfilePreset,
        val notes: List<Note>,
    )

    private const val GB = 1024L * 1024 * 1024

    private fun gb(bytes: Long): String = "${bytes / GB} GB"

    private fun rank(v: Verdict): Int = when (v) {
        Verdict.INCOMPATIBLE -> 3
        Verdict.COMPAT_MODE -> 2
        Verdict.LIMITED -> 1
        Verdict.COMPATIBLE -> 0
    }

    /**
     * La comparación de un juego con este teléfono.
     *
     * @param profile el perfil del juego (null cuando la app no tiene ninguno)
     * @param technicalProfile el perfil técnico del jugador (Fase 1; null cuando
     *   todavía no hay uno: su `vulkan11Fallback` decide si se intenta con 1.1)
     * @param caps lo que este teléfono tiene (leído y cacheado por la Fase 2)
     * @param gameFileSizeBytes el tamaño del archivo base, solo al portar (null = no se mira el espacio)
     * @param selectedDriverIsTurnip el controlador elegido para este juego es un Turnip instalado
     * @param experimental el port ya hecho fue experimental (la biblioteca lo sabe por el paquete)
     */
    fun check(
        profile: GameProfile?,
        technicalProfile: GameTechnicalProfile?,
        caps: DeviceCapabilities,
        gameFileSizeBytes: Long? = null,
        selectedDriverIsTurnip: Boolean = false,
        experimental: Boolean = false,
    ): Result {
        val missing = mutableListOf<MissingCapability>()
        val unverified = mutableListOf<String>()
        val notes = mutableListOf<Note>()
        val severities = mutableListOf<Verdict>()

        // El estado del perfil: lo que el perfil mismo dice de lo probado que está.
        when {
            profile == null -> {
                severities += Verdict.LIMITED
                notes += Note.NO_PROFILE
            }
            profile.status == "wip" -> {
                severities += Verdict.LIMITED
                notes += Note.WIP
            }
            profile.status == "boots" -> {
                severities += Verdict.LIMITED
                notes += Note.BOOTS
            }
            profile.status == "experimental" || experimental -> {
                severities += Verdict.LIMITED
                notes += Note.EXPERIMENTAL
            }
        }

        // Los juegos GL no usan Vulkan: las reglas de Vulkan no les aplican.
        val usesVulkan = profile?.graphics != "gl"
        val turnipAvailable = caps.turnipInstalled || selectedDriverIsTurnip

        if (usesVulkan) {
            val requires = profile?.requires ?: emptyList()

            // Vulkan 1.3: lo pide el perfil, ¿de dónde sale en este teléfono?
            if ("vulkan13" in requires) {
                when {
                    caps.hasVulkan13 -> { /* el sistema mismo lo tiene: nada que decir */ }
                    turnipAvailable && caps.gpuFamily.supportsTurnip -> {
                        severities += Verdict.COMPAT_MODE
                        missing += MissingCapability("vulkan13", "system_driver", caps.vulkanVersionString())
                        notes += Note.TURNIP_ONLY
                    }
                    turnipAvailable && caps.gpuFamily == GpuFamily.UNKNOWN -> {
                        // Turnip instalado, pero la GPU no se pudo identificar: no
                        // se puede afirmar que le valga (el host lo comprueba al
                        // arrancar). Modo de compatibilidad, no "no compatible".
                        // Salvo que la sonda ya lo haya confirmado: si el
                        // controlador activo ES Turnip (`vulkanDriverKind ==
                        // "turnip"`), la ruta está verificada y no va a
                        // `unverified` (decirlo sería falso con datos reales).
                        severities += Verdict.COMPAT_MODE
                        missing += MissingCapability("vulkan13", "system_driver", caps.vulkanVersionString())
                        notes += Note.TURNIP_ONLY
                        if (caps.vulkanDriverKind != "turnip") unverified += "turnip_match"
                    }
                    turnipAvailable -> {
                        // Turnip instalado en una GPU que no es Adreno: no da
                        // Vulkan 1.3 (Turnip es el controlador de Mesa para Adreno).
                        severities += Verdict.INCOMPATIBLE
                        missing += MissingCapability("vulkan13", "system_driver", caps.vulkanVersionString())
                        notes += Note.TURNIP_NOT_FOR_GPU
                    }
                    technicalProfile?.vulkan11Fallback == true -> {
                        severities += Verdict.COMPAT_MODE
                        missing += MissingCapability("vulkan13", "system_driver", caps.vulkanVersionString())
                        notes += Note.TRY_VULKAN11
                    }
                    !caps.vulkanKnown -> {
                        severities += Verdict.LIMITED
                        unverified += "vulkan13"
                    }
                    else -> {
                        severities += Verdict.INCOMPATIBLE
                        missing += MissingCapability("vulkan13", "system_driver", caps.vulkanVersionString())
                    }
                }
            }

            // Compresión BC: si falta, el host decodifica por CPU (gfx_vk_tex.c
            // `bc_decode`): más lento, pero no impide jugar. Si no se comprobó,
            // solo se dice.
            if ("bcn" in requires) {
                when (caps.bcCompression) {
                    false -> {
                        severities += Verdict.LIMITED
                        missing += MissingCapability("bc", "gpu_textures")
                    }
                    null -> unverified += "bc"
                    true -> { /* la GPU comprime BC: nada que decir */ }
                }
            }

            // Los pases: el host necesita renderizado dinámico o imageless
            // framebuffers con render pass 2 (si no, muere en arranque). En
            // Vulkan 1.3 son del núcleo (inferido de la versión); en 1.1/1.2
            // solo los confirma la sonda nativa, que todavía no existe.
            when {
                caps.hasVulkan13 || caps.dynamicRendering == true -> { /* el host puede iniciar pases */ }
                caps.imagelessFramebuffer == true -> notes += Note.IMAGELESS_ONLY
                caps.dynamicRendering == false && caps.imagelessFramebuffer == false -> {
                    severities += Verdict.INCOMPATIBLE
                    missing += MissingCapability("dynamic_rendering", "passes")
                }
                else -> {
                    unverified += "dynamic_rendering"
                    severities += Verdict.LIMITED
                }
            }
        }

        // RAM: muy poca para un port de Switch (la misma marca que la Fase 1).
        if (caps.totalRamBytes > 0 && caps.totalRamBytes < DeviceCapabilities.LOW_RAM_BYTES) {
            severities += Verdict.LIMITED
            missing += MissingCapability("ram", "smooth_play", "${gb(caps.totalRamBytes)} / ${gb(DeviceCapabilities.LOW_RAM_BYTES)}")
        }

        // ABI: sin 64 bits no corre nada de lo que porta la app (todo es arm64).
        if (caps.abisKnown && !caps.hasArm64) {
            severities += Verdict.INCOMPATIBLE
            missing += MissingCapability("arm64", "run")
        } else if (!caps.abisKnown) {
            unverified += "abi"
        }

        // Espacio: solo al portar, cuando se conoce el archivo base.
        if (gameFileSizeBytes != null && gameFileSizeBytes > 0 && caps.freeSpaceBytes > 0) {
            when {
                caps.freeSpaceBytes < gameFileSizeBytes -> {
                    severities += Verdict.INCOMPATIBLE
                    missing += MissingCapability("space", "port", "${gb(caps.freeSpaceBytes)} / ${gb(gameFileSizeBytes)}")
                }
                caps.freeSpaceBytes < gameFileSizeBytes * 2 -> {
                    severities += Verdict.LIMITED
                    missing += MissingCapability("space", "port_workspace", "${gb(caps.freeSpaceBytes)} / ${gb(gameFileSizeBytes * 2)}")
                }
            }
        }

        // La familia de GPU: notas, nunca un veredicto por sí solas (salvo la
        // ruta Turnip de arriba, que es un hecho: Turnip es de Adreno).
        when (caps.gpuFamily) {
            GpuFamily.MALI -> notes += Note.MALI_RENDERING
            GpuFamily.POWERVR -> notes += Note.POWERVR_UNTESTED
            GpuFamily.XCLIPSE -> notes += Note.XCLIPSE_UNTESTED
            GpuFamily.UNKNOWN -> {
                notes += Note.UNKNOWN_GPU
                if ("gpu" !in unverified) unverified += "gpu"
            }
            GpuFamily.ADRENO -> if (caps.adrenoGeneration == 6) notes += Note.ADRENO_6XX
            GpuFamily.NVIDIA, GpuFamily.OTHER -> { /* sin nota propia */ }
        }

        val verdict = severities.maxByOrNull { rank(it) } ?: Verdict.COMPATIBLE
        return Result(
            verdict = verdict,
            missing = missing,
            unverified = unverified,
            recommendedPreset = presetFor(caps, verdict, missing),
            notes = notes,
        )
    }

    /**
     * El preajuste recomendado para ESTE juego en ESTE teléfono: el del
     * veredicto y de lo que falta. El jugador puede cambiarlo siempre (el
     * selector de la pantalla lo deja); esto solo siembra el perfil nuevo.
     */
    fun recommendPreset(
        caps: DeviceCapabilities,
        profile: GameProfile?,
        technicalProfile: GameTechnicalProfile?,
    ): GameProfilePreset = check(profile, technicalProfile, caps).recommendedPreset

    /**
     * El preajuste recomendado para ESTE teléfono, sin juego: lo que siembra
     * un perfil nuevo (GameTechnicalProfileRepositoryImpl.profileFor). Un
     * teléfono justo (Vulkan 1.1, poca RAM, GPU sin identificar, Adreno 6xx)
     * empieza en Compatibilidad; uno fuerte (Vulkan 1.3 de fábrica y 8 GB o
     * más) en Calidad; el resto en Equilibrado.
     */
    fun recommendPreset(caps: DeviceCapabilities): GameProfilePreset = when {
        !caps.hasVulkan13 || caps.totalRamBytes in 1 until DeviceCapabilities.LOW_RAM_BYTES ||
            caps.gpuFamily == GpuFamily.UNKNOWN || caps.adrenoGeneration == 6 ->
            GameProfilePreset.COMPATIBILITY
        caps.totalRamBytes >= 8 * GB && caps.gpuFamily in setOf(GpuFamily.ADRENO, GpuFamily.MALI) &&
            (caps.gpuFamily != GpuFamily.ADRENO || caps.adrenoGeneration >= 7) ->
            GameProfilePreset.QUALITY
        else -> GameProfilePreset.BALANCED
    }

    /** El preajuste por el veredicto de un juego concreto. */
    private fun presetFor(
        caps: DeviceCapabilities,
        verdict: Verdict,
        missing: List<MissingCapability>,
    ): GameProfilePreset = when (verdict) {
        Verdict.INCOMPATIBLE, Verdict.COMPAT_MODE -> GameProfilePreset.COMPATIBILITY
        Verdict.LIMITED -> {
            val weak = missing.any { it.id == "ram" || it.id == "vulkan13" } ||
                !caps.hasVulkan13 || caps.gpuFamily == GpuFamily.UNKNOWN
            if (weak) GameProfilePreset.COMPATIBILITY else GameProfilePreset.BALANCED
        }
        Verdict.COMPATIBLE -> recommendPreset(caps)
    }
}
