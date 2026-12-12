package com.nx.android.domain

/**
 * El asistente de firmware propio de KYVREN (Sistema Dual Fase 4).
 *
 * Algunos juegos leen las fuentes compartidas de la consola y sin ellas
 * fallan al arrancar. La salida legal es una sola: el jugador vuelca el
 * firmware de SU propia consola, lo importa aquí como zip (los .nca del
 * sistema) y al preparar el juego el porter extrae solo los títulos del
 * sistema que ese juego pide (`extract_sysdata`, `DM_SYSDATA` en el
 * paquete). KYVREN nunca descarga firmware, no lo trae en la app y no lo
 * comparte: sin volcado propio, el juego sigue con el sustituto del host
 * y la preparación lo dice en el registro.
 *
 * Casos conocidos: solo los que el repo prueba. De los 205 perfiles de la
 * rama, dos declaran `sysdata` en su android.tsv (verificado 2026-12-12):
 * Link's Awakening pide las cinco fuentes compartidas y Kirby's Return to
 * Dream Land Deluxe dos; en ambos, sin la fuente estándar el juego usa un
 * nulo al buscar el glifo U+25A1 y crashea al arrancar. La misma tabla vive
 * en el porter (`porter/universal_learn.py`, KNOWN_SYSDATA), que es quien
 * extrae; si el jugador importó un perfil, su fila sysdata manda sobre
 * esta tabla. Este archivo es el lado puro de la app: qué hay instalado,
 * qué le falta al juego elegido y los textos en español. Sin Android ni
 * archivos: las pruebas corren en la JVM.
 */
object FirmwareAssistant {

    /** Un título del sistema que un juego pide, con su nombre legible. */
    data class SystemTitle(val id: String, val name: String)

    /** Un juego que necesita datos del sistema, con la evidencia del repo. */
    data class KnownGame(
        val titleId: String,
        val name: String,
        val needs: List<SystemTitle>,
        val withoutIt: String,
    )

    private val fontStandard = SystemTitle("0100000000000811", "fuente estándar")
    private val fontExtension = SystemTitle("0100000000000810", "fuente de botones")
    private val fontChineseSimplified =
        SystemTitle("0100000000000814", "fuente china simplificada")
    private val fontChineseTraditional =
        SystemTitle("0100000000000813", "fuente china tradicional")
    private val fontKorean = SystemTitle("0100000000000812", "fuente coreana")

    val KNOWN: List<KnownGame> = listOf(
        KnownGame(
            titleId = "01006BB00C6F0000",
            name = "The Legend of Zelda: Link's Awakening",
            needs = listOf(
                fontStandard, fontExtension, fontChineseSimplified,
                fontChineseTraditional, fontKorean,
            ),
            withoutIt = "sin las fuentes de tu consola crashea al arrancar " +
                "(la fuente de Android no tiene un glifo que busca al inicio)",
        ),
        KnownGame(
            titleId = "01006B601380E000",
            name = "Kirby's Return to Dream Land Deluxe",
            needs = listOf(fontStandard, fontExtension),
            withoutIt = "sin las fuentes de tu consola crashea al arrancar " +
                "(la fuente de Android no tiene un glifo que busca al inicio)",
        ),
    )

    fun knownFor(titleId: String): KnownGame? =
        KNOWN.firstOrNull { it.titleId.equals(titleId, ignoreCase = true) }

    const val TITLE = "Firmware de tu consola"

    /** El texto legal, claro y antes de importar nada. */
    const val LEGAL: String =
        "Solo el firmware volcado de tu propia consola: KYVREN nunca lo " +
            "descarga, no lo trae en la app y no lo comparte. Se guarda en " +
            "la carpeta privada de KYVREN y al preparar un juego se extraen " +
            "solo las fuentes que ese juego pide."

    /**
     * La descripción de la tarjeta en Configuración: qué hay instalado y,
     * de los juegos de la biblioteca, cuáles piden firmware y si ya está
     * cubierto o falta importar y volver a preparar.
     */
    fun description(importedName: String, libraryTitleIds: Collection<String>): String {
        val present = KNOWN.filter { game ->
            libraryTitleIds.any { it.equals(game.titleId, ignoreCase = true) }
        }
        val state = if (importedName.isBlank()) {
            "Todavía no importaste el firmware de tu consola. Es opcional: " +
                "solo lo piden algunos juegos, para sus fuentes del sistema."
        } else {
            "Importado: $importedName. Al preparar un juego que lo pide, " +
                "KYVREN extrae de ahí solo las fuentes que necesita; si el " +
                "juego ya estaba preparado sin firmware, volvé a prepararlo."
        }
        val games = when {
            present.isEmpty() ->
                "Ningún juego de tu biblioteca lo pide por ahora. Casos " +
                    "conocidos: " + KNOWN.joinToString(", ") { it.name } + "."
            importedName.isBlank() ->
                "En tu biblioteca lo pide: " +
                    present.joinToString(", ") { "${it.name} (${it.withoutIt})" } + "."
            else ->
                "En tu biblioteca lo pide: " +
                    present.joinToString(", ") { it.name } +
                    ". Con el firmware importado quedan cubiertos al preparar."
        }
        return "$state $games $LEGAL"
    }

    /**
     * La línea del detalle de un juego conocido: qué pide y si falta.
     * Null para cualquier otro juego: no se inventa necesidad.
     */
    fun gameLine(titleId: String, importedName: String): String? {
        val game = knownFor(titleId) ?: return null
        val needs = game.needs.joinToString(", ") { it.name }
        return if (importedName.isBlank()) {
            "Este juego pide las fuentes del sistema de tu consola ($needs): " +
                "${game.withoutIt}. Importá el firmware volcado de tu consola " +
                "en Configuración y volvé a prepararlo. KYVREN nunca descarga firmware."
        } else {
            "Este juego usa las fuentes del sistema de tu consola ($needs), " +
                "extraídas de tu firmware importado ($importedName) al prepararlo. " +
                "Si lo preparaste antes de importarlo, volvé a prepararlo."
        }
    }
}
