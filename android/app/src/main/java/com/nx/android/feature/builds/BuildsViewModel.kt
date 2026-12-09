package com.nx.android.feature.builds

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.snapshotFlow
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.appstate.EnvCheckState
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.ProfilesPack
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import com.nx.android.domain.porting.PortPhase
import com.nx.android.domain.BuildOptions
import com.nx.android.domain.BootLedgerRepository
import com.nx.android.domain.ConfigSelector
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.GameConfig
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameInfo
import com.nx.android.domain.GameInspector
import com.nx.android.domain.MemorySnapshot
import com.nx.android.domain.RecentGameFiles
import com.nx.android.domain.VULKAN_DRIVER_SYSTEM
import com.nx.android.domain.drivers.Driver
import com.nx.android.domain.library.GameTechnicalProfileRepository
import com.nx.android.data.DeviceCapabilitiesStore
import com.nx.android.data.MemoryReader
import com.nx.android.data.PrefsStore
import com.nx.android.data.drivers.Drivers
import com.nx.android.data.porting.BuildSessionRepository
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray

data class BuildsUiState(
    val target: String? = null,
    val phase: PortPhase = PortPhase.IDLE,
    val progress: Float = 0f,
    val gameFile: String = "",
    val startedAt: Long = 0L,
    val stageOf: Int = 0,
    val stages: Int = 0,
    val stageName: String = "",
    val stageStep: String = "",
    val log: List<String> = emptyList(),
    val history: List<PortState.Record> = emptyList(),
    val running: Boolean = false,
)

/** What the page has to say out loud by itself. */
enum class BuildsNotice {
    /** The game has no profile for Android: the experimental port is ticked and the player is told why. */
    EXPERIMENTAL_AUTO,
    /** The hardware auto-profile was applied to this game (first port): the player is told what changed. */
    AUTO_PROFILE_APPLIED,
}

