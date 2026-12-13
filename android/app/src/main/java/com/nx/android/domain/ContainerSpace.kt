package com.nx.android.domain

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

/**
 * KYVREN 1.3, Fase 4: el espacio real de un juego y la caché desechable.
 *
 * «Espacio real» es medido, nunca estimado: se recorre en disco el paquete
 * del juego, su carpeta de trabajo y cualquier archivo del contenedor que
 * viva fuera de esas carpetas, y cada archivo cuenta una sola vez (los
 * enlaces duros se deduplican por identidad de archivo cuando el sistema
 * la da, igual que en [MountCache]). El desglose que ve Edward:
 *
 * - contenedor: el archivo del contenedor verificado del juego;
 * - módulos: ExeFS de cada versión, `mods/` y módulos sueltos (.nso/.nro);
 * - shaders: el paquete de shaders del juego (`shaders.dmsv`), su caché de
 *   pipelines, capturas y texturas transcodificadas de este juego;
 * - resto: todo lo demás que la preparación dejó (configuración, icono y,
 *   si todavía queda, la extracción anterior: ocupa de verdad y se dice).
 *
 * Los guardados NO entran en el total ni se tocan nunca: se miden aparte
 * solo para poder decir «tus guardados no están contados ni se borran».
 * El archivo original (NSP/XCI…) tampoco entra: es de Edward, vive en su
 * carpeta y su tamaño se dice aparte en la oferta de respaldo.
 *
 * La caché desechable es lo único que Configuración limpia de un toque:
 * capturas sin traducir, texturas transcodificadas, miniaturas, la caché
 * compartida de shaders y la caché de pipelines de cada juego. Todo eso se
 * reconstruye jugando o preparando. Nunca entran el contenedor jugable,
 * `shaders.dmsv` (sin él el juego no dibuja), los módulos ni los guardados:
 * el borrado va por lista cerrada de nombres, como en [MountCache].
 *
 * Puro Kotlin + java.io, sin Android ni Compose: las pruebas corren en la
 * JVM. Las cadenas van en español en el código, como el resto de KYVREN,
 * para no mover los conteos guardados de strings.xml. El camino se nombra
 * «preparación» y «contenedor»: ningún texto de acá ofrece otro método.
 */
object ContainerSpace {

    /** El desglose medido de un juego, en bytes reales de disco. */
    data class Breakdown(
        val container: Long = 0,
        val modules: Long = 0,
        val shaders: Long = 0,
        val other: Long = 0,
        /** Guardados medidos pero fuera del total: nunca se borran desde acá. */
        val savesExcluded: Long = 0,
        /** true si hay contenedor presente y legible en disco. */
        val containerReady: Boolean = false,
    ) {
        val total: Long get() = container + modules + shaders + other
    }

    private enum class Kind { CONTAINER, MODULES, SHADERS, OTHER, SAVES }

    private val SHADER_DIRS = setOf("captured_shaders", "tex_transcode_cache")
    private val SHADER_FILES = setOf(
        "shaders.dmsv", "vk_pipeline_cache.bin", "vk_pipeline_cache.bin.tmp",
    )
    private val MODULE_DIRS = setOf("ExeFS", "mods")
    private val MODULE_EXTENSIONS = setOf("nso", "nro")

    /**
     * Mide el juego recorriendo su paquete y su trabajo. Pensado para IO:
     * un paquete clásico grande se recorre entero, sin atajos que inventen
     * la cifra. Sin paquete devuelve ceros (el detalle lo dice en palabras).
     */
    fun measure(entry: GameEntry): Breakdown {
        val pack = entry.pack ?: return Breakdown()
        val container = pack.kvpk
        val containerFile = container.file?.takeIf { container.ready }
        val roots = ArrayList<File>()
        roots += pack.pack
        entry.work?.let { roots += it }
        // El contenedor o la extracción pueden vivir fuera del paquete y
        // del trabajo (ruta absoluta en env.txt): también son del juego.
        containerFile?.let { roots += it }
        PreparedNotice.romfsAt(pack.pack)?.let { roots += it }

        var containerBytes = 0L
        var modules = 0L
        var shaders = 0L
        var other = 0L
        var saves = 0L
        val seen = HashSet<Any>()
        for (root in roots) {
            if (!root.exists()) continue
            val files = if (root.isFile) listOf(root)
            else root.walkTopDown().filter { it.isFile }.toList()
            for (file in files) {
                if (!seen.add(identity(file))) continue
                val size = file.length()
                when (classify(file, containerFile)) {
                    Kind.CONTAINER -> containerBytes += size
                    Kind.MODULES -> modules += size
                    Kind.SHADERS -> shaders += size
                    Kind.OTHER -> other += size
                    Kind.SAVES -> saves += size
                }
            }
        }
        return Breakdown(
            container = containerBytes,
            modules = modules,
            shaders = shaders,
            other = other,
            savesExcluded = saves,
            containerReady = container.ready,
        )
    }

