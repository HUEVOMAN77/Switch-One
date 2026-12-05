package com.nx.android.domain

/**
 * Los controles que se guardan pero el host todavía no los lee (Fase 5
 * de la misión): la UI los muestra deshabilitados y con el chip
 * "Próximamente", sin borrar la preferencia ni su valor guardado.
 *
 * Por qué cada uno es inerte (la evidencia está en el código):
 * - [AUDIO_VOLUME]: el volumen por juego se guarda en el perfil, pero
 *   GameTechnicalProfileApplier no lo escribe en env.txt: el host no
 *   tiene ninguna fila de volumen por juego.
 * - [GAMEPAD]: el mapeo, la zona muerta, la sensibilidad, la vibración
 *   y el giroscopio se guardan en el perfil, pero el host todavía no
 *   los lee (el propio aviso `controls_host_hint` lo dice) y el
 *   aplicador no escribe ninguna fila de mando.
 * - [TEX_TRANSCODE]: el portador solo registra el pedido
 *   (DM_VK_TEX_TRANSCODE=1 en env.txt); el transcodificador del host
 *   no existe todavía (`nvn_bc_transcode()` devuelve -1 y la fila está
 *   marcada RESERVED en settings.tsv).
 *
 * Cuando el host lea uno de estos ajustes, su clave sale de [ALL] y el
 * control vuelve a activarse solo en la UI, con el chip fuera. El test
 * InertControlsTest fija esta lista: es el que tiene que cambiar
 * primero cuando un control deje de ser inerte.
 */
object InertControls {

    /** El volumen de este juego (detalle del juego, sección de audio). */
    const val AUDIO_VOLUME = "audio_volume"

    /** El mando Bluetooth: mapeo, zona muerta, sensibilidad, vibración y giroscopio. */
    const val GAMEPAD = "controls_gamepad"

    /** Transcodificar texturas BC (Builds, opciones de portado). */
    const val TEX_TRANSCODE = "tex_transcode_allow"

    /** Todos los controles inertes, por su clave. */
    val ALL: Set<String> = setOf(AUDIO_VOLUME, GAMEPAD, TEX_TRANSCODE)

    /** Si el control se puede usar: falso para los inertes. */
    fun isEnabled(control: String): Boolean = control !in ALL
}
