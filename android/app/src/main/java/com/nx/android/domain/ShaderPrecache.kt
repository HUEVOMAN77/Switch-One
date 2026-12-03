package com.nx.android.domain

/**
 * El precalentamiento de sombreadores de UN juego (ítem 2 de rendimiento):
 * qué significa que un juego esté "precalentado" y cuándo lo está.
 *
 * Lo que el ítem 2 pedía al pie de la letra —compilar los pipelines en
 * segundo plano al terminar el porteo y guardarlos por Title ID— NO se
 * puede hacer desde Kotlin, y este archivo no lo finge. La evidencia está
 * en NOTAS.md; el resumen, verificado en el host (rama `arm`):
 *
 * - Un pipeline de gráficos solo existe dentro de una partida: su clave
 *   (`pkey`) sale del estado del juego en ese momento (destinos de
 *   render, formatos, rasterización), así que sin jugar no hay nada que
 *   compilar. El host los crea en el hilo de replay y los anota en
 *   `vk_pipelines.bin` (`gfx_vk_exec_pipelines.inc`, `prewarm_start`).
 * - Un pipeline de cómputo sí depende solo de su shader, pero también
 *   solo se crea dentro del host con un `VkDevice` (`compute_build`,
 *   `gfx_vk_exec_xfb.inc`); el host no tiene ningún modo sin pantalla
 *   ni ninguna entrada para calentarlos desde fuera.
 * - La caché `vk_pipeline_cache.bin` solo la escribe el host mientras el
 *   juego corre (guardados por ráfaga y por temporizador,
 *   `gfx_vk_pipeline_cache.inc`); desde Kotlin no se puede fabricar un
 *   contenido válido para el controlador.
 *
 * Lo que SÍ hace este ítem, y lo que este archivo modela: armar el
 * precalentamiento que el host ya trae, en el momento del porteo, por
 * Title ID. El host ya calienta en el próximo arranque lo que la primera
 * partida dejó anotado —los pipelines de gráficos desde
 * `vk_pipelines.bin` y los de cómputo desde `vk_compute_pipes.bin`, con
 * tope `DM_VK_COMPUTE_WARM_MAX` (por defecto 256)—, pero en un teléfono
 * como el de Edward el perfil recomendado es Compatibilidad y su modo de
 * sombreadores es `ON_DEMAND`, que escribe `DM_VK_COMPUTE_WARM_MAX=0`
 * y apaga el calentamiento de cómputo hasta en la segunda partida. Armar
 * es poner ese juego en `PRELOAD` al terminar el porteo (solo cuando
 * todavía no tiene perfil guardado: una elección del jugador nunca se
 * toca), así el próximo arranque calienta lo que la primera partida
 * anotó. No se compila nada en el porteo; se deja armado lo que el
 * próximo arranque sí compila en segundo plano.
 *
 * Puro Kotlin, sin Android y sin archivos: el estado se deriva de lo que
 * ya existe (el modo de sombreadores del perfil y la inspección de la
 * caché de la Fase 1, más si el paquete trae datos de precalentamiento).
 * Las pruebas corren en la JVM.
 */
enum class ShaderPrecacheStatus {
    /** Armado al portar y sin datos de precalentamiento todavía: el próximo arranque calienta. */
    ARMED,
    /** El host ya dejó datos de precalentamiento para este juego (registros o caché). */
    WARMED,
    /** Bajo demanda: nada se precalienta por adelantado (elección del jugador o defecto). */
    OFF,
}

/**
 * El estado de precalentamiento de un juego, con lo que se sabe de él.
 *
 * - `cacheStatus` es el estado de la caché de la Fase 1
 *   ([ShaderCacheStatus]), o null cuando nunca se inspeccionó.
 * - `warmupDataPresent` es si el paquete trae `vk_pipelines.bin`,
 *   `vk_compute_pipes.bin` o `vk_pipeline_cache.bin` con contenido (ver
 *   [com.nx.android.data.ShaderPrecacheFiles]).
 *
 * Manda lo que el host ya dejó: un juego con datos de precalentamiento
 * está WARMED aunque su modo sea bajo demanda (el prewarm de gráficos no
 * depende de ese modo: corre siempre que no esté `DM_VK_NOPREWARM`). Sin
 * datos, manda el modo: `PRELOAD` o `FOLLOW` es ARMED, `ON_DEMAND` es
 * OFF. Una caché dañada (CORRUPT) no cuenta como calentada: existe el
 * archivo, pero no sirve.
 */
fun precacheStatusFor(
    shaderMode: ShaderMode,
    cacheStatus: ShaderCacheStatus?,
    warmupDataPresent: Boolean,
): ShaderPrecacheStatus = when {
    warmupDataPresent -> ShaderPrecacheStatus.WARMED
    cacheStatus == ShaderCacheStatus.OK ||
        cacheStatus == ShaderCacheStatus.STALE_DEVICE ||
        cacheStatus == ShaderCacheStatus.STALE_PROFILE ||
        cacheStatus == ShaderCacheStatus.LEGACY -> ShaderPrecacheStatus.WARMED
    shaderMode == ShaderMode.ON_DEMAND -> ShaderPrecacheStatus.OFF
    else -> ShaderPrecacheStatus.ARMED
}
