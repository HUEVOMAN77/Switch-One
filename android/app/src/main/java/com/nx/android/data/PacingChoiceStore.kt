package com.nx.android.data

import com.nx.android.domain.PacingChoice

/**
 * La elección de frame pacing y escalado de UN juego (Ítem 4 de
 * rendimiento), guardada por Title ID en los prefs de la app.
 *
 * La clave (`lib.pacing`) vive aquí, no en [PrefsStore]: el patrón es el de
 * los demás mapas por juego (`lib.gameprofiles`, `lib.shadercaches`), pero
 * añadir una constante tocaría `PrefsStore.kt` y este ítem no necesita
 * tocarlo: los genéricos [PrefsStore.json] / [PrefsStore.putJson] alcanzan.
 * Un valor guardado que no se entiende (o un juego sin elección) es
 * [PacingChoice.AUTO]: manda el perfil del juego y su menú.
 */
class PacingChoiceStore(
    private val prefs: PrefsStore,
    private val titleId: String,
) {
    companion object {
        /** Title ID → elección codificada (`PacingChoice.encode`). */
        const val KEY = "lib.pacing"
    }

    /** La elección de este juego, o [PacingChoice.AUTO] si no hay nada guardado. */
    fun load(): PacingChoice {
        if (titleId.isBlank()) return PacingChoice.AUTO
        val raw = prefs.json(KEY).optString(titleId, "")
        return PacingChoice.decode(raw)
    }

    /** Guarda la elección de este juego (los demás juegos no se tocan). */
    fun save(choice: PacingChoice) {
        if (titleId.isBlank()) return
        val all = prefs.json(KEY)
        all.put(titleId, choice.sanitized().encode())
        prefs.putJson(KEY, all)
    }

    /** Quita la elección de este juego (vuelve a [PacingChoice.AUTO]). */
    fun clear() {
        if (titleId.isBlank()) return
        val all = prefs.json(KEY)
        all.remove(titleId)
        prefs.putJson(KEY, all)
    }
}
