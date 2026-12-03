package com.nx.android.data

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Resources
import android.test.mock.MockContext
import android.test.mock.MockPackageManager
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.DeviceCapabilitiesJson
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * La caché de capacidades (`DeviceCapabilitiesStore`) y su invalidación por
 * cambio de controlador: misma huella, caché; cambio de clase de controlador
 * o de extensiones, re-sondeo; cambio de esquema, re-sondeo; JSON roto,
 * capacidades vacías sin lanzar.
 *
 * No hay test del Store en la rama `arm` @ `0f98ed16`: este archivo es nuevo.
 * Sigue el estilo de los tests existentes, que no usan Robolectric ni
 * Mockito (las dependencias de test son solo JUnit, coroutines-test y
 * org.json; ver `android/app/build.gradle.kts`): los fakes son clases
 * escritas a mano, como el `FakeLanguageStore` de `AppLocaleTest`. El
 * `Context` falso es un `MockContext` del propio framework (`android.test.
 * mock`, sin dependencia nueva) con lo mínimo sobreescrito; el
 * `PackageManager` falso es un `MockPackageManager`, que lanza
 * `UnsupportedOperationException` en todo y por eso la versión de Vulkan
 * queda en 0 en la JVM (el lector la atrapa con `runCatching`). Los
 * `Build.*` del android.jar de los tests son nulos o cero, así que la
 * identidad falsa es la de unas capacidades vacías: las pruebas siembran
 * cachés cuya huella coincide con esa identidad, salvo en el campo que
 * quieren cambiar.
 *
 * Trazado a mano contra `DeviceCapabilitiesStore.get/cached/refresh` y
 * `DeviceCapabilities.fingerprint` (contrato Prioridad 2: esquema 2,
 * `vulkanDriverKind` con clave `"vkdrv"`, huella con sonda). Los tests no
 * se corrieron aquí (se preparan; Edward compila en Android Studio).
 */
class DeviceCapabilitiesStoreTest {

    /** Unas preferencias en memoria: lo que `PrefsStore` lee y escribe. */
    private class FakePrefs : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = FakeEditor(this)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class FakeEditor(private val prefs: FakePrefs) : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (key != null) pending[key] = values
            return this
        }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }
        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) removed += key
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            clearAll = true
            return this
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) prefs.values.clear()
            removed.forEach { prefs.values.remove(it) }
            prefs.values.putAll(pending)
        }
    }

    /** Un teléfono falso: sin PackageManager real, sin recursos, con una carpeta de archivos temporal. */
    private class FakeContext(private val stage: File) : MockContext() {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = FakePrefs()
        override fun getFilesDir(): File = stage
        override fun getSystemService(name: String?): Any? = null
        override fun getPackageManager(): PackageManager = MockPackageManager()
        override fun getResources(): Resources? = null
    }

    private lateinit var stage: File
    private lateinit var fakePrefs: FakePrefs
    private lateinit var prefs: PrefsStore
    private lateinit var store: DeviceCapabilitiesStore
    private lateinit var ctx: FakeContext

    @Before
    fun setUp() {
        stage = File.createTempFile("nx2a-caps", "").let { it.delete(); it.mkdirs(); it }
        fakePrefs = FakePrefs()
        // PrefsStore lee las preferencias del Context: el falso devuelve
        // siempre el mismo FakePrefs, así que este es el que siembran los tests.
        ctx = object : FakeContext(stage) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = fakePrefs
        }
        prefs = PrefsStore(ctx)
        store = DeviceCapabilitiesStore(prefs)
    }

    @After
    fun tearDown() {
        stage.deleteRecursively()
    }

    /** Siembra una caché con estas capacidades. */
    private fun seed(caps: DeviceCapabilities) {
        prefs.put(PrefsStore.LIB_DEVICE_CAPS, DeviceCapabilitiesJson.encode(caps).toString())
    }

    /**
     * Las capacidades cuya huella es la identidad del teléfono falso: todo
     * vacío o cero, como lo dejan los stubs de Android en la JVM (Build en
     * nulo, Vulkan sin leer, sin Turnip, sonda sin correr).
     */
    private fun identityCaps(probedAt: Long = 0L) = DeviceCapabilities(probedAt = probedAt)

    @Test
    fun `la cache guardada se devuelve sin volver a sondear`() {
        seed(identityCaps(probedAt = 12345L))

        val got = store.get(ctx)

        // Si volviera a sondear, probedAt sería la hora de ahora, no la sembrada.
        assertEquals(12345L, got.probedAt)
        assertEquals(identityCaps(probedAt = 12345L), got)
    }

    @Test
    fun `un cambio de clase de controlador vuelve a sondear`() {
        seed(identityCaps(probedAt = 12345L).copy(vulkanDriverKind = "turnip"))

        val got = store.get(ctx)

        // El re-sondeo en la JVM no puede leer Vulkan: la clase queda vacía.
        assertEquals("", got.vulkanDriverKind)
        assertTrue(got.probedAt != 12345L)
    }

    @Test
    fun `un cambio en las extensiones vuelve a sondear`() {
        seed(
            identityCaps(probedAt = 12345L).copy(
                vulkanExtensionsProbed = true,
                vulkanExtensions = setOf("VK_KHR_dynamic_rendering"),
            ),
        )

        val got = store.get(ctx)

        assertFalse(got.vulkanExtensionsProbed)
        assertTrue(got.vulkanExtensions.isEmpty())
        assertTrue(got.probedAt != 12345L)
    }

    @Test
    fun `un cambio de esquema vuelve a sondear`() {
        seed(identityCaps(probedAt = 12345L).copy(schemaVersion = 1))

        val got = store.get(ctx)

        assertEquals(DeviceCapabilities.SCHEMA_VERSION, got.schemaVersion)
        assertEquals(2, got.schemaVersion)
        assertTrue(got.probedAt != 12345L)
    }

    @Test
    fun `un json roto da capacidades vacias sin lanzar`() {
        prefs.put(PrefsStore.LIB_DEVICE_CAPS, "{not json")

        assertEquals(DeviceCapabilities(), store.cached())

        val got = store.get(ctx)
        assertEquals(DeviceCapabilities(), got)
    }

    @Test
    fun `la cache vacia se lee como nada guardado`() {
        assertNull(store.cached())
    }

    @Test
    fun `cached devuelve lo guardado tal cual, sin mirar esquema ni huella`() {
        val seeded = identityCaps(probedAt = 12345L).copy(schemaVersion = 1, vulkanDriverKind = "turnip")
        seed(seeded)

        assertEquals(seeded, store.cached())
    }

    @Test
    fun `refresh nunca lanza y guarda lo sondeado`() {
        val fresh = store.refresh(ctx)

        // En la JVM la sonda no puede correr (stubs de Android): el modelo
        // queda vacío, pero el refresh no lanza y lo guarda igual.
        assertEquals("", fresh.model)
        assertEquals(0, fresh.vulkanVersion)
        assertFalse(fresh.vulkanExtensionsProbed)
        assertEquals(fresh, store.cached())
    }

    @Test
    fun `la misma huella tras un refresh se devuelve de la cache`() {
        val fresh = store.refresh(ctx)

        val got = store.get(ctx)

        assertEquals(fresh.probedAt, got.probedAt)
        assertEquals(fresh, got)
    }
}
