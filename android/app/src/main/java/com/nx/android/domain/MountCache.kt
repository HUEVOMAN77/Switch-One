package com.nx.android.domain

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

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
        "extract", "ExeFS", "kyvren-montaje-iconos",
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
            // Solo los módulos (ExeFS de cada versión), nunca extract/
            // entero: con el clásico conservado como respaldo, su RomFS
            // vive en extract/<v>/RomFS y limpiar la caché no debe
            // borrarlo sin verificación ni toque de borrar el clásico.
            modules = distinct(mounted.mapNotNull { it.work }.flatMap { work ->
                (File(work, "extract").listFiles() ?: emptyArray())
                    .filter { it.isDirectory }
                    .map { File(it, "ExeFS") }
            }),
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

    // ---- caché acotada: lo desechable tiene techo visible ----

    /**
     * Techo de la caché desechable (capturas sin traducir, texturas
     * transcodificadas y miniaturas): 1,5 GB. Los módulos en caché y los
     * shaders compartidos no entran en el techo: borrarlos cuesta una
     * re-extracción o una re-traducción larga, y su tamaño se ve y se
     * limpia entero desde Configuración cuando Edward quiere. Lo desechable
     * se recorta de lo más viejo a lo más nuevo, solo con su toque.
     */
    const val DISPOSABLE_CAP_BYTES: Long = 1536L * 1024 * 1024

    /** Bytes desechables del desglose (los que el techo acota). */
    fun disposableBytes(b: Breakdown): Long = b.captures + b.textures + b.icons

    /**
     * Recorta la caché desechable hasta [capBytes] borrando los archivos
     * más viejos primero. Solo carpetas conocidas de [CLEARABLE] y solo las
     * raíces desechables: módulos y shaders compartidos no se tocan.
     * Devuelve los bytes liberados.
     */
    fun trimDisposable(roots: Roots, capBytes: Long = DISPOSABLE_CAP_BYTES): Long {
        val disposable = roots.captures + roots.textures + roots.icons
        var total = disposable.sumOf { treeBytes(it) }
        if (total <= capBytes) return 0
        val files = disposable
            .filter { it.name in CLEARABLE && it.isDirectory }
            .flatMap { root -> root.walkTopDown().filter { it.isFile }.toList() }
            .sortedBy { it.lastModified() }
        var freed = 0L
        for (file in files) {
            if (total <= capBytes) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                freed += size
                total -= size
            }
        }
        return freed
    }

    // ---- paquete clásico que quedó: medirlo y, verificado el montaje, borrarlo ----

    /** Una carpeta del paquete clásico que quedó en disco. */
    data class ClassicTarget(val file: File, val deletable: Boolean)

    /** Lo que el paquete clásico ocupa todavía, con tamaño real medido. */
    data class ClassicLeftover(val targets: List<ClassicTarget>, val bytes: Long)

    /**
     * El paquete clásico que comparte carpeta con el montado: el RomFS
     * extraído de cada versión (`extract/<v>/RomFS`), su copia zstd
     * (`android/romfs_zstd`), el DLC extraído (`aoc/`, solo cuando el
     * paquete montado ya lee el DLC de sus dumps: `DM_AOC_OWNED` en
     * env.txt, o cuando [includeAoc] lo pide para medir el clásico antes
     * de convertir) y la copia RomFS dentro del propio paquete
     * (`RomFS/`/`romfs/` de un paquete importado o de respaldo).
     *
     * Nunca entran: los guardados (viven por title ID fuera del paquete y
     * las copias exportadas en `saves/` del paquete no se tocan), los
     * módulos reescritos (`mods/` y el ExeFS de `extract/`), el bundle de
     * shaders, `game.cfg`, `sysdata/`, las capturas ni el dump original.
     * [extraClassicPacks] suma el RomFS de un paquete clásico de respaldo
     * en otra carpeta `-data` (otro volumen o importado): se borra su
     * RomFS, no la carpeta entera, para no tocar sus `saves/`.
     *
     * El tamaño es real y sin doble conteo: los archivos enlazados
     * (hard links entre la extracción y el paquete) cuentan una sola vez,
     * por su identidad de archivo cuando el sistema la da.
     */
    fun classicLeftover(
        work: File?,
        pack: File,
        includeAoc: Boolean = false,
        extraClassicPacks: List<File> = emptyList(),
    ): ClassicLeftover {
        val found = ArrayList<File>()
        if (work != null) {
            val extract = File(work, "extract")
            (extract.listFiles() ?: emptyArray())
                .filter { it.isDirectory }
                .forEach { version ->
                    File(version, "RomFS").takeIf { it.isDirectory }?.let { found += it }
                }
            File(work, "android/romfs_zstd").takeIf { it.isDirectory }?.let { found += it }
            val aocMounted = MountLaunchGuard.envValue(pack, "DM_AOC_OWNED") != null
            if (includeAoc || aocMounted) {
                File(work, "aoc").takeIf { it.isDirectory }?.let { found += it }
            }
        }
        for (dir in listOf(pack) + extraClassicPacks) {
            for (name in listOf("RomFS", "romfs")) {
                File(dir, name).takeIf { it.isDirectory }?.let { found += it }
            }
            // La carpeta que el env.txt de ese paquete nombra (DM_ROMFS),
            // solo si vive dentro de su workspace o de su propio paquete:
            // una ruta ajena nunca se borra por esta vía.
            MountLaunchGuard.envValue(dir, "DM_ROMFS")?.let { named ->
                val folder = File(named)
                val insideWork = work != null && isInside(folder, work)
                if (folder.isDirectory && (insideWork || isInside(folder, dir))) {
                    found += folder
                }
            }
        }
        val deduped = found.distinctBy {
            runCatching { it.canonicalPath }.getOrDefault(it.absolutePath)
        }
        val targets = deduped
            .filter { target ->
                deduped.none { other -> other !== target && isInside(target, other) }
            }
            .map { ClassicTarget(it, deletable = true) }
        return ClassicLeftover(targets, uniqueBytes(targets.map { it.file }))
    }

    /** El resultado de borrar el paquete clásico que quedó. */
    data class ClassicDeleted(val freedBytes: Long, val failed: List<File>)

    /**
     * Borra solo las carpetas del plan, por nombre conocido y dentro del
     * workspace o del paquete: un error de ruta nunca convierte esto en
     * borrar guardados, módulos, shaders ni el dump original. Después
     * quita la fila `DM_ROMFS=` del env.txt del paquete montado si
     * apuntaba a una carpeta borrada, para que el host no caiga a una
     * carpeta que ya no está. Solo se llama con el montaje verificado y
     * con el toque de Edward; acá no hay ningún borrado automático.
     */
    fun deleteClassicLeftover(
        leftover: ClassicLeftover,
        work: File?,
        pack: File,
    ): ClassicDeleted {
        val allowedNames = setOf("RomFS", "romfs", "romfs_zstd", "aoc")
        val failed = ArrayList<File>()
        val beforeBytes = uniqueBytes(leftover.targets.map { it.file })
        for (target in leftover.targets) {
            val file = target.file
            val inside = (work != null && isInside(file, work)) || isInside(file, pack) ||
                file.parentFile?.name?.endsWith("-data") == true
            if (!target.deletable || file.name !in allowedNames || !inside) {
                if (file.exists()) failed += file
                continue
            }
            val gone = runCatching { !file.exists() || file.deleteRecursively() }
                .getOrDefault(false)
            if (!gone) failed += file
        }
        if (failed.isEmpty()) removeRomfsRow(pack, leftover.targets.map { it.file })
        val remaining = uniqueBytes(
            leftover.targets.map { it.file }.filter { it.exists() }
        )
        return ClassicDeleted((beforeBytes - remaining).coerceAtLeast(0), failed)
    }

    /** Quita `DM_ROMFS=` de env.txt si nombraba una carpeta ya borrada. */
    private fun removeRomfsRow(pack: File, deleted: List<File>) {
        val env = File(pack, "env.txt")
        if (!env.isFile) return
        val named = MountLaunchGuard.envValue(pack, "DM_ROMFS") ?: return
        val folder = File(named)
        val wasDeleted = deleted.any {
            runCatching { it.canonicalPath == folder.canonicalPath }
                .getOrDefault(it.absolutePath == folder.absolutePath)
        } || !folder.isDirectory
        if (!wasDeleted) return
        runCatching {
            val kept = env.readLines().filterNot { it.trim().startsWith("DM_ROMFS=") }
            env.writeText(kept.joinToString("\n") + "\n")
        }
    }

    private fun isInside(child: File, parent: File): Boolean {
        val c = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
        val p = runCatching { parent.canonicalPath }.getOrDefault(parent.absolutePath)
        return c == p || c.startsWith(p + File.separator)
    }

    /** Bytes reales sin contar dos veces el mismo archivo enlazado. */
    private fun uniqueBytes(roots: List<File>): Long {
        val seen = HashSet<Any>()
        var total = 0L
        for (root in roots) {
            if (!root.exists()) continue
            val files = if (root.isFile) listOf(root)
            else root.walkTopDown().filter { it.isFile }.toList()
            for (file in files) {
                val key = runCatching {
                    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                        .fileKey()
                }.getOrNull() ?: runCatching { file.canonicalPath }
                    .getOrDefault(file.absolutePath)
                if (seen.add(key)) total += file.length()
            }
        }
        return total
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
