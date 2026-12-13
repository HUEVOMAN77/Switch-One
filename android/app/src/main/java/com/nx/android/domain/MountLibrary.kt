package com.nx.android.domain

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Modo Montaje, Fase 2: la biblioteca desde una carpeta.
 *
 * El porter (`porter/mount_meta.py`) lee la identidad de cada dump desde su
 * NCA de control (nombre, versión, icono) sin extraer el RomFS del juego;
 * acá esa lista de archivos se agrupa por juego: base primero, update y DLC
 * adjuntos. Estas entradas se muestran como «Tocar para preparar»: la
 * primera vez se preparan en segundo plano y después entran directo. Desde la
 * Fase 4, tocar Jugar enciende el montaje: preparación ligera (cfg +
 * shaders) con `--mount-romfs`, y el host lee rom del dump original.
 * Desde la Fase 6 la actualización y los DLC adjuntos montan con la base
 * (overlay BKTR + DLC por índice aoc): la versión mostrada es la del
 * update y sus archivos ganan. Si el montaje no puede, el paquete queda
 * clásico y el motivo queda en el registro y en pantalla.
 *
 * Puro Kotlin, sin Android ni Compose: las pruebas corren en la JVM. Las
 * cadenas van en español en el código, como el resto de KYVREN, para no
 * mover los conteos guardados de strings.xml.
 */

/** Un archivo de la carpeta tal como lo identificó el porter (o como quedó guardado). */
data class MountFile(
    val path: String,
    /** Title ID propio del dump (base …000, update …800, DLC), o null sin identificar. */
    val titleId: String?,
    /** Title ID de la aplicación a la que pertenece, o null sin identificar. */
    val appTitleId: String?,
    /** "base", "update", "dlc" o "unknown". */
    val kind: String,
    /** Nombre real del NACP, o null cuando no se pudo leer. */
    val name: String?,
    /** Versión de visualización del NACP (p. ej. "1.2.3"), o null. */
    val version: String?,
    /** Nombre de la miniatura cacheada en el sandbox, o null sin icono. */
    val icon: String?,
    /** Código de motivo cuando no se pudo identificar (ver [MountLibrary.reasonText]). */
    val reason: String?,
    /** Todos los títulos que trae el archivo (un fusionado trae base+update+DLC). */
    val titles: List<String> = emptyList(),
) {
    val fileName: String get() = File(path).name
}

/** Un juego de la carpeta: su base, sus updates y sus DLC, sin paquete en disco. */
data class MountEntry(
    /** Identidad estable: el title ID de la aplicación, o "path:<ruta>" sin identificar. */
    val key: String,
    val appTitleId: String?,
    /** Nombre real del NACP; sin identidad, el nombre de archivo limpio. */
    val name: String,
    val version: String?,
    /** Miniatura cacheada (nombre de archivo; la UI la resuelve en el sandbox). */
    val icon: String?,
    /** Los archivos del juego, con la base primero. */
    val files: List<MountFile>,
    /** Por qué no se pudo identificar del todo, o null si está identificado. */
    val reason: String?,
) {
    val baseFile: MountFile? get() = files.firstOrNull { it.kind == "base" }
    val hasBase: Boolean get() = baseFile != null

    /** Archivo principal: la base si está; si no, el primero que haya. */
    val mainFile: MountFile? get() = baseFile ?: files.firstOrNull()

    /** Updates adjuntos, contando el de un archivo fusionado. */
    val updateCount: Int
        get() = files.count { it.kind == "update" } +
            files.count { f -> f.kind == "base" && f.titles.any { kindOfTitle(it) == "update" } }

    /** DLC adjuntos, contando los de un archivo fusionado (base con DLC adentro). */
    val dlcCount: Int
        get() = files.count { it.kind == "dlc" } +
            files.filter { it.kind == "base" }
                .sumOf { f -> f.titles.count { kindOfTitle(it) == "dlc" } }

    companion object {
        fun kindOfTitle(titleId: String): String {
            val low = titleId.takeLast(3).toIntOrNull(16) ?: return "unknown"
            return when (low) {
                0 -> "base"
                0x800 -> "update"
                else -> "dlc"
            }
        }
    }
}

object MountLibrary {

