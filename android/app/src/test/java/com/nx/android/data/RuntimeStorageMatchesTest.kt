package com.nx.android.data

import android.test.mock.MockContext
import com.nx.android.core.storage.AppPaths
import com.nx.android.domain.Ported
import com.nx.android.domain.RuntimeBuildMarker
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La huella del runtime sí se compara (L4): un marcador de otro porteo no vale.
 *
 * Sigue el estilo de los tests existentes (sin Robolectric ni Mockito): el `Context`
 * falso es un `MockContext` con solo `getFilesDir` sobreescrito, que es lo único
 * que `AppPaths` lee.
 */
class RuntimeStorageMatchesTest {

    private class FakeContext(private val dir: File) : MockContext() {
        override fun getFilesDir(): File = dir
    }

    private fun storage(root: File) = RuntimeStorage(AppPaths(FakeContext(root)))

    private fun ported(profileH: String = "", romfsAt: String = "") = Ported(
        pack = File("pack"),
        host = File("pack/host/libdmhost.so"),
        titleId = "0100000000000000",
        profileH = profileH,
        romfsAt = romfsAt,
    )

    @Test
    fun `sin marcador no hay runtime que valga`() {
        val root = Files.createTempDirectory("nx2a-runtime-storage").toFile()
        assertFalse(storage(root).matches(ported("abc"), null))
    }

    @Test
    fun `el marcador del mismo porteo vale`() {
        val root = Files.createTempDirectory("nx2a-runtime-storage").toFile()
        assertTrue(storage(root).matches(
            ported("abc", "/sdcard/romfs"),
            RuntimeBuildMarker("abc", "/sdcard/romfs"),
        ))
    }

    @Test
    fun `un marcador de otro perfil no vale`() {
        val root = Files.createTempDirectory("nx2a-runtime-storage").toFile()
        assertFalse(storage(root).matches(
            ported("abc"),
            RuntimeBuildMarker("otro-perfil"),
        ))
    }

    @Test
    fun `un marcador de otra romfs no vale`() {
        val root = Files.createTempDirectory("nx2a-runtime-storage").toFile()
        assertFalse(storage(root).matches(
            ported("abc", "/sdcard/romfs"),
            RuntimeBuildMarker("abc", "/sdcard/otra-romfs"),
        ))
    }

    @Test
    fun `un campo vacío es comodín, no un rechazo`() {
        val root = Files.createTempDirectory("nx2a-runtime-storage").toFile()
        val storage = storage(root)
        // Los marcadores de la promoción antigua no traen romfs.
        assertTrue(storage.matches(ported("abc", "/sdcard/romfs"), RuntimeBuildMarker("abc", "")))
        // Un paquete sin profile_h no tiene con qué comparar.
        assertTrue(storage.matches(ported("", "/sdcard/romfs"), RuntimeBuildMarker("abc", "/sdcard/romfs")))
    }
}
