package com.nx.android.domain.drivers

/**
 * Respaldo seguro cuando un driver Vulkan elegido (a mano, automático o
 * universal) cierra el juego al arrancar: el próximo arranque entra con el
 * driver del sistema en vez de repetir el crash en bucle, y el motivo queda
 * guardado en español para mostrarlo en el detalle del juego.
 *
 * Cómo se detecta, sin adivinar:
 * - Antes de arrancar el host, GameActivity deja un intento
 *   ([Attempt]: qué driver, con qué etiqueta y de dónde salió la elección).
 * - Si el juego llega a presentar imagen y sigue vivo el tiempo de prueba,
 *   el intento se borra: ese driver quedó probado en este juego y un crash
 *   posterior (ya jugando) no le quita la elección al jugador.
 * - Si aparece la línea CRASH del host con el intento todavía presente, el
 *   driver no llegó a probarse: se registra el fallo ([Record]) y la fila
 *   del paquete vuelve al driver del sistema. Esto vale igual si el proceso
 *   muere antes de poder reaccionar: al próximo arranque, el intento que
 *   quedó junto al CRASH en log.txt dispara el mismo respaldo antes de
 *   elegir driver.
 * - Un intento sin CRASH (salida normal antes de la prueba, la app cerrada
 *   por el sistema) no culpa a nadie: se borra y todo sigue como estaba.
 *
 * El driver que falló queda en la lista de fallados de este juego: el
 * automático no lo vuelve a elegir solo. Si el jugador lo elige a mano otra
 * vez, esa elección explícita lo saca de la lista (StubFixStore) y se
 * prueba de nuevo con el mismo respaldo detrás.
 *
 * Puro Kotlin sin Android: las pruebas corren en la JVM. El archivo lo
 * guarda data/drivers/DriverFallbackStore.kt dentro del paquete.
 */
object DriverFallback {

    /** De dónde salió la elección del driver que se está probando. */
    enum class Source { MANUAL, AUTO, GLOBAL }

    /** Un arranque en curso con un driver que todavía no se probó. */
    data class Attempt(val driverPath: String, val label: String, val source: Source)

    /**
     * Lo que quedó guardado tras un fallo: los drivers que ya cerraron este
     * juego al arrancar (rutas, para que el automático los evite) y el
     * motivo del último fallo, en español, para mostrarlo.
     */
    data class Record(
        val failedPaths: Set<String> = emptySet(),
        val reason: String = "",
        val label: String = "",
        val source: Source? = null,
        val signal: Int = 0,
        val whenMs: Long = 0L,
    )

    /**
     * ¿Este fallo dispara el respaldo? Solo con un intento presente (el
     * driver no llegó a probarse presentando imagen) y un driver de verdad
     * elegido: con el del sistema no hay a dónde volver. La señal es la del
     * crash, o 0 en un arranque fallido sin señal (Native.start dijo que
     * no); null es «no hubo fallo» y nunca dispara.
     */
    fun shouldFallback(attempt: Attempt?, crashSignal: Int?): Boolean =
        attempt != null && attempt.driverPath.isNotBlank() && crashSignal != null

    /** El motivo visible, en español, con la salida que ya quedó aplicada. */
    fun reasonText(attempt: Attempt, signal: Int): String {
        val origin = when (attempt.source) {
            Source.MANUAL -> "el que elegiste a mano"
            Source.AUTO -> "el que KYVREN eligió solo"
            Source.GLOBAL -> "el universal de Configuración"
        }
        val fault = if (signal > 0) " (señal $signal)" else ""
        return "El driver ${attempt.label} ($origin) cerró este juego al " +
            "arrancar$fault, antes de llegar a jugar. Para que no se repita " +
            "en bucle, este juego quedó con el driver del sistema. Si " +
            "querés probarlo otra vez, elegilo a mano en el detalle del " +
            "juego; el automático no lo vuelve a elegir solo."
    }

    /** El registro nuevo tras un fallo: suma el driver a los fallados. */
    fun recordFailure(previous: Record, attempt: Attempt, signal: Int, whenMs: Long): Record =
        Record(
            failedPaths = previous.failedPaths + attempt.driverPath,
            reason = reasonText(attempt, signal),
            label = attempt.label,
            source = attempt.source,
            signal = signal,
            whenMs = whenMs,
        )

    /** Una elección manual explícita de ese driver lo saca de los fallados. */
    fun clearFailed(record: Record, driverPath: String): Record =
        if (driverPath !in record.failedPaths) record
        else record.copy(failedPaths = record.failedPaths - driverPath)

    // ---- El texto de los archivos del paquete (clave=valor por línea) ----
    // La etiqueta y el motivo pueden llevar «=» y acentos: se parte solo en
    // el primer «=» y el resto es el valor, tal cual.

    fun attemptText(attempt: Attempt): String = listOf(
        "driver=${attempt.driverPath}",
        "label=${attempt.label}",
        "source=${attempt.source.name}",
        "",
    ).joinToString("\n")

    fun parseAttempt(text: String): Attempt? {
        val rows = rows(text)
        val driver = rows["driver"]?.takeIf { it.isNotBlank() } ?: return null
        val source = runCatching { Source.valueOf(rows["source"].orEmpty()) }
            .getOrDefault(Source.MANUAL)
        return Attempt(driver, rows["label"]?.ifBlank { null } ?: driver, source)
    }

    fun recordText(record: Record): String = buildList {
        record.failedPaths.sorted().forEach { add("failed=$it") }
        if (record.reason.isNotBlank()) add("reason=${record.reason}")
        if (record.label.isNotBlank()) add("label=${record.label}")
        record.source?.let { add("source=${it.name}") }
        if (record.signal > 0) add("signal=${record.signal}")
        if (record.whenMs > 0L) add("when=${record.whenMs}")
        add("")
    }.joinToString("\n")

    fun parseRecord(text: String): Record {
        val failed = mutableSetOf<String>()
        var reason = ""
        var label = ""
        var source: Source? = null
        var signal = 0
        var whenMs = 0L
        for (line in text.lineSequence()) {
            val i = line.indexOf('=')
            if (i <= 0) continue
            val value = line.substring(i + 1)
            when (line.substring(0, i).trim()) {
                "failed" -> if (value.isNotBlank()) failed += value
                "reason" -> reason = value
                "label" -> label = value
                "source" -> source = runCatching { Source.valueOf(value.trim()) }.getOrNull()
                "signal" -> signal = value.trim().toIntOrNull() ?: 0
                "when" -> whenMs = value.trim().toLongOrNull() ?: 0L
            }
        }
        return Record(failed, reason, label, source, signal, whenMs)
    }

    private fun rows(text: String): Map<String, String> = buildMap {
        for (line in text.lineSequence()) {
            val i = line.indexOf('=')
            if (i > 0) put(line.substring(0, i).trim(), line.substring(i + 1))
        }
    }
}
