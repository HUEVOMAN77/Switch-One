package com.nx.android.feature.kyvren

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.security.MessageDigest

/**
 * Respaldo del archivo original fuera del teléfono (KYVREN 1.3, Fase 4).
 *
 * El destino lo elige Edward con el selector del sistema (SAF,
 * `OpenDocumentTree`): un disco externo USB, una tarjeta SD, otra carpeta
 * o un proveedor en la nube que Android ofrezca. Ese es el límite exacto
 * de lo viable sin permisos especiales: la app no puede mover archivos a
 * un disco externo por su cuenta ni en silencio; el sistema pide que
 * Edward elija la carpeta, y recién ahí la app copia adentro.
 *
 * La copia se verifica de verdad antes de que se ofrezca borrar nada:
 * tamaño exacto y SHA-256 de la copia releída contra el del original,
 * calculado mientras se copia. Si algo falla o no cuadra, esa copia se
 * intenta quitar del destino y el original queda intacto en el teléfono.
 * Borrar el original es un paso aparte, con su propia confirmación en la
 * interfaz, y solo sobre los archivos que esta copia verificó.
 *
 * Sin dependencias nuevas: DocumentsContract y ContentResolver directos,
 * sin DocumentFile. Todo corre en IO; el progreso se avisa por callback.
 */
object OriginalBackup {

    /** Resultado de respaldar: qué quedó verificado y qué falló, con motivo. */
    data class Result(
        val verified: List<File>,
        val failed: List<Pair<File, String>>,
        val bytes: Long,
    ) {
        val allVerified: Boolean get() = failed.isEmpty() && verified.isNotEmpty()
    }

    /**
     * Copia [files] a la carpeta SAF [treeUri] y verifica cada copia.
     * [onProgress] recibe bytes copiados, total y nombre en curso.
     */
    fun copyToTree(
        context: Context,
        treeUri: Uri,
        files: List<File>,
        onProgress: (doneBytes: Long, totalBytes: Long, currentName: String) -> Unit,
    ): Result {
        val resolver = context.contentResolver
        val parentUri = runCatching {
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri),
            )
        }.getOrNull() ?: return Result(
            emptyList(),
            files.map { it to "no pude abrir la carpeta elegida" },
            0,
        )
        val total = files.sumOf { it.length() }
        var done = 0L
        val verified = ArrayList<File>()
        val failed = ArrayList<Pair<File, String>>()
        for (file in files) {
            onProgress(done, total, file.name)
            val outcome = runCatching {
                copyOne(context, parentUri, file) { copied ->
                    onProgress(done + copied, total, file.name)
                }
            }
            val error = outcome.exceptionOrNull()?.message
                ?: outcome.getOrNull()
            if (error == null) {
                verified += file
                done += file.length()
            } else {
                failed += file to error
                done += file.length()
            }
            onProgress(done, total, file.name)
        }
        return Result(verified, failed, verified.sumOf { it.length() })
    }

    /**
     * Copia un archivo y devuelve null si la copia quedó verificada, o el
     * motivo en español si no. Una copia que no verifica se intenta borrar
     * del destino para no dejar un respaldo a medias que parezca bueno.
     */
    private fun copyOne(
        context: Context,
        parentUri: Uri,
        file: File,
        onCopied: (Long) -> Unit,
    ): String? {
        val resolver = context.contentResolver
        val target = DocumentsContract.createDocument(
            resolver, parentUri, "application/octet-stream", file.name,
        ) ?: return "el destino no dejó crear ${file.name}"
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        val written = runCatching {
            val out = resolver.openOutputStream(target, "w")
                ?: error("el destino no dejó escribir ${file.name}")
            out.use { output ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        onCopied(copied)
                    }
                }
                output.flush()
            }
        }
        if (written.isFailure) {
            deleteQuietly(context, target)
            return "la copia de ${file.name} se cortó: " +
                (written.exceptionOrNull()?.message ?: "motivo no registrado")
        }
        if (copied != file.length()) {
            deleteQuietly(context, target)
            return "la copia de ${file.name} quedó incompleta y la quité del destino"
        }
        // Verificación real: tamaño en el destino y SHA-256 releyendo la
        // copia. Sin esto no se ofrece borrar el original.
        val targetSize = querySize(context, target)
        if (targetSize != null && targetSize != file.length()) {
            deleteQuietly(context, target)
            return "la copia de ${file.name} no tiene el tamaño del original " +
                "y la quité del destino"
        }
        val backDigest = MessageDigest.getInstance("SHA-256")
        val readBack = runCatching {
            val input = resolver.openInputStream(target)
                ?: error("no pude releer la copia")
            input.use { stream ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    backDigest.update(buffer, 0, read)
                }
            }
        }
        if (readBack.isFailure ||
            !digest.digest().contentEquals(backDigest.digest())
        ) {
            deleteQuietly(context, target)
            return "la copia de ${file.name} no verificó byte a byte y la " +
                "quité del destino; tu original queda como estaba"
        }
        return null
    }

    private fun querySize(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(
            uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0)
            else null
        }
    }.getOrNull()

    private fun deleteQuietly(context: Context, uri: Uri) {
        runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }

    /**
     * Borra del teléfono solo los originales ya respaldados y verificados.
     * Devuelve los borrados y los que no se pudieron borrar (quedan en su
     * carpeta y se dice; nunca se finge el espacio recuperado).
     */
    fun deleteOriginals(files: List<File>): Pair<List<File>, List<File>> {
        val deleted = ArrayList<File>()
        val failed = ArrayList<File>()
        for (file in files) {
            val gone = runCatching { !file.exists() || file.delete() }
                .getOrDefault(false)
            if (gone) deleted += file else failed += file
        }
        return deleted to failed
    }
}
