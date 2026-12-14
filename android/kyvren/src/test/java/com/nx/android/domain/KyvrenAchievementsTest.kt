package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KyvrenAchievementsTest {

    private fun facts(
        games: Int = 0,
        launches: Int = 0,
        profilePhoto: Boolean = false,
        sessions: Map<String, Int> = emptyMap(),
    ) = KyvrenAchievements.Facts(
        games = games,
        prepared = 0,
        universal = 0,
        launches = launches,
        favorites = 0,
        customBackground = false,
        profilePhoto = profilePhoto,
        sessionsByTitle = sessions,
        namesByTitle = mapOf("010015100B514000" to "Super Mario Bros. Wonder"),
    )

    @Test
    fun `sin hechos no hay logros cumplidos`() {
        assertTrue(KyvrenAchievements.satisfied(facts()).isEmpty())
    }

    @Test
    fun `foto de perfil desbloquea su logro una sola vez`() {
        val f = facts(profilePhoto = true)
        val fresh = KyvrenAchievements.newlyUnlocked(f, emptySet())
        assertEquals(listOf("tu-foto"), fresh.map { it.id })
        assertTrue(KyvrenAchievements.newlyUnlocked(f, setOf("tu-foto")).isEmpty())
    }

    @Test
    fun `logros por juego usan sesiones y nombre visible`() {
        val f = facts(sessions = mapOf("010015100B514000" to 5))
        val ids = KyvrenAchievements.satisfied(f)
        assertTrue("juego-010015100B514000-primera" in ids)
        assertTrue("juego-010015100B514000-constancia" in ids)
        val titles = KyvrenAchievements.catalog(f).map { it.title }
        assertTrue(titles.any { it.contains("Super Mario Bros. Wonder") })
    }

    @Test
    fun `ids del catalogo son unicos`() {
        val f = facts(games = 5, launches = 25, sessions = mapOf("010015100B514000" to 5))
        val ids = KyvrenAchievements.catalog(f).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
