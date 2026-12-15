package com.nx.android.feature.kyvren

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.agent.runtime.AgentModelStore
import com.nx.android.data.AssistantFixClient
import com.nx.android.data.StubFixStore
import com.nx.android.data.drivers.DriverCatalog
import com.nx.android.data.drivers.Drivers
import com.nx.android.domain.drivers.Driver
import com.nx.android.domain.drivers.DriverRelease
import com.nx.android.domain.StubFix
import com.nx.android.app.AppActions
import com.nx.android.app.AudioResumeDialog
import com.nx.android.app.AudioResumeOffer
import com.nx.android.app.CrashDialog
import com.nx.android.app.CrashReport
import com.nx.android.appstate.EnvBuildState
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.OnboardingState
import com.nx.android.appstate.PortState
import com.nx.android.core.ui.components.rememberGameIcon
import com.nx.android.data.AppLocale
import com.nx.android.data.GameLog
import com.nx.android.data.LogBundle
import com.nx.android.data.PrefsStore
import com.nx.android.data.SaveShare
import com.nx.android.data.StorageVolumes
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameEntry
import com.nx.android.domain.GameFolderScanner
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GameStatus
import com.nx.android.domain.ContainerSpace
import com.nx.android.domain.KvpkLibrary
import com.nx.android.domain.KyvrenAchievements
import com.nx.android.domain.MountCache
import com.nx.android.domain.MountFile
import com.nx.android.domain.MountLaunchGuard
import com.nx.android.domain.MountLibrary
import com.nx.android.domain.Ported
import com.nx.android.domain.PreparedNotice
import com.nx.android.domain.PreparedPackReuse
import com.nx.android.domain.AppliedRecovery
import com.nx.android.domain.FirmwareAssistant
import com.nx.android.domain.TurboMode
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.porting.PortPhase
import com.nx.android.feature.filepicker.FilePickerScreen
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * KYVREN: la interfaz de consola moderna (negro y rojo, en horizontal) que Edward aprobó,
 * fiel a su referencia: barra superior con logo, KYVREN, hora, wifi, batería y avatar; menú
 * lateral de seis opciones sin Emuladores con la pastilla roja brillante; juego destacado
 * grande con borde rojo y botón Jugar; fila de portadas; Juegos Recientes. Sin pie de
 * leyendas A/B: Edward lo pidió fuera (2026-12-12); la navegación no cambia.
 *
 * No es decorado: consume la misma biblioteca y el mismo motor que Switch One (LibraryState,
 * PortService por AppActions, Player por onRun) y todo juego que agrega o rehace va por la
 * ruta universal sin perfil. Las portadas salen de los propios juegos (icon.png del paquete);
 * sin paquete, una portada propia dibujada con degradado y la inicial. Ningún arte de terceros.
 *
 * Las cadenas de esta pantalla van en español en el código: KYVREN nace en español y así no se
 * mueven los conteos guardados de strings.xml compartidos.
 */

private val KyvBlack = Color(0xFF050505)
private val KyvPanel = Color(0xFF101014)
private val KyvRed = Color(0xFFE30613)
private val KyvRedDark = Color(0xFF8F000C)
private val KyvWhite = Color(0xFFFFFFFF)
private val KyvMuted = Color(0xFFB9B9C4)

private enum class KyvSection(val label: String, val icon: ImageVector) {
    INICIO("Inicio", Icons.Filled.Home),
    JUEGOS("Juegos", Icons.Filled.SportsEsports),
    FAVORITOS("Favoritos", Icons.Filled.Star),
    HISTORIAL("Historial", Icons.Filled.History),
    LOGROS("Logros", Icons.Filled.EmojiEvents),
    CONFIGURACION("Configuración", Icons.Filled.Settings),
}

/** Un trabajo de preparación en la cola de KYVREN (montaje o clásico). */
private data class KyvPrepareJob(
    /** Clave estable: mount.key/titleId en mayúsculas, nunca la GameEntry. */
    val key: String,
    val name: String,
    val titleId: String,
    val basePath: String,
    /** Ruta del dump base a montar, o null para el paquete clásico. */
    val mountPath: String?,
    /** Edward lo tocó: va al frente, auto-lanza si [autoLaunch] y su fallo se dice. */
    val tapped: Boolean,
    val autoLaunch: Boolean,
    /** Convertir un clásico ya preparado: conservar su RomFS extraído como respaldo hasta verificar el montaje. */
    val keepExtracted: Boolean = false,
    /** Paquete comprimido propio (KVPK): clásico + romfs.kvpk verificado, el ahorro recomendado. Nunca junto a [mountPath]. */
    val romfsKvpk: Boolean = false,
    /** Clásico medido antes de comprimir, para decir los GB recuperados exactos al terminar. */
    val classicBytesBefore: Long = 0,
) {
    val mount: Boolean get() = mountPath != null
}

/** El fallo de una preparación que Edward tocó (o que tocó para ver en su tarjeta). */
private data class KyvPrepareError(
    val key: String,
    val name: String,
    val titleId: String,
    val basePath: String,
    val mountPath: String?,
    val autoLaunch: Boolean,
    val reason: String,
    val entry: GameEntry?,
    /** Reintentar conserva el modo: un fallo comprimiendo no reintenta clásico en silencio. */
    val romfsKvpk: Boolean = false,
    val classicBytesBefore: Long = 0,
    /** Lo frenó el vigilante térmico: el diálogo ofrece «Ignorar y seguir». */
    val thermal: Boolean = false,
)

/** Estado de preparación visible en grilla, Inicio y detalle. */
private enum class KyvPrepareState { PREPARING, QUEUED, FAILED }

/** Pulido del montaje: clásico que quedó, verificación y oferta, para el detalle. */
private data class KyvMountDetailInfo(
    val classicBytes: Long,
    val mountVerified: Boolean,
    val mountAvailable: Boolean,
    /** El comprimido del paquete (KVPK) medido en IO, con su tamaño real. */
    val kvpk: KvpkLibrary.Info = KvpkLibrary.NONE,
)

/** La clave de cola de una tarjeta: mount.key/titleId en mayúsculas. */
private fun kyvPrepareKey(entry: GameEntry): String =
    (entry.mount?.appTitleId ?: entry.mount?.key ?: entry.titleId).uppercase()

