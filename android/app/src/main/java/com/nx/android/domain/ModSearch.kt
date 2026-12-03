package com.nx.android.domain

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * La búsqueda de traducciones y mods (Fase 7 de "Fases 1 a 10", Parte
 * B): buscar por Title ID en las fuentes permitidas, avisar, y solo
 * instalar lo que el jugador acepta y lo que verifica.
 *
 * El flujo obligatorio (decisión de Edward, ver NOTAS-FASE7-ALCANCE.md):
 * 1. La app busca AUTOMÁTICAMENTE por Title ID en estas 4 fuentes y
 *    solo en estas ([ModSourceId]): GameBanana, Nexus Mods, ElOtroLado
 *    y Donut Team. Nada de "todo internet".
 * 2. Si encuentra algo para ese juego, deja una NOTIFICACIÓN pendiente
 *    ([ModSearchNotice]): el jugador la ve al abrir el detalle.
 * 3. Solo si acepta el elemento exacto, se descarga, se verifica
 *    (Title ID, versión, región, formato y SHA-256) y se instala en la
 *    capa de mod con copia de seguridad. Sin aceptación no se descarga
 *    nada. Sin verificación no se instala nada.
 *
 * Las fuentes, con sus límites documentados (verificados por búsqueda
 * web el 2026-12-02 y el 2026-12-03, ver NOTAS.md):
 * - GameBanana (gamebanana.com): comunidad de mods desde 2001, con
 *   API pública documentada (`apiv10/Mod/Index` y `apiv10/Mod/{id}`),
 *   pero SIN parámetro de búsqueda por texto documentado
 *   públicamente ni filtro por juego verificado: no se puede buscar
 *   por nombre de juego, así que NO está conectada (el cliente
 *   devuelve vacío con su razón documentada).
 * - Nexus Mods (nexusmods.com): búsqueda estructurada por GraphQL v2
 *   (POST `https://api.nexusmods.com/v2/graphql`), SIN clave para
 *   buscar (verificado el 2026-12-03 contra el cliente público
 *   nexusmods-mcp-server: la GraphQL es de acceso libre y la REST v1
 *   es la que pide la clave personal; las descargas por API piden la
 *   clave y pueden pedir cuenta Premium). Lo mismo: se busca por
 *   juego, se verifica por Title ID. Los resultados de Nexus no traen
 *   ni hash SHA-256 ni descarga directa (Nexus publica MD5 por la v1,
 *   no SHA-256): se avisa de que existen, pero no se instalan solos
 *   por este flujo hasta que un paso futuro verifique MD5 o el autor
 *   publique un SHA-256.
 * - ElOtroLado (elotrolado.net) y Donut Team (forum.donutteam.com):
 *   foros sin API pública y sin formato de URL de búsqueda verificado
 *   públicamente: NO están conectados (el cliente devuelve vacío con
 *   su razón documentada). El código NO finge que tengan API: su
 *   [ModSourceKind] es [ModSourceKind.WEB_FORUM] y sus resultados
 *   llegan sin hash ni versión estructurada más veces, así que más
 *   veces caen en "sin verificar".
 *
 * Qué muestra cada resultado (lo que pide el plan §8.3): nombre, autor
 * y origen, licencia, Title ID y versión objetivo, región e idioma,
 * tamaño, fecha, SHA-256 e instrucciones/limitaciones
 * ([ModSearchResult]).
 *
 * La instalación es segura y reversible:
 * - La coincidencia se demuestra ([ModSearch.verifyMatch]): Title ID,
 *   versión y región tienen que coincidir con el juego instalado. Si
 *   no se puede demostrar (falta la versión, falta la región, el juego
 *   no trae región), el resultado queda "incompatible o no verificada"
 *   ([ModMatch.UNVERIFIED]) y NO se instala.
 * - El archivo descargado tiene que coincidir con el SHA-256 publicado
 *   ([ModSearch.verifyDownload]).
 * - La instalación va a la capa de mod que ya existe ([ModStore] con
 *   `DM_ROMFS_OVERLAY`): los archivos originales nunca se sobrescriben.
 *   Si el formato exigiera sustitución, se conserva el original y la
 *   pantalla ofrece "Desinstalar traducción" y "Restaurar copia
 *   original" (en la práctica, con la capa de mod, restaurar es apagar
 *   la capa: los originales nunca se tocaron).
 * - Nunca se ejecuta nada descargado: el instalador solo descomprime
 *   ([ModImport]) y exige exactamente una carpeta `romfs`; scripts,
 *   ejecutables o archivos que intenten reemplazar el runtime, pedir
 *   claves o salir del directorio del juego se rechazan
 *   ([ModSearchSafety]).
 * - Todo queda en el historial ([ModSearchHistory]): búsquedas,
 *   aceptaciones, instalaciones, desinstalaciones y restauraciones, por
 *   juego, consultable en la pantalla.
 *
 * Solo contenido distribuido legalmente por sus autores o con permiso:
 * no juegos, no claves, no material protegido completo.
 *
 * Lo que NO está en esta fase (límite honesto): GameBanana, ElOtroLado
 * y Donut Team siguen sin conectarse (ver arriba: sus búsquedas no
 * están documentadas públicamente). La búsqueda automática
 * ([ModSearch.shouldAutoSearch]) y el aviso ([ModSearchNotice]) ya
 * están modelados y probados; la llamada de red que los alimenta es el
 * cliente ([ModSearchHttpClient], solo Nexus Mods) y la notificación
 * del sistema ([ModSearchNotifier]).
 *
 * La coincidencia por nombre es lo mejor que las fuentes dan: ninguna
 * indexa por Title ID, así que el cliente busca por el nombre del
 * juego que le pasa quien llama y marca cada resultado con el Title ID
 * buscado, con una nota en [ModSearchResult.limitations] que dice que
 * la coincidencia es por nombre y que conviene confirmarla antes de
 * instalar. [ModSearch.verifyMatch] comprueba Title ID, versión y
 * región contra el juego, pero no puede demostrar que el nombre
 * buscado sea el juego exacto: esa es la precisión que la fuente da,
 * no un fallo del verificador.
 *
 * Puro Kotlin, sin Android, salvo el JSON y `java.security`: las
 * pruebas corren en la JVM.
 */

