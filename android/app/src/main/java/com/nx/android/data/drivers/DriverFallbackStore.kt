package com.nx.android.data.drivers

import com.nx.android.domain.drivers.DriverFallback
import java.io.File

/**
 * Los archivos del respaldo de driver dentro del paquete del juego
 * (domain/drivers/DriverFallback.kt decide; aquí solo se guarda):
 * `driver-attempt.txt` es el arranque en curso con un driver sin probar y
 * `driver-fallback.txt` el registro de los que ya cerraron este juego al
 * arrancar, con el motivo en español. Viven en el paquete porque el fallo
 * es de este juego con ese driver, no del teléfono entero: otro juego con
 * el mismo driver se prueba por su cuenta.
 *
 * Las escrituras son atómicas (temporal + renombre, como env.txt): un
 * crash a mitad de escritura no deja medio archivo que el próximo arranque
 * lea como verdad.
 */
object DriverFallbackStore {

    const val ATTEMPT_FILE = "driver-attempt.txt"
    const val RECORD_FILE = "driver-fallback.txt"

    fun writeAttempt(pack: File, attempt: DriverFallback.Attempt) {
        writeAtomic(File(pack, ATTEMPT_FILE), DriverFallback.attemptText(attempt))
    }

    fun readAttempt(pack: File): DriverFallback.Attempt? {
        val file = File(pack, ATTEMPT_FILE)
        if (!file.isFile) return null
        return runCatching { DriverFallback.parseAttempt(file.readText(Charsets.UTF_8)) }
            .getOrNull()
    }

    fun clearAttempt(pack: File) {
        runCatching { File(pack, ATTEMPT_FILE).delete() }
    }

    fun readRecord(pack: File): DriverFallback.Record {
        val file = File(pack, RECORD_FILE)
        if (!file.isFile) return DriverFallback.Record()
        return runCatching { DriverFallback.parseRecord(file.readText(Charsets.UTF_8)) }
            .getOrDefault(DriverFallback.Record())
    }

    /** Registra el fallo y devuelve el registro ya guardado. */
    fun recordFailure(
        pack: File,
        attempt: DriverFallback.Attempt,
        signal: Int,
        whenMs: Long = System.currentTimeMillis(),
    ): DriverFallback.Record {
        val record = DriverFallback.recordFailure(readRecord(pack), attempt, signal, whenMs)
        writeAtomic(File(pack, RECORD_FILE), DriverFallback.recordText(record))
        return record
    }

    /** La elección manual explícita de ese driver: sale de los fallados. */
    fun clearFailed(pack: File, driverPath: String) {
        val record = readRecord(pack)
        val cleared = DriverFallback.clearFailed(record, driverPath)
        if (cleared != record) {
            writeAtomic(File(pack, RECORD_FILE), DriverFallback.recordText(cleared))
        }
    }

    private fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".new")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