@Composable
fun KyvrenRoot(
    prefs: PrefsStore,
    locale: AppLocale,
    library: LibraryState,
    port: PortState,
    onboarding: OnboardingState,
    environmentSetup: EnvironmentSetup,
    envBuild: EnvBuildState,
    actions: AppActions,
    assistantModels: AgentModelStore,
    assistant: AssistantFixClient,
    // El fallo del último juego y la oferta de reanudar: MainActivity los
    // detecta al volver de :play; sin pasarlos aquí, en KYVREN el juego se
    // cerraba y la biblioteca no decía nada (la recuperación se aplicaba en
    // silencio y el diálogo solo existía en la cara Switch One).
    crash: CrashReport? = null,
    onCrashHandled: () -> Unit = {},
    bootRecovery: AppliedRecovery? = null,
    onUndoBootRecovery: () -> Unit = {},
    audioResumeOffer: AudioResumeOffer? = null,
    onAudioResumeOfferHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { KyvrenStore(context) }
    var section by remember { mutableStateOf(KyvSection.INICIO) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var pickerReq by remember { mutableStateOf<PickerRequest?>(null) }
    var detail by remember { mutableStateOf<GameEntry?>(null) }
    var confirmAdd by remember { mutableStateOf<File?>(null) }
    var setupDone by remember { mutableStateOf(prefs.bool(PrefsStore.OB_COMPLETED)) }
    var mountScanning by remember { mutableStateOf(false) }
    var mountNotice by remember { mutableStateOf<GameEntry?>(null) }
    // Fase 7: paquete ya montado cuyo archivo original se movió.
    var preparedMountNotice by remember { mutableStateOf<GameEntry?>(null) }
    // Cola de preparación en segundo plano (métrica carpeta→tocar→jugar):
    // secuencial sobre el mismo PortService, keyeada por mount.key/titleId
    // en mayúsculas porque al terminar, visible() oculta la entrada de
    // montaje y la GameEntry deja de existir como tal.
    var prepareQueue by remember { mutableStateOf<List<KyvPrepareJob>>(emptyList()) }
    var currentPrepare by remember { mutableStateOf<KyvPrepareJob?>(null) }
    var currentPrepareSeenRunning by remember { mutableStateOf(false) }
    var failedPrepares by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var prepareError by remember { mutableStateOf<KyvPrepareError?>(null) }
    var queuePausedReason by remember { mutableStateOf<String?>(null) }
    // Limpieza de temporales al abrir: ninguna preparación arranca hasta
    // que termina (o se salta porque ya hay un port corriendo), así nunca
    // se borra el .partial de un trabajo recién empezado.
    var partialCleanupDone by remember { mutableStateOf(false) }
    // Paquetes sin sello ya intentados adoptar en esta sesión: un
    // REPREPARE sin sello no se re-verifica en cada encolado.
    val adoptAttempted = remember { mutableSetOf<String>() }
    // Aviso de sin-espacio ya dado por trabajo de fondo: la cola espera y
    // reintenta sola sin toasts en bucle.
    var spaceToastedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Vigilante anti-congelamiento: motivo de su cancelación, escrito
    // ANTES de cancelar para distinguirla de la de Edward (la rama
    // CANCELLED descarta motivos) y que el trabajo quede fallido con
    // motivo, sin re-encolarse solo en bucle.
    var watchdogCancelReason by remember {
        mutableStateOf<Triple<String, String, Boolean>?>(null)
    }
    // Edward eligió «Ignorar y seguir» ante el aviso térmico: en esta
    // sesión el vigilante ya no cancela por calor (el de espacio sí,
    // siempre). Al cerrar la app vuelve la protección.
    var ignoreThermal by remember { mutableStateOf(false) }
    var queuePauseOverride by remember { mutableStateOf(false) }
    var queuePauseCanOverride by remember { mutableStateOf(false) }
    var autoScanStarted by remember { mutableStateOf(false) }
    // Error de entorno ya cerrado por Edward: no reabre la pantalla de
    // primer uso encima de la biblioteca en cada recomposición.
    var envErrorDismissed by remember { mutableStateOf<String?>(null) }
    // Blindaje de lanzamiento: montaje que se sabe que falla en el host y
    // sin paquete clásico de respaldo; se avisa en vez de lanzar a negro.
    var mountFailureNotice by remember {
        mutableStateOf<Pair<GameEntry, MountLaunchGuard.Failure>?>(null)
    }
    // Pulido del montaje: clásico preparado con original montable en la
    // carpeta. Jugar ofrece montado primero (preferido) y el clásico como
    // respaldo visible; nunca convierte ni borra en silencio.
    var mountOffer by remember { mutableStateOf<GameEntry?>(null) }
    // Paquete comprimido (KVPK) que se sabe que falla y sin respaldo
    // clásico: motivo exacto y salidas, nunca pantalla negra.
    var kvpkFailureNotice by remember {
        mutableStateOf<Pair<GameEntry, String>?>(null)
    }
    // Confirmación clara antes de comprimir (qué se conserva, cuánto se
    // espera recuperar y que nada se borra si la verificación falla).
    var compressConfirm by remember { mutableStateOf<GameEntry?>(null) }
    // Fase 4: oferta de respaldar el original fuera del teléfono, solo con
    // el contenedor verificado. El destino lo elige Edward con el selector
    // del sistema (SAF): disco externo, tarjeta u otra carpeta. La copia
    // se verifica byte a byte y recién ahí se ofrece borrar el original,
    // con otra confirmación. Sin verificación no se borra nada.
    var backupEntry by remember { mutableStateOf<GameEntry?>(null) }
    var backupProgress by remember { mutableStateOf<String?>(null) }
    var backupDeleteConfirm by remember {
        mutableStateOf<Pair<GameEntry, List<File>>?>(null)
    }
    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        val entry = backupEntry
        if (treeUri == null || entry == null) {
            backupProgress = null
            if (entry != null) {
                actions.onToast("Respaldo cancelado: tu archivo original queda como estaba")
            }
        } else {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            backupProgress = "Verificando el contenedor antes de copiar…"
            scope.launch {
                val hostPath = File(
                    context.filesDir,
                    "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
                ).absolutePath
                val ready = withContext(Dispatchers.IO) {
                    ContainerSpace.containerVerified(entry, hostPath) &&
                        ContainerSpace.originals(entry).isNotEmpty()
                }
                if (!ready) {
                    backupProgress = null
                    backupEntry = null
                    actions.onToast(
                        "Todavía no respaldo el original: el contenedor no " +
                            "está verificado o el original ya no está"
                    )
                    return@launch
                }
                val originals = withContext(Dispatchers.IO) {
                    ContainerSpace.originals(entry)
                }
                val result = withContext(Dispatchers.IO) {
                    OriginalBackup.copyToTree(context, treeUri, originals) {
                        done, total, name ->
                        backupProgress = "Respaldando $name: " +
                            "${PreparedNotice.formatBytes(done)} de " +
                            PreparedNotice.formatBytes(total)
                    }
                }
                backupProgress = null
                backupEntry = null
                when {
                    result.allVerified -> backupDeleteConfirm =
                        entry to result.verified
                    result.verified.isNotEmpty() -> {
                        actions.onToast(
                            "Respaldo parcial: solo te ofrezco borrar los " +
                                "verificados. Falló: " +
                                result.failed.joinToString(", ") { it.first.name }
                        )
                        backupDeleteConfirm = entry to result.verified
                    }
                    else -> actions.onToast(
                        "No se pudo respaldar: " +
                            (result.failed.firstOrNull()?.second
                                ?: "motivo no registrado") +
                            ". Tu original queda como estaba"
                    )
                }
            }
        }
    }
    val mountIconDir = remember { store.mountIconDir() }

    // Modo Montaje (Fase 2): los juegos de la carpeta elegida, identificados
    // desde su NCA de control, conviven con la biblioteca preparada. La
    // primera vez se preparan en segundo plano; después entran directo. Un
    // juego ya preparado no se duplica: su tarjeta preparada es la que juega.
    val preparedIds = library.games
        .filter { library.statusOf(it) == GameStatus.DONE }
        .map { it.titleId }.toSet()
    val mountGames = MountLibrary.visible(store.mountEntries, preparedIds).map { entry ->
        GameEntry(
            titleId = entry.appTitleId ?: entry.key,
            pack = null,
            work = null,
            sourcePath = entry.mainFile?.path,
            mount = entry.copy(
                icon = entry.icon?.let { File(mountIconDir, it).absolutePath }
            ),
        )
    }
    // Un juego que está en la biblioteca sin preparar (p. ej. Ori, que no
    // se pudo preparar) y también en la carpeta elegida comparte clave con
    // su entrada de montaje: las listas con clave de Compose crashean con
    // claves duplicadas al componer. La entrada de montaje gana sobre la
    // sin preparar (es la que puede jugar); la preparada ya ganó arriba vía
    // visible(). distinctBy es el seguro final ante cualquier otra
    // duplicación (dos entradas de biblioteca con el mismo title ID).
    // Las claves de montaje van en mayúsculas y el titleId de biblioteca
    // puede venir en minúsculas: comparar sin normalizar dejaba el mismo
    // juego dos veces (sin preparar + montaje). Los importados se
    // identifican por ruta y esa sí distingue mayúsculas.
    val mountKeys = mountGames.map { it.key.uppercase() }.toSet()
    // Pulido del montaje: un juego ya preparado conserva su entrada de
    // carpeta adjunta (visible() la oculta como tarjeta aparte), así el
    // detalle y Jugar saben que el original está y que el montado es el
    // camino preferido con el clásico de respaldo visible. La tarjeta
    // sigue siendo una sola y el paquete preparado manda en nombre/icono.
    val mountByTitle = store.mountEntries
        .mapNotNull { entry -> entry.appTitleId?.uppercase()?.let { it to entry } }
        .toMap()
    val libraryGames = library.games.map { entry ->
        val mount = mountByTitle[entry.titleId.uppercase()]
        if (entry.mount == null && mount != null && !entry.isImported) {
            entry.copy(mount = mount.copy(
                icon = mount.icon?.let { File(mountIconDir, it).absolutePath }
            ))
        } else entry
    }
    val games = (libraryGames.filter {
        library.statusOf(it) == GameStatus.DONE || it.key.uppercase() !in mountKeys
    } + mountGames).distinctBy { if (it.isImported) it.key else it.key.uppercase() }
    val mountMissing = remember(store.mountFiles) {
        MountLibrary.missingKeys(store.mountEntries) { File(it).isFile }
    }
    val selected = games.firstOrNull { it.key == selectedKey }
        ?: games.firstOrNull { library.statusOf(it) == GameStatus.DONE }
        ?: games.firstOrNull()
    val prepareStates: Map<String, KyvPrepareState> = buildMap {
        failedPrepares.keys.forEach { put(it, KyvPrepareState.FAILED) }
        prepareQueue.forEach { put(it.key, KyvPrepareState.QUEUED) }
        currentPrepare?.let { put(it.key, KyvPrepareState.PREPARING) }
    }
    // Aviso de carpeta una sola vez tras entrar, solo si nunca eligió una y
    // no lo cerró antes: quien ya completó el primer uso no es molestado
    // en cada apertura.
    val showFolderPrompt = setupDone && store.mountFolder.isBlank() &&
        !store.folderPromptDismissed && !envBuild.running && envBuild.error.isEmpty()

    // ---- Cola de preparación: fondo secuencial, tocado al frente ----
    // Decisión de frente de cola: si hay un juego de fondo en curso y Edward
    // toca otro, el de fondo TERMINA y el tocado va primero en la cola. No
    // se cancela el trabajo en curso: matar el porter a mitad de camino
    // desperdicia lo hecho, puede dejar el paquete a medias y el tocado
    // igual esperaría el cierre del proceso. Si el tocado es el que ya se
    // está preparando de fondo, se promueve: auto-lanza al terminar y su
    // fallo se dice en diálogo, como si lo hubiera tocado desde el inicio.

    /** Por qué no se puede preparar ahora ("storage"/"env"/"keys"), o null si se puede. */
    fun prepareBlockedReason(): String? = when {
        !actions.storageOk() -> "storage"
        !environmentSetup.ready -> "env"
        prefs.keys.isBlank() -> "keys"
        else -> null
    }

    fun toastPrepareBlocked(reason: String) {
        when (reason) {
            "storage" -> {
                actions.onToast("KYVREN necesita acceso a tus archivos para leer el juego")
                actions.onAskStorage()
            }
            "env" -> actions.onToast("Primero hay que preparar el entorno en Configuración")
            else -> actions.onToast("Primero elegí tu prod.keys en Configuración")
        }
    }

    /**
     * Respeto térmico/batería entre juegos de fondo: batería baja sin cargar
     * o térmico severo pausan la cola (nunca interrumpen el trabajo en
     * curso; un juego que Edward tocó no se pausa). Solo API estándar y con
     * runCatching: en EMUI el estado térmico puede venir siempre en NONE o
     * no actualizarse, y en ese caso este chequeo simplemente no pausa.
     */
    fun queuePauseCheck(): String? = runCatching {
        val battery = context.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        if (percent in 0..15 && !charging) {
            return@runCatching "Batería baja ($percent%) sin cargar: cola en pausa."
        }
        if (!ignoreThermal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val thermal = power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
                return@runCatching "Teléfono muy caliente: cola en pausa hasta que enfríe."
            }
        }
        null
    }.getOrNull()

    /** El motivo real disponible de un fallo: etapa y últimas líneas del registro. */
    fun prepareFailureReason(): String {
        val tail = port.log.map { it.trim() }.filter { it.isNotBlank() }.takeLast(4)
        return buildString {
            if (port.stageName.isNotBlank()) append("Se detuvo en: ${port.stageName}.\n")
            if (tail.isNotEmpty()) append(tail.joinToString("\n"))
            else append("El motor no dejó un motivo en el registro.")
        }
    }

    /** GB con un decimal en español, para el aviso de espacio. */
    fun formatGb(bytes: Long): String =
        String.format(Locale.forLanguageTag("es"), "%.1f GB", bytes / 1073741824.0)

    /**
     * Guarda de espacio antes de preparar: StatFs sobre el volumen de
     * trabajo/paquetes internos y estimación dump base + 1,5 GB
     * ([PreparedPackReuse.neededBytes]), igual repreparando con paquete
     * existente (el viejo convive con la extracción nueva hasta verificar).
     * Devuelve (libres, necesarios) si no alcanza, o null si alcanza o si
     * el volumen no se pudo medir (ahí manda el chequeo del propio porter,
     * que sí conoce su destino exacto).
     */
    fun spaceBlock(job: KyvPrepareJob): Pair<Long, Long>? {
        val baseBytes = runCatching {
            File(job.basePath).takeIf { it.isFile }?.length() ?: 0L
        }.getOrDefault(0L)
        val needed = PreparedPackReuse.neededBytes(baseBytes)
        val dirs = listOfNotNull(
            runCatching { library.workRoot() }.getOrNull(),
            runCatching { library.internalPortsDir() }.getOrNull(),
            context.filesDir,
        ).distinctBy { it.absolutePath }
        var free: Long? = null
        for (candidate in dirs) {
            var dir: File? = candidate
            while (dir != null && !dir.isDirectory) dir = dir.parentFile
            val available = dir?.let {
                runCatching { StatFs(it.absolutePath).availableBytes }.getOrNull()
            } ?: continue
            free = free?.let { minOf(it, available) } ?: available
        }
        val available = free ?: return null
        return if (available < needed) available to needed else null
    }

    fun spaceBlockMessage(job: KyvPrepareJob, free: Long, needed: Long): String =
        "Sin espacio para preparar ${job.name}: quedan ${formatGb(free)} libres " +
            "y hacen falta unos ${formatGb(needed)} (el juego + 1,5 GB de margen). " +
            "Liberá espacio y reintentá: tu paquete y tus guardados quedan como están."

    /** Espacio libre del volumen de trabajo (el menor de los destinos), o null si no se mide. */
    fun freeBytesNow(): Long? {
        val dirs = listOfNotNull(
            runCatching { library.workRoot() }.getOrNull(),
            runCatching { library.internalPortsDir() }.getOrNull(),
            context.filesDir,
        ).distinctBy { it.absolutePath }
        var free: Long? = null
        for (candidate in dirs) {
            var dir: File? = candidate
            while (dir != null && !dir.isDirectory) dir = dir.parentFile
            val available = dir?.let {
                runCatching { StatFs(it.absolutePath).availableBytes }.getOrNull()
            } ?: continue
            free = free?.let { minOf(it, available) } ?: available
        }
        return free
    }

    /** Térmico severo del sistema; en EMUI puede venir siempre NONE y no disparar nunca. */
    fun thermalSevere(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching false
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        (power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >=
            PowerManager.THERMAL_STATUS_SEVERE
    }.getOrDefault(false)

    /**
     * Térmico crítico: el escalón anterior a que el propio teléfono se
     * proteja reiniciándose (Kimetsu 2026-12-15: «Ignorar y seguir» en
     * SEVERE dejó la etapa pesada a máxima carga y el equipo se reinició
     * solo). Este freno manda incluso con «Ignorar y seguir»: se detiene
     * la preparación y retoma del checkpoint, en vez de perder el teléfono
     * entero a mitad de camino.
     */
    fun thermalCritical(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching false
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        (power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >=
            PowerManager.THERMAL_STATUS_CRITICAL
    }.getOrDefault(false)

    /**
     * Arranca un trabajo, con dos guardas previas que nunca lo pierden ni
     * lo dejan girando: (1) la limpieza de temporales al abrir todavía no
     * terminó: el trabajo vuelve al frente de la cola y sigue solo al
     * terminar; (2) no hay espacio: el de fondo queda al frente con la
     * cola en pausa y un solo aviso (reintenta cada minuto sin toasts en
     * bucle), y el que Edward tocó se dice en el momento y queda marcado
     * para reintentar desde su tarjeta. Devuelve si arrancó de verdad.
     */
    fun startPrepareJob(job: KyvPrepareJob): Boolean {
        if (!partialCleanupDone) {
            if (prepareQueue.none { it.key == job.key }) {
                prepareQueue = listOf(job) + prepareQueue
            }
            queuePausedReason =
                "Limpiando temporales de una preparación interrumpida: la cola sigue sola."
            queuePauseOverride = false
            queuePauseCanOverride = false
            return false
        }
        spaceBlock(job)?.let { (free, needed) ->
            val message = spaceBlockMessage(job, free, needed)
            queuePauseOverride = false
            if (job.tapped) {
                failedPrepares = failedPrepares + (job.key to message)
                actions.onToast(message)
            } else {
                if (prepareQueue.none { it.key == job.key }) {
                    prepareQueue = listOf(job) + prepareQueue
                }
                queuePausedReason = "$message La cola espera sin gastar espacio."
                queuePauseCanOverride = false
                if (job.key !in spaceToastedKeys) {
                    spaceToastedKeys = spaceToastedKeys + job.key
                    actions.onToast(message)
                }
            }
            return false
        }
        spaceToastedKeys = spaceToastedKeys - job.key
        currentPrepare = job
        currentPrepareSeenRunning = false
        failedPrepares = failedPrepares - job.key
        queuePausedReason = null
        queuePauseCanOverride = false
        // En KYVREN todo va por la capa universal: sin perfil, sin porteo.
        val file = File(job.basePath)
        // El modo se pone explícito en cada trabajo: la configuración
        // guardada de un juego comprimido no debe re-comprimir cuando
        // Edward pide volver a clásico, ni un montaje debe heredar KVPK.
        val cfg = library.configOf(file).copy(
            universal = true, touch = true,
            // Montaje directo (pedido de Edward 2026-12-15): el trabajo
            // montado lee rom del archivo original, sin doble espacio.
            // Nunca junto a KVPK/contenedor: un trabajo es montado o
            // contenedor o clásico, y el montaje manda si vinieran los dos.
            mountRomfs = job.mountPath ?: "",
            mountKeepExtracted = job.keepExtracted,
            romfsKvpk = job.romfsKvpk && job.mountPath == null,
        )
        library.setConfig(file, cfg)
        // Arrancar el servicio con la app en segundo plano puede ser
        // rechazado por Android/EMUI: la cola pausa y el trabajo vuelve al
        // frente, en vez de crashear o quedar colgado en «Preparando…».
        var started = true
        runCatching { actions.onStartPort(file, cfg) }.onFailure {
            started = false
            currentPrepare = null
            currentPrepareSeenRunning = false
            prepareQueue = listOf(job) + prepareQueue
            queuePausedReason =
                "No pude arrancar la preparación en segundo plano: abrí KYVREN y sigue."
            queuePauseCanOverride = false
        }
        return started
    }

    /**
     * Title ID (mayúsculas) que YA tienen paquete en disco: los `*-data`
     * de los puertos adoptados por su manifiesto
     * ([PreparedPackReuse.existingPackTitleIds], aunque la biblioteca
     * todavía no los traiga) más los paquetes que la biblioteca ya conoce
     * (importados incluidos). Regla dura: un paquete existente NUNCA se
     * reprepara en la cola de fondo, aunque su veredicto sea REPREPARE o
     * su estado no sea DONE; repreparar es solo la reparación explícita
     * que Edward toca (detalle, comprimir, volver a clásico). De paso, la
     * adopción sella los paquetes viejos sin preparacion.json que
     * verifican enteros.
     */
    fun existingPackIds(): Set<String> {
        val onDisk = runCatching {
            PreparedPackReuse.existingPackTitleIds(
                library.portsDirs(),
                File(context.filesDir, "runtimes"),
                adoptAttempted,
            )
        }.getOrDefault(emptySet())
        val inLibrary = library.games
            .filter { it.pack != null }
            .map { it.titleId.uppercase() }
            .toSet()
        return onDisk + inLibrary
    }

    /** Arranca el siguiente de la cola si no hay nada en curso y no toca pausar. */
    fun startNextPrepare() {
        if (currentPrepare != null || port.running) return
        // Última defensa de persistencia: un trabajo de fondo encolado con
        // una lista vieja (o antes del escaneo) no reprepara un juego que
        // ya tiene paquete en disco, entero o imperfecto: queda como está
        // y solo una reparación tocada por Edward lo rehace. Lo que Edward
        // tocó (comprimir, volver a clásico, reparar) nunca se salta.
        val existing = if (prepareQueue.any { !it.tapped }) {
            existingPackIds()
        } else {
            emptySet()
        }
        val stale = prepareQueue.filter { job ->
            !job.tapped && (job.titleId.uppercase() in existing ||
                job.key.uppercase() in existing)
        }
        if (stale.isNotEmpty()) {
            prepareQueue = prepareQueue - stale.toSet()
            actions.onToast(
                if (stale.size == 1) {
                    "${stale.first().name} ya tiene su paquete en el teléfono: " +
                        "lo dejo como está, sin repreparar"
                } else {
                    "${stale.size} juegos ya tienen su paquete en el teléfono: " +
                        "los dejo como están, sin repreparar"
                }
            )
        }
        val next = prepareQueue.firstOrNull() ?: run {
            queuePausedReason = null
            queuePauseOverride = false
            queuePauseCanOverride = false
            return
        }
        prepareBlockedReason()?.let { blocked ->
            // Sin entorno/claves/archivos la cola espera en silencio: el
            // aviso discreto dice qué falta, sin toasts en bucle.
            queuePausedReason = when (blocked) {
                "storage" -> "Sin acceso a tus archivos la cola espera: dalo en Configuración."
                "env" -> "Falta preparar el entorno: la cola espera en Configuración."
                else -> "Falta tu prod.keys: la cola espera en Configuración."
            }
            queuePauseCanOverride = false
            return
        }
        // Un trabajo de fondo tampoco arranca a ciegas mientras la
        // biblioteca todavía no publicó su escaneo: podría ser un paquete
        // ya listo que la lista aún no muestra.
        if (!next.tapped && (library.scanning || !library.scannedOnce)) return
        // Piso anti-congelamiento con histéresis: ningún trabajo (ni el
        // tocado) arranca con menos de 2 GB libres; la cola espera y el
        // reintento de cada minuto la reanuda sola al liberar espacio.
        freeBytesNow()?.let { free ->
            if (free < 2L * 1024 * 1024 * 1024) {
                queuePausedReason = "Cola en pausa para no congelar el teléfono: quedan " +
                    "${formatGb(free)} libres y hacen falta más de 2,0 GB para preparar. " +
                    "Liberá espacio y sigue sola."
                queuePauseCanOverride = false
                return
            }
        }
        if (!next.tapped && !queuePauseOverride) {
            queuePauseCheck()?.let { pause ->
                queuePausedReason = pause
                queuePauseCanOverride = true
                return
            }
        }
        prepareQueue = prepareQueue.drop(1)
        startPrepareJob(next)
    }

    /** Edward tocó un juego (o preparar): al frente de la cola, o directo si está libre. */
    fun requestPrepare(job: KyvPrepareJob) {
        prepareBlockedReason()?.let { blocked ->
            toastPrepareBlocked(blocked)
            return
        }
        if (job.tapped && !partialCleanupDone) {
            actions.onToast(
                "Limpiando temporales de una preparación interrumpida: " +
                    "${job.name} sigue solo al terminar"
            )
        }
        val current = currentPrepare
        if (current != null && current.key == job.key) {
            if (job.tapped && !current.tapped) {
                currentPrepare = current.copy(tapped = true, autoLaunch = true)
                actions.onToast("Ya se está preparando ${job.name}: entra solo al terminar")
            }
            return
        }
        failedPrepares = failedPrepares - job.key
        val queued = prepareQueue.firstOrNull { it.key == job.key }
        when {
            queued != null -> {
                val merged = queued.copy(
                    name = job.name,
                    titleId = job.titleId,
                    basePath = job.basePath,
                    mountPath = job.mountPath,
                    tapped = queued.tapped || job.tapped,
                    autoLaunch = queued.autoLaunch || job.autoLaunch,
                    keepExtracted = queued.keepExtracted || job.keepExtracted,
                    // El modo nuevo manda: volver a clásico encolado tras
                    // un comprimir no se fusiona como comprimido.
                    romfsKvpk = job.romfsKvpk,
                    classicBytesBefore = job.classicBytesBefore,
                )
                prepareQueue = if (merged.tapped) {
                    listOf(merged) + prepareQueue.filterNot { it.key == job.key }
                } else {
                    prepareQueue.map { if (it.key == job.key) merged else it }
                }
                if (job.tapped) {
                    actions.onToast("${job.name} va primero en la cola de preparación")
                }
            }
            currentPrepare == null && !port.running && prepareQueue.isEmpty() -> {
                startPrepareJob(job)
                return
            }
            else -> prepareQueue = if (job.tapped) listOf(job) + prepareQueue
            else prepareQueue + job
        }
        startNextPrepare()
    }

    /**
     * Encola de fondo las entradas de carpeta visibles con base presente y
     * sin paquete en disco. Sin entorno, claves o acceso no encola ni avisa:
     * cuando eso se resuelva, el próximo escaneo o apertura encola. Un
     * fallo de fondo no se reintenta solo en la misma sesión (su tarjeta
     * dice «No se pudo preparar · tocar para ver»); un reescaneo manual
     * sí reintenta, porque es Edward pidiéndolo.
     */
    fun enqueueAutoPrepares(retryFailed: Boolean = false) {
        if (prepareBlockedReason() != null) return
        // Persistencia: sin el escaneo de la biblioteca publicado, la lista
        // vacía parece «sin preparar» y la cola re-porteaba todo lo ya
        // preparado al abrir tras instalar otra versión. Se espera al
        // escaneo; el LaunchedEffect de scannedOnce/scanning reintenta.
        if (library.scanning || !library.scannedOnce) return
        // Paquete existente en disco = nunca a la cola de fondo, aunque
        // no figure DONE o su veredicto sea REPREPARE (un comprimido roto
        // incluido): su tarjeta dice el problema y la reparación es el
        // toque de Edward, no un trabajo automático que come espacio.
        val existing = existingPackIds()
        val known = buildSet {
            currentPrepare?.let { add(it.key) }
            prepareQueue.forEach { add(it.key) }
            if (!retryFailed) addAll(failedPrepares.keys)
        }
        val fresh = MountLibrary.visible(store.mountEntries, existing)
            .mapNotNull { entry ->
                val base = entry.baseFile ?: return@mapNotNull null
                val key = (entry.appTitleId ?: entry.key).uppercase()
                when {
                    key in known || key in existing -> null
                    // Algún archivo movido: la tarjeta lo dice y ofrece
                    // reubicar; preparar de fondo sin esa capa no.
                    entry.files.any { !File(it.path).isFile } -> null
                    else -> KyvPrepareJob(
                        key = key,
                        name = entry.name,
                        titleId = entry.appTitleId ?: entry.key,
                        basePath = base.path,
                        // Montaje directo primero: rom se lee del
                        // original. La extracción queda de respaldo
                        // visible hasta verificar el montaje jugando;
                        // si el lector falla, el guardián cae a ella y
                        // el detalle ofrece el contenedor verificado.
                        mountPath = base.path,
                        keepExtracted = true,
                        romfsKvpk = false,
                        tapped = false,
                        autoLaunch = false,
                    )
                }
            }
        if (fresh.isNotEmpty()) {
            if (retryFailed) {
                failedPrepares = failedPrepares - fresh.map { it.key }.toSet()
                spaceToastedKeys = spaceToastedKeys - fresh.map { it.key }.toSet()
            }
            prepareQueue = prepareQueue + fresh
        }
        startNextPrepare()
    }

    /** Cancelar la cola: fuera los pendientes y, si el actual es de fondo, también él. */
    fun cancelPrepareQueue() {
        val current = currentPrepare
        prepareQueue = emptyList()
        spaceToastedKeys = emptySet()
        queuePausedReason = null
        queuePauseOverride = false
        queuePauseCanOverride = false
        // El juego que Edward tocó y está en curso no se cancela desde acá:
        // tiene su propio Cancelar en la pantalla de preparación.
        if (current != null && !current.tapped) actions.onCancelPort()
        actions.onToast("Cola de preparación cancelada")
    }

    /**
     * Preparar un archivo tocado por Edward (clásico o montado): entra por
     * la misma cola, al frente si hay fondo en curso.
     */
    fun prepare(
        file: File,
        thenPlay: Boolean,
        mountPath: String? = null,
        keyOverride: String? = null,
        nameOverride: String? = null,
        keepExtracted: Boolean = false,
        romfsKvpk: Boolean = false,
        classicBytesBefore: Long = 0,
    ) {
        val tag = GameIdentity.titleIdIn(file.name)
        requestPrepare(
            KyvPrepareJob(
                key = keyOverride?.uppercase() ?: tag
                    ?: "FILE:${file.absolutePath.uppercase()}",
                name = nameOverride ?: file.nameWithoutExtension,
                titleId = keyOverride ?: tag ?: file.nameWithoutExtension,
                basePath = file.absolutePath,
                mountPath = mountPath,
                tapped = true,
                autoLaunch = thenPlay,
                keepExtracted = keepExtracted,
                romfsKvpk = romfsKvpk,
                classicBytesBefore = classicBytesBefore,
            )
        )
    }

    /** El dump base desde el que re-preparar este juego, si sigue en disco. */
    fun baseFileFor(entry: GameEntry): File? =
        entry.mount?.baseFile?.path?.let { File(it) }?.takeIf { it.isFile }
            ?: entry.source

    /**
     * Comprimir para ahorrar espacio (KVPK, el camino recomendado):
     * re-prepara clásico con --romfs-kvpk desde el dump base. Guardados,
     * módulos y shaders se conservan (viven por title ID / en el paquete,
     * no en la extracción que el porter poda solo tras verificar el
     * comprimido; si la verificación falla, nada se borra y queda el
     * clásico). La confirmación previa la muestra el diálogo; acá solo
     * se encola al frente como trabajo tocado.
     */
    fun compressGame(entry: GameEntry, classicBytes: Long, thenPlay: Boolean) {
        val base = baseFileFor(entry)
        if (base == null) {
            actions.onToast(
                "Para preparar el contenedor necesito tu archivo original del juego: " +
                    "no lo encuentro en la carpeta ni en su ruta guardada"
            )
            return
        }
        detail = null
        compressConfirm = null
        actions.onToast("Preparando el contenedor verificado de ${entry.label}")
        prepare(
            base, thenPlay = thenPlay, romfsKvpk = true,
            classicBytesBefore = classicBytes,
            keyOverride = entry.titleId, nameOverride = entry.label,
        )
    }

    /** Volver a paquete clásico: re-prepara sin --romfs-kvpk ni montaje. */
    fun returnToClassic(entry: GameEntry, thenPlay: Boolean) {
        val base = baseFileFor(entry)
        if (base == null) {
            actions.onToast(
                "Para reparar la preparación necesito tu archivo original " +
                    "del juego: no lo encuentro en la carpeta ni en su ruta guardada"
            )
            return
        }
        detail = null
        kvpkFailureNotice = null
        actions.onToast("Reparo la preparación de ${entry.label}")
        prepare(
            base, thenPlay = thenPlay,
            keyOverride = entry.titleId, nameOverride = entry.label,
        )
    }

    /**
     * Si esta repreparación montada debe conservar el RomFS extraído: hay
     * un paquete clásico que funciona (o un respaldo clásico todavía en
     * disco) y podarlo antes de verificar el montaje en el host dejaría a
     * Edward sin su copia que anda. Sin paquete previo no hay clásico que
     * proteger y la preparación poda como siempre.
     */
    fun keepExtractedFor(entry: GameEntry): Boolean {
        val pack = entry.pack ?: return false
        return pack.romfsMount.isBlank() ||
            MountLaunchGuard.fallbackFolder(pack.pack) != null
    }

    /**
     * El paquete clásico preparado de este mismo juego, si existe: otro
     * paquete del mismo title ID en cualquier volumen (la biblioteca
     * muestra uno solo, el preferido, y el montado nuevo le gana al
     * clásico viejo) o una copia importada. Válido = clásico, con su RomFS
     * presente; el runtime, si falta, lo reconstruye la página del juego
     * al lanzar, como con cualquier paquete preparado.
     */
    fun classicBackup(entry: GameEntry, current: Ported): Ported? {
        // Todas las fuentes, no solo la lista visible: `games` ya viene
        // deduplicada por clave (un clásico importado del mismo juego que
        // el montado quedaba fuera y era invisible), y packsOf no mira
        // importados. Se escanean los volúmenes enteros y la biblioteca
        // sin deduplicar; la validez la decide el propio paquete (su
        // env.txt / su RomFS), no el marcador compartido por title ID que
        // la preparación montada reescribe (romfsMissing según ese
        // marcador escondía clásicos válidos tras actualizar).
        val scanned = library.portsDirs().flatMap { dir ->
            (dir.listFiles() ?: emptyArray())
                .filter { it.isDirectory && it.name.endsWith("-data") }
                .mapNotNull { library.portFromPack(it) }
        }
        val known = library.games
            .filter { it.titleId.equals(entry.titleId, ignoreCase = true) }
            .mapNotNull { it.pack }
        val all = (scanned + known + library.packsOf(entry)
            .mapNotNull { library.portFromPack(it) })
            .distinctBy { it.pack.absolutePath }
        val picked = MountLaunchGuard.pickClassicBackup(
            all.map {
                MountLaunchGuard.ClassicCandidate(
                    it.pack, it.titleId, it.romfsMount, it.romfsAt, it.romfsKvpk,
                )
            },
            entry.titleId,
            current.pack,
        ) ?: return null
        return all.firstOrNull { it.pack.absolutePath == picked.pack.absolutePath }
    }

    /**
     * Paquete del método anterior (montado desde el dump): ese camino ya
     * no existe en la biblioteca. Nunca se lanza al lector de montaje ni
     * se muestra su error. Si hay un clásico válido, entra por él; si no,
     * se prepara el paquete comprimido desde el archivo original y entra
     * solo al terminar. Sin archivo original, motivo claro y compartir
     * registro, nunca un callejón.
     */
    fun convertMounted(entry: GameEntry, pack: Ported) {
        scope.launch {
            val backup = withContext(Dispatchers.IO) {
                classicBackup(entry, pack)
            }
            if (backup != null) {
                actions.onToast(
                    "Entro desde tu preparación actual; el detalle ofrece " +
                        "preparar su contenedor verificado"
                )
                store.notePlayed(entry.titleId, entry.label)
                actions.onRun(backup.pack, entry.label)
                return@launch
            }
            val base = baseFileFor(entry)
                ?: pack.romfsMount.substringBefore(':')
                    .let { File(it) }.takeIf { it.isFile }
            if (base != null) {
                actions.onToast(
                    "Preparo el contenedor verificado y entro solo al terminar"
                )
                prepare(
                    base, thenPlay = true, romfsKvpk = true,
                    keyOverride = entry.titleId,
                    nameOverride = entry.label,
                )
            } else {
                kvpkFailureNotice = entry to
                    "este paquete quedó en el método anterior y no " +
                    "encuentro tu archivo original del juego en la " +
                    "carpeta para preparar el contenedor verificado"
            }
        }
    }

    // Lanzar un paquete ya preparado: Jugar entra directo, siempre. Las
    // capturas de shaders pendientes (MountCache.pendingCaptures) NUNCA
    // disparan una repreparación completa al tocar Jugar: quedan en el
    // paquete y se traducen recién en una preparación que Edward pida
    // (reparar/rehacer en el detalle); mientras tanto el juego entra con
    // el bundle que ya tiene, como entró hasta ahora.
    fun launchPrepared(entry: GameEntry) {
        val pack = entry.pack ?: return
        // Paquete montado: entra directo leyendo del original. La
        // comprobación previa de :play (mountCheck, el mismo lector del
        // host) cae a la carpeta extraída si el montaje falla, con el
        // motivo en pantalla; nunca pantalla negra en silencio.
        failedPrepares = failedPrepares - kyvPrepareKey(entry)
        store.notePlayed(entry.titleId, entry.label)
        actions.onRun(pack.pack, entry.label)
    }

    fun play(entry: GameEntry) {
        // Tarjeta de carpeta (o de trabajo) sin paquete en la lista, pero
        // con paquete en disco adoptado por manifiesto: Jugar entra por
        // ese paquete. Sin esto, tocar Jugar repreparaba un juego ya
        // preparado que la biblioteca todavía no había publicado.
        if (entry.pack == null) {
            val adopted = runCatching {
                PreparedPackReuse.findExistingPack(library.portsDirs(), entry.titleId)
            }.getOrNull()
            if (adopted != null) {
                val adoptedPack = runCatching { library.portFromPack(adopted) }
                    .getOrNull()
                if (adoptedPack != null) {
                    play(entry.copy(pack = adoptedPack))
                } else {
                    library.rescan()
                    actions.onToast(
                        "${entry.label} ya tiene su paquete en el teléfono: " +
                            "lo dejo como está, sin repreparar"
                    )
                }
                return
            }
        }
        val pack = entry.pack
        // Paquete existente en disco: Jugar entra por él, figure DONE o
        // no y su veredicto sea el que sea. Tocar Jugar no es pedir una
        // reparación: repreparar es solo la acción explícita del detalle.
        // Un comprimido roto tampoco se trata como sin preparar: su
        // guardián dice el motivo y ofrece el clásico.
        if (pack != null) {
            // Paquete comprimido (KVPK): Jugar entra directo, sin diálogos
            // intermedios ni oferta de montaje. Solo un fallo ya conocido
            // (marcador de la comprobación previa de :play) o un KVPK roto
            // en disco desvía: clásico de respaldo con aviso de una línea,
            // carpeta extraída si sigue, o pantalla de motivo exacto con
            // compartir registro y volver a clásico. Nunca pantalla negra.
            val kvpk = pack.kvpk
            if (kvpk.compressed) {
                scope.launch {
                    val decision = withContext(Dispatchers.IO) {
                        val failure = KvpkLibrary.knownFailure(
                            pack.pack, kvpk,
                            File(
                                context.filesDir,
                                "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
                            ).absolutePath,
                        )
                        val backup = if (failure != null) {
                            classicBackup(entry, pack)
                        } else {
                            null
                        }
                        val folder = if (failure != null && backup == null) {
                            MountLaunchGuard.fallbackFolder(pack.pack)
                        } else {
                            null
                        }
                        Triple(
                            KvpkLibrary.decide(
                                kvpk, failure, backup != null, folder != null,
                            ),
                            backup,
                            failure,
                        )
                    }
                    when (decision.first) {
                        KvpkLibrary.LaunchDecision.PLAY_COMPRESSED ->
                            launchPrepared(entry)
                        KvpkLibrary.LaunchDecision.PLAY_CLASSIC_BACKUP -> {
                            val backup = decision.second
                            if (backup != null) {
                                actions.onToast("El contenedor no se pudo leer: juego desde tu preparación de respaldo")
                                store.notePlayed(entry.titleId, entry.label)
                                actions.onRun(backup.pack, entry.label)
                            } else {
                                launchPrepared(entry)
                            }
                        }
                        KvpkLibrary.LaunchDecision.PLAY_FOLDER_FALLBACK ->
                            // El aviso de una línea lo da la comprobación
                            // previa de :play al caer a la carpeta.
                            launchPrepared(entry)
                        KvpkLibrary.LaunchDecision.BLOCKED ->
                            kvpkFailureNotice = entry to
                                (decision.third ?: kvpk.reason
                                    ?: "el contenedor no se pudo leer")
                    }
                }
                return
            }
            if (pack.romfsMount.isNotBlank()) {
                launchPrepared(entry)
                return
            }
            // Paquete clásico existente: Jugar entra directo, sin diálogos
            // de método. Comprimir se ofrece en el detalle.
            launchPrepared(entry)
        } else if (failedPrepares.containsKey(kyvPrepareKey(entry)) &&
            (entry.mount == null || entry.mount.key !in mountMissing) &&
            (entry.mount?.baseFile != null || entry.source != null)
        ) {
            // «No se pudo preparar · tocar para ver»: el diálogo dice el
            // motivo y ofrece reintentar, paquete clásico o el registro.
            val key = kyvPrepareKey(entry)
            val basePath = entry.mount?.baseFile?.path ?: entry.source!!.absolutePath
            prepareError = KyvPrepareError(
                key = key,
                name = entry.label,
                titleId = entry.titleId,
                basePath = basePath,
                mountPath = null,
                romfsKvpk = true,
                autoLaunch = true,
                reason = failedPrepares.getValue(key),
                entry = entry,
                thermal = failedPrepares.getValue(key).contains("muy caliente"),
            )
        } else if (entry.mount != null) {
            // Montaje directo: preparar ligero y leer rom del original,
            // con la extracción de respaldo hasta verificarlo jugando.
            val mount = entry.mount ?: return
            val base = mount.baseFile?.path?.let { File(it) }
            when {
                entry.mount.key in mountMissing || base == null || !base.isFile ->
                    mountNotice = entry
                else -> requestPrepare(
                    KyvPrepareJob(
                        key = kyvPrepareKey(entry),
                        name = entry.label,
                        titleId = entry.titleId,
                        basePath = base.absolutePath,
                        mountPath = base.absolutePath,
                        keepExtracted = true,
                        romfsKvpk = false,
                        tapped = true,
                        autoLaunch = true,
                    )
                )
            }
        } else {
            val source = entry.source
            if (source != null) prepare(source, thenPlay = true)
            else actions.onToast("Este juego todavía no está preparado y no encuentro su archivo")
        }
    }

    // Escaneo de la carpeta de juegos: nombres con GameFolderScanner e
    // identidad real con el porter (NCA de control, sin extraer nada). El
    // resultado queda guardado en el store y, al abrir, se re-escanea solo
    // en silencio (automatic): sin toasts de éxito y sin vaciar jamás la
    // biblioteca guardada si la carpeta está inaccesible, vacía por
    // revocación o sin identificar; en ese caso se conserva lo anterior y
    // se avisa discreto solo si hay algo que decir. Al terminar, lo que
    // falte preparar se encola en segundo plano.
    fun scanMountFolder(folder: File, automatic: Boolean = false) {
        if (!folder.isDirectory) {
            // Fase 7: la carpeta elegida ya no está (movida o borrada):
            // la biblioteca guardada queda como estaba, no se vacía.
            if (!automatic || store.mountFiles.isNotEmpty()) {
                actions.onToast(
                    "Esa carpeta ya no está donde estaba: elegí otra en Configuración. " +
                        "Tu biblioteca guardada queda como estaba."
                )
            }
            return
        }
        if (!actions.storageOk()) {
            if (!automatic) {
                actions.onToast("KYVREN necesita acceso a tus archivos para leer tu carpeta de juegos")
                actions.onAskStorage()
            } else if (store.mountFiles.isNotEmpty()) {
                actions.onToast(
                    "Sin acceso a tus archivos no puedo revisar tu carpeta: " +
                        "tu biblioteca guardada queda como estaba."
                )
            }
            return
        }
        if (mountScanning) return
        store.updateMountFolder(folder.absolutePath)
        mountScanning = true
        scope.launch {
            // Blindaje: elegir o escanear la carpeta jamás tumba la app.
            // Cualquier fallo se dice en pantalla y la biblioteca guardada
            // queda intacta.
            try {
                val files = withContext(Dispatchers.IO) {
                    GameFolderScanner.scan(folder).flatMap { it.files }
                        .distinctBy { it.absolutePath }
                }
                when {
                    files.isEmpty() -> {
                        mountScanning = false
                        if (automatic) {
                            // Carpeta vacía o revocada al abrir: la
                            // biblioteca guardada NO se vacía.
                            if (store.mountFiles.isNotEmpty()) {
                                actions.onToast(
                                    "No encontré juegos en tu carpeta ahora: " +
                                        "tu biblioteca guardada queda como estaba."
                                )
                            }
                            enqueueAutoPrepares()
                        } else {
                            store.updateMountFiles(emptyList())
                            actions.onToast("No encontré juegos (NSP/XCI/NSZ/XCZ) en esa carpeta")
                        }
                    }
                    !environmentSetup.ready || prefs.keys.isBlank() -> {
                        mountScanning = false
                        if (automatic && store.mountFiles.isNotEmpty()) {
                            // Sin entorno o sin claves no se pisa la
                            // biblioteca ya identificada con nombres de archivo.
                        } else {
                            store.updateMountFiles(
                                fallbackMountFiles(
                                    files,
                                    if (environmentSetup.ready) "no_keys" else "env_not_ready",
                                )
                            )
                            if (!automatic) {
                                actions.onToast(
                                    if (environmentSetup.ready) {
                                        "Carpeta guardada. Elegí tu prod.keys para ver nombres e iconos reales"
                                    } else {
                                        "Carpeta guardada. Prepará el entorno para ver nombres e iconos reales"
                                    }
                                )
                            }
                        }
                        // Sin entorno no se encola nada (enqueueAutoPrepares
                        // lo chequea sin avisar).
                        enqueueAutoPrepares()
                    }
                    else -> actions.onMountScan(files, prefs.keys, mountIconDir) { json ->
                        mountScanning = false
                        try {
                            val parsed = json?.let { MountLibrary.parsePorterJson(it) }
                            if (parsed != null && (parsed.isNotEmpty() || !automatic)) {
                                store.updateMountFiles(parsed)
                                if (!automatic) {
                                    val count = MountLibrary.group(parsed).size
                                    actions.onToast(
                                        if (count == 1) {
                                            "1 juego en tu carpeta: se prepara en segundo " +
                                                "plano y después entra directo"
                                        } else {
                                            "$count juegos en tu carpeta: se preparan en " +
                                                "segundo plano y después entran directo"
                                        }
                                    )
                                }
                            } else if (automatic && store.mountFiles.isNotEmpty()) {
                                actions.onToast(
                                    "No pude leer la identidad de tu carpeta ahora: " +
                                        "tu biblioteca guardada queda como estaba."
                                )
                            } else {
                                store.updateMountFiles(fallbackMountFiles(files, "scan_failed"))
                                if (!automatic) {
                                    actions.onToast(
                                        "No pude leer la identidad de la carpeta: muestro los nombres de archivo"
                                    )
                                }
                            }
                        } catch (e: Exception) {
                            if (!automatic || store.mountFiles.isEmpty()) {
                                runCatching {
                                    store.updateMountFiles(fallbackMountFiles(files, "scan_failed"))
                                }
                            }
                            if (!automatic) {
                                actions.onToast(
                                    "No pude leer la identidad de la carpeta: muestro los nombres de archivo"
                                )
                            }
                        }
                        enqueueAutoPrepares(retryFailed = !automatic)
                    }
                }
            } catch (e: CancellationException) {
                mountScanning = false
                throw e
            } catch (e: Exception) {
                mountScanning = false
                if (!automatic || store.mountFiles.isNotEmpty()) {
                    actions.onToast("No pude leer esa carpeta: tu biblioteca queda como estaba")
                }
            }
        }
    }

    fun pickMountFolder() {
        pickerReq = PickerRequest(
            mode = PickerMode.DIR,
            extensions = emptySet(),
            initial = store.mountFolder.takeIf { it.isNotBlank() }?.let { File(it) }
                ?: Environment.getExternalStorageDirectory(),
            title = "Elegí tu carpeta de juegos",
            onPicked = { scanMountFolder(it) },
        )
    }

    fun rescanMountFolder() {
        val folder = store.mountFolder
        if (folder.isBlank()) pickMountFolder() else scanMountFolder(File(folder))
    }

    // Reubicar un archivo movido o borrado: la entrada lo sigue y se
    // re-identifica ese archivo solo, sin re-escanear la carpeta entera.
    fun pickRelocate(entry: GameEntry) {
        // Fase 7: se reubica el archivo que falta (puede ser la
        // actualización o un DLC), no siempre el principal.
        val oldPath = entry.mount?.let { mount ->
            MountLibrary.missingFiles(mount) { File(it).isFile }.firstOrNull()?.path
                ?: mount.mainFile?.path
        } ?: return
        pickerReq = PickerRequest(
            mode = PickerMode.FILE,
            extensions = GAME_FILE_EXTENSIONS,
            initial = File(oldPath).parentFile ?: Environment.getExternalStorageDirectory(),
            title = "Reubicar archivo",
            onPicked = { file ->
                // Blindaje: reubicar jamás tumba la app.
                try {
                    store.relocateMountFile(oldPath, file.absolutePath)
                    actions.onToast("Archivo reubicado")
                    if (environmentSetup.ready) {
                        actions.onMountScan(listOf(file), prefs.keys, mountIconDir) { json ->
                            runCatching {
                                val parsed = json?.let { MountLibrary.parsePorterJson(it) }?.firstOrNull()
                                if (parsed != null) {
                                    store.updateMountFiles(store.mountFiles.map {
                                        if (it.path == file.absolutePath) parsed else it
                                    })
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    actions.onToast("No pude reubicar ese archivo: tu biblioteca queda como estaba")
                }
            },
        )
    }

    // Fase 7: reubicar la base de un juego ya montado es re-prepararlo
    // montado desde la ruta nueva; el sello de módulos en caché (Fase 5)
    // reusa lo preparado si el archivo es el mismo y los guardados, por
    // title ID, quedan intactos.
    fun pickRelocatePrepared(entry: GameEntry) {
        val origins = MountLibrary.mountOrigins(entry.pack?.romfsMount ?: "")
        val basePath = origins.firstOrNull() ?: return
        pickerReq = PickerRequest(
            mode = PickerMode.FILE,
            extensions = GAME_FILE_EXTENSIONS,
            initial = File(basePath).parentFile ?: Environment.getExternalStorageDirectory(),
            title = "Reubicar archivo",
            onPicked = { file ->
                actions.onToast("Archivo reubicado: preparo el contenedor desde su nueva ruta")
                prepare(file, thenPlay = true, romfsKvpk = true)
            },
        )
    }

    fun pickGame() {
        pickerReq = PickerRequest(
            mode = PickerMode.FILE,
            extensions = GAME_FILE_EXTENSIONS,
            initial = Environment.getExternalStorageDirectory(),
            title = "Elegí un juego",
            onPicked = { confirmAdd = it },
        )
    }

    // Compartir registro siempre visible (Fase 5), también en un juego que
    // no funciona o ni siquiera tiene paquete: sin logs que empaquetar se
    // comparten los hechos del juego como texto, nunca un botón muerto.
    fun shareText(title: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val shared = runCatching {
            context.startActivity(Intent.createChooser(intent, title))
        }.isSuccess
        if (!shared) actions.onToast("No pude abrir el menú para compartir")
    }

    /**
     * Compartir el registro de verdad: un zip con los logs del paquete, el
     * run-summary, los stage logs del porter y el motivo, en la caché
     * compartida (cacheDir/shared-logs, la ruta que el FileProvider ya
     * declara). Antes iba a Download/nx2android vía SaveShare.packagesDir:
     * sin permiso de escritura ahí el zip no se creaba, bundle() devolvía
     * null y el botón caía a un texto que decía «todavía no hay registro»
     * habiendo registro; y sin paquete (Ori, detenido en la preparación)
     * solo compartía el motivo como texto, sin ningún archivo. Ahora el
     * zip se produce siempre; si ni eso se puede, se comparte el texto y
     * se avisa: nunca un botón muerto ni silencio.
     */
    fun shareFailureLog(
        name: String,
        titleId: String,
        facts: String,
        reason: String,
        pack: File?,
    ) {
        scope.launch {
            val bundle = withContext(Dispatchers.IO) {
                runCatching {
                    GameLog.failureBundle(
                        LogBundle.deviceText(context), name, facts, reason,
                        pack, File(context.filesDir, "work"), titleId,
                        File(context.cacheDir, "shared-logs"),
                    )
                }.getOrNull()
            }
            val shared = bundle != null && runCatching {
                context.startActivity(
                    SaveShare.chooser(context, bundle, "Compartir el registro")
                )
            }.isSuccess
            if (!shared) {
                actions.onToast(
                    "No pude crear el archivo del registro: te comparto el motivo como texto"
                )
                shareText("Registro de $name", facts + "\n" + reason + "\n")
            }
        }
    }

    fun shareLog(entry: GameEntry) {
        val pack = entry.pack
        shareFailureLog(
            name = entry.label,
            titleId = entry.titleId,
            facts = GameLog.facts(
                entry.label, entry.titleId,
                pack?.display.orEmpty(), pack?.status.orEmpty(),
            ),
            reason = if (pack == null) {
                "Sin paquete en KYVREN todavía: van los registros de la " +
                    "preparación (stage logs) si los hay.\n"
            } else {
                "Registro compartido desde KYVREN.\n"
            },
            pack = pack?.pack,
        )
    }

    fun pickFirmware() {
        pickerReq = PickerRequest(
            mode = PickerMode.FILE,
            extensions = setOf("zip"),
            initial = Environment.getExternalStorageDirectory(),
            title = "Elegí el firmware volcado de tu consola (zip)",
            onPicked = { actions.onImportFirmware(it) },
        )
    }

    // Fase 5: repreparar (montado o clásico) y volver a lanzar, la segunda
    // mitad de «Probar arreglo». Sin archivo del juego a mano, la línea
    // env/cfg se aplica directo sobre el paquete y se lanza; la sdk
    // necesita repreparación sí o sí y se dice plainly.
    fun reprepareAndPlay(entry: GameEntry, savedFix: StubFix.Proposal?) {
        // Un comprimido se reprepara comprimido: volver a clásico es la
        // acción explícita del detalle, no un efecto de un arreglo.
        if (entry.pack?.kvpk?.compressed == true) {
            val base = baseFileFor(entry)
            if (base != null) {
                actions.onToast(
                    if (savedFix != null) {
                        "Arreglo guardado: repreparo el contenedor y vuelvo a lanzar"
                    } else {
                        "Repreparo el contenedor y vuelvo a lanzar"
                    }
                )
                detail = null
                prepare(
                    base, thenPlay = true, romfsKvpk = true,
                    keyOverride = entry.titleId, nameOverride = entry.label,
                )
            } else {
                actions.onToast("No encuentro el archivo del juego para reprepararlo")
            }
            return
        }
        val mountBase = entry.pack?.romfsMount?.takeIf { it.isNotBlank() }
            ?.substringBefore(':')?.let { File(it) }?.takeIf { it.isFile }
            ?: entry.mount?.baseFile?.path?.let { File(it) }?.takeIf { it.isFile }
        val source = entry.source
        when {
            mountBase != null -> {
                actions.onToast(
                    if (savedFix != null) "Arreglo guardado: repreparo el contenedor y vuelvo a lanzar"
                    else "Preparo el contenedor y vuelvo a lanzar"
                )
                detail = null
                prepare(
                    mountBase, thenPlay = true, romfsKvpk = true,
                    keyOverride = entry.titleId, nameOverride = entry.label,
                )
            }
            source != null -> {
                actions.onToast(
                    if (savedFix != null) "Arreglo guardado: repreparo con la línea y vuelvo a lanzar"
                    else "Repreparo y vuelvo a lanzar"
                )
                detail = null
                prepare(source, thenPlay = true)
            }
            savedFix != null && entry.pack != null -> {
                val pack = entry.pack.pack
                scope.launch {
                    val applied = withContext(Dispatchers.IO) {
                        StubFixStore.applyDirect(pack, savedFix.line)
                    }
                    if (applied) {
                        actions.onToast("Arreglo aplicado al paquete: lanzo el juego")
                        detail = null
                        play(entry)
                    } else {
                        actions.onToast(
                            "Línea guardada, pero este arreglo necesita repreparar y no " +
                                "encuentro el archivo del juego: elegilo de nuevo para aplicarla"
                        )
                    }
                }
            }
            else -> actions.onToast("No encuentro el archivo del juego para reprepararlo")
        }
    }

    fun autoDriverAndPlay(entry: GameEntry) {
        val pack = entry.pack?.pack ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { StubFixStore.clearManualDriver(pack) }
            }
            actions.onToast("Driver automático: KYVREN selecciona el Turnip de tu GPU al arrancar")
            detail = null
            play(entry)
        }
    }

    // Fase 5: eliminar por completo un juego que no funciona. Se borra el
    // paquete y el trabajo de preparación (la misma limpieza de la
    // biblioteca compartida) y la entrada de carpeta/favorito/historial de
    // KYVREN. El archivo del juego y los guardados no se tocan.
    fun deleteGame(entry: GameEntry) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { library.remove(entry) }
            store.forgetGame(entry.titleId, entry.mount?.key)
            detail = null
            actions.onToast(
                when (result.outcome.name) {
                    "DONE" -> "Juego eliminado de la biblioteca. Tu archivo y tus guardados quedan."
                    "BUSY_PORTING" -> "Se está preparando: esperá a que termine para eliminarlo."
                    "BUSY_RUNNING" -> "El juego está corriendo: salí primero para eliminarlo."
                    "BUSY_MOVING" -> "El paquete se está moviendo: esperá para eliminarlo."
                    else -> "No se pudo eliminar todo: revisá el registro compartido."
                }
            )
        }
    }

    // Pulido del montaje: lo que la pantalla del juego muestra del
    // paquete clásico que quedó (tamaño real medido en IO) y si el
    // montaje ya está verificado jugando (marcador OK de la comprobación
    // previa del host, con estos dumps, estas claves y este lector).
    var mountDetailInfo by remember { mutableStateOf<KyvMountDetailInfo?>(null) }
    LaunchedEffect(detail?.key, detail?.pack?.romfsMount, detail?.pack?.romfsKvpk) {
        val entry = detail ?: run { mountDetailInfo = null; return@LaunchedEffect }
        mountDetailInfo = null
        val pack = entry.pack ?: return@LaunchedEffect
        mountDetailInfo = withContext(Dispatchers.IO) {
            val backup = if (pack.romfsMount.isNotBlank()) {
                classicBackup(entry, pack)
            } else null
            val leftover = MountCache.classicLeftover(
                work = entry.work,
                pack = pack.pack,
                includeAoc = pack.romfsMount.isBlank() &&
                    (entry.mount?.dlcCount ?: 0) > 0,
                extraClassicPacks = listOfNotNull(backup?.pack),
            )
            val verified = pack.romfsMount.isNotBlank() &&
                MountLaunchGuard.okMatches(
                    pack.pack, pack.romfsMount,
                    MountLaunchGuard.envValue(pack.pack, "DM_MOUNT_KEYS"),
                    File(
                        context.filesDir,
                        "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
                    ).absolutePath,
                )
            KyvMountDetailInfo(
                classicBytes = leftover.bytes,
                kvpk = pack.kvpk,
                mountVerified = verified,
                mountAvailable = MountLibrary.preference(
                    pack.romfsMount, entry.mount,
                ) { File(it).isFile } ==
                    MountLibrary.MountPreference.MOUNTED_AVAILABLE &&
                    prepareBlockedReason() == null,
            )
        }
    }

    /**
     * Borrar el paquete clásico que quedó, solo con el toque de Edward y
     * solo si el montaje sigue verificado al momento de borrar (se
     * re-verifica acá, no se confía en lo que la pantalla midió antes).
     * Guardados, módulos, shaders y el archivo original no se tocan.
     */
    fun deleteClassicLeftover(entry: GameEntry) {
        val pack = entry.pack ?: return
        if (port.running) {
            actions.onToast("Esperá a que termine la preparación para borrar la extracción anterior")
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val verified = pack.romfsMount.isNotBlank() &&
                    MountLaunchGuard.okMatches(
                        pack.pack, pack.romfsMount,
                        MountLaunchGuard.envValue(pack.pack, "DM_MOUNT_KEYS"),
                        File(
                            context.filesDir,
                            "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
                        ).absolutePath,
                    )
                if (!verified) {
                    null
                } else {
                    val backup = classicBackup(entry, pack)
                    val leftover = MountCache.classicLeftover(
                        work = entry.work,
                        pack = pack.pack,
                        extraClassicPacks = listOfNotNull(backup?.pack),
                    )
                    MountCache.deleteClassicLeftover(leftover, entry.work, pack.pack)
                }
            }
            detail = null
            library.rescan()
            actions.onToast(
                when {
                    result == null ->
                        "Todavía no borro la extracción anterior: jugá una vez para verificar el contenedor"
                    result.failed.isNotEmpty() ->
                        "No pude borrar toda la extracción anterior: revisá el registro compartido"
                    result.freedBytes > 0 ->
                        "Extracción anterior borrada: ${PreparedNotice.formatBytes(result.freedBytes)} " +
                            "recuperados. Tus guardados y tu archivo original quedan."
                    else -> "Ya no quedaba extracción anterior ocupando espacio"
                }
            )
        }
    }

    // Fin de cada preparación: el tocado auto-lanza y su fallo se dice en
    // diálogo; el de fondo, si falla, marca su tarjeta y la cola sigue.
    // Aviso de espacio (Modo Montaje, Fase 1) solo para el tocado: de fondo
    // sería un toast por juego.
    LaunchedEffect(port.phase, port.dataPath) {
        when (port.phase) {
            PortPhase.RUNNING -> {
                if (currentPrepare != null) currentPrepareSeenRunning = true
            }
            PortPhase.DONE, PortPhase.FAILED, PortPhase.CANCELLED, PortPhase.INTERRUPTED -> {
                val job = currentPrepare
                if (job == null) {
                    // Terminó algo que no encoló KYVREN: la cola puede seguir.
                    if (prepareQueue.isNotEmpty()) startNextPrepare()
                } else if (currentPrepareSeenRunning) {
                    currentPrepare = null
                    currentPrepareSeenRunning = false
                    when {
                        port.phase == PortPhase.DONE && port.dataPath.isNotBlank() -> {
                            failedPrepares = failedPrepares - job.key
                            library.rescan()
                            // Comprimido pedido: la verdad es el paquete
                            // hecho (romfs.kvpk presente o no), no el pedido.
                            val kvpkDone = if (job.romfsKvpk) {
                                withContext(Dispatchers.IO) {
                                    KvpkLibrary.detect(File(port.dataPath))
                                }
                            } else {
                                KvpkLibrary.NONE
                            }
                            if (job.tapped) {
                                val source = File(job.basePath)
                                val mounted = withContext(Dispatchers.IO) {
                                    PreparedNotice.mountedFiles(File(port.dataPath))
                                }
                                if (job.romfsKvpk && kvpkDone.ready) {
                                    // Tamaño real del .kvpk y GB recuperados
                                    // exactos contra el clásico medido antes.
                                    actions.onToast(
                                        ContainerSpace.preparedText(
                                            kvpkDone.bytes, job.classicBytesBefore,
                                        )
                                    )
                                } else if (job.romfsKvpk) {
                                    // Se pidió comprimir y no quedó comprimido:
                                    // el clásico sigue como estaba, nada se
                                    // borró sin verificar. Se dice, no se finge.
                                    actions.onToast(
                                        "No se pudo preparar el contenedor: tu preparación " +
                                            "anterior quedó como estaba y no se borró nada. " +
                                            "El motivo está en el registro de la preparación."
                                    )
                                } else {
                                    val packBytes = withContext(Dispatchers.IO) {
                                        PreparedNotice.packBytes(File(port.dataPath))
                                    }
                                    // Fase 7: se pidió montar y el porter no
                                    // pudo: el fallback clásico se dice.
                                    actions.onToast(
                                        PreparedNotice.message(source.length(), packBytes)
                                    )
                                }
                            }
                            // Fase 4: contenedor verificado y Edward no
                            // pidió jugar ya: se le ofrece respaldar el
                            // original fuera del teléfono. Si pidió jugar,
                            // no se interrumpe: la oferta queda en el
                            // detalle del juego.
                            if (job.tapped && !job.autoLaunch &&
                                job.romfsKvpk && kvpkDone.ready
                            ) {
                                val prepared = library.games.firstOrNull {
                                    it.titleId.equals(job.titleId, ignoreCase = true)
                                } ?: games.firstOrNull { kyvPrepareKey(it) == job.key }
                                if (prepared != null &&
                                    withContext(Dispatchers.IO) {
                                        ContainerSpace.originals(prepared).isNotEmpty()
                                    }
                                ) {
                                    backupEntry = prepared
                                }
                            }
                            if (job.autoLaunch) {
                                val packFile = File(port.dataPath)
                                val entry = games.firstOrNull {
                                    kyvPrepareKey(it) == job.key
                                }
                                // Comprimir y jugar: solo se auto-lanza si
                                // quedó comprimido y sin fallo conocido. Si
                                // no comprimió, el aviso de arriba lo dice y
                                // Edward decide; no se entra como si nada.
                                val kvpkFailure = if (job.romfsKvpk && kvpkDone.ready) {
                                    withContext(Dispatchers.IO) {
                                        KvpkLibrary.knownFailure(
                                            packFile, kvpkDone,
                                            File(
                                                context.filesDir,
                                                "runtimes/${job.titleId.lowercase()}" +
                                                    "/libdmhost.so",
                                            ).absolutePath,
                                        )
                                    }
                                } else {
                                    null
                                }
                                if (job.romfsKvpk && !kvpkDone.ready) {
                                    library.rescan()
                                } else if (kvpkFailure != null && entry != null) {
                                    library.rescan()
                                    kvpkFailureNotice = entry to kvpkFailure
                                } else if (kvpkFailure != null) {
                                    library.rescan()
                                    prepareError = KyvPrepareError(
                                        key = job.key,
                                        name = job.name,
                                        titleId = job.titleId,
                                        basePath = job.basePath,
                                        mountPath = null,
                                        autoLaunch = job.autoLaunch,
                                        reason = ContainerSpace.failureText(kvpkFailure),
                                        entry = null,
                                        romfsKvpk = true,
                                        classicBytesBefore = job.classicBytesBefore,
                                    )
                                } else {
                                    actions.onRun(packFile, job.name)
                                }
                            }
                        }
                        port.phase == PortPhase.CANCELLED -> {
                            val watchdogTriple = watchdogCancelReason
                                ?.takeIf { it.first == job.key }
                            val watchdog = watchdogTriple?.second
                            val watchdogThermal = watchdogTriple?.third == true
                            if (watchdog == null) {
                                // Edward lo canceló: ni diálogo ni marca de error.
                                library.rescan()
                            } else {
                                // Lo frenó el vigilante: fallido con motivo
                                // (fondo y tocado) para que no se re-encole
                                // solo, y la cola pausada porque la causa
                                // (espacio/calor) es global.
                                watchdogCancelReason = null
                                failedPrepares = failedPrepares + (job.key to watchdog)
                                queuePausedReason = watchdog
                                queuePauseOverride = false
                                // Solo el calor se puede ignorar; el
                                // espacio nunca se salta desde acá.
                                queuePauseCanOverride = watchdogThermal
                                library.rescan()
                                if (job.tapped) {
                                    prepareError = KyvPrepareError(
                                        key = job.key,
                                        name = job.name,
                                        titleId = job.titleId,
                                        basePath = job.basePath,
                                        mountPath = job.mountPath,
                                        autoLaunch = job.autoLaunch,
                                        reason = watchdog,
                                        entry = games.firstOrNull {
                                            kyvPrepareKey(it) == job.key
                                        },
                                        romfsKvpk = job.romfsKvpk,
                                        classicBytesBefore = job.classicBytesBefore,
                                        thermal = watchdogThermal,
                                    )
                                }
                            }
                        }
                        else -> {
                            // FAILED, INTERRUPTED, o DONE sin paquete.
                            val reason = if (port.phase == PortPhase.DONE) {
                                "La preparación terminó sin dejar un paquete jugable."
                            } else {
                                prepareFailureReason()
                            }
                            library.rescan()
                            if (job.tapped) {
                                prepareError = KyvPrepareError(
                                    key = job.key,
                                    name = job.name,
                                    titleId = job.titleId,
                                    basePath = job.basePath,
                                    mountPath = job.mountPath,
                                    autoLaunch = job.autoLaunch,
                                    reason = reason,
                                    entry = games.firstOrNull {
                                        kyvPrepareKey(it) == job.key
                                    },
                                    romfsKvpk = job.romfsKvpk,
                                    classicBytesBefore = job.classicBytesBefore,
                                )
                            } else {
                                failedPrepares = failedPrepares + (job.key to reason)
                            }
                        }
                    }
                    startNextPrepare()
                }
                // Sin haber visto RUNNING, este terminal es del trabajo
                // anterior y el nuevo todavía está arrancando en el
                // servicio: el guardián de abajo cubre que nunca arranque.
            }
            else -> Unit
        }
    }

    // Vigilante anti-congelamiento durante la preparación: cada 5 s mira
    // el espacio libre y el térmico; dos lecturas seguidas bajo el piso
    // de 1,5 GB (o en SEVERE) cancelan el porter antes de que el
    // almacenamiento llegue a cero y Android congele el teléfono
    // (Kimetsu 2026-12-15). El porter tiene su propio vigilante de disco;
    // este es la segunda red desde la app. El motivo se escribe antes de
    // cancelar y la rama CANCELLED lo deja fallido sin reintento solo.
    LaunchedEffect(port.running, currentPrepare?.key, ignoreThermal) {
        val job = currentPrepare ?: return@LaunchedEffect
        if (!port.running) return@LaunchedEffect
        var underFloor = 0
        var severe = 0
        var critical = 0
        while (port.running && currentPrepare?.key == job.key) {
            delay(5_000)
            if (!port.running || currentPrepare?.key != job.key) break
            val free = freeBytesNow()
            underFloor = if (free != null &&
                free < PreparedPackReuse.SPACE_MARGIN_BYTES
            ) underFloor + 1 else 0
            // «Ignorar y seguir» de Edward apaga la rama SEVERE (el porter
            // baja el ritmo solo, prep_guard.ThermalPacer); la de espacio
            // y la CRITICAL siguen cancelando siempre: CRITICAL es el
            // escalón anterior al reinicio del equipo.
            severe = if (!ignoreThermal && thermalSevere()) severe + 1 else 0
            critical = if (thermalCritical()) critical + 1 else 0
            val thermalStop = severe >= 2 && underFloor < 2 && critical < 2
            val reason = when {
                underFloor >= 2 -> "Preparación detenida para no congelar el teléfono: " +
                    "quedan ${formatGb(free ?: 0L)} libres (piso de seguridad 1,5 GB). " +
                    "Liberá espacio hasta tener el tamaño del juego + 1,5 GB libres y " +
                    "reintentá: retoma del checkpoint, sin empezar de cero."
                critical >= 2 -> "Preparación detenida para que el teléfono no se " +
                    "reinicie solo: está en calor crítico. Dejalo enfriar unos " +
                    "minutos y reintentá: retoma del checkpoint, sin empezar de cero."
                severe >= 2 -> "Preparación detenida para no congelar el teléfono: " +
                    "está muy caliente. Dejalo enfriar, o tocá «Ignorar y seguir» " +
                    "para continuar a ritmo seguro: retoma del checkpoint, sin empezar de cero."
                else -> null
            }
            if (reason != null) {
                watchdogCancelReason = Triple(job.key, reason, thermalStop)
                actions.onToast(reason)
                actions.onCancelPort()
                break
            }
        }
    }

    // Guardián de arranque: si el servicio nunca empieza (archivo ilegible,
    // servicio muerto), la cola no queda colgada en «Preparando…» para
    // siempre; ese trabajo falla con motivo y sigue el siguiente.
    LaunchedEffect(currentPrepare?.key, currentPrepare?.basePath) {
        val startedKey = currentPrepare?.key ?: return@LaunchedEffect
        delay(20_000)
        val job = currentPrepare
        if (job != null && job.key == startedKey &&
            !currentPrepareSeenRunning && !port.running
        ) {
            currentPrepare = null
            val reason = "La preparación no arrancó: el servicio no respondió. " +
                "Revisá el acceso a tus archivos y reintentá."
            if (job.tapped) {
                prepareError = KyvPrepareError(
                    key = job.key,
                    name = job.name,
                    titleId = job.titleId,
                    basePath = job.basePath,
                    mountPath = job.mountPath,
                    autoLaunch = job.autoLaunch,
                    reason = reason,
                    entry = games.firstOrNull { kyvPrepareKey(it) == job.key },
                    romfsKvpk = job.romfsKvpk,
                    classicBytesBefore = job.classicBytesBefore,
                )
            } else {
                failedPrepares = failedPrepares + (job.key to reason)
            }
            startNextPrepare()
        }
    }

    // Limpieza segura de temporales al abrir, solo sin port corriendo:
    // los *-data.partial de los puertos y los work/*/extract/*.partial de
    // una preparación interrumpida. Nunca guardados, paquetes,
    // contenedores ni checkpoints de shaders. Ninguna preparación
    // arranca hasta que esto termina (guarda en startPrepareJob), así no
    // se borra el temporal de un trabajo recién empezado; si ya había un
    // port corriendo al abrir, no se toca nada en esta sesión.
    LaunchedEffect(Unit) {
        var completed = false
        try {
            if (!port.running && currentPrepare == null) {
                val freed = withContext(Dispatchers.IO) {
                    PreparedPackReuse.cleanupPartials(
                        library.portsDirs(),
                        runCatching { library.workRoot() }.getOrNull(),
                    ) { !port.running && currentPrepare == null }
                }
                if (freed > 0) {
                    actions.onToast(
                        "Limpié temporales de una preparación interrumpida: " +
                            "${PreparedNotice.formatBytes(freed)} recuperados. " +
                            "Tus juegos, guardados y contenedores quedan como están."
                    )
                }
            }
            completed = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // La limpieza es best-effort: un fallo no bloquea la cola.
            completed = true
        } finally {
            partialCleanupDone = true
            if (completed) startNextPrepare()
        }
    }

    // Al abrir (y tras completar el primer uso): reescaneo automático
    // silencioso si ya hay carpeta, que al terminar encola lo que falte.
    LaunchedEffect(setupDone) {
        if (setupDone && !autoScanStarted) {
            autoScanStarted = true
            val folder = store.mountFolder
            if (folder.isNotBlank()) scanMountFolder(File(folder), automatic = true)
        }
    }

    // Con entorno y claves listos se encola lo que falte, pero solo con el
    // escaneo de la biblioteca publicado: antes, la lista vacía parecía
    // «sin preparar» y se re-porteaba lo ya listo (persistencia).
    LaunchedEffect(
        setupDone, environmentSetup.ready, prefs.keys,
        library.scannedOnce, library.scanning,
    ) {
        if (setupDone && environmentSetup.ready && prefs.keys.isNotBlank()) {
            enqueueAutoPrepares()
        }
    }

    // Cola pausada por batería/térmico/falta de entorno o claves: se
    // reintenta sola cada minuto, sin toasts.
    LaunchedEffect(queuePausedReason, prepareQueue.size, currentPrepare?.key) {
        while (queuePausedReason != null && prepareQueue.isNotEmpty() &&
            currentPrepare == null && !queuePauseOverride
        ) {
            delay(60_000)
            startNextPrepare()
        }
    }

    BackHandler(enabled = pickerReq == null) {
        when {
            prepareError != null -> prepareError = null
            preparedMountNotice != null -> preparedMountNotice = null
            mountOffer != null -> mountOffer = null
            backupDeleteConfirm != null -> backupDeleteConfirm = null
            backupEntry != null -> backupEntry = null
            compressConfirm != null -> compressConfirm = null
            kvpkFailureNotice != null -> kvpkFailureNotice = null
            mountFailureNotice != null -> mountFailureNotice = null
            mountNotice != null -> mountNotice = null
            detail != null -> detail = null
            confirmAdd != null -> confirmAdd = null
            showFolderPrompt -> store.updateFolderPromptDismissed(true)
            section != KyvSection.INICIO -> section = KyvSection.INICIO
        }
    }

    // Pedido de la pantalla de bloqueo de :play («Preparar paquete
    // clásico y jugar»): quedó en disco y se recoge al volver a la
    // biblioteca (y al abrirla). Actúa de verdad: encola el clásico al
    // frente y auto-lanza al terminar, como si Edward lo hubiera tocado.
    DisposableEffect(context) {
        fun takeClassicRequest() {
            val request = MountLaunchGuard.takeClassicRequest(
                File(context.filesDir, "nx2a")
            ) ?: return
            // Bloqueo de un comprimido: :play no conoce el dump y el pedido
            // viene sin base; se resuelve por title ID desde la biblioteca
            // viva y la carpeta guardada, no desde una lista capturada.
            val base = File(request.basePath).takeIf { it.isFile }
                ?: library.games.firstOrNull {
                    it.titleId.equals(request.titleId, ignoreCase = true)
                }?.let { entry ->
                    entry.mount?.baseFile?.path?.let { File(it) }
                        ?.takeIf { it.isFile } ?: entry.source
                }
                ?: store.mountEntries.firstOrNull {
                    it.appTitleId?.equals(request.titleId, ignoreCase = true) == true
                }?.baseFile?.path?.let { File(it) }?.takeIf { it.isFile }
            if (base == null) {
                actions.onToast(
                    "No encuentro el archivo base de ${request.name} para " +
                        "reparar la preparación: revisá que siga en tu carpeta"
                )
                return
            }
            // Método anterior -> paquete comprimido. Comprimido roto ->
            // paquete clásico, como pidió la pantalla de bloqueo.
            actions.onToast(
                if (request.fromCompressed) {
                    "Reparo la preparación de ${request.name} y juego"
                } else {
                    "Preparo el contenedor de ${request.name} y juego"
                }
            )
            prepare(
                base, thenPlay = true,
                romfsKvpk = !request.fromCompressed,
                keyOverride = request.titleId.ifBlank { null },
                nameOverride = request.name.ifBlank { null },
            )
        }
        takeClassicRequest()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) takeClassicRequest()
        }
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // Logros: se evalúan contra hechos observables y los nuevos avisan
    // dentro de la app. La primera siembra es silenciosa (logros viejos).
    LaunchedEffect(
        games.size, store.launches, store.favorites.size,
        store.backgroundMode, store.hasProfilePhoto, store.sessionsByTitle,
    ) {
        val facts = KyvrenAchievements.Facts(
            games = games.size,
            prepared = games.count { library.statusOf(it) == GameStatus.DONE },
            universal = games.count { it.pack?.universal == true },
            launches = store.launches,
            favorites = store.favorites.size,
            customBackground = store.backgroundMode == KyvrenStore.BG_CUSTOM,
            profilePhoto = store.hasProfilePhoto,
            sessionsByTitle = store.sessionsByTitle,
            namesByTitle = games.associate { it.titleId.uppercase() to it.label },
        )
        store.recordAchievements(facts).forEach { def ->
            actions.onToast("🏆 Logro desbloqueado: ${def.title}")
        }
    }

    Box(Modifier.fillMaxSize().background(KyvBlack)) {
        KyvrenBackground(store)
        Column(Modifier.fillMaxSize()) {
            KyvrenTopBar(store, actions)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                KyvrenSideMenu(section) { section = it }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (section) {
                        KyvSection.INICIO -> KyvrenHome(
                            games = games,
                            library = library,
                            store = store,
                            selected = selected,
                            prepareStates = prepareStates,
                            onSelect = { selectedKey = it.key },
                            onPlay = { play(it) },
                            onDetail = { detail = it },
                            onAdd = { pickGame() },
                            onPickFolder = { pickMountFolder() },
                            onSeeAll = { section = KyvSection.JUEGOS },
                        )
                        KyvSection.JUEGOS -> KyvrenGames(
                            title = "Juegos",
                            games = games,
                            library = library,
                            store = store,
                            emptyText = "Todavía no hay juegos. Agregá el primero o elegí tu carpeta de juegos: " +
                                "aparecen solos, la primera vez se preparan en segundo plano " +
                                "y después entrás directo.",
                            onSelect = { selectedKey = it.key; section = KyvSection.INICIO },
                            onPlay = { play(it) },
                            onDetail = { detail = it },
                            onAdd = { pickGame() },
                            onPickFolder = { pickMountFolder() },
                            mountScanning = mountScanning,
                            mountMissing = mountMissing,
                            prepareStates = prepareStates,
                        )
                        KyvSection.FAVORITOS -> KyvrenGames(
                            title = "Favoritos",
                            games = games.filter { store.isFavorite(it.titleId) },
                            library = library,
                            store = store,
                            emptyText = "Sin favoritos todavía. Marcá uno desde el detalle de un juego.",
                            onSelect = { selectedKey = it.key; section = KyvSection.INICIO },
                            onPlay = { play(it) },
                            onDetail = { detail = it },
                            onAdd = null,
                            onPickFolder = null,
                            mountScanning = false,
                            mountMissing = mountMissing,
                            prepareStates = prepareStates,
                        )
                        KyvSection.HISTORIAL -> KyvrenHistory(store, games) { entry ->
                            selectedKey = entry.key
                            section = KyvSection.INICIO
                        }
                        KyvSection.LOGROS -> KyvrenAchievements(store, games, library)
                        KyvSection.CONFIGURACION -> KyvrenSettings(
                            prefs = prefs,
                            store = store,
                            games = games,
                            mountIconDir = mountIconDir,
                            portRunning = port.running,
                            environmentSetup = environmentSetup,
                            envBuild = envBuild,
                            actions = actions,
                            onPickKeys = {
                                pickerReq = PickerRequest(
                                    mode = PickerMode.FILE,
                                    extensions = setOf("keys"),
                                    initial = File(Environment.getExternalStorageDirectory(), "switch"),
                                    title = "Elegí tu prod.keys",
                                    onPicked = { actions.onSetKeys(it.absolutePath) },
                                )
                            },
                            onPickFolder = { pickMountFolder() },
                            onPickFirmware = { pickFirmware() },
                            assistantModels = assistantModels,
                            assistant = assistant,
                            onRescanFolder = { rescanMountFolder() },
                            mountScanning = mountScanning,
                            onPickBackground = {
                                pickerReq = PickerRequest(
                                    mode = PickerMode.FILE,
                                    extensions = setOf("jpg", "jpeg", "png", "webp"),
                                    initial = Environment.getExternalStorageDirectory(),
                                    title = "Elegí tu imagen de fondo",
                                    onPicked = { file ->
                                        if (store.setCustomBackground(file)) {
                                            actions.onToast("Fondo aplicado")
                                        } else {
                                            actions.onToast("No pude copiar esa imagen")
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }

        // Cola de fondo: indicador discreto con cancelar, sin bloquear la
        // interfaz. La pantalla modal de preparación es solo para el juego
        // que Edward tocó (o uno que no encoló KYVREN).
        if (currentPrepare?.tapped == false || prepareQueue.isNotEmpty()) {
            KyvrenPrepareBanner(
                current = currentPrepare,
                queue = prepareQueue,
                pausedReason = queuePausedReason,
                canResume = queuePauseCanOverride,
                progress = port.progress,
                onResume = {
                    // «Ignorar y seguir»: si la pausa era por calor, el
                    // vigilante térmico queda apagado esta sesión.
                    if (queuePausedReason?.contains("caliente") == true) {
                        ignoreThermal = true
                    }
                    queuePauseOverride = true
                    queuePausedReason = null
                    startNextPrepare()
                },
                onCancelQueue = { cancelPrepareQueue() },
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 64.dp),
            )
        }
        if (port.running && currentPrepare?.tapped != false) {
            KyvrenPreparing(port, currentPrepare) { actions.onCancelPort() }
        }

        // Primer arranque: almacenamiento, entorno y prod.keys, en el mismo estilo.
        if (!setupDone || envBuild.running ||
            (envBuild.error.isNotEmpty() && envBuild.error != envErrorDismissed)
        ) {
            KyvrenSetup(
                prefs = prefs,
                onboarding = onboarding,
                environmentSetup = environmentSetup,
                envBuild = envBuild,
                actions = actions,
                onPickKeys = {
                    pickerReq = PickerRequest(
                        mode = PickerMode.FILE,
                        extensions = setOf("keys"),
                        initial = File(Environment.getExternalStorageDirectory(), "switch"),
                        title = "Elegí tu prod.keys",
                        onPicked = { actions.onSetKeys(it.absolutePath) },
                    )
                },
                firmwareImported = actions.firmware(),
                onPickFirmware = { pickFirmware() },
                mountFolder = store.mountFolder,
                onPickFolder = { pickMountFolder() },
                onDone = {
                    onboarding.openLibrary()
                    setupDone = true
                },
                // Ya entró antes y el entorno falló después: puede cerrar
                // y seguir en la biblioteca (preparar sigue bloqueado con
                // su aviso) o compartir el motivo; nunca queda atrapado
                // en la pantalla de primer uso con solo «Reintentar».
                onClose = if (setupDone && !envBuild.running) {
                    { envErrorDismissed = envBuild.error }
                } else {
                    null
                },
                onShareError = {
                    shareText(
                        "Registro de KYVREN",
                        "No se pudo preparar el entorno. Motivo:\n${envBuild.error}\n",
                    )
                },
            )
        }

        // Carpeta una sola vez: aviso tras entrar si nunca la eligió y no
        // lo cerró antes. Descartable para siempre con «Ahora no».
        if (showFolderPrompt && pickerReq == null) {
            KyvrenFolderPrompt(
                onPickFolder = {
                    store.updateFolderPromptDismissed(true)
                    pickMountFolder()
                },
                onDismiss = { store.updateFolderPromptDismissed(true) },
            )
        }

        confirmAdd?.let { file ->
            KyvrenConfirmAdd(
                file = file,
                onCancel = { confirmAdd = null },
                onPrepare = { confirmAdd = null; prepare(file, thenPlay = false, romfsKvpk = true) },
                onPrepareAndPlay = { confirmAdd = null; prepare(file, thenPlay = true, romfsKvpk = true) },
            )
        }

        detail?.let { entry ->
            KyvrenDetail(
                entry = entry,
                library = library,
                store = store,
                prepareState = prepareStates[kyvPrepareKey(entry)],
                mountMissing = entry.mount?.key?.let { it in mountMissing } == true,
                onClose = { detail = null },
                onPlay = { detail = null; play(entry) },
                onRebuild = {
                    detail = null
                    val base = baseFileFor(entry)
                    if (base != null) {
                        // Rehacer conserva el método: montado sigue
                        // montado, contenedor sigue contenedor.
                        prepare(
                            base, thenPlay = false,
                            mountPath = if (entry.pack?.romfsMount?.isNotBlank() == true)
                                base.absolutePath else null,
                            keepExtracted = entry.pack?.romfsMount?.isNotBlank() == true,
                            romfsKvpk = entry.pack?.kvpk?.compressed == true &&
                                entry.pack?.romfsMount?.isNullOrBlank() == true,
                            keyOverride = entry.titleId,
                            nameOverride = entry.label,
                        )
                    } else {
                        actions.onToast("No encuentro el archivo del juego para rehacerlo")
                    }
                },
                onShareLog = { shareLog(entry) },
                onRelocate = { detail = null; pickRelocate(entry) },
                onMountProblem = { detail = null; pickRelocatePrepared(entry) },
                firmwareImported = actions.firmware(),
                assistant = assistant,
                onSavedFix = { proposal -> reprepareAndPlay(entry, proposal) },
                onReprepare = { reprepareAndPlay(entry, null) },
                onAutoDriver = { autoDriverAndPlay(entry) },
                onImportFirmware = { pickFirmware() },
                onShareRecipe = { recipe -> shareText("Receta KYVREN", recipe) },
                onDelete = { deleteGame(entry) },
                onToast = { actions.onToast(it) },
                mountInfo = mountDetailInfo,
                onPlayMounted = {
                    detail = null
                    val base = baseFileFor(entry)
                    if (base != null) {
                        // Convertir a montaje directo sin destruir el
                        // respaldo: la extracción/contenedor actual queda
                        // hasta verificar el montaje jugando.
                        prepare(
                            base, thenPlay = true, mountPath = base.absolutePath,
                            keepExtracted = true,
                            keyOverride = entry.titleId, nameOverride = entry.label,
                        )
                    } else actions.onToast("No encuentro el archivo base del juego")
                },
                onPlayClassic = { detail = null; launchPrepared(entry) },
                onDeleteClassic = { deleteClassicLeftover(entry) },
                onCompress = { compressConfirm = entry },
                onReturnClassic = { returnToClassic(entry, thenPlay = false) },
                onBackupOriginal = { backupEntry = entry },
            )
        }

        // Confirmación clara antes de comprimir: estimación, qué se
        // conserva y que nada se borra si la verificación falla.
        compressConfirm?.let { entry ->
            KyvrenCompressConfirm(
                entry = entry,
                onClose = { compressConfirm = null },
                onCompress = { classicBytes, thenPlay ->
                    compressGame(entry, classicBytes, thenPlay)
                },
                onShareLog = { shareLog(entry) },
            )
        }

        // Fase 4: oferta de respaldo del original y confirmación final de
        // borrado, solo tras copia verificada. Conservarlo también se dice
        // con su costo honesto, sin esconder el método anterior.
        backupEntry?.let { entry ->
            KyvrenBackupOriginalDialog(
                entry = entry,
                progress = backupProgress,
                onChooseDestination = { backupLauncher.launch(null) },
                onKeep = {
                    backupEntry = null
                    actions.onToast(
                        "Tu archivo original queda en el teléfono, en tu carpeta"
                    )
                },
                onClose = { if (backupProgress == null) backupEntry = null },
            )
        }
        backupDeleteConfirm?.let { (entry, verifiedFiles) ->
            KyvrenDeleteOriginalDialog(
                entry = entry,
                files = verifiedFiles,
                onDelete = {
                    backupDeleteConfirm = null
                    val bytesBefore = verifiedFiles.sumOf { it.length() }
                    scope.launch {
                        val (deleted, failed) = withContext(Dispatchers.IO) {
                            OriginalBackup.deleteOriginals(verifiedFiles)
                        }
                        detail = null
                        library.rescan()
                        actions.onToast(
                            when {
                                failed.isEmpty() ->
                                    "Original respaldado y borrado del teléfono: " +
                                        PreparedNotice.formatBytes(bytesBefore) +
                                        " recuperados. El juego sigue " +
                                        "desde su contenedor verificado"
                                deleted.isNotEmpty() ->
                                    "Borré parte del original; no pude borrar " +
                                        failed.joinToString(", ") { it.name } +
                                        " y sigue en tu carpeta"
                                else ->
                                    "No pude borrar el original del teléfono: " +
                                        "sigue en tu carpeta y tu respaldo " +
                                        "verificado queda donde lo elegiste"
                            }
                        )
                    }
                },
                onKeep = {
                    backupDeleteConfirm = null
                    actions.onToast(
                        "Respaldo verificado listo y tu original queda en el teléfono"
                    )
                },
            )
        }

        // Guardián del contenedor: motivo exacto, compartir registro y volver a
        // clásico (o probar el comprimido de nuevo como elección explícita).
        kvpkFailureNotice?.let { (entry, reason) ->
            KyvrenKvpkFailureNotice(
                entry = entry,
                reason = reason,
                baseThere = baseFileFor(entry) != null,
                onClose = { kvpkFailureNotice = null },
                onReturnClassic = { returnToClassic(entry, thenPlay = true) },
                onRetryCompressed = {
                    kvpkFailureNotice = null
                    val pack = entry.pack
                    scope.launch {
                        if (pack != null) {
                            withContext(Dispatchers.IO) {
                                KvpkLibrary.clearFailure(pack.pack)
                            }
                        }
                        launchPrepared(entry)
                    }
                },
                onShareLog = { shareLog(entry) },
            )
        }

        mountNotice?.let { entry ->
            KyvrenMountNotice(
                entry = entry,
                mountMissing = entry.mount?.key?.let { it in mountMissing } == true,
                onClose = { mountNotice = null },
                onPrepare = { thenPlay ->
                    mountNotice = null
                    val source = entry.mount?.mainFile?.path?.let { File(it) }
                        ?.takeIf { it.isFile }
                    if (source != null) {
                        prepare(
                            source, thenPlay = thenPlay, romfsKvpk = true,
                            keyOverride = kyvPrepareKey(entry),
                            nameOverride = entry.label,
                        )
                    } else actions.onToast("No encuentro el archivo del juego")
                },
                onRelocate = { mountNotice = null; pickRelocate(entry) },
                onShareLog = { shareLog(entry) },
            )
        }

        // Fallo de una preparación tocada (o tocada para ver): motivo real
        // y salidas, nunca silencio.
        prepareError?.let { error ->
            KyvrenPrepareErrorDialog(
                error = error,
                onClose = { prepareError = null },
                onIgnoreThermal = {
                    // Edward decide seguir pese al calor: vigilante
                    // térmico apagado esta sesión y retoma del checkpoint.
                    ignoreThermal = true
                    queuePauseOverride = true
                    queuePausedReason = null
                    prepareError = null
                    requestPrepare(
                        KyvPrepareJob(
                            key = error.key,
                            name = error.name,
                            titleId = error.titleId,
                            basePath = error.basePath,
                            mountPath = error.mountPath,
                            tapped = true,
                            autoLaunch = error.autoLaunch,
                            romfsKvpk = error.romfsKvpk,
                            classicBytesBefore = error.classicBytesBefore,
                        )
                    )
                },
                onRetry = {
                    prepareError = null
                    requestPrepare(
                        KyvPrepareJob(
                            key = error.key,
                            name = error.name,
                            titleId = error.titleId,
                            basePath = error.basePath,
                            mountPath = error.mountPath,
                            tapped = true,
                            autoLaunch = error.autoLaunch,
                            romfsKvpk = error.romfsKvpk,
                            classicBytesBefore = error.classicBytesBefore,
                        )
                    )
                },
                onPrepareClassic = {
                    prepareError = null
                    requestPrepare(
                        KyvPrepareJob(
                            key = error.key,
                            name = error.name,
                            titleId = error.titleId,
                            basePath = error.basePath,
                            mountPath = null,
                            tapped = true,
                            autoLaunch = error.autoLaunch,
                        )
                    )
                },
                onShareLog = {
                    // Aunque no haya paquete (Ori detenido en «rewrite»):
                    // zip con motivo + stage logs + run-summary si existe.
                    shareFailureLog(
                        name = error.name,
                        titleId = error.titleId,
                        facts = GameLog.facts(error.name, error.titleId, "", "") +
                            "archivo: ${error.basePath}\n",
                        reason = "No se pudo preparar. Motivo:\n${error.reason}\n",
                        pack = error.entry?.pack?.pack,
                    )
                },
            )
        }

        // El juego falló al volver de :play: mismo diálogo que la otra
        // cara, con salidas que actúan en KYVREN (reconstruir, repreparar
        // clásico, compartir el registro) y cerrar.
        crash?.let { report ->
            val entry = games.firstOrNull {
                it.titleId.equals(report.titleId, ignoreCase = true)
            }
            CrashDialog(
                crash = report,
                canRebuild = entry?.pack != null,
                onRebuild = {
                    val pack = entry?.pack
                    onCrashHandled()
                    if (pack != null && pack.romfsMount.isNotBlank() &&
                        !pack.kvpk.compressed && entry != null
                    ) {
                        play(entry)
                    } else if (pack != null) {
                        actions.onRunRebuild(pack.pack, report.name)
                    }
                },
                onPortAgain = {
                    onCrashHandled()
                    val base = entry?.mount?.baseFile?.path?.let { File(it) }
                        ?.takeIf { it.isFile }
                        ?: entry?.pack?.romfsMount?.takeIf { it.isNotBlank() }
                            ?.substringBefore(':')?.let { File(it) }
                            ?.takeIf { it.isFile }
                        ?: entry?.source
                    if (base != null) {
                        prepare(
                            base, thenPlay = true,
                            romfsKvpk = entry?.pack?.kvpk?.compressed == true,
                            keyOverride = report.titleId.ifBlank { null },
                            nameOverride = report.name.ifBlank { null },
                        )
                    } else {
                        actions.onToast(
                            "No encuentro el archivo del juego para reprepararlo",
                        )
                    }
                },
                onReport = {
                    onCrashHandled()
                    if (entry != null) {
                        shareLog(entry)
                    } else {
                        shareText(
                            "Registro de ${report.name}",
                            "El juego falló. ID ${report.titleId}\n",
                        )
                    }
                },
                onClose = onCrashHandled,
                recovery = bootRecovery,
                onUndoRecovery = if (bootRecovery?.actions?.isNotEmpty() == true) {
                    {
                        onCrashHandled()
                        onUndoBootRecovery()
                    }
                } else {
                    null
                },
            )
        }
        audioResumeOffer?.let { offer ->
            val entry = games.firstOrNull {
                it.titleId.equals(offer.titleId, ignoreCase = true)
            }
            AudioResumeDialog(
                offer = offer,
                canRebuild = entry?.pack != null,
                onResume = {
                    onAudioResumeOfferHandled()
                    if (entry != null) play(entry)
                    else actions.onToast("No encuentro ese juego en la biblioteca")
                },
                onRebuild = {
                    val pack = entry?.pack
                    onAudioResumeOfferHandled()
                    if (pack != null && pack.romfsMount.isNotBlank() &&
                        !pack.kvpk.compressed && entry != null
                    ) {
                        play(entry)
                    } else if (pack != null) {
                        actions.onRunRebuild(pack.pack, offer.name)
                    }
                },
                onClose = onAudioResumeOfferHandled,
            )
        }

        pickerReq?.let { req ->
            val volumes = remember(context, locale) { StorageVolumes.list(context, locale) }
            Box(Modifier.fillMaxSize().background(KyvBlack)) {
                FilePickerScreen(
                    req = req,
                    volumes = volumes,
                    onPicked = { f -> pickerReq = null; req.onPicked(f) },
                    onCancel = { pickerReq = null },
                )
            }
        }
    }
}

/** Fondo negro con franjas diagonales rojas brillantes y la zona derecha personalizable. */
@Composable
private fun KyvrenBackground(store: KyvrenStore) {
    Box(Modifier.fillMaxSize().background(KyvBlack)) {
        if (store.backgroundMode == KyvrenStore.BG_CUSTOM) {
            val bmp = remember(store.backgroundMode) {
                try {
                    android.graphics.BitmapFactory.decodeFile(store.customBackgroundFile().absolutePath)
                        ?.asImageBitmap()
                } catch (e: Exception) {
                    null
                }
            }
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            listOf(Color.Black.copy(alpha = 0.88f), Color.Black.copy(alpha = 0.35f))
                        )
                    )
                )
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (store.backgroundMode == KyvrenStore.BG_CLOUDS) {
                // Nubes oscuras al atardecer en la zona derecha, dibujadas propias.
                val cloud = Color(0xFF2A2438)
                val glow = Color(0xFF5A1E2E)
                drawCircle(glow, radius = h * 0.55f, center = Offset(w * 0.86f, h * 0.18f), alpha = 0.55f)
                drawCircle(cloud, radius = h * 0.34f, center = Offset(w * 0.72f, h * 0.10f), alpha = 0.8f)
                drawCircle(cloud, radius = h * 0.42f, center = Offset(w * 0.94f, h * 0.16f), alpha = 0.85f)
                drawCircle(cloud, radius = h * 0.26f, center = Offset(w * 0.82f, h * 0.30f), alpha = 0.7f)
            }
            if (store.backgroundMode != KyvrenStore.BG_BLACK) {
                // Franjas diagonales rojas con brillo, como la referencia.
                fun slash(x0: Float, width: Float, color: Color, alpha: Float) {
                    val p = Path().apply {
                        moveTo(w * x0, 0f)
                        lineTo(w * (x0 + width), 0f)
                        lineTo(w * (x0 + width - 0.42f), h)
                        lineTo(w * (x0 - 0.42f), h)
                        close()
                    }
                    drawPath(p, color, alpha = alpha)
                }
                slash(0.52f, 0.16f, KyvRedDark, 0.85f)
                slash(0.60f, 0.055f, KyvRed, 0.95f)
                slash(0.34f, 0.028f, KyvRed, 0.8f)
                slash(0.16f, 0.10f, KyvRedDark, 0.55f)
            }
        }
    }
}

@Composable
private fun KyvrenTopBar(store: KyvrenStore, actions: AppActions) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf("") }
    var battery by remember { mutableStateOf(-1) }
    var wifi by remember { mutableStateOf(false) }
    var profileDialog by remember { mutableStateOf(false) }
    // Selector de imagen del sistema: sin permisos nuevos, la foto se
    // copia a la carpeta propia y persiste entre sesiones.
    val pickProfilePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openInputStream(uri)?.let { store.setProfilePhoto(it) }
            }.getOrNull() == true
            actions.onToast(if (ok) "Foto de perfil aplicada" else "No pude copiar esa imagen")
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            clock = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
            // Sin ACCESS_NETWORK_STATE esto lanza SecurityException: el indicador de
            // wifi jamás debe tumbar la app, así que cualquier fallo se lee como "sin wifi".
            wifi = runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }.getOrDefault(false)
            delay(20_000)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher),
            contentDescription = "KYVREN",
            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Box(Modifier.width(1.5.dp).height(30.dp).background(Color.White.copy(alpha = 0.35f)))
        Spacer(Modifier.width(12.dp))
        Text("KYV", color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        Text("REN", color = KyvRed, fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        Spacer(Modifier.weight(1f))
        Text(clock, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(14.dp))
        Icon(
            if (wifi) Icons.Filled.Wifi else Icons.Filled.WifiOff,
            contentDescription = if (wifi) "Wi-Fi conectado" else "Sin Wi-Fi",
            tint = KyvWhite,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        if (battery >= 0) {
            Text("$battery%", color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(12.dp))
        }
        Box(
            Modifier.size(38.dp).clip(CircleShape).border(2.dp, KyvRed, CircleShape)
                .background(Color(0xFF1A1A20))
                .clickable {
                    if (store.hasProfilePhoto) profileDialog = true
                    else pickProfilePhoto.launch("image/*")
                },
            contentAlignment = Alignment.Center,
        ) {
            val photo: ImageBitmap? = if (store.hasProfilePhoto) {
                key(store.profilePhotoVersion) {
                    val bmp by rememberGameIcon(store.profilePhotoFile().absolutePath, 256)
                    bmp
                }
            } else {
                null
            }
            if (photo != null) {
                Image(
                    bitmap = photo,
                    contentDescription = "Tu foto de perfil",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Filled.Person, contentDescription = "Tu perfil", tint = KyvWhite, modifier = Modifier.size(22.dp))
            }
        }
    }
    if (profileDialog) {
        AlertDialog(
            onDismissRequest = { profileDialog = false },
            title = { Text("Tu foto de perfil") },
            text = { Text("Podés cambiarla por otra de tu galería o quitarla.") },
            confirmButton = {
                TextButton(onClick = {
                    profileDialog = false
                    pickProfilePhoto.launch("image/*")
                }) { Text("Cambiar foto") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        profileDialog = false
                        store.clearProfilePhoto()
                        actions.onToast("Foto de perfil quitada")
                    }) { Text("Quitar") }
                    TextButton(onClick = { profileDialog = false }) { Text("Cancelar") }
                }
            },
        )
    }
}