/** La región "cualquiera": el resultado vale para cualquier región. */
const val MOD_REGION_ANY = ""

/**
 * Las 4 fuentes permitidas (allowlist decidida por Edward). No se busca
 * en ningún otro sitio.
 */
enum class ModSourceId(
    /** El dominio de la fuente (solo el dominio: nunca se inventan URLs de búsqueda o descarga). */
    val domain: String,
    val kind: ModSourceKind,
    /** La descarga pide la clave personal del jugador (la pone él en su cuenta; nunca va en el código). */
    val downloadNeedsUserKey: Boolean,
) {
    /** gamebanana.com: comunidad de mods desde 2001, búsqueda estructurada (API). */
    GAMEBANANA("gamebanana.com", ModSourceKind.API, false),
    /** nexusmods.com: búsqueda estructurada (GraphQL v2); descargas con clave personal y quizá Premium. */
    NEXUS_MODS("nexusmods.com", ModSourceKind.API, true),
    /** elotrolado.net: foro en español, sin API pública: buscador web, menos precisa. */
    EL_OTRO_LADO("elotrolado.net", ModSourceKind.WEB_FORUM, false),
    /** forum.donutteam.com: foro, sin API pública: buscador web, menos precisa. */
    DONUT_TEAM("forum.donutteam.com", ModSourceKind.WEB_FORUM, false);

    companion object {
        fun fromKey(key: String): ModSourceId? =
            values().firstOrNull { it.name.equals(key, ignoreCase = true) }
    }
}

/** Cómo se busca en una fuente: estructurada (API) o por el buscador web del foro. */
enum class ModSourceKind {
    /** Búsqueda estructurada (API): campos con nombre, no texto libre. */
    API,
    /** Foro sin API pública: búsqueda por su buscador web, menos precisa. */
    WEB_FORUM,
}

