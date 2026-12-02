package com.nx.android.data

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * La memoria de este teléfono ahora mismo (Fase 2 de "Fases 1 a 10"):
 * la RAM libre y total, si Android lo marca con poca memoria, y el
 * espacio libre donde guarda la app. También el tamaño del temporal sin
 * terminar de un paquete.
 *
 * Solo lee, nunca toca nada: no termina procesos, no libera memoria de
 * otras apps (eso lo decide Android) y no borra ningún archivo. Cada
 * lectura va con red, como en [DeviceCapsReader]: lo que no se puede leer
 * queda en su neutro (0 / false = "no se sabe") y el consejo
 * ([com.nx.android.domain.MemoryCheck]) no decide nada con un dato
 * desconocido.
 *
 * Lo que NO se lee aquí (y por qué): cuánta RAM usa cada app ni qué
 * procesos están corriendo. Saberlo pediría recorrer los procesos del
 * sistema, y la fase lo prohíbe: la app nunca termina procesos de otras
 * apps. La RAM libre (`availMem`) ya dice si queda sitio para jugar sin
 * mirar quién lo ocupa.
 *
 * El espacio libre es el del almacenamiento privado de la app
 * (`filesDir`), que es donde van el trabajo del port y el paquete cuando
 * el destino es interno. Si el jugador porta a una tarjeta SD, el espacio
 * de la tarjeta no se mira (igual que el chequeo de compatibilidad).
 *
 * No se prueba en la JVM (necesita un `Context`, como
 * [DeviceCapsReader]): la decisión que se toma con lo leído sí se prueba
 * ([com.nx.android.domain.MemoryCheck]).
 */
object MemoryReader {

    /**
     * La RAM y el espacio libre ahora mismo. Sin `ActivityManager`, todo
     * en cero: "no se sabe".
     */
    fun read(context: Context): LiveMemory {
        val mem = ActivityManager.MemoryInfo()
        runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.getMemoryInfo(mem)
        }
        val free = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
        return LiveMemory(
            availRamBytes = mem.availMem,
            totalRamBytes = mem.totalMem,
            lowMemory = mem.lowMemory,
            freeSpaceBytes = free,
        )
    }

    /**
     * El tamaño del temporal sin terminar de un paquete (el `.tmp` que
     * deja un guardado interrumpido de la caché de sombreadores, Fase 1).
     * Sin paquete o sin temporal, 0. Es el único temporal que el host
     * escribe: la limpieza de la caché lo borra junto con ella.
     */
    fun tempBytes(pack: File?): Long {
        if (pack == null) return 0L
        return runCatching {
            val tmp = File(
                pack,
                BootFailureAnalyzer.PIPELINE_CACHE_FILE +
                    BootFailureAnalyzer.PIPELINE_CACHE_TMP_SUFFIX,
            )
            if (tmp.isFile) tmp.length() else 0L
        }.getOrDefault(0L)
    }

    /** La lectura en vivo: RAM libre y total, poca memoria, espacio libre. */
    data class LiveMemory(
        val availRamBytes: Long = 0L,
        val totalRamBytes: Long = 0L,
        val lowMemory: Boolean = false,
        val freeSpaceBytes: Long = 0L,
    )
}
