package com.nx.android.data

import com.nx.android.domain.ProfileIndex
import com.nx.android.domain.ProfileIndexFile
import com.nx.android.domain.ProfileIndexJson
import com.nx.android.domain.ProfileSource
import com.nx.android.domain.ProfileSourceKind
import com.nx.android.domain.ProfileUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El cliente de red de las actualizaciones de perfiles (Fase 7b):
 * el índice y sus archivos se descargan y se verifican; lo que no
 * verifica no se devuelve. Sin red de verdad: el transporte es un
 * lambda que contesta lo que cada prueba le pide.
 */
class ProfileUpdateHttpClientTest {

    private val rules = "[{\"id\":\"one\"}]"
    private val switchOne = ProfileSource(
        "Switch One",
        "https://github.com/HUEVOMAN77/Switch-One",
        ProfileSourceKind.SWITCH_ONE,
    )

    private fun indexFor(version: Int, files: Map<String, String>): ProfileIndex {
        val entries = files.map { (name, text) ->
            val bytes = text.toByteArray(Charsets.UTF_8)
            ProfileIndexFile(name, ProfileUpdate.sha256Hex(bytes), bytes.size.toLong())
        }
        return ProfileIndex(
            version = version,
            publishedAt = 1_700_000_000_000L,
            files = entries,
            indexSha256 = ProfileUpdate.indexHash(version, 1_700_000_000_000L, entries),
        )
    }

    /** Un cliente que sirve un índice y sus archivos desde un mapa. */
    private fun serving(index: ProfileIndex, files: Map<String, String>): ProfileUpdateHttpClient =
        ProfileUpdateHttpClient(httpGet = { url, _ ->
            if (url.endsWith(ProfileUpdateHttpClient.PROFILE_INDEX_FILE)) {
                HttpAnswer(200, ProfileIndexJson.encode(index))
            } else {
                val name = url.substringAfterLast('/')
                val text = files[name]
                if (text == null) HttpAnswer(404, null) else HttpAnswer(200, text)
            }
        })

    @Test
    fun `a verified index and its files come back`() {
        val index = indexFor(2, mapOf("device_recommendation_rules.json" to rules))
        val fetch = serving(index, mapOf("device_recommendation_rules.json" to rules))
            .fetchLatest(listOf(switchOne))
        assertTrue(fetch.reached)
        assertFalse(fetch.indexBroken)
        assertEquals(2, fetch.index?.version)
        assertEquals(ProfileIndexJson.encode(index), fetch.indexJson)
        assertEquals(mapOf("device_recommendation_rules.json" to rules), fetch.files)
    }

    @Test
    fun `a source without the index answers reached but nothing published`() {
        val fetch = ProfileUpdateHttpClient(httpGet = { _, _ -> HttpAnswer(404, null) })
            .fetchLatest(listOf(switchOne))
        assertTrue(fetch.reached)
        assertFalse(fetch.indexBroken)
        assertNull(fetch.index)
        assertTrue(fetch.files.isEmpty())
    }

    @Test
    fun `a source that never answers is not reached`() {
        val fetch = ProfileUpdateHttpClient(httpGet = { _, _ -> HttpAnswer(0, null) })
            .fetchLatest(listOf(switchOne))
        assertFalse(fetch.reached)
        assertFalse(fetch.indexBroken)
        assertNull(fetch.index)
    }

    @Test
    fun `an index that does not decode or verify is broken`() {
        val garbage = ProfileUpdateHttpClient(httpGet = { _, _ ->
            HttpAnswer(200, "esto no es un índice")
        }).fetchLatest(listOf(switchOne))
        assertTrue(garbage.reached)
        assertTrue(garbage.indexBroken)
        assertNull(garbage.index)

        val index = indexFor(2, mapOf("device_recommendation_rules.json" to rules))
        val tampered = index.copy(version = 3)
        val mismatched = serving(tampered, mapOf("device_recommendation_rules.json" to rules))
            .fetchLatest(listOf(switchOne))
        assertTrue(mismatched.reached)
        assertTrue(mismatched.indexBroken)
        assertNull(mismatched.index)
    }

    @Test
    fun `a file that does not verify breaks the index`() {
        val index = indexFor(2, mapOf("device_recommendation_rules.json" to rules))
        val fetch = serving(index, mapOf("device_recommendation_rules.json" to "[{\"id\":\"other\"}]"))
            .fetchLatest(listOf(switchOne))
        assertTrue(fetch.reached)
        assertTrue(fetch.indexBroken)
        assertNull(fetch.index)
        assertTrue(fetch.files.isEmpty())
    }

    @Test
    fun `a file that is missing breaks the index`() {
        val index = indexFor(2, mapOf("device_recommendation_rules.json" to rules))
        val fetch = serving(index, emptyMap()).fetchLatest(listOf(switchOne))
        assertTrue(fetch.reached)
        assertTrue(fetch.indexBroken)
        assertNull(fetch.index)
    }

    @Test
    fun `a non https source is skipped`() {
        val plain = ProfileSource("Custom", "http://example.com/repo", ProfileSourceKind.CUSTOM)
        val fetch = ProfileUpdateHttpClient(httpGet = { _, _ ->
            HttpAnswer(200, ProfileIndexJson.encode(indexFor(1, emptyMap())))
        }).fetchLatest(listOf(plain))
        assertFalse(fetch.reached)
        assertFalse(fetch.indexBroken)
        assertNull(fetch.index)
    }

    @Test
    fun `the first source with a verified index wins`() {
        val first = indexFor(2, mapOf("device_recommendation_rules.json" to rules))
        val second = indexFor(3, mapOf("device_recommendation_rules.json" to rules))
        var secondAsked = false
        val client = ProfileUpdateHttpClient(httpGet = { url, _ ->
            when {
                url.endsWith(ProfileUpdateHttpClient.PROFILE_INDEX_FILE) && url.contains("first") ->
                    HttpAnswer(200, ProfileIndexJson.encode(first))
                url.endsWith(ProfileUpdateHttpClient.PROFILE_INDEX_FILE) -> {
                    secondAsked = true
                    HttpAnswer(200, ProfileIndexJson.encode(second))
                }
                else -> HttpAnswer(200, rules)
            }
        })
        val sources = listOf(
            ProfileSource("First", "https://first.example.com", ProfileSourceKind.CUSTOM),
            ProfileSource("Second", "https://second.example.com", ProfileSourceKind.CUSTOM),
        )
        val fetch = client.fetchLatest(sources)
        assertEquals(2, fetch.index?.version)
        assertFalse(secondAsked)
    }
}