/** Qué es el contenido: traducción, mod o parche de texto. */
enum class ModContentKind(val key: String) {
    TRANSLATION("translation"),
    MOD("mod"),
    PATCH("patch");

    companion object {
        fun fromKey(key: String): ModContentKind =
            values().firstOrNull { it.key == key } ?: MOD
    }
}

/**
 * Un resultado de la búsqueda: todo lo que el plan §8.3 pide mostrar,
 * y nada más. `downloadUrl` puede venir vacío en los foros (entonces
 * solo hay `originUrl`, la página del hilo); `sha256` puede venir vacío
 * en los foros (entonces el resultado no se puede verificar por hash y
 * cae en "sin verificar" hasta que el autor publique uno).
 */
data class ModSearchResult(
    /** La identidad del resultado: `FUENTE:id-en-la-fuente`. */
    val id: String,
    val source: ModSourceId,
    val name: String,
    val author: String,
    /** La licencia o la indicación de distribución (vacía = sin declarar). */
    val license: String,
    /** El Title ID al que va dirigido, normalizado en mayúsculas. */
    val titleId: String,
    /** La versión del juego a la que va dirigido (vacía = sin declarar). */
    val targetVersion: String,
    /** La región a la que va dirigido (vacía = cualquiera). */
    val region: String,
    /** El idioma del contenido (p. ej. "es", "es-MX", "latino"). */
    val language: String,
    val kind: ModContentKind,
    val sizeBytes: Long,
    /** Cuándo se actualizó por última vez (milisegundos desde la época, 0 = sin saber). */
    val updatedAt: Long,
    /** El SHA-256 publicado del archivo (vacío = sin publicar). */
    val sha256: String,
    /** La página del resultado (hilo del foro o ficha del mod). */
    val originUrl: String,
    /** La descarga directa, si la fuente la da (vacía = descargarla desde la página). */
    val downloadUrl: String,
    val instructions: String,
    val limitations: String,
)

object ModSearchResultJson {

    fun encode(result: ModSearchResult): String {
        return JSONObject().apply {
            put("id", result.id)
            put("source", result.source.name)
            put("name", result.name)
            put("author", result.author)
            put("license", result.license)
            put("titleId", result.titleId)
            put("targetVersion", result.targetVersion)
            put("region", result.region)
            put("language", result.language)
            put("kind", result.kind.key)
            put("sizeBytes", result.sizeBytes)
            put("updatedAt", result.updatedAt)
            put("sha256", result.sha256)
            put("originUrl", result.originUrl)
            put("downloadUrl", result.downloadUrl)
            put("instructions", result.instructions)
            put("limitations", result.limitations)
        }.toString()
    }

    /** Un resultado decodificado, o null cuando no trae lo mínimo (id, fuente, nombre, Title ID). */
    fun decode(jsonString: String): ModSearchResult? {
        val o = runCatching { JSONObject(jsonString) }.getOrNull() ?: return null
        return decodeObject(o)
    }

    fun decodeObject(o: JSONObject): ModSearchResult? {
        val id = o.optString("id").trim()
        val source = ModSourceId.fromKey(o.optString("source")) ?: return null
        val name = o.optString("name").trim()
        val titleId = ModSearch.normalizeTitleId(o.optString("titleId"))
        if (id.isEmpty() || name.isEmpty() || titleId.isEmpty()) return null
        return ModSearchResult(
            id = id,
            source = source,
            name = name,
            author = o.optString("author"),
            license = o.optString("license"),
            titleId = titleId,
            targetVersion = o.optString("targetVersion").trim(),
            region = o.optString("region").trim(),
            language = o.optString("language").trim(),
            kind = ModContentKind.fromKey(o.optString("kind")),
            sizeBytes = o.optLong("sizeBytes", 0L).coerceAtLeast(0L),
            updatedAt = o.optLong("updatedAt", 0L).coerceAtLeast(0L),
            sha256 = o.optString("sha256").trim().lowercase(),
            originUrl = o.optString("originUrl").trim(),
            downloadUrl = o.optString("downloadUrl").trim(),
            instructions = o.optString("instructions"),
            limitations = o.optString("limitations"),
        )
    }
}

