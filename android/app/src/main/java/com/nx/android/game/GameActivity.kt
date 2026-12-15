package com.nx.android.game

import android.annotation.SuppressLint
import android.app.Activity
import android.app.GameManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.nx.android.NxApp
import com.nx.android.R
import com.nx.android.appstate.PageFacts
import com.nx.android.appstate.PageState
import com.nx.android.appstate.PageStateStore
import com.nx.android.agent.ui.AgentConversationState
import com.nx.android.agent.ui.AgentDrawerHost
import com.nx.android.agent.ui.AgentEdgeBadge
import com.nx.android.core.storage.AppPaths
import com.nx.android.core.ui.ProvideAppLocale
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.core.ui.theme.NxTheme
import com.nx.android.data.AppLocale
import com.nx.android.data.AppLog
import com.nx.android.data.AudioSessionFile
import com.nx.android.data.GameLog
import com.nx.android.data.LogBundle
import com.nx.android.data.SaveShare
import com.nx.android.data.Gamespec
import com.nx.android.data.ModStore
import com.nx.android.data.MotionSettings
import com.nx.android.data.PrefsStore
import com.nx.android.data.DockedSettings
import com.nx.android.data.FpsCounterSettings
import com.nx.android.data.TurboSettings
import com.nx.android.domain.KvpkLibrary
import com.nx.android.domain.MountLaunchGuard
import com.nx.android.domain.TurboMode
import com.nx.android.data.FpsPinSettings
import com.nx.android.data.PacingChoiceStore
import com.nx.android.data.PacingScaleSettings
import com.nx.android.data.RuntimeCompiler
import com.nx.android.data.RuntimeStorage
import com.nx.android.data.RuntimeLibraries
import com.nx.android.data.GlRendererProbe
import com.nx.android.data.drivers.DriverCatalog
import com.nx.android.data.drivers.DriverFallbackStore
import com.nx.android.data.drivers.Drivers
import com.nx.android.data.hasGyroscope
import com.nx.android.data.library.LibraryFileScanner
import com.nx.android.data.playback.PackEnvStore
import com.nx.android.domain.CrashWatch
import com.nx.android.domain.GpuFamily
import com.nx.android.domain.KnownLaunchWarning
import com.nx.android.domain.RuntimeBuildMarker
import com.nx.android.domain.drivers.AutoDriver
import com.nx.android.domain.drivers.DriverFallback
import com.nx.android.domain.AudioSessionEventKind
import com.nx.android.game.GameActivity.Companion.prepareScope
import com.nx.android.game.overlay.audioOutputDevices
import com.nx.android.agent.ui.AgentDrawerHost as AgentDrawerHostAlias
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 音量键归 Android：游戏的音频走媒体音量组（AAUDIO_USAGE_GAME），系统拿不到这些键就永远调不了音量
 * （音量条不出现，游戏的声音也一点不变）。其余按键照旧交给游戏。
 */
internal fun forwardsKeyToGame(keyCode: Int): Boolean =
    keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
        keyCode != KeyEvent.KEYCODE_VOLUME_DOWN &&
        keyCode != KeyEvent.KEYCODE_VOLUME_MUTE

/** 游戏页的准备阶段（Loading 页的状态）：进程级的，页面重建时新实例读到的是同一份 */
internal enum class PreparePhase { IDLE, RUNNING, READY, FAILED, WARNING }

/**
 * One game in this process (":play"): the launch lands here first as a Loading page, and a prepare of
 * the process's own ([prepareScope], outliving any activity instance) brings the host in — the fingerprint
 * is checked against the pack, a stale runtime is rebuilt by a porter subprocess right here, and the host
 * is copied into the app's private folder. Only when that is done does the page load the host
 * ([System.load]), put the SurfaceView in (its surfaceCreated must not fire before the host is in) and
 * start it ([Native.start]).
 *
 * 游戏内的一切界面都归宿主核心画（虚拟手柄、四页签菜单、计数器、布局编辑器、存档选择器——上游的那套）；
 * App 在游戏画面上只画助手（左缘的徽标、右缘滑出的抽屉，游戏照常跑）。宿主菜单的「声音输出」回调游戏页的
 * [openAudioMenu]，弹 App 自己的选设备对话框。宿主结束进程就是游戏结束（一个进程一个进程一把钥匙——
 * 一个进程一个游戏），[endProcess] 是主动版。起来了的宿主不能在同进程再起一次，重建出来的活动只把
 * 新窗口交给跑着的游戏（[hostRunning]）。
 */
@AndroidEntryPoint
class GameActivity : ComponentActivity(), SurfaceHolder.Callback {

