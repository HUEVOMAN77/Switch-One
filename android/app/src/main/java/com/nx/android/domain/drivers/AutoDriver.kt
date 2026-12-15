package com.nx.android.domain.drivers

/**
 * Auto-driver (KYVREN Sistema Dual, Fase 1): la decisión pura de qué driver
 * Vulkan selecciona la app sola. El porter deja el pedido en el pack cuando
 * porter/driver_rules.tsv tiene una regla para el juego
 * (NX2A_DRIVER_AUTO=turnip en env.txt); aquí se decide, sin Android, y
 * GameActivity lo aplica antes de arrancar el host.
 *
 * Las reglas, en orden:
 * 1. El default de la app es Turnip, pero el de la generación del teléfono,
 *    con regla o sin ella. Antes, sin regla, GameActivity ni leía la GPU y
 *    escribía el Turnip incluido (Gen8) en cualquier teléfono: en la
 *    Adreno 642L (Gen6) de Edward, Wonder se salvaba porque tiene regla y
 *    recibía el Turnip 710, y Ori (sin regla) entraba con el Gen8, que
 *    reporta otra GPU («Adreno 7c+ Gen 3»). Solo un pedido explícito
 *    distinto de Turnip (p. ej. «system») apaga la selección automática.
 * 2. La elección manual del jugador gana siempre: una fila DM_VK_DRIVER en el
 *    pack — vacía es el driver del sistema elegido a propósito, con ruta es
 *    el driver que eligió — no se reemplaza nunca. La única excepción es la
 *    fila que la propia app escribió por defecto con el Turnip incluido
 *    (Gen8) en un teléfono cuya Adreno no es Gen8: eso no fue una elección
 *    del jugador, fue el default, y la selección lo corrige. Así, un pack
 *    ya preparado con esa fila (Ori) se corrige al próximo arranque, sin
 *    repreparar.
 * 3. Turnip solo corre en Adreno: sin generación Adreno leída no se
 *    selecciona nada (no se adivina la GPU), y tampoco se escribe el Gen8
 *    incluido: un driver de otra generación es peor que el del sistema.
 * 4. Se elige el Turnip que corresponde a la generación: el incluido solo
 *    sirve en Gen8; en una Adreno 642L (Gen6) el del catálogo es el
 *    Turnip 710 v4.6, el probado en ese teléfono. El orden del catálogo es
 *    el orden de preferencia entre los genéricos: poner primero uno sin
 *    probar en la generación lo convierte en el automático (pasó con el
 *    Turnip v26.0.0 R8 de KIMCHI, librería vulkan.ad07xx.so con «unsupported
 *    gpu hacks», que cerró FighterZ en la 642L). Si el que corresponde no
 *    está instalado, se descarga con el flujo que ya existe
 *    (DriverCatalog.download).
 * 5. La fila que la propia app escribió al aplicar el automático lleva
 *    marcador (NX2A_DRIVER_AUTO_APPLIED, como el del universal): no es
 *    elección del jugador, así que cada arranque se vuelve a decidir y un
 *    cambio de catálogo o de respaldo se refleja sin repreparar. Sin el
 *    marcador, la fila escrita por el automático se leía como manual para
 *    siempre («sin selección automática: Manual» tras el crash del R8) y
 *    el driver que cerraba el juego quedaba fijo en bucle.
 * 6. Un driver que ya cerró este juego al arrancar (DriverFallback) no se
 *    vuelve a elegir solo: ni instalado ni descargando el mismo release.
 *    El juego queda con el del sistema hasta que el jugador elija a mano
 *    u otro automático seguro.
 */
object AutoDriver {

    /** Un driver instalado, en los términos que la decisión necesita. */
    data class Installed(val name: String, val label: String, val libraryPath: String, val shipped: Boolean)

