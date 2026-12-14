package com.nx.android.domain

import java.io.File
import java.security.MessageDigest

/**
 * Paquete comprimido propio (KVPK): la preparación clásica de siempre, pero
 * el RomFS queda guardado en un solo archivo `romfs.kvpk` comprimido y
 * verificado por el porter (`--romfs-kvpk`); el host lo sirve con
 * `DM_ROMFS_KVPK` en env.txt. Es el camino recomendado para ahorrar
 * espacio: no depende de que el lector de montaje lea el dump original
 * (ese camino queda intacto para quien lo use, pero ya no es el ahorro
 * que se recomienda).
 *
 * Detección, en este orden (la verdad del paquete ya hecho, como el
 * montaje): la fila `DM_ROMFS_KVPK=` de env.txt, el campo `romfs_kvpk`
 * del manifiesto si el porter lo escribe, o el archivo `romfs.kvpk`
 * dentro del paquete. Una ruta relativa se resuelve contra el paquete.
 * Declarado pero ausente o vacío = roto, y se dice: nunca se muestra
 * «Listo» sobre un archivo que no está, ni se lanza a pantalla negra.
 * La validez profunda (que el contenido descomprima y sirva rom) la
 * comprueba el host con su propio provider antes de arrancar
 * (GameActivity, el mismo gancho JNI del montaje extendido a KVPK);
 * acá solo se mira presencia y tamaño real, sin inventar un formato.
 *
 * Puro Kotlin + java.io, sin Android ni Compose: las pruebas corren en
 * la JVM. Las cadenas van en español en el código, como el resto de
 * KYVREN, para no mover los conteos guardados de strings.xml.
 */
object KvpkLibrary {

    /** La fila de env.txt con la que el host sirve el RomFS comprimido. */
    const val ENV_KEY = "DM_ROMFS_KVPK"

    /** El nombre del archivo comprimido dentro del paquete. */
    const val FILE_NAME = "romfs.kvpk"

    /** Marcador en el paquete: la comprobación previa del KVPK falló. */
    const val FAILURE_FILE = "kyvren-comprimido-fallo.txt"

    /** Marcador en el paquete: la comprobación previa ya leyó este KVPK bien. */
    const val OK_FILE = "kyvren-comprimido-ok.txt"

    enum class Kind {
        /** Sin KVPK: paquete clásico (o montado). */
        NONE,

        /** Hay romfs.kvpk presente y con tamaño: «Listo · comprimido». */
        READY,

        /** Declarado en env/manifiesto pero ausente o vacío: no se lanza. */
        BROKEN,
    }

    /**
     * Lo que el paquete dice de su comprimido. [bytes] es el tamaño real
     * del .kvpk en disco (0 si falta); [reason] el motivo exacto en
     * español cuando está roto, o null.
     */
    data class Info(
        val kind: Kind,
        val file: File?,
        val bytes: Long,
        val reason: String? = null,
    ) {
        val ready: Boolean get() = kind == Kind.READY
        val broken: Boolean get() = kind == Kind.BROKEN
        val compressed: Boolean get() = kind != Kind.NONE
    }

    val NONE = Info(Kind.NONE, null, 0)

