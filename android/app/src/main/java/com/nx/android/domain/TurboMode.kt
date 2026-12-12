package com.nx.android.domain

/**
 * El Modo Turbo de KYVREN (Sistema Dual Fase 3): un solo interruptor para las
 * piezas de rendimiento que el host ya traía — las pistas de CPU de Android
 * (ADPF), el reloj alto de la GPU Adreno solo cuando el juego va por debajo
 * de su objetivo (`DM_GPU_TURBO=need`) y el hilo de replay en los núcleos
 * grandes solo mientras va lento (`DM_PIN_REPLAY`, forma need-big).
 *
 * La decisión vive en el host (`dm_perf_policy.h`, `DM_TURBO` en el env.txt
 * del paquete): activado, cada pieza corre solo donde el paquete o el perfil
 * no eligieron otra cosa; desactivado, las tres se apagan diga lo que diga el
 * paquete — el OFF del jugador se respeta, no es un defecto que el perfil
 * pueda votar en contra. Este archivo es solo el lado puro de la app: el
 * defecto (activado), la fila que se escribe y los textos que lee el jugador.
 * Sin Android ni archivos: las pruebas corren en la JVM.
 */
object TurboMode {

    /** Prendido por defecto: quien nunca tocó el interruptor juega con Turbo. */
    const val DEFAULT_ENABLED = true

    /** La fila de env.txt que el host lee al arrancar (`DM_TURBO`, settings.tsv). */
    fun envRow(enabled: Boolean): String = "DM_TURBO=" + if (enabled) "1" else "0"

    /** El título de la tarjeta en Configuración. */
    const val TITLE = "Modo Turbo"

    /**
     * La descripción honesta, con el coste térmico dicho antes de activarlo:
     * más reloj es más calor, y el gobernador térmico pausa el trabajo de
     * fondo (precalentamiento y prefetch), nunca los fps del juego.
     */
    fun description(enabled: Boolean): String =
        if (enabled) {
            "Activado: KYVREN pide los núcleos grandes y el reloj alto de la GPU solo " +
                "cuando el juego lo necesita. Cuesta más calor y más batería que sin Turbo; " +
                "si el teléfono se calienta mucho, el trabajo de fondo se pausa solo y " +
                "el juego sigue a su velocidad."
        } else {
            "Desactivado: el juego corre con los relojes y núcleos que Android elija, " +
                "sin pistas de rendimiento. Menos calor y menos batería; algunos juegos " +
                "pueden ir más lentos o con tirones. Se respeta en todos los juegos."
        }
}
