package com.nx.android.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.input.InputManager
import android.view.InputDevice
import com.nx.android.domain.GamepadSources

/**
 * Los mandos conectados y el giroscopio del teléfono (Fase 9 de
 * "Fases 1 a 10"): lo que la sección de controles enseña. Solo lee: ni
 * conecta mandos ni cambia ajustes. Conectar o desconectar un mando no
 * toca el perfil guardado del juego (el perfil vive en las preferencias,
 * por Title ID); la sección vuelve a leer la lista cuando un mando se
 * conecta o se desconecta.
 *
 * La clasificación es pura ([GamepadSources.isGamepadSources]): un
 * dispositivo es mando cuando su fuente trae botones de mando o palanca
 * de mando. Un teclado no es un mando.
 */
object GamepadProbe {

    /** Un mando conectado: su id del sistema y el nombre que trae. */
    data class GamepadInfo(val id: Int, val name: String)

    /** Los mandos conectados ahora mismo (por id, sin duplicados). */
    fun connected(context: Context): List<GamepadInfo> {
        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
            ?: return emptyList()
        return inputManager.inputDeviceIds.asIterable().mapNotNull { id ->
            val device = inputManager.getInputDevice(id) ?: return@mapNotNull null
            if (!GamepadSources.isGamepadSources(device.sources)) return@mapNotNull null
            GamepadInfo(id, device.name)
        }
    }

    /** El teléfono tiene giroscopio (el interruptor de giro solo vale entonces). */
    fun hasGyroscope(context: Context): Boolean {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return false
        return sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
    }

    /** El servicio de mandos, para escuchar conexiones y desconexiones. */
    fun inputManager(context: Context): InputManager? =
        context.getSystemService(Context.INPUT_SERVICE) as? InputManager

    /** El id de un dispositivo es mando (para el listener de la pantalla). */
    fun isGamepadDevice(device: InputDevice?): Boolean =
        device != null && GamepadSources.isGamepadSources(device.sources)
}
