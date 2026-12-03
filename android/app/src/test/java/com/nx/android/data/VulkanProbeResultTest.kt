package com.nx.android.data

import com.nx.android.domain.CompatibilityCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El parseo del JSON que devuelve la sonda Vulkan nativa
 * (`Native.probeVulkanCaps(): String?`): un objeto JSON o null.
 *
 * Contra el contrato fijo de la Prioridad 2 (no contra código, porque en la
 * rama `arm` @ `0f98ed16` todavía no existe `data/VulkanProbeResult.kt` ni
 * `Native.probeVulkanCaps()`; ver NOTAS.md): `parseVulkanProbeJson` es una
 * función de nivel superior en este mismo paquete, defensiva, que nunca
 * lanza. Las claves del JSON son los nombres de los campos, tal cual
 * (`api`, `driver`, `driverVersion`, `deviceName`, `extensions`,
 * `dynamicRendering`, `timelineSemaphore`, `imagelessFramebuffer`,
 * `bcCompression`, `astcCompression`, `etc2Compression`, `maxImageDimension2D`,
 * `maxMemoryAllocationCount`, `turnip`). La `api` viene como entero
 * empaquetado de Vulkan (0x00401000 = 1.1, 0x00403000 = 1.3), igual que
 * `CompatibilityCheck.VULKAN_1_1` / `VULKAN_1_3`.
 *
 * Supuestos que el bloque Kotlin honra (ver NOTAS.md, A1-A3):
 * un JSON nulo da nulo; un JSON inválido o que no es un objeto da nulo,
 * sin lanzar; un objeto válido se parsea tal cual: `probed` es lo que
 * diga su clave `"probed"` (false si falta; la sonda nativa siempre la
 * manda en true) y los campos ausentes quedan en valores seguros; un
 * `null` explícito en el JSON vale como clave ausente. La clase del
 * controlador se normaliza a minúsculas canónicas
 * ("Qualcomm" → "qualcomm"; lo desconocido → "").
 */
class VulkanProbeResultTest {

    /** Una sonda completa de un Adreno 642L con Turnip, en JSON. */
    private val completa = """
        {
          "probed": true,
          "api": 4206592,
          "driver": "Turnip",
          "driverVersion": "Vulkan 1.4.367",
          "deviceName": "Adreno (TM) 642L",
          "extensions": ["VK_KHR_dynamic_rendering", "VK_KHR_timeline_semaphore", "VK_KHR_imageless_framebuffer"],
          "dynamicRendering": true,
          "timelineSemaphore": true,
          "imagelessFramebuffer": false,
          "bcCompression": true,
          "astcCompression": false,
          "etc2Compression": true,
          "maxImageDimension2D": 16384,
          "maxMemoryAllocationCount": 4096,
          "turnip": {
            "probed": true,
            "api": 4206592,
            "driver": "Turnip",
            "driverVersion": "Vulkan 1.4.367",
            "deviceName": "Adreno (TM) 642L",
            "extensions": ["VK_KHR_dynamic_rendering"],
            "dynamicRendering": true,
            "timelineSemaphore": true,
            "imagelessFramebuffer": true,
            "bcCompression": true,
            "astcCompression": true,
            "etc2Compression": true,
            "maxImageDimension2D": 16384,
            "maxMemoryAllocationCount": 4096
          }
        }
    """.trimIndent()

    @Test
    fun `un json valido completo se parsea entero`() {
        val parsed = parseVulkanProbeJson(completa)
        assertTrue(parsed != null)
        val r = parsed!!

        assertTrue(r.probed)
        assertEquals(CompatibilityCheck.VULKAN_1_3, r.api)
        assertEquals("turnip", r.driver)
        assertEquals("Vulkan 1.4.367", r.driverVersion)
        assertEquals("Adreno (TM) 642L", r.deviceName)
        assertEquals(
            setOf(
                "VK_KHR_dynamic_rendering",
                "VK_KHR_timeline_semaphore",
                "VK_KHR_imageless_framebuffer",
            ),
            r.extensions,
        )
        assertEquals(true, r.dynamicRendering)
        assertEquals(true, r.timelineSemaphore)
        assertEquals(false, r.imagelessFramebuffer)
        assertEquals(true, r.bcCompression)
        assertEquals(false, r.astcCompression)
        assertEquals(true, r.etc2Compression)
        assertEquals(16384, r.maxImageDimension2D)
        assertEquals(4096, r.maxMemoryAllocationCount)

        val t = r.turnip
        assertTrue(t != null)
        val turnip = t!!
        assertTrue(turnip.probed)
        assertEquals(CompatibilityCheck.VULKAN_1_3, turnip.api)
        assertEquals("turnip", turnip.driver)
        assertEquals("Vulkan 1.4.367", turnip.driverVersion)
        assertEquals(setOf("VK_KHR_dynamic_rendering"), turnip.extensions)
        assertEquals(true, turnip.dynamicRendering)
        assertEquals(true, turnip.imagelessFramebuffer)
        assertEquals(true, turnip.bcCompression)
        assertEquals(true, turnip.astcCompression)
        assertEquals(true, turnip.etc2Compression)
        assertNull(turnip.turnip)
    }

