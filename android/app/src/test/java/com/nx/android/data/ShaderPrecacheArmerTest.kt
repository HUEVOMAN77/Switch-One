package com.nx.android.data

import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.ShaderMode
import com.nx.android.domain.library.GameTechnicalProfileRepository
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Las pruebas del armado tras el porteo (ítem 2 de rendimiento): solo un
 * juego nuevo sin perfil se arma, nunca una elección del jugador, y nunca
 * se rompe nada cuando el paquete no está. Corre en la JVM con paquetes
 * temporales (el manifiesto es el que lee la biblioteca).
 */
class ShaderPrecacheArmerTest {

    private val titleId = "010038E016264000"
    private lateinit var root: File

    /** El repositorio falso: en memoria, con el recomendado de Compatibilidad cuando no hay nada. */
    private class FakeProfiles(
        var recommendedOverride: GameTechnicalProfile? = null,
    ) : GameTechnicalProfileRepository {
        val saved = HashMap<String, GameTechnicalProfile>()

        override fun has(titleId: String): Boolean = saved.containsKey(titleId)

        override fun profileFor(titleId: String, gameVersion: String): GameTechnicalProfile =
            saved[titleId] ?: recommendedOverride
                ?: GameTechnicalProfile.recommended(titleId, gameVersion)

        override fun save(profile: GameTechnicalProfile) {
            saved[profile.titleId] = profile
        }

        override fun restoreRecommended(titleId: String, gameVersion: String): GameTechnicalProfile =
            GameTechnicalProfile.recommended(titleId, gameVersion)

        override fun restoreLastWorking(titleId: String): GameTechnicalProfile? = null

        override fun markWorking(titleId: String) = Unit

        override fun saveQuality(titleId: String) = Unit

        override fun saveExperimental(titleId: String) = Unit

        override fun restoreQuality(titleId: String): GameTechnicalProfile? = null

        override fun restoreExperimental(titleId: String): GameTechnicalProfile? = null

        override fun discardQuality(titleId: String) = Unit

        override fun discardExperimental(titleId: String) = Unit
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("shader-precache-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** Un paquete temporal con su manifiesto (lo que lee la biblioteca). */
    private fun pack(titleId: String = this.titleId): File {
        val dir = File(root, "pack-$titleId").apply { mkdirs() }
        File(dir, "nx2a-data.json").writeText(
            """{"title_id": "$titleId", "display": "1.0.2"}""",
            Charsets.UTF_8,
        )
        return dir
    }

    /** Un porteo nuevo y bien terminado se arma: PRELOAD guardado y aplicado al paquete. */
    @Test
    fun freshPortIsArmed() {
        val profiles = FakeProfiles()
        val armer = ShaderPrecacheArmer(profiles)
        val dir = pack()

        val result = armer.arm(dir.absolutePath, done = true)

        assertEquals(
            ShaderPrecacheArmer.ArmResult.Armed(titleId, ShaderMode.PRELOAD, true),
            result,
        )
        assertEquals(ShaderMode.PRELOAD, profiles.saved[titleId]?.shaderMode)
        val env = File(dir, "env.txt").readText(Charsets.UTF_8)
        assertTrue(env.contains("DM_VK_COMPUTE_WARM_MAX=256"))
    }

    /** Un porteo que falló no arma nada. */
    @Test
    fun failedPortIsSkipped() {
        val profiles = FakeProfiles()
        val armer = ShaderPrecacheArmer(profiles)

        val result = armer.arm(pack().absolutePath, done = false)

        assertEquals(ShaderPrecacheArmer.ArmResult.Skipped(null, "not-done"), result)
        assertTrue(profiles.saved.isEmpty())
    }

    /** Con el interruptor global apagado no se arma nada. */
    @Test
    fun disabledIsSkipped() {
        val profiles = FakeProfiles()
        val armer = ShaderPrecacheArmer(profiles)

        val result = armer.arm(pack().absolutePath, done = true, enabled = false)

        assertEquals(ShaderPrecacheArmer.ArmResult.Skipped(null, "disabled"), result)
        assertTrue(profiles.saved.isEmpty())
    }

    /** Sin paquete con manifiesto no hay juego que armar. */
    @Test
    fun withoutPackIsSkipped() {
        val profiles = FakeProfiles()
        val armer = ShaderPrecacheArmer(profiles)

        val result = armer.arm("", done = true)

        assertEquals(ShaderPrecacheArmer.ArmResult.Skipped(null, "no-pack"), result)
        assertTrue(profiles.saved.isEmpty())
    }

    /** Un juego que ya tiene perfil guardado nunca se toca. */
    @Test
    fun configuredGameIsSkipped() {
        val profiles = FakeProfiles()
        val before = GameTechnicalProfile.recommended(titleId, "1.0.2")
        profiles.save(before)
        val armer = ShaderPrecacheArmer(profiles)

        val result = armer.arm(pack().absolutePath, done = true)

        assertEquals(ShaderPrecacheArmer.ArmResult.Skipped(titleId, "already-configured"), result)
        assertEquals(before, profiles.saved[titleId])
    }

    /** En un teléfono fuerte el recomendado ya calienta: no hay nada que cambiar. */
    @Test
    fun alreadyWarmingIsSkipped() {
        val recommended = GameTechnicalProfile.recommended(titleId, "1.0.2")
            .withPreset(GameProfilePreset.QUALITY)
        val profiles = FakeProfiles(recommendedOverride = recommended)
        val armer = ShaderPrecacheArmer(profiles)

        val result = armer.arm(pack().absolutePath, done = true)

        assertEquals(ShaderPrecacheArmer.ArmResult.Skipped(titleId, "already-warming"), result)
        assertTrue(profiles.saved.isEmpty())
    }

    /** Los registros del host en el paquete cuentan como datos de precalentamiento. */
    @Test
    fun warmupDataPresent() {
        val dir = pack()
        assertFalse(ShaderPrecacheFiles.hasWarmupData(dir))
        File(dir, ShaderPrecacheFiles.PIPELINES_FILE).writeBytes(ByteArray(16))
        assertTrue(ShaderPrecacheFiles.hasWarmupData(dir))
    }

    /** Un archivo vacío no es un dato: es un resto, no un precalentamiento. */
    @Test
    fun emptyWarmupFileDoesNotCount() {
        val dir = pack()
        File(dir, ShaderPrecacheFiles.COMPUTE_PIPES_FILE).writeBytes(ByteArray(0))
        assertFalse(ShaderPrecacheFiles.hasWarmupData(dir))
    }

    /** Sin paquete no hay datos. */
    @Test
    fun noPackHasNoWarmupData() {
        assertFalse(ShaderPrecacheFiles.hasWarmupData(null))
        assertFalse(ShaderPrecacheFiles.hasWarmupData(File(root, "missing")))
    }
}