/** Cómo quedó la coincidencia de un resultado con el juego instalado. */
enum class ModMatch {
    /** Title ID, versión y región coinciden (o el resultado no restringe): se puede instalar. */
    VERIFIED,
    /** El Title ID es otro: incompatible. */
    MISMATCH_TITLE,
    /** La versión objetivo es otra: incompatible. */
    MISMATCH_VERSION,
    /** La región objetivo es otra: incompatible. */
    MISMATCH_REGION,
    /** No se puede demostrar la coincidencia (falta versión, región o hash): no se instala. */
    UNVERIFIED,
}

/**
 * El aviso pendiente: la búsqueda automática encontró algo para este
 * juego y el jugador todavía no lo aceptó ni lo descartó. Uno por juego
 * como mucho: un aviso nuevo reemplaza al viejo.
 */
data class ModSearchNotice(
    val titleId: String,
    val source: ModSourceId,
    val result: ModSearchResult,
    /** Cuántos resultados encontró la búsqueda en total (el aviso enseña el primero). */
    val totalFound: Int,
    val foundAt: Long,
)

/** Cómo va la búsqueda para el juego abierto (lo que la pantalla enseña). */
enum class ModSearchRunState {
    /** La función está apagada en Ajustes. */
    DISABLED,
    /** Nada pendiente: sin aviso y sin búsqueda debida. */
    IDLE,
    /** La búsqueda automática toca (pasó el tiempo desde la última) y espera la conexión con las fuentes. */
    DUE,
    /** Hay un aviso pendiente de aceptar o descartar. */
    NOTICE_PENDING,
}

/** El contrato del cliente de red por fuente (Fase 7b: conectado para Nexus Mods; el resto devuelve vacío con su razón documentada). */
interface ModSearchClient {
    /**
     * Busca en una fuente por juego: quien llama pasa el nombre
     * visible del juego ([gameName], del nombre del paquete) porque
     * ninguna fuente indexa por Title ID; el cliente busca por ese
     * nombre y marca cada resultado con el [titleId] buscado. Devuelve
     * los resultados tal como la fuente los da, sin filtrar: la
     * verificación es de [ModSearch.verifyMatch], no del cliente.
     * Vacío cuando la fuente no contesta, no tiene nada o no está
     * conectada (su búsqueda no está documentada públicamente).
     */
    fun search(source: ModSourceId, titleId: String, gameName: String, gameVersion: String): List<ModSearchResult>

    /**
     * Descarga el archivo de una URL directa a un archivo temporal (la
     * caché de la app): null cuando falla o pasa el tope. Los clientes
     * que no descargan directo devuelven null (el jugador descarga
     * desde la página). Nunca ejecuta lo descargado.
     */
    fun downloadToTemp(url: String): File? = null

    companion object {
        /** Un cliente que no busca nada (pruebas y valor por defecto del ViewModel). */
        fun noop(): ModSearchClient = object : ModSearchClient {
            override fun search(
                source: ModSourceId,
                titleId: String,
                gameName: String,
                gameVersion: String,
            ): List<ModSearchResult> = emptyList()
        }
    }
}

object ModSearch {

    /** Entre búsquedas automáticas del mismo juego: un día. */
    const val AUTO_SEARCH_COOLDOWN_MS = 24L * 60L * 60L * 1000L

    /** Cuántos resultados guarda el historial por búsqueda (los primeros, en el orden de la fuente). */
    const val MAX_RESULTS_KEPT = 10

    /** El Title ID normalizado: mayúsculas, sin espacios. */
    fun normalizeTitleId(titleId: String): String = titleId.trim().uppercase()

