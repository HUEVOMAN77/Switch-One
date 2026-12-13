package com.nx.android.domain

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Blindaje de lanzamiento del Modo Montaje: un juego montado cuyo rom no
 * monta en el host (p. ej. el master hash de ExeFS que el lector rechazaba)
 * no debe lanzar a pantalla negra ni cerrarse sin decir nada.
 *
 * Cómo sabe la app ANTES de lanzar que el montaje va a fallar, sin una
 * segunda implementación del lector:
 *
 *  1. La comprobación previa con el mismo lector: al entrar a `:play`,
 *     antes de `Native.start`, la app llama `Native.mountCheck`, un gancho
 *     JNI mínimo que abre el provider del host (`dm_rom_provider_open`,
 *     el mismo que `hle_fs.c` usa al primer acceso a rom) sobre la lista
 *     de dumps y las claves del paquete. Si el estado es FAILED (no montó
 *     y no hay carpeta extraída de respaldo), no se arranca el host: se
 *     dice el motivo en español y queda registrado en [FAILURE_FILE].
 *     La preparación ligera no predice esto: el porter extrae bien con su
 *     lector y el que fallaba era el del host.
 *  2. La evidencia ya en disco: el marcador [FAILURE_FILE] de esa
 *     comprobación, o la línea que el host ya dejó en `log.txt` de una
 *     corrida anterior («could not be mounted … no extracted RomFS
 *     folder»). Con eso la biblioteca ni siquiera entra a `:play`: cae al
 *     paquete clásico preparado si existe, o avisa y ofrece prepararlo.
 *
 * La evidencia vale solo para los mismos dumps, las mismas claves y el
 * mismo host (huella por ruta, tamaño y fecha): si el archivo, el
 * prod.keys o el lector cambiaron después del fallo, la evidencia vieja
 * se ignora y el montaje se prueba de nuevo. Sin esto, un fallo del
 * lector viejo condenaba el juego al paquete clásico para siempre
 * aunque el lector ya estuviera corregido (Wonder, 2026-12-12). Un fallo con carpeta extraída presente no bloquea:
 * el host ya cae a esa carpeta (DM_ROM_FALLBACK) y el juego corre.
 *
 * Puro Kotlin + java.io, sin Android ni Compose: las pruebas corren en la
 * JVM. Las cadenas van en español en el código, como el resto de KYVREN,
 * para no mover los conteos guardados de strings.xml.
 */
object MountLaunchGuard {

    /** Marcador en el paquete: el montaje falló, con su motivo y su huella. */
    const val FAILURE_FILE = "kyvren-montaje-fallo.txt"

    /**
     * Marcador en el paquete: la comprobación previa montó bien con estos
     * dumps, estas claves y este host (la huella incluye el host, así un
     * lector corregido se vuelve a comprobar una vez y después no se paga
     * abrir el montaje dos veces en cada arranque).
     */
    const val OK_FILE = "kyvren-montaje-ok.txt"

    /** Un montaje que se sabe que falla: el motivo del lector, en sus palabras. */
    data class Failure(val reason: String, val dumpList: String)

    /** Una fila de env.txt del paquete (la última gana, como al leerla el host). */
    fun envValue(pack: File, key: String): String? {
        val env = File(pack, "env.txt")
        if (!env.isFile) return null
        var value: String? = null
        runCatching {
            env.useLines { lines ->
                for (line in lines) {
                    val row = line.trim()
                    if (row.startsWith("$key=")) value = row.removePrefix("$key=").trim()
                }
            }
        }
        return value?.takeIf { it.isNotEmpty() }
    }

    /**
     * La carpeta extraída a la que el host caería si el montaje falla: la
     * misma que `hle_fs.c` calcula (DM_ROMFS de env.txt, o `romfs` dentro
     * del paquete). Existe solo si está en disco.
     */
    fun fallbackFolder(pack: File): File? {
        val named = envValue(pack, "DM_ROMFS")?.let { File(it) }
        val folder = named ?: File(pack, "romfs")
        return folder.takeIf { it.isDirectory }
    }

