package com.nx.android.domain

import java.io.File

/**
 * Los juegos de una carpeta, listos para elegir: qué dumps hay en la
 * carpeta de juegos del jugador, agrupados por title ID, con la base
 * primero.
 *
 * La carpeta de juegos es la que el jugador ya usa (Descargas, ADM, ...):
 * ahí suelen estar la base, las actualizaciones y los DLC sueltos. El
 * selector de archivos obliga a navegar hasta el archivo a mano cada vez;
 * este escaneo es la lista que el botón "Escanear carpeta" muestra para
 * tocar el juego en vez del archivo.
 *
 * La identidad sale solo del NOMBRE del archivo (`GameIdentity.titleIdIn`):
 * un dump sin `[title ID]` en el nombre aparece como sin identificar (cada
 * uno en su grupo) — el porter sí lo lee con prod.keys al portar, pero la
 * UI no inventa su identidad. La versión sale de la etiqueta `[vN]` del
 * nombre (`[v0]` es la base); sin etiqueta se trata como versión 0.
 *
 * Solo lee nombres de archivos (listados de directorio): no abre ningún
 * dump y no necesita prod.keys. Puro Kotlin, sin Android: las pruebas
 * corren en la JVM.
 */
object GameFolderScanner {

    /** Un juego encontrado en la carpeta: su title ID y sus archivos. */
    data class ScannedGame(
        /** El title ID del nombre, o null cuando ningún archivo lo trae. */
        val titleId: String?,
        /** El nombre para mostrar (sin etiquetas del nombre de archivo). */
        val name: String,
        /** Los archivos del juego, con la base primero. */
        val files: List<File>,
    )

    /** La versión de la etiqueta `[vN]` del nombre (`[v1.0.1]` → [1, 0, 1]); null sin etiqueta. */
    fun versionOf(name: String): List<Int>? {
        val raw = Regex("\\[v([0-9]+(?:\\.[0-9]+)*)]").find(name)?.groupValues?.get(1) ?: return null
        // Una etiqueta absurda ([v9999999999]) no debe tumbar el escaneo
        // con NumberFormatException: sin versión legible, null.
        val parts = raw.split('.').map { it.toIntOrNull() ?: return null }
        return parts
    }

    /**
     * Los juegos de [folder] (y sus subcarpetas hasta [maxDepth] niveles:
     * la carpeta misma es el nivel 0). Carpetas ocultas (empiezan por ".")
     * no se entran. Una carpeta que no existe o no se puede leer da una
     * lista vacía, no un error.
     */
    fun scan(folder: File, maxDepth: Int = 2): List<ScannedGame> {
        if (!folder.isDirectory) return emptyList()
        val dumps = ArrayList<File>()
        collect(folder, 0, maxDepth, dumps)
        if (dumps.isEmpty()) return emptyList()
        val tagged = LinkedHashMap<String, MutableList<File>>()
        val untagged = ArrayList<File>()
        for (f in dumps) {
            val tid = GameIdentity.titleIdIn(f.name)
            if (tid == null) untagged += f else tagged.getOrPut(tid) { ArrayList() } += f
        }
        val out = ArrayList<ScannedGame>()
        for ((tid, files) in tagged) {
            val sorted = files.sortedWith(Comparator { a, b ->
                val byVersion = compareVersions(versionKey(a.name), versionKey(b.name))
                if (byVersion != 0) byVersion else a.name.lowercase().compareTo(b.name.lowercase())
            })
            out += ScannedGame(tid, GameIdentity.displayName(sorted.first()), sorted)
        }
        for (f in untagged) {
            out += ScannedGame(null, GameIdentity.displayName(f), listOf(f))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** La clave de orden de un archivo: su versión, o 0 cuando no trae etiqueta. */
    private fun versionKey(name: String): List<Int> = versionOf(name) ?: listOf(0)

    /**
     * Compara dos listas de versión número a número; la más corta
     * primero cuando una es prefijo de la otra ([1] antes que [1, 0]).
     * Una lista no es Comparable, así que el orden no puede pedirse
     * con compareBy: este comparador es lo que el orden usa.
     */
    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val c = a[i].compareTo(b[i])
            if (c != 0) return c
        }
        return a.size.compareTo(b.size)
    }

    private fun collect(dir: File, depth: Int, maxDepth: Int, out: MutableList<File>) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f.isDirectory) {
                if (depth < maxDepth && !f.name.startsWith(".")) collect(f, depth + 1, maxDepth, out)
            } else if (f.extension.lowercase() in GAME_FILE_EXTENSIONS) {
                out += f
            }
        }
    }
}
