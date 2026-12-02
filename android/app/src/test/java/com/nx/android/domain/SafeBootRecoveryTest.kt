package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Las pruebas del plan de recuperación (Fase 3): qué cambia tras un fallo,
 * cuándo no se toca nada, y el límite de reintentos automáticos.
 */
class SafeBootRecoveryTest {

    private val titleId = "0100000000000000"

    private fun qualityProfile() = GameTechnicalProfile(
        titleId = titleId,
        preset = GameProfilePreset.QUALITY,
        resolutionScale = ResolutionScale.OFF,
        fpsLimit = 0,
        presentationMode = PresentationMode.FILL,
        shaderMode = ShaderMode.PRELOAD,
        shaderCache = true,
        vulkan11Fallback = false,
        advancedFeatures = true,
        touchProfile = GameTechnicalProfile.TOUCH_ERGO,
    )

    private fun safeProfile() = GameTechnicalProfile(
        titleId = titleId,
        preset = GameProfilePreset.COMPATIBILITY,
        resolutionScale = ResolutionScale.LOW,
        fpsLimit = 30,
        presentationMode = PresentationMode.FIT,
        shaderMode = ShaderMode.ON_DEMAND,
        shaderCache = true,
        vulkan11Fallback = true,
        advancedFeatures = false,
        touchProfile = GameTechnicalProfile.TOUCH_AUTO,
    )

    @Test
    fun `safe profile is the compatibility preset`() {
        val safe = SafeBootRecovery.safeProfile(qualityProfile())
        assertEquals(GameProfilePreset.COMPATIBILITY, safe.preset)
        assertEquals(ResolutionScale.LOW, safe.resolutionScale)
        assertEquals(30, safe.fpsLimit)
        assertEquals(PresentationMode.FIT, safe.presentationMode)
        assertEquals(ShaderMode.ON_DEMAND, safe.shaderMode)
        assertFalse(safe.advancedFeatures)
        // La identidad y la última funcional se conservan.
        assertEquals(titleId, safe.titleId)
    }

    @Test
    fun `shaders crash recovers everything and clears the cache`() {
        val current = qualityProfile()
        val plan = SafeBootRecovery.plan(
            current = current,
            lastWorking = null,
            stage = BootStage.SHADERS,
            fatalKind = FatalKind.SHADER_COMPILE,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertTrue(plan.applies)
        assertEquals(NoRecoveryReason.NONE, plan.reason)
        assertTrue(plan.clearPipelineCache)
        assertTrue(plan.actions.contains(RecoveryAction.SAFE_PRESET))
        assertTrue(plan.actions.contains(RecoveryAction.LOWERED_RESOLUTION))
        assertTrue(plan.actions.contains(RecoveryAction.FPS_30))
        assertTrue(plan.actions.contains(RecoveryAction.FIT_PRESENTATION))
        assertTrue(plan.actions.contains(RecoveryAction.ON_DEMAND_SHADERS))
        assertTrue(plan.actions.contains(RecoveryAction.DISABLED_ADVANCED))
        assertTrue(plan.actions.contains(RecoveryAction.CLEARED_PIPELINE_CACHE))
        assertEquals(30, plan.profile.fpsLimit)
        assertEquals(ResolutionScale.LOW, plan.profile.resolutionScale)
        assertFalse(plan.profile.advancedFeatures)
        // El perfil táctil del jugador no se toca.
        assertEquals(GameTechnicalProfile.TOUCH_ERGO, plan.profile.touchProfile)
    }

    @Test
    fun `first image crash recovers without clearing the cache`() {
        val plan = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.FIRST_IMAGE,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertTrue(plan.applies)
        assertFalse(plan.clearPipelineCache)
        assertFalse(plan.actions.contains(RecoveryAction.CLEARED_PIPELINE_CACHE))
    }

    @Test
    fun `second attempt clears the cache too`() {
        val plan = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.FIRST_IMAGE,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 1,
            recoveryDeclined = false,
        )
        assertTrue(plan.applies)
        assertTrue(plan.clearPipelineCache)
    }