    companion object {
        const val EXTRA_PACK = "pack"          // the data pack folder (the port's output, shared storage)
        const val EXTRA_TITLE_ID = "title_id"  // keeps the saves, the temp and the log apart per game
        const val EXTRA_NAME = "name"
        const val EXTRA_REBUILD = "rebuild"    // the runtime is rebuilt first, whatever it looks like now

        /** a start already happened in this process: a recreated activity takes the running game's window over */
        @Volatile var hostRunning = false

        /** the prepare runs on the process's own scope: an activity recreation does not kill it, and does not re-run it */
        private val prepareScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var prepareJob: Job? = null

        // ---- the prepare's states, process-level: the Loading page of whichever instance is current reads these ----
        internal var preparePhase by mutableStateOf(PreparePhase.IDLE); private set
        internal var prepareStep by mutableStateOf("")       // what the prepare is doing right now (the porter's line)
        internal var prepareReason by mutableStateOf("")     // the failure's own reason (why the rebuild stopped)
        // KYVREN: el bloqueo del guardián de montaje (motivo del lector y
        // respaldo clásico encontrado, si hay): la pantalla de fallo ofrece
        // jugar desde el clásico o preparar el clásico y compartir el
        // registro, no solo Reintentar/Salir.
        internal var mountBlockReason by mutableStateOf("")
        internal var mountClassicBackup by mutableStateOf("")
        // El bloqueo fue de un paquete comprimido (KVPK), no de un montaje:
        // los botones de la pantalla de fallo lo nombran bien y el pedido
        // de clásico viaja marcado (la biblioteca resuelve el dump).
        internal var kvpkBlock by mutableStateOf(false)
        /** La generación Adreno leída por el auto-driver (0 = no se leyó); de proceso, como la preparación. */
        @Volatile internal var autoDriverGeneration: Int = 0
        // Aviso conocido antes de lanzar (KnownLaunchWarning): el texto y
        // para qué pack ya se aceptó («Jugar igual») en este proceso. Sin
        // aceptar, startPrepare no prepara ni arranca: primero el aviso.
        internal var launchWarning by mutableStateOf("")
        @Volatile internal var launchWarningAcceptedFor: String = ""
        // Crash del host ya corriendo (CrashWatch sobre log.txt): el motivo
        // visible sobre la superficie, nunca pantalla negra en silencio.
        internal var crashReason by mutableStateOf("")
        @Volatile private var preparedHostPath = ""          // where the prepared host landed (READY)
        @Volatile private var startClaimed = false           // exactly one instance turns a READY prepare into a game
        private var currentInstance = WeakReference<GameActivity?>(null)

        /** The delayed kill [endProcess] posted, if any (M16): a fresh launch reusing this
         *  same process cancels it, so it cannot murder the new game. One handler for the
         *  whole process: only the same Handler instance can remove its own callbacks. */
        private val killHandler = Handler(Looper.getMainLooper())
        private var pendingKill: Runnable? = null

        /** the game again (back from the app): the running page comes to the front, no new one is made */
        fun resume(activity: Activity) {
            activity.startActivity(
                Intent(activity, GameActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    @Inject lateinit var compiler: RuntimeCompiler
    @Inject lateinit var runtimeStorage: RuntimeStorage
    /** 攻关档案的导出：打包器在环境里跑 */
    /** 玩家的 nx2android 文件夹：攻关档案（gamespec/）落在里面 */
    @Inject lateinit var paths: AppPaths
    /** 助手的会话：整个 App 一份——首页的抽屉与这里的抽屉看的都是它 */
    @Inject lateinit var agentConversation: AgentConversationState
    /** 页面状态快照：助手想知道玩家此刻在哪一局，就读它 */
    @Inject lateinit var pageState: PageStateStore

    /** 界面语言：toast 与助手的词从这里取 */
    private val locale: AppLocale get() = (application as NxApp).locale

    private var packPath: String? = null
    private var packTitleId: String? = null
    private var packName: String = ""
    /** 这次进来是要重建运行库的（游戏闪退后玩家点的「重新构建」）：目录里那份对不上也不将就，重编一次 */
    private var forceRebuild = false

    /** 玩家在处理哪一局：助手据此知道这局是哪一局、运行参数是什么 */
    private fun gamePageState(): PageState {
        val facts = mutableMapOf<String, String>()
        // 运行参数：包里的 env.txt 写着它们（语言与 Vulkan 驱动）
        packPath?.let { pack ->
            val (lang, driver) = PackEnvStore.current(File(pack))
            if (!lang.isNullOrBlank()) facts[PageFacts.LANGUAGE] = lang
            if (!driver.isNullOrBlank()) facts[PageFacts.DRIVER] = driver
        }
        return PageState(
            page = "game",
            titleId = packTitleId.orEmpty(),
            name = packName,
            facts = facts,
        )
    }

    /** the game UI (surface, assistant) is in the view tree: the native calls and the input paths are live */
    private var gameUiReady = false

    /**
     * Fase 10: el bloqueo y el desbloqueo de la pantalla (el receptor vive
     * lo que vive esta actividad; se registra al crearla y se quita al
     * destruirla). Solo anota cuando el juego está corriendo.
     */
    private var audioSessionReceiver: BroadcastReceiver? = null

    // 助手在游戏画面上的入口（左缘的那条把手）：玩家可以在设置里把它收走
    private var agentBadge by mutableStateOf(true)
    /** 助手的侧抽屉开着吗（游戏里从左边缘那枚徽标进来） */
    private var agentDrawerOpen by mutableStateOf(false)
    /** 抽屉第一次打开之后就一直留在组合里；之前不组合它（游戏启动时不必付这份开销） */
    private var agentEverOpened by mutableStateOf(false)
    /** 宿主菜单的「声音输出」弹出的 App 对话框（列系统给的设备，选了经 JNI 送回宿主） */
    private var audioMenuOpen by mutableStateOf(false)

    /** 外接屏：详情页运行选项开了这个模式、运行库也支持时，游戏画上插着的显示器，本机变手柄 */
    private var external: ExternalDisplay? = null

    /** 外接屏正接着吗（助手层按它盖住冻结的手机画面，给出"画面在外接屏"的提示） */
    private var externalActive by mutableStateOf(false)

    /**
     * 外接屏：包的 env.txt 里 NX2A_EXTERNAL_DISPLAY=1 且运行库有这个能力（frontCaps 探测，旧运行库
     * 没有该符号——runCatching 探到 0 就当作不支持）才开。先读开关再探测：没开这个模式的游戏
     * 不必白付一次 JNI（旧运行库还要吞一个 UnsatisfiedLinkError）。Presentation 属于这个 Activity，
     * 页面被系统重建时这里会再走一遍，新实例把外接屏接回来。
     */
    private fun setupExternalDisplay() {
        if (external != null || packPath.isNullOrEmpty()) return
        if (!PackEnvStore.externalDisplay(File(packPath!!))) return
        val supported = runCatching { Native.frontCaps() }.getOrDefault(0) and Native.FRONT_CAPS_EXTERNAL != 0
        if (!supported) {
            AppLog.line("external display requested but this runtime predates it; rebuild the game's runtime to enable it")
            return
        }
        external = ExternalDisplay(this, object : ExternalDisplay.Listener {
            // 重建的窄窗口：旧实例 onDestroy 的 stop 可能落在新实例 attach 之后——不是当前实例就不碰
            // 宿主的窗口（旧的 null 会把新实例刚送上去的外接屏摘掉，且无人再接回）
            private fun mine(): Boolean = currentInstance.get() === this@GameActivity
            override fun surfaceChanged(surface: Surface, width: Int, height: Int) {
                if (!mine()) return
                externalActive = true
                runCatching { Native.externalSurface(surface) }   // 游戏画到那块屏上
                    .onFailure { AppLog.line("[RED] external surface rejected by the host: ${it.message}") }
            }
            override fun surfaceLost() {
                if (!mine()) return
                externalActive = false
                runCatching { Native.externalSurface(null) }      // 屏没了：游戏回到手机
                    .onFailure { AppLog.line("[RED] external surface release failed: ${it.message}") }
            }
        }).also { it.start() }
    }

    private val inputManager: InputManager get() = getSystemService(InputManager::class.java)

    private fun isGamepad(deviceId: Int): Boolean {
        val d = inputManager.getInputDevice(deviceId) ?: return false
        if (d.isVirtual) return false   // 虚拟设备（小米常驻的 uinput-xiaomi 之类）：它说是手柄，却从不发输入
        val s = d.sources
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
               (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    private fun immersive() {
        window.decorView   // the decor must exist: the insets controller hangs off it (a plain Activity has none until it is asked for)
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else @Suppress("DEPRECATION") window.decorView.systemUiVisibility =
            (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }

    /**
     * 横屏时窗口铺满整块屏幕：默认的挖孔策略下，系统把整个窗口避开刘海/挖孔，窗口窄一条。
     * 游戏画面是在这个窗口里居中的，于是整幅画面被推到右边，左边多出一条黑带（挖孔正好在那条带上）。
     * 允许画进挖孔区之后，窗口就是整块屏幕，画面居中到整块屏上，左右黑边等宽，挖孔落在黑边里。
     */
    private fun drawOverCutout() {
        if (Build.VERSION.SDK_INT < 28) return   // 挖孔从 Android 9 起才有；更早的设备本来就不避让
        val lp = window.attributes
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.attributes = lp
        WindowCompat.setDecorFitsSystemWindows(window, false)   // 内容铺满整块屏幕，inset 自己处理
    }

    // 宿主菜单的「导入 Lossless.dll」：App 只提供系统文件选择器，落点是宿主的数据包目录——
    // Native.start 把 pack 当 DM_ROOT 交给宿主，settings.txt 与 DLL 都在那里，不是 App 的 filesDir。
    private val gameFiles by lazy { org.nx2a.GameFiles(this, packPath?.let { File(it) } ?: filesDir) }

    /** 宿主从输入线程经 JNI 调来：只负责弹选择器，UI 的活交给 GameFiles 自己切回主线程。 */
    fun importLosslessDll() = gameFiles.openLossless()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // M16: un arranque nuevo en este mismo proceso cancela la muerte pendiente del anterior:
        // sin esto, el killProcess de 300 ms de endProcess podía matar el juego recién lanzado.
        // Si había una muerte pendiente, el juego anterior estaba saliendo: no se reutiliza su
        // host, se vuelve a preparar desde cero.
        pendingKill?.let { killHandler.removeCallbacks(it); pendingKill = null; hostRunning = false; preparePhase = PreparePhase.IDLE; startClaimed = false; preparedHostPath = "" }
        // 游戏进程自己的日志（App 的日志只在主进程里开过，这里也开一份：游戏出问题时看得到）
        AppLog.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        currentInstance = WeakReference(this)
        // Fase 10: el bloqueo y el desbloqueo de la pantalla quedan en la
        // sesión de audio del paquete (nunca en las preferencias: este
        // proceso es `:play`). Se registra antes de los retornos de abajo
        // para que también lo haga la instancia que retoma un juego en marcha.
        audioSessionReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> recordAudioSessionEvent(AudioSessionEventKind.SCREEN_OFF)
                    Intent.ACTION_SCREEN_ON -> recordAudioSessionEvent(AudioSessionEventKind.SCREEN_ON)
                }
            }
        }
        runCatching {
            registerReceiver(audioSessionReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            })
        }
        packPath = intent.getStringExtra(EXTRA_PACK)
        packTitleId = intent.getStringExtra(EXTRA_TITLE_ID)?.ifEmpty { null }
        packName = intent.getStringExtra(EXTRA_NAME) ?: ""
        forceRebuild = intent.getBooleanExtra(EXTRA_REBUILD, false)
        immersive()
        drawOverCutout()
        if (hostRunning) {
            installGameUi(); setupExternalDisplay()
            // La vigilancia de crash vive en el lifecycle de la instancia:
            // una recreación la relanza sobre el mismo pack.
            packPath?.let { watchForCrash(File(it)) }
            return
        }   // a recreation (the system rebuilt the activity): the running game takes the new window in surfaceCreated
        // 没带包的一条（resume 的自愈）：这个进程里没有正在跑的游戏，也没有准备在进行——
        // 它是「从不杀」模型下的清道夫，把幽灵进程收掉。
        if (packPath.isNullOrEmpty()) {
            toast(locale.str(R.string.game_no_game_to_run)); endProcess(); return
        }
        // 上一份准备已经就绪（页面在准备期被重建、又或上一个实例没了）：这份实例直接接手开跑
        if (preparePhase == PreparePhase.READY && !startClaimed && preparedHostPath.isNotEmpty()) {
            startClaimed = true
            startGame(preparedHostPath)
            return
        }
        // 出生即 Loading：Back 被接管，SurfaceView 一概不进视图树——
        // surfaceCreated 若早于 System.load 会抛 UnsatisfiedLinkError。准备在进程级的协程里做，
        // 页面重建时不重跑（新实例只接管 Loading 界面）。
        showLoading()
        startPrepare()
    }

    /**
     * L6: esta actividad es singleTask, así que un segundo intento de lanzamiento no crea
     * otra instancia: llega aquí. Antes no había onNewIntent y ese intento se perdía en
     * silencio (otro juego, o «reconstruir», que nunca llegaba). Con un juego en marcha
     * no hay nada que hacer (ya está al frente); sin juego, el intento es un lanzamiento
     * nuevo con sus propios extras y se prepara como en onCreate.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (hostRunning) return
        if (prepareJob?.isActive == true) return
        val pack = intent.getStringExtra(EXTRA_PACK) ?: return
        if (packPath == pack && preparePhase == PreparePhase.READY && !startClaimed) {
            startClaimed = true
            startGame(preparedHostPath)
            return
        }
        packPath = pack
        packTitleId = intent.getStringExtra(EXTRA_TITLE_ID)?.ifEmpty { null }
        packName = intent.getStringExtra(EXTRA_NAME) ?: ""
        forceRebuild = intent.getBooleanExtra(EXTRA_REBUILD, false)
        showLoading()
        startPrepare()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---- 出生即 Loading：准备期的唯一画面（进行中 / 失败，成功后整个被游戏 UI 换掉）----

    private fun showLoading() {
        gameUiReady = false
        val loading = ComposeView(this)
        loading.setViewTreeLifecycleOwner(this)
        loading.setViewTreeViewModelStoreOwner(this)
        loading.setViewTreeSavedStateRegistryOwner(this)
        loading.setContent { NxTheme { ProvideAppLocale(locale) { LoadingPage() } } }
        setContentView(loading)
    }

    @Composable
    private fun LoadingPage() {
        val name = packName
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (name.isNotBlank()) {
                    Text(name, color = Color.White,
                         style = MaterialTheme.typography.titleLarge,
                         maxLines = 1)
                    Spacer(Modifier.height(18.dp))
                }
                when (preparePhase) {
                    PreparePhase.RUNNING -> {
                        CircularProgressIndicator(color = NxPalette.Cream)
                        Spacer(Modifier.height(14.dp))
                        Text(stringResource(R.string.runtime_rebuilding), color = Color.White.copy(alpha = 0.75f),
                             style = MaterialTheme.typography.bodyMedium)
                        // 进度来自同进程读 porter 子进程的 stdout：它说到哪儿了，这里就写到哪儿
                        if (prepareStep.isNotBlank()) Text(prepareStep, color = Color.White.copy(alpha = 0.5f),
                             style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.runtime_rebuild_hint), color = Color.White.copy(alpha = 0.5f),
                             style = MaterialTheme.typography.bodySmall,
                             textAlign = TextAlign.Center)
                    }
                    PreparePhase.FAILED -> {
                        Text(prepareReason.ifBlank { stringResource(R.string.runtime_update_failed) },
                             color = Color.White, style = MaterialTheme.typography.bodyMedium,
                             textAlign = TextAlign.Center)
                        Spacer(Modifier.height(22.dp))
                        if (mountBlockReason.isNotBlank()) {
                            // Blindaje de montaje: salidas que actúan. Con
                            // paquete clásico válido se juega desde él; sin
                            // respaldo se pide prepararlo (la biblioteca lo
                            // encola y auto-lanza al volver). El registro
                            // se comparte de verdad (zip con logs y
                            // run-summary), también desde acá.
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (mountClassicBackup.isNotBlank()) {
                                    Button(onClick = { playClassicBackup() }) {
                                        Text("Jugar desde el paquete clásico")
                                    }
                                } else {
                                    Button(onClick = { prepareClassicAndPlay() }) {
                                        Text(if (kvpkBlock) "Preparar paquete clásico y jugar" else "Preparar comprimido y jugar")
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = { shareFailureLog() }) {
                                        Text("Compartir registro")
                                    }
                                    Button(onClick = { startPrepare() }) {
                                        Text(
                                            if (kvpkBlock) "Probar comprimido de nuevo"
                                            else "Reintentar"
                                        )
                                    }
                                    Button(onClick = { endProcess() }) {
                                        Text("Salir del juego")
                                    }
                                }
                            }
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = { startPrepare() }) {   // 重试：重新判断一次并再准备
                                        Text(stringResource(R.string.runtime_retry))
                                    }
                                    Button(onClick = { endProcess() }) {
                                        Text(stringResource(R.string.drawer_exit))
                                    }
                                }
                                Button(onClick = { shareFailureLog() }) {
                                    Text("Compartir registro")
                                }
                            }
                        }
                    }
                    PreparePhase.WARNING -> {
                        // Aviso conocido de esta versión (p. ej. Ori base
                        // 1.0.0 sin la actualización 1.2.1): motivo en
                        // español antes de lanzar, con salidas que actúan.
                        Text(launchWarning, color = Color.White,
                             style = MaterialTheme.typography.bodyMedium,
                             textAlign = TextAlign.Center)
                        Spacer(Modifier.height(22.dp))
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Button(onClick = {
                                launchWarningAcceptedFor = packPath.orEmpty()
                                startPrepare()
                            }) {
                                Text("Jugar igual")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(onClick = { shareFailureLog() }) {
                                    Text("Compartir registro")
                                }
                                Button(onClick = { endProcess() }) {
                                    Text("Salir del juego")
                                }
                            }
                        }
                    }
                    PreparePhase.READY, PreparePhase.IDLE -> {}
                }
            }
        }
    }

    // ---- 准备：指纹检查 →（对不上就地重建）→ 拷进私有目录；全程在进程级协程里 ----

    private fun startPrepare() {
        if (prepareJob?.isActive == true) return   // 页面重建：协程还在，新实例只接管 Loading 界面
        val pack = packPath ?: return
        // Aviso conocido de esta versión, antes de preparar/arrancar: la
        // versión de pantalla sale del manifiesto del pack. Aceptado una
        // vez en este proceso («Jugar igual»), no se repite en el reintento.
        val warning = runCatching {
            val ported = LibraryFileScanner.portFromPack(File(pack))
            KnownLaunchWarning.forGame(
                ported?.titleId ?: packTitleId, ported?.display)
        }.getOrNull()
        if (warning != null && launchWarningAcceptedFor != pack) {
            launchWarning = warning
            prepareReason = warning
            preparePhase = PreparePhase.WARNING
            AppLog.line("[aviso] $warning")
            return
        }
        launchWarning = ""
        startClaimed = false
        preparePhase = PreparePhase.RUNNING
        prepareStep = ""
        prepareReason = ""
        mountBlockReason = ""
        mountClassicBackup = ""
        kvpkBlock = false
        prepareJob = prepareScope.launch {
            var outcome = prepareRuntime(File(pack))
            // Blindaje del Modo Montaje (KYVREN): con el runtime ya en su
            // sitio y todavía en la pantalla de carga, la comprobación
            // previa con el lector del host decide si este montaje puede
            // arrancar. Si no monta y no hay carpeta extraída, no se entra
            // a pantalla negra: la carga queda fallida con el motivo en
            // español y la biblioteca cae al paquete clásico o lo ofrece.
            if (outcome.ok) {
                val verdict = mountGuardVerdict(File(pack), outcome.hostPath)
                if (verdict.blockedReason != null) {
                    // La pantalla de bloqueo necesita el motivo y el
                    // respaldo para ofrecer salidas que actúan; el texto
                    // no afirma «no hay respaldo» sin haberlo buscado.
                    mountBlockReason = verdict.blockedReason
                    mountClassicBackup = verdict.classicBackup
                    kvpkBlock = verdict.fromCompressed
                    outcome = PrepareOutcome(
                        reason = if (verdict.fromCompressed) {
                            KvpkLibrary.blockedText(
                                verdict.blockedReason,
                                verdict.classicBackup.isNotBlank(),
                            )
                        } else {
                            MountLaunchGuard.blockedText(
                                verdict.blockedReason,
                                verdict.classicBackup.isNotBlank(),
                            )
                        }
                    )
                } else if (verdict.folderFallback) {
                    withContext(Dispatchers.Main) {
                        toast(
                            if (verdict.fromCompressed) {
                                KvpkLibrary.folderFallbackText()
                            } else {
                                MountLaunchGuard.folderFallbackText()
                            }
                        )
                    }
                }
            }
            withContext(Dispatchers.Main) {
                if (outcome.ok) {
                    // 成功：Loading 收起。由「当下活着的那份实例」开跑（重建期间的新实例接手）
                    preparedHostPath = outcome.hostPath
                    val driver = currentInstance.get()
                    // A2: la instancia que recogió la preparación puede estar destruida
                    // (rotación durante la preparación): sobre ella no se arranca nada.
                    if (driver != null && !driver.isDestroyed && !driver.isFinishing && !startClaimed) {
                        startClaimed = true
                        driver.startGame(outcome.hostPath)
                    } else preparePhase = PreparePhase.READY   // 没有活着的实例：下一次 onCreate 接手
                } else {
                    preparePhase = PreparePhase.FAILED
                    prepareReason = outcome.reason
                    // 起不来也是这局的事：记进那局的档案
                    Gamespec.appendEvent(
                        paths.nxHome,
                        packTitleId.orEmpty(),
                        Gamespec.LAUNCH_FAILED,
                        outcome.reason,
                    )
                }
            }
        }
    }

    private data class PrepareOutcome(val ok: Boolean = false, val hostPath: String = "", val reason: String = "")

    /**
     * El sello del entorno instalado (.nx2a-payload, lo escribe Env al
     * reconstruir el entorno): si el marcador del runtime trae otro, el host
     * se compiló con el entorno anterior y solo el host se reconstruye al
     * jugar, sin re-portear el juego. Marcador viejo sin sello = comodín:
     * nunca se fuerza la reconstrucción de un juego que ya anda.
     */
    private fun currentEnvStamp(): String = try {
        File(paths.files, ".nx2a-payload").readText().trim()
    } catch (_: Exception) {
        ""
    }

    private suspend fun prepareRuntime(pack: File): PrepareOutcome {
        applyAutoDriver(pack)
        val ported = LibraryFileScanner.portFromPack(pack)
            ?: return PrepareOutcome(reason = locale.str(R.string.main_cannot_run_not_a_pack, pack.name))
        val dir = runtimeStorage.dir(ported.titleId)
        // forceRebuild：玩家点名要重建（闪退后的「重新构建」）——目录里那份对不上也不将就，一律重编。
        // 旧格式的包（清单带 host，运行库在包里）：包里那份若还是旧前端的 libdmplay.so，不晋升——
        // 就地重建（重建写的是新名字 libdmhost.so 与新标记，旧文件随之作废）。
        if (ported.hostDeclared) {
            if (ported.runnable && !forceRebuild && ported.host.name == "libdmhost.so") {
                if (runtimeStorage.complete(dir) && runtimeStorage.matches(ported, runtimeStorage.readMarker(dir))) {
                    return PrepareOutcome(ok = true, hostPath = runtimeStorage.hostOf(dir).absolutePath)
                }
                try {
                    // A5: también en el hilo principal (prepareRuntime corre en Default).
                    withContext(Dispatchers.Main) { prepareStep = locale.str(R.string.runtime_promoting) }
                    withContext(Dispatchers.IO) {
                        RuntimeLibraries.copyForLaunch(ported, dir)
                    }
                    // 拷完由 App 写入构建标记（标记最后落盘：它在就说明运行库完整，下次启动直接加载）。
                    runtimeStorage.writeMarker(dir, RuntimeBuildMarker(
                        profileH = ported.profileH, envStamp = currentEnvStamp()))
                } catch (e: Exception) {
                    return PrepareOutcome(reason = e.message.orEmpty().ifBlank { e.javaClass.simpleName })
                }
                if (!runtimeStorage.complete(dir)) {
                    return PrepareOutcome(reason = locale.str(R.string.main_cannot_run_no_host, pack.name))
                }
                return PrepareOutcome(ok = true, hostPath = runtimeStorage.hostOf(dir).absolutePath)
            }
            rebuild(pack)?.let { return it }
        } else {
            // 新格式：运行库是统一目录里的正本，标记在就零拷贝加载——App 更新不动它（不按版本重建）；
            // 只有标记没了或文件不完整（无法加载）才就地重建，重建把运行库写回目录，启动判断只读目录侧。
            // Persistencia (KYVREN): si el entorno cambió desde que se compiló
            // este host (sello del marcador != sello instalado, ambos con
            // valor), solo el host se reconstruye acá; el paquete, los
            // shaders y el contenedor quedan como estaban, sin re-portear.
            // Si esa reconstrucción falla y el host anterior está entero, se
            // juega con el anterior: actualizar nunca deja sin jugar.
            val marker = runtimeStorage.readMarker(dir)
            val envStale = !forceRebuild && marker != null &&
                marker.envStamp.isNotEmpty() && currentEnvStamp().isNotEmpty() &&
                marker.envStamp != currentEnvStamp() &&
                runtimeStorage.complete(dir) && runtimeStorage.matches(ported, marker)
            if (!forceRebuild && !envStale && runtimeStorage.complete(dir) && runtimeStorage.matches(ported, marker)) {
                return PrepareOutcome(ok = true, hostPath = runtimeStorage.hostOf(dir).absolutePath)
            }
            val rebuildFailure = rebuild(pack)
            if (rebuildFailure != null) {
                if (envStale && runtimeStorage.complete(dir) &&
                    runtimeStorage.matches(ported, runtimeStorage.readMarker(dir))
                ) {
                    return PrepareOutcome(ok = true,
                        hostPath = runtimeStorage.hostOf(dir).absolutePath)
                }
                return rebuildFailure
            }
        }
        // 重建之后（或目录里已就位的那份）：清单与标记都核对过了，这里只认目录
        val fresh = LibraryFileScanner.portFromPack(pack) ?: ported
        val freshMarker = runtimeStorage.readMarker(ported.titleId)
        if (!runtimeStorage.complete(dir) || !runtimeStorage.matches(fresh, freshMarker)) {
            return PrepareOutcome(reason = locale.str(R.string.game_needs_report))
        }
        runtimeStorage.pruneLegacyHost(dir)   // 改名前的旧前端库（libdmplay.so）：新库就位后才扔（重建失败时它还能跑）
        return PrepareOutcome(ok = true, hostPath = runtimeStorage.hostOf(dir).absolutePath)
    }

    /**
     * 就地重建（porter 子进程，stdout 读进来就是 Loading 的进度）；成功返回 null，失败返回原因。
     *
     * 这一步的输出写进游戏自己的文件夹（rebuild.log，每次重建覆盖）：重建只发生在启动这一刻，
     * 它属于这个游戏，游戏详情页的日志包会把它一起带走。
     */
    private suspend fun rebuild(pack: File): PrepareOutcome? {
        val writer = try {
            val log = File(pack, GameLog.REBUILD_FILE)
            log.writeText("")
            log.writer()
        } catch (e: Exception) {
            null
        }
        val result = compiler.rebuild(pack.absolutePath) { line ->
            // A5: prepareStep es estado de Compose: solo se toca en el hilo principal.
            // El porter escribe desde su hilo (Dispatchers.Default); el valor se publica aquí.
            Handler(Looper.getMainLooper()).post { prepareStep = line }
            try {
                writer?.write(line + "\n")
                writer?.flush()
            } catch (e: Exception) {
            }
        }
        try { writer?.close() } catch (e: Exception) {}
        // 重建是这局的事：记进那局的档案（玩家问「刚才为什么重编了一遍」时查得到）
        Gamespec.appendEvent(
            paths.nxHome,
            packTitleId.orEmpty(),
            Gamespec.REBUILD,
            if (result.success) "runtime rebuild done" else "runtime rebuild failed: ${result.reason}",
        )
        if (!result.success) return PrepareOutcome(reason = result.reason)
        return null
    }

    // ---- 开跑：加载宿主 → 游戏进视图树 → Native.start（全部在主线程上，SurfaceView 最后进）----

    /** El veredicto de la comprobación previa: bloqueado con motivo, o arranca (quizá desde la carpeta). */
    private data class MountVerdict(
        val blockedReason: String? = null,
        val folderFallback: Boolean = false,
        val classicBackup: String = "",
        /** El veredicto es del paquete comprimido (KVPK), no de un montaje. */
        val fromCompressed: Boolean = false,
    )

    /**
     * La comprobación previa del montaje, en la corrutina de preparación y
     * antes de [Native.start]: carga el host (cargarlo de nuevo al arrancar
     * no hace nada) y le pregunta a su propio lector si la lista de dumps
     * del paquete monta. Clásico, montado o caído a la carpeta extraída
     * arrancan; fallido sin respaldo bloquea con el motivo en español y
     * queda registrado en el paquete para que la biblioteca no relance a
     * ciegas. Un runtime viejo sin el gancho no bloquea: sigue como antes
     * y protege la evidencia del registro en la biblioteca. Las cadenas
     * van en español en el código, como el resto de KYVREN; strings.xml
     * compartido no se mueve.
     */
    private fun mountGuardVerdict(pack: File, host: String): MountVerdict {
        // Paquete comprimido (KVPK): se valida antes que el montaje. Un
        // paquete es comprimido o montado o clásico; si el env trae
        // DM_ROMFS_KVPK, ese es el rom que el host va a servir.
        val kvpk = KvpkLibrary.detect(pack)
        if (kvpk.compressed) return kvpkGuardVerdict(pack, host, kvpk)
        val dumpList = MountLaunchGuard.envValue(pack, "DM_ROMFS_MOUNT")
            ?: return MountVerdict()
        if (dumpList.isBlank()) return MountVerdict()
        // Paquete montado, nuevo o de una preparación anterior: entra
        // directo leyendo del archivo original. La comprobación previa
        // usa el mismo lector del host; solo bloquea si ese lector dice
        // que no monta y no hay carpeta extraída de respaldo. Nunca se
        // reprepara un paquete existente por ser de un método anterior
        // (Silksong, 2026-12-15: la biblioteca ya lanzaba directo, pero
        // esta pantalla lo bloqueaba como «método anterior»).
        val keysPath = MountLaunchGuard.envValue(pack, "DM_MOUNT_KEYS")
        if (MountLaunchGuard.okMatches(pack, dumpList, keysPath, host)) {
            return MountVerdict()
        }
        val fallbackDir = MountLaunchGuard.envValue(pack, "DM_ROMFS")
            ?: File(pack, "romfs").absolutePath
        val verdict = runCatching {
            System.load(host)
            Native.mountCheck(dumpList, keysPath.orEmpty(), fallbackDir)
        }.getOrElse {
            // Runtime viejo sin el gancho: no bloquear un paquete que ya
            // funcionaba; el host decide al primer acceso a rom y la
            // evidencia del registro protege el siguiente arranque.
            AppLog.line(
                "[montaje] comprobación previa no disponible para " +
                    "${packTitleId.orEmpty()}: ${it.message}; arranco igual"
            )
            return MountVerdict()
        }
        val reason = verdict.substringAfter('\n', "").trim()
        return when {
            verdict.startsWith("failed") -> {
                MountLaunchGuard.recordFailure(pack, dumpList, keysPath, reason, host)
                AppLog.line(
                    "[montaje] no monta ${packTitleId.orEmpty()}: $reason"
                )
                MountVerdict(
                    blockedReason = reason.ifBlank {
                        "el lector del host no pudo montar el archivo original"
                    },
                    classicBackup = classicBackupPack(pack)?.absolutePath.orEmpty(),
                )
            }
            verdict.startsWith("fallback") -> {
                MountLaunchGuard.recordFailure(pack, dumpList, keysPath, reason, host)
                MountVerdict(folderFallback = true)
            }
            else -> {
                MountLaunchGuard.recordOk(pack, dumpList, keysPath, host)
                MountVerdict()
            }
        }
    }


    /**
     * La comprobación previa del paquete comprimido, antes de
     * [Native.start]: el mismo gancho JNI del montaje
     * (`Native.mountCheck`, el provider del host extendido a
     * DM_ROMFS_KVPK por el frente host), con la ruta absoluta del
     * romfs.kvpk como primer argumento, sin claves (el comprimido no se
     * descifra con prod.keys) y la carpeta extraída como respaldo. El
     * protocolo de respuesta es el del montaje: "" leyó bien,
     * "fallback\n<motivo>" no leyó pero la carpeta sirve, "failed\n<motivo>"
     * no leyó y no hay respaldo. CONTRATO CON EL FRENTE HOST: mountCheck
     * debe aceptar esa ruta .kvpk y responder así; si un runtime viejo no
     * tiene el gancho o no sabe leer KVPK, acá se bloquea con el motivo y
     * salidas (clásico de respaldo, volver a clásico, compartir registro)
     * en vez de lanzar a pantalla negra, porque ese host tampoco serviría
     * el comprimido al jugar. Un KVPK roto en disco (ausente/vacío) ni
     * llega al JNI: el motivo ya es exacto.
     */
    private fun kvpkGuardVerdict(
        pack: File,
        host: String,
        info: KvpkLibrary.Info,
    ): MountVerdict {
        val file = info.file
        if (info.broken || file == null) {
            val reason = info.reason
                ?: "el paquete declara un RomFS comprimido que no está en disco"
            if (file != null) KvpkLibrary.recordFailure(pack, file, host, reason)
            AppLog.line("[RED] kvpk pre-check broken for ${packTitleId.orEmpty()}: $reason")
            return MountVerdict(
                blockedReason = reason,
                classicBackup = classicBackupPack(pack)?.absolutePath.orEmpty(),
                fromCompressed = true,
            )
        }
        if (file.isDirectory) {
            // Contenedor NXZR: info.file es el árbol romfs_nxzr, no un
            // romfs.kvpk. Su presencia ya la verificó detect() y lo sirve
            // DM_ROMFS_ZSTD; mountCheck solo sabe leer .kvpk y respondía
            // "fallback" sobre un paquete sano (aviso falso). Se limpia
            // el marcador que esa respuesta dejó escrito.
            KvpkLibrary.clearFailure(pack)
            return MountVerdict(fromCompressed = true)
        }
        if (KvpkLibrary.okMatches(pack, file, host)) {
            return MountVerdict(fromCompressed = true)
        }
        val verdict = runCatching {
            System.load(host)
            val fallbackDir = MountLaunchGuard.envValue(pack, "DM_ROMFS")
                ?: File(pack, "romfs").absolutePath
            Native.mountCheck(file.absolutePath, "", fallbackDir)
        }.getOrElse {
            val reason = "esta versión del motor no sabe leer el paquete " +
                "comprimido (romfs.kvpk): actualizá KYVREN o volvé al " +
                "paquete clásico"
            AppLog.line("[RED] kvpk pre-check unavailable in this runtime: ${it.message}")
            KvpkLibrary.recordFailure(pack, file, host, reason)
            return MountVerdict(
                blockedReason = reason,
                classicBackup = classicBackupPack(pack)?.absolutePath.orEmpty(),
                fromCompressed = true,
            )
        }
        val reason = verdict.substringAfter('\n', "").trim()
        return when {
            verdict.startsWith("failed") -> {
                KvpkLibrary.recordFailure(pack, file, host, reason)
                AppLog.line(
                    "[RED] kvpk pre-check failed for ${packTitleId.orEmpty()}: $reason"
                )
                MountVerdict(
                    blockedReason = reason.ifBlank {
                        "el lector del host no pudo leer el paquete comprimido"
                    },
                    classicBackup = classicBackupPack(pack)?.absolutePath.orEmpty(),
                    fromCompressed = true,
                )
            }
            verdict.startsWith("fallback") -> {
                // No leyó el comprimido, pero la carpeta extraída sirve
                // rom: el juego corre y se avisa en una línea. El fallo
                // queda registrado por si esa carpeta desaparece después.
                KvpkLibrary.recordFailure(pack, file, host, reason)
                MountVerdict(folderFallback = true, fromCompressed = true)
            }
            else -> {
                KvpkLibrary.recordOk(pack, file, host)
                MountVerdict(fromCompressed = true)
            }
        }
    }

    /**
     * El paquete clásico válido de este mismo juego en la carpeta de
     * paquetes, si existe: mismo title ID, clásico y con su RomFS presente
     * (la validez la decide el propio paquete, no el marcador compartido).
     * Antes :play ni lo buscaba: el texto afirmaba «no hay paquete clásico
     * de respaldo» y los únicos botones eran Reintentar/Salir, aunque el
     * clásico válido estuviera en disco.
     */
    private fun classicBackupPack(current: File): File? {
        val titleId = packTitleId ?: LibraryFileScanner.manifestTitleId(current)
            ?: return null
        val roots = listOfNotNull(paths.ports, current.parentFile)
            .distinctBy { it.absolutePath }
        val candidates = roots.flatMap { root ->
            (root.listFiles() ?: emptyArray())
                .filter { it.isDirectory && it.name.endsWith("-data") }
                .mapNotNull { LibraryFileScanner.portFromPack(it, paths.runtimes) }
        }.distinctBy { it.pack.absolutePath }
        val picked = MountLaunchGuard.pickClassicBackup(
            candidates.map {
                MountLaunchGuard.ClassicCandidate(
                    it.pack, it.titleId, it.romfsMount, it.romfsAt, it.romfsKvpk,
                )
            },
            titleId,
            current,
        ) ?: return null
        return picked.pack
    }

    /** Jugar desde el paquete clásico encontrado: se reprepara ese paquete. */
    private fun playClassicBackup() {
        val backup = mountClassicBackup.takeIf { it.isNotBlank() } ?: return
        toast(
            if (kvpkBlock) KvpkLibrary.classicFallbackText()
            else MountLaunchGuard.classicFallbackText()
        )
        packPath = backup
        mountBlockReason = ""
        mountClassicBackup = ""
        kvpkBlock = false
        preparePhase = PreparePhase.IDLE
        startPrepare()
    }

    /**
     * Preparar el paquete clásico y jugar: el pedido queda en disco, se
     * vuelve a la biblioteca y KYVREN lo encola al frente y auto-lanza al
     * terminar. Actúa de verdad, no es solo el texto del aviso.
     */
    private fun prepareClassicAndPlay() {
        val pack = packPath?.let { File(it) }
        val base = pack?.let {
            MountLaunchGuard.envValue(it, "DM_ROMFS_MOUNT")
                ?.substringBefore(':')?.takeIf { path -> path.isNotBlank() }
        }
        // Bloqueo de un comprimido: :play no conoce el dump original (el
        // env del KVPK no lo nombra). El pedido viaja marcado y sin base;
        // la biblioteca lo resuelve por title ID desde su carpeta o su
        // ruta guardada, y si no lo encuentra lo dice ahí.
        val fromCompressed = kvpkBlock
        if (!fromCompressed && (base == null || !File(base).isFile)) {
            toast("No encuentro el archivo base del juego para preparar el paquete comprimido")
            return
        }
        val written = MountLaunchGuard.writeClassicRequest(
            paths.nxHome,
            MountLaunchGuard.ClassicRequest(
                packTitleId.orEmpty(), packName,
                base?.takeIf { File(it).isFile }.orEmpty(),
                fromCompressed = fromCompressed,
            ),
        )
        if (!written) {
            toast("No pude dejar el pedido de preparar el paquete clásico")
            return
        }
        toast(if (fromCompressed) "Preparo el paquete clásico y juego" else "Preparo el paquete comprimido y juego")
        runCatching {
            startActivity(
                Intent().setClassName(packageName, "com.nx.android.MainActivity")
                    .addFlags(
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
            )
        }
        endProcess()
    }

    /**
     * Compartir el registro desde la pantalla de fallo: zip en la caché
     * compartida con logs del paquete, run-summary, stage logs y motivo.
     * Si el zip no se puede crear, el motivo va como texto y se avisa:
     * nunca silencio.
     */
    private fun shareFailureLog() {
        val pack = packPath?.let { File(it) }
        val reason = crashReason.ifBlank { prepareReason.ifBlank { mountBlockReason } }
        Thread {
            val bundle = runCatching {
                GameLog.failureBundle(
                    LogBundle.deviceText(this),
                    packName.ifBlank { "juego" },
                    GameLog.facts(packName, packTitleId.orEmpty(), "", ""),
                    "No se pudo lanzar. Motivo:\n$reason\n",
                    pack,
                    paths.work,
                    packTitleId.orEmpty(),
                    File(cacheDir, "shared-logs"),
                )
            }.getOrNull()
            runOnUiThread {
                val shared = bundle != null && runCatching {
                    startActivity(
                        SaveShare.chooser(this, bundle, "Compartir el registro")
                    )
                }.isSuccess
                if (!shared) {
                    toast("No pude crear el archivo del registro: comparto el motivo")
                    runCatching {
                        startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(
                                        Intent.EXTRA_SUBJECT,
                                        "Registro de $packName",
                                    )
                                    putExtra(Intent.EXTRA_TEXT, reason)
                                },
                                "Compartir el registro",
                            )
                        )
                    }
                }
            }
        }.start()
    }

