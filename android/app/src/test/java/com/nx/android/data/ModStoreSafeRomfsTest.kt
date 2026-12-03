package com.nx.android.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `safeRomfs` nunca lanza y solo acepta un romfs de verdad dentro del mod (M10):
 * lo que no se puede verificar es «ausente», no un fallo del arranque.
 */
class ModStoreSafeRomfsTest {

    @Test
    fun `un romfs válido dentro del mod vale`() {
        val root = Files.createTempDirectory("nx2a-mod").toFile().canonicalFile
        val mod = File(root, "mod").apply { mkdirs() }
        val romfs = File(mod, "romfs").apply { mkdirs() }
        assertEquals(romfs, ModStore.safeRomfs(mod, "romfs"))
    }

    @Test
    fun `una ruta que se escapa del mod no vale`() {
        val root = Files.createTempDirectory("nx2a-mod").toFile().canonicalFile
        val mod = File(root, "mod").apply { mkdirs() }
        File(root, "romfs").apply { mkdirs() }
        assertNull(ModStore.safeRomfs(mod, "../romfs"))
    }

    @Test
    fun `un romfs que no existe no vale y no lanza`() {
        val root = Files.createTempDirectory("nx2a-mod").toFile().canonicalFile
        val mod = File(root, "mod").apply { mkdirs() }
        assertNull(ModStore.safeRomfs(mod, "romfs"))
        assertNull(ModStore.safeRomfs(mod, ""))
    }
}