    /**
     * Agrupa los archivos identificados por juego. Sin title ID, cada
     * archivo es su propia entrada sin identificar: aparece igual, con su
     * nombre de archivo y su motivo, sin tumbar el escaneo.
     */
    fun group(files: List<MountFile>): List<MountEntry> {
        val groups = LinkedHashMap<String, MutableList<MountFile>>()
        for (f in files) {
            val key = f.appTitleId?.uppercase() ?: "path:${f.path}"
            groups.getOrPut(key) { ArrayList() } += f
        }
        val out = ArrayList<MountEntry>()
        for ((key, groupFiles) in groups) {
            val sorted = groupFiles.sortedWith(compareBy<MountFile> { kindRank(it.kind) }
                .thenBy { versionKey(it) }
                .thenBy { it.fileName.lowercase() })
            val base = sorted.firstOrNull { it.kind == "base" }
            val name = base?.name?.takeIf { it.isNotBlank() }
                ?: sorted.firstNotNullOfOrNull { it.name?.takeIf { n -> n.isNotBlank() } }
                ?: GameIdentity.displayName(File(sorted.first().path))
            val version = sorted.filter { it.kind == "update" }
                .mapNotNull { it.version }
                .maxWithOrNull { a, b -> compareVersions(versionParts(a), versionParts(b)) }
                ?: base?.version
                ?: sorted.firstNotNullOfOrNull { it.version }
            val icon = base?.icon ?: sorted.firstNotNullOfOrNull { it.icon }
            val reason = when {
                base == null && sorted.any { it.kind == "update" } -> "update_sin_base"
                base == null && sorted.any { it.kind == "dlc" } -> "dlc_sin_base"
                base != null && base.name.isNullOrBlank() -> base.reason
                base == null -> sorted.firstNotNullOfOrNull { it.reason }
                else -> null
            }
            out += MountEntry(
                key = key,
                appTitleId = sorted.firstNotNullOfOrNull { it.appTitleId?.uppercase() },
                name = name,
                version = version,
                icon = icon,
                files = sorted,
                reason = reason,
            )
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /**
     * El title ID de la aplicación desde el title ID propio de un dump, la
     * misma cuenta que `porter/mount_meta.py` (`app_title_id`): base …000,
     * update …800, DLC = base + 0x1000 + índice. Null si la etiqueta no es
     * un title ID de 16 dígitos hexadecimales.
     */
    fun appTitleIdOf(titleId: String): String? {
        if (titleId.length != 16) return null
        val tid = titleId.toLongOrNull(16) ?: return null
        val low = tid and 0xFFF
        val app = when (low) {
            0L -> tid
            0x800L -> tid and 0xFFF.inv()
            else -> (tid and 0xFFF.inv()) - 0x1000
        }
        if (app < 0) return null
        return app.toString(16).uppercase().padStart(16, '0')
    }

    /**
     * Un archivo identificado solo por la etiqueta [title ID] de su nombre
     * (sin entorno o sin respuesta del porter): el tipo sale del sufijo del
     * title ID (…000 base, …800 update, otro DLC) y la aplicación se deriva
     * con [appTitleIdOf], así update y DLC agrupan con su base igual que en
     * el escaneo real. La etiqueta [vN] no manda: un fusionado base+update
     * lleva la versión del update en el nombre y sigue siendo la base; si
     * solo está el update con etiqueta de base, el porter lo dice al
     * preparar. Sin etiqueta, archivo suelto sin identificar, como siempre.
     */
    fun fallbackFile(path: String, tag: String?, reason: String): MountFile = MountFile(
        path = path,
        titleId = tag,
        appTitleId = tag?.let { appTitleIdOf(it) },
        kind = if (tag == null) "unknown" else MountEntry.kindOfTitle(tag),
        name = null,
        version = null,
        icon = null,
        reason = reason,
        titles = listOfNotNull(tag),
    )

    /**
     * Las entradas de montaje que se muestran junto a la biblioteca
     * preparada: un juego ya preparado no se duplica como «Tocar para
     * preparar», porque su tarjeta preparada ya es la que juega.
     */
    fun visible(entries: List<MountEntry>, preparedTitleIds: Set<String>): List<MountEntry> {
        val prepared = preparedTitleIds.map { it.uppercase() }.toSet()
        return entries.filter { it.appTitleId == null || it.appTitleId.uppercase() !in prepared }
    }

    /**
     * Por qué esta entrada no puede montarse todavía, o null si puede.
     * Único código: "sin_base" (falta el juego base). Desde la Fase 6 una
     * actualización adjunta ya no bloquea: monta como overlay sobre la
     * base (BKTR) con sus módulos, y los DLC montan por su índice aoc.
     */
    fun mountBlockReason(entry: MountEntry): String? =
        if (!entry.hasBase) "sin_base" else null

    /**
     * Pulido del montaje: qué camino manda al tocar Jugar cuando ya hay un
     * paquete preparado. El montado es el preferido y el clásico queda como
     * respaldo visible, nunca como camino silencioso por defecto cuando el
     * original está en la carpeta y la verificación previa pasa (base y
     * capas presentes, sin bloqueo de montaje). La verificación previa no
     * promete que el lector del host monte: eso lo comprueba `:play` antes
     * de arrancar (MountLaunchGuard) y, si falla, se cae al clásico con un
     * aviso de una línea o se ofrece prepararlo, como hasta ahora.
     */
    enum class MountPreference {
        /** Ya hay paquete montado: Jugar entra montado (con su blindaje). */
        MOUNTED_READY,
        /** Hay paquete clásico y original montable: se ofrece montado primero. */
        MOUNTED_AVAILABLE,
        /** Solo clásico jugable: Jugar entra clásico, sin oferta de montaje. */
        CLASSIC_ONLY,
        /** Hay original en carpeta pero no puede montar: el motivo se dice. */
        MOUNT_BLOCKED,
    }

    fun preference(
        packRomfsMount: String,
        entry: MountEntry?,
        exists: (String) -> Boolean,
    ): MountPreference = when {
        packRomfsMount.isNotBlank() -> MountPreference.MOUNTED_READY
        entry == null -> MountPreference.CLASSIC_ONLY
        mountBlockReason(entry) != null -> MountPreference.MOUNT_BLOCKED
        entry.files.any { !exists(it.path) } -> MountPreference.MOUNT_BLOCKED
        else -> MountPreference.MOUNTED_AVAILABLE
    }

    /** El motivo de no montar, en lenguaje de jugador. */
    fun mountBlockText(code: String?): String? = when (code) {
        null -> null
        "sin_base" -> "Falta el juego base en la carpeta para poder jugarlo."
        else -> "Este juego todavía no se puede montar: se prepara el paquete clásico."
    }

    /**
     * Claves de entradas con algún archivo que ya no está donde estaba
     * (Fase 7: también la actualización o un DLC movido, no solo la base:
     * montar sin esa capa serviría otra versión o caería a clásico en
     * silencio, así que la entrada se marca y se ofrece reubicar ese
     * archivo o preparar el paquete clásico).
     */
    fun missingKeys(entries: List<MountEntry>, exists: (String) -> Boolean): Set<String> =
        entries.filter { entry -> entry.files.any { !exists(it.path) } }
            .map { it.key }.toSet()

    /** Los archivos de la entrada que ya no están, en orden base/update/DLC. */
    fun missingFiles(entry: MountEntry, exists: (String) -> Boolean): List<MountFile> =
        entry.files.filter { !exists(it.path) }

    /**
     * Los orígenes de un paquete ya montado (`romfs_mount` del manifiesto,
     * lista base:actualización:DLC de la Fase 6), o lista vacía si el
     * paquete es clásico.
     */
    fun mountOrigins(romfsMount: String): List<String> =
        romfsMount.split(':').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Los orígenes montados que ya no están (Fase 7): un paquete montado
     * cuyo NSP se movió no debe lanzar a un rom no encontrado; la UI lo
     * dice y ofrece reubicar (re-preparar montado desde la ruta nueva, el
     * sello de la Fase 5 reusa los módulos) o el paquete clásico si la
     * base sigue ahí. Los guardados, por title ID, no se tocan.
     */
    fun missingOrigins(romfsMount: String, exists: (String) -> Boolean): List<String> =
        mountOrigins(romfsMount).filter { !exists(it) }

    /** Reubicar un archivo movido: la entrada conserva nombre, icono y adjuntos. */
    fun relocate(files: List<MountFile>, oldPath: String, newPath: String): List<MountFile> =
        files.map { if (it.path == oldPath) it.copy(path = newPath) else it }

    /** El motivo en lenguaje de jugador. El código viaja del porter; acá se dice en español. */
    fun reasonText(code: String?): String? = when (code) {
        null -> null
        "no_keys" -> "Todavía no elegiste tu prod.keys: sin claves no puedo leer el nombre ni el icono."
        "no_header_key" -> "Tu prod.keys no trae header_key: no puedo leer la identidad de este archivo."
        "missing_key" -> "A tu prod.keys le falta una clave de este juego: no pude leer su nombre ni su icono."
        "no_ticket" -> "Este archivo usa clave de título y no trae su ticket: no pude leer su identidad."
        "personalized_ticket" -> "El ticket de este archivo es personalizado: no pude leer su identidad."
        "no_control" -> "No encontré los datos de control de este archivo: puede estar incompleto."
        "unsupported_encryption", "unsupported_section" ->
            "Este archivo usa un cifrado que la biblioteca todavía no lee para identificarlo."
        "compressed_unsupported" -> "No pude descomprimir la parte de control de este archivo para identificarlo."
        "decrypt_failed" -> "No pude descifrar los datos de control: revisá que tu prod.keys sea la de tu consola."
        "empty_file" -> "Este archivo está vacío: parece una descarga cortada."
        "missing_file" -> "Este archivo ya no está donde estaba."
        "not_a_dump" -> "Este archivo no parece un juego válido (NSP/XCI/NSZ/XCZ)."
        "corrupt" -> "Este archivo parece dañado o incompleto."
        "update_sin_base" -> "Esto es una actualización sin su juego base en la carpeta."
        "dlc_sin_base" -> "Esto es un DLC sin su juego base en la carpeta."
        "env_not_ready" -> "El entorno todavía no está preparado: muestro el nombre de archivo por ahora."
        "scan_failed" -> "No pude leer la identidad de la carpeta: muestro los nombres de archivo por ahora."
        else -> "No pude identificar este archivo todavía."
    }

    // ---- JSON: la salida del porter y el estado guardado comparten forma ----

    /** La lista JSON que imprime `porter.mount_meta`; null si no es esa lista. */
    fun parsePorterJson(json: String): List<MountFile>? = try {
        val arr = JSONArray(json.trim())
        List(arr.length()) { i -> decodeFile(arr.getJSONObject(i)) }
    } catch (e: Exception) {
        null
    }

    fun encodeFiles(files: List<MountFile>): String {
        val arr = JSONArray()
        files.forEach { arr.put(encodeFile(it)) }
        return arr.toString()
    }

    fun decodeFiles(json: String?): List<MountFile> {
        if (json.isNullOrBlank()) return emptyList()
        return parsePorterJson(json) ?: emptyList()
    }

    private fun encodeFile(f: MountFile): JSONObject = JSONObject()
        .put("path", f.path)
        .put("title_id", f.titleId ?: JSONObject.NULL)
        .put("app_title_id", f.appTitleId ?: JSONObject.NULL)
        .put("kind", f.kind)
        .put("name", f.name ?: JSONObject.NULL)
        .put("version", f.version ?: JSONObject.NULL)
        .put("icon", f.icon ?: JSONObject.NULL)
        .put("reason", f.reason ?: JSONObject.NULL)
        .put("titles", JSONArray(f.titles))

    private fun decodeFile(o: JSONObject): MountFile {
        fun str(key: String): String? =
            if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotBlank() }
        val titlesArr = o.optJSONArray("titles")
        return MountFile(
            path = o.optString("path"),
            titleId = str("title_id"),
            appTitleId = str("app_title_id"),
            kind = o.optString("kind", "unknown").ifBlank { "unknown" },
            name = str("name"),
            version = str("version"),
            icon = str("icon"),
            reason = str("reason"),
            titles = if (titlesArr == null) emptyList()
            else List(titlesArr.length()) { titlesArr.optString(it) }.filter { it.isNotBlank() },
        )
    }

    private fun kindRank(kind: String): Int = when (kind) {
        "base" -> 0
        "update" -> 1
        "dlc" -> 2
        else -> 3
    }

    /** Orden de updates por la etiqueta [vN] del nombre; sin etiqueta, al final. */
    private fun versionKey(f: MountFile): String {
        val v = GameFolderScanner.versionOf(f.fileName) ?: return "zzzz"
        return v.joinToString(".") { it.toString().padStart(8, '0') }
    }

    private fun versionParts(version: String): List<Int> =
        version.split('.').map { it.toIntOrNull() ?: 0 }

    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val c = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
