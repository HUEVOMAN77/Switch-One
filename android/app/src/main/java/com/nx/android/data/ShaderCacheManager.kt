package com.nx.android.data

import com.nx.android.domain.ShaderCacheHeader
import com.nx.android.domain.ShaderCacheInfo
import com.nx.android.domain.ShaderCacheKey
import com.nx.android.domain.ShaderCacheRecord
import com.nx.android.domain.ShaderCacheStatus
import com.nx.android.domain.shaderCacheStatusFor
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * La caché de sombreadores de un juego, en su paquete (Fase 1 de "Fases 1
 * a 10"): inspeccionarla y limpiarla.
 *
 * Amplía [BootFailureAnalyzer.clearPipelineCache] (Fase 3: borrar
 * `vk_pipeline_cache.bin` de ese juego al recuperarse de un fallo en
 * sombreadores): la limpieza aquí es la misma función, más el `.tmp` que
 * deja un guardado interrumpido. El resto de la Fase 3 no cambia: su
 * recuperación sigue llamando al mismo borrado de siempre.
 *
 * Reglas (ver [ShaderCacheHeader] y NOTAS.md):
 * - Solo se toca el paquete de ESTE juego: `vk_pipeline_cache.bin` y su
 *   `.tmp`. Nunca `shaders.dmsv` (el paquete de sombreadores del juego),
 *   nunca el registro, nunca las partidas guardadas (viven fuera del
 *   paquete) y nunca el paquete de otro juego.
 * - La inspección es barata cuando el archivo no cambió desde la última
 *   vez (mismo tamaño y misma fecha: no se vuelve a hashear, solo se
 *   compara la clave guardada con la actual). Un archivo nuevo o cambiado
 *   se valida entero: cabecera y SHA-256 del contenido.
 * - Un archivo que cambió se atribuye a la clave actual: el archivo solo
 *   lo reescribe el host al jugar, y la inspección corre al abrir el
 *   detalle con la clave de ahora. Si el perfil cambió después de jugar y
 *   antes de abrir el detalle, la atribución puede ser la nueva (el aviso
 *   de "otra versión o perfil" se pierde en ese caso, no se borra nada
 *   solo: la consecuencia es solo cosmética).
 * - La reconstrucción no existe sin jugar: el host crea la caché mientras
 *   el juego corre. "Reconstruir" es limpiar y arrancar el juego (la
 *   pantalla lo hace en el mismo toque); la caché vuelve sola, y la
 *   primera vez puede tardar más.
 *
 * Nada de aquí lanza: sin paquete, sin archivo o sin poder leer, el
 * resultado es MISSING o UNKNOWN, nunca una excepción. La inspección con
 * SHA-256 de un archivo grande corre en IO (la llama el ViewModel en
 * `Dispatchers.IO`); la limpieza es un borrado y se hace en el hilo que
 * la pide.
 */
object ShaderCacheManager {

    /**
     * Lo que se sabe de la caché de este juego. `stored` es el registro de
     * la última inspección (null si nunca se inspeccionó).
     */
    fun inspect(
        pack: File?,
        currentKey: ShaderCacheKey,
        stored: ShaderCacheRecord?,
        now: Long = System.currentTimeMillis(),
    ): ShaderCacheInfo {
        if (pack == null) return ShaderCacheInfo.unknown(currentKey.titleId)
        val file = File(pack, BootFailureAnalyzer.PIPELINE_CACHE_FILE)
        val tmpLeftover = runCatching {
            File(pack, BootFailureAnalyzer.PIPELINE_CACHE_FILE + BootFailureAnalyzer.PIPELINE_CACHE_TMP_SUFFIX).isFile
        }.getOrDefault(false)
        if (!runCatching { file.isFile }.getOrDefault(false)) {
            return ShaderCacheInfo.missing(currentKey.titleId, tmpLeftover)
        }
        val size = runCatching { file.length() }.getOrDefault(0L)
        val mtime = runCatching { file.lastModified() }.getOrDefault(0L)
        if (stored != null && stored.titleId == currentKey.titleId &&
            stored.sizeBytes == size && stored.lastModifiedAt == mtime
        ) {
            // El archivo no cambió: no se vuelve a hashear. Solo se revisa
            // si la clave guardada sigue siendo la actual. Un archivo
            // dañado que no cambió sigue dañado.
            val status = shaderCacheStatusFor(stored.structural, stored.key, currentKey)
            return ShaderCacheInfo(
                titleId = currentKey.titleId,
                status = status,
                sizeBytes = size,
                lastModifiedAt = mtime,
                key = stored.key,
                tmpLeftover = tmpLeftover,
                record = stored.copy(lastSeenAt = now),
            )
        }
        // Archivo nuevo o cambiado: validación completa (cabecera + SHA-256).
        val structural = validate(file)
        val status = shaderCacheStatusFor(structural, currentKey, currentKey)
        val record = ShaderCacheRecord(
            titleId = currentKey.titleId,
            key = currentKey,
            sizeBytes = size,
            lastModifiedAt = mtime,
            structural = structural,
            lastSeenAt = now,
        )
        return ShaderCacheInfo(
            titleId = currentKey.titleId,
            status = status,
            sizeBytes = size,
            lastModifiedAt = mtime,
            key = currentKey,
            tmpLeftover = tmpLeftover,
            record = record,
        )
    }

    /**
     * Borra la caché de ESTE juego (el archivo y su `.tmp` si quedó uno) y
     * devuelve true si después ya no hay archivo de caché. Sin paquete,
     * false. Nunca toca `shaders.dmsv`, el registro, las partidas ni otros
     * paquetes: el borrado es el de la Fase 3
     * ([BootFailureAnalyzer.clearPipelineCache]).
     */
    fun clear(pack: File?): Boolean {
        if (pack == null) return false
        BootFailureAnalyzer.clearPipelineCache(pack)
        val file = File(pack, BootFailureAnalyzer.PIPELINE_CACHE_FILE)
        return runCatching { !file.isFile }.getOrDefault(false)
    }

    /**
     * La estructura del archivo: OK, formato viejo (LEGACY) o dañado
     * (CORRUPT). Lee la cabecera y, si es cabecera propia, el SHA-256 del
     * contenido por streaming (el archivo puede pesar 256 MB: no se carga
     * entero en memoria). Sin poder leer, CORRUPT.
     */
    fun validate(file: File): ShaderCacheStatus = runCatching {
        FileInputStream(file).use { input ->
            val head = ByteArray(ShaderCacheHeader.HEADER_SIZE)
            var read = 0
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n < 0) break
                read += n
            }
            val parsed = ShaderCacheHeader.parse(head.copyOf(read), file.length())
            when (parsed) {
                is ShaderCacheHeader.Parsed.Invalid -> ShaderCacheStatus.CORRUPT
                is ShaderCacheHeader.Parsed.Legacy -> ShaderCacheStatus.LEGACY
                is ShaderCacheHeader.Parsed.Envelope -> {
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    var remaining = parsed.payloadBytes
                    while (remaining > 0) {
                        val want = minOf(buffer.size.toLong(), remaining).toInt()
                        val n = input.read(buffer, 0, want)
                        if (n < 0) return ShaderCacheStatus.CORRUPT
                        digest.update(buffer, 0, n)
                        remaining -= n
                    }
                    if (digest.digest().contentEquals(parsed.digest)) {
                        ShaderCacheStatus.OK
                    } else {
                        ShaderCacheStatus.CORRUPT
                    }
                }
            }
        }
    }.getOrDefault(ShaderCacheStatus.CORRUPT)
}