    sealed interface Decision {
        /** El pack pide explícitamente no usar Turnip automático. */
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
     * ninguno la cubre. En Gen7 manda el afinado para emulador de Switch
     * (el catálogo lo pone primero por eso); en el resto, el hecho solo
     * para esa generación (en Gen8, el incluido), luego el de Switch y
     * luego el genérico. El de OneUI nunca se elige solo: es para una capa
     * concreta de Samsung y elegirlo sin saber la capa sería adivinar.
     */
    fun releaseFor(
        generation: Int,
        catalog: List<DriverRelease>,
        excluded: Set<DriverRelease> = emptySet(),
    ): DriverRelease? {
        val covering = catalog.filter {
            it !in excluded &&
                generation in generationsOf(it.note) && it.note != DriverNote.GPU_7XX_ONE_UI
        }
        if (generation == 7) {
            covering.firstOrNull { it.note == DriverNote.GPU_7XX_8XX_SWITCH }?.let { return it }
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
        autoApplied: Boolean = false,
        failedPaths: Set<String> = emptySet(),
    ): Decision {
        if (marker != null && marker != "turnip") return Decision.NoRule
        val shipped = installed.firstOrNull { it.shipped }
        val defaultRow = manualRow != null && shippedPath != null && manualRow == shippedPath &&
            adrenoGeneration in 1..7
        // La fila del propio automático no es elección del jugador: se
        // vuelve a decidir en cada arranque (regla 5).
        if (manualRow != null && !defaultRow && !autoApplied) return Decision.Manual
        if (adrenoGeneration <= 0) return Decision.UnknownGpu
        // Los releases cuyo driver instalado ya cerró este juego quedan
        // fuera, para no descargar de nuevo el mismo que falló (regla 6).
        val failedReleases = catalog.filter { release ->
            installed.any { it.libraryPath in failedPaths && isRelease(it, release) }
        }.toSet()
        val release = releaseFor(adrenoGeneration, catalog, failedReleases)
            ?: return Decision.NoRelease(adrenoGeneration)
        val ready = installed.firstOrNull {
            it.libraryPath !in failedPaths && isRelease(it, release)
        } ?: shipped?.takeIf {
            adrenoGeneration == 8 && it.libraryPath !in failedPaths
        }
        if (ready != null) {
            return Decision.UseInstalled(
                ready,
                "Driver automático: uso ${ready.label} para este juego.",
            )
        }
        return Decision.Download(
            release,
            "Driver automático: descargo ${release.title} para este juego.",
        )
    }

    /**
     * ¿El Turnip incluido (Gen8) puede escribirse como default en este
     * pack? Solo con una Adreno Gen8 leída, haya regla o no: en otra
     * generación (o sin generación leída) escribir un driver de otra
     * generación es peor que el driver del sistema, y la selección
     * automática ya puso (o intentó poner) el que corresponde. El marcador
     * ya no decide esto; queda en la firma para los llamadores.
     */
    fun shippedDefaultAllowed(marker: String?, adrenoGeneration: Int): Boolean =
        adrenoGeneration == 8

    /**
     * Precedencia del driver universal de Configuración: la elección por
     * juego gana siempre, el universal gana sobre el automático, y sin
     * universal elegido todo queda como hoy. La fila que la propia app
     * escribió al aplicar el universal ([globalApplied]) no es elección
     * por juego: si el universal cambia o se quita, esa fila se reemplaza
     * o se retira. Tampoco bloquea la fila default del Turnip incluido
     * en una generación que no es la suya, igual que en [decide].
     */
    fun globalApplies(
        manualRow: String?,
        shippedPath: String?,
        adrenoGeneration: Int,
        globalRow: String?,
        globalApplied: Boolean,
        autoApplied: Boolean = false,
    ): Boolean {
        if (globalRow == null) return false
        if (globalApplied) return true
        // La fila del automático no bloquea al universal: el universal
        // gana sobre el automático, y esa fila la escribió el automático.
        if (autoApplied) return true
        if (manualRow == null) return true
        val defaultRow = shippedPath != null && manualRow == shippedPath &&
            adrenoGeneration in 1..7
        return defaultRow
    }
}
