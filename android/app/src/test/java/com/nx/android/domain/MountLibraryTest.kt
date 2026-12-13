package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Modo Montaje, Fase 2: agrupación de la biblioteca de carpeta (base primero,
 * update/DLC adjuntos), estado guardado y reubicación. Puro Kotlin: corre en
 * la JVM, sin dumps reales (la identidad ya la leyó el porter).
 */
class MountLibraryTest {

    private fun file(
        path: String,
        kind: String = "base",
        titleId: String? = "0100000000AAA000",
        appTitleId: String? = "0100000000AAA000",
        name: String? = "Juego Sintético",
        version: String? = "1.0.0",
        icon: String? = "0100000000AAA000.jpg",
        reason: String? = null,
        titles: List<String> = emptyList(),
    ) = MountFile(path, titleId, appTitleId, kind, name, version, icon, reason, titles)

    @Test
    fun `base update and dlc group into one entry, base first`() {
        val dlc = file(
            "/juegos/dlc.nsp", kind = "dlc", titleId = "0100000000AAB001",
            name = null, version = null, icon = null,
        )
        val update = file(
            "/juegos/Juego [0100000000AAA000][v131072].nsp", kind = "update",
            titleId = "0100000000AAA800", version = "1.2.0",
        )
        val base = file("/juegos/Juego [0100000000AAA000][v0].nsp")

        val entries = MountLibrary.group(listOf(dlc, update, base))

        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals(listOf(base, update, dlc), entry.files)
        assertEquals("Juego Sintético", entry.name)
        assertEquals("1.2.0", entry.version)   // la versión que se muestra es la del update
        assertEquals(1, entry.updateCount)
        assertEquals(1, entry.dlcCount)
        assertTrue(entry.hasBase)
        assertNull(entry.reason)
    }

    @Test
    fun `a merged file counts its update and dlc from its titles`() {
        val merged = file(
            "/juegos/fusionado.nsp",
            titles = listOf("0100000000AAA000", "0100000000AAA800", "0100000000AAB001"),
        )
        val entry = MountLibrary.group(listOf(merged)).single()
        assertEquals(1, entry.updateCount)
        assertEquals(1, entry.dlcCount)
        assertTrue(entry.hasBase)
    }

    @Test
    fun `unidentified files appear anyway, each on its own, with their reason`() {
        val a = file(
            "/juegos/Roto.nsp", kind = "unknown", titleId = null, appTitleId = null,
            name = null, version = null, icon = null, reason = "corrupt",
        )
        val b = file(
            "/juegos/Sin Claves.nsp", kind = "unknown", titleId = null, appTitleId = null,
            name = null, version = null, icon = null, reason = "no_keys",
        )
        val entries = MountLibrary.group(listOf(a, b))
        assertEquals(2, entries.size)
        assertEquals("Roto", entries.first { it.reason == "corrupt" }.name)
        assertEquals("Sin Claves", entries.first { it.reason == "no_keys" }.name)
        assertTrue(entries.all { it.appTitleId == null })
    }

    @Test
    fun `an update or dlc without its base says so instead of pretending`() {
        val update = file(
            "/juegos/update.nsp", kind = "update", titleId = "0100000000AAA800",
        )
        val dlc = file(
            "/juegos/dlc.nsp", kind = "dlc", titleId = "0100000000AAB001",
            name = null, version = null, icon = null,
        )
        assertEquals("update_sin_base", MountLibrary.group(listOf(update)).single().reason)
        assertEquals("dlc_sin_base", MountLibrary.group(listOf(dlc)).single().reason)
    }

    @Test
    fun `a prepared game is not duplicated as touch to prepare`() {
        val entry = MountLibrary.group(listOf(file("/juegos/base.nsp"))).single()
        val other = MountLibrary.group(
            listOf(
                file(
                    "/juegos/otro.nsp", titleId = "0100000000BBB000",
                    appTitleId = "0100000000BBB000", name = "Otro",
                )
            )
        ).single()
        val visible = MountLibrary.visible(listOf(entry, other), setOf("0100000000aaa000"))
        assertEquals(listOf(other), visible)
    }

    @Test
    fun `porter json parses and the saved state round-trips`() {
        val json = """
            [{"path":"/juegos/base.nsp","title_id":"0100000000AAA000",
              "app_title_id":"0100000000AAA000","kind":"base","name":"Juego Sintético",
              "version":"1.2.3","icon":"0100000000AAA000.jpg","reason":null,
              "titles":["0100000000AAA000"]},
             {"path":"/juegos/roto.nsp","title_id":null,"app_title_id":null,
              "kind":"unknown","name":null,"version":null,"icon":null,
              "reason":"corrupt","titles":[]}]
        """.trimIndent()
        val files = MountLibrary.parsePorterJson(json)
        assertEquals(2, files!!.size)
        assertEquals("Juego Sintético", files[0].name)
        assertNull(files[1].titleId)
        assertEquals("corrupt", files[1].reason)

        val restored = MountLibrary.decodeFiles(MountLibrary.encodeFiles(files))
        assertEquals(files, restored)
        assertNull(MountLibrary.parsePorterJson("esto no es json"))
        assertEquals(emptyList<MountFile>(), MountLibrary.decodeFiles(null))
    }

