package com.nx.android.domain

/**
 * La familia de la GPU de este teléfono (Fase 2), sacada del nombre que el
 * propio controlador GLES dice de sí mismo (`GL_RENDERER`, leído por
 * [com.nx.android.data.GlRendererProbe] sin código nativo).
 *
 * Las familias son las que el propio host conoce (`nxnative/dm/android/
 * gfx_vk_quirks.c`: Qualcomm 0x5143, ARM 0x13B5, Imagination 0x1010, Samsung
 * 0x144D; y `vk_driver_kind()`: "qualcomm", "turnip", "mali", "panvk",
 * "xclipse", "powervr"). La app no inventa familias nuevas: si el nombre no
 * dice ninguna conocida, es [OTHER] cuando hay nombre y [UNKNOWN] cuando ni
 * siquiera se pudo leer (entonces ninguna regla que dependa de la familia se
 * pronuncia: el diagnóstico lo dice, no adivina).
 *
 * Puro Kotlin, sin Android: las pruebas corren en la JVM.
 */
enum class GpuFamily {
    ADRENO,
    MALI,
    POWERVR,
    XCLIPSE,
    NVIDIA,
    OTHER,
    UNKNOWN,
    ;

    companion object {
        /**
         * La familia por el nombre del controlador GLES (`GL_RENDERER`, por
         * ejemplo "Adreno (TM) 642L", "Mali-G710 MC10", "PowerVR Rogue
         * GE8320"). No distingue el controlador del sistema de uno
         * instalado (Turnip no cambia el GLES del sistema): la familia es
         * la del hardware.
         */
        fun fromRenderer(renderer: String?): GpuFamily {
            if (renderer.isNullOrBlank()) return UNKNOWN
            val r = renderer.lowercase()
            return when {
                "adreno" in r -> ADRENO
                "mali" in r -> MALI
                "powervr" in r -> POWERVR
                "xclipse" in r -> XCLIPSE
                "nvidia" in r || "tegra" in r -> NVIDIA
                else -> OTHER
            }
        }

        /**
         * La generación de un Adreno por su nombre ("Adreno (TM) 642L" -> 6,
         * "Adreno (TM) 830" -> 8): solo el primer dígito del modelo. 0 =
         * no es Adreno o no se pudo leer el modelo. Es una pista para las
         * notas y el preajuste recomendado, no un veredicto: un 6xx no es
         * "no compatible" por ser 6xx, es "Vulkan 1.1 de fábrica" cuando su
         * versión de Vulkan lo dice.
         */
        fun adrenoGeneration(renderer: String?): Int {
            if (renderer.isNullOrBlank()) return 0
            val m = Regex("adreno[^0-9]*([0-9])", RegexOption.IGNORE_CASE).find(renderer)
                ?: return 0
            return m.groupValues[1].toIntOrNull() ?: 0
        }
    }

    /**
     * Turnip (el controlador Vulkan que la app trae e instala) solo corre en
     * Adreno: es el controlador de Mesa para Adreno (`Drivers.kt`:
     * "Mesa's Turnip for Adreno"; el host lo carga por adrenotools y
     * comprueba en arranque que dé una GPU Vulkan 1.3, `drv_has_gpu`). En
     * Mali, PowerVR o Xclipse un Turnip instalado no da Vulkan 1.3: no hay
     * ruta de controlador en la app para esas familias (PanVK existe como
     * controlador Mesa para Mali, pero la app no lo trae ni está probado:
     * ver NOTAS.md).
     */
    val supportsTurnip: Boolean get() = this == ADRENO

    /**
     * Dónde puede salir Vulkan 1.3 en esta familia: en Adreno, del sistema o
     * de Turnip; en las demás, solo del sistema (del controlador de fábrica).
     */
    val vulkan13NeedsSystemDriver: Boolean get() = this != ADRENO
}