    private fun classify(file: File, containerFile: File?): Kind {
        if (containerFile != null && sameFile(file, containerFile)) {
            return Kind.CONTAINER
        }
        val segments = file.absolutePath.split(File.separatorChar)
        if ("saves" in segments) return Kind.SAVES
        if (file.name in SHADER_FILES || segments.any { it in SHADER_DIRS }) {
            return Kind.SHADERS
        }
        if (segments.any { it in MODULE_DIRS } ||
            file.extension.lowercase() in MODULE_EXTENSIONS
        ) {
            return Kind.MODULES
        }
        return Kind.OTHER
    }

    private fun sameFile(a: File, b: File): Boolean =
        runCatching { a.canonicalPath == b.canonicalPath }
            .getOrDefault(a.absolutePath == b.absolutePath)

    /** Identidad para no contar dos veces el mismo archivo enlazado. */
    private fun identity(file: File): Any =
        runCatching {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                .fileKey()
        }.getOrNull() ?: runCatching { file.canonicalPath }
            .getOrDefault(file.absolutePath)

    // ---- contenedor verificado y archivo original ----

    /**
     * El contenedor está verificado y jugable según lo que la biblioteca
     * puede saber sin lanzar el juego: archivo presente con tamaño real y
     * ningún fallo conocido de la comprobación previa. Solo entonces se
     * ofrece respaldar el original; nunca antes.
     */
    fun containerVerified(entry: GameEntry, hostPath: String? = null): Boolean {
        val pack = entry.pack ?: return false
        val info = pack.kvpk
        return info.ready &&
            KvpkLibrary.knownFailure(pack.pack, info, hostPath) == null
    }

    /**
     * Además ya se comprobó jugando (marcador OK de la comprobación previa
     * con este contenedor y este lector). Sin esto, el texto de respaldo
     * recomienda jugar una vez antes de borrar el original del teléfono.
     */
    fun containerPlayedVerified(entry: GameEntry, hostPath: String?): Boolean {
        val pack = entry.pack ?: return false
        val file = pack.kvpk.file ?: return false
        return pack.kvpk.ready && KvpkLibrary.okMatches(pack.pack, file, hostPath)
    }

    /**
     * Los archivos originales de este juego que siguen en el teléfono
     * (base, actualización y DLC), sin duplicados y solo si existen.
     * Salen de la carpeta elegida, del origen guardado en el paquete y de
     * la ruta de preparación; ningún otro archivo se propone mover.
     */
    fun originals(entry: GameEntry): List<File> {
        val paths = ArrayList<String>()
        entry.mount?.files?.forEach { paths += it.path }
        entry.pack?.romfsMount?.split(':')?.forEach { paths += it }
        entry.sourcePath?.let { paths += it }
        return paths.map { it.trim() }.filter { it.isNotEmpty() }
            .map { File(it) }
            .filter { it.isFile && it.extension.lowercase() in GAME_FILE_EXTENSIONS }
            .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
    }

    fun originalsBytes(entry: GameEntry): Long = originals(entry).sumOf { it.length() }

    // ---- total de contenedores y caché desechable (Configuración) ----

    /** Cuántos contenedores jugables hay y cuánto pesan en total, medido. */
    data class ContainerTotals(val count: Int, val bytes: Long)

    fun containerTotals(games: List<GameEntry>): ContainerTotals {
        var count = 0
        var bytes = 0L
        val seen = HashSet<String>()
        for (entry in games) {
            val info = entry.pack?.kvpk ?: continue
            val file = info.file ?: continue
            if (!info.ready) continue
            val key = runCatching { file.canonicalPath }
                .getOrDefault(file.absolutePath)
            if (seen.add(key)) {
                count++
                bytes += info.bytes
            }
        }
        return ContainerTotals(count, bytes)
    }

    /** Las carpetas y archivos de caché desechable, sin duplicados. */
    data class DisposableRoots(
        val dirs: List<File> = emptyList(),
        val files: List<File> = emptyList(),
    )

