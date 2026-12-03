package com.nx.android.domain.environment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The environment in parts: the manifest the small build carries, and which parts have to
 * be fetched. The manifest is the app's only source for the download: a manifest that does
 * not decode is not a manifest, and no part of it is downloaded.
 */
class EnvPartsTest {

    private val rootfsSha = "a".repeat(64)
    private val toolSha = "b".repeat(64)
    private val agentSha = "c".repeat(64)
    private val stamp = "d".repeat(64)

    private fun manifestJson(
        stamp: String = this.stamp,
        schema: String = EnvParts.SCHEMA,
        parts: String = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """,
    ): String = """
        {"schema": "$schema", "stamp": "$stamp", "appVersion": "0.4.1-alpha05",
         "totalPackedBytes": 160, "totalUnpackedBytes": 520, "parts": [$parts]}
    """.trimIndent()

    @Test
    fun `a manifest decodes`() {
        val manifest = EnvManifestJson.decode(manifestJson())
        assertTrue(manifest != null)
        manifest!!
        assertEquals(stamp, manifest.stamp)
        assertEquals("0.4.1-alpha05", manifest.appVersion)
        assertEquals(160L, manifest.totalPackedBytes)
        assertEquals(520L, manifest.totalUnpackedBytes)
        assertEquals(listOf("rootfs", "tool", "agent"), manifest.parts.map { it.root })
        assertEquals("environment-tool.pkg", manifest.part("tool")?.name)
        assertEquals(toolSha, manifest.part("tool")?.sha256)
    }

    @Test
    fun `a manifest encodes and decodes back`() {
        val manifest = EnvManifestJson.decode(manifestJson())!!
        val again = EnvManifestJson.decode(EnvManifestJson.encode(manifest))
        assertEquals(manifest, again)
    }

    @Test
    fun `a manifest of another schema is not a manifest`() {
        assertNull(EnvManifestJson.decode(manifestJson(schema = "nx2a.phone-assets.v2")))
    }

    @Test
    fun `a manifest with a bad stamp is not a manifest`() {
        assertNull(EnvManifestJson.decode(manifestJson(stamp = "not a hash")))
    }

    @Test
    fun `a manifest with a part missing is not whole`() {
        val twoParts = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200}
        """
        assertNull(EnvManifestJson.decode(manifestJson(parts = twoParts)))
    }

    @Test
    fun `a manifest with an unknown tree is not a manifest`() {
        val oddPart = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "engine", "name": "environment-engine.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """
        assertNull(EnvManifestJson.decode(manifestJson(parts = oddPart)))
    }

    @Test
    fun `a manifest with a part of the wrong name is not a manifest`() {
        val wrongName = """
            {"root": "rootfs", "name": "payload.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """
        assertNull(EnvManifestJson.decode(manifestJson(parts = wrongName)))
    }

    @Test
    fun `a manifest with a bad hash or an empty part is not a manifest`() {
        val badHash = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "xyz", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """
        assertNull(EnvManifestJson.decode(manifestJson(parts = badHash)))
        val emptyPart = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 0, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """
        assertNull(EnvManifestJson.decode(manifestJson(parts = emptyPart)))
    }

    @Test
    fun `a manifest with a part twice keeps the first`() {
        val doubled = """
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "${"e".repeat(64)}", "sizeBytes": 100, "unpackedBytes": 300},
            {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
            {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
        """
        val manifest = EnvManifestJson.decode(manifestJson(parts = doubled))
        assertTrue(manifest != null)
        assertEquals(rootfsSha, manifest!!.part("rootfs")?.sha256)
    }

    @Test
    fun `a manifest whose totals are not its parts' sums is not a manifest`() {
        val wrongPacked = manifestJson().replace("\"totalPackedBytes\": 160", "\"totalPackedBytes\": 999")
        assertNull(EnvManifestJson.decode(wrongPacked))
        val wrongUnpacked = manifestJson().replace("\"totalUnpackedBytes\": 520", "\"totalUnpackedBytes\": 999")
        assertNull(EnvManifestJson.decode(wrongUnpacked))
    }

    @Test
    fun `a manifest without totals decodes with its parts' sums`() {
        val json = """
            {"schema": "${EnvParts.SCHEMA}", "stamp": "$stamp", "appVersion": "0.4.1-alpha05",
             "parts": [
                {"root": "rootfs", "name": "environment-rootfs.pkg", "sha256": "$rootfsSha", "sizeBytes": 100, "unpackedBytes": 300},
                {"root": "tool", "name": "environment-tool.pkg", "sha256": "$toolSha", "sizeBytes": 50, "unpackedBytes": 200},
                {"root": "agent", "name": "environment-agent.pkg", "sha256": "$agentSha", "sizeBytes": 10, "unpackedBytes": 20}
             ]}
        """.trimIndent()
        val manifest = EnvManifestJson.decode(json)
        assertTrue(manifest != null)
        assertEquals(160L, manifest!!.totalPackedBytes)
        assertEquals(520L, manifest.totalUnpackedBytes)
    }

    @Test
    fun `only the parts that changed are stale`() {
        val manifest = EnvManifestJson.decode(manifestJson())!!
        val installed = mapOf("rootfs" to rootfsSha, "tool" to "0".repeat(64), "agent" to agentSha)
        val stale = EnvPartStamps.staleParts(manifest, installed)
        assertEquals(listOf("tool"), stale.map { it.root })
    }

    @Test
    fun `no installed stamp means every part is stale`() {
        val manifest = EnvManifestJson.decode(manifestJson())!!
        val stale = EnvPartStamps.staleParts(manifest, emptyMap())
        assertEquals(listOf("rootfs", "tool", "agent"), stale.map { it.root })
    }

    @Test
    fun `a part is fetched from the project's own releases`() {
        val url = EnvParts.assetUrl("https://github.com/HUEVOMAN77/Switch-One", "rootfs")
        assertEquals(
            "https://github.com/HUEVOMAN77/Switch-One/releases/latest/download/environment-rootfs.pkg",
            url,
        )
        assertEquals("environment-tool.pkg", EnvParts.assetName("tool"))
    }
}