    /**
     * La coincidencia de un resultado con el juego instalado.
     *
     * Conservadora, como pide el plan §8.5: si no se puede demostrar,
     * es [ModMatch.UNVERIFIED] y no se instala. La versión del juego y
     * la región se comparan sin distinguir mayúsculas; un resultado sin
     * versión o sin región declarada no restringe (vale para cualquiera),
     * pero si el JUEGO no trae versión o región y el resultado sí
     * restringe una, no se puede demostrar y queda sin verificar.
     */
    fun verifyMatch(
        result: ModSearchResult,
        titleId: String,
        gameVersion: String,
        gameRegion: String?,
    ): ModMatch {
        if (normalizeTitleId(result.titleId) != normalizeTitleId(titleId)) return ModMatch.MISMATCH_TITLE
        val wantedVersion = gameVersion.trim()
        if (result.targetVersion.isNotEmpty()) {
            if (wantedVersion.isEmpty()) return ModMatch.UNVERIFIED
            if (!result.targetVersion.equals(wantedVersion, ignoreCase = true)) return ModMatch.MISMATCH_VERSION
        }
        if (result.region.isNotEmpty()) {
            val wantedRegion = gameRegion?.trim().orEmpty()
            if (wantedRegion.isEmpty()) return ModMatch.UNVERIFIED
            if (!result.region.equals(wantedRegion, ignoreCase = true)) return ModMatch.MISMATCH_REGION
        }
        return ModMatch.VERIFIED
    }

    /** Toca buscar automáticamente: prendido, y pasó el tiempo desde la última búsqueda de este juego. */
    fun shouldAutoSearch(enabled: Boolean, lastSearchAt: Long, now: Long): Boolean {
        if (!enabled) return false
        if (lastSearchAt <= 0L) return true
        return now - lastSearchAt >= AUTO_SEARCH_COOLDOWN_MS
    }

    /** El SHA-256 de unos bytes, en minúsculas, 64 hex. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** El SHA-256 de un archivo (se lee por trozos). */
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /**
     * Un archivo descargado verifica contra el resultado: tiene que
     * traer el SHA-256 publicado y medir lo que el resultado dice (si
     * el resultado no publicó hash o tamaño, NO verifica: sin hash no
     * hay instalación).
     */
    fun verifyDownload(file: File, result: ModSearchResult): Boolean {
        if (result.sha256.isEmpty() || !ProfileUpdate.isSha256Hex(result.sha256)) return false
        if (result.sizeBytes > 0L && file.length() != result.sizeBytes) return false
        return runCatching { sha256Hex(file) == result.sha256 }.getOrDefault(false)
    }

    /** Un tamaño en texto corto (`512 B`, `3.2 MB`, `1.1 GB`: el mismo formato que la caché). */
    fun formatSize(bytes: Long): String = formatCacheSize(bytes)
}

/**
 * La seguridad de lo que se instala: lo que se rechaza antes siquiera
 * de mirar la coincidencia. El resto (rutas dentro del ZIP, enlaces,
 * tamaños, exactamente una carpeta `romfs`) ya lo impone [ModImport] al
 * descomprimir: aquí solo se rechaza lo que el resultado mismo trae
 * mal. Nada de esto ejecuta nada: son comprobaciones de texto.
 */
object ModSearchSafety {

    /**
     * Por qué un resultado NO se puede instalar, o null si pasa. Las
     * razones son claves legibles por máquina (`no_hash`, `bad_url`,
     * `no_origin`): la pantalla les pone el texto.
     */
    fun rejectionReason(result: ModSearchResult): String? {
        if (result.sha256.isEmpty() || !ProfileUpdate.isSha256Hex(result.sha256)) return "no_hash"
        if (result.originUrl.isEmpty()) return "no_origin"
        if (!ProfileUpdate.isHttpsOrigin(result.originUrl)) return "bad_url"
        if (result.downloadUrl.isNotEmpty() && !ProfileUpdate.isHttpsOrigin(result.downloadUrl)) return "bad_url"
        return null
    }

    /**
     * Si el resultado se puede instalar: pasa la seguridad, la
     * coincidencia es [ModMatch.VERIFIED] y el archivo descargado
     * verifica. Cada fallo tiene su razón; instalar exige los tres.
     */
    fun canInstall(match: ModMatch, downloadVerified: Boolean, result: ModSearchResult): Boolean {
        if (rejectionReason(result) != null) return false
        if (match != ModMatch.VERIFIED) return false
        return downloadVerified
    }
}

/** Una búsqueda que se hizo (para el historial). */
data class ModSearchEntry(
    val at: Long,
    val source: ModSourceId,
    val titleId: String,
    val resultCount: Int,
)