    private fun startGame(host: String) {
        preparePhase = PreparePhase.IDLE
        try {
            System.load(host)
        } catch (t: Throwable) {
            preparePhase = PreparePhase.FAILED
            prepareReason = locale.str(R.string.game_cannot_load_host, t.message)
            showLoading()
            Gamespec.appendEvent(
                paths.nxHome,
                packTitleId.orEmpty(),
                Gamespec.LAUNCH_FAILED,
                prepareReason,
            )
            return
        }
        installGameUi()
        val pack = packPath ?: return endProcess()
        val titleId = packTitleId
        // L2: todo lo que sigue toca archivos del paquete antes de arrancar el host; si algo
        // falla, es un fallo de arranque visible, no un cierre silencioso del proceso.
        try {
        // 玩家在详情页预设的运行参数，经环境行进宿主：体感的两行（开不开、保留甩动方向）。
        // 帧率档位已搬进数据包的 settings.txt（fps_pin=，与游戏内菜单同一份存储），宿主的 settings_load
        // 自己读——这里只把旧 prefs 存储（抽屉行时代的 RateSettings）一次性搬过去并清掉旧键。
        val prefs = PrefsStore(this)
        val oldRateKey = FpsPinSettings.oldPrefsKey(titleId.orEmpty())
        FpsPinSettings.migrateFromPrefs(File(pack), prefs.str(oldRateKey))
        prefs.put(oldRateKey, null)
        // Switch One: el contador de FPS del juego (el del propio runtime: esquina
        // superior izquierda, blanco, pequeño). El ajuste de Ajustes manda al arrancar:
        // la app escribe el estilo en settings.txt antes de Native.start, y el host
        // lo lee al arrancar (settings_load) y lo dibuja en cada present.
        FpsCounterSettings.apply(File(pack), prefs.bool(PrefsStore.FPS_COUNTER, true))
        // FighterZ: handheld forzado (720p) — docked 1080p en pantalla 720p
        // costaba frame p50 49 ms y thermal SEVERE en el log de Edward.
        // Pacing fijo 30 (fps_pin=30 en settings.txt, la misma fila del menú):
        // el gobernador adaptativo oscilaba 60/40/30 entre menús y pelea y el
        // present resincronizaba casi cada frame (6219 resyncs, 177 tarde en
        // el log); clavado a 30 la cadencia es una sola, sin bajar calidad
        // (misma resolución y efectos; el pin no toca el render). Se escribe
        // en cada arranque, como docked=0: un cambio en el menú vale para
        // esa sesión y al reentrar vuelve a 30. Solo este título.
        var fighterzEnv = emptyArray<String>()
        if (titleId.equals("0100A250097F0000", ignoreCase = true)) {
            DockedSettings.forceHandheld(File(pack))
            FpsPinSettings.write(File(pack), 30)
            // Afinidad gateada: los hilos guest de banda crítica (prioridad
            // <=44, la del main) a los núcleos grandes; el resto queda al
            // scheduler. DM_PIN_GUEST_BIG default 0: ningún otro juego lo
            // prende, y con Modo Turbo apagado el host no pinea nada.
            fighterzEnv = arrayOf("DM_EMUFLOW=1", "DM_THERMAL_BUDGET=1")
            AppLog.line("[fighterz] handheld forzado (docked=0), pacing fijo 30 (fps_pin=30), hilos críticos a núcleos grandes, descriptor cache persistente, dirty-hot, pipeline cache por driver")
        }
        // Sistema Dual Fase 3: el Modo Turbo de Configuración manda al arrancar:
        // la fila DM_TURBO queda escrita en env.txt antes de Native.start y el host
        // la obedece (activado: solo donde el perfil no eligió; desactivado: las
        // tres piezas apagadas diga lo que diga el paquete).
        TurboSettings.apply(File(pack), prefs.bool(PrefsStore.TURBO_MODE, TurboMode.DEFAULT_ENABLED))
        // Ítem 4 de rendimiento: la escala de render y la súper resolución de
        // este juego. Un % explícito manda sobre el nivel con nombre del perfil
        // técnico; en auto no se toca nada y manda el perfil. Se aplica en cada
        // arranque, como el contador de arriba: si el jugador lo cambió en el
        // detalle, aquí queda escrito antes de Native.start.
        titleId?.takeIf { it.isNotBlank() }?.let { tid ->
            PacingScaleSettings.apply(File(pack), PacingChoiceStore(prefs, tid).load())
        }
        val motion = MotionSettings(prefs, titleId.orEmpty()).load(hasGyroscope(this))
        // 模组：玩家在这个游戏上选中的 RomFS 模组，经 DM_ROMFS_OVERLAY 交给宿主（启动 env 行先进、
        // 包 env.txt 的行后读且赢——jni_android.c 的顺序如此——所以包自带 overlay 的包明确不套）。
        // 只认 RomFS 文件替换：改选后重启游戏才生效，这些都写进 AppLog 留证据。
        val overlay = titleId?.takeIf { it.isNotBlank() }?.let { tid ->
            ModStore(prefs, tid, paths.mods).launchOverlay(File(pack, "env.txt"))
        }
        when {
            overlay == null || overlay.reason == "off" -> {}
            overlay.ok -> AppLog.line("[mod] overlay ${overlay.romfs?.absolutePath}")
            overlay.reason == "conflict" -> AppLog.line("[RED] [mod] the pack already sets DM_ROMFS_OVERLAY; the selected mod is not applied")
            else -> AppLog.line("[RED] [mod] the selected mod is gone; not applied")
        }
        // EmuFlow global y modos graficos de Configuracion: filas env al
        // arrancar; el interruptor en vivo del menu del juego manda en
        // la sesion. Quality (2) apaga EmuFlow en el host.
        val emuflowEnv = arrayOf(
            "DM_GFX_MODE=" + (prefs.str(PrefsStore.GFX_MODE, "0").toIntOrNull() ?: 0).coerceIn(0, 2),
        ) + if (prefs.bool(PrefsStore.EMUFLOW, false)) {
            arrayOf("DM_EMUFLOW=1", "DM_THERMAL_BUDGET=1")
        } else {
            emptyArray()
        }
        // Vulkan 1.1 rapido para todos los juegos: barreras estrechas
        // (misma frecuencia, mascaras enumeradas) y CB_DRAWS=256.
        // Interruptor global en Configuracion, prendido por defecto;
        // vuelta atras por juego si un titulo falla.
        val vk11Env = if (prefs.bool(PrefsStore.VK11_FAST, true) &&
            !prefs.bool(PrefsStore.vk11OffKey(titleId.orEmpty()), false)
        ) {
            AppLog.line("[vk11] rapido para este juego: BAR_NARROW + CB_DRAWS=256")
            arrayOf("DM_VK_BAR_NARROW=1", "DM_VK_CB_DRAWS=256")
        } else {
            AppLog.line("[vk11] rapido apagado para este juego")
            emptyArray()
        }
        // Cache de descriptor sets entre submissions para todos los
        // juegos: el cuello medido (~19 ms/frame de CPU en FighterZ).
        // Interruptor global en Configuracion, prendido por defecto;
        // vuelta atras por juego si un titulo falla. El host solo
        // reusa sets identicos por contenido, con fallback al camino
        // por submission; contadores hit/new/poisoned en el registro.
        val xsetEnv = if (prefs.bool(PrefsStore.XSETCACHE, true) &&
            !prefs.bool(PrefsStore.xsetcacheOffKey(titleId.orEmpty()), false)
        ) {
            AppLog.line("[xsetcache] descriptor cache entre submissions para este juego")
            arrayOf("DM_VK_XSETCACHE=1")
        } else {
            AppLog.line("[xsetcache] descriptor cache apagado para este juego")
            emptyArray()
        }
        // Rendimiento para todos los juegos: pipelines asincronos ya
        // son default del host (DM_ASYNC_PIPELINES=1); esto suma
        // shader cache PLUS por driver y compartido entre juegos
        // (precarga: un juego calienta al otro), dirty-hot cuidando
        // el fix del lobby (solo tras re-subidas probadas),
        // presupuesto de compilacion sincrona cero tirones,
        // afinidad de hilos criticos a nucleos grandes y
        // presupuesto termico menos calor. Interruptor global en
        // Configuracion, prendido por defecto; vuelta atras por
        // juego si un titulo falla. Sin bajar calidad.
        val perfEnv = if (prefs.bool(PrefsStore.PERF_ALL, true) &&
            !prefs.bool(PrefsStore.perfAllOffKey(titleId.orEmpty()), false)
        ) {
            AppLog.line("[perf] rendimiento para este juego: shader cache PLUS, dirty-hot, presupuesto pipelines, afinidad, termico")
            arrayOf("DM_PIN_GUEST_BIG=1", "DM_VK_DIRTY_HOT=1", "DM_VK_PCACHE_PER_DRIVER=1", "DM_VK_PCACHE_PLUS=1", "DM_VK_PCACHE_SHARED_DIR=" + File(filesDir, "shader-cache-shared").path, "DM_VK_SYNC_PIPE_MS=8", "DM_VK_SYNC_PIPE_SPAN_MS=1000", "DM_THERMAL_BUDGET=1")
        } else {
            AppLog.line("[perf] rendimiento apagado para este juego")
            emptyArray()
        }
        // Sin filas duplicadas: EmuFlow/rendimiento/FighterZ pueden pedir la
        // misma (DM_EMUFLOW, DM_THERMAL_BUDGET); gana la última, como en la
        // lectura secuencial del host, y el registro no repite claves.
        val env = (motion.envLines() + emuflowEnv + vk11Env + xsetEnv + perfEnv + fighterzEnv +
            (overlay?.romfs?.let { arrayOf("DM_ROMFS_OVERLAY=${it.absolutePath}") } ?: emptyArray()))
            .associateBy { it.substringBefore('=') }.values.toTypedArray()
            // A6: el controlador por defecto se escribe ANTES de arrancar el host (el host lee
            // env.txt al arrancar: escrito después, no vale para este arranque).
            applyDefaultDriver(File(pack))
            // Respaldo de driver: queda el intento (qué driver entra y de
            // dónde salió) antes de arrancar el host. Si el juego presenta
            // imagen y sigue vivo, la vigilancia lo borra (driver probado);
            // si cierra al arrancar, el respaldo deja este juego con el
            // driver del sistema en vez de repetir el crash en bucle.
            runCatching { writeDriverAttempt(File(pack)) }
                .onFailure { AppLog.line("[RED] [driver-fallback] no pude guardar el intento: ${it.message}") }
            if (!Native.start(pack, filesDir.path, titleId, resources.displayMetrics.densityDpi, env, this)) {
                // L1: Native.start dijo que no, y eso NO es «salir por las buenas»: antes se
                // mataba el proceso en silencio (endProcess) y ni el diálogo de fallo ni la
                // recuperación se enteraban, porque ese SIGKILL no es un cierre anormal.
                // Ahora es un fallo de arranque visible, con su evento LAUNCH_FAILED para el análisis.
                // (La salida que pide el importador de partidas sigue existiendo: es el host quien
                // la pide desde dentro, no este camino.)
                preparePhase = PreparePhase.FAILED
                prepareReason = locale.str(R.string.runtime_update_failed)
                // Arranque fallido con un driver sin probar: mismo respaldo
                // que un crash, el próximo arranque entra con el del sistema.
                runCatching { applyDriverFallback(File(pack), 0) }.getOrNull()?.let {
                    prepareReason = "$prepareReason\n\n$it"
                }
                AppLog.line("[RED] Native.start returned false for ${packTitleId.orEmpty()}")
                Gamespec.appendEvent(
                    paths.nxHome,
                    packTitleId.orEmpty(),
                    Gamespec.LAUNCH_FAILED,
                    "Native.start returned false",
                )
                showLoading()
                return
            }
        } catch (t: Throwable) {
            // L2: preparar el arranque toca archivos del paquete (settings.txt, env.txt, el
            // mod elegido): si algo no se puede leer o escribir, el juego no debe morir sin
            // decir nada en el hilo principal. Es un fallo de arranque visible.
            preparePhase = PreparePhase.FAILED
            prepareReason = t.message.orEmpty().ifBlank { t.javaClass.simpleName }
            // Si el intento ya estaba escrito, el que falló fue el arranque
            // del host con ese driver: mismo respaldo que un crash. Sin
            // intento (falló la preparación previa) no se toca el driver.
            runCatching { applyDriverFallback(File(pack), 0) }.getOrNull()?.let {
                prepareReason = "$prepareReason\n\n$it"
            }
            AppLog.line("[RED] launch preparation failed for ${packTitleId.orEmpty()}: ${t.message}")
            Gamespec.appendEvent(
                paths.nxHome,
                packTitleId.orEmpty(),
                Gamespec.LAUNCH_FAILED,
                prepareReason,
            )
            showLoading()
            return
        }
        hostRunning = true
        setupExternalDisplay()
        watchForCrash(File(pack))
    }

