package com.nx.android.domain

/**
 * La política de resolución adaptativa (KYVREN 1.2, Fase 1) del lado de la
 * app: qué significa cada valor de `DM_DRS` y qué línea guarda el botón
 * «Se ve mal» de Diagnóstico. Puro Kotlin, sin Android ni archivos: el
 * gobernador vive en el host (`dm/host/dm_drs.c`) y aquí solo se decide la
 * línea de excepción del jugador, validada por [StubFix.validate].
 *
 * Default (Edward, 2026-12-12): AUTO conectado donde hay un actuador
 * seguro, con reversión automática a 1.0 si el p95 empeora; fijo agresivo
 * nunca es default. «Se ve mal» apaga el auto en ESE juego (`DM_DRS=off`)
 * y la escala vuelve a 1.0 en el próximo arranque; los guardados, por
 * title ID, no se tocan.
 */
object DrsPolicy {

    enum class Mode { AUTO, OFF, FIXED }

    /** El modo de un valor de `DM_DRS`; null o vacío es AUTO (el default). */
    fun modeOf(value: String?): Mode = when {
        value.isNullOrBlank() -> Mode.AUTO
        value == "off" || value == "0" -> Mode.OFF
        value == "auto" || value == "1" -> Mode.AUTO
        value == "fixed" || value == "fijo" ||
            value.startsWith("fixed:") || value.startsWith("fijo:") ||
            value.toFloatOrNull()?.let { it in 0.5f..1.0f } == true -> Mode.FIXED
        else -> Mode.AUTO   // desconocido: el default seguro, como en el host
    }

    /** La línea que guarda «Se ve mal»: auto apagado en este juego. */
    fun seVeMalProposal(): StubFix.Proposal = StubFix.Proposal(
        StubFix.Line(
            kind = "env",
            value = "DM_DRS=off",
            reason = "El jugador tocó «Se ve mal»: resolución adaptativa apagada en este juego, escala 1.0.",
        ),
        StubFix.Source.USER,
    )

    /**
     * Las líneas existentes sin las de DRS del jugador: «Se ve mal» reemplaza
     * la elección anterior de DRS en vez de duplicarla (el tope de 3 líneas
     * sigue contando el resto).
     */
    fun withoutDrsLines(lines: List<StubFix.Line>): List<StubFix.Line> =
        lines.filterNot { it.kind == "env" && it.key.startsWith("DM_DRS") }

    /** ¿Este juego ya tiene el auto apagado por el jugador? */
    fun isOffForGame(lines: List<StubFix.Line>): Boolean =
        lines.any { it.kind == "env" && it.key == "DM_DRS" && modeOf(it.value.substringAfter('=', "")) == Mode.OFF }
}