    @Test
    fun `las claves ausentes quedan en sus valores seguros`() {
        val parsed = parseVulkanProbeJson("{}")
        assertTrue(parsed != null)
        val r = parsed!!

        assertFalse(r.probed)
        assertEquals(0, r.api)
        assertEquals("", r.driver)
        assertEquals("", r.driverVersion)
        assertEquals("", r.deviceName)
        assertTrue(r.extensions.isEmpty())
        assertNull(r.dynamicRendering)
        assertNull(r.timelineSemaphore)
        assertNull(r.imagelessFramebuffer)
        assertNull(r.bcCompression)
        assertNull(r.astcCompression)
        assertNull(r.etc2Compression)
        assertEquals(0, r.maxImageDimension2D)
        assertEquals(0, r.maxMemoryAllocationCount)
        assertNull(r.turnip)
    }

    @Test
    fun `la compresion etc2 se parsea como tri-estado`() {
        assertEquals(true, parseVulkanProbeJson("""{"etc2Compression": true}""")!!.etc2Compression)
        assertEquals(false, parseVulkanProbeJson("""{"etc2Compression": false}""")!!.etc2Compression)
        assertNull(parseVulkanProbeJson("""{"etc2Compression": null}""")!!.etc2Compression)
        assertNull(parseVulkanProbeJson("""{"bcCompression": true}""")!!.etc2Compression)
    }

    @Test
    fun `un json invalido da nulo, sin lanzar`() {
        assertNull(parseVulkanProbeJson("{not json"))
    }

    @Test
    fun `un json nulo da nulo`() {
        assertNull(parseVulkanProbeJson(null))
    }

    @Test
    fun `un json que no es un objeto da nulo, sin lanzar`() {
        assertNull(parseVulkanProbeJson("[1, 2]"))
        assertNull(parseVulkanProbeJson("\"hola\""))
        assertNull(parseVulkanProbeJson("42"))
    }

    @Test
    fun `una lista de extensiones vacia queda vacia`() {
        val r = parseVulkanProbeJson("""{"extensions": []}""")

        assertTrue(r != null)
        assertTrue(r!!.extensions.isEmpty())
    }

    @Test
    fun `las extensiones duplicadas se guardan una sola vez`() {
        val r = parseVulkanProbeJson(
            """{"extensions": ["VK_KHR_dynamic_rendering", "VK_KHR_timeline_semaphore", "VK_KHR_dynamic_rendering"]}""",
        )

        assertEquals(
            setOf("VK_KHR_dynamic_rendering", "VK_KHR_timeline_semaphore"),
            r!!.extensions,
        )
    }

    @Test
    fun `unas extensiones que no son una lista quedan vacias, sin lanzar`() {
        val texto = parseVulkanProbeJson("""{"extensions": "VK_KHR_dynamic_rendering"}""")
        assertTrue(texto!!.extensions.isEmpty())

        val numero = parseVulkanProbeJson("""{"extensions": 42}""")
        assertTrue(numero!!.extensions.isEmpty())
    }

    @Test
    fun `el tri-estado distingue si, no, nulo y ausente`() {
        val si = parseVulkanProbeJson("""{"dynamicRendering": true}""")
        assertEquals(true, si!!.dynamicRendering)

        val no = parseVulkanProbeJson("""{"dynamicRendering": false}""")
        assertEquals(false, no!!.dynamicRendering)

        val nulo = parseVulkanProbeJson("""{"dynamicRendering": null}""")
        assertNull(nulo!!.dynamicRendering)

        val ausente = parseVulkanProbeJson("""{"timelineSemaphore": true}""")!!
        assertNull(ausente.dynamicRendering)
        assertEquals(true, ausente.timelineSemaphore)
    }