@Composable
private fun KyvrenSideMenu(section: KyvSection, onSelect: (KyvSection) -> Unit) {
    Column(
        Modifier.width(196.dp).fillMaxHeight().padding(start = 0.dp, end = 10.dp, top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        KyvSection.entries.forEach { item ->
            val selected = item == section
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp))
                    .background(
                        if (selected) Brush.horizontalGradient(listOf(KyvRed, KyvRedDark))
                        else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    )
                    .clickable { onSelect(item) }
                    .padding(horizontal = 18.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected) {
                    Box(Modifier.width(3.dp).height(22.dp).background(KyvWhite))
                    Spacer(Modifier.width(12.dp))
                }
                Icon(item.icon, contentDescription = item.label, tint = KyvWhite, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    item.label,
                    color = KyvWhite,
                    fontSize = 17.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

/** Portada de un juego: su propio icono del paquete; sin paquete, arte propio con su inicial. */
@Composable
private fun KyvrenCover(entry: GameEntry, modifier: Modifier = Modifier) {
    val bmp: ImageBitmap? by rememberGameIcon(
        entry.pack?.icon?.absolutePath ?: entry.mount?.icon, 512
    )
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(KyvPanel)) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!,
                contentDescription = entry.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val hues = listOf(
                listOf(Color(0xFF7A1020), Color(0xFFE5383B)),
                listOf(Color(0xFF0D2B26), Color(0xFF2E7D6B)),
                listOf(Color(0xFF1D1040), Color(0xFF5B3BD8)),
                listOf(Color(0xFF5C2E08), Color(0xFFD8842E)),
                listOf(Color(0xFF0A2450), Color(0xFF2E6BD8)),
                listOf(Color(0xFF4D0A2E), Color(0xFFD82E8A)),
            )
            val colors = hues[(entry.titleId.hashCode() and Int.MAX_VALUE) % hues.size]
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(colors, start = Offset(0f, 0f), end = Offset(300f, 300f))
                ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    entry.label.take(1).uppercase(),
                    color = KyvWhite,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Black,
                )
            }
        }
    }
}

