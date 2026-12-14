package com.nx.android.domain

/**
 * Logros de KYVREN: catálogo honesto de hechos que la app sí puede observar.
 *
 * KYVREN no lee la memoria del juego, así que no puede saber si Edward pasó
 * un nivel dentro de Wonder u Ori; inventar esa detección sería mentir. Lo
 * que sí observa de verdad: juegos agregados y preparados, lanzamientos,
 * sesiones por juego, favoritos, fondo y foto de perfil. Detectar hitos
 * dentro de un juego exigiría una tabla por título (direcciones o eventos
 * del guardado) verificada juego por juego; la base queda lista porque cada
 * logro tiene id estable y el registro guarda fecha por id.
 */
object KyvrenAchievements {

    data class Def(val id: String, val title: String, val description: String)

    /** Hechos observables en el momento de evaluar. */
    data class Facts(
        val games: Int,
        val prepared: Int,
        val universal: Int,
        val launches: Int,
        val favorites: Int,
        val customBackground: Boolean,
        val profilePhoto: Boolean,
        /** Sesiones por title ID (mayúsculas), contadas al tocar Jugar. */
        val sessionsByTitle: Map<String, Int>,
        /** Nombre visible por title ID, para los logros por juego. */
        val namesByTitle: Map<String, String>,
    )

    private data class Rule(val def: Def, val met: (Facts) -> Boolean)

    private val globalRules = listOf(
        Rule(Def("primer-juego", "Primer juego", "Agregá tu primer juego a KYVREN")) { it.games >= 1 },
        Rule(Def("sin-perfil", "Sin perfil", "Prepará un juego con la capa universal")) { it.universal >= 1 },
        Rule(Def("a-jugar", "A jugar", "Lanzá un juego desde KYVREN")) { it.launches >= 1 },
        Rule(Def("biblioteca-en-marcha", "Biblioteca en marcha", "Tené 5 juegos en tu biblioteca")) { it.games >= 5 },
        Rule(Def("favorito", "Favorito", "Marcá un juego como favorito")) { it.favorites >= 1 },
        Rule(Def("tu-fondo", "Tu fondo", "Poné tu propia imagen de fondo")) { it.customBackground },
        Rule(Def("tu-foto", "Tu foto", "Poné tu foto de perfil")) { it.profilePhoto },
        Rule(Def("cinco-partidas", "Cinco partidas", "Lanzá juegos 5 veces")) { it.launches >= 5 },
        Rule(Def("veinticinco-partidas", "Veinticinco partidas", "Lanzá juegos 25 veces")) { it.launches >= 25 },
        Rule(Def("coleccion-lista", "Colección lista", "Tené 5 juegos preparados y listos")) { it.prepared >= 5 },
        Rule(
            Def("explorador", "Explorador", "Jugá 3 juegos distintos")
        ) { facts -> facts.sessionsByTitle.count { it.value >= 1 } >= 3 },
    )

    /** Logros por juego: primera sesión y constancia, por title ID. */
    private fun perGameRules(facts: Facts): List<Rule> =
        facts.sessionsByTitle.keys.sorted().flatMap { titleId ->
            val name = facts.namesByTitle[titleId]?.takeIf { it.isNotBlank() } ?: titleId
            listOf(
                Rule(
                    Def(
                        "juego-$titleId-primera",
                        "Primera vez en $name",
                        "Abrí $name por primera vez en KYVREN",
                    )
                ) { (it.sessionsByTitle[titleId] ?: 0) >= 1 },
                Rule(
                    Def(
                        "juego-$titleId-constancia",
                        "Constancia en $name",
                        "Jugá $name en 5 sesiones",
                    )
                ) { (it.sessionsByTitle[titleId] ?: 0) >= 5 },
            )
        }

    /** Todo el catálogo aplicable a estos hechos, globales primero. */
    fun catalog(facts: Facts): List<Def> =
        (globalRules + perGameRules(facts)).map { it.def }

    /** Ids cuyo hecho ya se cumplió. */
    fun satisfied(facts: Facts): Set<String> =
        (globalRules + perGameRules(facts)).filter { it.met(facts) }.map { it.def.id }.toSet()

    /**
     * Logros recién desbloqueados: cumplidos ahora y sin registro previo.
     * La primera evaluación de una instalación que ya tenía hechos se
     * siembra en silencio desde la capa de guardado, para no avisar de
     * golpe logros viejos como si fueran nuevos.
     */
    fun newlyUnlocked(facts: Facts, alreadyRecorded: Set<String>): List<Def> {
        val met = satisfied(facts)
        return catalog(facts).filter { it.id in met && it.id !in alreadyRecorded }
    }
}
