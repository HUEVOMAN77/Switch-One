package com.nx.android.domain

import java.io.File

/**
 * Los últimos archivos de juego elegidos (los 5 más recientes): para que
 * el jugador toque el juego en vez de buscar el archivo otra vez.
 *
 * Puro Kotlin, sin Android: la lista vive en [PrefsStore] como JSONArray
 * de rutas; aquí solo está la regla (el más reciente primero, sin
 * repetidos, como mucho 5) y el filtro de archivos que todavía existen.
 */
object RecentGameFiles {
    const val MAX = 5

    /** Pone [path] primero; lo que ya estaba se queda, sin repetidos, hasta [MAX]. */
    fun push(paths: List<String>, path: String, max: Int = MAX): List<String> =
        (listOf(path) + paths.filter { it != path }).take(max)

    /** Solo los archivos que todavía existen en el almacenamiento. */
    fun existing(paths: List<String>): List<File> =
        paths.map { File(it) }.filter { it.isFile }
}
