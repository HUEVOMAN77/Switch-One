package com.nx.android.domain

import org.json.JSONObject

/**
 * The porter's progress events (`port --progress json`): one JSON object per line. Parsing is free of Android,
 * so the tests can run on the JVM.
 */
data class PortEvent(
    val kind: String,        // say / stage / progress / result
    val message: String,     // say's text
    val stage: Int,          // stage: which of the stages
    val stages: Int,         // stage: how many there are
    val name: String,        // progress: the stage's name
    val step: String,        // progress: what within the stage
    val note: String,        // progress: a line of the stage's own work (the rewriter's progress)
    val frac: Float,         // progress: 0..1, or -1 when absent
    val apk: String,         // result: the APK the port made
    val data: String,        // result: the data pack
    val pkg: String,         // result: the game's package name
    val etaSeconds: Double = -1.0,  // progress: segundos que quedan a la tasa medida, -1 si el porter no lo sabe
)

object PortEvents {

    /** The line as an event; null for plain log text (not a JSON object) */
    fun parse(line: String): PortEvent? {
        val t = line.trim()
        if (!t.startsWith("{")) return null
        return try {
            val o = JSONObject(t)
            PortEvent(
                kind = o.optString("ev"),
                message = o.optString("msg"),
                stage = o.optInt("k", 0),
                stages = o.optInt("n", 0),
                name = o.optString("name"),
                step = o.optString("step"),
                note = o.optString("note"),
                frac = if (o.has("frac")) o.optDouble("frac", -1.0).toFloat() else -1f,
                // El ETA que el porter ya calculaba a la tasa del último minuto
                // y la app tiraba: progreso honesto, sin inventar tiempos.
                etaSeconds = if (o.has("eta") && !o.isNull("eta")) o.optDouble("eta", -1.0) else -1.0,
                apk = o.optString("apk"),
                data = o.optString("data"),
                pkg = o.optString("package"),
            )
        } catch (e: Exception) {
            null
        }
    }
}
