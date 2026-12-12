package com.nx.android.domain.drivers

/**
 * Auto-driver (KYVREN Sistema Dual, Fase 1): la decisión pura de qué driver
 * Vulkan selecciona la app sola para un juego cuya regla
 * (porter/driver_rules.tsv) pide Turnip. El porter deja el pedido en el pack
 * (NX2A_DRIVER_AUTO=turnip en env.txt); aquí se decide, sin Android, y
 * GameActivity lo aplica antes de arrancar el host.
 *
 * Las reglas, en orden:
 * 1. Sin pedido en el pack no hay auto-driver: manda el comportamiento de
 *    siempre (el driver incluido por defecto).
 * 2. La elección manual del jugador gana siempre: una fila DM_VK_DRIVER en el
 *    pack — vacía es el driver del sistema elegido a propósito, con ruta es
 *    el driver que eligió — no se reemplaza nunca. La única excepción es la
 *    fila que la propia app escribió por defecto con el Turnip incluido
 *    (Gen8) en un teléfono cuya Adreno no es Gen8: eso no fue una elección
 *    del jugador, fue el default, y la regla lo corrige.
 * 3. Turnip solo corre en Adreno: sin generación Adreno leída no se
 *    selecciona nada (no se adivina la GPU).
 * 4. Se elige el Turnip que corresponde a la generación: el incluido solo
 *    sirve en Gen8; en una Adreno 642L (Gen6) el del catálogo es el
 *    Turnip 710 v4.6. Si el que corresponde no está instalado, se descarga
 *    con el flujo que ya existe (DriverCatalog.download).
 */
object AutoDriver {

    /** Un driver instalado, en los términos que la decisión necesita. */
    data class Installed(val name: String, val label: String, val libraryPath: String, val shipped: Boolean)

    sealed interface Decision {
        /** No hay pedido de auto-driver en el pack. */
        data object NoRule : Decision

        /** El jugador ya eligió driver (o el del sistema): se respeta. */
        data object Manual : Decision

        /** Hay regla, pero la GPU no se leyó como Adreno: no se selecciona nada. */
        data object UnknownGpu : Decision

        /** Hay regla y Adreno, pero el catálogo no trae Turnip para esa generación. */
        data class NoRelease(val generation: Int) : Decision

        /** Seleccionar este driver ya instalado. */
        data class UseInstalled(val driver: Installed, val notice: String) : Decision

        /** Descargar este release del catálogo, instalarlo y seleccionarlo. */
        data class Download(val release: DriverRelease, val notice: String) : Decision
    }

    /** Las generaciones Adreno que cada nota del catálogo cubre. */
    fun generationsOf(note: DriverNote): Set<Int> = when (note) {
        DriverNote.GPU_8XX -> setOf(8)
        DriverNote.GPU_7XX -> setOf(7)
        DriverNote.GPU_7XX_ONE_UI -> setOf(7)
        DriverNote.GPU_6XX_7XX_8XX -> setOf(6, 7, 8)
        DriverNote.GPU_7XX_8XX_SWITCH -> setOf(7, 8)
    }

    /**
     * El release del catálogo que corresponde a una generación, o null si
     * ninguno la cubre. Preferencia: el hecho solo para esa generación, luego
     * el afinado para emulador de Switch, luego el genérico. El de OneUI
     * nunca se elige solo: es para una capa concreta de Samsung y elegirlo
     * sin saber la capa sería adivinar.
     */
    fun releaseFor(generation: Int, catalog: List<DriverRelease>): DriverRelease? {
        val covering = catalog.filter {
            generation in generationsOf(it.note) && it.note != DriverNote.GPU_7XX_ONE_UI
        }
        return covering.firstOrNull { generationsOf(it.note) == setOf(generation) }
            ?: covering.firstOrNull { it.note == DriverNote.GPU_7XX_8XX_SWITCH }
            ?: covering.firstOrNull()
    }

    /** ¿Este driver instalado es ese release del catálogo? Por nombre, sin rutas. */
    fun isRelease(driver: Installed, release: DriverRelease): Boolean {
        val name = driver.name.lowercase()
        val meta = release.metaName.lowercase()
        val title = release.title.lowercase()
        return name == meta || name == title || meta in name || name in meta
    }

    fun decide(
        marker: String?,
        manualRow: String?,
        shippedPath: String?,
        installed: List<Installed>,
        adrenoGeneration: Int,
        catalog: List<DriverRelease>,
    ): Decision {
        if (marker != "turnip") return Decision.NoRule
        val shipped = installed.firstOrNull { it.shipped }
        val defaultRow = manualRow != null && shippedPath != null && manualRow == shippedPath &&
            adrenoGeneration in 1..7
        if (manualRow != null && !defaultRow) return Decision.Manual
        if (adrenoGeneration <= 0) return Decision.UnknownGpu
        val release = releaseFor(adrenoGeneration, catalog)
            ?: return Decision.NoRelease(adrenoGeneration)
        val ready = installed.firstOrNull { isRelease(it, release) }
            ?: shipped?.takeIf { adrenoGeneration == 8 }
        if (ready != null) {
            return Decision.UseInstalled(
                ready,
                "Driver automático: uso ${ready.label} para este juego (regla Turnip).",
            )
        }
        return Decision.Download(
            release,
            "Driver automático: descargo ${release.title} para este juego (regla Turnip).",
        )
    }

    /**
     * ¿El default de siempre (el Turnip incluido, Gen8) puede escribirse en
     * este pack? Sin regla, sí, como siempre. Con regla Turnip y una Adreno
     * que no es Gen8, no: escribir un driver de otra generación es peor que
     * el driver del sistema, y la selección automática ya puso (o intentó
     * poner) el que corresponde.
     */
    fun shippedDefaultAllowed(marker: String?, adrenoGeneration: Int): Boolean =
        marker != "turnip" || adrenoGeneration == 0 || adrenoGeneration == 8
}
