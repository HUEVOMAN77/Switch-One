package com.nx.android.domain

/**
 * Las capacidades de este teléfono, leídas una vez y cacheadas (Fase 2).
 *
 * [capabilities] devuelve la caché cuando sigue valiendo (misma huella de
 * teléfono y controlador, mismo esquema) y vuelve a sondear cuando no; la
 * sonda es local y no toca Internet. [refresh] vuelve a sondear siempre (para
 * el día en que haya un botón de "volver a comprobar", p. ej. tras actualizar
 * el controlador del sistema sin actualizar Android: la huella no lo nota).
 */
interface DeviceCapabilitiesRepository {

    /** Las capacidades de este teléfono (de la caché si sigue valiendo). */
    fun capabilities(): DeviceCapabilities

    /** Vuelve a sondear el teléfono y guarda el resultado. */
    fun refresh(): DeviceCapabilities
}