    // Solo estos nombres se borran: un error de ruta nunca puede convertir
    // «limpiar caché» en borrar un contenedor, un módulo o un guardado.
    private val DISPOSABLE_DIRS = setOf(
        "captured_shaders", "tex_transcode_cache",
        "universal-shader-cache", "kyvren-montaje-iconos",
    )
    private val DISPOSABLE_FILES = setOf(
        "vk_pipeline_cache.bin", "vk_pipeline_cache.bin.tmp",
    )

    /**
     * La caché desechable de TODOS los juegos preparados (no solo de un
     * método): capturas, texturas transcodificadas, miniaturas, caché
     * compartida de shaders y caché de pipelines por juego.
     */
    fun disposableRoots(games: List<GameEntry>, iconDir: File): DisposableRoots {
        fun distinct(files: List<File>): List<File> =
            files.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        val dirs = ArrayList<File>()
        val files = ArrayList<File>()
        for (entry in games) {
            entry.pack?.pack?.let { pack ->
                dirs += File(pack, "captured_shaders")
                dirs += File(pack, "tex_transcode_cache")
                files += File(pack, "vk_pipeline_cache.bin")
                files += File(pack, "vk_pipeline_cache.bin.tmp")
            }
            entry.work?.let { work ->
                dirs += File(work, "android/captured_shaders")
                work.parentFile?.let { dirs += File(it, "universal-shader-cache") }
            }
        }
        dirs += iconDir
        return DisposableRoots(distinct(dirs), distinct(files))
    }

    fun disposableBytes(roots: DisposableRoots): Long =
        roots.dirs.sumOf { treeBytes(it) } +
            roots.files.filter { it.isFile }.sumOf { it.length() }

    /**
     * Borra solo la caché desechable y devuelve los bytes liberados de
     * verdad (medidos antes y después). Contenedores, módulos, shaders del
     * juego y guardados no están en la lista y no se tocan.
     */
    fun clearDisposable(roots: DisposableRoots): Long {
        val before = disposableBytes(roots)
        for (dir in roots.dirs) {
            if (dir.name !in DISPOSABLE_DIRS || !dir.isDirectory) continue
            runCatching { dir.deleteRecursively() }
        }
        for (file in roots.files) {
            if (file.name !in DISPOSABLE_FILES || !file.isFile) continue
            runCatching { file.delete() }
        }
        return (before - disposableBytes(roots)).coerceAtLeast(0)
    }

    private fun treeBytes(root: File): Long {
        if (root.isFile) return root.length()
        if (!root.isDirectory) return 0
        var total = 0L
        root.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }

    // ---- textos que ve Edward (preparación y contenedor, sin otro método) ----

    /** Estado corto de tarjeta y detalle, con el tamaño real del contenedor. */
    fun statusText(info: KvpkLibrary.Info): String? = when (info.kind) {
        KvpkLibrary.Kind.NONE -> null
        KvpkLibrary.Kind.READY ->
            "Listo · contenedor verificado · ${PreparedNotice.formatBytes(info.bytes)}"
        KvpkLibrary.Kind.BROKEN -> "Contenedor con un problema"
    }

    /** «Espacio real que ocupa este juego», desglosado y medido. */
    fun detailText(b: Breakdown, originalBytes: Long): String = buildString {
        append("Espacio real que ocupa este juego: ")
        append(PreparedNotice.formatBytes(b.total))
        append(" medidos en el teléfono")
        val parts = ArrayList<String>()
        if (b.container > 0) {
            parts += "contenedor ${PreparedNotice.formatBytes(b.container)}"
        }
        if (b.modules > 0) parts += "módulos ${PreparedNotice.formatBytes(b.modules)}"
        if (b.shaders > 0) parts += "shaders ${PreparedNotice.formatBytes(b.shaders)}"
        if (b.other > 0) {
            parts += "resto de la preparación ${PreparedNotice.formatBytes(b.other)}"
        }
        if (parts.isNotEmpty()) append(" (").append(parts.joinToString(" · ")).append(")")
        append(". Tus guardados no están contados")
        if (b.savesExcluded > 0) {
            append(" (${PreparedNotice.formatBytes(b.savesExcluded)} aparte)")
        }
        append(" y nunca se borran desde acá.")
        if (originalBytes > 0) {
            append(" Tu archivo original ocupa ")
            append(PreparedNotice.formatBytes(originalBytes))
            append(" aparte, en tu carpeta.")
        }
    }