@HiltViewModel
class BuildsViewModel @Inject constructor(
    val library: LibraryState,
    val port: PortState,
    private val sessions: BuildSessionRepository,
    inspector: GameInspector,
    private val prefs: PrefsStore,
    private val profileRepository: GameTechnicalProfileRepository,
    private val bootLedgerRepository: BootLedgerRepository,
    private val envCheck: EnvCheckState,
    @ApplicationContext private val app: Context,
    paths: AppPaths,
) : ViewModel() {
    /** The game profiles the player imported (the app does not carry them) */
    val profilesCount: Int get() = envCheck.profilesCount

    /** The imported profiles that are ported to Android (the rest are upstream's iOS ones) */
    val profilesPorted: Int get() = envCheck.profilesPorted

    /** The game profiles package of this build against the player's own layer */
    private val pack = ProfilesPack.of(app, File(paths.nxHome, "profiles"))

    /**
     * 这一版的档案包里有这个游戏，玩家那一份里没有：玩家的档案包比游戏旧，移植器找不到它的档案。
     * 只是一句提示（识别卡片下面），不拦着构建。
     */
    var packStale by mutableStateOf(false)
        private set

    /** Reads the imported profiles again: a package may have been imported since the page was last on screen */
    fun refreshProfiles() = envCheck.refreshProfiles()
    var selectedBuildId by mutableStateOf("")
        private set
    var preparedConfig by mutableStateOf<GameConfig?>(null)
        private set
    var preparedConfigWasMissing by mutableStateOf(false)
        private set
    var preparing by mutableStateOf(false)
        private set

    /** Los controladores Vulkan instalados (Turnip): la lista del auto-perfil y de la fila de controlador. */
    val installedDrivers: List<Driver> =
        runCatching { Drivers.list(app) }.getOrDefault(emptyList())

    /** El auto-perfil por hardware del juego abierto (null hasta que el porter lo lea). */
    var autoProfile by mutableStateOf<ConfigSelector.PortDecision?>(null)
        private set

    /** El Title ID para el que se calculó [autoProfile] ("" = todavía sin leer). */
    var autoProfileTitleId by mutableStateOf("")
        private set

    /** What the selected game file holds (the porter's own reading of it) */
    val gameInfo = GameInfoReader(inspector, viewModelScope)

    /** A message for the screen: the counter gives every notice its own, so the same one can come twice. */
    var noticeSeq by mutableStateOf(0)
        private set
    var notice by mutableStateOf<BuildsNotice?>(null)
        private set

    // Eagerly：这一页不在眼前时也跟着一份状态（切回来时第一帧就是选中的那个游戏，不是空的那一页）
    val uiState: StateFlow<BuildsUiState> = snapshotFlow {
        BuildsUiState(
            target = library.buildsTarget?.absolutePath,
            phase = port.phase,
            progress = port.progress,
            gameFile = port.gameFile,
            startedAt = port.startedAt,
            stageOf = port.stageOf,
            stages = port.stages,
            stageName = port.stageName,
            stageStep = port.stageStep,
            log = port.log,
            history = port.history,
            running = port.running,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BuildsUiState())

    init {
        // 每读完一次游戏信息就照着它做一次决定（读到的答案属于当前选中的那个文件）
        viewModelScope.launch {
            snapshotFlow { gameInfo.reads }.collect { applyProfile(gameInfo.info) }
        }
        // 档案包的时效（与上面那条并列，不动它）：换了游戏、或者玩家导入过档案包之后重算
        viewModelScope.launch {
            snapshotFlow { Pair(gameInfo.reads, envCheck.profilesRead) }.collect { checkPack() }
        }
    }

    /** 这一版的档案包里有、玩家那一份里没有 */
    private fun checkPack() {
        packStale = pack.stale(gameInfo.info?.titleId.orEmpty())
    }

    fun setTarget(file: File?, config: GameConfig? = null, savedConfigMissing: Boolean = false) {
        selectedBuildId = ""
        preparedConfig = config
        preparedConfigWasMissing = savedConfigMissing
        preparing = file != null
        library.buildsTarget = file
        if (file == null) gameInfo.clear() else gameInfo.read(file, prefs.keys)
        // La carpeta de la que salió el juego se recuerda: el próximo
        // selector de archivos arranca ahí en vez de en /storage. El archivo
        // también queda en los recientes, para tocarlo sin buscarlo.
        if (file != null) {
            rememberGameFolder(file)
            rememberGameFile(file)
        }
    }

    /** Los últimos archivos de juego elegidos que todavía existen. */
    fun recentGameFiles(): List<File> {
        val stored = prefs.array(PrefsStore.LAST_GAME_FILES)
        val paths = (0 until stored.length()).mapNotNull { stored.optString(it).takeIf { s -> s.isNotBlank() } }
        return RecentGameFiles.existing(paths)
    }

    /** Guarda un archivo de juego entre los recientes (5 como mucho). */
    fun rememberGameFile(file: File) {
        if (file.extension.lowercase() !in GAME_FILE_EXTENSIONS) return
        val stored = prefs.array(PrefsStore.LAST_GAME_FILES)
        val paths = (0 until stored.length()).mapNotNull { stored.optString(it).takeIf { s -> s.isNotBlank() } }
        val updated = RecentGameFiles.push(paths, file.absolutePath)
        prefs.putArray(PrefsStore.LAST_GAME_FILES, JSONArray(updated))
    }

    /**
     * Dónde arranca el selector de archivos de juego: la última carpeta de
     * la que se eligió un juego, cuando todavía existe; si no, /storage.
     */
    fun gamePickerStart(): File {
        val remembered = prefs.str(PrefsStore.LAST_GAME_FOLDER)
        val dir = remembered.takeIf { it.isNotBlank() }?.let { File(it) }
        return if (dir != null && dir.isDirectory) dir else File("/storage")
    }

    /** Guarda la carpeta de un archivo de juego como última usada. */
    fun rememberGameFolder(file: File) {
        if (file.extension.lowercase() !in GAME_FILE_EXTENSIONS) return
        file.parentFile?.let { rememberGameFolderDir(it) }
    }

    /** Guarda una carpeta de juegos como última usada (la del escaneo). */
    fun rememberGameFolderDir(dir: File) {
        if (dir.isDirectory) prefs.put(PrefsStore.LAST_GAME_FOLDER, dir.absolutePath)
    }

    fun buildStarted() { preparing = false }

    fun openBuild(id: String) { selectedBuildId = id }
    fun closeBuild() { selectedBuildId = "" }
    fun logTail(id: String): List<String> = if (id == port.buildId) port.log else sessions.tail(id)
    fun fullLog(id: String): String = runCatching {
        val file = sessions.logFile(id) ?: return ""
        file.readText(Charsets.UTF_8)
    }.getOrDefault("")

    fun clearLog() = port.clearLog()

    /** The screen has said the notice out loud. */
    fun clearNotice() { notice = null }

    /**
     * The game the porter has no profile for: the port can only run as an experimental one, so the option is
     * ticked for the player and the reason is given. The choice is written to the game's own options, so the
     * library's panel and the next build say the same.
     *
     * Después, el auto-perfil por hardware (ítem 3 de rendimiento): controlador, alias, multihilo, poca
     * memoria y preajuste con resolución ([applyAutoProfile]).
     */
    private fun applyProfile(info: GameInfo?) {
        if (info == null) return
        val file = library.buildsTarget ?: return
        // La base es la configuración guardada cuando existe (lo más fresco:
        // los interruptores escriben ahí en el acto); si nunca se guardó nada
        // para este juego, la foto del reintento (preparedConfig), y solo en
        // último caso los globales viejos. Partir siempre de configOf
        // borraría la foto del registro en ese último caso: configOf devuelve
        // los globales viejos cuando no hay nada guardado, y el auto-tick
        // los escribiría de vuelta perdiendo las opciones del porteo anterior.
        // Se lee ANTES del tick experimental: ese tick ya escribe en
        // lib.setConfig, y después de él hasConfig es true aunque antes no
        // hubiera nada guardado (el auto-perfil lo necesita saber).
        val hadSavedConfig = library.hasConfig(file)
        val hadPreparedConfig = preparedConfig != null
        val config = if (hadSavedConfig) library.configOf(file) else preparedConfig ?: library.configOf(file)
        val updated = BuildOptions.withExperimental(config, info)
        if (updated != null) {
            library.setConfig(file, updated)
            preparedConfig = updated
            notice = BuildsNotice.EXPERIMENTAL_AUTO
            noticeSeq++
        }
        applyAutoProfile(
            info, file, updated ?: config,
            experimentalApplied = updated != null,
            firstPort = !hadSavedConfig && !hadPreparedConfig,
        )
    }

    /**
     * El auto-perfil por hardware (ítem 3 de rendimiento): qué controlador
     * Vulkan se empaqueta, qué alias, si va multihilo y poca memoria, y qué
     * preajuste con resolución conviene para ESTE juego en ESTE teléfono
     * ([ConfigSelector.portProfile], puro y probado en la JVM).
     *
     * Solo se APLICA en el primer port del juego: sin opciones guardadas y
     * sin foto del reintento. Con algo guardado (o con foto), las opciones del
     * jugador son su última palabra y el auto-perfil solo se muestra en la
     * tarjeta, con el botón "Aplicar recomendación" ([applyAutoProfileNow]).
     * Así un reintento nunca pisa el interruptor que el jugador prendió a mano
     * (la misma regla del arreglo del reintento).
     *
     * El preajuste recomendado se guarda como perfil técnico del juego solo
     * cuando todavía no hay uno guardado: el applier que lo escribe en el
     * paquete no se toca (corre al lanzar, como hoy).
     */
    private fun applyAutoProfile(
        info: GameInfo, file: File, base: GameConfig,
        experimentalApplied: Boolean, firstPort: Boolean,
    ) {
        val decision = computeAutoProfile(info)
        autoProfile = decision
        autoProfileTitleId = info.titleId
        if (!firstPort) return
        val updated = base.copy(
            vulkanDriver = when (decision.driver) {
                ConfigSelector.PortDriver.TURNIP -> decision.driverLibraryPath
                ConfigSelector.PortDriver.SYSTEM -> VULKAN_DRIVER_SYSTEM
                ConfigSelector.PortDriver.AUTO -> ""
            },
            mtReplay = decision.mtReplay,
            lowMem = decision.lowMem,
            textureTranscode = decision.textureTranscode,
        )
        // aliasHeadroom: la decisión siempre es Auto y el porter ya decide
        // (8 GB versión no probada, 0 probada): no se toca lo de la base.
        library.setConfig(file, updated)
        preparedConfig = updated
        saveRecommendedPreset(info.titleId, decision)
        // Un solo aviso por llamada: si el tick experimental ya avisó, el
        // auto-perfil se aplicó igual pero no pisa su aviso (la tarjeta lo
        // muestra de todas formas).
        if (!experimentalApplied) {
            notice = BuildsNotice.AUTO_PROFILE_APPLIED
            noticeSeq++
        }
    }

    /**
     * El jugador toca "Aplicar recomendación" en la tarjeta: la decisión del
     * auto-perfil pasa a ser la configuración del juego (y se guarda, así la
     * tarjeta y el próximo "Portar de nuevo" dicen lo mismo). El preajuste
     * recomendado se guarda como perfil técnico solo si todavía no hay uno.
     */
    fun applyAutoProfileNow(file: File, current: GameConfig): GameConfig? {
        val decision = autoProfile ?: return null
        val updated = current.copy(
            vulkanDriver = when (decision.driver) {
                ConfigSelector.PortDriver.TURNIP -> decision.driverLibraryPath
                ConfigSelector.PortDriver.SYSTEM -> VULKAN_DRIVER_SYSTEM
                ConfigSelector.PortDriver.AUTO -> ""
            },
            aliasHeadroom = decision.aliasHeadroom,
            mtReplay = decision.mtReplay,
            lowMem = decision.lowMem,
            textureTranscode = decision.textureTranscode,
        )
        library.setConfig(file, updated)
        preparedConfig = updated
        saveRecommendedPreset(autoProfileTitleId, decision)
        return updated
    }

    /** Guarda el preajuste recomendado como perfil técnico, solo si todavía no hay uno guardado. */
    private fun saveRecommendedPreset(titleId: String, decision: ConfigSelector.PortDecision) {
        if (titleId.isEmpty()) return
        if (runCatching { profileRepository.has(titleId) }.getOrDefault(true)) return
        runCatching {
            val current = profileRepository.profileFor(titleId)
            profileRepository.save(current.withPreset(decision.runtime.preset))
        }
    }

    /**
     * El auto-perfil de este juego en este teléfono: las capacidades cacheadas
     * (GPU por GLES, Vulkan exacto y sonda P2, pantalla, Turnip instalados),
     * la memoria de ahora, el historial de arranques y el perfil técnico del
     * juego. Cada lectura va con red: lo que no se puede leer queda en su
     * neutro y la decisión lo trata como "no se sabe".
     *
     * La primera lectura de las capacidades puede sondear el teléfono (la
     * sonda GLES, cara); después vive en la caché, como en el detalle del
     * juego ([DeviceCapabilitiesStore]).
     */
    private fun computeAutoProfile(info: GameInfo): ConfigSelector.PortDecision {
        val caps = runCatching { DeviceCapabilitiesStore(prefs).get(app) }
            .getOrDefault(DeviceCapabilities())
        val live = runCatching { MemoryReader.read(app) }.getOrNull()
        val memory = MemorySnapshot(
            availRamBytes = live?.availRamBytes ?: 0L,
            totalRamBytes = live?.totalRamBytes ?: caps.totalRamBytes,
            lowMemory = live?.lowMemory ?: false,
            freeSpaceBytes = live?.freeSpaceBytes ?: caps.freeSpaceBytes,
        )
        val titleId = info.titleId
        val profile = titleId.takeIf { it.isNotEmpty() }?.let { library.profileOf(it) }
        val technical = titleId.takeIf { it.isNotEmpty() }?.let {
            runCatching { profileRepository.profileFor(it, info.packVersion) }.getOrNull()
        }
        val boot = titleId.takeIf { it.isNotEmpty() }?.let {
            runCatching { bootLedgerRepository.entryFor(it) }.getOrNull()
        }
        // Turnip instalados: el integrado primero (es el que trae la app),
        // luego por nombre. El primero de la lista es el que se empaqueta.
        val turnips = installedDrivers.sortedWith(
            compareByDescending<Driver> { it.name == Drivers.SHIPPED_NAME }
                .thenBy { it.label.lowercase() }
        ).map { ConfigSelector.PortTurnipDriver(it.label, it.library.absolutePath) }
        return ConfigSelector.portProfile(
            ConfigSelector.PortInput(
                gpuFamily = caps.gpuFamily,
                vulkanVersion = caps.vulkanVersion,
                vulkanProbed = caps.vulkanExtensionsProbed,
                dynamicRendering = caps.dynamicRendering,
                imagelessFramebuffer = caps.imagelessFramebuffer,
                turnipDrivers = turnips,
                memory = memory,
                cpuCores = Runtime.getRuntime().availableProcessors(),
                screenWidthPx = caps.screenWidthPx,
                screenHeightPx = caps.screenHeightPx,
                boot = boot,
                currentProfile = technical,
                profileRequiresVulkan13 = profile?.requires?.contains("vulkan13") == true,
                profileGraphics = profile?.graphics.orEmpty(),
                bcCompression = caps.bcCompression,
                astcCompression = caps.astcCompression,
                etc2Compression = caps.etc2Compression,
            )
        )
    }
}
