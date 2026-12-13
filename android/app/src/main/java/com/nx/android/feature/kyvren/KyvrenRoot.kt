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
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.nx.android.domain.KvpkLibrary
import com.nx.android.domain.MountCache
import com.nx.android.domain.MountFile
import com.nx.android.domain.MountLaunchGuard
import com.nx.android.domain.MountLibrary
import com.nx.android.domain.Ported
import com.nx.android.domain.PreparedNotice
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

    fun startPrepareJob(job: KyvPrepareJob) {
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
            mountRomfs = if (job.romfsKvpk) "" else job.mountPath ?: "",
            mountKeepExtracted = job.keepExtracted && !job.romfsKvpk,
            romfsKvpk = job.romfsKvpk,
        )
        library.setConfig(file, cfg)
        // Arrancar el servicio con la app en segundo plano puede ser
        // rechazado por Android/EMUI: la cola pausa y el trabajo vuelve al
        // frente, en vez de crashear o quedar colgado en «Preparando…».
        runCatching { actions.onStartPort(file, cfg) }.onFailure {
            currentPrepare = null
            currentPrepareSeenRunning = false
            prepareQueue = listOf(job) + prepareQueue
            queuePausedReason =
                "No pude arrancar la preparación en segundo plano: abrí KYVREN y sigue."
            queuePauseCanOverride = false
        }
    }

    /** Arranca el siguiente de la cola si no hay nada en curso y no toca pausar. */
    fun startNextPrepare() {
        if (currentPrepare != null || port.running) return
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
     * sin paquete listo. Sin entorno, claves o acceso no encola ni avisa:
     * cuando eso se resuelva, el próximo escaneo o apertura encola. Un
     * fallo de fondo no se reintenta solo en la misma sesión (su tarjeta
     * dice «No se pudo preparar · tocar para ver»); un reescaneo manual
     * sí reintenta, porque es Edward pidiéndolo.
     */
    fun enqueueAutoPrepares(retryFailed: Boolean = false) {
        if (prepareBlockedReason() != null) return
        val prepared = library.games
            .filter { library.statusOf(it) == GameStatus.DONE }
            .map { it.titleId.uppercase() }.toSet()
        // Un comprimido roto no figura DONE y su entrada de carpeta
        // reaparece: no se auto-convierte a montado en segundo plano sin
        // el toque de Edward; su tarjeta dice el problema y ofrece salidas.
        val compressed = library.games
            .filter { it.pack?.kvpk?.compressed == true }
            .map { it.titleId.uppercase() }.toSet()
        val known = buildSet {
            currentPrepare?.let { add(it.key) }
            prepareQueue.forEach { add(it.key) }
            if (!retryFailed) addAll(failedPrepares.keys)
        }
        val fresh = MountLibrary.visible(store.mountEntries, prepared)
            .mapNotNull { entry ->
                val base = entry.baseFile ?: return@mapNotNull null
                val key = (entry.appTitleId ?: entry.key).uppercase()
                when {
                    key in known || key in prepared || key in compressed -> null
                    MountLibrary.mountBlockReason(entry) != null -> null
                    // Algún archivo movido: la tarjeta lo dice y ofrece
                    // reubicar; preparar de fondo sin esa capa no.
                    entry.files.any { !File(it.path).isFile } -> null
                    else -> KyvPrepareJob(
                        key = key,
                        name = entry.name,
                        titleId = entry.appTitleId ?: entry.key,
                        basePath = base.path,
                        mountPath = base.path,
                        tapped = false,
                        autoLaunch = false,
                    )
                }
            }
        if (fresh.isNotEmpty()) {
            if (retryFailed) {
                failedPrepares = failedPrepares - fresh.map { it.key }.toSet()
            }
            prepareQueue = prepareQueue + fresh
        }
        startNextPrepare()
    }

    /** Cancelar la cola: fuera los pendientes y, si el actual es de fondo, también él. */
    fun cancelPrepareQueue() {
        val current = currentPrepare
        prepareQueue = emptyList()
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
                "Para comprimir necesito tu archivo original del juego: " +
                    "no lo encuentro en la carpeta ni en su ruta guardada"
            )
            return
        }
        detail = null
        compressConfirm = null
        actions.onToast("Comprimiendo ${entry.label} para ahorrar espacio")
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
                "Para volver a paquete clásico necesito tu archivo original " +
                    "del juego: no lo encuentro en la carpeta ni en su ruta guardada"
            )
            return
        }
        detail = null
        kvpkFailureNotice = null
        actions.onToast("Vuelvo ${entry.label} a paquete clásico")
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

    // Lanzar un paquete ya preparado: capturas de shaders pendientes se
    // traducen una vez con la preparación ligera (Fase 5) y después entra
    // solo; sin capturas, el arranque es directo.
    fun launchPrepared(entry: GameEntry) {
        val pack = entry.pack ?: return
        // Fase 6: romfsMount es la lista base:actualización:DLC; la
        // preparación ligera se relanza desde el dump base.
        val mountSource = pack.romfsMount.takeIf { it.isNotBlank() }
            ?.substringBefore(':')?.let { File(it) }
        if (mountSource != null && mountSource.isFile && !port.running &&
            MountCache.pendingCaptures(pack.pack)
        ) {
            actions.onToast(
                "Shaders nuevos capturados jugando: los traduzco una vez y quedan en caché"
            )
            prepare(mountSource, thenPlay = true, mountPath = mountSource.absolutePath,
                keepExtracted = keepExtractedFor(entry))
            return
        }
        store.notePlayed(entry.titleId, entry.label)
        actions.onRun(pack.pack, entry.label)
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

    fun play(entry: GameEntry) {
        val pack = entry.pack
        // Un comprimido roto puede no figurar DONE (su RomFS falta): el
        // guardián igual manda, para decir el motivo y ofrecer el clásico
        // en vez de tratarlo como juego sin preparar.
        if (pack != null && (library.statusOf(entry) == GameStatus.DONE ||
                pack.kvpk.compressed)
        ) {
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
                                actions.onToast(KvpkLibrary.classicFallbackText())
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
                                    ?: "el paquete comprimido no se pudo leer")
                    }
                }
                return
            }
            // Fase 7: si un original montado se movió o se borró, no se
            // lanza a un rom no encontrado: se dice qué falta y se ofrece
            // reubicar o el paquete clásico. Guardados intactos.
            if (MountLibrary.missingOrigins(pack.romfsMount) { File(it).isFile }.isNotEmpty()) {
                preparedMountNotice = entry
                return
            }
            if (pack.romfsMount.isBlank()) {
                // Pulido del montaje: con el original en la carpeta y la
                // verificación previa pasando, el montado es el camino
                // preferido y el clásico queda de respaldo visible. Se
                // ofrece, no se convierte en silencio: la preparación
                // montada conserva el RomFS extraído hasta verificar el
                // montaje jugando. Sin entorno/claves/archivos, el clásico
                // que ya anda entra directo como siempre.
                val preference = MountLibrary.preference(
                    pack.romfsMount, entry.mount,
                ) { File(it).isFile }
                if (preference == MountLibrary.MountPreference.MOUNTED_AVAILABLE &&
                    prepareBlockedReason() == null
                ) {
                    mountOffer = entry
                } else {
                    launchPrepared(entry)
                }
                return
            }
            // Blindaje de lanzamiento: si este montaje ya se sabe que falla
            // en el host (la comprobación previa de :play lo registró, o el
            // registro de la última corrida lo dice), no se lanza a
            // pantalla negra. Con paquete clásico preparado se cae a él
            // con un aviso de una línea; con la carpeta extraída presente,
            // el host cae a ella y también se avisa; sin respaldo, mensaje
            // claro con el motivo y oferta de preparar el clásico. La
            // elección explícita de probar el montado de nuevo vive en ese
            // aviso y en re-preparar montado: esto solo manda en el Jugar
            // por defecto.
            scope.launch {
                val failure = withContext(Dispatchers.IO) {
                    MountLaunchGuard.knownFailure(
                        pack.pack, pack.romfsMount,
                        MountLaunchGuard.envValue(pack.pack, "DM_MOUNT_KEYS"),
                        // El host de este juego: un fallo registrado con un
                        // lector más viejo no condena a paquete para siempre.
                        File(
                            context.filesDir,
                            "runtimes/${entry.titleId.lowercase()}/libdmhost.so",
                        ).absolutePath,
                    )
                }
                if (failure == null) {
                    launchPrepared(entry)
                    return@launch
                }
                val backup = withContext(Dispatchers.IO) { classicBackup(entry, pack) }
                val folder = withContext(Dispatchers.IO) {
                    MountLaunchGuard.fallbackFolder(pack.pack)
                }
                when {
                    backup != null -> {
                        actions.onToast(MountLaunchGuard.classicFallbackText())
                        store.notePlayed(entry.titleId, entry.label)
                        actions.onRun(backup.pack, entry.label)
                    }
                    folder != null -> {
                        actions.onToast(MountLaunchGuard.folderFallbackText())
                        store.notePlayed(entry.titleId, entry.label)
                        actions.onRun(pack.pack, entry.label)
                    }
                    else -> mountFailureNotice = entry to failure
                }
            }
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
                mountPath = if (entry.mount != null) basePath else null,
                autoLaunch = true,
                reason = failedPrepares.getValue(key),
                entry = entry,
            )
        } else if (entry.mount != null) {
            // Modo Montaje (Fases 4-6): Jugar enciende el montaje. La
            // primera vez hay preparación ligera (cfg + shaders, sin copia
            // zstd del RomFS) y rom se lee de los dumps originales (base +
            // actualización overlay + DLC, Fase 6); después, el paquete
            // montado entra directo por la rama de arriba. Guardados por
            // title ID, igual que siempre.
            val mount = entry.mount ?: return
            val base = mount.baseFile?.path?.let { File(it) }
            when {
                entry.mount.key in mountMissing || base == null || !base.isFile ->
                    mountNotice = entry
                else -> {
                    MountLibrary.mountBlockText(MountLibrary.mountBlockReason(mount))
                        ?.let { actions.onToast(it) }
                    // Tocado: al frente de la cola (el de fondo en curso
                    // termina primero) y auto-lanza al terminar.
                    requestPrepare(
                        KyvPrepareJob(
                            key = kyvPrepareKey(entry),
                            name = entry.label,
                            titleId = entry.titleId,
                            basePath = base.absolutePath,
                            mountPath = base.absolutePath,
                            tapped = true,
                            autoLaunch = true,
                        )
                    )
                }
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
                actions.onToast("Archivo reubicado: preparo el montaje desde su nueva ruta")
                prepare(file, thenPlay = true, mountPath = file.absolutePath)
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
                        "Arreglo guardado: repreparo el comprimido y vuelvo a lanzar"
                    } else {
                        "Repreparo el paquete comprimido y vuelvo a lanzar"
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
                    if (savedFix != null) "Arreglo guardado: remonto con la línea y vuelvo a lanzar"
                    else "Repreparo el montaje y vuelvo a lanzar"
                )
                detail = null
                prepare(mountBase, thenPlay = true, mountPath = mountBase.absolutePath,
                    keepExtracted = keepExtractedFor(entry))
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
            actions.onToast("Esperá a que termine la preparación para borrar el clásico")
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
                        "Todavía no borro el clásico: jugá una vez montado para verificar el montaje"
                    result.failed.isNotEmpty() ->
                        "No pude borrar todo el paquete clásico: revisá el registro compartido"
                    result.freedBytes > 0 ->
                        "Paquete clásico borrado: ${PreparedNotice.formatBytes(result.freedBytes)} " +
                            "recuperados. Tus guardados y tu archivo original quedan."
                    else -> "Ya no quedaba paquete clásico ocupando espacio"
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
                                        PreparedNotice.compressedMessage(
                                            kvpkDone.bytes, job.classicBytesBefore,
                                        )
                                    )
                                } else if (job.romfsKvpk) {
                                    // Se pidió comprimir y no quedó comprimido:
                                    // el clásico sigue como estaba, nada se
                                    // borró sin verificar. Se dice, no se finge.
                                    actions.onToast(
                                        "No se pudo comprimir: quedó tu paquete " +
                                            "clásico como estaba y no se borró nada. " +
                                            "El motivo está en el registro de la preparación."
                                    )
                                } else if (mounted.isNotEmpty()) {
                                    // Montado desde NSP: los originales SON
                                    // el juego; nunca decir que se borren.
                                    actions.onToast(PreparedNotice.mountedMessage(mounted))
                                } else {
                                    val packBytes = withContext(Dispatchers.IO) {
                                        PreparedNotice.packBytes(File(port.dataPath))
                                    }
                                    // Fase 7: se pidió montar y el porter no
                                    // pudo: el fallback clásico se dice.
                                    actions.onToast(
                                        if (job.mount) {
                                            PreparedNotice.fallbackMessage(
                                                source.length(), packBytes,
                                            )
                                        } else {
                                            PreparedNotice.message(source.length(), packBytes)
                                        }
                                    )
                                }
                            }
                            if (job.autoLaunch) {
                                // No auto-lanzar a ciegas un montado que ya
                                // se sabe que falla: mismo blindaje que el
                                // Jugar de la biblioteca (respaldo clásico
                                // o aviso con salidas), no pantalla negra.
                                val packFile = File(port.dataPath)
                                val failure = withContext(Dispatchers.IO) {
                                    val dumpList = MountLaunchGuard.envValue(
                                        packFile, "DM_ROMFS_MOUNT",
                                    )
                                    if (dumpList.isNullOrBlank()) null else {
                                        MountLaunchGuard.knownFailure(
                                            packFile, dumpList,
                                            MountLaunchGuard.envValue(
                                                packFile, "DM_MOUNT_KEYS",
                                            ),
                                            File(
                                                context.filesDir,
                                                "runtimes/${job.titleId.lowercase()}" +
                                                    "/libdmhost.so",
                                            ).absolutePath,
                                        )
                                    }
                                }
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
                                        reason = KvpkLibrary.failureText(kvpkFailure),
                                        entry = null,
                                        romfsKvpk = true,
                                        classicBytesBefore = job.classicBytesBefore,
                                    )
                                } else if (failure != null && entry != null) {
                                    library.rescan()
                                    mountFailureNotice = entry to failure
                                } else if (failure != null) {
                                    // La entrada todavía no está en la lista
                                    // (reescaneo pendiente): igual no se lanza
                                    // a pantalla negra; el diálogo de error
                                    // dice el motivo y ofrece el clásico y
                                    // compartir el registro.
                                    library.rescan()
                                    prepareError = KyvPrepareError(
                                        key = job.key,
                                        name = job.name,
                                        titleId = job.titleId,
                                        basePath = job.basePath,
                                        mountPath = job.mountPath,
                                        autoLaunch = job.autoLaunch,
                                        reason = MountLaunchGuard.failureText(
                                            failure.reason,
                                        ),
                                        entry = null,
                                    )
                                } else {
                                    actions.onRun(packFile, job.name)
                                }
                            }
                        }
                        port.phase == PortPhase.CANCELLED -> {
                            // Edward lo canceló: ni diálogo ni marca de error.
                            library.rescan()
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

    // Al abrir (y tras completar el primer uso): reescaneo automático
    // silencioso si ya hay carpeta, que al terminar encola lo que falte.
    LaunchedEffect(setupDone) {
        if (setupDone && !autoScanStarted) {
            autoScanStarted = true
            val folder = store.mountFolder
            if (folder.isNotBlank()) scanMountFolder(File(folder), automatic = true)
        }
    }

    // Con entorno y claves listos, lo guardado se encola aunque el
    // reescaneo todavía esté leyendo la carpeta (encolar es idempotente).
    LaunchedEffect(setupDone, environmentSetup.ready, prefs.keys) {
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
                        "preparar el paquete clásico: revisá que siga en tu carpeta"
                )
                return
            }
            actions.onToast("Preparo el paquete clásico de ${request.name} y juego")
            prepare(
                base, thenPlay = true,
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

    Box(Modifier.fillMaxSize().background(KyvBlack)) {
        KyvrenBackground(store)
        Column(Modifier.fillMaxSize()) {
            KyvrenTopBar()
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
                onPrepare = { confirmAdd = null; prepare(file, thenPlay = false) },
                onPrepareAndPlay = { confirmAdd = null; prepare(file, thenPlay = true) },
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
                        // Rehacer conserva el modo: comprimido sigue
                        // comprimido, montado sigue montado.
                        prepare(
                            base, thenPlay = false,
                            mountPath = entry.pack?.romfsMount
                                ?.takeIf { it.isNotBlank() }
                                ?.substringBefore(':'),
                            romfsKvpk = entry.pack?.kvpk?.compressed == true,
                            keyOverride = entry.titleId,
                            nameOverride = entry.label,
                            keepExtracted = keepExtractedFor(entry),
                        )
                    } else {
                        actions.onToast("No encuentro el archivo del juego para rehacerlo")
                    }
                },
                onShareLog = { shareLog(entry) },
                onRelocate = { detail = null; pickRelocate(entry) },
                onMountProblem = { detail = null; preparedMountNotice = entry },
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
                    val base = entry.mount?.baseFile?.path?.let { File(it) }
                        ?.takeIf { it.isFile }
                    if (base != null) {
                        prepare(
                            base, thenPlay = true, mountPath = base.absolutePath,
                            keyOverride = entry.titleId, nameOverride = entry.label,
                            keepExtracted = true,
                        )
                    } else actions.onToast("No encuentro el archivo base del juego")
                },
                onPlayClassic = { detail = null; launchPrepared(entry) },
                onDeleteClassic = { deleteClassicLeftover(entry) },
                onCompress = { compressConfirm = entry },
                onReturnClassic = { returnToClassic(entry, thenPlay = false) },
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

        // Guardián KVPK: motivo exacto, compartir registro y volver a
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

        // Pulido del montaje: montado preferido, clásico de respaldo visible.
        mountOffer?.let { entry ->
            KyvrenMountOffer(
                entry = entry,
                onClose = { mountOffer = null },
                onPlayMounted = {
                    mountOffer = null
                    val base = entry.mount?.baseFile?.path?.let { File(it) }
                        ?.takeIf { it.isFile }
                    if (base != null) {
                        prepare(
                            base, thenPlay = true, mountPath = base.absolutePath,
                            keyOverride = entry.titleId, nameOverride = entry.label,
                            keepExtracted = true,
                        )
                    } else {
                        actions.onToast("No encuentro el archivo base del juego")
                        launchPrepared(entry)
                    }
                },
                onPlayClassic = { mountOffer = null; launchPrepared(entry) },
                onCompress = { mountOffer = null; compressConfirm = entry },
                onShareLog = { shareLog(entry) },
            )
        }

        // Fase 7: montado ya preparado con un original movido o borrado.
        preparedMountNotice?.let { entry ->
            val base = MountLibrary.mountOrigins(entry.pack?.romfsMount ?: "")
                .firstOrNull()?.let { File(it) }?.takeIf { it.isFile }
            KyvrenPreparedMountNotice(
                entry = entry,
                onClose = { preparedMountNotice = null },
                onRelocate = { preparedMountNotice = null; pickRelocatePrepared(entry) },
                onReprepareMounted = {
                    preparedMountNotice = null
                    if (base != null) {
                        prepare(
                            base, thenPlay = true, mountPath = base.absolutePath,
                            keyOverride = entry.titleId, nameOverride = entry.label,
                        )
                    } else actions.onToast("No encuentro el archivo base del juego")
                },
                onPrepareClassic = {
                    preparedMountNotice = null
                    if (base != null) {
                        prepare(
                            base, thenPlay = true,
                            keyOverride = entry.titleId, nameOverride = entry.label,
                        )
                    } else actions.onToast("No encuentro el archivo base del juego")
                },
                onShareLog = { shareLog(entry) },
            )
        }

        // Blindaje de lanzamiento: montaje que falla sin respaldo clásico.
        mountFailureNotice?.let { (entry, failure) ->
            val base = MountLibrary.mountOrigins(entry.pack?.romfsMount ?: "")
                .firstOrNull()?.let { File(it) }?.takeIf { it.isFile }
            KyvrenMountFailureNotice(
                entry = entry,
                failure = failure,
                baseThere = base != null,
                onClose = { mountFailureNotice = null },
                onPrepareClassic = {
                    mountFailureNotice = null
                    if (base != null) prepare(base, thenPlay = true)
                    else actions.onToast("No encuentro el archivo base del juego")
                },
                onShareLog = { shareLog(entry) },
                onRetryMounted = {
                    // Elección explícita: probar el montado de nuevo aunque
                    // la evidencia diga que falla (p. ej. tras actualizar el
                    // lector). La comprobación previa de :play vuelve a
                    // decidir antes de arrancar; no se lanza a ciegas.
                    mountFailureNotice = null
                    val pack = entry.pack
                    scope.launch {
                        if (pack != null) {
                            withContext(Dispatchers.IO) {
                                MountLaunchGuard.clearFailure(pack.pack)
                            }
                        }
                        launchPrepared(entry)
                    }
                },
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
                            source, thenPlay = thenPlay,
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
                    if (pack != null) actions.onRunRebuild(pack.pack, report.name)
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
                    if (pack != null) actions.onRunRebuild(pack.pack, offer.name)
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
private fun KyvrenTopBar() {
    val context = LocalContext.current
    var clock by remember { mutableStateOf("") }
    var battery by remember { mutableStateOf(-1) }
    var wifi by remember { mutableStateOf(false) }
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
                .background(Color(0xFF1A1A20)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Person, contentDescription = "Tu perfil", tint = KyvWhite, modifier = Modifier.size(22.dp))
        }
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
                            "COMPRIMIDO · " + PreparedNotice.formatBytes(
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
                            "COMPRIMIDO · NO SE PUEDE LEER",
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
                            "MONTADO DESDE NSP",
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
                                            KvpkLibrary.statusText(entryKvpk)
                                                ?: "Listo · comprimido"
                                        entryKvpk.broken ->
                                            "Comprimido · no se puede leer"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount?.takeIf { it.isNotBlank() }?.let { mount ->
                                                MountLibrary.missingOrigins(mount) { File(it).isFile }
                                                    .isNotEmpty()
                                            } == true ->
                                            "Archivo no encontrado"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount?.isNotBlank() == true ->
                                            "Montado desde NSP"
                                        library.statusOf(entry) == GameStatus.DONE &&
                                            entry.pack?.romfsMount.isNullOrBlank() &&
                                            entry.mount?.hasBase == true ->
                                            "Listo · montado disponible"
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
    val prepared = games.count { library.statusOf(it) == GameStatus.DONE }
    val universal = games.count { it.pack?.universal == true }
    val achievements = listOf(
        Triple("Primer juego", "Agregá tu primer juego a KYVREN", games.isNotEmpty()),
        Triple("Sin perfil", "Prepará un juego con la capa universal", universal >= 1),
        Triple("A jugar", "Lanzá un juego desde KYVREN", store.launches >= 1),
        Triple("Biblioteca en marcha", "Tené 5 juegos en tu biblioteca", games.size >= 5),
        Triple("Favorito", "Marcá un juego como favorito", store.favorites.isNotEmpty()),
        Triple("Tu fondo", "Poné tu propia imagen de fondo", store.backgroundMode == KyvrenStore.BG_CUSTOM),
        Triple("Cinco partidas", "Lanzá juegos 5 veces", store.launches >= 5),
        Triple("Colección lista", "Tené 5 juegos preparados y listos", prepared >= 5),
    )
    Column(Modifier.fillMaxSize().padding(end = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(26.dp).background(KyvRed))
            Spacer(Modifier.width(10.dp))
            Text("Logros", color = KyvWhite, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(14.dp))
            Text(
                "${achievements.count { it.third }} de ${achievements.size}",
                color = KyvMuted, fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Logros de KYVREN: hechos reales de tu consola, sin inventar nada de adentro de los juegos.",
            color = KyvMuted, fontSize = 13.5.sp,
        )
        Spacer(Modifier.height(16.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 240.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            gridItems(achievements) { (name, desc, unlocked) ->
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
                        Text(name, color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(desc, color = KyvMuted, fontSize = 13.sp)
                        Text(
                            if (unlocked) "Desbloqueado" else "Bloqueado",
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

        // Modo Montaje (Fase 5): la caché en disco, visible y borrable.
        var cacheBreakdown by remember { mutableStateOf<MountCache.Breakdown?>(null) }
        var cacheConfirm by remember { mutableStateOf(false) }
        val cacheScope = rememberCoroutineScope()
        LaunchedEffect(games) {
            cacheBreakdown = withContext(Dispatchers.IO) {
                MountCache.breakdown(MountCache.roots(games, mountIconDir))
            }
        }
        KyvrenSettingCard(
            icon = Icons.Filled.Delete,
            title = "Caché de montaje",
            desc = cacheBreakdown?.let { b ->
                "Total: ${PreparedNotice.formatBytes(b.total)} · módulos en caché " +
                    "${PreparedNotice.formatBytes(b.modules)} · shaders compartidos " +
                    "${PreparedNotice.formatBytes(b.sharedShaders)} · capturas " +
                    "${PreparedNotice.formatBytes(b.captures)} · texturas transcodificadas " +
                    "${PreparedNotice.formatBytes(b.textures)} · miniaturas " +
                    "${PreparedNotice.formatBytes(b.icons)}. En GPU sin BC (Mali) las texturas " +
                    "transcodificadas quedan en disco y esta caché puede crecer; en Adreno con " +
                    "BC no se transcodifica nada. Lo desechable (capturas, texturas y " +
                    "miniaturas) tiene un techo de " +
                    "${PreparedNotice.formatBytes(MountCache.DISPOSABLE_CAP_BYTES)}: hoy va en " +
                    "${PreparedNotice.formatBytes(MountCache.disposableBytes(b))}" +
                    if (MountCache.disposableBytes(b) > MountCache.DISPOSABLE_CAP_BYTES) {
                        ", por encima del techo: «Ajustar al límite» borra lo más viejo."
                    } else {
                        ", dentro del techo."
                    } +
                    " Limpiarla no borra juegos ni guardados: la próxima preparación " +
                    "re-extrae los módulos y las capturas se vuelven a capturar."
            } ?: "Midiendo la caché de los juegos montados…",
        ) {
            KyvrenRedButton(
                when {
                    portRunning -> "Esperá a que termine la preparación"
                    cacheConfirm -> "Tocá de nuevo para limpiar la caché"
                    else -> "Limpiar caché de montaje"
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
                                MountCache.clear(MountCache.roots(games, mountIconDir))
                            }
                            cacheBreakdown = withContext(Dispatchers.IO) {
                                MountCache.breakdown(MountCache.roots(games, mountIconDir))
                            }
                            actions.onToast(
                                "Caché de montaje limpia: ${PreparedNotice.formatBytes(freed)} liberados"
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            KyvrenChip("Ajustar caché desechable al límite", false) {
                if (!portRunning) {
                    cacheScope.launch {
                        val freed = withContext(Dispatchers.IO) {
                            MountCache.trimDisposable(
                                MountCache.roots(games, mountIconDir)
                            )
                        }
                        cacheBreakdown = withContext(Dispatchers.IO) {
                            MountCache.breakdown(MountCache.roots(games, mountIconDir))
                        }
                        actions.onToast(
                            if (freed > 0) {
                                "Caché ajustada al límite: " +
                                    "${PreparedNotice.formatBytes(freed)} liberados"
                            } else {
                                "La caché desechable ya está dentro del límite"
                            }
                        )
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
                "Seguir igual",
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
                KyvrenRedButton("Reintentar", Icons.Filled.Refresh) { onRetry() }
                if (error.mountPath != null || error.romfsKvpk) {
                    Text(
                        "Preparar paquete clásico",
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
                    job?.romfsKvpk == true -> "Comprimiendo ${job.name}"
                    job != null -> "Preparando ${job.name}"
                    else -> "Preparando tu juego"
                },
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (job?.romfsKvpk == true) {
                    "Guardando el RomFS en romfs.kvpk verificado. " +
                        KvpkLibrary.estimateText(job.classicBytesBefore) +
                        " Nada se borra si la verificación falla."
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
                                    KvpkLibrary.statusText(kvpk)
                                        ?: "Listo · comprimido"
                                )
                            kvpk.broken ->
                                append("Comprimido · no se puede leer")
                            done && missingOrigins.isNotEmpty() ->
                                append("Montado desde NSP · archivo no encontrado")
                            done && entry.pack?.romfsMount?.isNotBlank() == true ->
                                append("Montado desde NSP")
                            done && mountInfo?.mountAvailable == true ->
                                append("Listo · montado disponible (preferido), clásico de respaldo")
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
                                ". Reubicalo o prepará el paquete clásico; tus guardados quedan."
                        } else if (origins.size <= 1) {
                            "No borres ni muevas ese archivo: el juego se lee de ahí."
                        } else {
                            "No borres ni muevas ninguno de esos archivos: el juego se lee de ahí."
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
                        "Está en tu carpeta. La primera vez se prepara en segundo plano " +
                            "(o al tocar Preparar y jugar) y después entra directo; el " +
                            "juego se lee del archivo original, no lo borres ni lo muevas."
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
                        onShareLog = onShareLog,
                    )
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
 * Pulido del montaje, pantalla del juego: cuánto ocupa el paquete clásico
 * que quedó, el montado como camino preferido con el clásico de respaldo
 * visible, y el borrado del clásico solo cuando el montaje ya se verificó
 * jugando y Edward lo toca (confirmación en dos toques, en español).
 * Guardados y archivo original nunca se tocan desde acá.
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
    onShareLog: () -> Unit,
) {
    val pack = entry.pack ?: return
    val mounted = pack.romfsMount.isNotBlank()
    val kvpk = info?.kvpk ?: pack.kvpk
    var confirmDelete by remember(entry.key) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A1A20))
            .border(1.dp, KyvRed.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text(
            when {
                kvpk.ready -> "Paquete comprimido (recomendado)"
                kvpk.broken -> "Paquete comprimido con un problema"
                mounted -> "Montado desde tu archivo original"
                else -> "Ahorrar espacio: paquete comprimido"
            },
            color = KyvWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                kvpk.ready ->
                    "Listo · comprimido · ${PreparedNotice.formatBytes(kvpk.bytes)} " +
                        "en romfs.kvpk. Jugar entra directo, sin diálogos: el juego " +
                        "vive en el archivo comprimido verificado y ya no depende " +
                        "del montaje desde el dump. Tus guardados, módulos y " +
                        "shaders quedan como estaban."
                kvpk.broken ->
                    "No se puede leer el paquete comprimido: " +
                        "${kvpk.reason ?: "motivo no registrado"}. No lo lanzo a " +
                        "pantalla negra: volvé a paquete clásico o compartí el " +
                        "registro. Tus guardados, módulos y shaders quedan intactos."
                info == null -> "Midiendo cuánto ocupa el paquete clásico…"
                !mounted && info.mountAvailable ->
                    "Tu paquete clásico ocupa " +
                        "${PreparedNotice.formatBytes(info.classicBytes)}. El camino " +
                        "recomendado para ahorrar es comprimirlo: queda un solo " +
                        "romfs.kvpk verificado, Jugar entra directo y no depende " +
                        "del montaje. También podés jugar montado desde tu archivo " +
                        "original, con el clásico de respaldo visible; si el montaje " +
                        "falla, entrás desde el clásico y se te avisa."
                !mounted ->
                    "Paquete clásico: ${PreparedNotice.formatBytes(info.classicBytes)}. " +
                        "Comprimirlo es el camino recomendado para recuperar espacio: " +
                        "queda un solo romfs.kvpk verificado y Jugar entra directo."
                info.classicBytes <= 0 ->
                    "Sin paquete clásico ocupando espacio: el juego se lee de tu " +
                        "archivo original."
                info.mountVerified ->
                    "Montaje ya verificado jugando. El paquete clásico de respaldo ocupa " +
                        "${PreparedNotice.formatBytes(info.classicBytes)}: podés borrarlo para " +
                        "recuperar ese espacio. Tus guardados quedan intactos y tu archivo " +
                        "original no se toca; si un día querés el clásico de nuevo, se prepara otra vez."
                else ->
                    "El paquete clásico de respaldo ocupa " +
                        "${PreparedNotice.formatBytes(info.classicBytes)}. Todavía no lo borro: " +
                        "jugá una vez montado para verificar que el montaje anda en tu teléfono " +
                        "y después acá aparece el botón para borrarlo y recuperar el espacio."
            },
            color = KyvMuted, fontSize = 13.5.sp,
        )
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (kvpk.compressed) {
                KyvrenChip("Volver a paquete clásico", false) { onReturnClassic() }
            } else if (!mounted) {
                KyvrenRedButton(
                    "Comprimir para ahorrar espacio", Icons.Filled.Refresh,
                ) { onCompress() }
                if (info?.mountAvailable == true) {
                    KyvrenChip("Jugar montado", false) { onPlayMounted() }
                    KyvrenChip("Jugar paquete clásico", false) { onPlayClassic() }
                }
            }
            if (mounted && info != null && info.classicBytes > 0 && info.mountVerified) {
                KyvrenRedButton(
                    if (confirmDelete) {
                        "Tocá de nuevo: borrar clásico y recuperar " +
                            PreparedNotice.formatBytes(info.classicBytes)
                    } else {
                        "Borrar paquete clásico (" +
                            PreparedNotice.formatBytes(info.classicBytes) + ")"
                    },
                    Icons.Filled.Delete,
                ) {
                    if (confirmDelete) onDeleteClassic() else confirmDelete = true
                }
            }
            KyvrenChip("Compartir registro", false) { onShareLog() }
        }
        if (confirmDelete) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Se borra solo la extracción del paquete clásico. No se borran tus " +
                    "guardados, ni los módulos, ni los shaders, ni tu archivo original.",
                color = KyvMuted, fontSize = 12.5.sp,
            )
        }
    }
}

/**
 * Jugar en un clásico preparado cuyo original puede montar: montado
 * preferido, clásico visible. Nada se convierte ni se borra sin el toque
 * de Edward en uno de estos botones.
 */
@Composable
private fun KyvrenMountOffer(
    entry: GameEntry,
    onClose: () -> Unit,
    onPlayMounted: () -> Unit,
    onPlayClassic: () -> Unit,
    onCompress: () -> Unit = {},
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
            Text(entry.label, color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(
                "Tu paquete clásico" +
                    (classicBytes?.let { " de ${PreparedNotice.formatBytes(it)}" } ?: "") +
                    " ya anda. Para ahorrar espacio, el camino recomendado es " +
                    "comprimirlo: queda un solo romfs.kvpk verificado y Jugar " +
                    "entra directo, sin depender del montaje. También podés jugar " +
                    "montado desde tu archivo original, con el clásico de respaldo " +
                    "visible: la preparación montada no borra el clásico y, si el " +
                    "montaje falla, entrás desde el clásico y se te avisa en una línea.",
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton(
                    "Comprimir para ahorrar espacio", Icons.Filled.Refresh,
                ) { onCompress() }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Jugar montado",
                    color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF23232B))
                        .clickable { onPlayMounted() }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                )
                Text(
                    "Jugar paquete clásico",
                    color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF23232B))
                        .clickable { onPlayClassic() }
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

/**
 * Blindaje de lanzamiento: el montaje de este juego ya se sabe que falla
 * en el host y no hay paquete clásico de respaldo. No se lanzó a pantalla
 * negra: se dice el motivo y se ofrece preparar el paquete clásico antes
 * de jugar, o probar el montado de nuevo como elección explícita. Los
 * guardados, por title ID, no se tocan en ningún camino.
 */
@Composable
private fun KyvrenMountFailureNotice(
    entry: GameEntry,
    failure: MountLaunchGuard.Failure,
    baseThere: Boolean,
    onClose: () -> Unit,
    onPrepareClassic: () -> Unit,
    onRetryMounted: () -> Unit,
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
                MountLaunchGuard.failureText(failure.reason),
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (baseThere) {
                    KyvrenRedButton("Preparar paquete clásico y jugar", Icons.Filled.PlayArrow) {
                        onPrepareClassic()
                    }
                }
                Text(
                    "Probar montado de nuevo",
                    color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF23232B))
                        .clickable { onRetryMounted() }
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
            Spacer(Modifier.height(12.dp))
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
                                ", o prepará el paquete clásico desde el juego base y jugá " +
                                    "desde la extracción."
                            } else {
                                "."
                            }
                    mountMissing ->
                        "Este archivo ya no está donde estaba. Reubicalo y la entrada lo sigue " +
                            "sin perder su nombre ni su icono."
                    mount != null && !mount.hasBase ->
                        "Esto no es el juego base: falta el juego base en la carpeta para poder jugarlo."
                    else ->
                        "Al jugar, la primera vez se prepara lo ligero (configuración y " +
                            "shaders) y después entra directo; el juego se lee del archivo " +
                            "original, sin copiar su RomFS. No borres ni muevas ese archivo."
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
                            "Paquete clásico",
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
 * Fase 7: un juego ya montado cuyo archivo original (base, actualización o
 * DLC) se movió o se borró. No se lanza a un rom no encontrado: se nombra
 * lo que falta y se ofrece reubicar la base (re-preparar montado desde la
 * ruta nueva) o, si la base sigue ahí, re-preparar el montaje o el paquete
 * clásico. Los guardados, por title ID, no se tocan en ningún camino.
 */
@Composable
private fun KyvrenPreparedMountNotice(
    entry: GameEntry,
    onClose: () -> Unit,
    onRelocate: () -> Unit,
    onReprepareMounted: () -> Unit,
    onPrepareClassic: () -> Unit,
    onShareLog: () -> Unit,
) {
    val origins = MountLibrary.mountOrigins(entry.pack?.romfsMount ?: "")
    val missing = MountLibrary.missingOrigins(entry.pack?.romfsMount ?: "") { File(it).isFile }
    val baseThere = origins.firstOrNull()?.let { File(it).isFile } == true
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
            Text(
                "Este juego se lee de su archivo original y ya no está donde estaba: " +
                    missing.joinToString(", ") { File(it).name } + ". " +
                    if (baseThere) {
                        "Si volviste a ponerlo en tu carpeta, re-prepará el montaje; " +
                            "si no, prepará el paquete clásico desde el juego base y jugá " +
                            "desde la extracción. Tus guardados quedan intactos."
                    } else {
                        "Reubicalo y KYVREN prepara el montaje desde su nueva ruta, " +
                            "reusando los módulos en caché. Tus guardados quedan intactos."
                    },
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (baseThere) {
                    KyvrenRedButton("Re-preparar montado", Icons.Filled.Refresh) {
                        onReprepareMounted()
                    }
                    Text(
                        "Paquete clásico",
                        color = KyvWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF23232B))
                            .clickable { onPrepareClassic() }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                } else {
                    KyvrenRedButton("Reubicar archivo", Icons.Filled.Folder) { onRelocate() }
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
                "Comprimir ${entry.label} para ahorrar espacio",
                color = KyvWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Se prepara el paquete clásico de siempre y su RomFS queda " +
                    "guardado en un solo archivo romfs.kvpk comprimido y " +
                    "verificado. Después Jugar entra directo, sin depender " +
                    "del montaje desde tu archivo original.\n\n" +
                    (classicBytes?.let { KvpkLibrary.estimateText(it) }
                        ?: "Midiendo cuánto ocupa tu paquete clásico…") +
                    "\n\nTus guardados, módulos y shaders se conservan. La " +
                    "extracción clásica se poda solo después de verificar el " +
                    "comprimido: si la verificación falla, no se borra nada y " +
                    "tu paquete clásico queda como estaba. Cuando quieras, " +
                    "desde el detalle podés volver a paquete clásico.",
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KyvrenRedButton("Comprimir y jugar", Icons.Filled.PlayArrow) {
                    onCompress(classicBytes ?: 0, true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Solo comprimir",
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
                KvpkLibrary.failureText(reason) +
                    if (baseThere) {
                        ""
                    } else {
                        " Para volver a clásico necesito tu archivo original " +
                            "del juego y no lo encuentro en la carpeta ni en " +
                            "su ruta guardada."
                    },
                color = KyvMuted, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (baseThere) {
                    KyvrenRedButton(
                        "Volver a paquete clásico y jugar", Icons.Filled.PlayArrow,
                    ) { onReturnClassic() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Probar comprimido de nuevo",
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