/** Cómo terminó una instalación. */
enum class ModInstallStatus(val key: String) {
    /** El jugador aceptó el elemento (todavía no se instaló el archivo). */
    ACCEPTED("accepted"),
    /** El archivo verificado se instaló en la capa de mod. */
    INSTALLED("installed"),
    /** La traducción se desinstaló (la capa se quitó). */
    UNINSTALLED("uninstalled"),
    /** Se restauró el original (la capa se apagó: los archivos del juego nunca se tocaron). */
    RESTORED("restored");

    companion object {
        fun fromKey(key: String): ModInstallStatus =
            values().firstOrNull { it.key == key } ?: ACCEPTED
    }
}

/**
 * Una instalación (o aceptación) en el historial: el resultado, cuándo
 * se aceptó, el archivo que se instaló (nombre y hash), su estado y la
 * nota de la copia de seguridad (qué original se conserva y dónde).
 */
data class ModInstallRecord(
    val result: ModSearchResult,
    val acceptedAt: Long,
    /** El nombre del archivo ZIP instalado (vacío = aceptado pero todavía sin archivo). */
    val zipName: String = "",
    /** El SHA-256 del archivo instalado (vacío = todavía sin archivo). */
    val zipSha256: String = "",
    val status: ModInstallStatus = ModInstallStatus.ACCEPTED,
    val installedAt: Long = 0L,
    val endedAt: Long = 0L,
    /** Qué se conserva para deshacer: con la capa de mod, el original nunca se tocó. */
    val backupNote: String = "",
)

/** El historial consultable: búsquedas e instalaciones, por juego. */
data class ModSearchHistory(
    val searches: List<ModSearchEntry> = emptyList(),
    val installs: List<ModInstallRecord> = emptyList(),
    /** Los resultados de la última búsqueda de cada juego (como mucho [ModSearch.MAX_RESULTS_KEPT]). */
    val lastResults: Map<String, List<ModSearchResult>> = emptyMap(),
)

/**
 * El historial en memoria, con su JSON (el mismo patrón que
 * [CompatTestStore]): un objeto con búsquedas, instalaciones y últimos
 * resultados por Title ID. Un JSON entero que no se entiende se lee
 * como vacío; una entrada rota se salta sin tumbar a las demás. Se
 * guardan como mucho las 20 últimas búsquedas y las 20 últimas
 * instalaciones: el historial es consultable, no un registro infinito.
 */
class ModSearchHistoryStore {

    private val searches = ArrayList<ModSearchEntry>()
    private val installs = ArrayList<ModInstallRecord>()
    private val lastResults = HashMap<String, ArrayList<ModSearchResult>>()

    fun history(): ModSearchHistory = ModSearchHistory(
        searches = searches.sortedByDescending { it.at },
        installs = installs.sortedByDescending { it.acceptedAt },
        lastResults = lastResults.mapValues { it.value.toList() },
    )

    fun lastSearchAt(titleId: String): Long =
        searches.filter { it.titleId == titleId }.maxOfOrNull { it.at } ?: 0L

    fun lastResultsFor(titleId: String): List<ModSearchResult> =
        lastResults[titleId]?.toList() ?: emptyList()

    fun putSearch(entry: ModSearchEntry, results: List<ModSearchResult>) {
        if (entry.titleId.isEmpty()) return
        searches += entry
        val kept = searches.sortedByDescending { it.at }.take(MAX_KEPT)
        searches.clear()
        searches += kept
        val capped = results.take(ModSearch.MAX_RESULTS_KEPT)
        lastResults[entry.titleId] = ArrayList(capped)
    }

    fun putInstall(record: ModInstallRecord) {
        if (record.result.titleId.isEmpty()) return
        installs.removeAll { it.result.id == record.result.id }
        installs += record
        val kept = installs.sortedByDescending { it.acceptedAt }.take(MAX_KEPT)
        installs.clear()
        installs += kept
    }