    @Test
    fun `relocating a moved file keeps the entry and clears the missing mark`() {
        val base = file("/vieja/base.nsp")
        val entries = MountLibrary.group(listOf(base))
        val missing = MountLibrary.missingKeys(entries) { it != "/vieja/base.nsp" }
        assertEquals(setOf("0100000000AAA000"), missing)

        val moved = MountLibrary.relocate(listOf(base), "/vieja/base.nsp", "/nueva/base.nsp")
        val regrouped = MountLibrary.group(moved)
        assertEquals("/nueva/base.nsp", regrouped.single().mainFile!!.path)
        assertEquals("Juego Sintético", regrouped.single().name)
        assertTrue(MountLibrary.missingKeys(regrouped) { true }.isEmpty())
    }

    @Test
    fun `fase 6 play decision mounts base update and dlc`() {
        val baseOnly = MountLibrary.group(listOf(file("/juegos/base.nsp"))).single()
        assertNull(MountLibrary.mountBlockReason(baseOnly))
        assertNull(MountLibrary.mountBlockText(null))

        val withDlc = MountLibrary.group(listOf(
            file("/juegos/base.nsp"),
            file("/juegos/dlc.nsp", kind = "dlc", titleId = "0100000000AAB001",
                name = null, version = null, icon = null),
        )).single()
        assertNull(MountLibrary.mountBlockReason(withDlc))   // el DLC monta por su índice aoc

        val withUpdate = MountLibrary.group(listOf(
            file("/juegos/base.nsp"),
            file("/juegos/update.nsp", kind = "update", titleId = "0100000000AAA800",
                version = "1.2.0"),
        )).single()
        assertNull(MountLibrary.mountBlockReason(withUpdate))   // Fase 6: overlay BKTR
        assertEquals("1.2.0", withUpdate.version)   // la versión mostrada es la del update

        val merged = MountLibrary.group(listOf(
            file("/juegos/fusionado.nsp",
                titles = listOf("0100000000AAA000", "0100000000AAA800")),
        )).single()
        assertNull(MountLibrary.mountBlockReason(merged))   // fusionado también monta

        val noBase = MountLibrary.group(listOf(
            file("/juegos/update.nsp", kind = "update", titleId = "0100000000AAA800"),
        )).single()
        assertEquals("sin_base", MountLibrary.mountBlockReason(noBase))
    }

    @Test
    fun `fase 7 a moved update or dlc marks the entry, not only a moved base`() {
        val entry = MountLibrary.group(listOf(
            file("/juegos/base.nsp"),
            file("/juegos/update.nsp", kind = "update", titleId = "0100000000AAA800",
                version = "1.2.0"),
            file("/juegos/dlc.nsp", kind = "dlc", titleId = "0100000000AAB001",
                name = null, version = null, icon = null),
        )).single()
        // La base está; la actualización se movió: la entrada se marca igual
        // y el archivo a reubicar es la actualización.
        val exists = { path: String -> path != "/juegos/update.nsp" }
        assertEquals(setOf("0100000000AAA000"), MountLibrary.missingKeys(listOf(entry), exists))
        assertEquals(
            listOf("/juegos/update.nsp"),
            MountLibrary.missingFiles(entry, exists).map { it.path },
        )
        assertTrue(MountLibrary.missingKeys(listOf(entry)) { true }.isEmpty())
    }

    @Test
    fun `fase 7 prepared mount origins parse and missing ones are named`() {
        val mount = "/juegos/base.nsp:/juegos/update.nsp:/juegos/dlc.nsp"
        assertEquals(
            listOf("/juegos/base.nsp", "/juegos/update.nsp", "/juegos/dlc.nsp"),
            MountLibrary.mountOrigins(mount),
        )
        assertEquals(
            listOf("/juegos/dlc.nsp"),
            MountLibrary.missingOrigins(mount) { it != "/juegos/dlc.nsp" },
        )
        // Paquete clásico: sin orígenes, nada que marcar.
        assertEquals(emptyList<String>(), MountLibrary.mountOrigins(""))
        assertEquals(emptyList<String>(), MountLibrary.missingOrigins("") { false })
    }