    /**
     * Detecta el comprimido de un paquete. [manifestPath] es el campo
     * `romfs_kvpk` del manifiesto ("" si el porter no lo escribió: env y
     * archivo alcanzan). Solo lee env.txt y el tamaño del archivo; no
     * descomprime nada.
     */
    fun detect(pack: File, manifestPath: String = ""): Info {
        val declared = MountLaunchGuard.envValue(pack, ENV_KEY)
            ?: manifestPath.trim().takeIf { it.isNotEmpty() }
        if (declared != null) {
            val file = resolve(pack, declared)
            return when {
                !file.isFile -> Info(
                    Kind.BROKEN, file, 0,
                    "el paquete declara su RomFS comprimido en ${file.absolutePath} " +
                        "y ese archivo ya no está",
                )
                file.length() <= 0L -> Info(
                    Kind.BROKEN, file, 0,
                    "el archivo comprimido ${file.name} está vacío: parece una " +
                        "preparación cortada",
                )
                else -> Info(Kind.READY, file, file.length())
            }
        }
        val inside = File(pack, FILE_NAME)
        when {
            inside.isFile && inside.length() > 0L ->
                return Info(Kind.READY, inside, inside.length())
            inside.isFile -> return Info(
                Kind.BROKEN, inside, 0,
                "el archivo comprimido ${inside.name} está vacío: parece una " +
                    "preparación cortada",
            )
        }
        // Contenedor verificado NXZR (el método vigente): pedir
        // --romfs-kvpk hoy produce este contenedor, no romfs.kvpk
        // (porter/phone_port.py container_wanted). Sin reconocerlo, una
        // preparación buena terminaba con «No se pudo preparar el
        // contenedor» y no auto-lanzaba (FighterZ, 2026-12-14), aunque
        // el paquete estaba entero. La verdad del paquete: el campo
        // romfs_container del manifiesto (árbol + bytes guardados) o,
        // sin manifiesto legible, DM_ROMFS_ZSTD=1 con DM_ROMFS
        // apuntando a un árbol presente. Declarado pero ausente = roto.
        val man = runCatching {
            File(pack, "nx2a-data.json").takeIf { it.isFile }?.readText()
        }.getOrNull()
        val treePath = man?.let {
            Regex("\"romfs_container\"\\s*:\\s*\\{[^}]*\"tree\"\\s*:\\s*\"([^\"]+)\"")
                .find(it)?.groupValues?.get(1)
        }
        val stored = man?.let {
            Regex("\"romfs_container\"\\s*:\\s*\\{[^}]*\"bytes\"\\s*:\\s*(\\d+)")
                .find(it)?.groupValues?.get(1)?.toLongOrNull()
        } ?: 0L
        val envTree = if (MountLaunchGuard.envValue(pack, "DM_ROMFS_ZSTD") == "1") {
            MountLaunchGuard.envValue(pack, "DM_ROMFS")
        } else {
            null
        }
        val declaredTree = treePath ?: envTree
        if (declaredTree != null) {
            val tree = resolve(pack, declaredTree)
            return if (tree.isDirectory) {
                Info(Kind.READY, tree, stored)
            } else {
                Info(
                    Kind.BROKEN, tree, 0,
                    "el paquete declara su contenedor verificado en " +
                        "${tree.absolutePath} y ese árbol ya no está",
                )
            }
        }
        return NONE
    }

    /** Una ruta del env/manifiesto: absoluta tal cual, relativa contra el paquete. */
    fun resolve(pack: File, path: String): File {
        val file = File(path.trim())
        return if (file.isAbsolute) file else File(pack, path.trim())
    }

    /** El estado de la tarjeta/detalle, con el tamaño real del .kvpk. */
    fun statusText(info: Info): String? = when (info.kind) {
        Kind.NONE -> null
        Kind.READY -> "Listo · comprimido · ${PreparedNotice.formatBytes(info.bytes)}"
        Kind.BROKEN -> "Comprimido · no se puede leer"
    }

    /**
     * Lo que se espera recuperar al comprimir, para la confirmación: el
     * clásico medido menos lo que pese el .kvpk, que recién se sabe al
     * terminar. Sin prometer una cifra inventada: el texto dice el
     * clásico real y que la recuperación es esa diferencia; al terminar,
     * [recoveredBytes] da la cifra exacta con el .kvpk ya en disco.
     */
    fun estimateText(classicBytes: Long): String =
        "Tu paquete clásico ocupa ${PreparedNotice.formatBytes(classicBytes)}. " +
            "Al comprimir recuperás la diferencia entre eso y lo que pese el " +
            "archivo comprimido: la cifra exacta te la digo al terminar, con " +
            "el tamaño real ya medido."

    /** Bytes recuperados exactos tras comprimir (nunca negativos en el aviso). */
    fun recoveredBytes(classicBytesBefore: Long, kvpkBytes: Long): Long =
        (classicBytesBefore - kvpkBytes).coerceAtLeast(0)

    // ---- guardián de lanzamiento ----

    /** Qué hace Jugar con un paquete comprimido, decidido en un solo lugar. */
    enum class LaunchDecision {
        /** Comprimido sano (o sin fallo conocido): entra directo, sin diálogos. */
        PLAY_COMPRESSED,

        /** El KVPK falla y hay clásico de respaldo: se cae a él, con aviso. */
        PLAY_CLASSIC_BACKUP,

        /** El KVPK falla pero la carpeta extraída sigue: el host cae a ella. */
        PLAY_FOLDER_FALLBACK,

        /** El KVPK falla y no hay respaldo: pantalla de motivo, no pantalla negra. */
        BLOCKED,
    }

    /**
     * La decisión del guardián. [failureReason] es el fallo ya conocido
     * (marcador de la comprobación previa) o el motivo de un KVPK roto;
     * null = sin evidencia de fallo y Jugar entra directo (la
     * comprobación previa de :play vuelve a validar antes de arrancar).
     * El clásico de respaldo gana sobre la carpeta extraída: es un
     * paquete entero y conocido, no un resto de la conversión.
     */
    fun decide(
        info: Info,
        failureReason: String?,
        hasClassicBackup: Boolean,
        hasFolderFallback: Boolean,
    ): LaunchDecision {
        val failure = failureReason ?: info.reason
        if (info.kind == Kind.NONE || failure == null) {
            return LaunchDecision.PLAY_COMPRESSED
        }
        return when {
            hasClassicBackup -> LaunchDecision.PLAY_CLASSIC_BACKUP
            hasFolderFallback -> LaunchDecision.PLAY_FOLDER_FALLBACK
            else -> LaunchDecision.BLOCKED
        }
    }