@Composable
private fun KyvrenHome(
    games: List<GameEntry>,
    library: LibraryState,
    store: KyvrenStore,
    selected: GameEntry?,
    prepareStates: Map<String, KyvPrepareState>,
    onSelect: (GameEntry) -> Unit,
    onPlay: (GameEntry) -> Unit,
    onDetail: (GameEntry) -> Unit,
    onAdd: () -> Unit,
    onPickFolder: () -> Unit,
    onSeeAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(end = 18.dp)) {
        if (selected == null) {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Tu consola, sin ports ni perfiles", color = KyvWhite, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Elegí tu carpeta de juegos y aparecen solos: la primera vez se " +
                        "preparan en segundo plano y después entrás directo. O agregá " +
                        "uno y lo prepara con la capa universal.",
                    color = KyvMuted, fontSize = 16.sp,
                )
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KyvrenRedButton("Elegir carpeta de juegos", Icons.Filled.Folder) { onPickFolder() }
                    KyvrenRedButton("Agregar un juego", Icons.Filled.Add) { onAdd() }
                }
            }
        } else {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                // Juego destacado grande con borde rojo brillante y botón Jugar.
                Box(
                    Modifier.weight(1.25f).fillMaxHeight(0.92f)
                        .border(2.5.dp, KyvRed, RoundedCornerShape(16.dp))
                        .clickable { onDetail(selected) }
                ) {
                    KyvrenCover(selected, Modifier.fillMaxSize())
                    Column(
                        Modifier.align(Alignment.BottomStart).padding(16.dp),
                    ) {
                        Text(
                            selected.label,
                            color = KyvWhite,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.clip(RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))
                                .background(Color.Black.copy(alpha = 0.82f))
                                .clickable { onPlay(selected) }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = KyvWhite, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when {
                                    library.statusOf(selected) == GameStatus.DONE -> "Jugar"
                                    prepareStates[kyvPrepareKey(selected)] ==
                                        KyvPrepareState.PREPARING -> "Preparando…"
                                    prepareStates[kyvPrepareKey(selected)] ==
                                        KyvPrepareState.QUEUED -> "En cola"
                                    prepareStates[kyvPrepareKey(selected)] ==
                                        KyvPrepareState.FAILED -> "Ver el error"
                                    else -> "Preparar y jugar"
                                },
                                color = KyvWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (selected.mount != null && selected.pack == null) {
                        Text(
                            when (prepareStates[kyvPrepareKey(selected)]) {
                                KyvPrepareState.PREPARING -> "PREPARANDO…"
                                KyvPrepareState.QUEUED -> "EN COLA"
                                KyvPrepareState.FAILED -> "NO SE PUDO PREPARAR"
                                null -> "TOCAR PARA PREPARAR"
                            },
                            color = KyvWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                                .background(KyvRed, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    val selectedKvpk = selected.pack?.kvpk ?: KvpkLibrary.NONE
                    if (selectedKvpk.ready) {
                        Text(
                            "CONTENEDOR · " + PreparedNotice.formatBytes(
                                selectedKvpk.bytes
                            ),
                            color = KyvWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                                .background(KyvRed, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    } else if (selectedKvpk.broken) {
                        Text(
                            "CONTENEDOR · NO SE PUEDE LEER",
                            color = KyvWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                                .background(KyvRed, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    } else if (selected.pack?.romfsMount?.isNotBlank() == true) {
                        Text(
                            "MONTADO · ORIGINAL",
                            color = KyvWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                                .background(KyvRed, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    } else if (selected.pack?.universal == true) {
                        Text(
                            "SIN PERFIL",
                            color = KyvWhite,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                                .background(KyvRed, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                // Fila de portadas a la derecha del destacado.
                LazyRow(
                    Modifier.weight(1.6f).fillMaxHeight(0.92f),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    items(games.filter { it.key != selected.key }, key = { it.key }) { entry ->
                        Column(Modifier.width(148.dp)) {
                            KyvrenCover(
                                entry,
                                Modifier.fillMaxWidth().height(190.dp)
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                    .clickable { onSelect(entry) },
                            )
                            Spacer(Modifier.height(7.dp))
                            Text(
                                entry.label, color = KyvWhite, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    item {
                        Column(Modifier.width(148.dp)) {
                            Box(
                                Modifier.fillMaxWidth().height(190.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(KyvPanel)
                                    .border(1.dp, KyvRed.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                    .clickable { onAdd() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Filled.Add, contentDescription = null, tint = KyvRed, modifier = Modifier.size(40.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("Agregar juego", color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.height(7.dp))
                            Text("Sin perfil, directo", color = KyvMuted, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                    item {
                        Column(Modifier.width(148.dp)) {
                            Box(
                                Modifier.fillMaxWidth().height(190.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(KyvPanel)
                                    .border(1.dp, KyvRed.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                    .clickable { onPickFolder() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Filled.Folder, contentDescription = null, tint = KyvRed, modifier = Modifier.size(40.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("Carpeta de juegos", color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.height(7.dp))
                            Text("Se preparan solos", color = KyvMuted, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        // Juegos Recientes
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(24.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text("Juegos Recientes", color = KyvWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clickable { onSeeAll() }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Ver todos", color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KyvWhite, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        val recent = store.history.mapNotNull { h ->
            games.firstOrNull { it.titleId.equals(h.titleId, ignoreCase = true) }
        }.distinctBy { it.key }.ifEmpty { games }
        if (recent.isEmpty()) {
            Text("Todavía no jugaste nada en KYVREN.", color = KyvMuted, fontSize = 14.sp)
            Spacer(Modifier.height(26.dp))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recent.take(12), key = { it.key }) { entry ->
                    KyvrenCover(
                        entry,
                        Modifier.width(128.dp).height(96.dp)
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                            .clickable { onSelect(entry) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun KyvrenRedButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(Brush.horizontalGradient(listOf(KyvRed, KyvRedDark)))
            .clickable { onClick() }
            .padding(horizontal = 22.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = KyvWhite, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(9.dp))
        Text(label, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun KyvrenGames(
    title: String,
    games: List<GameEntry>,
    library: LibraryState,
    store: KyvrenStore,
    emptyText: String,
    onSelect: (GameEntry) -> Unit,
    onPlay: (GameEntry) -> Unit,
    onDetail: (GameEntry) -> Unit,
    onAdd: (() -> Unit)?,
    onPickFolder: (() -> Unit)?,
    mountScanning: Boolean,
    mountMissing: Set<String>,
    prepareStates: Map<String, KyvPrepareState>,
) {
    Column(Modifier.fillMaxSize().padding(end = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(26.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text(title, color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (mountScanning) {
                Spacer(Modifier.width(14.dp))
                Text("Leyendo tu carpeta…", color = KyvMuted, fontSize = 14.sp)
            }
            Spacer(Modifier.weight(1f))
            if (onPickFolder != null) {
                KyvrenRedButton("Elegir carpeta de juegos", Icons.Filled.Folder) { onPickFolder() }
                Spacer(Modifier.width(10.dp))
            }
            if (onAdd != null) KyvrenRedButton("Agregar juego", Icons.Filled.Add) { onAdd() }
        }
        Spacer(Modifier.height(16.dp))
        if (games.isEmpty()) {
            Text(emptyText, color = KyvMuted, fontSize = 16.sp)
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 150.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                gridItems(games, key = { it.key }) { entry ->
                    Column {
                        Box {
                            KyvrenCover(
                                entry,
                                Modifier.fillMaxWidth().height(170.dp)
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                    .clickable { onSelect(entry) },
                            )
                            if (store.isFavorite(entry.titleId)) {
                                Icon(
                                    Icons.Filled.Star, contentDescription = "Favorito",
                                    tint = Color(0xFFFFC531),
                                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp),
                                )
                            }
                            Row(
                                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                                    .clip(CircleShape).background(KyvRed)
                                    .clickable { onPlay(entry) }.padding(9.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Jugar", tint = KyvWhite, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                        Row(
                            Modifier.fillMaxWidth().clickable { onDetail(entry) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).heightIn(max = 580.dp).verticalScroll(rememberScrollState())) {
                                Text(
                                    entry.label, color = KyvWhite, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val entryKvpk = entry.pack?.kvpk ?: KvpkLibrary.NONE
                                Text(
                                    when {
                                        entryKvpk.ready ->
                                            ContainerSpace.statusText(entryKvpk)
                                                ?: "Listo"
                                        entryKvpk.broken ->
                                            "Contenedor con un problema"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount?.takeIf { it.isNotBlank() }?.let { mount ->
                                                MountLibrary.missingOrigins(mount) { File(it).isFile }
                                                    .isNotEmpty()
                                            } == true ->
                                            "Archivo no encontrado"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount?.isNotBlank() == true ->
                                            "Listo · montado desde el original"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount.isNullOrBlank() &&
                                            entry.mount?.hasBase == true ->
                                            "Listo"
                                        library.statusOf(entry) == GameStatus.DONE && entry.pack?.universal == true ->
                                            "Listo · sin perfil"
                                        library.statusOf(entry) == GameStatus.DONE -> "Listo"
                                        entry.mount != null && entry.mount.key in mountMissing ->
                                            "Archivo no encontrado"
                                        prepareStates[kyvPrepareKey(entry)] ==
                                            KyvPrepareState.PREPARING -> "Preparando…"
                                        prepareStates[kyvPrepareKey(entry)] ==
                                            KyvPrepareState.QUEUED -> "En cola"
                                        prepareStates[kyvPrepareKey(entry)] ==
                                            KyvPrepareState.FAILED ->
                                            "No se pudo preparar · tocar para ver"
                                        library.statusOf(entry) == GameStatus.PORTING -> "Preparando…"
                                        entry.mount != null -> buildString {
                                            append("Tocar para preparar")
                                            entry.mount.version?.let { append(" · versión $it") }
                                        }
                                        entry.source != null -> "Tocar para preparar"
                                        else -> "Archivo no encontrado"
                                    },
                                    color = KyvMuted, fontSize = 12.5.sp,
                                )
                            }
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Detalle", tint = KyvMuted, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KyvrenHistory(store: KyvrenStore, games: List<GameEntry>, onOpen: (GameEntry) -> Unit) {
    Column(Modifier.fillMaxSize().padding(end = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(26.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text("Historial", color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        if (store.history.isEmpty()) {
            Text("Todavía no jugaste nada en KYVREN. Tu historial va a aparecer acá.", color = KyvMuted, fontSize = 16.sp)
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                store.history.forEach { h ->
                    val entry = games.firstOrNull { it.titleId.equals(h.titleId, ignoreCase = true) }
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(KyvPanel.copy(alpha = 0.88f))
                            .clickable(enabled = entry != null) { entry?.let(onOpen) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry != null) {
                            KyvrenCover(entry, Modifier.size(58.dp))
                            Spacer(Modifier.width(14.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(h.name, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                SimpleDateFormat("d 'de' MMMM, h:mm a", Locale("es")).format(Date(h.at)),
                                color = KyvMuted, fontSize = 13.sp,
                            )
                        }
                        if (entry != null) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KyvMuted)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun KyvrenAchievements(store: KyvrenStore, games: List<GameEntry>, library: LibraryState) {
    val facts = KyvrenAchievements.Facts(
        games = games.size,
        prepared = games.count { library.statusOf(it) == GameStatus.DONE },
        universal = games.count { it.pack?.universal == true },
        launches = store.launches,
        favorites = store.favorites.size,
        customBackground = store.backgroundMode == KyvrenStore.BG_CUSTOM,
        profilePhoto = store.hasProfilePhoto,
        sessionsByTitle = store.sessionsByTitle,
        namesByTitle = games.associate { it.titleId.uppercase() to it.label },
    )
    val catalog = KyvrenAchievements.catalog(facts)
    val satisfied = KyvrenAchievements.satisfied(facts)
    Column(Modifier.fillMaxSize().padding(end = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(26.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text("Logros", color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(14.dp))
            Text(
                "${catalog.count { it.id in satisfied }} de ${catalog.size}",
                color = KyvMuted, fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Logros de KYVREN: hechos reales de tu consola, guardados con su fecha. " +
                "Los niveles de adentro de cada juego no se pueden detectar sin leer su memoria, " +
                "así que no se inventan.",
            color = KyvMuted, fontSize = 13.5.sp,
        )
        Spacer(Modifier.height(16.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 240.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            gridItems(catalog) { def ->
                val unlocked = def.id in satisfied
                val at = store.achievementUnlocks[def.id]
                Row(
                    Modifier.clip(RoundedCornerShape(16.dp))
                        .background(KyvPanel.copy(alpha = 0.9f))
                        .border(
                            1.dp,
                            if (unlocked) KyvRed.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.10f),
                            RoundedCornerShape(16.dp),
                        )
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape)
                            .background(if (unlocked) KyvRed else Color(0xFF23232B)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (unlocked) Icons.Filled.EmojiEvents else Icons.Filled.Lock,
                            contentDescription = null,
                            tint = if (unlocked) KyvWhite else KyvMuted,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(def.title, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(def.description, color = KyvMuted, fontSize = 13.sp)
                        Text(
                            when {
                                unlocked && at != null -> "Desbloqueado el " +
                                    SimpleDateFormat("d 'de' MMMM 'de' yyyy", Locale("es"))
                                        .format(Date(at))
                                unlocked -> "Desbloqueado"
                                else -> "Bloqueado"
                            },
                            color = if (unlocked) KyvRed else KyvMuted,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KyvrenSettings(
    prefs: PrefsStore,
    store: KyvrenStore,
    games: List<GameEntry>,
    mountIconDir: File,
    portRunning: Boolean,
    environmentSetup: EnvironmentSetup,
    envBuild: EnvBuildState,
    actions: AppActions,
    onPickKeys: () -> Unit,
    onPickFolder: () -> Unit,
    onPickFirmware: () -> Unit,
    onRescanFolder: () -> Unit,
    mountScanning: Boolean,
    onPickBackground: () -> Unit,
    assistantModels: AgentModelStore,
    assistant: AssistantFixClient,
) {
    Column(
        Modifier.fillMaxSize().padding(end = 18.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(26.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text("Configuración", color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }

        KyvrenSettingCard(
            icon = Icons.Filled.Wallpaper,
            title = "Fondo",
            desc = "La zona derecha del tablero. Poné tu imagen o elegí un fondo de KYVREN.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Franjas rojas", store.backgroundMode == KyvrenStore.BG_STRIPES) {
                    store.updateBackground(KyvrenStore.BG_STRIPES)
                }
                KyvrenChip("Nubes", store.backgroundMode == KyvrenStore.BG_CLOUDS) {
                    store.updateBackground(KyvrenStore.BG_CLOUDS)
                }
                KyvrenChip("Negro", store.backgroundMode == KyvrenStore.BG_BLACK) {
                    store.updateBackground(KyvrenStore.BG_BLACK)
                }
                KyvrenChip("Mi imagen", store.backgroundMode == KyvrenStore.BG_CUSTOM) { onPickBackground() }
            }
        }

        KyvrenSettingCard(
            icon = Icons.Filled.Folder,
            title = "Carpeta de juegos",
            desc = when {
                mountScanning -> "Leyendo tu carpeta: nombre, versión e icono de cada juego."
                store.mountFolder.isBlank() ->
                    "Elegí la carpeta donde guardás tus juegos y aparecen solos: la primera " +
                        "vez cada juego se prepara en segundo plano y después entra directo."
                !File(store.mountFolder).isDirectory ->
                    "${store.mountFolder} ya no está donde estaba. Tu biblioteca guardada queda " +
                        "como estaba: elegí la carpeta de nuevo para re-escanearla."
                else -> "${store.mountFolder} · ${store.mountEntries.size} juegos en tu carpeta. " +
                    "KYVREN la revisa solo al abrir y prepara en segundo plano los que " +
                    "falten; re-escaneá si querés forzarlo."
            },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenRedButton("Elegir carpeta de juegos", Icons.Filled.Folder) { onPickFolder() }
                if (store.mountFolder.isNotBlank()) {
                    KyvrenRedButton("Reescanear", Icons.Filled.Refresh) { onRescanFolder() }
                }
            }
        }

        KyvrenSettingCard(
            icon = Icons.Filled.VpnKey,
            title = "prod.keys",
            desc = if (prefs.keys.isBlank()) "Todavía no elegiste tu archivo de claves."
            else prefs.keys,
        ) {
            KyvrenRedButton("Elegir prod.keys", Icons.Filled.VpnKey) { onPickKeys() }
        }

        // Sistema Dual Fase 4: el asistente de firmware propio. El consumo
        // ya existía (MainActivity pasa la carpeta importada al porter y
        // extract_sysdata saca las fuentes al paquete); lo que faltaba en
        // KYVREN era verlo, importarlo y saber qué juego lo pide. Nunca se
        // descarga firmware: solo el volcado de la consola del jugador.
        KyvrenSettingCard(
            icon = Icons.Filled.Lock,
            title = FirmwareAssistant.TITLE,
            desc = FirmwareAssistant.description(
                actions.firmware(), games.map { it.titleId },
            ),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenRedButton(
                    if (actions.firmware().isBlank()) "Importar firmware de mi consola"
                    else "Reimportar firmware",
                    Icons.Filled.Lock,
                ) { onPickFirmware() }
                if (actions.firmware().isNotBlank()) {
                    KyvrenChip("Quitar firmware", false) { actions.onClearFirmware() }
                }
            }
        }

        KyvrenSettingCard(
            icon = Icons.Filled.SportsEsports,
            title = "Entorno",
            desc = when {
                envBuild.running -> "Preparando el entorno… ${envBuild.progress}%"
                envBuild.error.isNotEmpty() -> "Algo falló: ${envBuild.error}"
                environmentSetup.ready -> "Listo. La capa universal puede preparar juegos."
                else -> "Todavía no está preparado. Se descarga una sola vez."
            },
        ) {
            if (envBuild.running) {
                LinearProgressIndicator(
                    progress = { envBuild.progress / 100f },
                    color = KyvRed,
                    trackColor = Color.White.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)),
                )
            } else {
                KyvrenRedButton(
                    if (environmentSetup.ready) "Reconstruir entorno" else "Preparar entorno",
                    Icons.Filled.Refresh,
                ) { envBuild.start("desde la configuración de KYVREN") }
            }
        }

        KyvrenSettingCard(
            icon = Icons.Filled.Person,
            title = "Permisos",
            desc = if (actions.storageOk()) "Acceso a tus archivos: concedido."
            else "KYVREN necesita acceso a tus archivos para leer tus juegos.",
        ) {
            if (!actions.storageOk()) {
                KyvrenRedButton("Dar acceso", Icons.Filled.CheckCircle) { actions.onAskStorage() }
            }
        }

        // Fase 4: espacio real en Configuración. Total de contenedores
        // verificados medido en disco y limpieza de la caché desechable
        // (capturas, texturas transcodificadas, miniaturas y cachés de
        // shaders que se reconstruyen solas). Nunca guardados ni
        // contenedores jugables: el borrado va por lista cerrada de
        // nombres en ContainerSpace y pide dos toques.
        var containerTotals by remember {
            mutableStateOf<ContainerSpace.ContainerTotals?>(null)
        }
        var disposableBytes by remember { mutableStateOf<Long?>(null) }
        var cacheConfirm by remember { mutableStateOf(false) }
        val cacheScope = rememberCoroutineScope()
        LaunchedEffect(games) {
            val measured = withContext(Dispatchers.IO) {
                ContainerSpace.containerTotals(games) to
                    ContainerSpace.disposableBytes(
                        ContainerSpace.disposableRoots(games, mountIconDir)
                    )
            }
            containerTotals = measured.first
            disposableBytes = measured.second
        }
        KyvrenSettingCard(
            icon = Icons.Filled.Delete,
            title = "Espacio de tus juegos",
            desc = if (containerTotals == null || disposableBytes == null) {
                "Midiendo tus contenedores y la caché desechable…"
            } else {
                ContainerSpace.settingsText(containerTotals!!, disposableBytes!!)
            },
        ) {
            KyvrenRedButton(
                when {
                    portRunning -> "Esperá a que termine la preparación"
                    cacheConfirm -> "Tocá de nuevo para limpiar la caché desechable"
                    else -> "Limpiar caché desechable"
                },
                Icons.Filled.Delete,
            ) {
                if (!portRunning) {
                    if (!cacheConfirm) {
                        cacheConfirm = true
                    } else {
                        cacheConfirm = false
                        cacheScope.launch {
                            val freed = withContext(Dispatchers.IO) {
                                ContainerSpace.clearDisposable(
                                    ContainerSpace.disposableRoots(games, mountIconDir)
                                )
                            }
                            disposableBytes = withContext(Dispatchers.IO) {
                                ContainerSpace.disposableBytes(
                                    ContainerSpace.disposableRoots(games, mountIconDir)
                                )
                            }
                            actions.onToast(
                                if (freed > 0) {
                                    "Caché desechable limpia: " +
                                        "${PreparedNotice.formatBytes(freed)} " +
                                        "liberados. Tus guardados y contenedores quedan"
                                } else {
                                    "No había caché desechable para limpiar"
                                }
                            )
                        }
                    }
                }
            }
        }

        // Sistema Dual Fase 3: el Modo Turbo, prendido por defecto. El coste
        // térmico se dice en la descripción antes de activarlo; el OFF se
        // respeta en todos los juegos (DM_TURBO en env.txt al arrancar).
        var turbo by remember {
            mutableStateOf(prefs.bool(PrefsStore.TURBO_MODE, TurboMode.DEFAULT_ENABLED))
        }
        KyvrenSettingCard(
            icon = Icons.Filled.PlayArrow,
            title = TurboMode.TITLE,
            desc = TurboMode.description(turbo),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Activado", turbo) {
                    turbo = true
                    prefs.put(PrefsStore.TURBO_MODE, true)
                }
                KyvrenChip("Desactivado", !turbo) {
                    turbo = false
                    prefs.put(PrefsStore.TURBO_MODE, false)
                }
            }
        }

        // EmuFlow y modos graficos (idea de Emu Native, propio):
        // generacion 30->60 sin Lossless.dll y menos calor con
        // presupuesto termico. Default apagado/Normal: como hoy.
        var emuflow by remember {
            mutableStateOf(prefs.bool(PrefsStore.EMUFLOW, false))
        }
        var gfxMode by remember {
            mutableStateOf((prefs.str(PrefsStore.GFX_MODE, "0").toIntOrNull() ?: 0).coerceIn(0, 2))
        }
        KyvrenSettingCard(
            icon = Icons.Filled.PlayArrow,
            title = "EmuFlow y modos gráficos",
            desc = "EmuFlow genera el frame intermedio 30 a 60 sin " +
                "Lossless.dll, con presupuesto térmico: si el teléfono " +
                "calienta, el generado descansa y sale solo el real. " +
                "Speed = EmuFlow + menos calor. Normal = como hoy. " +
                "Quality = sin EmuFlow, imagen intacta. En FighterZ " +
                "EmuFlow ya viene prendido; el menú del juego lo " +
                "apaga en vivo.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("EmuFlow sí", emuflow) {
                    emuflow = true
                    prefs.put(PrefsStore.EMUFLOW, true)
                }
                KyvrenChip("EmuFlow no", !emuflow) {
                    emuflow = false
                    prefs.put(PrefsStore.EMUFLOW, false)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Speed", gfxMode == 1) {
                    gfxMode = 1
                    prefs.put(PrefsStore.GFX_MODE, "1")
                }
                KyvrenChip("Normal", gfxMode == 0) {
                    gfxMode = 0
                    prefs.put(PrefsStore.GFX_MODE, "0")
                }
                KyvrenChip("Quality", gfxMode == 2) {
                    gfxMode = 2
                    prefs.put(PrefsStore.GFX_MODE, "2")
                }
            }
        }

        // Vulkan 1.1 rapido universal: barreras estrechas y mitad de
        // submissions en todos los juegos, sin bajar calidad. Cada
        // juego puede volver atras en su detalle si un titulo falla.
        var vk11 by remember {
            mutableStateOf(prefs.bool(PrefsStore.VK11_FAST, true))
        }
        KyvrenSettingCard(
            icon = Icons.Filled.PlayArrow,
            title = "Vulkan 1.1 rápido para todos",
            desc = "Menos CPU y GPU en todos los juegos: barreras " +
                "estrechas y mitad de submissions, misma calidad. " +
                "Si un juego falla, en su detalle podés apagarlo solo " +
                "para ese juego.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Activado", vk11) {
                    vk11 = true
                    prefs.put(PrefsStore.VK11_FAST, true)
                }
                KyvrenChip("Desactivado", !vk11) {
                    vk11 = false
                    prefs.put(PrefsStore.VK11_FAST, false)
                }
            }
        }

        // Cache de descriptor sets entre submissions universal: el
        // cuello de CPU medido por frame. Cada juego puede volver
        // atras en su detalle si un titulo falla.
        var xset by remember {
            mutableStateOf(prefs.bool(PrefsStore.XSETCACHE, true))
        }
        KyvrenSettingCard(
            icon = Icons.Filled.PlayArrow,
            title = "Descriptor cache para todos",
            desc = "Reusa descriptor sets idénticos entre frames en " +
                "todos los juegos: menos CPU, FPS más estables y " +
                "menos calor, misma calidad. Si un juego falla, en " +
                "su detalle podés apagarlo solo para ese juego.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Activado", xset) {
                    xset = true
                    prefs.put(PrefsStore.XSETCACHE, true)
                }
                KyvrenChip("Desactivado", !xset) {
                    xset = false
                    prefs.put(PrefsStore.XSETCACHE, false)
                }
            }
        }

        // Rendimiento para todos los juegos: shader cache PLUS,
        // dirty-hot, presupuesto de pipelines, afinidad y termico.
        var perfAll by remember {
            mutableStateOf(prefs.bool(PrefsStore.PERF_ALL, true))
        }
        KyvrenSettingCard(
            icon = Icons.Filled.PlayArrow,
            title = "Rendimiento para todos los juegos",
            desc = "Shader cache compartido entre juegos, cero tirones " +
                "de pipelines, rastreo inteligente, hilos criticos a " +
                "núcleos grandes y menos calor, misma calidad. Si un " +
                "juego falla, en su detalle podés apagarlo solo para " +
                "ese juego.",
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KyvrenChip("Activado", perfAll) {
                    perfAll = true
                    prefs.put(PrefsStore.PERF_ALL, true)
                }
                KyvrenChip("Desactivado", !perfAll) {
                    perfAll = false
                    prefs.put(PrefsStore.PERF_ALL, false)
                }
            }
        }

        // Driver universal: el de Configuración manda en todos los
        // juegos, salvo el que tenga driver propio elegido en su
        // detalle. Sin universal elegido, todo como hoy (automático).
        KyvrenSettingCard(
            icon = Icons.Filled.SportsEsports,
            title = "Driver para todos los juegos",
            desc = "El driver Vulkan universal: se aplica a todos tus juegos al " +
                "arrancar. Si un juego tiene driver propio en su detalle, ese " +
                "manda sobre este. Automático deja que KYVREN elija el Turnip " +
                "de tu GPU en cada juego, como hoy.",
        ) {
            KyvrenGlobalDriverSection(prefs) { actions.onToast(it) }
        }

        // Sistema Dual Fase 5: el asistente conectado (Edward revirtió su
        // decisión de quitar la IA). La clave la escribe él aquí y queda
        // en su teléfono; sin asistente la tarjeta de diagnóstico igual
        // funciona con reglas conocidas.
        KyvrenSettingCard(
            icon = Icons.Filled.Star,
            title = "Asistente para arreglos",
            desc = "Propuestas de una línea desde la corrida real de cada juego, " +
                "validadas antes de aplicarse y solo con tu toque.",
        ) {
            KyvrenAssistantSettings(assistantModels, assistant) { actions.onToast(it) }
        }

        KyvrenSettingCard(
            icon = Icons.Filled.EmojiEvents,
            title = "Acerca de KYVREN",
            desc = "Versión ${actions.version()} · Capa universal beta: tus juegos corren sin port y sin " +
                "perfil, a velocidad nativa, con el driver del sistema. Cada quien trae sus juegos y " +
                "sus prod.keys; KYVREN no trae código ni archivos de Nintendo.",
        ) {}
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun KyvrenSettingCard(
    icon: ImageVector,
    title: String,
    desc: String,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(KyvPanel.copy(alpha = 0.9f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = KyvRed, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, color = KyvWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Text(desc, color = KyvMuted, fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun KyvrenChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = KyvWhite,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) KyvRed else Color(0xFF23232B))
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

/** Primer arranque en el estilo KYVREN: almacenamiento, entorno y prod.keys. */
@Composable
private fun KyvrenSetup(
    prefs: PrefsStore,
    onboarding: OnboardingState,
    environmentSetup: EnvironmentSetup,
    envBuild: EnvBuildState,
    actions: AppActions,
    onPickKeys: () -> Unit,
    firmwareImported: String,
    onPickFirmware: () -> Unit,
    mountFolder: String,
    onPickFolder: () -> Unit,
    onDone: () -> Unit,
    onClose: (() -> Unit)? = null,
    onShareError: (() -> Unit)? = null,
) {
    val storageOk = actions.storageOk()
    val envReady = environmentSetup.ready && !envBuild.running
    val keysOk = prefs.keys.isNotBlank()
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(560.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .verticalScroll(rememberScrollState())
                .padding(28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Row {
                        Text("KYV", color = KyvWhite, fontSize = 28.sp, fontWeight = FontWeight.Black)
                        Text("REN", color = KyvRed, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    }
                    Text("Tu consola, sin ports ni perfiles", color = KyvMuted, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(22.dp))
            KyvrenSetupRow(
                done = storageOk,
                title = "Acceso a tus archivos",
                desc = "Para leer tus juegos desde el almacenamiento.",
                actionLabel = "Dar acceso",
                onAction = { actions.onAskStorage() },
            )
            Spacer(Modifier.height(14.dp))
            KyvrenSetupRow(
                done = envReady,
                title = "Entorno",
                desc = when {
                    envBuild.running -> "Descargando y preparando… ${envBuild.progress}%"
                    envBuild.error.isNotEmpty() -> "Algo falló: ${envBuild.error}"
                    envReady -> "Listo."
                    else -> "Se descarga una sola vez (unos 260 MB) y queda en KYVREN."
                },
                actionLabel = if (envBuild.error.isNotEmpty()) "Reintentar" else "Preparar",
                onAction = { envBuild.start("primer arranque de KYVREN") },
                busy = envBuild.running,
                progress = envBuild.progress,
            )
            Spacer(Modifier.height(14.dp))
            KyvrenSetupRow(
                done = keysOk,
                title = "Tu prod.keys",
                desc = if (keysOk) prefs.keys else "El archivo de claves de tu consola. KYVREN no trae ninguno.",
                actionLabel = "Elegir",
                onAction = onPickKeys,
            )
            Spacer(Modifier.height(14.dp))
            // Firmware opcional y saltable: nunca bloquea Entrar. Solo el
            // volcado de la consola de Edward, con su texto legal.
            KyvrenSetupRow(
                done = firmwareImported.isNotBlank(),
                title = "${FirmwareAssistant.TITLE} (opcional)",
                desc = if (firmwareImported.isNotBlank()) {
                    "Importado: $firmwareImported. Solo lo piden algunos juegos, " +
                        "para sus fuentes del sistema."
                } else {
                    "Podés saltarlo y hacerlo después en Configuración. " +
                        FirmwareAssistant.LEGAL
                },
                actionLabel = "Importar",
                onAction = onPickFirmware,
            )
            Spacer(Modifier.height(14.dp))
            // Carpeta opcional en el primer uso: elegida una vez, los juegos
            // aparecen solos y se preparan en segundo plano.
            KyvrenSetupRow(
                done = mountFolder.isNotBlank(),
                title = "Tu carpeta de juegos (opcional)",
                desc = if (mountFolder.isNotBlank()) {
                    mountFolder
                } else {
                    "Elegila una vez y los juegos aparecen solos: la primera vez " +
                        "se preparan en segundo plano y después entrás directo. " +
                        "Podés saltarlo y elegirla después."
                },
                actionLabel = "Elegir",
                onAction = onPickFolder,
            )
            Spacer(Modifier.height(24.dp))
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (storageOk && envReady && keysOk) {
                            Brush.horizontalGradient(listOf(KyvRed, KyvRedDark))
                        } else {
                            Brush.horizontalGradient(listOf(Color(0xFF33333D), Color(0xFF33333D)))
                        }
                    )
                    .clickable(enabled = storageOk && envReady && keysOk) { onDone() }
                    .padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = KyvWhite, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(9.dp))
                Text("Entrar a KYVREN", color = KyvWhite, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            if (envBuild.error.isNotEmpty() && onShareError != null) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KyvrenChip("Compartir registro", false) { onShareError?.invoke() }
                    if (onClose != null) {
                        Text(
                            "Cerrar",
                            color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .clickable { onClose?.invoke() }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KyvrenSetupRow(
    done: Boolean,
    title: String,
    desc: String,
    actionLabel: String,
    onAction: () -> Unit,
    busy: Boolean = false,
    progress: Int = 0,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .background(if (done) KyvRed else Color(0xFF23232B)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (done) Icons.Filled.CheckCircle else Icons.Filled.Lock,
                contentDescription = null,
                tint = if (done) KyvWhite else KyvMuted,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(desc, color = KyvMuted, fontSize = 13.sp, maxLines = 10, overflow = TextOverflow.Ellipsis)
            if (busy) {
                Spacer(Modifier.height(7.dp))
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    color = KyvRed,
                    trackColor = Color.White.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)),
                )
            }
        }
        if (!done && !busy) {
            Spacer(Modifier.width(12.dp))
            Text(
                actionLabel,
                color = KyvWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(KyvRed)
                    .clickable { onAction() }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

/**
 * Indicador discreto de la cola de fondo: qué se está preparando, cuántos
 * esperan, si está pausada y por qué, con cancelar. Nunca bloquea la
 * interfaz como la pantalla modal del juego tocado.
 */
@Composable
private fun KyvrenPrepareBanner(
    current: KyvPrepareJob?,
    queue: List<KyvPrepareJob>,
    pausedReason: String?,
    canResume: Boolean,
    progress: Float,
    onResume: () -> Unit,
    onCancelQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = when {
        pausedReason != null && current == null -> pausedReason
        current != null && !current.tapped -> buildString {
            append("Preparando en segundo plano: ${current.name}")
            append(" · ${(progress.coerceIn(0f, 1f) * 100).toInt()}%")
            if (queue.isNotEmpty()) append(" · ${queue.size} en cola")
        }
        queue.firstOrNull()?.tapped == true ->
            "Tu juego va primero en la cola: ${queue.first().name}" +
                if (queue.size > 1) " · ${queue.size - 1} más en cola" else ""
        queue.isNotEmpty() -> "En cola para preparar: ${queue.size} " +
            if (queue.size == 1) "juego" else "juegos"
        else -> return
    }
    Row(
        modifier
            .clip(RoundedCornerShape(999.dp))
            .background(KyvPanel.copy(alpha = 0.96f))
            .border(1.dp, KyvRed.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 440.dp),
        )
        if (canResume && pausedReason != null && current == null) {
            Spacer(Modifier.width(14.dp))
            Text(
                "Ignorar y seguir",
                color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(KyvRed)
                    .clickable { onResume() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Text(
            "Cancelar cola",
            color = KyvMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                .background(Color(0xFF23232B))
                .clickable { onCancelQueue() }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Aviso de carpeta una sola vez tras entrar: elegirla o cerrarlo para siempre. */
@Composable
private fun KyvrenFolderPrompt(onPickFolder: () -> Unit, onDismiss: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(520.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                "Tu carpeta de juegos",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Elegila una vez y tus juegos aparecen solos, con nombre y portada: " +
                    "la primera vez cada uno se prepara en segundo plano y después " +
                    "entrás directo, tocando Jugar. KYVREN la revisa solo al abrir.",
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton("Elegir carpeta de juegos", Icons.Filled.Folder) {
                    onPickFolder()
                }
                Text(
                    "Ahora no",
                    color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .clickable { onDismiss() }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
        }
    }
}

/**
 * Una preparación que Edward tocó falló: se dice el motivo real disponible
 * y las salidas (reintentar, paquete clásico si era montaje, compartir el
 * registro). Los fallos de fondo no abren esto: marcan su tarjeta.
 */
@Composable
private fun KyvrenPrepareErrorDialog(
    error: KyvPrepareError,
    onClose: () -> Unit,
    onIgnoreThermal: () -> Unit,
    onRetry: () -> Unit,
    onPrepareClassic: () -> Unit,
    onShareLog: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                "No se pudo preparar ${error.name}",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                error.reason,
                color = KyvMuted, fontSize = 13.5.sp,
                maxLines = 8, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (error.thermal) {
                    KyvrenRedButton(
                        "Ignorar y seguir", Icons.Filled.PlayArrow,
                    ) { onIgnoreThermal() }
                }
                KyvrenRedButton("Reintentar", Icons.Filled.Refresh) { onRetry() }
                if (error.mountPath != null || error.romfsKvpk) {
                    Text(
                        "Reparar la preparación",
                        color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF23232B))
                            .clickable { onPrepareClassic() }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenChip("Compartir registro", false) { onShareLog() }
                Text(
                    "Cerrar",
                    color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .clickable { onClose() }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** Preparando un juego: progreso real del motor, sin pantalla muerta. */
@Composable
private fun KyvrenPreparing(
    port: PortState,
    job: KyvPrepareJob? = null,
    onCancel: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(520.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                when {
                    job?.romfsKvpk == true -> "Preparando el contenedor de ${job.name}"
                    job != null -> "Preparando ${job.name}"
                    else -> "Preparando tu juego"
                },
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (job?.romfsKvpk == true) {
                    "Guardando el juego en su contenedor verificado. " +
                        (if (job.classicBytesBefore > 0) {
                            "La preparación anterior ocupa " +
                                PreparedNotice.formatBytes(job.classicBytesBefore) + ". "
                        } else {
                            ""
                        }) +
                        "Nada se borra si la verificación falla."
                } else {
                    "Sin perfil y sin porteo: la capa universal deduce todo de los archivos del juego."
                },
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                port.stageName.ifBlank { "Trabajando…" },
                color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            )
            if (port.stageStep.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(port.stageStep, color = KyvMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(
                progress = { port.progress.coerceIn(0f, 1f) },
                color = KyvRed,
                trackColor = Color.White.copy(alpha = 0.15f),
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "${(port.progress * 100).toInt()}%",
                color = KyvMuted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "Cancelar",
                color = KyvWhite,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFF23232B))
                    .clickable { onCancel() }
                    .padding(horizontal = 20.dp, vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun KyvrenConfirmAdd(
    file: File,
    onCancel: () -> Unit,
    onPrepare: () -> Unit,
    onPrepareAndPlay: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(520.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text("Agregar juego", color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(file.name, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "KYVREN lo prepara con la capa universal: sin perfil, sin etapa de porteo. " +
                    "La primera vez puede tardar unos minutos; después entra directo.",
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton("Preparar y jugar", Icons.Filled.PlayArrow) { onPrepareAndPlay() }
                Text(
                    "Solo preparar",
                    color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFF23232B))
                        .clickable { onPrepare() }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                )
                Text(
                    "Cancelar",
                    color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .clickable { onCancel() }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
        }
    }
}

/** Detalle y Gestionar en una sola hoja: jugar, favorito, registro, rehacer. */
@Composable
private fun KyvrenDetail(
    entry: GameEntry,
    library: LibraryState,
    store: KyvrenStore,
    prepareState: KyvPrepareState?,
    mountMissing: Boolean,
    onClose: () -> Unit,
    onPlay: () -> Unit,
    onRebuild: () -> Unit,
    onShareLog: () -> Unit,
    onRelocate: () -> Unit,
    onMountProblem: () -> Unit,
    firmwareImported: String = "",
    assistant: AssistantFixClient,
    onSavedFix: (StubFix.Proposal) -> Unit,
    onReprepare: () -> Unit,
    onAutoDriver: () -> Unit,
    onImportFirmware: () -> Unit,
    onShareRecipe: (String) -> Unit,
    onDelete: () -> Unit,
    onToast: (String) -> Unit,
    mountInfo: KyvMountDetailInfo? = null,
    onPlayMounted: () -> Unit = {},
    onPlayClassic: () -> Unit = {},
    onDeleteClassic: () -> Unit = {},
    onCompress: () -> Unit = {},
    onReturnClassic: () -> Unit = {},
    onBackupOriginal: () -> Unit = {},
) {
    val done = library.statusOf(entry) == GameStatus.DONE
    val kvpk = mountInfo?.kvpk ?: entry.pack?.kvpk ?: KvpkLibrary.NONE
    val mount = entry.mount
    // Fase 7: orígenes montados que ya no están (original movido/borrado).
    val missingOrigins = MountLibrary.missingOrigins(entry.pack?.romfsMount ?: "") {
        File(it).isFile
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.width(640.dp)
                .fillMaxHeight(0.94f)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(24.dp),
        ) {
            KyvrenCover(entry, Modifier.width(190.dp).height(230.dp))
            Spacer(Modifier.width(22.dp))
            // Con diagnóstico, la hoja crece más que la pantalla en
            // horizontal: sin scroll, Compartir/Eliminar quedaban fuera.
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        entry.label, color = KyvWhite, fontSize = 24.sp,
                        fontWeight = FontWeight.Black, modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Filled.Close, contentDescription = "Cerrar", tint = KyvMuted,
                        modifier = Modifier.size(26.dp).clickable { onClose() },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        when {
                            kvpk.ready ->
                                append(
                                    ContainerSpace.statusText(kvpk)
                                        ?: "Listo"
                                )
                            kvpk.broken ->
                                append("Contenedor con un problema")
                            done && missingOrigins.isNotEmpty() ->
                                append("Archivo original no encontrado")
                            done && entry.pack?.romfsMount?.isNotBlank() == true ->
                                append("Tocar Jugar para preparar el contenedor verificado")
                            done -> append("Listo")
                            mount != null && mountMissing -> append("Archivo no encontrado")
                            prepareState == KyvPrepareState.PREPARING -> append("Preparando…")
                            prepareState == KyvPrepareState.QUEUED -> append("En cola")
                            prepareState == KyvPrepareState.FAILED ->
                                append("No se pudo preparar · tocar para ver")
                            mount != null -> append(
                                "Tocar para preparar · la primera vez se prepara en " +
                                    "segundo plano y después entra directo"
                            )
                            entry.source != null -> append("Tocar para preparar")
                            else -> append("Archivo no encontrado")
                        }
                        if (entry.pack?.universal == true) append(" · sin perfil (capa universal)")
                        if (entry.pack?.display?.isNotBlank() == true) append(" · versión ${entry.pack.display}")
                        if (mount?.version != null) append(" · versión ${mount.version}")
                        if (mount != null && mount.updateCount > 0) {
                            append(" · ${mount.updateCount} actualización")
                            if (mount.updateCount > 1) append("es")
                        }
                        if (mount != null && mount.dlcCount > 0) append(" · ${mount.dlcCount} DLC")
                    },
                    color = KyvMuted, fontSize = 14.sp,
                )
                Text(
                    if (mount != null && mount.appTitleId == null) "Sin identificar todavía"
                    else "ID ${entry.titleId}",
                    color = KyvMuted, fontSize = 12.5.sp,
                )
                entry.pack?.romfsMount?.takeIf { it.isNotBlank() }?.let { origin ->
                    // Fase 6: origen es la lista base:actualización:DLC.
                    val origins = origin.split(':').filter { it.isNotBlank() }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Origen: " + origins.joinToString(", "),
                        color = KyvMuted, fontSize = 12.5.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (missingOrigins.isNotEmpty()) {
                            "Ya no está: " + missingOrigins.joinToString(", ") { File(it).name } +
                                ". Reubicalo para preparar el contenedor; tus guardados quedan."
                        } else {
                            "Tu archivo original: de ahí se prepara el contenedor verificado."
                        },
                        color = KyvMuted, fontSize = 12.5.sp,
                    )
                }
                if (mount != null) {
                    Spacer(Modifier.height(8.dp))
                    mount.files.forEach { f ->
                        Text(
                            when (f.kind) {
                                "base" -> "Base · ${f.fileName}"
                                "update" -> "Actualización · ${f.fileName}"
                                "dlc" -> "DLC · ${f.fileName}"
                                else -> f.fileName
                            },
                            color = KyvMuted, fontSize = 12.5.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    MountLibrary.reasonText(mount.reason)?.let { reason ->
                        Spacer(Modifier.height(8.dp))
                        Text(reason, color = KyvMuted, fontSize = 13.sp)
                    }
                }
                // Sistema Dual Fase 4: si este juego pide las fuentes del
                // sistema, se dice aquí qué falta o que ya está cubierto.
                FirmwareAssistant.gameLine(entry.titleId, firmwareImported)?.let { line ->
                    Spacer(Modifier.height(8.dp))
                    Text(line, color = KyvMuted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(20.dp))
                KyvrenRedButton(
                    when {
                        done -> "Jugar"
                        prepareState == KyvPrepareState.PREPARING -> "Preparando…"
                        prepareState == KyvPrepareState.QUEUED -> "En cola"
                        prepareState == KyvPrepareState.FAILED -> "Ver el error"
                        else -> "Preparar y jugar"
                    },
                    Icons.Filled.PlayArrow,
                ) { onPlay() }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KyvrenChip(
                        if (store.isFavorite(entry.titleId)) "★ Favorito" else "☆ Favorito",
                        store.isFavorite(entry.titleId),
                    ) { store.toggleFavorite(entry.titleId) }
                    // Siempre visible, también si el juego no funciona (Fase 5).
                    KyvrenChip("Compartir registro", false) { onShareLog() }
                    if (mount != null && mountMissing) {
                        KyvrenChip("Reubicar archivo", false) { onRelocate() }
                    }
                    if (done && missingOrigins.isNotEmpty()) {
                        KyvrenChip("Reubicar archivo", false) { onMountProblem() }
                    }
                    if (mount == null && entry.source != null) {
                        KyvrenChip("Rehacer paquete", false) { onRebuild() }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    if (mount != null && entry.pack == null) {
                        "Está en tu carpeta. La primera vez se prepara su " +
                            "contenedor en segundo plano (o al tocar Preparar y jugar) " +
                            "y después entra directo."
                    } else {
                        "Si algo falla al jugar, compartí el registro: dice qué pidió el juego y qué faltó."
                    },
                    color = KyvMuted, fontSize = 12.5.sp,
                )
                // Pulido del montaje: espacio del clásico, camino preferido
                // y borrado solo verificado + toque de Edward.
                if ((done || kvpk.compressed) && entry.pack != null) {
                    Spacer(Modifier.height(16.dp))
                    KyvrenMountSpaceSection(
                        entry = entry,
                        info = mountInfo,
                        onPlayMounted = onPlayMounted,
                        onPlayClassic = onPlayClassic,
                        onDeleteClassic = onDeleteClassic,
                        onCompress = onCompress,
                        onReturnClassic = onReturnClassic,
                        onBackupOriginal = onBackupOriginal,
                        onShareLog = onShareLog,
                    )
                }
                if (entry.pack != null) {
                    Spacer(Modifier.height(16.dp))
                    KyvrenDriverSection(entry = entry, onToast = onToast)
                }
                Spacer(Modifier.height(16.dp))
                KyvrenDiagnosisCard(
                    entry = entry,
                    firmwareImported = firmwareImported.isNotBlank(),
                    assistant = assistant,
                    onSavedFix = onSavedFix,
                    onReprepare = onReprepare,
                    onAutoDriver = onAutoDriver,
                    onImportFirmware = onImportFirmware,
                    onShareLog = onShareLog,
                    onShareRecipe = onShareRecipe,
                    onDelete = onDelete,
                    onToast = onToast,
                )
            }
        }
    }
}



/**
 * Driver Vulkan universal de Configuración: automático (como hoy), el
 * del sistema, cualquier driver instalado, descargar uno del catálogo
 * (repositorio K11MCH1/AdrenoToolsDrivers y demás) o agregar uno desde
 * un archivo (.zip de AdrenoTools o .so suelto). Queda guardado en las
 * preferencias y se aplica a todos los juegos al arrancar, salvo el que
 * tenga driver propio en su detalle, que manda sobre este.
 */
@Composable
private fun KyvrenGlobalDriverSection(prefs: PrefsStore, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<Driver>>(emptyList()) }
    var row by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val drivers = withContext(Dispatchers.IO) {
            runCatching { Drivers.ensureShipped(context) }
            runCatching { Drivers.list(context) }.getOrDefault(emptyList())
        }
        installed = drivers
        row = prefs.globalDriver()
        loaded = true
    }

    fun choose(driver: String?, label: String) {
        if (busy) return
        prefs.setGlobalDriver(driver)
        row = driver
        onToast("Driver para todos los juegos: $label. Se aplica al próximo arranque de cada juego")
    }

    fun download(release: DriverRelease) {
        if (busy) return
        busy = true
        onToast("Descargando ${release.title}…")
        scope.launch {
            val result = DriverCatalog.download(context, release) { }
            busy = false
            result.onSuccess { driver ->
                installed = withContext(Dispatchers.IO) {
                    runCatching { Drivers.list(context) }.getOrDefault(installed)
                }
                choose(driver.library.absolutePath, driver.label)
            }.onFailure {
                onToast("No pude descargar ${release.title}: revisá tu conexión")
            }
        }
    }

    val pickDriver = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var name = "driver.zip"
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val at = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (at >= 0 && cursor.moveToFirst()) {
                            cursor.getString(at)?.takeIf { it.isNotBlank() }?.let { name = it }
                        }
                    }
                    val dir = File(context.cacheDir, "driver_import").apply { mkdirs() }
                    val file = File(dir, name.substringAfterLast('/'))
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("sin lectura")
                    input.use { stream ->
                        file.outputStream().use { stream.copyTo(it) }
                    }
                    Drivers.install(context, file).getOrThrow()
                }
            }
            busy = false
            result.onSuccess { driver ->
                installed = withContext(Dispatchers.IO) {
                    runCatching { Drivers.list(context) }.getOrDefault(installed)
                }
                choose(driver.library.absolutePath, driver.label)
            }.onFailure {
                onToast("Ese archivo no es un driver válido: tiene que ser el .zip de AdrenoTools o un .so")
            }
        }
    }

    val currentRow = row
    val currentLabel = when {
        !loaded -> "leyendo…"
        currentRow == null -> "Automático"
        currentRow == "" -> "Sistema"
        else -> installed.firstOrNull { it.library.absolutePath == currentRow }?.label
            ?: File(currentRow).parentFile?.name ?: "manual"
    }
    Text(
        "Actual: $currentLabel. Los de descargar salen del repositorio oficial " +
            "de drivers AdrenoTools (K11MCH1/AdrenoToolsDrivers) y de " +
            "StevenMXZ/Vauzi-17; se instalan y quedan elegidos solos.",
        color = KyvMuted, fontSize = 12.5.sp,
    )
    Spacer(Modifier.height(10.dp))
    KyvrenChip("Automático", loaded && row == null) { choose(null, "Automático") }
    Spacer(Modifier.height(8.dp))
    KyvrenChip("Sistema", loaded && row == "") { choose("", "Sistema") }
    installed.forEach { driver ->
        Spacer(Modifier.height(8.dp))
        KyvrenChip(driver.label, row == driver.library.absolutePath) {
            choose(driver.library.absolutePath, driver.label)
        }
    }
    DriverCatalog.RELEASES
        .filter { release -> installed.none { it.name.equals(release.metaName, true) } }
        .forEach { release ->
            Spacer(Modifier.height(8.dp))
            val compat = if (release.compatible642L) " · compatible con tu Adreno 642L" else ""
            val source = if (release.repo.isNotBlank()) " · ${release.repo}" else ""
            KyvrenChip("Descargar ${release.title}$compat$source", false) { download(release) }
        }
    Spacer(Modifier.height(8.dp))
    KyvrenChip("Agregar driver desde archivo…", false) {
        if (!busy) pickDriver.launch(arrayOf("*/*"))
    }
    if (busy) {
        Spacer(Modifier.height(8.dp))
        Text("Trabajando…", color = KyvMuted, fontSize = 12.5.sp)
    }
}

/**
 * Driver Vulkan de este juego, elegido a mano: automático (KYVREN elige
 * el Turnip de la GPU), el del sistema, cualquier driver instalado,
 * descargar uno del catálogo o agregar uno desde un archivo (.zip de
 * AdrenoTools o .so suelto). Solo escribe la fila DM_VK_DRIVER del
 * paquete de este juego; la elección manual gana sobre el automático y
 * los demás juegos no se tocan. Se aplica al próximo arranque.
 */
@Composable
private fun KyvrenDriverSection(entry: GameEntry, onToast: (String) -> Unit) {
    val pack = entry.pack?.pack ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember(entry.titleId) { mutableStateOf<List<Driver>>(emptyList()) }
    var row by remember(entry.titleId) { mutableStateOf<String?>(null) }
    var rowIsGlobal by remember(entry.titleId) { mutableStateOf(false) }
    var rowIsAuto by remember(entry.titleId) { mutableStateOf(false) }
    var fallbackReason by remember(entry.titleId) { mutableStateOf("") }
    var loaded by remember(entry.titleId) { mutableStateOf(false) }
    var busy by remember(entry.titleId) { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            installed = withContext(Dispatchers.IO) {
                runCatching { Drivers.ensureShipped(context) }
                runCatching { Drivers.list(context) }.getOrDefault(emptyList())
            }
            row = withContext(Dispatchers.IO) {
                runCatching { StubFixStore.manualDriver(pack) }.getOrNull()
            }
            rowIsGlobal = withContext(Dispatchers.IO) {
                runCatching { StubFixStore.manualDriverIsGlobal(pack) }.getOrDefault(false)
            }
            rowIsAuto = withContext(Dispatchers.IO) {
                runCatching { StubFixStore.manualDriverIsAuto(pack) }.getOrDefault(false)
            }
            fallbackReason = withContext(Dispatchers.IO) {
                runCatching { StubFixStore.driverFallbackReason(pack) }.getOrDefault("")
            }
            loaded = true
        }
    }
    LaunchedEffect(entry.titleId) { refresh() }

    fun choose(driver: String?, label: String) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { StubFixStore.setManualDriver(pack, driver) }.isSuccess
            }
            busy = false
            if (ok) {
                row = driver
                rowIsGlobal = false
                rowIsAuto = false
                onToast("Driver de este juego: $label. Se aplica al próximo arranque")
            } else onToast("No pude guardar el driver de este juego")
        }
    }

    fun download(release: DriverRelease) {
        if (busy) return
        busy = true
        onToast("Descargando ${release.title}…")
        scope.launch {
            val result = DriverCatalog.download(context, release) { }
            busy = false
            result.onSuccess { driver ->
                installed = withContext(Dispatchers.IO) {
                    runCatching { Drivers.list(context) }.getOrDefault(installed)
                }
                choose(driver.library.absolutePath, driver.label)
            }.onFailure {
                onToast("No pude descargar ${release.title}: revisá tu conexión")
            }
        }
    }

    val pickDriver = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var name = "driver.zip"
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val at = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (at >= 0 && cursor.moveToFirst()) {
                            cursor.getString(at)?.takeIf { it.isNotBlank() }?.let { name = it }
                        }
                    }
                    val dir = File(context.cacheDir, "driver_import").apply { mkdirs() }
                    val file = File(dir, name.substringAfterLast('/'))
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("sin lectura")
                    input.use { stream ->
                        file.outputStream().use { stream.copyTo(it) }
                    }
                    Drivers.install(context, file).getOrThrow()
                }
            }
            busy = false
            result.onSuccess { driver ->
                installed = withContext(Dispatchers.IO) {
                    runCatching { Drivers.list(context) }.getOrDefault(installed)
                }
                choose(driver.library.absolutePath, driver.label)
            }.onFailure {
                onToast("Ese archivo no es un driver válido: tiene que ser el .zip de AdrenoTools o un .so")
            }
        }
    }

    val currentRow = row
    val baseLabel = when {
        !loaded -> "leyendo…"
        currentRow == null -> "Automático"
        currentRow == "" -> "Sistema"
        else -> installed.firstOrNull { it.library.absolutePath == currentRow }?.label
            ?: File(currentRow).parentFile?.name ?: "manual"
    }
    val currentLabel = when {
        rowIsGlobal -> "$baseLabel (universal de Configuración)"
        rowIsAuto -> "$baseLabel (automático)"
        else -> baseLabel
    }
    Text("Driver de este juego", color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Text(
        "Actual: $currentLabel. Automático deja que KYVREN elija el Turnip de tu GPU; " +
            "si elegís uno a mano, ese manda solo en este juego. Los de descargar salen " +
            "del repositorio oficial de drivers AdrenoTools (K11MCH1/AdrenoToolsDrivers) " +
            "y de StevenMXZ/Vauzi-17; se instalan y quedan elegidos solos.",
        color = KyvMuted, fontSize = 12.5.sp,
    )
    val vk11Prefs = PrefsStore(LocalContext.current)
    var vk11Off by remember(entry.titleId) {
        mutableStateOf(vk11Prefs.bool(PrefsStore.vk11OffKey(entry.titleId), false))
    }
    Spacer(Modifier.height(10.dp))
    Text("Vulkan 1.1 rápido en este juego", color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KyvrenChip("Activado", !vk11Off) {
            vk11Off = false
            vk11Prefs.put(PrefsStore.vk11OffKey(entry.titleId), false)
            onToast("Vulkan 1.1 rápido activado en este juego. Se aplica al próximo arranque")
        }
        KyvrenChip("Apagado solo aquí", vk11Off) {
            vk11Off = true
            vk11Prefs.put(PrefsStore.vk11OffKey(entry.titleId), true)
            onToast("Vulkan 1.1 rápido apagado solo en este juego. Se aplica al próximo arranque")
        }
    }
    var xsetOff by remember(entry.titleId) {
        mutableStateOf(vk11Prefs.bool(PrefsStore.xsetcacheOffKey(entry.titleId), false))
    }
    Spacer(Modifier.height(10.dp))
    Text("Descriptor cache en este juego", color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KyvrenChip("Activado", !xsetOff) {
            xsetOff = false
            vk11Prefs.put(PrefsStore.xsetcacheOffKey(entry.titleId), false)
            onToast("Descriptor cache activado en este juego. Se aplica al próximo arranque")
        }
        KyvrenChip("Apagado solo aquí", xsetOff) {
            xsetOff = true
            vk11Prefs.put(PrefsStore.xsetcacheOffKey(entry.titleId), true)
            onToast("Descriptor cache apagado solo en este juego. Se aplica al próximo arranque")
        }
    }
    var perfOff by remember(entry.titleId) {
        mutableStateOf(vk11Prefs.bool(PrefsStore.perfAllOffKey(entry.titleId), false))
    }
    Spacer(Modifier.height(10.dp))
    Text("Rendimiento en este juego", color = KyvWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KyvrenChip("Activado", !perfOff) {
            perfOff = false
            vk11Prefs.put(PrefsStore.perfAllOffKey(entry.titleId), false)
            onToast("Rendimiento activado en este juego. Se aplica al próximo arranque")
        }
        KyvrenChip("Apagado solo aquí", perfOff) {
            perfOff = true
            vk11Prefs.put(PrefsStore.perfAllOffKey(entry.titleId), true)
            onToast("Rendimiento apagado solo en este juego. Se aplica al próximo arranque")
        }
    }
    if (fallbackReason.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(fallbackReason, color = KyvMuted, fontSize = 12.5.sp)
    }
    Spacer(Modifier.height(10.dp))
    KyvrenChip("Automático", loaded && (row == null || rowIsAuto)) { choose(null, "Automático") }
    Spacer(Modifier.height(8.dp))
    KyvrenChip("Sistema", loaded && !rowIsGlobal && !rowIsAuto && row == "") { choose("", "Sistema") }
    installed.forEach { driver ->
        Spacer(Modifier.height(8.dp))
        KyvrenChip(
            driver.label,
            !rowIsGlobal && !rowIsAuto && row == driver.library.absolutePath,
        ) {
            choose(driver.library.absolutePath, driver.label)
        }
    }
    DriverCatalog.RELEASES
        .filter { release -> installed.none { it.name.equals(release.metaName, true) } }
        .forEach { release ->
            Spacer(Modifier.height(8.dp))
            val compat = if (release.compatible642L) " · compatible con tu Adreno 642L" else ""
            val source = if (release.repo.isNotBlank()) " · ${release.repo}" else ""
            KyvrenChip("Descargar ${release.title}$compat$source", false) { download(release) }
        }
    Spacer(Modifier.height(8.dp))
    KyvrenChip("Agregar driver desde archivo…", false) {
        if (!busy) pickDriver.launch(arrayOf("*/*"))
    }
    if (busy) {
        Spacer(Modifier.height(8.dp))
        Text("Trabajando…", color = KyvMuted, fontSize = 12.5.sp)
    }
}

/**
 * Fase 4, pantalla del juego: el contenedor como preparación normal, el
 * espacio real medido (contenedor + módulos + shaders + resto, sin
 * guardados ni original en la cuenta) y, con el contenedor verificado, la
 * oferta de respaldar el archivo original fuera del teléfono. Ningún
 * botón ofrece otro método: la preparación anterior solo aparece como
 * reparación cuando el contenedor tiene un problema.
 */
@Composable
private fun KyvrenMountSpaceSection(
    entry: GameEntry,
    info: KyvMountDetailInfo?,
    onPlayMounted: () -> Unit,
    onPlayClassic: () -> Unit,
    onDeleteClassic: () -> Unit,
    onCompress: () -> Unit = {},
    onReturnClassic: () -> Unit = {},
    onBackupOriginal: () -> Unit = {},
    onShareLog: () -> Unit,
) {
    val pack = entry.pack ?: return
    val mounted = pack.romfsMount.isNotBlank()
    val kvpk = info?.kvpk ?: pack.kvpk
    val context = LocalContext.current
    var space by remember(entry.key) {
        mutableStateOf<ContainerSpace.Breakdown?>(null)
    }
    var originalBytes by remember(entry.key) { mutableStateOf(0L) }
    var verified by remember(entry.key) { mutableStateOf(false) }
    LaunchedEffect(entry.key, kvpk.bytes, kvpk.kind) {
        val hostPath = File(
            context.filesDir,
            "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
        ).absolutePath
        val measured = withContext(Dispatchers.IO) {
            Triple(
                ContainerSpace.measure(entry),
                ContainerSpace.originalsBytes(entry),
                ContainerSpace.containerVerified(entry, hostPath),
            )
        }
        space = measured.first
        originalBytes = measured.second
        verified = measured.third
    }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A1A20))
            .border(1.dp, KyvRed.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text(
            when {
                kvpk.ready -> "Contenedor verificado"
                kvpk.broken -> "Contenedor con un problema"
                else -> "Preparación del juego"
            },
            color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                kvpk.ready ->
                    "Listo: el juego vive en su contenedor verificado de " +
                        "${PreparedNotice.formatBytes(kvpk.bytes)} y Jugar entra " +
                        "directo, sin depender de tu archivo original. Tus " +
                        "guardados, módulos y shaders quedan como estaban."
                kvpk.broken ->
                    "No se puede leer el contenedor: " +
                        "${kvpk.reason ?: "motivo no registrado"}. No lo lanzo a " +
                        "pantalla negra: repará la preparación o compartí el " +
                        "registro. Tus guardados, módulos y shaders quedan intactos."
                mounted ->
                    "Montado desde tu archivo original: el juego se lee de ahí, " +
                        "sin una segunda copia ocupando espacio. No borres ni " +
                        "muevas ese archivo. Tus guardados quedan intactos."
                info == null -> "Midiendo cuánto ocupa la preparación…"
                else ->
                    "La preparación actual ocupa " +
                        "${PreparedNotice.formatBytes(info.classicBytes)}. " +
                        "Preparar su contenedor verificado es el camino normal: " +
                        "queda un solo archivo del juego y Jugar entra directo."
            },
            color = KyvMuted, fontSize = 13.5.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            space?.let { ContainerSpace.detailText(it, originalBytes) }
                ?: "Midiendo el espacio real que ocupa este juego…",
            color = KyvWhite, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (verified && originalBytes > 0) {
                KyvrenRedButton(
                    "Respaldar el original fuera del teléfono",
                    Icons.Filled.Folder,
                ) { onBackupOriginal() }
                Text(
                    ContainerSpace.keepOriginalText(),
                    color = KyvMuted, fontSize = 12.5.sp,
                )
            }
            when {
                kvpk.broken -> KyvrenRedButton(
                    "Reparar la preparación y jugar", Icons.Filled.Refresh,
                ) { onReturnClassic() }
                mounted && info?.mountVerified == true &&
                    (info?.classicBytes ?: 0) > 0 -> KyvrenRedButton(
                    "Borrar la extracción anterior y recuperar " +
                        PreparedNotice.formatBytes(info!!.classicBytes),
                    Icons.Filled.Refresh,
                ) { onDeleteClassic() }
                !mounted && info?.mountAvailable == true -> KyvrenRedButton(
                    "Jugar montado desde el original", Icons.Filled.PlayArrow,
                ) { onPlayMounted() }
                !kvpk.ready && !mounted -> KyvrenRedButton(
                    "Preparar contenedor verificado", Icons.Filled.Refresh,
                ) { onCompress() }
            }
            KyvrenChip("Compartir registro", false) { onShareLog() }
        }
    }
}

/**
 * Jugar en una entrada de carpeta que no puede montarse todavía (archivo
 * movido o sin juego base): se dice plainly y se ofrece reubicar o preparar
 * el paquete clásico, sin fingir que juega desde el original.
 */
@Composable
private fun KyvrenMountNotice(
    entry: GameEntry,
    mountMissing: Boolean,
    onClose: () -> Unit,
    onPrepare: (thenPlay: Boolean) -> Unit,
    onRelocate: () -> Unit,
    onShareLog: () -> Unit,
) {
    val mount = entry.mount
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(560.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(entry.label, color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            val missingNames = mount?.let {
                MountLibrary.missingFiles(it) { path -> File(path).isFile }
            }.orEmpty().joinToString(", ") { it.fileName }
            val baseThere = mount?.baseFile?.path?.let { File(it).isFile } == true
            Text(
                when {
                    mountMissing && missingNames.isNotEmpty() ->
                        "Ya no está donde estaba: $missingNames. Reubicalo y la entrada lo sigue " +
                            "sin perder su nombre ni su icono" +
                            if (baseThere) {
                                ", o prepará su contenedor desde el juego base y jugá."
                            } else {
                                "."
                            }
                    mountMissing ->
                        "Este archivo ya no está donde estaba. Reubicalo y la entrada lo sigue " +
                            "sin perder su nombre ni su icono."
                    mount != null && !mount.hasBase ->
                        "Esto no es el juego base: falta el juego base en la carpeta para poder jugarlo."
                    else ->
                        "Al jugar, la primera vez se prepara su contenedor " +
                            "verificado y después entra directo, sin depender de " +
                            "tu archivo original."
                },
                color = KyvMuted, fontSize = 14.sp,
            )
            MountLibrary.reasonText(mount?.reason)?.let { reason ->
                Spacer(Modifier.height(8.dp))
                Text(reason, color = KyvMuted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (mountMissing) {
                    KyvrenRedButton("Reubicar archivo", Icons.Filled.Folder) { onRelocate() }
                    if (baseThere) {
                        // Fase 7: fallback clásico visible, con el motivo arriba.
                        Text(
                            "Reparar preparación",
                            color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFF23232B))
                                .clickable { onPrepare(true) }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                        )
                    }
                } else if (mount?.hasBase == true) {
                    KyvrenRedButton("Preparar y jugar", Icons.Filled.PlayArrow) { onPrepare(true) }
                    Text(
                        "Solo preparar",
                        color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFF23232B))
                            .clickable { onPrepare(false) }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                }
                Text(
                    "Cerrar",
                    color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .clickable { onClose() }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            KyvrenChip("Compartir registro", false) { onShareLog() }
        }
    }
}

/**
 * Confirmación clara antes de comprimir (KVPK): qué se hace, cuánto se
 * espera recuperar (clásico medido en IO; la cifra exacta al terminar),
 * qué se conserva y la garantía de que nada se borra si la verificación
 * del comprimido falla. Recién con el toque de Edward se encola.
 */
@Composable
private fun KyvrenCompressConfirm(
    entry: GameEntry,
    onClose: () -> Unit,
    onCompress: (classicBytes: Long, thenPlay: Boolean) -> Unit,
    onShareLog: () -> Unit,
) {
    var classicBytes by remember(entry.key) { mutableStateOf<Long?>(null) }
    LaunchedEffect(entry.key) {
        val pack = entry.pack ?: return@LaunchedEffect
        classicBytes = withContext(Dispatchers.IO) {
            MountCache.classicLeftover(
                work = entry.work,
                pack = pack.pack,
                includeAoc = (entry.mount?.dlcCount ?: 0) > 0,
            ).bytes
        }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                "Preparar el contenedor verificado de ${entry.label}",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Se prepara el juego como siempre y queda guardado en un solo " +
                    "contenedor verificado. Después Jugar entra directo, sin " +
                    "depender de tu archivo original.\n\n" +
                    (classicBytes?.let {
                        "Tu preparación actual ocupa " +
                            PreparedNotice.formatBytes(it) +
                            ". La cifra exacta del contenedor te la digo al " +
                            "terminar, ya medida en el teléfono."
                    } ?: "Midiendo cuánto ocupa tu preparación actual…") +
                    "\n\nTus guardados, módulos y shaders se conservan. La " +
                    "extracción anterior se poda solo después de verificar " +
                    "el contenedor: si la verificación falla, no se borra " +
                    "nada y tu preparación queda como estaba.",
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton("Preparar contenedor y jugar", Icons.Filled.PlayArrow) {
                    onCompress(classicBytes ?: 0, true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Solo preparar",
                        color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF23232B))
                            .clickable { onCompress(classicBytes ?: 0, false) }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                    Text(
                        "Cancelar",
                        color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .clickable { onClose() }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            KyvrenChip("Compartir registro", false) { onShareLog() }
        }
    }
}

/**
 * Guardián del paquete comprimido: el KVPK no se pudo leer y no hay
 * clásico de respaldo. No se lanzó a pantalla negra: motivo exacto,
 * volver a paquete clásico y jugar, probar el comprimido de nuevo como
 * elección explícita y compartir el registro. Guardados intactos.
 */
@Composable
private fun KyvrenKvpkFailureNotice(
    entry: GameEntry,
    reason: String,
    baseThere: Boolean,
    onClose: () -> Unit,
    onReturnClassic: () -> Unit,
    onRetryCompressed: () -> Unit,
    onShareLog: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(entry.label, color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(
                ContainerSpace.failureText(reason) +
                    if (baseThere) {
                        ""
                    } else {
                        " Para reparar la preparación necesito tu archivo original " +
                            "del juego y no lo encuentro en la carpeta ni en " +
                            "su ruta guardada."
                    },
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (baseThere) {
                    KyvrenRedButton(
                        "Reparar la preparación y jugar", Icons.Filled.PlayArrow,
                    ) { onReturnClassic() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Probar el contenedor de nuevo",
                        color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF23232B))
                            .clickable { onRetryCompressed() }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                    Text(
                        "Cerrar",
                        color = KyvMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .clickable { onClose() }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            KyvrenChip("Compartir registro", false) { onShareLog() }
        }
    }
}

/**
 * Sin entorno, sin claves o sin respuesta del porter, la carpeta se lista
 * por nombre de archivo: la etiqueta [title ID] deriva la aplicación y el
 * tipo por sufijo (ver [MountLibrary.fallbackFile]), así base, update y DLC
 * agrupan igual que en el escaneo real, con el motivo a la vista. Nunca se
 * inventa un nombre ni un icono.
 */
private fun fallbackMountFiles(files: List<File>, reason: String): List<MountFile> =
    files.map { file ->
        MountLibrary.fallbackFile(
            path = file.absolutePath,
            tag = GameIdentity.titleIdIn(file.name),
            reason = reason,
        )
    }

/**
 * Fase 4: oferta de respaldar el original fuera del teléfono, solo con el
 * contenedor verificado. Edward elige el destino con el selector del
 * sistema (disco externo, tarjeta u otra carpeta): la app no puede mover
 * archivos a un disco externo sin ese selector, y acá se dice así. La
 * copia se verifica antes de ofrecer borrar nada; conservar el original
 * también se ofrece, con su costo honesto.
 */
@Composable
private fun KyvrenBackupOriginalDialog(
    entry: GameEntry,
    progress: String?,
    onChooseDestination: () -> Unit,
    onKeep: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var offer by remember(entry.key) { mutableStateOf<String?>(null) }
    var offerLoaded by remember(entry.key) { mutableStateOf(false) }
    LaunchedEffect(entry.key) {
        val hostPath = File(
            context.filesDir,
            "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
        ).absolutePath
        offer = withContext(Dispatchers.IO) {
            val originals = ContainerSpace.originals(entry)
            if (originals.isEmpty() ||
                !ContainerSpace.containerVerified(entry, hostPath)
            ) {
                null
            } else {
                ContainerSpace.backupOfferText(
                    gameName = entry.label,
                    originalBytes = originals.sumOf { it.length() },
                    fileCount = originals.size,
                    playedVerified =
                        ContainerSpace.containerPlayedVerified(entry, hostPath),
                )
            }
        }
        offerLoaded = true
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                "Respaldar tu archivo original",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                progress ?: offer ?: if (offerLoaded) {
                    "Todavía no ofrezco respaldar el original: el contenedor " +
                        "no está verificado o el original ya no está en el teléfono."
                } else {
                    "Comprobando el contenedor verificado y tu archivo original…"
                },
                color = KyvMuted, fontSize = 14.sp,
            )
            if (progress == null && offer != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    ContainerSpace.keepOriginalText(),
                    color = KyvMuted, fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "El destino lo elegís vos en el selector del sistema: un " +
                        "disco externo, una tarjeta u otra carpeta. KYVREN no " +
                        "puede moverlo a un disco externo sin que vos elijas " +
                        "esa carpeta.",
                    color = KyvMuted, fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (progress == null && offer != null) {
                    KyvrenRedButton(
                        "Elegir destino y respaldar", Icons.Filled.Folder,
                    ) { onChooseDestination() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (progress == null) {
                        Text(
                            "Conservar en el teléfono",
                            color = KyvWhite, fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFF23232B))
                                .clickable { onKeep() }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                        )
                    }
                    Text(
                        "Cerrar",
                        color = KyvMuted, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .clickable { onClose() }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    )
                }
            }
        }
    }
}

/**
 * Fase 4: confirmación final, separada de la copia. Solo se llega acá con
 * el respaldo ya verificado byte a byte; borrar el original del teléfono
 * es decisión de Edward en este toque, nunca automática.
 */
@Composable
private fun KyvrenDeleteOriginalDialog(
    entry: GameEntry,
    files: List<File>,
    onDelete: () -> Unit,
    onKeep: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(KyvPanel)
                .border(1.5.dp, KyvRed.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                .padding(28.dp),
        ) {
            Text(
                "Respaldo verificado: ${entry.label}",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                ContainerSpace.deleteOriginalConfirmText(
                    originalBytes = files.sumOf { it.length() },
                    fileCount = files.size,
                ),
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton(
                    "Borrar del teléfono y recuperar el espacio",
                    Icons.Filled.Delete,
                ) { onDelete() }
                Text(
                    "Conservar el original en el teléfono",
                    color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF23232B))
                        .clickable { onKeep() }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                )
            }
        }
    }
}