    @Test
    fun `fallback tags derive the application like mount_meta and group without environment`() {
        // La misma cuenta que porter/mount_meta.py app_title_id: base …000,
        // update …800, DLC = base + 0x1000 + índice.
        assertEquals("0100000000AAA000", MountLibrary.appTitleIdOf("0100000000AAA000"))
        assertEquals("0100000000AAA000", MountLibrary.appTitleIdOf("0100000000AAA800"))
        assertEquals("0100000000AAA000", MountLibrary.appTitleIdOf("0100000000AAB001"))
        assertEquals("0100000000AAA000", MountLibrary.appTitleIdOf("0100000000AAB00A"))
        assertNull(MountLibrary.appTitleIdOf("no-es-un-title-id"))
        assertNull(MountLibrary.appTitleIdOf("0100000000AAA00"))

        // Sin entorno, la etiqueta [title ID] agrupa base, update y DLC en
        // una sola entrada con base, igual que el escaneo real.
        val files = listOf(
            MountLibrary.fallbackFile(
                "/juegos/Juego [0100000000AAB001][v0].nsp", "0100000000AAB001", "env_not_ready",
            ),
            MountLibrary.fallbackFile(
                "/juegos/Juego [0100000000AAA800][v131072].nsp", "0100000000AAA800", "env_not_ready",
            ),
            MountLibrary.fallbackFile(
                "/juegos/Juego [0100000000AAA000][v0].nsp", "0100000000AAA000", "env_not_ready",
            ),
        )
        assertEquals(listOf("dlc", "update", "base"), files.map { it.kind })
        val entry = MountLibrary.group(files).single()
        assertEquals("0100000000AAA000", entry.key)
        assertTrue(entry.hasBase)
        assertEquals(1, entry.updateCount)
        assertEquals(1, entry.dlcCount)
        assertEquals("/juegos/Juego [0100000000AAA000][v0].nsp", entry.baseFile!!.path)

        // Sin etiqueta sigue suelto y sin identificar; con etiqueta de base
        // sigue siendo base aunque el nombre traiga la versión de un update
        // fusionado (la [vN] no manda, como en mount_meta).
        val untagged = MountLibrary.fallbackFile("/juegos/Suelto.nsp", null, "scan_failed")
        assertEquals("unknown", untagged.kind)
        assertNull(untagged.appTitleId)
        val merged = MountLibrary.fallbackFile(
            "/juegos/Fusionado [0100000000AAA000][v131072].nsp", "0100000000AAA000", "scan_failed",
        )
        assertEquals("base", merged.kind)
        assertEquals("0100000000AAA000", merged.appTitleId)
    }

    @Test
    fun `reasons read in player language`() {
        assertTrue(MountLibrary.reasonText("no_keys")!!.contains("prod.keys"))
        assertTrue(MountLibrary.reasonText("update_sin_base")!!.contains("actualización"))
        assertNull(MountLibrary.reasonText(null))
        assertTrue(MountLibrary.reasonText("codigo_nuevo")!!.isNotBlank())
    }

    @Test
    fun `an absurd version tag does not crash the folder scan`() {
        // [v9999999999] desborda Int: sin versión legible, null, no excepción.
        assertNull(GameFolderScanner.versionOf("Juego [0100000000AAA000][v9999999999].nsp"))
        assertEquals(
            listOf(131072),
            GameFolderScanner.versionOf("Juego [0100000000AAA000][v131072].nsp"),
        )
    }

    @Test
    fun `pulido mounted is preferred over a prepared classic`() {
        val entry = MountLibrary.group(listOf(file("/juegos/base.nsp"))).single()
        // Clásico preparado + original presente: montado disponible (preferido).
        assertEquals(
            MountLibrary.MountPreference.MOUNTED_AVAILABLE,
            MountLibrary.preference("", entry) { true },
        )
        // Ya montado: entra montado.
        assertEquals(
            MountLibrary.MountPreference.MOUNTED_READY,
            MountLibrary.preference("/juegos/base.nsp", entry) { true },
        )
        // Sin entrada de carpeta: clásico solo, como siempre.
        assertEquals(
            MountLibrary.MountPreference.CLASSIC_ONLY,
            MountLibrary.preference("", null) { true },
        )
        // Original movido o sin base: bloqueado con motivo, no silencioso.
        assertEquals(
            MountLibrary.MountPreference.MOUNT_BLOCKED,
            MountLibrary.preference("", entry) { false },
        )
        val updateOnly = MountLibrary.group(
            listOf(file("/juegos/upd.nsp", kind = "update", titleId = "0100000000AAA800"))
        ).single()
        assertEquals(
            MountLibrary.MountPreference.MOUNT_BLOCKED,
            MountLibrary.preference("", updateOnly) { true },
        )
    }
}