    /** El aviso de una línea al caer al paquete clásico de respaldo. */
    fun classicFallbackText(): String =
        "El paquete comprimido no se pudo leer: juego desde tu paquete clásico de respaldo."

    /** El aviso de una línea al caer a la carpeta extraída del mismo paquete. */
    fun folderFallbackText(): String =
        "El paquete comprimido no se pudo leer: juego desde la carpeta extraída."

    /**
     * La pantalla de bloqueo: motivo exacto, qué se ofrece y qué no se
     * tocó. Nunca afirma «no hay respaldo» sin haberlo buscado.
     */
    fun blockedText(reason: String, hasClassicBackup: Boolean): String =
        if (hasClassicBackup) {
            "No lancé el juego desde el paquete comprimido: no se pudo leer, " +
                "así que entraría a pantalla negra. Motivo: " +
                "${reason.ifBlank { "sin motivo registrado" }}. " +
                "Tu paquete clásico de respaldo sigue ahí: podés jugar desde él."
        } else {
            failureText(reason)
        }

    /** El mensaje claro cuando no hay respaldo: qué pasó y qué se ofrece. */
    fun failureText(reason: String): String =
        "No lancé el juego: el paquete comprimido no se pudo leer y no hay " +
            "paquete clásico de respaldo, así que entraría a pantalla negra. " +
            "Motivo: ${reason.ifBlank { "sin motivo registrado" }}. " +
            "Podés volver a preparar el paquete clásico y jugar desde la " +
            "extracción; tus guardados, módulos y shaders quedan intactos."

    // ---- evidencia de la comprobación previa (marcadores con huella) ----

    /**
     * El fallo ya conocido para este KVPK, o null: el marcador de la
     * comprobación previa, válido solo para el mismo archivo (ruta,
     * tamaño y fecha) y el mismo host. Si el .kvpk se rehízo o el lector
     * se actualizó, la evidencia vieja se ignora y se prueba de nuevo:
     * un fallo viejo no condena el juego al clásico para siempre.
     */
    fun knownFailure(pack: File, info: Info, hostPath: String? = null): String? {
        val file = info.file ?: return info.reason
        if (info.broken) return info.reason
        // Árbol NXZR: el marcador de fallo lo escribió el aviso falso de
        // mountCheck sobre un contenedor sano; no condena el paquete.
        if (file.isDirectory) return null
        val (fingerprint, reason) = readMarker(File(pack, FAILURE_FILE)) ?: return null
        return if (fingerprint == fingerprint(file, hostPath)) {
            reason.ifBlank { "el lector del host no pudo leer el paquete comprimido" }
        } else {
            null
        }
    }

    /** Deja registrado que este KVPK falló, para que la biblioteca no relance a ciegas. */
    fun recordFailure(pack: File, file: File, hostPath: String?, reason: String) {
        writeMarker(
            File(pack, FAILURE_FILE),
            fingerprint(file, hostPath),
            reason.ifBlank { "el lector del host no pudo leer el paquete comprimido" },
        )
        runCatching { File(pack, OK_FILE).delete() }
    }

    /** Deja registrado que la comprobación previa leyó bien este KVPK con este host. */
    fun recordOk(pack: File, file: File, hostPath: String?) {
        writeMarker(File(pack, OK_FILE), fingerprint(file, hostPath), "")
        runCatching { File(pack, FAILURE_FILE).delete() }
    }

    /** La comprobación previa ya leyó bien este KVPK con este host: no repetirla. */
    fun okMatches(pack: File, file: File, hostPath: String?): Boolean {
        val (fingerprint, _) = readMarker(File(pack, OK_FILE)) ?: return false
        return fingerprint == fingerprint(file, hostPath)
    }

    /** Olvida la evidencia guardada (Edward pidió probar el comprimido de nuevo). */
    fun clearFailure(pack: File) {
        runCatching { File(pack, FAILURE_FILE).delete() }
    }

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

    /** Huella del .kvpk (ruta, tamaño, fecha) y del host cuando se lo conoce. */
    private fun fingerprint(file: File, hostPath: String?): String {
        val parts = listOf(
            "${file.absolutePath}|${if (file.isFile) file.length() else 0}|${file.lastModified()}",
            "host:" + if (hostPath.isNullOrBlank()) "|0|0" else {
                val host = File(hostPath)
                "$hostPath|${if (host.isFile) host.length() else 0}|${host.lastModified()}"
            },
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("\n").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