    /**
     * El fallo de montaje ya conocido para este paquete, o null si no hay
     * evidencia vigente: primero el marcador de la comprobación previa,
     * después la línea del host en el registro de la última corrida (y la
     * anterior, si la última ni llegó a rom). [dumpList] es la lista
     * actual del paquete (`romfs_mount`); evidencia de otra lista, o de
     * antes de que un dump o las claves cambiaran, no cuenta.
     */
    fun knownFailure(
        pack: File,
        dumpList: String,
        keysPath: String?,
        hostPath: String? = null,
    ): Failure? {
        if (dumpList.isBlank()) return null
        readMarker(File(pack, FAILURE_FILE))?.let { (fingerprint, reason) ->
            if (fingerprint == fingerprint(dumpList, keysPath, hostPath)) {
                return Failure(reason, dumpList)
            }
        }
        for (name in listOf("log.txt", "log.prev.txt")) {
            val log = File(pack, name)
            if (!log.isFile) continue
            val text = readHeadAndTail(log)
            // La última corrida que llegó a rom manda: si montó o cayó a la
            // carpeta, un fallo de la corrida anterior ya no cuenta.
            if (!logMentionsMount(text, dumpList)) continue
            val failure = parseLogFailure(text, dumpList) ?: return null
            if (inputsNewerThan(dumpList, keysPath, log.lastModified())) return null
            // Un host más nuevo que el registro es otro lector: su fallo ya
            // no describe este montaje y la comprobación previa de :play
            // protege el reintento.
            val hostAt = hostPath?.let { File(it).lastModified() } ?: 0L
            if (hostAt > log.lastModified()) return null
            return failure
        }
        return null
    }

    /**
     * La última palabra del host sobre este montaje en un registro: el
     * fallo sin carpeta de respaldo, o null si montó, si cayó a la carpeta
     * extraída (el juego corre igual) o si el registro no habla de esta
     * lista de dumps. Las líneas son las de `rom_provider_for` en
     * `hle_fs.c`; el motivo viaja en las palabras del lector.
     */
    fun parseLogFailure(logText: String, dumpList: String): Failure? {
        var failure: Failure? = null
        for (line in logText.lineSequence()) {
            when {
                line.contains("rom mounted from the original dump $dumpList") ->
                    failure = null
                line.contains("DM_ROMFS_MOUNT $dumpList could not be mounted:") -> {
                    val reason = line.substringAfter("could not be mounted:").trim()
                    failure = if (reason.contains("no extracted RomFS folder")) {
                        Failure(
                            reason.substringBefore(" -- and there is no extracted").trim(),
                            dumpList,
                        )
                    } else {
                        null // cayó a la carpeta extraída: el juego corre
                    }
                }
            }
        }
        return failure
    }

    /** El registro habla de esta lista de dumps (montó, cayó a la carpeta o falló). */
    fun logMentionsMount(logText: String, dumpList: String): Boolean =
        logText.contains("rom mounted from the original dump $dumpList") ||
            logText.contains("DM_ROMFS_MOUNT $dumpList could not be mounted:")

    /** Deja registrado que este montaje falló, para que la biblioteca no relance a ciegas. */
    fun recordFailure(
        pack: File,
        dumpList: String,
        keysPath: String?,
        reason: String,
        hostPath: String? = null,
    ) {
        writeMarker(
            File(pack, FAILURE_FILE),
            fingerprint(dumpList, keysPath, hostPath),
            reason.ifBlank { "el lector del host no pudo montar el archivo original" },
        )
        runCatching { File(pack, OK_FILE).delete() }
    }

    /** Deja registrado que la comprobación previa montó bien con este host. */
    fun recordOk(pack: File, dumpList: String, keysPath: String?, hostPath: String?) {
        writeMarker(File(pack, OK_FILE), fingerprint(dumpList, keysPath, hostPath), "")
        runCatching { File(pack, FAILURE_FILE).delete() }
    }

    /** La comprobación previa ya montó bien con estos dumps, claves y host: no repetirla. */
    fun okMatches(pack: File, dumpList: String, keysPath: String?, hostPath: String?): Boolean {
        val (fingerprint, _) = readMarker(File(pack, OK_FILE)) ?: return false
        return fingerprint == fingerprint(dumpList, keysPath, hostPath)
    }

    /** Olvida la evidencia guardada (el jugador pidió probar el montaje de nuevo). */
    fun clearFailure(pack: File) {
        runCatching { File(pack, FAILURE_FILE).delete() }
    }

    /** El aviso de una línea al caer al paquete clásico preparado. */
    fun classicFallbackText(): String =
        "El montaje desde el archivo original falló: juego desde tu paquete clásico preparado."

    /** El aviso de una línea al caer a la carpeta extraída del mismo paquete. */
    fun folderFallbackText(): String =
        "El montaje desde el archivo original falló: juego desde la carpeta extraída."