    @Test
    fun `last working is restored as the base`() {
        val working = safeProfile().copy(
            touchProfile = GameTechnicalProfile.TOUCH_UNI2CELES,
            vulkan11Fallback = false,
        )
        val current = qualityProfile().copy(lastWorking = working)
        val plan = SafeBootRecovery.plan(
            current = current,
            lastWorking = working,
            stage = BootStage.RUNTIME,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertTrue(plan.applies)
        assertTrue(plan.actions.contains(RecoveryAction.RESTORED_LAST_WORKING))
        // Lo que sobrevive de la última funcional: el táctil y el fallback.
        assertEquals(GameTechnicalProfile.TOUCH_UNI2CELES, plan.profile.touchProfile)
        assertFalse(plan.profile.vulkan11Fallback)
        // La última funcional guardada no se pierde en el cambio.
        assertEquals(working.preset, plan.profile.lastWorking?.preset)
    }

    @Test
    fun `last working equal to current is not a restore`() {
        val current = qualityProfile()
        val plan = SafeBootRecovery.plan(
            current = current,
            lastWorking = current.copy(lastWorking = null),
            stage = BootStage.RUNTIME,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertFalse(plan.actions.contains(RecoveryAction.RESTORED_LAST_WORKING))
    }

    @Test
    fun `device failure in runtime does not touch the profile`() {
        val current = qualityProfile()
        val plan = SafeBootRecovery.plan(
            current = current,
            lastWorking = null,
            stage = BootStage.RUNTIME,
            fatalKind = FatalKind.DEVICE,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertFalse(plan.applies)
        assertEquals(NoRecoveryReason.DRIVER, plan.reason)
        assertEquals(current, plan.profile)
        assertFalse(plan.clearPipelineCache)
    }

    @Test
    fun `broken shader bundle does not touch the profile`() {
        val plan = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.SHADERS,
            fatalKind = FatalKind.SHADER_BUNDLE,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertFalse(plan.applies)
        assertEquals(NoRecoveryReason.SHADER_BUNDLE, plan.reason)
    }

    @Test
    fun `two consecutive recoveries is the limit`() {
        val first = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.SHADERS,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 1,
            recoveryDeclined = false,
        )
        assertTrue(first.applies)
        val second = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.SHADERS,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 2,
            recoveryDeclined = false,
        )
        assertFalse(second.applies)
        assertEquals(NoRecoveryReason.LIMIT_REACHED, second.reason)
    }

    @Test
    fun `declined recovery is not applied again on its own`() {
        val plan = SafeBootRecovery.plan(
            current = qualityProfile(),
            lastWorking = null,
            stage = BootStage.SHADERS,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 0,
            recoveryDeclined = true,
        )
        assertFalse(plan.applies)
        assertEquals(NoRecoveryReason.DECLINED, plan.reason)
    }

    @Test
    fun `already safe profile has nothing to change`() {
        val plan = SafeBootRecovery.plan(
            current = safeProfile(),
            lastWorking = null,
            stage = BootStage.RUNTIME,
            fatalKind = FatalKind.GENERIC,
            consecutiveRecoveries = 0,
            recoveryDeclined = false,
        )
        assertFalse(plan.applies)
        assertEquals(NoRecoveryReason.NO_CHANGE, plan.reason)
    }

    @Test
    fun `settings equal ignores identity and dates`() {
        val a = qualityProfile().copy(modifiedAt = 100L)
        val b = qualityProfile().copy(modifiedAt = 200L, gameVersion = "1.2.1")
        assertTrue(SafeBootRecovery.settingsEqual(a, b))
        assertFalse(SafeBootRecovery.settingsEqual(a, b.copy(fpsLimit = 30)))
        assertFalse(SafeBootRecovery.settingsEqual(a, b.copy(touchProfile = "ergo")))
    }
}
