package com.nx.android.domain

import java.io.File

/**
 * El aviso al terminar una preparación (Modo Montaje, Fase 1): el juego ya
 * quedó preparado en el teléfono, así que el archivo original se puede borrar
 * o mover para recuperar espacio, con los dos tamaños a la vista.
 *
 * El tamaño «del paquete» es honesto: en modo app el paquete no lleva el
 * RomFS adentro, apunta a la carpeta de construcción con `DM_ROMFS=` en
 * `env.txt` (porter/datapack.py); [packBytes] suma paquete + esa carpeta,
 * sin contarla dos veces si ya vive dentro del paquete.
 *
 * Puro Kotlin + java.io, sin Android: las pruebas corren en la JVM y la
 * cadena va en español en el código, como el resto de KYVREN.
 */
object PreparedNotice {

    /** «1,5 GB», «320 MB», «12 KB», «900 B»: una decimal solo cuando aporta. */
    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        val text = if (value >= 100 || value % 1.0 == 0.0) {
            "%.0f".format(value)
        } else {
            "%.1f".format(value).replace('.', ',')
        }
        return "$text ${units[unit]}"
    }

    /** El texto del aviso, con el tamaño del original y el del paquete. */
    fun message(sourceBytes: Long, packBytes: Long): String =
        "El paquete ya contiene todo el juego; podés borrar o mover el archivo original " +
            "(original: ${formatBytes(sourceBytes)} · paquete: ${formatBytes(packBytes)})"

    /**
     * Los dumps originales de los que el paquete monta rom
     * (`DM_ROMFS_MOUNT=` de env.txt, Modo Montaje Fases 4-6: lista
     * separada por «:», base primero, después actualización y DLC), o
     * lista vacía si el paquete es clásico. Es la verdad del paquete ya
     * hecho: si el porter rechazó el montaje, no hay fila y el aviso es
     * el clásico.
     */
    fun mountedFiles(pack: File): List<String> {
        val env = File(pack, "env.txt")
        if (!env.isFile) return emptyList()
        val line = env.useLines { lines ->
            lines.firstOrNull { it.startsWith("DM_ROMFS_MOUNT=") }
        } ?: return emptyList()
        return line.removePrefix("DM_ROMFS_MOUNT=").trim()
            .split(':').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** El dump base montado, o null si el paquete es clásico. */
    fun mountedFrom(pack: File): String? = mountedFiles(pack).firstOrNull()

    /** El aviso de un paquete montado: los originales son el juego, no se borran. */
    fun mountedMessage(sourcePaths: List<String>): String =
        if (sourcePaths.size <= 1) {
            "Montado desde NSP: el juego se lee de ${sourcePaths.firstOrNull().orEmpty()}. " +
                "No borres ni muevas ese archivo original."
        } else {
            "Montado desde NSP con su actualización y DLC: el juego se lee de " +
                sourcePaths.joinToString(", ") +
                ". No borres ni muevas ninguno de esos archivos originales."
        }

    /** El aviso de un paquete montado de un solo dump. */
    fun mountedMessage(sourcePath: String): String = mountedMessage(listOf(sourcePath))

    /**
     * Fase 7: se pidió montar y el porter no pudo (una capa ausente, el
     * dump no era la base, …): el paquete quedó clásico y se dice así, con
     * el motivo en el registro de la preparación, en vez de avisar solo
     * que el original se puede borrar como si montar nunca se hubiera
     * pedido. El juego igual juega, desde la extracción.
     */
    fun fallbackMessage(sourceBytes: Long, packBytes: Long): String =
        "No se pudo montar desde el archivo original: quedó el paquete clásico " +
            "(el motivo está en el registro de la preparación). El paquete ya contiene " +
            "todo el juego; podés borrar o mover el archivo original " +
            "(original: ${formatBytes(sourceBytes)} · paquete: ${formatBytes(packBytes)})"

    /** La carpeta RomFS que el paquete referencia (`DM_ROMFS=` de env.txt), o null. */
    fun romfsAt(pack: File): File? {
        val env = File(pack, "env.txt")
        if (!env.isFile) return null
        val line = env.useLines { lines ->
            lines.firstOrNull { it.startsWith("DM_ROMFS=") }
        } ?: return null
        val path = line.removePrefix("DM_ROMFS=").trim()
        return if (path.isEmpty()) null else File(path)
    }

    /**
     * El aviso de un paquete comprimido (KVPK) recién hecho: tamaño real
     * del romfs.kvpk y, si se midió el clásico antes de convertir, los
     * bytes recuperados exactos. El original ya no hace falta para jugar
     * (el juego vive en el comprimido), igual que en el clásico.
     */
    fun compressedMessage(kvpkBytes: Long, classicBytesBefore: Long = 0): String {
        val recovered = KvpkLibrary.recoveredBytes(classicBytesBefore, kvpkBytes)
        return if (classicBytesBefore > 0 && recovered > 0) {
            "Listo · comprimido: romfs.kvpk de ${formatBytes(kvpkBytes)} · " +
                "recuperaste ${formatBytes(recovered)}. Tus guardados, módulos " +
                "y shaders quedan como estaban."
        } else {
            "Listo · comprimido: romfs.kvpk de ${formatBytes(kvpkBytes)}. " +
                "Tus guardados, módulos y shaders quedan como estaban."
        }
    }

    /** Bytes del paquete más su RomFS referenciado (sin doble conteo). */
    fun packBytes(pack: File): Long {
        var total = treeBytes(pack)
        val romfs = romfsAt(pack)
        if (romfs != null && romfs.isDirectory && !isInside(romfs, pack)) {
            total += treeBytes(romfs)
        }
        // Un comprimido puede vivir fuera del paquete (DM_ROMFS_KVPK con
        // ruta absoluta): su tamaño real también es del juego.
        val kvpk = KvpkLibrary.detect(pack)
        val kvpkFile = kvpk.file
        if (kvpk.ready && kvpkFile != null && !isInside(kvpkFile, pack)) {
            total += kvpk.bytes
        }
        return total
    }

    private fun isInside(child: File, parent: File): Boolean {
        val c = child.canonicalPath
        val p = parent.canonicalPath
        return c == p || c.startsWith(p + File.separator)
    }

    private fun treeBytes(root: File): Long {
        if (root.isFile) return root.length()
        if (!root.isDirectory) return 0
        var total = 0L
        root.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }
}
