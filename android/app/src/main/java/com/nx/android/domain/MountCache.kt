package com.nx.android.domain

import java.io.File

/**
 * La caché del Modo Montaje (Fase 5): lo único que un juego montado deja en
 * disco además de su paquete — módulos en caché (la extracción sin RomFS,
 * que el porter poda), shaders compartidos por hash, capturas sin traducir,
 * texturas transcodificadas y miniaturas de la biblioteca de carpeta.
 *
 * Todo esto es borrable sin perder el juego: el paquete montado sigue
 * jugando desde el dump original; lo que se pierde es tiempo (la próxima
 * preparación re-extrae los módulos, las capturas se vuelven a capturar y
 * las texturas se transcodifican de nuevo). Nunca se toca el paquete
 * (módulos reescritos, game.cfg, bundle), los guardados ni el dump.
 *
 * Puro Kotlin + java.io, sin Android: las pruebas corren en la JVM y las
 * cadenas van en español en el código, como el resto de KYVREN.
 */
object MountCache {

    /** El desglose de la caché, en bytes, para decirlo en Configuración. */
    data class Breakdown(
        val sharedShaders: Long = 0,
        val textures: Long = 0,
        val captures: Long = 0,
        val modules: Long = 0,
        val icons: Long = 0,
    ) {
        val total: Long get() = sharedShaders + textures + captures + modules + icons
    }

    /** Las carpetas de caché de cada clase, sin duplicados. */
    data class Roots(
        val sharedShaders: List<File> = emptyList(),
        val textures: List<File> = emptyList(),
        val captures: List<File> = emptyList(),
        val modules: List<File> = emptyList(),
        val icons: List<File> = emptyList(),
    ) {
        val all: List<File> get() = sharedShaders + textures + captures + modules + icons
    }

    // Solo estas carpetas se borran, por nombre: un error de ruta nunca
    // puede convertir «limpiar caché» en borrar un paquete o un guardado.
    private val CLEARABLE = setOf(
        "universal-shader-cache", "tex_transcode_cache", "captured_shaders",
        "extract", "kyvren-montaje-iconos",
    )

    /**
     * Las raíces de caché de los juegos montados de la biblioteca. Un juego
     * clásico no entra: su extracción es su RomFS, no caché. La caché
     * compartida de shaders vive junto a las carpetas de construcción
     * (`universal-shader-cache/`, porter/universal.py) y las texturas
     * transcodificadas dentro del paquete (`tex_transcode_cache/`, solo en
     * GPU sin BC: en Adreno con BC no se transcodifica nada).
     */
    fun roots(games: List<GameEntry>, iconDir: File): Roots {
        val mounted = games.filter { it.pack?.romfsMount?.isNotBlank() == true }
        fun distinct(files: List<File>): List<File> =
            files.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        return Roots(
            sharedShaders = distinct(mounted.mapNotNull { it.work?.parentFile }
                .map { File(it, "universal-shader-cache") }),
            textures = distinct(mounted.mapNotNull { it.pack?.pack }
                .map { File(it, "tex_transcode_cache") }),
            captures = distinct(
                mounted.mapNotNull { it.pack?.pack }.map { File(it, "captured_shaders") } +
                    mounted.mapNotNull { it.work }.map { File(it, "android/captured_shaders") }
            ),
            modules = distinct(mounted.mapNotNull { it.work }.map { File(it, "extract") }),
            icons = listOf(iconDir),
        )
    }

    fun breakdown(roots: Roots): Breakdown = Breakdown(
        sharedShaders = roots.sharedShaders.sumOf { treeBytes(it) },
        textures = roots.textures.sumOf { treeBytes(it) },
        captures = roots.captures.sumOf { treeBytes(it) },
        modules = roots.modules.sumOf { treeBytes(it) },
        icons = roots.icons.sumOf { treeBytes(it) },
    )

    /** Borra la caché y devuelve los bytes liberados. Solo nombres conocidos. */
    fun clear(roots: Roots): Long {
        var freed = 0L
        for (root in roots.all) {
            if (root.name !in CLEARABLE || !root.isDirectory) continue
            freed += treeBytes(root)
            root.deleteRecursively()
        }
        return freed
    }

    /**
     * Capturas de shaders todavía sin traducir en un paquete montado: un
     * `captured_shaders/<hash>.bin` más nuevo que el bundle. Al tocar Jugar,
     * KYVREN hace la preparación ligera una vez (módulos en caché, sin
     * re-extraer) y las capturas quedan traducidas en la caché compartida
     * para este arranque y los próximos; sin capturas, se entra directo.
     */
    fun pendingCaptures(pack: File): Boolean {
        val dir = File(pack, "captured_shaders")
        if (!dir.isDirectory) return false
        val bundleAt = File(pack, "shaders.dmsv").takeIf { it.isFile }?.lastModified() ?: 0L
        return (dir.listFiles() ?: emptyArray()).any {
            it.isFile && CAPTURE_NAME.matches(it.name) && it.lastModified() > bundleAt
        }
    }

    private val CAPTURE_NAME = Regex("[0-9a-f]{16}\\.bin")

    private fun treeBytes(root: File): Long {
        if (root.isFile) return root.length()
        if (!root.isDirectory) return 0
        var total = 0L
        root.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }
}
