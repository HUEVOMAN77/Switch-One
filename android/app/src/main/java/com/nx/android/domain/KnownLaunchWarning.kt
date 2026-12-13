package com.nx.android.domain

/**
 * Avisos conocidos antes de lanzar: una versión concreta de un juego que
 * ya se sabe que falla al arrancar, con el motivo y la salida en español.
 * La tabla es corta a propósito: una fila solo entra con evidencia medida
 * (un registro real y la causa probada), nunca por sospecha. GameActivity
 * muestra el aviso en la página de carga antes de preparar/arrancar, con
 * «Jugar igual», «Compartir registro» y «Salir del juego»: avisar no es
 * bloquear, el jugador decide.
 *
 * Puro Kotlin sin Android: las pruebas corren en la JVM.
 */
object KnownLaunchWarning {

    data class Entry(
        val titleId: String,
        /** Versiones de pantalla afectadas («1.0.0»); vacío = todas. */
        val displayVersions: Set<String>,
        val text: String,
    )

    val ENTRIES = listOf(
        // Ori and the Will of the Wisps, base 1.0.0 sin actualización.
        // Evidencia (Nova 10, 2026-12-13): crash sig=11 addr=0 en
        // main+0x3deb0 a los 2,7 s, 0 frames, con la clave
        // 0x142007ed4f5d y el comando 0x2737 en los registros — la misma
        // race de la tabla de constant buffers de Unity 2018.4 que el
        // perfil documenta y cierra con lock stubs, pero esos stubs están
        // atados al main de la actualización 1.2.1 (v196608) y la base
        // 1.0.0 trae otro main, así que no se aplican. Los sondeos
        // rom:/Data/*.res/.resS/.resG y data_307.unity3d del registro son
        // el sondeo opcional normal de Unity, no archivos que falten.
        Entry(
            titleId = "01008DD013200000",
            displayVersions = setOf("1.0.0"),
            text = "Esta es la versión base 1.0.0 sin actualización, y así " +
                "Ori se cierra al arrancar: el arreglo de ese fallo existe " +
                "para la actualización 1.2.1, no para esta versión. Si " +
                "tenés la actualización 1.2.1, ponela en la misma carpeta " +
                "que el juego base y volvé a prepararlo: KYVREN la asocia " +
                "sola. Sin esa actualización puede cerrarse o quedar en " +
                "pantalla negra al entrar.",
        ),
    )

    /** El aviso para este juego/versión, o null si no hay ninguno probado. */
    fun forGame(titleId: String?, displayVersion: String?): String? {
        val tid = titleId?.trim()?.uppercase().orEmpty()
        if (tid.isEmpty()) return null
        val display = displayVersion?.trim().orEmpty()
        return ENTRIES.firstOrNull {
            it.titleId == tid &&
                (it.displayVersions.isEmpty() || display in it.displayVersions)
        }?.text
    }
}