    /**
     * Vigilancia de crash: lee lo que el host agrega a log.txt y, si
     * aparece su línea CRASH, muestra el motivo sobre la superficie con
     * «Compartir registro» y «Salir del juego». Sin esto, un crash antes
     * del primer frame (Ori base: 0 frames) dejaba pantalla negra en
     * silencio hasta que el proceso terminaba de volcar y salir; el
     * diálogo de la biblioteca recién llega al volver a ella. Solo se lee
     * lo agregado desde el arranque (el host rota el log al empezar, así
     * que el crash de la corrida anterior queda en log.prev.txt y no
     * dispara este aviso), en pedazos acotados y con solape para una
     * línea partida entre dos lecturas.
     */
    private fun watchForCrash(pack: File) {
        crashReason = ""
        val log = File(pack, GameLog.FILE)
        lifecycleScope.launch(Dispatchers.IO) {
            // El host rota log.txt sincrónicamente al arrancar
            // (front_android.c dm_front_boot, antes del hilo del juego),
            // así que este log.txt ya es el de esta corrida: se lee desde
            // el principio, sin saltar un crash rápido.
            var offset = -1L   // -1: primera lectura, desde la cola
            var tail = ""
            // Respaldo de driver: el intento se retira cuando el juego ya
            // presenta imagen y sigue vivo 30 s (driver probado en este
            // juego); un crash antes de eso deja el juego con el driver
            // del sistema (applyDriverFallback).
            val watchStartedAt = System.currentTimeMillis()
            var sawPresent = false
            var attemptCleared = false
            while (hostRunning && crashReason.isBlank()) {
                kotlinx.coroutines.delay(500)
                val len = runCatching { log.length() }.getOrDefault(0L)
                if (offset < 0L) offset = maxOf(0L, len - 256L * 1024)
                if (len < offset) { offset = 0L; tail = "" }   // rotó/truncó
                if (len == offset) continue
                val (chunk, readBytes) = runCatching {
                    java.io.RandomAccessFile(log, "r").use { raf ->
                        raf.seek(offset)
                        val n = minOf(len - offset, 256L * 1024).toInt()
                        val buf = ByteArray(n)
                        val read = raf.read(buf)
                        if (read <= 0) "" to 0
                        else String(buf, 0, read, Charsets.UTF_8) to read
                    }
                }.getOrDefault("" to 0)
                offset += readBytes
                val text = tail + chunk
                tail = text.takeLast(160)
                if (!sawPresent && text.contains("present path")) sawPresent = true
                if (!attemptCleared && sawPresent &&
                    System.currentTimeMillis() - watchStartedAt >= 30_000L
                ) {
                    attemptCleared = true
                    runCatching {
                        if (DriverFallbackStore.readAttempt(pack) != null) {
                            DriverFallbackStore.clearAttempt(pack)
                            AppLog.line("[driver-fallback] el driver presentó imagen y sigue vivo: probado en este juego, respaldo retirado")
                        }
                    }
                }
                val crash = CrashWatch.find(text) ?: continue
                val warning = runCatching {
                    val ported = LibraryFileScanner.portFromPack(pack)
                    KnownLaunchWarning.forGame(
                        ported?.titleId ?: packTitleId, ported?.display)
                }.getOrNull()
                // Crash con el intento todavía presente: el driver no
                // llegó a probarse, así que el juego queda ya con el del
                // sistema y el motivo se suma a esta pantalla. Si el
                // intento ya se había retirado (driver probado jugando),
                // la elección del jugador no se toca.
                val fallbackReason = runCatching {
                    applyDriverFallback(pack, crash.signal)
                }.getOrNull()
                val reason = CrashWatch.reason(crash, warning) +
                    (fallbackReason?.let { "\n\n$it" } ?: "")
                AppLog.line("[crash] ${crash.line}")
                withContext(Dispatchers.Main) {
                    prepareReason = reason
                    crashReason = reason
                }
            }
        }
    }

