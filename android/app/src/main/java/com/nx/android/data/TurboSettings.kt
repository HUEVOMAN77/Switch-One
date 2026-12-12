package com.nx.android.data

import com.nx.android.domain.TurboMode
import java.io.File

/**
 * Escribe el Modo Turbo en el env.txt del paquete antes de arrancar el host
 * (Sistema Dual Fase 3), como el contador de FPS escribe settings.txt: la app
 * manda al arrancar y el host lee la fila `DM_TURBO` al iniciar
 * (`perf_android.c`). Solo se toca esa fila; el resto del env.txt —las filas
 * del perfil, el driver, los comentarios— queda como estaba, y la fila nueva
 * va al final para ganar sobre cualquier fila anterior del mismo nombre en la
 * lectura secuencial del host. Así el OFF se respeta también en paquetes cuyo
 * perfil pide turbo de GPU o pin de núcleos: la decisión de apagarlas es del
 * host (`dm_perf_policy.h`), no de esta escritura.
 */
object TurboSettings {

    fun apply(pack: File, enabled: Boolean) {
        val env = File(pack, "env.txt")
        val lines = try {
            env.readText(Charsets.UTF_8).split('\n')
                .map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
        val rest = lines.filter { !it.startsWith("DM_TURBO=") }
        val text = (rest + TurboMode.envRow(enabled) + "").joinToString("\n")
        val tmp = File(pack, "env.txt.new")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(env)) {
            env.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