    /**
     * La oferta tras el contenedor verificado: respaldar el original fuera
     * del teléfono. [playedVerified] distingue «verificado al prepararse»
     * de «ya jugó»: sin jugar todavía se recomienda una partida antes de
     * borrar el original, y el borrado pide otra confirmación aparte.
     */
    fun backupOfferText(
        gameName: String,
        originalBytes: Long,
        fileCount: Int,
        playedVerified: Boolean,
    ): String = buildString {
        append("El contenedor de $gameName ya está verificado")
        append(if (playedVerified) " y jugó bien. " else " al prepararse. ")
        append("Ya no necesitás ")
        append(if (fileCount > 1) "tus archivos originales" else "tu archivo original")
        append(" en el teléfono para jugar: ")
        append(if (fileCount > 1) "ocupan " else "ocupa ")
        append(PreparedNotice.formatBytes(originalBytes))
        append(". Podés respaldar")
        append(if (fileCount > 1) "los" else "lo")
        append(" en un disco externo, una tarjeta o una carpeta que elijas, ")
        append("y después, solo si vos lo confirmás, borrar")
        append(if (fileCount > 1) "los" else "lo")
        append(" del teléfono para recuperar ese espacio. ")
        append("La copia se verifica antes de ofrecerte borrar nada: si la ")
        append("copia falla o queda incompleta, tu original queda como estaba.")
        if (!playedVerified) {
            append(" Todavía no jugaste desde el contenedor: lo más seguro es ")
            append("jugar una vez y recién después borrar el original del teléfono.")
        }
    }

    /** Lo honesto de conservar el original en el teléfono. */
    fun keepOriginalText(): String =
        "Si lo conservás en el teléfono, KYVREN lo sigue viendo en tu carpeta " +
            "y el juego puede volver a caer en el método anterior, con los " +
            "fallos que ya conocés de ese camino. El contenedor verificado no " +
            "lo necesita para jugar: conservarlo es solo tu respaldo, y ocupa " +
            "su espacio igual."

    /** Confirmación final antes de borrar el original ya respaldado. */
    fun deleteOriginalConfirmText(originalBytes: Long, fileCount: Int): String =
        "La copia de respaldo ya está verificada. ¿Borrar " +
            (if (fileCount > 1) "los $fileCount archivos originales" else "el archivo original") +
            " del teléfono y recuperar ${PreparedNotice.formatBytes(originalBytes)}? " +
            "El juego sigue jugando desde su contenedor verificado y tus " +
            "guardados quedan. Si un día querés preparar de nuevo, vas a " +
            "necesitar traer tu respaldo de vuelta."

    /** El aviso al terminar de preparar el contenedor, con tamaños reales. */
    fun preparedText(containerBytes: Long, beforeBytes: Long = 0): String {
        val recovered = (beforeBytes - containerBytes).coerceAtLeast(0)
        return if (beforeBytes > 0 && recovered > 0) {
            "Listo · contenedor verificado de " +
                "${PreparedNotice.formatBytes(containerBytes)} · recuperaste " +
                "${PreparedNotice.formatBytes(recovered)}. Tus guardados, " +
                "módulos y shaders quedan como estaban."
        } else {
            "Listo · contenedor verificado de " +
                "${PreparedNotice.formatBytes(containerBytes)}. Tus guardados, " +
                "módulos y shaders quedan como estaban."
        }
    }

    /** El contenedor no se pudo leer: motivo exacto y salida, sin pantalla negra. */
    fun failureText(reason: String): String =
        "No lancé el juego: el contenedor no se pudo leer y entraría a " +
            "pantalla negra. Motivo: ${reason.ifBlank { "sin motivo registrado" }}. " +
            "Podés reparar la preparación desde tu archivo original y jugar; " +
            "tus guardados, módulos y shaders quedan intactos."

    /** La tarjeta de espacio en Configuración. */
    fun settingsText(totals: ContainerTotals, disposableBytes: Long): String =
        when {
            totals.count == 0 ->
                "Todavía no hay contenedores verificados. Cuando prepares un " +
                    "juego, acá vas a ver cuánto ocupan en total."
            totals.count == 1 ->
                "1 contenedor verificado · ${PreparedNotice.formatBytes(totals.bytes)} " +
                    "en total, medido en el teléfono."
            else ->
                "${totals.count} contenedores verificados · " +
                    "${PreparedNotice.formatBytes(totals.bytes)} en total, " +
                    "medidos en el teléfono."
        } + " Caché desechable: ${PreparedNotice.formatBytes(disposableBytes)} " +
            "(capturas, texturas transcodificadas, miniaturas y cachés de " +
            "shaders que se reconstruyen solas). Limpiarla nunca borra tus " +
            "guardados ni tus contenedores jugables."
}