    // ---- respaldo clásico: un paquete válido existente nunca invisible ----

    /**
     * Un paquete candidato a respaldo clásico, con lo que su manifiesto dice.
     * [romfsAt] puede venir del marcador compartido por title ID
     * (runtimes/<id>/build.json): tras preparar el montado ese marcador dice
     * otra cosa (o nada) y NO describe a este paquete, así que la validez se
     * decide con el propio paquete ([classicRomfsFolder]), no con ese dato.
     */
    data class ClassicCandidate(
        val pack: File,
        val titleId: String,
        val romfsMount: String,
        val romfsAt: String,
        /** Campo romfs_kvpk del manifiesto, si el porter lo escribió. */
        val romfsKvpk: String = "",
    )

    /**
     * La carpeta RomFS desde la que este paquete clásico leería rom, o null
     * si no está en disco: la de adentro del paquete (importado/PC), la que
     * su propio env.txt nombra (DM_ROMFS, la extracción del workspace) o la
     * que el manifiesto/marcador declara. Un paquete cuyo RomFS ya no está
     * (la preparación montada podó la extracción) no es respaldo jugable:
     * se ofrece preparar el clásico, no se lanza a un rom ausente.
     */
    fun classicRomfsFolder(pack: File, romfsAt: String = ""): File? {
        val named = listOfNotNull(
            File(pack, "RomFS"),
            envValue(pack, "DM_ROMFS")?.let { File(it) },
            romfsAt.takeIf { it.isNotBlank() }?.let { File(it) },
            File(pack, "romfs"),
        )
        return named.firstOrNull { it.isDirectory }
    }

    /**
     * El respaldo clásico de este juego entre [candidates], venga de donde
     * venga (otro volumen, copia importada, la misma carpeta de paquetes):
     * mismo title ID, clásico (sin romfs_mount), distinto del paquete
     * montado actual y con su RomFS presente. El más nuevo gana. Antes esto
     * solo miraba la lista ya deduplicada de la biblioteca y exigía
     * !romfsMissing según el marcador compartido: un clásico válido
     * importado (misma clave que el montado, fuera de la lista visible) o
     * con el marcador reescrito por la preparación montada quedaba
     * invisible y el guardián decía «no hay paquete clásico de respaldo»
     * teniéndolo en disco.
     */
    fun pickClassicBackup(
        candidates: List<ClassicCandidate>,
        titleId: String,
        currentPack: File,
    ): ClassicCandidate? = candidates
        .filter {
            it.titleId.equals(titleId, ignoreCase = true) &&
                it.romfsMount.isBlank() &&
                // Un comprimido no es respaldo clásico, aunque su carpeta
                // extraída todavía exista: caer a él sería caer al mismo
                // KVPK que acaba de fallar. La detección mira env/archivo,
                // no solo el manifiesto.
                KvpkLibrary.detect(it.pack, it.romfsKvpk).kind == KvpkLibrary.Kind.NONE &&
                it.pack.absolutePath != currentPack.absolutePath &&
                it.pack.isDirectory &&
                classicRomfsFolder(it.pack, it.romfsAt) != null
        }
        .maxByOrNull { it.pack.lastModified() }

    // ---- pedido de preparar el clásico desde la pantalla de bloqueo ----

    /** Pedido que :play deja en disco y la biblioteca recoge al volver. */
    const val CLASSIC_REQUEST_FILE = "kyvren-clasico-pedido.txt"

    /**
     * Preparar el paquete clásico de este juego y jugar (pedido de :play).
     * [basePath] puede venir vacío cuando el bloqueo fue de un paquete
     * comprimido: :play no conoce el dump original (el env del KVPK no lo
     * nombra) y la biblioteca lo resuelve por title ID desde su carpeta
     * o su ruta guardada. [fromCompressed] distingue ese caso en el
     * archivo (cuarta línea, opcional: un pedido viejo de tres líneas se
     * lee como siempre).
     */
    data class ClassicRequest(
        val titleId: String,
        val name: String,
        val basePath: String,
        val fromCompressed: Boolean = false,
    )

    fun writeClassicRequest(dir: File, request: ClassicRequest): Boolean = runCatching {
        dir.mkdirs()
        File(dir, CLASSIC_REQUEST_FILE).writeText(
            "${request.titleId}\n${request.name}\n${request.basePath}\n" +
                if (request.fromCompressed) "comprimido\n" else ""
        )
        true
    }.getOrDefault(false)