    fun updateInstall(resultId: String, status: ModInstallStatus, at: Long): ModInstallRecord? {
        val index = installs.indexOfFirst { it.result.id == resultId }
        if (index == -1) return null
        val updated = installs[index].copy(status = status, endedAt = at)
        installs[index] = updated
        return updated
    }

    /**
     * Marca una aceptación como instalada, con el archivo que se
     * instaló y cuándo (Fase 7b: la instalación solo se anota cuando
     * la importación terminó bien; antes quedaba anotada antes de
     * importar). Null cuando ese resultado no está en el historial.
     */
    fun markInstalled(resultId: String, zipName: String, zipSha256: String, at: Long): ModInstallRecord? {
        val index = installs.indexOfFirst { it.result.id == resultId }
        if (index == -1) return null
        val updated = installs[index].copy(
            status = ModInstallStatus.INSTALLED,
            zipName = zipName,
            zipSha256 = zipSha256,
            installedAt = at,
            endedAt = at,
        )
        installs[index] = updated
        return updated
    }

    fun clear() {
        searches.clear()
        installs.clear()
        lastResults.clear()
    }

    fun load(jsonString: String) {
        searches.clear()
        installs.clear()
        lastResults.clear()
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return
        root.optJSONArray("searches")?.let { array ->
            for (i in 0 until array.length()) {
                val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
                val source = ModSourceId.fromKey(item.optString("source")) ?: continue
                val titleId = ModSearch.normalizeTitleId(item.optString("titleId"))
                if (titleId.isEmpty()) continue
                searches += ModSearchEntry(
                    at = item.optLong("at", 0L),
                    source = source,
                    titleId = titleId,
                    resultCount = item.optInt("resultCount", 0),
                )
            }
        }
        root.optJSONArray("installs")?.let { array ->
            for (i in 0 until array.length()) {
                val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
                val result = item.optJSONObject("result")?.let { ModSearchResultJson.decodeObject(it) } ?: continue
                installs += ModInstallRecord(
                    result = result,
                    acceptedAt = item.optLong("acceptedAt", 0L),
                    zipName = item.optString("zipName"),
                    zipSha256 = item.optString("zipSha256"),
                    status = ModInstallStatus.fromKey(item.optString("status")),
                    installedAt = item.optLong("installedAt", 0L),
                    endedAt = item.optLong("endedAt", 0L),
                    backupNote = item.optString("backupNote"),
                )
            }
        }
        root.optJSONObject("lastResults")?.let { byGame ->
            for (key in byGame.keys()) {
                val array = runCatching { byGame.getJSONArray(key) }.getOrNull() ?: continue
                val list = ArrayList<ModSearchResult>()
                for (i in 0 until array.length()) {
                    val item = runCatching { array.getJSONObject(i) }.getOrNull() ?: continue
                    ModSearchResultJson.decodeObject(item)?.let { list += it }
                }
                if (list.isNotEmpty()) lastResults[key] = list
            }
        }
    }

    fun toJson(): String {
        val searchesArray = JSONArray()
        for (entry in searches) {
            searchesArray.put(JSONObject().apply {
                put("at", entry.at)
                put("source", entry.source.name)
                put("titleId", entry.titleId)
                put("resultCount", entry.resultCount)
            })
        }
        val installsArray = JSONArray()
        for (record in installs) {
            installsArray.put(JSONObject().apply {
                put("result", JSONObject(ModSearchResultJson.encode(record.result)))
                put("acceptedAt", record.acceptedAt)
                put("zipName", record.zipName)
                put("zipSha256", record.zipSha256)
                put("status", record.status.key)
                put("installedAt", record.installedAt)
                put("endedAt", record.endedAt)
                put("backupNote", record.backupNote)
            })
        }
        val resultsObject = JSONObject()
        for ((titleId, results) in lastResults) {
            val array = JSONArray()
            for (result in results) array.put(JSONObject(ModSearchResultJson.encode(result)))
            resultsObject.put(titleId, array)
        }
        return JSONObject().apply {
            put("searches", searchesArray)
            put("installs", installsArray)
            put("lastResults", resultsObject)
        }.toString()
    }

    companion object {
        const val MAX_KEPT = 20
    }
}