    /** 游戏的视图树：SurfaceView + 助手层（准备完成才建——见类注释） */
    private fun installGameUi() {
        val frame = FrameLayout(this)
        val surface = SurfaceView(this)
        surface.holder.addCallback(this)
        frame.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // the assistant's layer: a ComposeView over the game's surface (the badge and the drawer; the game
        // keeps running under it — the assistant watches a running game, so nothing here holds the clock)
        val compose = ComposeView(this)
        compose.setViewTreeLifecycleOwner(this)
        compose.setViewTreeViewModelStoreOwner(this)
        compose.setViewTreeSavedStateRegistryOwner(this)
        compose.setContent { NxTheme { ProvideAppLocale(locale) { GameOverlayRoot() } } }
        frame.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        immersive()
        gameUiReady = true
    }

    /** 助手的层：左缘的徽标、右缘滑出的抽屉，与宿主菜单叫出来的声音输出对话框 */
    @Composable
    private fun GameOverlayRoot() {
        Box(Modifier.fillMaxSize()) {
            // Crash del host: motivo visible y salidas que actúan, nunca
            // pantalla negra en silencio (watchForCrash).
            if (crashReason.isNotBlank()) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (packName.isNotBlank()) {
                            Text(packName, color = Color.White,
                                 style = MaterialTheme.typography.titleLarge,
                                 maxLines = 1)
                            Spacer(Modifier.height(18.dp))
                        }
                        Text(crashReason, color = Color.White,
                             style = MaterialTheme.typography.bodyMedium,
                             textAlign = TextAlign.Center)
                        Spacer(Modifier.height(22.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { shareFailureLog() }) {
                                Text("Compartir registro")
                            }
                            Button(onClick = { endProcess() }) {
                                Text("Salir del juego")
                            }
                        }
                    }
                }
            }
            // 外接屏接着时的手机画面：宿主的所有帧都去了外接屏，SurfaceView 留着的是冻结的旧帧——
            // 盖住它给出说明（不拦触摸：外接激活时本机的触摸就是手柄，走 Activity 的输入路径）
            if (externalActive) {
                Box(
                    Modifier.fillMaxSize().background(Color(15, 18, 22)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.game_external_active_hint),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            // 助手的徽标：左边缘垂直居中的一条小把手，点它就滑出助手抽屉（抽屉仍从右缘滑出）。
            // 玩家可以在设置里收走它（那条把手是画面上的东西，游戏画面该是游戏的）。
            if (agentBadge && !agentDrawerOpen) {
                AgentEdgeBadge(
                    onClick = { openAgentDrawer() },
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            // 助手的侧抽屉：从右边滑出来的那张（与首页同一套），开着的时候游戏照常跑着
            // 第一次打开之前不组合它：徽标点开之后它才进组合，然后就一直留着
            LaunchedEffect(agentDrawerOpen) { if (agentDrawerOpen) agentEverOpened = true }
            if (agentEverOpened) {
                AgentDrawerHost(
                    open = agentDrawerOpen,
                    conversation = agentConversation,
                    chips = listOf(
                        R.string.agent_chip_game_crash,
                        R.string.agent_chip_game_fps,
                        R.string.agent_chip_game_build,
                    ),
                    haze = null,   // 游戏画面是 SurfaceView，磨砂糊不到它：走玻璃的兜底底色
                    onCollapse = { closeAgentDrawer() },
                    onExpand = {},
                    onOpenSettings = {},
                )
            }
            // 宿主菜单的「声音输出」叫出来的对话框：列系统给的设备，选了经 JNI 送回宿主（立刻切换）
            if (audioMenuOpen) {
                val devices = remember { audioOutputDevices(this@GameActivity) }
                val current = remember { runCatching { Native.audioGet() }.getOrDefault(0) }
                AlertDialog(
                    onDismissRequest = { audioMenuOpen = false },
                    confirmButton = {},
                    dismissButton = {},
                    title = { Text(stringResource(R.string.drawer_audio_output), style = MaterialTheme.typography.titleMedium) },
                    text = {
                        Column {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.drawer_audio_follow)) },
                                modifier = Modifier.fillMaxWidth(),
                                trailingContent = { if (current == 0) Text("✓", color = NxPalette.Cream) },
                            )
                            devices.forEach { d ->
                                ListItem(
                                    headlineContent = { Text(d.productName ?: locale.str(audioKindName(d))) },
                                    modifier = Modifier.fillMaxWidth(),
                                    trailingContent = { if (current == d.id) Text("✓", color = NxPalette.Cream) },
                                )
                            }
                        }
                    },
                )
            }
        }
    }

    /** 设备种类的词（上游 AudioChoices 的分法）：扬声器 / 有线 / 蓝牙；外接的给系统给的名字 */
    private fun audioKindName(d: com.nx.android.game.overlay.AudioOutput): Int = when (d.kind) {
        com.nx.android.game.overlay.AudioOutputKind.SPEAKER -> R.string.drawer_audio_speaker
        com.nx.android.game.overlay.AudioOutputKind.WIRED -> R.string.drawer_audio_wired
        com.nx.android.game.overlay.AudioOutputKind.BLUETOOTH -> R.string.drawer_audio_bluetooth
        com.nx.android.game.overlay.AudioOutputKind.EXTERNAL -> R.string.drawer_audio_output
    }

    /** 宿主菜单的「声音输出」：宿主经 JNI 找到游戏页的这个方法（上游前端的约定），App 弹自己的选设备对话框 */
    fun openAudioMenu() {
        runOnUiThread { audioMenuOpen = true }
    }

    /**
     * Respaldo de driver (DriverFallback): deja el intento de este arranque
     * — qué driver entra, su etiqueta y de dónde salió la elección — antes
     * de arrancar el host. Con el driver del sistema no hay intento que
     * guardar (no hay a dónde volver) y se limpia cualquier resto.
     */
    private fun writeDriverAttempt(pack: File) {
        val row = PackEnvStore.current(pack).second
        if (row.isNullOrBlank()) {
            DriverFallbackStore.clearAttempt(pack)
            return
        }
        val source = when {
            PackEnvStore.driverGlobalApplied(pack) -> DriverFallback.Source.GLOBAL
            PackEnvStore.driverAutoApplied(pack) -> DriverFallback.Source.AUTO
            else -> DriverFallback.Source.MANUAL
        }
        val label = runCatching { Drivers.list(this) }.getOrDefault(emptyList())
            .firstOrNull { it.library.absolutePath == row }?.label
            ?: File(row).parentFile?.name ?: row
        DriverFallbackStore.writeAttempt(
            pack, DriverFallback.Attempt(row, label, source),
        )
        AppLog.line("[driver-fallback] intento con $label ($source): si cierra al arrancar, este juego queda con el del sistema")
    }

    /**
     * Aplica el respaldo tras un crash o un arranque fallido con el intento
     * todavía presente: registra el driver como fallado en este juego (el
     * automático no lo reelige solo), deja la fila en el driver del sistema
     * y devuelve el motivo en español. Sin intento (driver ya probado
     * jugando, o el del sistema) no toca nada y devuelve null. Si el
     * jugador ya cambió la fila a mano después del crash, su elección nueva
     * se respeta: solo se registra el fallo del driver anterior.
     */
    private fun applyDriverFallback(pack: File, signal: Int): String? {
        val attempt = DriverFallbackStore.readAttempt(pack) ?: return null
        if (!DriverFallback.shouldFallback(attempt, signal)) {
            DriverFallbackStore.clearAttempt(pack)
            return null
        }
        val record = DriverFallbackStore.recordFailure(pack, attempt, signal)
        if (PackEnvStore.current(pack).second == attempt.driverPath) {
            PackEnvStore.set(pack, PackEnvStore.current(pack).first, "")
        }
        DriverFallbackStore.clearAttempt(pack)
        AppLog.line("[driver-fallback] ${record.reason}")
        return record.reason
    }

    /**
     * La recuperación al abrir el juego: si quedó un intento de la corrida
     * anterior junto a su línea CRASH en log.txt (el proceso murió antes de
     * que la vigilancia pudiera reaccionar), el respaldo se aplica ahora,
     * antes de elegir driver, y este arranque ya entra seguro. Un intento
     * sin CRASH (salida normal, la app cerrada por el sistema) no culpa a
     * nadie: se borra y todo sigue como estaba. El host todavía no rotó el
     * log (rota al arrancar), así que log.txt es el de la corrida anterior.
     */
    private suspend fun recoverDriverFallback(pack: File) {
        val attempt = DriverFallbackStore.readAttempt(pack) ?: return
        val log = File(pack, GameLog.FILE)
        val tail = runCatching {
            if (!log.isFile) "" else java.io.RandomAccessFile(log, "r").use { raf ->
                val from = maxOf(0L, raf.length() - 512L * 1024)
                raf.seek(from)
                val buf = ByteArray((raf.length() - from).toInt())
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
        }.getOrDefault("")
        val crash = CrashWatch.find(tail)
        if (crash == null) {
            DriverFallbackStore.clearAttempt(pack)
            AppLog.line("[driver-fallback] intento anterior sin crash (${attempt.label}): se retira sin culpar al driver")
            return
        }
        val reason = applyDriverFallback(pack, crash.signal) ?: return
        withContext(Dispatchers.Main) {
            prepareStep = "El driver ${attempt.label} cerró este juego al arrancar; " +
                "entro con el driver del sistema."
        }
        AppLog.line("[driver-fallback] recuperado al abrir: $reason")
    }

    /**
     * Auto-driver (Sistema Dual Fase 1): con pedido de regla en el pack
     * (NX2A_DRIVER_AUTO=turnip, porter/driver_rules.tsv) o sin él, si el
     * teléfono es Adreno KYVREN selecciona solo el Turnip de su generación,
     * descargándolo con el flujo del catálogo si falta, con un aviso de una
     * línea en la página de carga. La elección manual del jugador gana
     * siempre (domain/drivers/AutoDriver.kt decide; aquí solo se aplica).
     * Un fallo de descarga no bloquea el arranque: se dice y el juego entra
     * con el driver que ya tenía.
     */
    private suspend fun applyAutoDriver(pack: File) {
        // Primero el respaldo: si la corrida anterior cerró al arrancar con
        // un driver sin probar y el proceso murió antes de reaccionar, este
        // arranque ya entra con el del sistema (recoverDriverFallback).
        try {
            recoverDriverFallback(pack)
        } catch (t: Throwable) {
            AppLog.line("[RED] [driver-fallback] recuperación falló: ${t.message}")
        }
        runCatching {
            // Sin marcador también se decide: el default es el Turnip de
            // la generación (AutoDriver), no el Gen8 incluido. Antes este
            // retorno dejaba autoDriverGeneration en 0 y applyDefaultDriver
            // escribía el Gen8 en cualquier teléfono (Ori en la 642L).
            val marker = PackEnvStore.driverAuto(pack)
            val generation = GpuFamily.adrenoGeneration(
                runCatching { GlRendererProbe.probe()?.renderer }.getOrNull(),
            )
            autoDriverGeneration = generation
            val installed = runCatching { Drivers.list(this) }.getOrDefault(emptyList())
            val shipped = installed.firstOrNull { it.shipped }
            // Driver universal de Configuración: la elección por juego
            // gana siempre, el universal gana sobre el automático, y sin
            // universal todo queda como hoy. La fila que la app escribió
            // al aplicarlo lleva marcador, así que cambiarlo o quitarlo
            // en Configuración se refleja al próximo arranque sin
            // confundirse con una elección de este juego.
            val manualRow = PackEnvStore.current(pack).second
            val globalApplied = PackEnvStore.driverGlobalApplied(pack)
            val autoApplied = PackEnvStore.driverAutoApplied(pack)
            val failedPaths = DriverFallbackStore.readRecord(pack).failedPaths
            val globalRow = PrefsStore(this).globalDriver()
            // El universal que ya cerró este juego al arrancar no se vuelve
            // a aplicar aquí solo: manda el automático seguro (que también
            // evita los fallados) o el del sistema que dejó el respaldo.
            val globalFailed = !globalRow.isNullOrBlank() && globalRow in failedPaths
            if (globalFailed) {
                AppLog.line("[driver-fallback] el driver universal ya cerró este juego al arrancar: no lo reaplico aquí")
            }
            if (!globalFailed && AutoDriver.globalApplies(
                    manualRow, shipped?.library?.absolutePath, generation,
                    globalRow, globalApplied, autoApplied,
                )
            ) {
                PackEnvStore.setGlobalDriver(pack, globalRow!!)
                val label = if (globalRow.isEmpty()) "el del sistema"
                    else installed.firstOrNull { it.library.absolutePath == globalRow }?.label
                        ?: File(globalRow).parentFile?.name ?: "universal"
                withContext(Dispatchers.Main) {
                    prepareStep = "Driver universal: uso $label para este juego."
                }
                AppLog.line("[driver-global] uso $label para este juego (DM_VK_DRIVER=$globalRow)")
                return@runCatching
            }
            // La fila que la app escribió (universal o automático) con un
            // driver que ya cerró este juego no puede quedar en env.txt si
            // la decisión de abajo no la reemplaza (sin GPU leída, sin
            // release, descarga fallida): el juego reentraría con el
            // driver fallado en bucle. Se retira y manda el del sistema
            // o el automático seguro que decida abajo.
            val appliedRow = PackEnvStore.current(pack).second
            if ((globalApplied || autoApplied) && !appliedRow.isNullOrBlank() &&
                appliedRow in failedPaths
            ) {
                PackEnvStore.set(pack, PackEnvStore.current(pack).first, null)
                AppLog.line("[driver-fallback] retiro la fila del driver fallado de este juego")
            }
            if (globalRow == null && globalApplied) {
                // El universal se quitó: su fila se retira y manda el
                // automático de siempre.
                PackEnvStore.set(pack, PackEnvStore.current(pack).first, null)
                AppLog.line("[driver-global] sin driver universal: retiro su fila de este juego")
            }
            val decision = AutoDriver.decide(
                marker = marker,
                manualRow = if (globalApplied) null else PackEnvStore.current(pack).second,
                shippedPath = shipped?.library?.absolutePath,
                installed = installed.map {
                    AutoDriver.Installed(it.name, it.label, it.library.absolutePath, it.shipped)
                },
                adrenoGeneration = generation,
                catalog = DriverCatalog.RELEASES,
                autoApplied = autoApplied,
                failedPaths = failedPaths,
            )
            when (decision) {
                is AutoDriver.Decision.UseInstalled -> {
                    PackEnvStore.setAutoDriver(pack, decision.driver.libraryPath)
                    withContext(Dispatchers.Main) { prepareStep = decision.notice }
                    AppLog.line("[auto-driver] ${decision.notice}")
                }
                is AutoDriver.Decision.Download -> {
                    withContext(Dispatchers.Main) { prepareStep = decision.notice }
                    AppLog.line("[auto-driver] ${decision.notice}")
                    val downloaded = DriverCatalog.download(this, decision.release) { }
                    downloaded.onSuccess { driver ->
                        PackEnvStore.setAutoDriver(pack, driver.library.absolutePath)
                        AppLog.line("[auto-driver] ${driver.label} instalado y seleccionado")
                    }
                    downloaded.exceptionOrNull()?.let {
                        AppLog.line("[RED] [auto-driver] no se pudo descargar ${decision.release.title}: ${it.message}; el juego entra con el driver que ya tenía")
                        withContext(Dispatchers.Main) {
                            prepareStep = "No se pudo descargar el driver automático; entro con el driver del sistema."
                        }
                    }
                }
                else -> AppLog.line("[auto-driver] sin selección automática: $decision")
            }
        }.onFailure { AppLog.line("[RED] [auto-driver] ${it.message}") }
    }

    /** The default driver: the app's built-in one (the driver it ships), written into the pack when the player
     * never picked a driver for this game. The row is written once — a driver the player picked (the device's own
     * one included) stays what it is. The shipped Gen8 Turnip is written only on a read Gen8 Adreno
     * (AutoDriver.shippedDefaultAllowed), rule or no rule: the auto-driver already selected the
     * generation's own Turnip, and a wrong-generation driver is worse than the system one. */
    private fun applyDefaultDriver(pack: File) {
        if (!AutoDriver.shippedDefaultAllowed(
                runCatching { PackEnvStore.driverAuto(pack) }.getOrNull(), autoDriverGeneration,
            )
        ) return
        // L2/A6: listar los controladores y escribir env.txt pueden fallar (E/S, tarjeta
        // fuera): un controlador por defecto que no se puede escribir no es motivo para
        // matar el arranque; el host arranca con lo que el paquete ya trae.
        val builtIn = runCatching { Drivers.list(this) }.getOrNull()?.firstOrNull { it.shipped } ?: return
        // El incluido tampoco se reescribe si ya cerró este juego al
        // arrancar (respaldo): queda el driver del sistema.
        if (builtIn.library.absolutePath in
            runCatching { DriverFallbackStore.readRecord(pack).failedPaths }.getOrDefault(emptySet())
        ) return
        runCatching { PackEnvStore.ensureDriverDefault(pack, builtIn.library.absolutePath) }
            .onFailure { AppLog.line("[RED] default driver could not be written: ${it.message}") }
    }

    /** The phone's language changed (configChanges holds it): the app's words are read again */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        locale.configurationChanged()
    }

    override fun onPause() {
        super.onPause()
        if (gameUiReady) Native.lifecycle(0)
        // Fase 10: la pausa queda en la sesión de audio del paquete. Cuando
        // la actividad ya se está cerrando (`endProcess`: el jugador salió
        // por las buenas), no hay pausa que anotar: el cierre ya quedó.
        if (!isFinishing) recordAudioSessionEvent(AudioSessionEventKind.PAUSED)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
        if (gameUiReady) Native.lifecycle(if (hasFocus) 2 else 3)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!gameFiles.result(requestCode, resultCode, data)) super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        audioSessionReceiver?.let { runCatching { unregisterReceiver(it) } }
        audioSessionReceiver = null
        // A2: la instancia destruida no sigue siendo «la actual»: si la preparación termina
        // después de una rotación, no debe arrancar el juego sobre una actividad muerta.
        if (currentInstance.get() === this) currentInstance = WeakReference(null)
        gameFiles.close()
        external?.stop()   // 外接屏：把它收起来，宿主那边也放回手机
        // 这一局没了：助手看到的页面状态回到主界面那一页
        pageState.setGame(null)
        super.onDestroy()
    }

    // ---- the surface: the window passes over owned, and dropping it destroys the swapchain before it returns ----
    // A4: la superficie solo habla con el host cuando el host está en marcha. Antes, un
    // surfaceCreated tras installGameUi (o un surfaceDestroyed al salir) llamaba al host
    // sin arrancar, y un UnsatisfiedLinkError en el hilo principal mataba el proceso.
    override fun surfaceCreated(h: SurfaceHolder) { if (hostRunning) runCatching { Native.setSurface(h.surface) } }
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { if (hostRunning) runCatching { Native.setSurface(h.surface) } }
    override fun surfaceDestroyed(h: SurfaceHolder) { if (hostRunning) runCatching { Native.setSurface(null) } }

    // ---- input: touches and keys go to the core as raw data (the core does its own hit-testing:
    //      the gamepad's controls, the host menu, and the game's touchscreen are all its to sort) ----
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!gameUiReady) return true   // Loading 期：还没有宿主，触摸就地吃掉
        val ids = mutableListOf<Int>(); val xs = mutableListOf<Float>(); val ys = mutableListOf<Float>()
        for (i in 0 until e.pointerCount) { ids += e.getPointerId(i); xs += e.getX(i); ys += e.getY(i) }
        Native.motion(e.source, e.deviceId, e.action, ids.toIntArray(), xs.toFloatArray(), ys.toFloatArray(), FloatArray(0))
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!gameUiReady) return super.onGenericMotionEvent(e)   // Loading 期：宿主还没载入，别碰它
        if (!isGamepad(e.deviceId)) return super.onGenericMotionEvent(e)
        Native.motion(e.source, e.deviceId, e.action, IntArray(0), FloatArray(0), FloatArray(0), com.nx.android.input.PadAxes.read(e))
        return true
    }

    /**
     * everything is forwarded to the core as raw data (it sorts the gamepad, its menu and the game's touch)
     * — except the volume keys, which belong to Android. Back is the host menu's key (upstream: Back opens
     * and closes the menu); the assistant's drawer takes Back and the typing keys while it is open.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!gameUiReady) {   // Loading 期：Back 接管（不可返回），其余按键也没有去处（宿主还没载入）
            return forwardsKeyToGame(e.keyCode)
        }
        if (!forwardsKeyToGame(e.keyCode)) return false   // 音量键：系统的事，游戏与宿主都不沾
        // 助手抽屉开着的时候，键是输入框的事：中文输入法的删除键走的是按键事件这条路，
        // 被这里转走就删不掉了（英文输入法走 deleteSurroundingText，所以它没事）。
        // 键也不进游戏——玩家在打字，不是在玩。
        if (agentDrawerOpen) {
            if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_DOWN) {
                closeAgentDrawer()
            }
            return super.dispatchKeyEvent(e)   // 交给焦点所在的输入框
        }
        if (e.action == KeyEvent.ACTION_DOWN || e.action == KeyEvent.ACTION_UP) {
            Native.key(e.deviceId, e.source, e.keyCode, e.action, e.metaState, e.repeatCount)
        }
        return true
    }

    // ---- lifecycle: the same dance as the NativeActivity's callbacks ----
    override fun onResume() {
        super.onResume()
        // 助手看得见的页面状态：游戏页在前台时它说了算（这一局是哪一局、跑的是什么参数）
        pageState.setGame(gamePageState())
        if (!gameUiReady) return   // Loading 期：宿主还没就位
        Native.lifecycle(1)
        pushGameMode()
        // Fase 10: la reanudación queda en la sesión de audio del paquete.
        recordAudioSessionEvent(AudioSessionEventKind.RESUMED)
    }

    /**
     * Fase 10: un evento de la sesión de audio en el archivo del paquete
     * (`audio-session.jsonl`). Solo cuando el juego está corriendo: una
     * pausa durante la carga no es una pausa del juego. Nunca toca las
     * preferencias (este proceso es `:play`) y nunca lanza.
     */
    private fun recordAudioSessionEvent(kind: AudioSessionEventKind) {
        if (!gameUiReady) return
        val pack = packPath ?: return
        AudioSessionFile.append(File(pack), kind)
    }

    /**
     * Android 的游戏模式：系统给的档位（性能 / 标准）推给宿主，宿主据此换节奏策略
     * （性能档里游戏自己的周期说话）。每次 resume 都问一遍 —— 玩家在游戏页时可以在系统里改模式
     * （上游的 #294：游戏在后台时模式可能变）。
     */
    private fun pushGameMode() {
        val mode = GameMode.forward(systemGameMode(), packGraphics())
        runCatching { Native.perfGameMode(mode) }
    }

    /** 系统现在给的档位（2 = 性能，1 = 标准，-1 = 不支持；没有那个服务就是 0） */
    private fun systemGameMode(): Int {
        if (Build.VERSION.SDK_INT < 31) return 0   // GameManager is Android 12 and later
        val gm = getSystemService(GameManager::class.java) ?: return 0
        return runCatching { gm.gameMode }.getOrDefault(0)
    }

    /** 这个游戏的图形接口（包的清单里的 graphics）：宿主自己画的那些才归宿主的节奏策略管 */
    private fun packGraphics(): String {
        val pack = packPath ?: return ""
        return runCatching {
            LibraryFileScanner.portFromPack(File(pack))?.graphics ?: ""
        }.getOrDefault("")
    }

    /** 助手的抽屉打开：游戏照常跑着——助手要看着它抓帧、翻日志，停了就什么都看不到 */
    private fun openAgentDrawer() {
        agentDrawerOpen = true
    }

    /** 助手抽屉收起：游戏本来就在跑，这里只是把抽屉收走 */
    private fun closeAgentDrawer() {
        agentDrawerOpen = false
    }

    /**
     * 这一页没了，进程也走：宿主在一个进程里只能跑一次（见类注释）。
     * 游戏没起来也一样要把进程带走——只结束页面不结束进程，会留下一个「有进程没游戏」的幽灵，
     * 库页会以为游戏还在跑（点「运行」就会去回到一个已经不在的页面）。
     */
    private fun endProcess() {
        // Fase 10: el cierre por las buenas (el jugador salió desde el menú
        // del host, o desde la carga): la sesión queda cerrada, así que al
        // volver no se ofrece reanudar lo que se cerró a propósito.
        recordAudioSessionEvent(AudioSessionEventKind.ENDED)
        finish()
        // M16: la muerte queda registrada para poder cancelarla si un arranque nuevo
        // reutiliza este mismo proceso antes de los 300 ms.
        val kill = Runnable { Process.killProcess(Process.myPid()) }
        pendingKill = kill
        killHandler.postDelayed(kill, 300)
    }

    /**
     * 宿主菜单的「退出游戏」（libdmhost 从 :play 的输入线程经 JNI 调来）：主动结束这一局，
     * 与本页自己的按钮同一条路——finish，随后进程带走（一个进程一个游戏）。
     */
    fun exitGame() = endProcess()
}
