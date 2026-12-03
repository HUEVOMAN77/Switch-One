package com.nx.android.data

import com.nx.android.domain.CompatibilityCheck
import com.nx.android.domain.drivers.Driver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * La sonda del Turnip instalado (mejoras mejores, ítem 2): lo que se puede
 * probar en la JVM sin NDK ni teléfono.
 *
 * [DeviceCapsReader.probeDriver] envuelve la sonda nativa
 * (`Native.probeVulkanCapsForDriver`, mismo JSON que la sonda del sistema)
 * con tres guardas Kotlin: ruta vacía, archivo que no existe y llamada JNI
 * que falla. [DeviceCapsReader.turnipProbePath] elige qué Turnip probar en
 * el detalle de un juego. [VulkanProbeResult.vulkanVersionString] formatea
 * la versión medida.
 *
 * Lo que NO se prueba aquí (sin NDK no hay libvkprobe.so, y sin teléfono
 * no hay Turnip): que el C cargue el controlador por adrenotools, que el
 * JSON que devuelve se parezca al del fixture, ni que la UI muestre el
 * resultado. Eso se mide en el Nova 10 (ver NOTAS.md).
 */
class TurnipProbeTest {

    /** Un JSON como el que la sonda del Turnip tiene que devolver: mismo formato que la sonda del sistema. */
    private val sondeoTurnip = """
        {
          "probed": true,
          "api": 4206592,
          "driver": "turnip",
          "driverVersion": "27.0.0",
          "deviceName": "Turnip Adreno (TM) 642L",
          "extensions": ["VK_KHR_dynamic_rendering", "VK_KHR_timeline_semaphore", "VK_KHR_imageless_framebuffer", "VK_KHR_create_renderpass2"],
          "dynamicRendering": true,
          "timelineSemaphore": true,
          "imagelessFramebuffer": true,
          "bcCompression": false,
          "astcCompression": true,
          "etc2Compression": true,
          "maxImageDimension2D": 16384,
          "maxMemoryAllocationCount": 4096
        }
    """.trimIndent()

    /** Un Turnip instalado, con su biblioteca en la ruta donde la app lo guarda. */
    private fun driver(id: String) = Driver(
        id = id,
        name = id,
        version = "27.0.0",
        vendor = "Mesa",
        library = File("/data/data/com.nx.android/files/drivers/$id/libvulkan_freedreno.so"),
    )

    @Test
    fun `el json de la sonda del turnip se parsea con el mismo lector`() {
        val parsed = parseVulkanProbeJson(sondeoTurnip)
        assertTrue(parsed != null)
        val r = parsed!!

        assertTrue(r.probed)
        assertEquals(CompatibilityCheck.VULKAN_1_3, r.api)
        assertEquals("turnip", r.driver)
        assertEquals("27.0.0", r.driverVersion)
        assertEquals("Turnip Adreno (TM) 642L", r.deviceName)
        assertEquals(
            setOf(
                "VK_KHR_dynamic_rendering",
                "VK_KHR_timeline_semaphore",
                "VK_KHR_imageless_framebuffer",
                "VK_KHR_create_renderpass2",
            ),
            r.extensions,
        )
        // Lo que el host necesita para no morir en gfx_vk_core.c:306: con
        // renderizado dinámico en true, el Turnip trae el camino 1.3.
        assertEquals(true, r.dynamicRendering)
        assertEquals(true, r.timelineSemaphore)
        assertEquals(true, r.imagelessFramebuffer)
        assertEquals(false, r.bcCompression)
        assertEquals(true, r.astcCompression)
        assertEquals(true, r.etc2Compression)
        assertEquals(16384, r.maxImageDimension2D)
        assertEquals(4096, r.maxMemoryAllocationCount)
        assertEquals("1.3", r.vulkanVersionString())
    }

    @Test
    fun `la version medida se muestra como mayor punto menor`() {
        assertEquals("?", VulkanProbeResult(api = 0).vulkanVersionString())
        assertEquals("1.1", VulkanProbeResult(api = CompatibilityCheck.VULKAN_1_1).vulkanVersionString())
        assertEquals("1.3", VulkanProbeResult(api = CompatibilityCheck.VULKAN_1_3).vulkanVersionString())
        // 1.2.200: el parche no se muestra, como en la sonda del sistema.
        assertEquals("1.2", VulkanProbeResult(api = 0x004020C8).vulkanVersionString())
    }

    @Test
    fun `probar con ruta vacia es nulo sin llamar a la sonda`() {
        assertNull(DeviceCapsReader.probeDriver(""))
        assertNull(DeviceCapsReader.probeDriver("   "))
    }

    @Test
    fun `probar un archivo que no existe es nulo sin llamar a la sonda`() {
        assertNull(DeviceCapsReader.probeDriver("/no/existe/libvulkan_freedreno.so"))
    }

    @Test
    fun `probar una carpeta es nulo sin llamar a la sonda`() {
        val dir = Files.createTempDirectory("turnip-probe").toFile()
        try {
            assertNull(DeviceCapsReader.probeDriver(dir.absolutePath))
        } finally {
            dir.delete()
        }
    }

    @Test
    fun `probar un archivo real sin biblioteca nativa es nulo y no lanza`() {
        // La guarda `isFile` pasa (el archivo existe), así que la llamada
        // llega a JNI: sin libvkprobe.so en la JVM, el `external` lanza
        // UnsatisfiedLinkError y el envoltorio seguro lo convierte en null.
        val so = File.createTempFile("libvulkan_freedreno", ".so")
        try {
            assertNull(DeviceCapsReader.probeDriver(so.absolutePath))
        } finally {
            so.delete()
        }
    }

    @Test
    fun `el detalle prueba el turnip elegido cuando sigue instalado`() {
        val installed = listOf(driver("Turnip_Gen8_V39"), driver("Turnip_Gen8_V40"))
        val selected = installed[1].library.absolutePath
        assertEquals(selected, DeviceCapsReader.turnipProbePath(selected, installed))
    }

    @Test
    fun `sin eleccion el detalle prueba el primero instalado`() {
        val installed = listOf(driver("Turnip_Gen8_V39"), driver("Turnip_Gen8_V40"))
        assertEquals(
            installed[0].library.absolutePath,
            DeviceCapsReader.turnipProbePath("", installed),
        )
    }

    @Test
    fun `con system elegido el detalle prueba el primero instalado`() {
        val installed = listOf(driver("Turnip_Gen8_V39"), driver("Turnip_Gen8_V40"))
        assertEquals(
            installed[0].library.absolutePath,
            DeviceCapsReader.turnipProbePath("system", installed),
        )
    }

    @Test
    fun `con la ruta elegida ya borrada el detalle prueba el primero instalado`() {
        val installed = listOf(driver("Turnip_Gen8_V39"), driver("Turnip_Gen8_V40"))
        assertEquals(
            installed[0].library.absolutePath,
            DeviceCapsReader.turnipProbePath(
                "/data/data/com.nx.android/files/drivers/Turnip_Viejo/libvulkan_freedreno.so",
                installed,
            ),
        )
    }

    @Test
    fun `sin turnip instalado no hay nada que probar`() {
        assertNull(DeviceCapsReader.turnipProbePath("", emptyList()))
        assertNull(
            DeviceCapsReader.turnipProbePath(
                "/data/data/com.nx.android/files/drivers/Turnip_Gen8_V39/libvulkan_freedreno.so",
                emptyList(),
            ),
        )
    }
}