    @Test
    fun `la api cero es desconocida y la api 1_3 es 0x00403000`() {
        val cero = parseVulkanProbeJson("""{"api": 0}""")
        assertEquals(0, cero!!.api)

        val v13 = parseVulkanProbeJson("""{"api": 4206592}""")
        assertEquals(CompatibilityCheck.VULKAN_1_3, v13!!.api)

        val v11 = parseVulkanProbeJson("""{"api": 4198400}""")
        assertEquals(CompatibilityCheck.VULKAN_1_1, v11!!.api)
    }

    @Test
    fun `un controlador desconocido queda en cadena vacia`() {
        val ausente = parseVulkanProbeJson("{}")!!
        assertEquals("", ausente.driver)
        assertEquals("", ausente.driverVersion)
        assertEquals("", ausente.deviceName)

        val vacio = parseVulkanProbeJson("""{"driver": "", "driverVersion": ""}""")!!
        assertEquals("", vacio.driver)
        assertEquals("", vacio.driverVersion)

        val conocido = parseVulkanProbeJson("""{"driver": "Qualcomm", "driverVersion": "512.0"}""")!!
        assertEquals("qualcomm", conocido.driver)
        assertEquals("512.0", conocido.driverVersion)
    }

    @Test
    fun `la clase del controlador se normaliza a minusculas canonicas`() {
        // Regla de mapeo sonda → vulkanDriverKind (A6): minúsculas, sin
        // espacios; lo que no es una clase conocida es "" = desconocido.
        assertEquals("turnip", parseVulkanProbeJson("""{"driver": " Turnip "}""")!!.driver)
        assertEquals("qualcomm", parseVulkanProbeJson("""{"driver": "QUALCOMM"}""")!!.driver)
        assertEquals("mali", parseVulkanProbeJson("""{"driver": "mali"}""")!!.driver)
        assertEquals("", parseVulkanProbeJson("""{"driver": "banana"}""")!!.driver)
        assertEquals("", parseVulkanProbeJson("""{"driver": "unknown"}""")!!.driver)
    }

    @Test
    fun `el objeto turnip presente se parsea y ausente queda en nulo`() {
        val conTurnip = parseVulkanProbeJson(
            """{"turnip": {"probed": true, "api": 4206592, "driver": "Turnip"}}""",
        )
        val t = conTurnip!!.turnip
        assertTrue(t != null)
        val turnip = t!!
        assertTrue(turnip.probed)
        assertEquals(CompatibilityCheck.VULKAN_1_3, turnip.api)
        assertEquals("turnip", turnip.driver)
        assertEquals("", turnip.driverVersion)
        assertTrue(turnip.extensions.isEmpty())
        assertNull(turnip.dynamicRendering)
        assertNull(turnip.turnip)

        val sinTurnip = parseVulkanProbeJson("{}")
        assertNull(sinTurnip!!.turnip)
    }

    @Test
    fun `un turnip que no es un objeto queda en nulo, sin lanzar`() {
        val r = parseVulkanProbeJson("""{"turnip": "si"}""")

        assertNull(r!!.turnip)
    }

    @Test
    fun `los limites ausentes son cero y los presentes se guardan`() {
        val ausentes = parseVulkanProbeJson("{}")!!
        assertEquals(0, ausentes.maxImageDimension2D)
        assertEquals(0, ausentes.maxMemoryAllocationCount)

        val presentes = parseVulkanProbeJson(
            """{"maxImageDimension2D": 16384, "maxMemoryAllocationCount": 4096}""",
        )!!
        assertEquals(16384, presentes.maxImageDimension2D)
        assertEquals(4096, presentes.maxMemoryAllocationCount)
    }

    @Test
    fun `una clave que nadie conoce se ignora, sin lanzar`() {
        val r = parseVulkanProbeJson("""{"api": 4206592, "algoNuevo": 123}""")

        assertTrue(r != null)
        assertEquals(CompatibilityCheck.VULKAN_1_3, r!!.api)
    }

    @Test
    fun `parsear dos veces el mismo json da el mismo resultado`() {
        val primero = parseVulkanProbeJson(completa)
        val segundo = parseVulkanProbeJson(completa)

        assertEquals(primero, segundo)

        val conDuplicados = """{"extensions": ["VK_A", "VK_B", "VK_A"]}"""
        assertEquals(
            parseVulkanProbeJson(conDuplicados),
            parseVulkanProbeJson(conDuplicados),
        )
    }
}
