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
     * El dump original del que el paquete monta rom (`DM_ROMFS_MOUNT=` de
     * env.txt, Modo Montaje Fase 4), o null si el paquete es clásico. Es la
     * verdad del paquete ya hecho: si el porter rechazó el montaje (p. ej.
     * juego con actualización), no hay fila y el aviso es el clásico.
     */
    fun mountedFrom(pack: File): String? {
        val env = File(pack, "env.txt")
        if (!env.isFile) return null
        val line = env.useLines { lines ->
            lines.firstOrNull { it.startsWith("DM_ROMFS_MOUNT=") }
        } ?: return null
        return line.removePrefix("DM_ROMFS_MOUNT=").trim().takeIf { it.isNotEmpty() }
    }

    /** El aviso de un paquete montado: el original es el juego, no se borra. */
    fun mountedMessage(sourcePath: String): String =
        "Montado desde NSP: el juego se lee de $sourcePath. " +
            "No borres ni muevas ese archivo original."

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

    /** Bytes del paquete más su RomFS referenciado (sin doble conteo). */
    fun packBytes(pack: File): Long {
        var total = treeBytes(pack)
        val romfs = romfsAt(pack)
        if (romfs != null && romfs.isDirectory && !isInside(romfs, pack)) {
            total += treeBytes(romfs)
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