    /** El pedido pendiente, o null; leerlo lo consume (una sola vez). */
    fun takeClassicRequest(dir: File): ClassicRequest? {
        val file = File(dir, CLASSIC_REQUEST_FILE)
        if (!file.isFile) return null
        val lines = runCatching { file.readLines() }.getOrNull()
        runCatching { file.delete() }
        if (lines == null || lines.size < 3) return null
        val request = ClassicRequest(
            lines[0].trim(), lines[1].trim(), lines[2].trim(),
            fromCompressed = lines.getOrNull(3)?.trim() == "comprimido",
        )
        // Sin base solo vale si la biblioteca puede resolverla por title ID.
        return request.takeIf { it.basePath.isNotBlank() || it.titleId.isNotBlank() }
    }

    /**
     * El mensaje de la pantalla de bloqueo de :play, que no conoce la
     * biblioteca entera: nunca afirma «no hay respaldo» sin haberlo
     * buscado. Con respaldo encontrado se ofrece jugar desde él; sin
     * respaldo, preparar el clásico y jugar.
     */
    fun blockedText(reason: String, hasClassicBackup: Boolean): String =
        if (hasClassicBackup) {
            "No lancé el juego desde el archivo original: el montaje falla, " +
                "así que entraría a pantalla negra. Motivo del lector: " +
                "${reason.ifBlank { "sin motivo registrado" }}. " +
                "Tu paquete clásico preparado sigue ahí: podés jugar desde él."
        } else {
            failureText(reason)
        }

    /** El mensaje claro cuando no hay respaldo: qué pasó y qué se ofrece. */
    fun failureText(reason: String): String =
        "No lancé el juego: el montaje desde el archivo original falla y no hay " +
            "paquete clásico de respaldo, así que entraría a pantalla negra. " +
            "Motivo del lector: ${reason.ifBlank { "sin motivo registrado" }}. " +
            "Podés preparar el paquete clásico y jugar desde la extracción; " +
            "tus guardados quedan intactos."

    // ---- marcadores y huella ----

    private fun writeMarker(file: File, fingerprint: String, reason: String) {
        runCatching { file.writeText("$fingerprint\n$reason\n") }
    }

    private fun readMarker(file: File): Pair<String, String>? {
        if (!file.isFile) return null
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        val fingerprint = lines.firstOrNull()?.trim().orEmpty()
        if (fingerprint.isEmpty()) return null
        return fingerprint to lines.drop(1).joinToString("\n").trim()
    }

    /**
     * Huella de las entradas del montaje: cada dump y las claves por ruta,
     * tamaño y fecha, y el host cuando se lo conoce. Solo el hash viaja al
     * marcador; ningún valor de clave se lee ni se guarda.
     */
    private fun fingerprint(dumpList: String, keysPath: String?, hostPath: String?): String {
        val parts = ArrayList<String>()
        for (path in MountLibrary.mountOrigins(dumpList)) parts += stamp(path)
        parts += "keys:" + stamp(keysPath.orEmpty())
        if (hostPath != null) parts += "host:" + stamp(hostPath)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\n").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun stamp(path: String): String {
        if (path.isBlank()) return "|0|0"
        val file = File(path)
        return "$path|${if (file.isFile) file.length() else 0}|${file.lastModified()}"
    }

    /** Un dump o las claves cambiaron después de la evidencia: ya no describe este montaje. */
    private fun inputsNewerThan(dumpList: String, keysPath: String?, at: Long): Boolean {
        val paths = MountLibrary.mountOrigins(dumpList) + listOfNotNull(keysPath)
        return paths.any { File(it).lastModified() > at }
    }

    /**
     * El principio y el final del registro: la decisión de montaje se toma
     * al primer acceso a rom, temprano en la corrida, pero el archivo
     * puede pesar megabytes y no se lee entero en la biblioteca.
     */
    private fun readHeadAndTail(file: File): String = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val head = minOf(length, 512L * 1024)
            val headBytes = ByteArray(head.toInt())
            raf.readFully(headBytes)
            if (length <= head) return@use String(headBytes, Charsets.UTF_8)
            val tail = minOf(length - head, 128L * 1024)
            raf.seek(length - tail)
            val tailBytes = ByteArray(tail.toInt())
            raf.readFully(tailBytes)
            String(headBytes, Charsets.UTF_8) + "\n" + String(tailBytes, Charsets.UTF_8)
        }
    }.getOrDefault("")
}
