package com.nx.android.data

import com.nx.android.agent.AgentPresets
import com.nx.android.agent.runtime.AgentModelProbe
import com.nx.android.agent.runtime.AgentModelStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * La llamada directa al asistente OpenAI-compatible para la propuesta de
 * la Fase 5, con el perfil que Edward ya configura en la app
 * ([AgentModelStore]: endpoint, modelo y clave, la clave escrita por él
 * en el teléfono y guardada cifrada; aquí solo vive en memoria el tiempo
 * de la llamada y nunca se registra).
 *
 * Es la misma forma de llamada que el probador de endpoints ya usa
 * (`AgentModelProbe.chatUrl`, POST /chat/completions con Bearer), sin
 * pasar por el motor del cajón: la propuesta es una pregunta y una
 * respuesta JSON, no una conversación con herramientas. Los proveedores
 * que el motor conoce por dentro (sin endpoint en el código) no se
 * pueden llamar así: la tarjeta lo dice y pide un endpoint propio en
 * Configuración, en vez de adivinar una dirección.
 */
@Singleton
class AssistantFixClient @Inject constructor(
    private val models: AgentModelStore,
) {

    /** Lo que falta para poder preguntar, en español, o null si está listo. */
    fun missing(): String? {
        val profile = models.active()
            ?: return "El asistente no está configurado: en Configuración de KYVREN " +
                "poné el endpoint, el modelo y tu clave. La clave queda en tu teléfono."
        if (endpointOf(profile.providerId, profile.baseUrl).isBlank()) {
            return "Tu proveedor del asistente no trae endpoint en la app (lo conoce el " +
                "motor del cajón): para la propuesta directa poné un endpoint propio " +
                "compatible con OpenAI en Configuración."
        }
        if (modelOf(profile.providerId, profile.modelName).isBlank()) {
            return "Falta el nombre del modelo del asistente en Configuración."
        }
        if (profile.apiKey.isBlank()) {
            return "Falta tu clave del asistente en Configuración: la escribís vos en " +
                "la app y queda en tu teléfono."
        }
        return null
    }

    val configured: Boolean get() = missing() == null

    /**
     * Pregunta y devuelve el texto de la respuesta, o el motivo del fallo
     * en español. Bloqueante: se llama fuera del hilo principal. El cuerpo
     * que sale es el prompt ya saneado por el dominio (summary, stubs y
     * recorte de registro sin rutas ni claves).
     */
    fun ask(system: String, user: String): Result<String> {
        missing()?.let { return Result.failure(IllegalStateException(it)) }
        val profile = models.active()
            ?: return Result.failure(IllegalStateException("Falta configurar el asistente en Configuración."))
        val endpoint = endpointOf(profile.providerId, profile.baseUrl)
        if (!endpoint.startsWith("https://") &&
            !endpoint.startsWith("http://127.0.0.1") &&
            !endpoint.startsWith("http://localhost")
        ) {
            return Result.failure(
                IllegalStateException(
                    "El endpoint del asistente tiene que ser https: tu clave no viaja en claro."
                )
            )
        }
        val body = JSONObject()
            .put("model", modelOf(profile.providerId, profile.modelName))
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user)),
            )
            .put("stream", false)
            .toString()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(AgentModelProbe.chatUrl(endpoint)).openConnection() as HttpURLConnection)
                .apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${profile.apiKey}")
                    doOutput = true
                }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }
                .orEmpty()
            if (code !in 200..299) {
                Result.failure(
                    IllegalStateException(
                        when (code) {
                            401, 403 -> "El asistente rechazó tu clave (HTTP $code): " +
                                "revisala en Configuración."
                            404 -> "El endpoint no tiene /chat/completions (HTTP 404): " +
                                "revisá la dirección en Configuración."
                            in 500..599 -> "El servicio del asistente falló (HTTP $code): " +
                                "probá de nuevo en un rato."
                            else -> "El asistente respondió HTTP $code y no se pudo usar."
                        }
                    )
                )
            } else {
                val content = JSONObject(text)
                    .optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")
                    .orEmpty()
                if (content.isBlank()) {
                    Result.failure(
                        IllegalStateException("El asistente respondió sin texto usable.")
                    )
                } else {
                    Result.success(content)
                }
            }
        } catch (e: IOException) {
            Result.failure(
                IllegalStateException(
                    "No se pudo hablar con el asistente (red): ${e.message.orEmpty()}. " +
                        "La tarjeta sigue con las reglas conocidas y tu excepción manual."
                )
            )
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("La respuesta del asistente no se pudo leer: ${e.message}")
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun endpointOf(providerId: String, baseUrl: String): String =
        baseUrl.trim().ifBlank { AgentPresets.byId(providerId).baseUrl }

    private fun modelOf(providerId: String, modelName: String): String =
        modelName.trim().ifBlank { AgentPresets.byId(providerId).defaultModel }
}
