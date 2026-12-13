package com.nx.android.feature.gamedetail

import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.input.InputManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.nx.android.core.ui.components.CompatCard
import com.nx.android.core.ui.components.DeviceCheckCard
import com.nx.android.core.ui.components.deviceCheckMissingLine
import com.nx.android.core.ui.components.deviceCheckPresetName
import com.nx.android.core.ui.components.deviceCheckUnverifiedLine
import com.nx.android.data.DeviceCapabilitiesStore
import com.nx.android.data.DeviceCapsReader
import com.nx.android.data.GamepadProbe
import com.nx.android.data.MemoryReader
import com.nx.android.data.PacingChoiceStore
import com.nx.android.data.PacingScaleSettings
import com.nx.android.data.PrefsStore
import com.nx.android.data.VulkanProbeResult
import com.nx.android.data.vulkanVersionString
import com.nx.android.domain.CompatibilityCheck
import com.nx.android.domain.CompatDb
import com.nx.android.domain.CompatDbEntry
import com.nx.android.domain.CompatDbOutcome
import com.nx.android.domain.CompatGraphicsIssue
import com.nx.android.domain.CompatReportBoot
import com.nx.android.domain.CompatReportBuilder
import com.nx.android.domain.CompatReportCache
import com.nx.android.domain.CompatReportDevice
import com.nx.android.domain.CompatReportInput
import com.nx.android.domain.CompatReportLabels
import com.nx.android.domain.CompatReportMemory
import com.nx.android.domain.CompatReportMod
import com.nx.android.domain.CompatReportMods
import com.nx.android.domain.CompatReportProfile
import com.nx.android.domain.CompatReportRecord
import com.nx.android.domain.CompatReportTrial
import com.nx.android.domain.CompatReportAudio
import com.nx.android.domain.CompatReportAudioError
import com.nx.android.domain.AudioError
import com.nx.android.domain.AudioErrorKind
import com.nx.android.domain.AudioSettings
import com.nx.android.domain.ControlImportStatus
import com.nx.android.domain.ControlProfileJson
import com.nx.android.domain.GameAction
import com.nx.android.domain.GamepadMapping
import com.nx.android.domain.GamepadSettings
import com.nx.android.domain.InertControls
import com.nx.android.domain.PhysicalButton
import com.nx.android.domain.TextureTranscodePolicy
import com.nx.android.domain.TouchButton
import com.nx.android.domain.TouchButtonAdjust
import com.nx.android.domain.TouchTheme
import com.nx.android.domain.VibrationLevel
import com.nx.android.domain.CompatTest
import com.nx.android.domain.CompatTestOutcome
import com.nx.android.domain.CompatTestReport
import com.nx.android.domain.CompatTestSession
import com.nx.android.domain.ConfigSelector
import com.nx.android.domain.DeviceCapabilityCheck
import com.nx.android.domain.DeviceCapabilities
import com.nx.android.domain.DeviceRecEvidenceKind
import com.nx.android.domain.DeviceRecReason
import com.nx.android.domain.DeviceRecRulesJson
import com.nx.android.domain.DeviceRecs
import com.nx.android.domain.ModInstallStatus
import com.nx.android.domain.ModContentKind
import com.nx.android.domain.ModSourceKind
import com.nx.android.domain.ModMatch
import com.nx.android.domain.ModSearch
import com.nx.android.domain.ModSearchResult
import com.nx.android.domain.ModSearchRunState
import com.nx.android.domain.ModSearchSafety
import com.nx.android.domain.ModSourceId
import com.nx.android.domain.PacingChoice
import com.nx.android.domain.ProfileIndexJson
import com.nx.android.domain.ProfileSourceKind
import com.nx.android.domain.ProfileUpdateState
import com.nx.android.domain.ProfileUpdateStatus
import com.nx.android.domain.MemoryCheck
import com.nx.android.domain.MemorySnapshot
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nx.android.R
import com.nx.android.agent.ui.AgentEntry
import com.nx.android.app.GameShortcuts
import com.nx.android.app.coerceTabIndex
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.domain.drivers.Driver
import com.nx.android.data.GameIcon
import com.nx.android.data.BootFailureAnalyzer
import com.nx.android.data.GameLog
import com.nx.android.ExportService
import com.nx.android.data.AdbPairing
import com.nx.android.appstate.ExportState
import com.nx.android.data.LogBundle
import com.nx.android.data.SaveShare
import com.nx.android.data.StorageVolumes
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameCleanup
import com.nx.android.domain.GameEntry
import com.nx.android.domain.GameApkExport
import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.GameStatus
import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.BootLedgerEntry
import com.nx.android.domain.BootOutcome
import com.nx.android.domain.BootStage
import com.nx.android.domain.DiagnosticReport
import com.nx.android.domain.RecoveryAction
import com.nx.android.domain.PresentationMode
import com.nx.android.domain.ShaderCacheInfo
import com.nx.android.domain.ShaderCacheKey
import com.nx.android.domain.ShaderCacheStatus
import com.nx.android.domain.formatCacheSize
import com.nx.android.domain.ResolutionScale
import com.nx.android.domain.ShaderMode
import com.nx.android.data.ShaderPrecacheFiles
import com.nx.android.domain.ShaderPrecacheStatus
import com.nx.android.domain.precacheStatusFor
import com.nx.android.domain.ChannelState
import com.nx.android.domain.GameApkExportService
import com.nx.android.domain.ApkMeta
import com.nx.android.domain.GameRef
import com.nx.android.domain.LibraryLogic
import com.nx.android.domain.PackMover
import com.nx.android.domain.PortablePack
import com.nx.android.domain.Ported
import com.nx.android.domain.saves.SaveRepository
import com.nx.android.domain.saves.SaveSource
import com.nx.android.domain.saves.SaveTarget
import com.nx.android.data.saves.SaveIo
import com.nx.android.domain.playback.EnvSwitchChoice
import com.nx.android.domain.playback.RunOptionsSnapshot
import com.nx.android.app.AppActions
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.components.ComingSoonChip
import com.nx.android.core.ui.components.Hint
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.core.ui.components.PickRow
import com.nx.android.core.ui.components.SwitchRow
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.components.StatusDot
import com.nx.android.core.ui.components.rememberPageScroll
import com.nx.android.core.ui.components.rememberGameIcon
import com.nx.android.core.ui.components.sizeText
import com.nx.android.core.ui.nav.NavKey
import com.nx.android.core.ui.nav.OnNavKey
import com.nx.android.core.ui.failureText
import com.nx.android.core.ui.theme.NxPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


@Composable
private fun statusLabel(s: GameStatus): String = when (s) {
    GameStatus.NOT_PORTED -> stringResource(R.string.common_not_ported)
    GameStatus.PORTING -> stringResource(R.string.common_porting)
    GameStatus.DONE -> stringResource(R.string.common_done)
}

@Composable
private fun experimentalTag(ported: Ported?): String? =
    if (ported?.status == "experimental") stringResource(R.string.lib_experimental) else null

private fun versionTag(ported: Ported?): String? =
    ported?.display?.trim()?.takeIf { it.isNotEmpty() }

/** Lo que la encuesta adivinó, leído de survey_summary.json (porter/auto_profile.py): lo que la pantalla lista. */
data class AutoProfileSummary(
    val modules: List<String>,
    val sdk: String,
    val graphics: String?,
    val guessedMemory: Map<String, String>,
)

private fun parseAutoProfileSummary(json: JSONObject): AutoProfileSummary? {
    val modules = json.optJSONArray("modules")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.takeIf { it.optBoolean("loaded") }?.optString("name")?.takeIf { it.isNotEmpty() }
        }
    } ?: return null
    val guessed = json.optJSONObject("guessed_memory")
    val memory = mutableMapOf<String, String>()
    guessed?.keys()?.forEach { key -> memory[key] = guessed.optString(key) }
    return AutoProfileSummary(
        modules = modules,
        sdk = json.optJSONArray("sdk_versions")?.let { arr ->
            (0 until arr.length()).joinToString(", ") { arr.optString(it) }
        }.orEmpty(),
        graphics = json.optString("graphics").takeIf { it.isNotEmpty() },
        guessedMemory = memory,
    )
}

private enum class Removal { CACHE, DELETE, FORGET }

/** 配置抽屉的分页：概览、运行、存档、模组；管理动作仍在头部的下拉里。 */
private enum class DetailTab { OVERVIEW, RUN, SAVES, MODS }

/** 等宽下划线页签：选中的一页文字亮起并带强调色下划线；没有胶囊、没有分割线。 */
@Composable
private fun DetailTabStrip(current: DetailTab, labels: List<String>, shoulderHint: String,
                           onChange: (DetailTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (tab in DetailTab.values()) {
            val selected = tab == current
            Column(
                Modifier.weight(1f).clickable { onChange(tab) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    labels[tab.ordinal],
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) NxPalette.Mint else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().height(2.dp)
                        .background(if (selected) NxPalette.Brand else Color.Transparent),
                )
            }
        }
        Text(shoulderHint, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 一次破坏性动作的请求：做什么、要删哪些东西、哪些够不着（卡不在时） */
private data class RemovalRequest(val kind: Removal, val plan: GameCleanup.Plan,
                                  val unreachable: List<File> = emptyList())

/** 导出 APK 的说明框里要说清的事：数据多大（后台统计，出来前是 null）、进哪。APK 不落任何地方。 */
private data class ApkExportPlan(
    val gameDir: String,       // 导出游戏自己的目录（数据最后搬进这里）
    val packageName: String,   // 导出游戏的包名
    val packBytes: Long? = null,   // 数据包有多大（不含散装游戏文件）
    val romfsBytes: Long? = null,  // 散装游戏文件有多大（work 里的 RomFS，或包内 RomFS 那一份）
)

/**
 * 导出 APK 失败的原因：服务给的是代码，这里翻成玩家看得懂的话。
 */
@Composable
private fun apkFailureText(failure: String?): String {
    val locale = LocalAppLocale.current
    return when (failure) {
                "no_space" -> locale.str(R.string.lib_apk_export_err_space)
        "no_romfs" -> locale.str(R.string.lib_apk_export_err_romfs)
        "no_manifest", "no_package", "no_pack" -> locale.str(R.string.lib_apk_export_err_pack)
        "build_failed", "no_font" -> locale.str(R.string.lib_apk_export_err_build)
        "no_channel" -> locale.str(R.string.lib_apk_export_err_channel)
        null, "" -> locale.str(R.string.common_error_unknown_reason)
        else -> failure
    }
}

/**
 * 移植配置面板：文件路径、状态与该游戏自己的选项，开始移植与安装也从这里走。
 * 由页面的根在最上层画（MainScreen），它的遮罩要盖住顶栏。
 */
@Composable
fun GameDetailRoute(lib: LibraryState, port: PortState,
                    e: GameEntry, installedDrivers: List<Driver>, actions: AppActions, onGoBuilds: () -> Unit,
                    onRequest: (PickerRequest) -> Unit, onClose: () -> Unit, navActive: Boolean = false,
                    onOpenAgent: () -> Unit = {}, agentVisible: Boolean = true,
                     onExportGamespec: ((String) -> Unit)? = null) {
    val viewModel: GameDetailViewModel = hiltViewModel(key = "game-detail-${e.key}")
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // `e.key` es la identidad de la tarjeta (la ruta en un importado, el title ID en el resto):
    // dos tarjetas pueden compartir title ID, y sin la clave el efecto no se re-ejecuta
    // al cambiar de una a otra y el detalle enseñaría los datos del juego anterior.
    // El detalle tiene que abrir aunque una lectura de datos falle (un registro
    // corrupto no puede tumbar la app al tocar un juego): si open() lanza, la
    // pantalla abre con el estado parcial y el resto de secciones muestra
    // "sin datos" en vez de cerrar la app.
    LaunchedEffect(e.key, e.titleId, e.pack?.pack) {
        runCatching { viewModel.open(e.titleId, e.pack?.pack, e.pack?.display ?: "") }
    }
    DisposableEffect(viewModel, e.titleId) {
        onDispose { viewModel.close(e.titleId) }
    }
    GameDetailScreen(lib, port, e, installedDrivers, viewModel.saveRepository, viewModel.saveIo,
        viewModel.exportService, viewModel.exportState, viewModel.apkMetaStore,
        uiState, viewModel::selectLanguage, viewModel::selectDriver, viewModel::selectReplay,
        viewModel::selectFpsTarget, viewModel::selectMenuButton, viewModel::selectMovieFast,
        viewModel::selectExternalDisplay,
        viewModel::selectMod, { file -> viewModel.importMod(file) }, viewModel::deleteMod,
        viewModel::selectPreset, viewModel::updateProfile,
        viewModel::restoreRecommended, viewModel::restoreLastWorking, viewModel::markWorking,
        viewModel::saveCurrentAsQuality, viewModel::saveCurrentAsExperimental,
        viewModel::restoreQuality, viewModel::restoreExperimental,
        viewModel::discardQuality, viewModel::discardExperimental,
        viewModel::prepareSafeMode, viewModel::undoRecovery,
        viewModel::refreshShaderCache, viewModel::clearShaderCache,
        viewModel::refreshCompatDb, viewModel::toggleGraphicsIssue, viewModel::clearCompatDb,
        viewModel::startCompatTest, viewModel::observeCompatTest, viewModel::finishCompatTest,
        viewModel::cancelCompatTest, viewModel::clearCompatTestReports,
        viewModel::recordAttempt, viewModel::retryProfile, viewModel::exportProfile,
        viewModel::dismissAutoProfileExport,
        viewModel::checkProfileUpdate, viewModel::rollbackProfileIndex,
        viewModel::acceptModSearchResult, viewModel::dismissModSearchNotice,
        { result, file -> viewModel.installModSearchResult(result, file) }, viewModel::uninstallModSearchResult,
        viewModel::restoreModSearchOriginal, viewModel::clearModSearchHistory,
        viewModel::setCompatReportIncludeMods, viewModel::setCompatReportIncludeLogs,
        viewModel::saveCompatReport, viewModel::dismissCompatReportSaved,
        viewModel::exportControlProfile, viewModel::importControlProfile,
        viewModel::dismissControlExportSaved, viewModel::dismissControlImportStatus,
        viewModel::clearAudioErrors,
        actions, onGoBuilds, onRequest, onClose,
        navActive = navActive, onOpenAgent = onOpenAgent, agentVisible = agentVisible,
        onExportGamespec = onExportGamespec)
}

@Composable
private fun GameDetailScreen(lib: LibraryState, port: PortState,
                        e: GameEntry, installedDrivers: List<Driver>, saveRepository: SaveRepository,
                        saveIo: SaveIo, exportService: GameApkExportService, exportState: ExportState,
                        apkMetaStore: com.nx.android.domain.ApkMetaStore,
                        detailState: GameDetailUiState,
                        onSelectLanguage: (String?) -> Unit, onSelectDriver: (String?) -> Unit,
                        onSelectReplay: (EnvSwitchChoice) -> Unit,
                        onSelectFpsTarget: (Int) -> Unit,
                        onSelectMenuButton: (EnvSwitchChoice) -> Unit,
                        onSelectMovieFast: (EnvSwitchChoice) -> Unit,
                        onSelectExternalDisplay: (Boolean) -> Unit,
                        onSelectMod: (String?) -> Unit, onImportMod: (File) -> Unit,
                        onDeleteMod: (String) -> Unit,
                        onSelectPreset: (GameProfilePreset) -> Unit,
                        onUpdateProfile: (GameTechnicalProfile) -> Unit,
                        onRestoreRecommended: () -> Unit, onRestoreLastWorking: () -> Unit,
                        onMarkWorking: () -> Unit,
                        onSaveQuality: () -> Unit, onSaveExperimental: () -> Unit,
                        onRestoreQuality: () -> Unit, onRestoreExperimental: () -> Unit,
                        onDiscardQuality: () -> Unit, onDiscardExperimental: () -> Unit,
                        onPrepareSafeMode: () -> Unit, onUndoRecovery: () -> Unit,
                        onRefreshShaderCache: (ShaderCacheKey) -> Unit, onClearShaderCache: () -> Unit,
                        onRefreshCompatDb: (String, Boolean) -> Unit,
                        onToggleGraphicsIssue: (CompatGraphicsIssue) -> Unit,
                        onClearCompatDb: () -> Unit,
                        onStartCompatTest: (String, Long, Long) -> Unit,
                        onObserveCompatTest: (String, Long, Long, Boolean, Long) -> Unit,
                        onFinishCompatTest: (String, Long, Long, Boolean, Long) -> Unit,
                        onCancelCompatTest: () -> Unit,
                        onClearCompatTestReports: () -> Unit,
                        onRecordAttempt: (String, String, String?, Int) -> Unit,
                        onRetryProfile: (String, String?, Int) -> Unit,
                        onExportProfile: (String, String) -> Unit,
                        onDismissAutoProfileExport: () -> Unit,
                        onCheckProfileUpdate: () -> Unit, onRollbackProfileIndex: () -> Unit,
                        onAcceptModSearchResult: (ModSearchResult) -> Unit,
                        onDismissModSearchNotice: () -> Unit,
                        onInstallModSearchResult: (ModSearchResult, File) -> Unit,
                        onUninstallModSearchResult: (ModSearchResult) -> Unit,
                        onRestoreModSearchOriginal: (ModSearchResult) -> Unit,
                        onClearModSearchHistory: () -> Unit,
                        onSetCompatReportIncludeMods: (Boolean) -> Unit,
                        onSetCompatReportIncludeLogs: (Boolean) -> Unit,
                        onSaveCompatReport: (String) -> Unit,
                        onDismissCompatReportSaved: () -> Unit,
                        onExportControlProfile: () -> Unit,
                        onImportControlProfile: (File) -> Unit,
                        onDismissControlExportSaved: () -> Unit,
                        onDismissControlImportStatus: () -> Unit,
                        onClearAudioErrors: () -> Unit,
                        actions: AppActions, onGoBuilds: () -> Unit,
                        onRequest: (PickerRequest) -> Unit, onClose: () -> Unit,
                        navActive: Boolean = false, onOpenAgent: () -> Unit = {},
                        agentVisible: Boolean = true,
                        onExportGamespec: ((String) -> Unit)? = null) {
    val locale = LocalAppLocale.current
    val status = lib.statusOf(e)
    // Title ID：游戏的身份（还没构建过的还没有）
    val titleId = detailState.titleId ?: e.titleId
    val context = LocalContext.current
    // Switch One: lo que este teléfono tiene (Vulkan, Turnip, RAM, espacio): se lee una
    // sola vez al abrir el detalle.
    val caps = remember { DeviceCapsReader.read(context) }
    // Switch One: el chequeo de compatibilidad del juego abierto, con el controlador
    // que tiene elegido (un Turnip instalado vale como Vulkan 1.3 para este juego).
    val selectedDriver = detailState.runOptions?.driver.orEmpty()
    val selectedTurnip = selectedDriver.isNotEmpty() &&
        installedDrivers.any { it.library.absolutePath == selectedDriver }
    // (ported se define más abajo como e.pack: aquí se usa e.pack directamente.)
    val compat = remember(titleId, selectedDriver, e.pack?.status) {
        CompatibilityCheck.check(
            profile = lib.profileOf(titleId),
            info = null,
            caps = caps,
            selectedDriverIsTurnip = selectedTurnip,
            experimental = e.pack?.status == "experimental",
        )
    }
    // Fase 2: el diagnóstico de capacidades (modelo, GPU, Vulkan, RAM, pantalla)
    // contra lo que pide este juego y su perfil técnico. Se lee de la caché
    // (la primera vez sondea el teléfono) y se vuelve a calcular cuando cambia
    // el perfil técnico: activar "Intentar con Vulkan 1.1" cambia el veredicto.
    // Solo informa: el botón de ejecutar no lee este resultado.
    val deviceCaps = remember { DeviceCapabilitiesStore(PrefsStore(context)).get(context) }
    val deviceCheck = remember(titleId, selectedDriver, e.pack?.status, detailState.gameProfile) {
        DeviceCapabilityCheck.check(
            profile = lib.profileOf(titleId),
            technicalProfile = detailState.gameProfile,
            caps = deviceCaps,
            selectedDriverIsTurnip = selectedTurnip,
            experimental = e.pack?.status == "experimental",
        )
    }
    // Fase 1 de "Fases 1 a 10": la clave de la caché de este juego (GPU,
    // controlador elegido, versión de Switch One, versión del juego y
    // perfil gráfico). Cuando cambia, la caché se reinspecciona: al abrir
    // el detalle, al cambiar de controlador o al cambiar el perfil.
    val cacheDriverLabel = if (selectedDriver.isEmpty()) ShaderCacheKey.SYSTEM_DRIVER else
        installedDrivers.firstOrNull { it.library.absolutePath == selectedDriver }?.label
            ?: File(selectedDriver).name
    val cacheKey = remember(titleId, e.pack?.display, detailState.gameProfile,
        deviceCaps.glRenderer, cacheDriverLabel) {
        detailState.gameProfile?.let { profile ->
            ShaderCacheKey.forGame(titleId, e.pack?.display ?: "", deviceCaps.glRenderer,
                cacheDriverLabel, actions.version(), profile)
        }
    }
    LaunchedEffect(cacheKey) { cacheKey?.let { onRefreshShaderCache(it) } }
    // Fase 2 de "Fases 1 a 10": la memoria de ahora mismo (RAM libre y
    // total, si Android marca poca memoria, espacio libre) y el temporal
    // sin terminar del paquete. Se lee una sola vez al abrir el detalle y
    // se vuelve a leer el temporal cuando cambia la inspección de la caché
    // (al limpiar, el `.tmp` ya no está). La recomendación de preajuste
    // sale de aquí ([MemoryCheck.advise]) y se muestra en la vista general,
    // junto al chequeo de compatibilidad.
    val liveMemory = remember(titleId) { MemoryReader.read(context) }
    // Fase 8 de "Fases 1 a 10": cuándo se leyó la memoria que muestra el
    // informe (al abrir el detalle, junto a la lectura misma) y la hora
    // del informe, fija al abrir (si cambiara en cada recomposición, el
    // texto del informe cambiaría solo).
    val memoryReadAt = remember(titleId) { System.currentTimeMillis() }
    val compatReportGeneratedAt = remember(titleId) { System.currentTimeMillis() }
    val memoryTempBytes = remember(titleId, e.pack?.pack, detailState.shaderCache) {
        MemoryReader.tempBytes(e.pack?.pack)
    }
    val memorySnapshot = remember(liveMemory, memoryTempBytes, detailState.shaderCache,
        detailState.totalShaderCacheBytes) {
        MemorySnapshot(
            availRamBytes = liveMemory.availRamBytes,
            totalRamBytes = liveMemory.totalRamBytes,
            lowMemory = liveMemory.lowMemory,
            freeSpaceBytes = liveMemory.freeSpaceBytes,
            thisGameCacheBytes = detailState.shaderCache
                ?.takeIf { it.status != ShaderCacheStatus.MISSING && it.status != ShaderCacheStatus.UNKNOWN }
                ?.sizeBytes ?: 0L,
            totalCachesBytes = detailState.totalShaderCacheBytes,
            tempBytes = memoryTempBytes,
        )
    }
    val memoryAdvice = remember(memorySnapshot, detailState.gameProfile?.preset) {
        MemoryCheck.advise(memorySnapshot, detailState.gameProfile?.preset)
    }
    // Fase 3 de "Fases 1 a 10": el selector automático de configuración:
    // GPU, Vulkan, memoria de ahora, resolución de pantalla, historial de
    // arranques y perfil técnico del juego. Solo recomienda: la pantalla
    // muestra la decisión y su razón, y el jugador la aplica si quiere (o
    // cambia el preajuste a mano, como siempre).
    val selectorDecision = remember(deviceCaps, memorySnapshot, detailState.bootLedger,
        detailState.gameProfile, selectedTurnip) {
        ConfigSelector.select(ConfigSelector.Input(
            gpuFamily = deviceCaps.gpuFamily,
            vulkanVersion = deviceCaps.vulkanVersion,
            vulkanProbed = deviceCaps.vulkanExtensionsProbed,
            turnipAvailable = deviceCaps.turnipInstalled || selectedTurnip,
            memory = memorySnapshot,
            screenWidthPx = deviceCaps.screenWidthPx,
            screenHeightPx = deviceCaps.screenHeightPx,
            boot = detailState.bootLedger,
            currentProfile = detailState.gameProfile,
        ))
    }
    // Ítem 4 de rendimiento: la escala de render y la súper resolución de
    // este juego, guardadas por Title ID. El estado vive en la pantalla (como
    // la decisión del selector de arriba), no en el ViewModel: la elección
    // se aplica al paquete en el momento y en cada arranque
    // (`GameActivity.startGame`), y el límite de FPS sigue siendo del perfil
    // técnico (no se duplica aquí).
    val pacingStore = remember(context, titleId) {
        titleId.takeIf { it.isNotBlank() }?.let { PacingChoiceStore(PrefsStore(context), it) }
    }
    var pacingChoice by remember(titleId) {
        mutableStateOf(pacingStore?.load() ?: PacingChoice.AUTO)
    }
    val applyPacingChoice: (PacingChoice) -> Unit = { choice ->
        pacingChoice = choice
        pacingStore?.save(choice)
        e.pack?.pack?.let { pack -> PacingScaleSettings.apply(pack, choice) }
    }
    // Fase 6 de "Fases 1 a 10": las recomendaciones por dispositivo. El
    // selector de la Fase 3 es la base; estas reglas (datos en JSON, no
    // condiciones en el código) la afinan solo cuando el historial local
    // las respalda: los informes de la Fase 5, el registro de la Fase 4 y
    // el último arranque del libro. Sin respaldo no hay recomendación.
    // Las reglas se leen de `assets/device_recommendation_rules.json` y,
    // si ese archivo no está o no se entiende, de las reglas por defecto
    // ([DeviceRecRulesJson.DEFAULT_JSON], el mismo contenido).
    // Fase 7 de "Fases 1 a 10", Parte A: una actualización de perfiles
    // puede traer reglas nuevas: su texto manda sobre el asset (y el
    // asset sigue mandando sobre el valor por defecto). Sin actualización,
    // nada cambia.
    val deviceRecRules = remember(context, detailState.profileUpdateRulesJson) {
        detailState.profileUpdateRulesJson?.let { DeviceRecRulesJson.decode(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: runCatching {
                context.assets.open("device_recommendation_rules.json")
                    .bufferedReader().use { it.readText() }
            }.getOrNull()?.let { DeviceRecRulesJson.decode(it) }
                ?.takeIf { it.isNotEmpty() } ?: DeviceRecRulesJson.defaultRules()
    }
    val deviceRecResult = remember(deviceRecRules, selectorDecision, deviceCaps,
        detailState.bootLedger, detailState.compatDb,
        detailState.compatTestReports, detailState.gameProfile, selectedTurnip) {
        DeviceRecs.recommend(DeviceRecs.Input(
            base = selectorDecision,
            gpuFamily = deviceCaps.gpuFamily,
            vulkanVersion = deviceCaps.vulkanVersion,
            turnipAvailable = deviceCaps.turnipInstalled || selectedTurnip,
            totalRamBytes = deviceCaps.totalRamBytes,
            screenPixels = if (deviceCaps.screenWidthPx > 0 && deviceCaps.screenHeightPx > 0) {
                deviceCaps.screenWidthPx.toLong() * deviceCaps.screenHeightPx
            } else {
                0L
            },
            record = detailState.compatDb?.takeIf { !it.isEmpty },
            reports = detailState.compatTestReports,
            lastBootOk = detailState.bootLedger?.let {
                it.lastOutcome == BootOutcome.OK && it.consecutiveRecoveries == 0
            } ?: false,
            lastWorkingPreset = detailState.gameProfile?.lastWorking?.preset,
            rules = deviceRecRules,
        ))
    }
    // Fase 4 de "Fases 1 a 10": la base local de compatibilidad. Cuando el
    // libro trae un arranque nuevo, se registra su resultado (con la GPU de
    // este teléfono y la presión de memoria de ahora mismo, los umbrales de
    // [MemoryCheck.advise], no otros). Registrar es idempotente: si el
    // registro ya describe ese arranque, no se toca.
    val memoryPressure = memoryAdvice.reasons.any {
        it == MemoryCheck.Reason.LOW_FREE_RAM || it == MemoryCheck.Reason.LOW_MEMORY_FLAG ||
            it == MemoryCheck.Reason.LOW_TOTAL_RAM || it == MemoryCheck.Reason.LOW_SPACE
    }
    LaunchedEffect(detailState.bootLedger?.lastStartedAt) {
        onRefreshCompatDb(deviceCaps.glRenderer, memoryPressure)
    }
    // Fase 5 de "Fases 1 a 10": la prueba automática de compatibilidad.
    // Lo que la prueba lee mientras el juego corre: el registro del host
    // (acotado, como el analizador de la Fase 3), la caché de este juego
    // y la RAM libre de ahora. Solo lee: nunca escribe en el paquete ni
    // toca el juego.
    val testPack = e.pack?.pack
    fun testLogText(): String = testPack?.let { File(it, GameLog.FILE) }
        ?.takeIf { it.isFile }
        ?.let { runCatching { BootFailureAnalyzer.readBounded(it) }.getOrDefault("") } ?: ""
    fun testCacheBytes(): Long = testPack
        ?.let { File(it, BootFailureAnalyzer.PIPELINE_CACHE_FILE) }
        ?.takeIf { it.isFile }?.length() ?: 0L
    // Jugar sin portear (Fase 3): el perfil automático vive en el trabajo de este juego (<tid>_build/profile/<tid>/); la
    // encuesta dejó su resumen en <tid>_survey/survey_summary.json. Sin trabajo no hay perfil que reportar ni exportar.
    val profileDirPath: String? = e.work?.let { File(it, "profile/$titleId").absolutePath }
    val runLogPath: String? = testPack?.let { File(it, GameLog.FILE) }?.takeIf { it.isFile }?.absolutePath
    val autoProfileSummary = remember(titleId, e.work) {
        e.work?.let { work -> File(work, "${titleId}_survey/survey_summary.json") }
            ?.takeIf { it.isFile }
            ?.let { runCatching { parseAutoProfileSummary(JSONObject(it.readText())) }.getOrNull() }
    }
    fun testLiveMemory() = runCatching { MemoryReader.read(context) }.getOrNull()
    // El proceso terminó: el libro trae el final de este arranque y la
    // prueba se cierra con su informe (o sin informe, si el jugador salió
    // antes de que se pudiera decir nada).
    LaunchedEffect(detailState.bootLedger?.lastStartedAt, detailState.bootLedger?.lastOutcome) {
        val session = detailState.compatTest
        val ledger = detailState.bootLedger
        if (session != null && ledger != null && ledger.lastStartedAt == session.startedAt &&
            ledger.lastOutcome != BootOutcome.UNKNOWN
        ) {
            val live = testLiveMemory()
            onFinishCompatTest(testLogText(), testCacheBytes(),
                live?.availRamBytes ?: 0L, live?.lowMemory ?: false,
                System.currentTimeMillis())
        }
    }
    // Mientras la prueba está en marcha, se mira el registro cada 5
    // segundos: si el juego llegó a presentar, la prueba se cierra como
    // que arrancó bien; si pasan los 60 segundos, se corta sola. El
    // efecto muere cuando la sesión se cierra (o se cancela).
    LaunchedEffect(detailState.compatTest) {
        if (detailState.compatTest == null) return@LaunchedEffect
        while (true) {
            delay(CompatTest.POLL_MS)
            val live = testLiveMemory()
            onObserveCompatTest(testLogText(), testCacheBytes(),
                live?.availRamBytes ?: 0L, live?.lowMemory ?: false,
                System.currentTimeMillis())
        }
    }
    // Fase 3: el informe de diagnóstico de este juego (etapa que falló, qué se
    // recuperó, capacidades del teléfono, versión del juego). Sin rutas ni
    // claves: solo lo que se ve aquí (ver DiagnosticReport).
    val bootReportText = detailState.bootLedger?.let { entry ->
        DiagnosticReport.build(
            gameName = e.label,
            titleId = titleId,
            gameVersion = e.pack?.display ?: "",
            entry = entry,
            stageLabel = locale.str(bootStageString(entry.lastStage)),
            outcomeLabel = locale.str(bootOutcomeString(entry.lastOutcome)),
            recoveryLabels = entry.lastRecoveryActions.map { locale.str(recoveryActionString(it)) },
            model = deviceCaps.model,
            androidRelease = deviceCaps.androidRelease,
            gpuRenderer = deviceCaps.glRenderer,
            vulkanVersion = deviceCaps.vulkanVersionString(),
            totalRamBytes = deviceCaps.totalRamBytes,
            verdictLabel = locale.str(when (deviceCheck.verdict) {
                DeviceCapabilityCheck.Verdict.COMPATIBLE -> R.string.devcap_verdict_compatible
                DeviceCapabilityCheck.Verdict.LIMITED -> R.string.devcap_verdict_limited
                DeviceCapabilityCheck.Verdict.COMPAT_MODE -> R.string.devcap_verdict_compat_mode
                DeviceCapabilityCheck.Verdict.INCOMPATIBLE -> R.string.devcap_verdict_incompatible
            }),
            appVersion = actions.version(),
            // Fase 1 de "Fases 1 a 10": el estado y el tamaño de la caché.
            cacheStatus = detailState.shaderCache?.let { locale.str(shaderCacheStatusString(it.status)) },
            cacheSize = detailState.shaderCache
                ?.takeIf { it.status != ShaderCacheStatus.MISSING && it.status != ShaderCacheStatus.UNKNOWN }
                ?.let { formatCacheSize(it.sizeBytes) },
        )
    } ?: ""
    // Fase 8 de "Fases 1 a 10": el informe de compatibilidad de este
    // juego (arranque, base local, pruebas, configuración, teléfono,
    // caché, memoria y mods). Sin rutas ni claves: solo lo que se ve
    // aquí (ver CompatReport). El registro completo del juego solo se
    // lee cuando el informe lo incluye (por defecto no): se lee una
    // sola vez al prender el interruptor, no en cada recomposición.
    val compatReportLogText = remember(titleId, detailState.compatReportIncludeLogs) {
        if (detailState.compatReportIncludeLogs) testLogText() else ""
    }
    val compatReportLabels = CompatReportLabels(
        header = locale.str(R.string.compatreport_text_header),
        game = locale.str(R.string.compatreport_text_game),
        titleId = locale.str(R.string.compatreport_text_title_id),
        gameVersion = locale.str(R.string.compatreport_text_game_version),
        generated = locale.str(R.string.compatreport_text_generated),
        deviceTitle = locale.str(R.string.compatreport_text_device),
        model = locale.str(R.string.compatreport_text_model),
        android = locale.str(R.string.compatreport_text_android),
        gpu = locale.str(R.string.compatreport_text_gpu),
        vulkan = locale.str(R.string.compatreport_text_vulkan),
        ram = locale.str(R.string.compatreport_text_ram),
        verdict = locale.str(R.string.compatreport_text_verdict),
        profileTitle = locale.str(R.string.compatreport_text_profile),
        preset = locale.str(R.string.compatreport_text_preset),
        lastWorking = locale.str(R.string.compatreport_text_last_working),
        bootTitle = locale.str(R.string.compatreport_text_boot),
        stage = locale.str(R.string.compatreport_text_stage),
        outcome = locale.str(R.string.compatreport_text_outcome),
        duration = locale.str(R.string.compatreport_text_duration),
        safeMode = locale.str(R.string.compatreport_text_safe_mode),
        fatalLine = locale.str(R.string.compatreport_text_fatal_line),
        recovery = locale.str(R.string.compatreport_text_recovery),
        yes = locale.str(R.string.compatreport_text_yes),
        no = locale.str(R.string.compatreport_text_no),
        recordTitle = locale.str(R.string.compatreport_text_record),
        result = locale.str(R.string.compatreport_text_result),
        recorded = locale.str(R.string.compatreport_text_recorded),
        bootTime = locale.str(R.string.compatreport_text_boot_time),
        issues = locale.str(R.string.compatreport_text_issues),
        testsTitle = locale.str(R.string.compatreport_text_tests),
        firstImage = locale.str(R.string.compatreport_text_first_image),
        shaders = locale.str(R.string.compatreport_text_shaders),
        presents = locale.str(R.string.compatreport_text_presents),
        memoryApprox = locale.str(R.string.compatreport_text_memory_approx),
        cacheGrowth = locale.str(R.string.compatreport_text_cache_growth),
        cacheTitle = locale.str(R.string.compatreport_text_cache),
        cacheStatus = locale.str(R.string.compatreport_text_cache_status),
        cacheSize = locale.str(R.string.compatreport_text_cache_size),
        memoryTitle = locale.str(R.string.compatreport_text_memory),
        freeRam = locale.str(R.string.compatreport_text_free_ram),
        freeSpace = locale.str(R.string.compatreport_text_free_space),
        modsTitle = locale.str(R.string.compatreport_text_mods),
        search = locale.str(R.string.compatreport_text_search),
        installed = locale.str(R.string.compatreport_text_installed),
        logTitle = locale.str(R.string.compatreport_text_log),
        source = locale.str(R.string.compatreport_text_source),
        none = locale.str(R.string.compatreport_text_none),
        noData = locale.str(R.string.compatreport_text_no_data),
        notPromise = locale.str(R.string.compatreport_text_not_promise),
        noSecrets = locale.str(R.string.compatreport_text_no_secrets),
        audioTitle = locale.str(R.string.compatreport_text_audio),
        audioErrors = locale.str(R.string.compatreport_text_audio_errors),
        audioSounding = locale.str(R.string.compatreport_text_audio_sounding),
        audioSilent = locale.str(R.string.compatreport_text_audio_silent),
    )
    val compatReportText = CompatReportBuilder.build(
        CompatReportInput(
            gameName = e.label,
            titleId = titleId,
            gameVersion = e.pack?.display ?: "",
            appVersion = actions.version(),
            generatedAt = compatReportGeneratedAt,
            labels = compatReportLabels,
            device = CompatReportDevice(
                model = deviceCaps.model,
                androidRelease = deviceCaps.androidRelease,
                gpuRenderer = deviceCaps.glRenderer,
                vulkanVersion = deviceCaps.vulkanVersionString(),
                totalRamBytes = deviceCaps.totalRamBytes,
                verdictLabel = locale.str(when (deviceCheck.verdict) {
                    DeviceCapabilityCheck.Verdict.COMPATIBLE -> R.string.devcap_verdict_compatible
                    DeviceCapabilityCheck.Verdict.LIMITED -> R.string.devcap_verdict_limited
                    DeviceCapabilityCheck.Verdict.COMPAT_MODE -> R.string.devcap_verdict_compat_mode
                    DeviceCapabilityCheck.Verdict.INCOMPATIBLE -> R.string.devcap_verdict_incompatible
                }),
                probedAt = deviceCaps.probedAt,
                sourceName = locale.str(R.string.compatreport_text_device),
            ),
            profile = detailState.gameProfile?.let { profile ->
                CompatReportProfile(
                    presetLabel = locale.str(selectorPresetString(profile.preset)),
                    lastWorkingPresetLabel = profile.lastWorking?.let {
                        locale.str(selectorPresetString(it.preset))
                    },
                    modifiedAt = profile.modifiedAt,
                    sourceName = locale.str(R.string.compatreport_text_profile),
                )
            },
            boot = detailState.bootLedger?.takeIf { !it.isEmpty }?.let { entry ->
                CompatReportBoot(
                    stageLabel = locale.str(bootStageString(entry.lastStage)),
                    outcomeLabel = locale.str(bootOutcomeString(entry.lastOutcome)),
                    startedAt = entry.lastStartedAt,
                    elapsedMs = entry.lastElapsedMs,
                    safeMode = entry.lastSafeMode,
                    fatalLine = entry.lastFatalLine,
                    recoveryLabels = entry.lastRecoveryActions.map {
                        locale.str(recoveryActionString(it))
                    },
                    sourceName = locale.str(R.string.compatreport_text_boot),
                )
            },
            record = detailState.compatDb?.takeIf { !it.isEmpty }?.let { record ->
                CompatReportRecord(
                    outcomeLabel = locale.str(compatDbOutcomeString(record.outcome)),
                    recordedAt = record.recordedAt,
                    bootTimeLabel = CompatDb.formatBootTime(record.bootElapsedMs),
                    gpu = record.gpu,
                    presetLabel = locale.str(selectorPresetString(record.preset)),
                    gameVersion = record.gameVersion,
                    issueLabels = record.graphicsIssues.map {
                        locale.str(compatDbIssueString(it))
                    },
                    sourceName = locale.str(R.string.compatreport_text_record),
                )
            },
            // Las pruebas: el último informe de cada preajuste, como en
            // la comparación de la Fase 5.
            tests = detailState.compatTestReports
                .sortedByDescending { it.startedAt }
                .groupBy { it.preset }
                .mapValues { it.value.first() }
                .values.sortedByDescending { it.startedAt }
                .map { report ->
                    CompatReportTrial(
                        presetLabel = locale.str(selectorPresetString(report.preset)),
                        outcomeLabel = locale.str(comptestOutcomeString(report.outcome)),
                        stageLabel = locale.str(bootStageString(report.stage)),
                        firstImageLabel = CompatTest.formatDuration(report.firstImageMs),
                        bootTimeLabel = CompatTest.formatDuration(report.bootMs),
                        shadersLabel = if (report.shadersTotal > 0L) {
                            "${report.shadersCompiled} of ${report.shadersTotal}"
                        } else {
                            report.shadersCompiled.toString()
                        },
                        presents = report.presents,
                        memoryLabel = if (report.memoryKnown) {
                            formatCacheSize(report.memoryApproxBytes)
                        } else {
                            null
                        },
                        cacheGrowthLabel = if (report.cacheGrowthBytes > 0L) {
                            formatCacheSize(report.cacheGrowthBytes)
                        } else {
                            null
                        },
                        fatalLine = report.fatalLine,
                        endedAt = report.endedAt,
                    )
                },
            cache = detailState.shaderCache?.let { info ->
                CompatReportCache(
                    statusLabel = locale.str(shaderCacheStatusString(info.status)),
                    sizeLabel = info
                        .takeIf {
                            it.status != ShaderCacheStatus.MISSING &&
                                it.status != ShaderCacheStatus.UNKNOWN
                        }
                        ?.let { formatCacheSize(it.sizeBytes) },
                    lastModifiedAt = info.lastModifiedAt,
                    sourceName = locale.str(R.string.compatreport_text_cache),
                )
            },
            // La memoria: 0 es "no se pudo leer", nunca "no hay" (como en
            // la Fase 2): un 0 se muestra como "?", no como "0 B".
            memory = CompatReportMemory(
                freeRamLabel = if (memorySnapshot.availRamBytes > 0L) {
                    formatCacheSize(memorySnapshot.availRamBytes)
                } else {
                    "?"
                },
                totalRamLabel = if (memorySnapshot.totalRamBytes > 0L) {
                    formatCacheSize(memorySnapshot.totalRamBytes)
                } else {
                    "?"
                },
                freeSpaceLabel = if (memorySnapshot.freeSpaceBytes > 0L) {
                    formatCacheSize(memorySnapshot.freeSpaceBytes)
                } else {
                    "?"
                },
                reasonLabels = memoryAdvice.reasons.mapNotNull { reason ->
                    when (reason) {
                        MemoryCheck.Reason.LOW_FREE_RAM -> locale.str(
                            R.string.memory_recommend_reason_low_free_ram,
                            formatCacheSize(memorySnapshot.availRamBytes))
                        MemoryCheck.Reason.LOW_MEMORY_FLAG ->
                            locale.str(R.string.memory_low_memory)
                        MemoryCheck.Reason.LOW_TOTAL_RAM -> locale.str(
                            R.string.memory_recommend_reason_low_total_ram,
                            formatCacheSize(memorySnapshot.totalRamBytes))
                        MemoryCheck.Reason.LOW_SPACE -> locale.str(
                            R.string.memory_recommend_reason_low_space,
                            formatCacheSize(memorySnapshot.freeSpaceBytes))
                        // Las razones de limpieza no son razones de
                        // preajuste: la oferta de limpieza las dice en su
                        // propio renglón (como en la sección de memoria).
                        MemoryCheck.Reason.LARGE_CACHE,
                        MemoryCheck.Reason.LARGE_TOTAL_CACHES -> null
                    }
                },
                readAt = memoryReadAt,
                sourceName = locale.str(R.string.compatreport_text_memory),
            ),
            // Los mods: los resultados de la última búsqueda con su
            // verificación, y lo instalado del historial (un instalado
            // puede no estar en los últimos resultados).
            mods = CompatReportMods(
                lastSearchAt = detailState.modSearchHistory.searches
                    .filter {
                        ModSearch.normalizeTitleId(it.titleId) ==
                            ModSearch.normalizeTitleId(titleId)
                    }
                    .maxOfOrNull { it.at } ?: 0L,
                results = detailState.modSearchLastResults.map { result ->
                    CompatReportMod(
                        name = result.name,
                        author = result.author,
                        sourceDomain = result.source.domain,
                        matchLabel = locale.str(modSearchMatchString(
                            ModSearch.verifyMatch(result, titleId,
                                detailState.gameProfile?.gameVersion ?: "", null))),
                        statusLabel = detailState.modSearchHistory.installs
                            .firstOrNull { it.result.id == result.id }
                            ?.let { locale.str(modSearchInstallStatusString(it.status)) },
                    )
                },
                installed = detailState.modSearchHistory.installs
                    .filter {
                        ModSearch.normalizeTitleId(it.result.titleId) ==
                            ModSearch.normalizeTitleId(titleId)
                    }
                    .map { record ->
                        CompatReportMod(
                            name = record.result.name,
                            author = record.result.author,
                            sourceDomain = record.result.source.domain,
                            matchLabel = locale.str(modSearchMatchString(
                                ModSearch.verifyMatch(record.result, titleId,
                                    detailState.gameProfile?.gameVersion ?: "", null))),
                            statusLabel = locale.str(
                                modSearchInstallStatusString(record.status)),
                        )
                    },
                sourceName = locale.str(R.string.compatreport_text_mods),
            ),
            // Fase 10 de "Fases 1 a 10": los errores de audio registrados
            // de este juego (la sección sale siempre, aunque no haya
            // ninguno: cero errores es un dato, no una fuente que falte).
            audio = CompatReportAudio(
                errors = detailState.audioErrors.map { error ->
                    CompatReportAudioError(
                        at = error.at,
                        kindLabel = locale.str(audioErrorKindString(error.kind)),
                        detail = error.detail,
                        soundingLabel = when (error.sounding) {
                            true -> locale.str(R.string.compatreport_text_audio_sounding)
                            false -> locale.str(R.string.compatreport_text_audio_silent)
                            null -> null
                        },
                    )
                },
                sourceName = locale.str(R.string.compatreport_text_audio),
            ),
            includeMods = detailState.compatReportIncludeMods,
            includeLogs = detailState.compatReportIncludeLogs,
            logText = compatReportLogText,
        )
    )
    val scope = rememberCoroutineScope()
    // Sonda del Turnip instalado (mejoras mejores, ítem 2): el controlador
    // que este juego usaría — el elegido en sus opciones, o el primero
    // instalado si no eligió ninguno — medido bajo demanda. El resultado
    // es efímero (se olvida al salir del juego) y no cambia el veredicto:
    // solo explica si ese Turnip trae lo que el host necesita.
    var turnipProbe by remember(titleId) { mutableStateOf<TurnipProbeState?>(null) }
    val turnipProbePath = remember(selectedDriver, installedDrivers) {
        DeviceCapsReader.turnipProbePath(selectedDriver, installedDrivers)
    }
    val turnipProbeLabel = remember(turnipProbePath, installedDrivers) {
        installedDrivers.firstOrNull { it.library.absolutePath == turnipProbePath }?.label
            ?: turnipProbePath?.let { File(it).name }.orEmpty()
    }
    val onProbeTurnip: () -> Unit = {
        turnipProbePath?.let { path ->
            turnipProbe = TurnipProbeState(label = turnipProbeLabel, probingId = path)
            scope.launch {
                val result = withContext(Dispatchers.IO) { DeviceCapsReader.probeDriver(path) }
                turnipProbe = if (result != null) TurnipProbeState(label = turnipProbeLabel, result = result)
                else TurnipProbeState(label = turnipProbeLabel, failed = true)
            }
        }
    }
    var tab by rememberSaveable { mutableIntStateOf(DetailTab.OVERVIEW.ordinal) }
    // El índice guardado puede ser de una versión con otra lista de pestañas.
    val currentDetailTab = DetailTab.values()[coerceTabIndex(tab, DetailTab.values().size)]
    var menuOpen by remember { mutableStateOf(false) }
    // Fase 2 de "Fases 1 a 10": la recomendación de memoria que el jugador
    // descartó (vuelve a aparecer si cambia el preajuste o se abre otro
    // juego; si ya se aplicó, no hay nada que recomendar).
    var memoryAdviceDismissed by rememberSaveable(titleId, detailState.gameProfile?.preset) {
        mutableStateOf(false)
    }
    // 导出 AI 修复包：这一局有档案才给这个条目，二次确认后才导出
    var exportFixConfirm by remember { mutableStateOf(false) }
    if (exportFixConfirm) {
        AlertDialog(
            onDismissRequest = { exportFixConfirm = false },
            title = { Text(locale.str(R.string.lib_export_fix_package)) },
            text = {
                Text(locale.str(R.string.lib_export_fix_package_confirm),
                    style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                TextButton(onClick = {
                    exportFixConfirm = false
                    if (titleId.isNotBlank()) onExportGamespec?.invoke(titleId)
                }) { Text(locale.str(R.string.common_export)) }
            },
            dismissButton = {
                TextButton(onClick = { exportFixConfirm = false }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }
    // 分页各自保留滚动位置：切回去时不从头开始
    val overviewScroll = rememberPageScroll()
    val runScroll = rememberPageScroll()
    val savesScroll = rememberPageScroll()
    val modsScroll = rememberPageScroll()
    var removal by remember { mutableStateOf<RemovalRequest?>(null) }
    // 删除存档：等玩家确认（删的是游戏自己的进度，不可恢复）
    var pendingDelete by remember { mutableStateOf(false) }
    // 可移动卡（SD 卡）上 App 自己的端口目录：插着才有
    val cardDirs = remember { StorageVolumes.removablePortsDirs(context) }
    // 搬移：等玩家确认的目标目录（null = 没有要搬的）
    var moveTarget by remember { mutableStateOf<File?>(null) }
    var choosingVolume by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    // 搬移进度：卡上写入很慢，玩家要看得见还在动
    var moveProgress by remember { mutableStateOf<PackMover.Progress?>(null) }
    // 删除/清缓存正在进行（遮罩挡着，不让乱点）
    var removing by remember { mutableStateOf(false) }
    // 导出：把这个移植变成一个文件夹（卡上写入很慢，玩家要看得见还在动）
    var exporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf<PortablePack.Progress?>(null) }
    // 导出 APK：把这个移植变成一个可以自己安装的游戏。两步弹框：先通无线调试，再填身份确认构建
    var apkPlan by remember { mutableStateOf<ApkExportPlan?>(null) }
    var apkStep by remember { mutableStateOf(0) }   // 0 = 数据通道，1 = 构建确认
    var apkPackage by remember { mutableStateOf("") }
    var apkVersion by remember { mutableStateOf("1.0.0") }
    var apkAuthor by remember { mutableStateOf("") }
    var apkEmail by remember { mutableStateOf("") }
    // 通道三态（就绪 / 无线调试没开 / 未配对）：说明框打开时查一次；从设置回来（ON_RESUME）与配对完成
    // 都再查一次（null = 还在查）
    var apkChannel by remember { mutableStateOf<ChannelState?>(null) }
    var apkProbe by remember { mutableStateOf(0) }
    // 进度与结果在 exportState 那口里：活儿跑在前台 ExportService 里，App 退到后台也不死
    // 正在搬移/删除时：返回键不做事（别把进行中的动作打断，面板也别关）
    BackHandler(enabled = moving || removing || exporting || exportState.running || apkPlan != null) { }
    BackHandler(enabled = !(moving || removing || exporting || exportState.running || apkPlan != null)) { onClose() }
    // 手柄的返回键：跟系统的返回键一条路（正在搬移/删除时同样不做事）
    OnNavKey(enabled = navActive && !moving && !removing && !exporting && !exportState.running && apkPlan == null) { key ->
        when (key) {
            NavKey.Back -> onClose()
            NavKey.TabLeft -> tab = (tab + DetailTab.values().size - 1) % DetailTab.values().size
            NavKey.TabRight -> tab = (tab + 1) % DetailTab.values().size
            else -> {}
        }
    }
    // 弹框开着：从设置回来（拿到码输完、开了无线调试）自动重查通道，不用手动刷新
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && apkPlan != null && apkStep == 0) apkProbe++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 查通道（查在后台）；配对在跑的时候不打扰
    LaunchedEffect(apkPlan, apkStep, apkProbe, AdbPairing.state) {
        if (apkPlan == null || apkStep != 0) { apkChannel = null; return@LaunchedEffect }
        if (AdbPairing.state is AdbPairing.State.Working || AdbPairing.state is AdbPairing.State.Waiting) {
            return@LaunchedEffect
        }
        if (AdbPairing.state is AdbPairing.State.Done) AdbPairing.cancel(context)
        apkChannel = null
        apkChannel = withContext(Dispatchers.IO) { exportService.channel() }
    }

    /**
     * 开始构建：源文件在就直接带过去；不在了（玩家把它挪走腾空间去了）就请他重新选一个。
     */
    fun build() {
        val src = e.source
        if (src != null) {
            lib.buildsTarget = src
            onClose()
            onGoBuilds()
        } else {
            onRequest(PickerRequest(PickerMode.FILE, GAME_FILE_EXTENSIONS, File("/storage"),
                locale.str(R.string.builds_choose_game_file),
                onPicked = { f ->
                    if (LibraryLogic.sourceMatchesTitle(f.name, e.titleId)) {
                        lib.buildsTarget = f; onClose(); onGoBuilds()
                    } else {
                        actions.onToast(locale.str(R.string.lib_source_mismatch))
                    }
                }))
        }
    }
    // 完成的移植：数据包里带着宿主写的运行日志（log.txt）
    val ported = e.pack
    // 这个游戏的包现在在哪：私有目录，还是卡上
    val packOnCard = ported?.pack?.parentFile?.let { p ->
        cardDirs.firstOrNull { it.second.absolutePath == p.absolutePath }
    }
    // 数据包里的存档（packs 的 saves/）：删包时它们会一起消失
    val packHasSaves = ported?.let {
        val s = File(it.pack, "saves")
        s.isDirectory && s.listFiles()?.isNotEmpty() == true
    } == true
    // 数据包读的是工作区里的 RomFS：工作区是游戏的一部分，清构建缓存会让它跑不起来——那种卡不摆这个按钮
    val cacheLocked = e.romfsSharedWithWorkspace

    /**
     * 破坏性动作：正在构建 / 正在运行就说清楚为什么，不能动；能动就把要删的东西算出来给确认框。
     * 清缓存不动数据包，删游戏连数据包与存档一起删——两个动作的确认框各自写清影响。
     */
    fun askRemoval(kind: Removal) {
        val blocked = lib.removalBlocked(e)
        if (blocked != null) {
            actions.onToast(locale.str(removeBlockedText(blocked)))
            return
        }
        scope.launch {
            val p = withContext(Dispatchers.IO) {
                when (kind) {
                    Removal.CACHE -> lib.planCache(e)
                    // 移出导入的包：什么都不删（那个文件夹是玩家的文件），只是把它从库里拿掉
                    Removal.FORGET -> GameCleanup.Plan(emptyList(), workspaceKnown = true)
                    else -> lib.planRemoval(e)
                }
            }
            // 卡不在时够不着的包：先说清楚（不然玩家以为全删干净了）
            val unreachable = withContext(Dispatchers.IO) { lib.unreachablePacks(e) }
            removal = RemovalRequest(kind, p, unreachable)
        }
    }

    /** 确认之后真的做 */
    fun doRemoval() {
        val req = removal ?: return
        removal = null
        removing = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                when (req.kind) {
                    Removal.CACHE -> lib.clearCache(e)
                    Removal.FORGET -> {
                        // 只忘路径：那个文件夹里的文件原地不动
                        if (lib.forgetImported(e)) GameCleanup.Result(GameCleanup.Outcome.DONE)
                        else GameCleanup.Result(GameCleanup.Outcome.FAILED)
                    }
                    else -> lib.remove(e)
                }
            }
            removing = false
            // 游戏从库里删除：它的桌面图标置灰，点下去不再启动（清构建缓存不动桌面图标）
            if (r.outcome == GameCleanup.Outcome.DONE && (req.kind == Removal.DELETE || req.kind == Removal.FORGET)) {
                GameShortcuts.disable(context, e.titleId, locale.str(R.string.shortcut_disabled))
            }
            actions.onToast(
                when (r.outcome) {
                    GameCleanup.Outcome.DONE -> {
                        // 游戏没了，这个抽屉也就没有意义了
                        if (req.kind == Removal.DELETE || req.kind == Removal.FORGET) onClose()
                        val done = when (req.kind) {
                            Removal.CACHE -> locale.str(R.string.lib_remove_cache_done)
                            Removal.FORGET -> locale.str(R.string.lib_forget_done)
                            else -> locale.str(R.string.lib_remove_done)
                        }
                        if (r.workspaceKnown) done else locale.str(
                            if (req.kind == Removal.CACHE) R.string.lib_remove_cache_workspace_unknown
                            else R.string.lib_remove_workspace_unknown)
                    }
                    GameCleanup.Outcome.FAILED -> {
                        // 卡上那份够不着：说清楚是卡上的那一份没删成（不能只说「删除失败」）
                        val onCard = r.failed.filter { it.absolutePath.startsWith("/storage/") &&
                                                       !it.absolutePath.startsWith("/storage/emulated") }
                        if (onCard.isNotEmpty())
                            locale.str(R.string.lib_remove_failed_card, onCard.joinToString { it.absolutePath })
                        else
                            locale.str(R.string.lib_remove_failed_files, r.failed.joinToString { it.name })
                    }
                    GameCleanup.Outcome.BUSY_PORTING -> locale.str(R.string.lib_remove_busy_porting)
                    GameCleanup.Outcome.BUSY_RUNNING -> locale.str(R.string.lib_remove_busy_running)
                    GameCleanup.Outcome.BUSY_MOVING -> locale.str(R.string.lib_pack_busy_moving)
                    GameCleanup.Outcome.WORKSPACE_IN_USE -> locale.str(R.string.lib_remove_cache_workspace_in_use)
                }
            )
        }
    }

    /**
     * 搬移数据包：到可移动卡上，或者搬回内部存储。
     *
     * 正在构建 / 正在运行 / 正在搬都不能搬（说清楚为什么）；没有卡时那个动作不可用。
     * 搬完之前要确认：卡上写入很慢，拔卡就把这次搬移弄坏了。
     */
    fun askMove() {
        val blocked = lib.moveBlocked(e)
        if (blocked != null) {
            actions.onToast(locale.str(removeBlockedText(blocked)))
            return
        }
        when {
            packOnCard != null -> moveTarget = lib.internalPortsDir()          // 搬回内部存储
            cardDirs.isEmpty() -> actions.onToast(locale.str(R.string.lib_pack_no_card))
            cardDirs.size == 1 -> moveTarget = cardDirs[0].second
            else -> choosingVolume = true                                       // 多张卡：先问哪一张
        }
    }

    /** 确认之后真的搬（后台线程，卡上写入很慢） */
    fun doMove(target: File) {
        moveTarget = null
        moving = true
        moveProgress = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { lib.movePack(e, target) { moveProgress = it } }
            moving = false
            moveProgress = null
            actions.onToast(
                if (r.ok) locale.str(R.string.lib_pack_moved)
                else locale.str(R.string.lib_pack_move_failed, r.failure ?: "")
            )
        }
    }

    /** 确认之后真的删存档：删掉活存档与设备存档（删掉了没有由存档那边说了算） */
    fun doDeleteSave() {
        // 存档按数据包清单里的 title id 分着（导出、导入用的是同一个）
        val id = ported?.titleId ?: titleId
        scope.launch {
            val r = saveRepository.erase(id)
            r.onSuccess { removed ->
                actions.onToast(
                    if (removed) locale.str(R.string.lib_deleted) else locale.str(R.string.lib_no_saves))
            }.onFailure {
                actions.onToast(locale.str(R.string.lib_delete_failed, failureText(locale, it)))
            }
        }
    }

    /** 真的导出（后台线程：卡上写入很慢） */
    fun doExport(target: File) {
        exporting = true
        exportProgress = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { lib.exportPack(e, target) { exportProgress = it } }
            exporting = false
            exportProgress = null
            actions.onToast(
                if (r.ok) locale.str(R.string.lib_pack_export_done, r.folder)
                else locale.str(R.string.lib_pack_export_failed, r.failure ?: "")
            )
        }
    }

    /**
     * 导出：玩家选一个落点，App 把这个移植写成一个文件夹（数据包 + 散装的游戏文件）。
     *
     * 导出不动 App 里的任何东西：这个游戏照常能玩。
     */
    fun askExport() {
        onRequest(PickerRequest(PickerMode.DIR, emptySet(), File("/storage"),
            locale.str(R.string.lib_pack_export_pick),
            onPicked = { target -> doExport(target) }))
    }

    /**
     * 打开第一步（数据通道）。数据大小不在主线程数（几万个文件的 stat 会把弹框卡住）：弹框先出来显示
     * 「统计中」，后台算完回填，并把构成拆开（数据包 / 散装游戏文件），work 里的 RomFS 算没算一眼可见。
     */
    fun askExportApk() {
        val pack = e.pack ?: return
        val manifest = PortablePack.readManifest(pack.pack)
        val packageName = manifest?.optString("package").orEmpty()
        if (packageName.isEmpty()) { actions.onToast(locale.str(R.string.lib_apk_export_err_pack)); return }
        val romfs = if (pack.romfsAt.isNotEmpty()) File(pack.romfsAt) else File(pack.pack, PortablePack.ROMFS)
        if (!romfs.isDirectory) { actions.onToast(locale.str(R.string.lib_apk_export_err_romfs)); return }
        val romfsInside = romfs.parentFile?.absolutePath == pack.pack.absolutePath
        apkPlan = ApkExportPlan(
            gameDir = GameApkExport.gameFilesDir(packageName),
            packageName = packageName,
        )
        apkStep = 0
        val saved = apkMetaStore.read(e.titleId)
        apkPackage = saved?.packageName?.takeIf { it.isNotBlank() } ?: packageName
        apkVersion = saved?.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
        apkAuthor = saved?.author.orEmpty()
        apkEmail = saved?.email.orEmpty()
        scope.launch {
            val (packBytes, romfsBytes) = withContext(Dispatchers.IO) {
                val whole = GameApkExport.treeBytes(pack.pack)
                val gameFiles = GameApkExport.treeBytes(romfs)
                if (romfsInside) (whole - gameFiles) to gameFiles   // 包内 RomFS：从包的体积里拆出来单算
                else whole to gameFiles
            }
            // 数字只回给还开着的这次导出（弹框可能已被关掉，或换了个游戏又开）
            if (apkPlan?.packageName == packageName) {
                apkPlan = apkPlan?.copy(packBytes = packBytes, romfsBytes = romfsBytes) ?: return@launch
            }
        }
    }

    /** 关掉两步弹框（配对在进行时不撤通知） */
    fun closeApkDialogs() {
        apkPlan = null
        if (AdbPairing.state !is AdbPairing.State.Working) AdbPairing.cancel(context)
    }

    /** 导出要用的游戏身份：给服务与实现的一把钥匙 */
    fun gameRef(): GameRef? {
        val pack = e.pack ?: return null
        return GameRef(e.titleId, e.label, pack.pack, pack.romfsAt)
    }

    /** 第二步确认（「安装」）：身份先存（下次预填），活儿交给前台 ExportService；后台起不了时就地跑 */
    fun doExportApk() {
        val ref = gameRef() ?: return
        // 描述写死：不多解释，跟着数据走
        val meta = ApkMeta(packageName = apkPackage.trim(), versionName = apkVersion.trim(),
            author = apkAuthor.trim(), email = apkEmail.trim(), description = "power by nx2arm")
        if (meta.packageName.isBlank()) return
        apkMetaStore.write(e.titleId, meta)
        apkMetaStore.recordUsed(e.titleId, meta.versionName)
        apkPlan = null
        try {
            ExportService.start(context, ref, meta)
        } catch (err: Exception) {
            // 从后台起前台服务被系统拒（罕见路径）：就地跑，App 在前台时没有区别
            exportState.begin(e.label)
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    exportService.export(ref, meta, { p -> exportState.onProgress(p) }, { })
                }
                exportState.finish(r)
            }
        }
    }

    /**
     * 配对：码输进系统通知（PhantomFix 同一条路）——玩家去设置里拿码，App 退到后台也不丢，输完立即配。
     * 配好**不自动开工**：回到说明框重新查通道，主按钮亮起，玩家点了才开始。
     */
    fun startPairing() {
        AdbPairing.begin(context)
        AdbPairing.openDeveloperOptions(context)
    }

    /** 数据再搬一次（重试）：三态各走各的——没开就去开、没配对就配、就绪直接交给前台服务 */
    fun moveAgain() {
        val r = exportState.result ?: return
        val ref = gameRef() ?: return
        scope.launch {
            when (withContext(Dispatchers.IO) { exportService.channel() }) {
                ChannelState.READY -> try {
                    ExportService.startMove(context, ref, r.packageName)
                } catch (err: Exception) {
                    exportState.begin(e.label)
                    withContext(Dispatchers.IO) {
                        val moved = exportService.moveData(ref, r.packageName, { p -> exportState.onProgress(p) })
                        exportState.finish(if (moved) r.copy(ok = true, failure = null, installed = true, moved = true)
                                           else r.copy(ok = false, failure = "move_failed"))
                    }
                }
                ChannelState.OFF -> {
                    actions.onToast(locale.str(R.string.lib_apk_channel_off))
                    AdbPairing.openDeveloperOptions(context)
                }
                ChannelState.UNPAIRED -> startPairing()
            }
        }
    }

    /** 游戏运行日志：宿主把它写在了数据包里（上一轮的在 log.prev.txt），打成日志包再发出去 */
    fun shareGameLog(target: Ported) {
        if (!actions.storageOk()) { actions.onToast(locale.str(R.string.lib_log_needs_storage)); return }
        val game = e.label
        val facts = GameLog.facts(game, target.titleId, target.display, target.status)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    GameLog.bundle(LogBundle.deviceText(context), game, facts, target.pack, SaveShare.packagesDir(context))
                }
            }
            r.onSuccess { bundle ->
                if (bundle == null) {
                    actions.onToast(locale.str(R.string.lib_no_runtime_log))
                } else {
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(SaveShare.intent(context, bundle), locale.str(R.string.main_share_log)))
                    }.onFailure { e ->
                        actions.onToast(if (e is ActivityNotFoundException) locale.str(R.string.lib_no_receiver)
                        else locale.str(R.string.lib_share_failed, failureText(locale, e)))
                    }
                }
            }.onFailure {
                actions.onToast(locale.str(R.string.lib_log_export_failed, failureText(locale, it)))
            }
        }
    }

    /** Comparte el perfil exportado (el zip que profiles export escribió) y olvida su ruta. */
    fun shareAutoProfileExport(path: String) {
        val file = File(path)
        if (!file.isFile) {
            actions.onToast(locale.str(R.string.autoprofile_export_failed))
            return
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(SaveShare.intent(context, file), locale.str(R.string.autoprofile_share_title)))
        }.onFailure { e ->
            actions.onToast(if (e is ActivityNotFoundException) locale.str(R.string.lib_no_receiver)
            else locale.str(R.string.lib_share_failed, failureText(locale, e)))
        }
        onDismissAutoProfileExport()
    }

    Box(
        Modifier.fillMaxSize()
            // 遮罩：左边留出游戏自己的画面，往右渐渐暗下去接到面板（不是一块死黑）
            .background(
                Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.28f to Color(0x8C0E0E0F),
                    0.44f to Color(0xD90E0E0F),
                    1f to Color(0xF20E0E0F),
                )
            )
            .clickable { onClose() },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            Modifier
                .width(460.dp)
                .fillMaxHeight()
                .background(NxPalette.Surface),
        ) {
            Column(Modifier.fillMaxSize().clickable(enabled = false) {}) {
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp)) {
                // 头部固定：标题与元信息；管理动作留在原来的下拉里
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            e.label,
                            style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (listOfNotNull(titleId, versionTag(ported), statusLabel(status), experimentalTag(ported)) +
                                com.nx.android.feature.library.needsTags(lib.profileOf(titleId), ported)).joinToString("  ·  "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // 管理动作仍走原来的下拉：不占一整页，页面也就不挤
                    Box {
                        QuietButton(locale.str(R.string.lib_manage), onClick = { menuOpen = !menuOpen },
                            modifier = Modifier.width(112.dp),
                            trailing = { Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp)) })
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            // 构建入口搬到这里，抽屉里不再摆运行/构建按钮
                            DropdownMenuItem(
                                text = { Text(locale.str(R.string.lib_rebuild_port_action)) },
                                leadingIcon = { Icon(Icons.Filled.Build, null, Modifier.size(18.dp)) },
                                onClick = { menuOpen = false; build() },
                            )
                            if (status == GameStatus.DONE) {
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.main_share_log)) },
                                    leadingIcon = { Icon(Icons.Filled.Description, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        menuOpen = false
                                        val p = ported
                                        if (p == null) actions.onToast(locale.str(R.string.lib_artifact_missing))
                                        else shareGameLog(p)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.lib_pin_shortcut)) },
                                    leadingIcon = { Icon(Icons.Filled.Home, null, Modifier.size(18.dp)) },
                                    onClick = { menuOpen = false; actions.onSendToDesktop(e) },
                                )
                                if (!e.isImported && (packOnCard != null || cardDirs.isNotEmpty())) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(if (packOnCard != null) R.string.lib_pack_move_back else R.string.lib_pack_move_to_card)) },
                                        leadingIcon = { Icon(Icons.Filled.SdCard, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; askMove() },
                                    )
                                }
                                if (e.exportable) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_pack_export_action)) },
                                        leadingIcon = { Icon(Icons.Filled.FolderOpen, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; askExport() },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_apk_export_action)) },
                                        leadingIcon = { Icon(Icons.Filled.Android, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; askExportApk() },
                                    )
                                }
                                if (detailState.hasFixPackage && onExportGamespec != null) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_export_fix_package)) },
                                        leadingIcon = { Icon(Icons.Filled.IosShare, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; exportFixConfirm = true },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.lib_rebuild_runtime_action)) },
                                    leadingIcon = { Icon(Icons.Filled.Build, null, Modifier.size(18.dp)) },
                                    onClick = {
                                        menuOpen = false
                                        val p = ported
                                        if (p == null) actions.onToast(locale.str(R.string.lib_artifact_missing))
                                        else actions.onRunRebuild(p.pack, e.label)
                                    },
                                )
                                if (!cacheLocked && !e.isImported) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_remove_cache_action)) },
                                        leadingIcon = { Icon(Icons.Filled.CleaningServices, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; askRemoval(Removal.CACHE) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.lib_delete_saves), color = NxPalette.Danger) },
                                    leadingIcon = { Icon(Icons.Filled.DeleteForever, null, Modifier.size(18.dp), tint = NxPalette.Danger) },
                                    onClick = { menuOpen = false; pendingDelete = true },
                                )
                                if (e.isImported) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_forget_action), color = NxPalette.Danger) },
                                        leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = NxPalette.Danger) },
                                        onClick = { menuOpen = false; askRemoval(Removal.FORGET) },
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_remove_action), color = NxPalette.Danger) },
                                        leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = NxPalette.Danger) },
                                        onClick = { menuOpen = false; askRemoval(Removal.DELETE) },
                                    )
                                }
                            } else if (e.isImported) {
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.lib_forget_action), color = NxPalette.Danger) },
                                    leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = NxPalette.Danger) },
                                    onClick = { menuOpen = false; askRemoval(Removal.FORGET) },
                                )
                            } else {
                                if (!cacheLocked) {
                                    DropdownMenuItem(
                                        text = { Text(locale.str(R.string.lib_remove_cache_action)) },
                                        leadingIcon = { Icon(Icons.Filled.CleaningServices, null, Modifier.size(18.dp)) },
                                        onClick = { menuOpen = false; askRemoval(Removal.CACHE) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(locale.str(R.string.lib_remove_action), color = NxPalette.Danger) },
                                    leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = NxPalette.Danger) },
                                    onClick = { menuOpen = false; askRemoval(Removal.DELETE) },
                                )
                            }
                        }
                    }
                }
                }
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 18.dp)) {
                DetailTabStrip(
                    current = currentDetailTab,
                    labels = listOf(
                        stringResource(R.string.lib_tab_overview),
                        stringResource(R.string.lib_tab_run),
                        stringResource(R.string.lib_tab_saves),
                        stringResource(R.string.lib_tab_mods),
                    ),
                    shoulderHint = stringResource(R.string.lib_tab_shoulder_hint),
                    onChange = { tab = it.ordinal },
                )
                }
                // 每个分页有自己的滚动位置，切回来时还在原处
                val contentScroll = when (currentDetailTab) {
                    DetailTab.OVERVIEW -> overviewScroll
                    DetailTab.RUN -> runScroll
                    DetailTab.SAVES -> savesScroll
                    DetailTab.MODS -> modsScroll
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(contentScroll)
                        // 底部多留一截：右下角那个入口占着的地方，滚到最后一项时不被它压住
                        .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 90.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (currentDetailTab) {
                        DetailTab.OVERVIEW -> {
                          // Switch One: el chequeo de compatibilidad — la chapita del detalle:
                          // si este juego va a correr en este teléfono.
                          CompatCard(compat, modifier = Modifier.fillMaxWidth())
                          // Fase 2: el diagnóstico de capacidades del teléfono contra
                          // lo que pide este juego (debajo del chequeo de siempre).
                          DeviceCheckCard(deviceCheck, modifier = Modifier.fillMaxWidth())
                          // Sonda Vulkan (Prioridad 2, UI): lo que la sonda comprobó de
                          // verdad en este teléfono (versión de Vulkan, GPU, controlador
                          // y funciones), lo que quedó sin comprobar y por qué se
                          // recomienda esta configuración. Reusa la tarjeta de arriba y
                          // sus textos: esto solo explica, no es otra pantalla de
                          // compatibilidad.
                          ProbeSection(deviceCaps, deviceCheck, cacheDriverLabel, ported?.graphics.orEmpty(),
                              turnipPath = turnipProbePath, turnipLabel = turnipProbeLabel,
                              turnipProbe = turnipProbe, onProbeTurnip = onProbeTurnip)
                          // Fase 2 de "Fases 1 a 10": la memoria de ahora
                          // mismo (RAM libre, espacio, cachés) y la
                          // recomendación de preajuste con su razón, junto
                          // al chequeo de compatibilidad. Aceptarla cambia
                          // solo el perfil de este juego; descartarla la
                          // esconde hasta cambiar de preajuste o de juego.
                          MemorySection(memorySnapshot, memoryAdvice,
                              hasPack = ported != null,
                              dismissed = memoryAdviceDismissed,
                              onDismiss = { memoryAdviceDismissed = true },
                              onApplyPreset = onSelectPreset,
                              onClearCache = onClearShaderCache)
                          // Fase 3 de "Fases 1 a 10": el selector automático
                          // de configuración: la decisión y la razón, junto
                          // al chequeo y a la memoria. Aplicarla pone el
                          // preajuste recomendado; no aplicarla no cambia
                          // nada (el preajuste se cambia a mano en Ejecutar).
                          SelectorSection(selectorDecision,
                              currentPreset = detailState.gameProfile?.preset,
                              onApplyPreset = onSelectPreset)
                          // Ítem 4 de rendimiento: frame pacing y escalado
                          // de este juego (la escala mínima de render y la
                          // súper resolución SGSR). La recomendación es la
                          // del selector de arriba; aplicarla pone la escala
                          // y la SGSR, y el límite de FPS del perfil. El
                          // límite de FPS no se escribe aquí: es del perfil
                          // técnico y se cambia por su camino.
                          PacingSection(choice = pacingChoice,
                              recommendation = selectorDecision,
                              profileFpsLimit = detailState.gameProfile?.fpsLimit,
                              onChoiceChange = applyPacingChoice,
                              onFpsLimitChange = { fps ->
                                  detailState.gameProfile?.let { profile ->
                                      onUpdateProfile(profile.copy(fpsLimit = fps))
                                  }
                              },
                              onApplyRecommendation = { recommended ->
                                  detailState.gameProfile?.let { profile ->
                                      onUpdateProfile(profile.copy(
                                          fpsLimit = selectorDecision.fpsLimit))
                                  }
                                  applyPacingChoice(recommended)
                              })
                          // Fase 6 de "Fases 1 a 10": las recomendaciones
                          // por dispositivo: la decisión del selector
                          // afinada para ESTE teléfono, solo cuando el
                          // historial local la respalda, con su razón y su
                          // respaldo. Sin historial no se muestra nada.
                          // Aplicarla pone el preajuste afinado; no
                          // aplicarla no cambia nada.
                          DeviceRecSection(deviceRecResult,
                              currentPreset = detailState.gameProfile?.preset,
                              onApplyPreset = onSelectPreset)
                          // Fase 7 de "Fases 1 a 10", Parte A: la
                          // actualización de perfiles: la versión actual y
                          // la anterior, cuándo se revisó, las fuentes y
                          // la vuelta atrás. Solo metadatos: una
                          // actualización nunca descarga juegos, claves
                          // ni archivos del runtime.
                          ProfileUpdateSection(detailState.profileUpdate,
                              onCheck = onCheckProfileUpdate,
                              onRollback = onRollbackProfileIndex)
                          // Fase 7 de "Fases 1 a 10", Parte B: la
                          // búsqueda de traducciones y mods de este juego:
                          // las fuentes permitidas, el aviso pendiente, el
                          // elemento aceptado, los últimos resultados con
                          // su verificación y el historial. Nada se
                          // descarga sin aceptación y nada se instala sin
                          // verificar.
                          ModSearchSection(detailState,
                              titleId = titleId,
                              gameVersion = detailState.gameProfile?.gameVersion ?: "",
                              onAccept = onAcceptModSearchResult,
                              onDismissNotice = onDismissModSearchNotice,
                              onInstallFromFile = { result ->
                                  onRequest(PickerRequest(PickerMode.FILE, setOf("zip"), File("/storage"),
                                      locale.str(R.string.modsearch_install_from_file),
                                      onPicked = { f -> onInstallModSearchResult(result, f) }))
                              },
                              onUninstall = onUninstallModSearchResult,
                              onRestoreOriginal = onRestoreModSearchOriginal,
                              onClearHistory = onClearModSearchHistory)
                          // Fase 4 de "Fases 1 a 10": la base local de
                          // compatibilidad: el último resultado registrado
                          // de este juego en este teléfono, con la
                          // configuración usada y el tiempo de arranque, y
                          // la recomendación de la última configuración que
                          // funcionó (la del perfil en vivo, no una foto
                          // vieja). El resultado es el último registrado,
                          // no una promesa.
                          CompatDbSection(detailState.compatDb,
                              lastWorking = detailState.gameProfile?.lastWorking,
                              onRestoreLastWorking = onRestoreLastWorking,
                              onToggleIssue = onToggleGraphicsIssue,
                              onClear = onClearCompatDb)
                          // Fase 1: el perfil pide intentar con Vulkan 1.1 aunque el
                          // chequeo diga que no corre (el veredicto no cambia: es
                          // la elección del jugador, no una promesa).
                          if (detailState.gameProfile?.vulkan11Fallback == true &&
                              compat.verdict == CompatibilityCheck.Verdict.NO) {
                              Hint(locale.str(R.string.game_profile_vulkan11_note), size = 11.sp)
                          }
                          Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                          ) {
                            e.sourcePath?.let {
                                Hint(it, size = 11.sp)
                                if (e.source == null) Hint(locale.str(R.string.lib_source_missing), size = 11.sp)
                            }
                            e.work?.let { Hint(locale.str(R.string.lib_work_dir, it.absolutePath), size = 11.sp) }
                            when {
                                status == GameStatus.PORTING -> {
                                    Hint(locale.str(R.string.lib_porting_see_builds))
                                    Spacer(Modifier.height(6.dp))
                                    CapsuleButton(locale.str(R.string.lib_view_builds), {
                                        lib.buildsTarget = e.source ?: port.gameFile.takeIf { port.running }?.let { File(it) }
                                        onClose()
                                        onGoBuilds()
                                    }, modifier = Modifier.fillMaxWidth())
                                }
                                status == GameStatus.DONE -> {
                                    if (e.isImported) Hint(locale.str(R.string.lib_pack_imported_hint), size = 11.sp)
                                    if (ported == null) {
                                        Hint(locale.str(R.string.lib_artifact_missing_state))
                                    } else {
                                        Hint(locale.str(R.string.builds_artifact_path, ported.pack.absolutePath), size = 11.sp)
                                    }
                                }
                                else -> {
                                    if (e.isImported && ported == null) {
                                        Hint(locale.str(R.string.lib_pack_imported_unreachable), size = 11.sp)
                                    } else {
                                        Hint(if (e.work != null && e.pack == null) locale.str(R.string.lib_residual_hint)
                                             else locale.str(R.string.lib_needs_build_hint))
                                    }
                                }
                            }
                          }
                        }
                        DetailTab.RUN -> {
                            // Fase 1: el perfil técnico de este juego (por Title ID),
                            // encima de las opciones de ejecución de siempre. Sin
                            // paquete todavía, el perfil igual se guarda y se aplica
                            // al portar (la nota lo dice en la sección).
                            detailState.gameProfile?.let { profile ->
                                GameProfileSection(profile, detailState.profileApplyFailed,
                                    onSelectPreset, onUpdateProfile,
                                    onRestoreRecommended, onRestoreLastWorking, onMarkWorking,
                                    onSaveQuality, onSaveExperimental,
                                    onRestoreQuality, onRestoreExperimental,
                                    onDiscardQuality, onDiscardExperimental,
                                    hasPack = ported != null)
                            }
                            // Fase 1 de "Fases 1 a 10": la caché de
                            // sombreadores de este juego (tamaño, estado,
                            // limpiar solo esta, reconstruir jugando),
                            // entre el perfil técnico y el arranque seguro.
                            // Ítem 2 de rendimiento (chicas): el estado
                            // del precalentamiento, de lo que ya hay (el
                            // modo de sombreadores del perfil, el estado
                            // de la caché y si el paquete trae datos de
                            // precalentamiento); sin paquete no hay nada.
                            val precacheStatus = remember(detailState.gameProfile?.shaderMode,
                                detailState.shaderCache?.status, ported?.pack) {
                                if (ported == null) null else precacheStatusFor(
                                    shaderMode = detailState.gameProfile?.shaderMode
                                        ?: ShaderMode.ON_DEMAND,
                                    cacheStatus = detailState.shaderCache?.status,
                                    warmupDataPresent = ShaderPrecacheFiles.hasWarmupData(ported.pack),
                                )
                            }
                            ShaderCacheSection(detailState.shaderCache,
                                detailState.shaderCacheClearFailed,
                                hasPack = ported != null,
                                onClear = onClearShaderCache,
                                onRebuild = {
                                    // La limpieza es síncrona: cuando se
                                    // arranca el juego, el archivo viejo ya
                                    // no está y el host reconstruye la caché.
                                    onClearShaderCache()
                                    actions.onRunByTitleId(titleId)
                                },
                                precacheStatus = precacheStatus)
                            // Fase 3: arranque seguro (modo seguro, deshacer la
                            // recuperación, informe de diagnóstico), debajo del
                            // perfil técnico.
                            SafeBootSection(detailState.bootLedger, bootReportText,
                                hasPack = ported != null,
                                onSafeMode = {
                                    onPrepareSafeMode()
                                    actions.onRunByTitleId(titleId)
                                },
                                onUndoRecovery = onUndoRecovery)
                            // Fase 5 de "Fases 1 a 10": la prueba automática
                            // de compatibilidad: arranca el juego una vez y
                            // observa el arranque (primera imagen, tiempo,
                            // sombreadores, memoria), sin tocar los
                            // controles ni jugar. El informe es el mismo
                            // para los tres preajustes, para compararlos.
                            CompatTestSection(detailState.compatTest,
                                detailState.compatTestReports,
                                hasPack = ported != null,
                                hasProfile = detailState.gameProfile != null,
                                onStart = {
                                    onStartCompatTest(deviceCaps.glRenderer,
                                        memorySnapshot.availRamBytes,
                                        detailState.shaderCache?.sizeBytes ?: 0L)
                                    actions.onRunByTitleId(titleId)
                                },
                                onCancel = onCancelCompatTest,
                                onClear = onClearCompatTestReports)
                            // Jugar sin portear (Fase 3): el perfil automático — lo que la encuesta adivinó, el primer
                            // arranque que el jugador reporta, el reintento con otro ajuste y exportar el perfil. Solo
                            // para un juego con perfil provisional (status experimental); un juego con perfil no lo necesita.
                            if (ported?.status == "experimental" && profileDirPath != null) {
                                AutoProfileSection(
                                    summary = autoProfileSummary,
                                    lastAttempt = detailState.autoProfileLastAttempt,
                                    plan = detailState.autoProfilePlan,
                                    retryError = detailState.autoProfileRetryError,
                                    exportPath = detailState.autoProfileExportPath,
                                    exportFailed = detailState.autoProfileExportFailed,
                                    onRecordAttempt = { result ->
                                        onRecordAttempt(profileDirPath, result, runLogPath, lib.configOf(e).aliasHeadroom)
                                    },
                                    onRetry = { onRetryProfile(profileDirPath, runLogPath, lib.configOf(e).aliasHeadroom) },
                                    onExport = {
                                        onExportProfile(profileDirPath,
                                            File(SaveShare.packagesDir(context), "$titleId-profile.zip").absolutePath)
                                    },
                                    onPortAgain = { headroomGb ->
                                        if (headroomGb != null) lib.setConfig(e, lib.configOf(e).copy(aliasHeadroom = headroomGb))
                                        actions.onToast(locale.str(R.string.autoprofile_port_again_hint))
                                        onGoBuilds()
                                    },
                                    onShareExport = { path -> shareAutoProfileExport(path) },
                                )
                            }
                            // Fase 8 de "Fases 1 a 10": el informe de
                            // compatibilidad: el último resultado
                            // registrado de este juego (arranque, base
                            // local, pruebas, configuración, teléfono,
                            // caché, memoria y mods), para revisar,
                            // guardar y compartir. No se envía solo.
                            CompatReportSection(
                                reportText = compatReportText,
                                includeMods = detailState.compatReportIncludeMods,
                                includeLogs = detailState.compatReportIncludeLogs,
                                savedPath = detailState.compatReportSavedPath,
                                saveFailed = detailState.compatReportSaveFailed,
                                onSetIncludeMods = onSetCompatReportIncludeMods,
                                onSetIncludeLogs = onSetCompatReportIncludeLogs,
                                onSave = onSaveCompatReport,
                                onDismissSaved = onDismissCompatReportSaved)
                            // Fase 9 de "Fases 1 a 10": controles y mando:
                            // el diseño táctil de este juego, el mando
                            // Bluetooth y el importar/exportar del perfil
                            // de controles, junto al informe de la Fase 8.
                            detailState.gameProfile?.let { profile ->
                                ControlsSection(profile,
                                    hasPack = ported != null,
                                    exportSavedPath = detailState.controlExportSavedPath,
                                    exportFailed = detailState.controlExportFailed,
                                    importStatus = detailState.controlImportStatus,
                                    onUpdateProfile = onUpdateProfile,
                                    onExport = onExportControlProfile,
                                    onImport = onImportControlProfile,
                                    onDismissExportSaved = onDismissControlExportSaved,
                                    onDismissImportStatus = onDismissControlImportStatus,
                                    onRequest = onRequest)
                            }
                            // Fase 10 de "Fases 1 a 10": audio y estabilidad:
                            // el volumen de este juego, los ajustes del
                            // renderizador que el host sí expone, y el
                            // registro de errores de audio, junto a los
                            // controles de la Fase 9.
                            detailState.gameProfile?.let { profile ->
                                AudioSection(profile,
                                    errors = detailState.audioErrors,
                                    onUpdateProfile = onUpdateProfile,
                                    onClearErrors = onClearAudioErrors)
                            }
                            if (status == GameStatus.DONE && ported != null) {
                                RunOptions(installedDrivers, detailState.runOptions, detailState.runOptionsFailure,
                                    detailState.fpsTarget,
                                    onSelectLanguage, onSelectDriver, onSelectFpsTarget, onSelectReplay,
                                    onSelectMenuButton, onSelectMovieFast,
                                    detailState.runOptions?.externalDisplay ?: false, onSelectExternalDisplay)
                            } else {
                                Hint(locale.str(R.string.lib_run_options_unavailable), size = 11.sp)
                            }
                        }
                        DetailTab.SAVES -> {
                            if (ported != null) {
                                SaveRows(ported, e.label, saveRepository, saveIo, actions.onToast,
                                    showHeading = false)
                            } else {
                                Hint(locale.str(R.string.lib_saves_unavailable), size = 11.sp)
                            }
                        }
                        DetailTab.MODS -> {
                            if (titleId.isBlank()) {
                                Hint(locale.str(R.string.lib_mods_unavailable), size = 11.sp)
                            } else {
                                detailState.mods?.let { mods ->
                                    ModRows(mods,
                                        onSelect = onSelectMod,
                                        onImport = {
                                            onRequest(PickerRequest(PickerMode.FILE, setOf("zip"), File("/storage"),
                                                locale.str(R.string.lib_mods_import),
                                                onPicked = { f -> onImportMod(f) }))
                                        },
                                        onDelete = onDeleteMod)
                                }
                            }
                        }
                    }
                }
            }
            // 助手的入口：贴在面板自己的右下角，不拖（面板盖住了页面的那一角，入口得由面板带）
            Box(Modifier.align(Alignment.BottomEnd).padding(24.dp)) {
                if (agentVisible) {
                    AgentEntry(onClick = onOpenAgent)
                }
            }
        }
    }

    // 删除存档的确认框：写明后果（不可恢复），并指向导出入口
    if (pendingDelete) {
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            title = { Text(locale.str(R.string.lib_delete_confirm)) },
            text = { Text(locale.str(R.string.lib_delete_confirm_body), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = { pendingDelete = false; doDeleteSave() }) {
                    Text(locale.str(R.string.lib_delete_saves), color = NxPalette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = false }) { Text(locale.str(R.string.common_cancel)) }
            },
        )
    }

    // 搬移的确认框：写明后果（拔卡后不能玩、卸载会连同删掉它）
    moveTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text(locale.str(if (packOnCard != null) R.string.lib_pack_move_back_title else R.string.lib_pack_move_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        locale.str(if (packOnCard != null) R.string.lib_pack_move_back_text else R.string.lib_pack_move_text),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("· ${target.absolutePath}", style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = { doMove(target) }) {
                    Text(locale.str(R.string.lib_pack_move_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { moveTarget = null }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }

    // 多张卡：问搬到哪一张
    if (choosingVolume) {
        AlertDialog(
            onDismissRequest = { choosingVolume = false },
            title = { Text(locale.str(R.string.lib_pack_choose_volume_title)) },
            text = {
                Column {
                    cardDirs.forEach { (name, dir) ->
                        TextButton(
                            onClick = { choosingVolume = false; moveTarget = dir },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(name) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingVolume = false }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }

    removal?.let { req ->
        // 要删的东西，一样一行：数据包（带存档）、工作区、半成品包
        val items = req.plan.targets.map { t ->
            when (t.kind) {
                GameCleanup.Kind.PACK ->
                    if (packHasSaves) locale.str(R.string.lib_remove_item_pack_saves)
                    else locale.str(R.string.lib_remove_item_pack)
                GameCleanup.Kind.WORKSPACE -> locale.str(R.string.lib_remove_item_workspace)
                GameCleanup.Kind.PARTIAL -> locale.str(R.string.lib_remove_item_partial)
                GameCleanup.Kind.RUNTIME -> locale.str(R.string.lib_remove_item_runtime)
            }
        }
        AlertDialog(
            onDismissRequest = { removal = null },
            title = {
                Text(locale.str(when (req.kind) {
                    Removal.CACHE -> R.string.lib_remove_cache_confirm_title
                    Removal.FORGET -> R.string.lib_forget_confirm_title
                    else -> R.string.lib_remove_confirm_title
                }))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            req.kind == Removal.FORGET -> locale.str(R.string.lib_forget_what)
                            req.kind == Removal.CACHE && req.plan.workspaceInUse -> locale.str(R.string.lib_remove_cache_workspace_in_use)
                            req.kind == Removal.CACHE && items.isEmpty() -> locale.str(R.string.lib_remove_cache_nothing)
                            req.kind == Removal.CACHE && status == GameStatus.DONE -> locale.str(R.string.lib_remove_cache_what_done)
                            req.kind == Removal.CACHE -> locale.str(R.string.lib_remove_cache_what_failed)
                            items.isEmpty() -> locale.str(R.string.lib_remove_what_empty)
                            status == GameStatus.DONE -> locale.str(R.string.lib_remove_what_done)
                            else -> locale.str(R.string.lib_remove_what_failed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    items.forEach {
                        Text("· $it", style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // 移出导入的包：那个文件夹在哪，写清楚（文件留在原地）
                    if (req.kind == Removal.FORGET) {
                        e.imported?.let {
                            Text(locale.str(R.string.lib_forget_path, it.path),
                                 style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // 卡不在：卡上那份这次删不到，先说清楚
                    if (req.unreachable.isNotEmpty()) {
                        Text(locale.str(R.string.lib_remove_unreachable_card),
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                        req.unreachable.forEach {
                            Text("· ${it.absolutePath}", style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { doRemoval() }) {
                    Text(locale.str(when (req.kind) {
                        Removal.CACHE -> R.string.common_clear
                        Removal.FORGET -> R.string.lib_forget_confirm_action
                        else -> R.string.common_delete
                    }),
                         color = NxPalette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { removal = null }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }

    /** 导出用的卡片（同环境检查那套：scrim + 圆角卡）。整体限屏高 85%，内容区占满剩余空间并滚动，
     *  按钮钉在底部永远可见；宽度由调用方给（窄内容窄卡片）。 */
    @Composable
    fun ExportCard(title: String, maxWidth: Dp, onClose: () -> Unit,
                   content: @Composable () -> Unit, buttons: @Composable () -> Unit) {
        val maxCardHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
        Box(
            Modifier.fillMaxSize().background(Color(0xB30E0E0F)).clickable { onClose() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxWidth(0.9f).widthIn(max = maxWidth)
                    .heightIn(max = maxCardHeight)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    .background(NxPalette.Surface)
                    .clickable(enabled = false) {},
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                             modifier = Modifier.weight(1f))
                        QuietButton(locale.str(R.string.common_cancel), onClose)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { content() }
                    buttons()
                }
            }
        }
    }

    // 第一步：数据通道。三态：无线调试没开（去开）/ 未配对（通知收码）/ 就绪（下一步）。
    // 配好不自动走——「下一步」亮起，点了才进第二步
    if (apkPlan != null && apkStep == 0) {
        ExportCard(
            title = locale.str(R.string.lib_apk_channel_title),
            maxWidth = 320.dp,
            onClose = { closeApkDialogs() },
            content = {
                Text(locale.str(R.string.lib_apk_channel_body),
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
                // 状态行 + 手动「刷新」（点了就重查；配对在跑时刷新不起作用）
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val st = AdbPairing.state) {
                        is AdbPairing.State.Working -> Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(st.step, style = MaterialTheme.typography.bodySmall)
                        }
                        is AdbPairing.State.Waiting -> Text(
                            locale.str(if (st.pairPort != null) R.string.phantom_waiting_port else R.string.phantom_waiting,
                                st.pairPort ?: 0),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        is AdbPairing.State.Failed -> Text(st.message,
                            style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
                        else -> when (apkChannel) {
                            ChannelState.OFF -> Text(locale.str(R.string.lib_apk_channel_off),
                                style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
                            ChannelState.UNPAIRED -> Text(locale.str(R.string.lib_apk_channel_unpaired),
                                style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
                            ChannelState.READY -> Text(locale.str(R.string.lib_apk_channel_ready),
                                style = MaterialTheme.typography.bodySmall, color = NxPalette.Ready)
                            null -> Text(locale.str(R.string.lib_apk_check_channel),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    QuietButton(locale.str(R.string.lib_apk_refresh), onClick = { apkProbe++ })
                }
                // 重新配对只弹收码通知（码输进通知里）：这里不再摆手输表单，只提醒通知权限
                if (AdbPairing.state is AdbPairing.State.Waiting &&
                    !remember { AdbPairing.prepareNotifications(context) }) {
                    Text(locale.str(R.string.phantom_notifications_off),
                         style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
                }
            },
            buttons = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // 重新配对：弹收码通知，同时跳到无线调试页去拿码
                    QuietButton(locale.str(R.string.lib_apk_repair), onClick = { startPairing() },
                        enabled = AdbPairing.state !is AdbPairing.State.Working)
                    when (apkChannel) {
                        null -> CapsuleButton(locale.str(R.string.lib_apk_check_channel), onClick = {}, enabled = false)
                        ChannelState.OFF -> CapsuleButton(locale.str(R.string.lib_apk_open_wireless),
                            onClick = { AdbPairing.openDeveloperOptions(context) })
                        ChannelState.UNPAIRED -> CapsuleButton(locale.str(R.string.lib_apk_pair_first),
                            onClick = { startPairing() })
                        else -> CapsuleButton(locale.str(R.string.lib_apk_next), onClick = { apkStep = 1 })
                    }
                }
            },
        )
    }

    // 第二步：构建确认（身份预填，数据多大写明）。「安装」点了才开工
    if (apkPlan != null && apkStep == 1) {
        val plan = apkPlan ?: return
        ExportCard(
            title = locale.str(R.string.lib_apk_export_title),
            maxWidth = 400.dp,
            onClose = { closeApkDialogs() },
            content = {
                Text(
                    when {
                        plan.packBytes == null || plan.romfsBytes == null ->
                            locale.str(R.string.lib_apk_export_statting)
                        else -> locale.str(R.string.lib_apk_export_data,
                            GameApkExport.sizeText(plan.packBytes), GameApkExport.sizeText(plan.romfsBytes))
                    },
                    style = MaterialTheme.typography.bodyMedium)
                // 抽屉里选的语言与驱动原样带上（就写在数据包的 env 里）
                detailState.runOptions?.let { opt ->
                    val lang = opt.language ?: ""
                    val drv = opt.driver?.substringAfterLast('/') ?: ""
                    if (lang.isNotEmpty() || drv.isNotEmpty()) {
                        Text(locale.str(R.string.lib_apk_export_carries, lang, drv),
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedTextField(apkPackage, { apkPackage = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(locale.str(R.string.lib_apk_field_package)) })
                // 版本（显示用）与作者/邮箱一行两列：卡片矮一截，视线也顺
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(apkVersion, { apkVersion = it.trim() }, Modifier.weight(1f), singleLine = true,
                        label = { Text(locale.str(R.string.lib_apk_field_version)) })
                    OutlinedTextField(apkAuthor, { apkAuthor = it }, Modifier.weight(1f), singleLine = true,
                        label = { Text(locale.str(R.string.lib_apk_field_author)) })
                }
                OutlinedTextField(apkEmail, { apkEmail = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(locale.str(R.string.lib_apk_field_email)) })
                // 这个版本号导出用过：提醒一句（覆盖装没问题，玩家可能想换个号区分）
                if (apkVersion.isNotBlank() && apkVersion in apkMetaStore.usedVersions(e.titleId)) {
                    Text(locale.str(R.string.lib_apk_version_used),
                         style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
                }
            },
            buttons = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    QuietButton(locale.str(R.string.common_cancel), onClick = { apkStep = 0 })
                    CapsuleButton(locale.str(R.string.lib_apk_export_confirm),
                        onClick = { doExportApk() }, enabled = apkPackage.isNotBlank())
                }
            },
        )
    }

    // 导出之后：装上了没有、数据到了没有（两件事各自能成，各自能败）
    exportState.result?.let { r ->
        AlertDialog(
            onDismissRequest = { if (!exportState.running) exportState.clear() },
            title = { Text(locale.str(when {
                r.ok -> R.string.lib_apk_export_done_title
                r.failure == "install_failed" -> R.string.lib_apk_install_failed_title
                r.failure == "move_failed" -> R.string.lib_apk_move_failed_title
                else -> R.string.lib_apk_export_failed_title
            })) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (r.ok) {
                        Text(locale.str(R.string.lib_apk_export_done), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val why = r.detail?.trim()?.lineSequence()?.lastOrNull().orEmpty()
                        when (r.failure) {
                            "install_failed" -> Text(locale.str(R.string.lib_apk_export_err_install, why),
                                 style = MaterialTheme.typography.bodyMedium)
                            "move_failed" -> Text(locale.str(R.string.lib_apk_export_err_move),
                                 style = MaterialTheme.typography.bodyMedium)
                            else -> Text(locale.str(R.string.lib_apk_export_failed, apkFailureText(r.failure)),
                                 style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                when {
                    r.ok -> TextButton(onClick = { exportState.clear() }) {
                        Text(locale.str(R.string.common_ok))
                    }
                    r.failure == "move_failed" ->
                        TextButton(onClick = { moveAgain() }, enabled = !exportState.running) {
                            Text(locale.str(R.string.lib_apk_move_again))
                        }
                    else -> TextButton(onClick = { exportState.clear() }) {
                        // 安装失败：没有「搬数据」可给（游戏没装上），关掉就好
                        Text(locale.str(R.string.lib_apk_close))
                    }
                }
            },
            dismissButton = {
                // 只给会重试的失败留取消；其余一个「关闭」就够，别摆两个一样的按钮
                if (r.failure == "move_failed") {
                    TextButton(onClick = { exportState.clear() }) { Text(locale.str(R.string.lib_apk_close)) }
                }
            },
        )
    }

    // 全屏遮罩：搬移/删除/导出进行中挡住整个屏幕——这些动作要一分钟上下，不能让人乱点
    if (moving || removing || exporting || exportState.running) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xCC0E0E0F))
                .clickable(enabled = false) {},   // 吃掉所有点击：下面那些按钮都按不到
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (exportState.running) {
                    // 导出跑在前台服务里：构建（没有进度可言）、安装与搬运（按已送的字节走）
                    val p = exportState.progress
                    if (p != null && p.stage != GameApkExport.Stage.BUILD) {
                        LinearProgressIndicator(
                            progress = { p.fraction },
                            modifier = Modifier.width(220.dp),
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                    Text(locale.str(when (p?.stage) {
                        GameApkExport.Stage.INSTALL -> R.string.lib_apk_export_stage_install
                        GameApkExport.Stage.MOVE -> R.string.lib_apk_export_stage_move
                        else -> R.string.lib_apk_export_stage_build
                    }),
                         style = MaterialTheme.typography.bodyMedium)
                    if (p != null && p.stage == GameApkExport.Stage.MOVE) {
                        Text(locale.str(R.string.lib_apk_export_stage_move_hint),
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (exporting) {
                    val p = exportProgress
                    if (p != null) {
                        LinearProgressIndicator(
                            progress = { p.fraction },
                            modifier = Modifier.width(220.dp),
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                    Text(locale.str(R.string.lib_pack_export_working),
                         style = MaterialTheme.typography.bodyMedium)
                    p?.let {
                        Text(locale.str(R.string.lib_pack_export_progress,
                                        sizeText(it.bytes), sizeText(it.totalBytes)),
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (moving) {
                    val p = moveProgress
                    if (p != null) {
                        LinearProgressIndicator(
                            progress = { p.fraction },
                            modifier = Modifier.width(220.dp),
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                    Text(locale.str(R.string.lib_pack_moving),
                         style = MaterialTheme.typography.bodyMedium)
                    // 已搬多少 / 一共多少
                    p?.let {
                        Text(locale.str(R.string.lib_pack_move_progress,
                                        sizeText(it.bytes), sizeText(it.totalBytes)),
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    CircularProgressIndicator()
                    Text(locale.str(R.string.lib_cleanup_working),
                         style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** 删不了的时候说清楚为什么 */
private fun removeBlockedText(outcome: GameCleanup.Outcome): Int = when (outcome) {
    GameCleanup.Outcome.BUSY_PORTING -> R.string.lib_remove_busy_porting
    GameCleanup.Outcome.BUSY_RUNNING -> R.string.lib_remove_busy_running
    GameCleanup.Outcome.BUSY_MOVING -> R.string.lib_pack_busy_moving
    else -> R.string.lib_remove_failed
}

/**
 * Fase 1: el perfil técnico de este juego (pestaña Ejecutar, encima de las
 * opciones de siempre). Cada cambio se guarda para este juego (por Title ID) y
 * se aplica a su paquete; otro juego no se entera. Sin paquete todavía, los
 * valores quedan guardados y se aplican al portar.
 */
@Composable
private fun GameProfileSection(
    profile: GameTechnicalProfile,
    applyFailed: Boolean,
    onSelectPreset: (GameProfilePreset) -> Unit,
    onUpdateProfile: (GameTechnicalProfile) -> Unit,
    onRestoreRecommended: () -> Unit,
    onRestoreLastWorking: () -> Unit,
    onMarkWorking: () -> Unit,
    onSaveQuality: () -> Unit,
    onSaveExperimental: () -> Unit,
    onRestoreQuality: () -> Unit,
    onRestoreExperimental: () -> Unit,
    onDiscardQuality: () -> Unit,
    onDiscardExperimental: () -> Unit,
    hasPack: Boolean,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.game_profile_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        PickRow(locale.str(R.string.game_profile_preset),
            listOf(
                GameProfilePreset.COMPATIBILITY.name to locale.str(R.string.game_profile_preset_compatibility),
                GameProfilePreset.BALANCED.name to locale.str(R.string.game_profile_preset_balanced),
                GameProfilePreset.QUALITY.name to locale.str(R.string.game_profile_preset_quality),
            ),
            profile.preset.name,
            onSelect = { v ->
                onSelectPreset(when (v) {
                    GameProfilePreset.BALANCED.name -> GameProfilePreset.BALANCED
                    GameProfilePreset.QUALITY.name -> GameProfilePreset.QUALITY
                    else -> GameProfilePreset.COMPATIBILITY
                })
            },
            fallback = locale.str(R.string.game_profile_preset_compatibility),
            hint = locale.str(R.string.game_profile_preset_hint))
        PickRow(locale.str(R.string.game_profile_resolution),
            listOf(
                ResolutionScale.OFF.name to locale.str(R.string.game_profile_resolution_off),
                ResolutionScale.LOW.name to locale.str(R.string.game_profile_resolution_low),
                ResolutionScale.MEDIUM.name to locale.str(R.string.game_profile_resolution_medium),
                ResolutionScale.HIGH.name to locale.str(R.string.game_profile_resolution_high),
            ),
            profile.resolutionScale.name,
            onSelect = { v ->
                onUpdateProfile(profile.copy(resolutionScale = when (v) {
                    ResolutionScale.OFF.name -> ResolutionScale.OFF
                    ResolutionScale.MEDIUM.name -> ResolutionScale.MEDIUM
                    ResolutionScale.HIGH.name -> ResolutionScale.HIGH
                    else -> ResolutionScale.LOW
                }))
            },
            fallback = locale.str(R.string.game_profile_resolution_low),
            hint = locale.str(R.string.game_profile_resolution_hint))
        PickRow(locale.str(R.string.game_profile_fps_limit),
            listOf("0" to locale.str(R.string.lib_fps_target_game), "60" to "60", "30" to "30"),
            profile.fpsLimit.toString(),
            onSelect = { v -> onUpdateProfile(profile.copy(fpsLimit = v.toIntOrNull() ?: 30)) },
            fallback = locale.str(R.string.lib_fps_target_game),
            hint = locale.str(R.string.lib_fps_target_hint))
        PickRow(locale.str(R.string.game_profile_presentation),
            listOf(
                PresentationMode.FIT.name to locale.str(R.string.game_profile_presentation_fit),
                PresentationMode.FILL.name to locale.str(R.string.game_profile_presentation_fill),
            ),
            profile.presentationMode.name,
            onSelect = { v ->
                onUpdateProfile(profile.copy(presentationMode =
                    if (v == PresentationMode.FILL.name) PresentationMode.FILL else PresentationMode.FIT))
            },
            fallback = locale.str(R.string.game_profile_presentation_fit),
            hint = locale.str(R.string.game_profile_presentation_hint))
        PickRow(locale.str(R.string.game_profile_shader_mode),
            listOf(
                ShaderMode.FOLLOW.name to locale.str(R.string.game_profile_shader_follow),
                ShaderMode.PRELOAD.name to locale.str(R.string.game_profile_shader_preload),
                ShaderMode.ON_DEMAND.name to locale.str(R.string.game_profile_shader_on_demand),
            ),
            profile.shaderMode.name,
            onSelect = { v ->
                onUpdateProfile(profile.copy(shaderMode = when (v) {
                    ShaderMode.PRELOAD.name -> ShaderMode.PRELOAD
                    ShaderMode.ON_DEMAND.name -> ShaderMode.ON_DEMAND
                    else -> ShaderMode.FOLLOW
                }))
            },
            fallback = locale.str(R.string.game_profile_shader_follow),
            hint = locale.str(R.string.game_profile_shader_hint))
        SwitchRow(locale.str(R.string.game_profile_shader_cache), profile.shaderCache,
            note = locale.str(R.string.game_profile_shader_cache_hint),
            onChange = { onUpdateProfile(profile.copy(shaderCache = it)) })
        SwitchRow(locale.str(R.string.game_profile_vulkan11_fallback), profile.vulkan11Fallback,
            note = locale.str(R.string.game_profile_vulkan11_fallback_hint),
            onChange = { onUpdateProfile(profile.copy(vulkan11Fallback = it)) })
        SwitchRow(locale.str(R.string.game_profile_advanced), profile.advancedFeatures,
            note = locale.str(R.string.game_profile_advanced_hint),
            onChange = { onUpdateProfile(profile.copy(advancedFeatures = it)) })
        PickRow(locale.str(R.string.game_profile_touch),
            listOf(
                GameTechnicalProfile.TOUCH_AUTO to locale.str(R.string.game_profile_touch_auto),
                GameTechnicalProfile.TOUCH_ERGO to locale.str(R.string.game_profile_touch_ergo),
                GameTechnicalProfile.TOUCH_UNI2CELES to locale.str(R.string.game_profile_touch_uni2celes),
            ) + (GameTechnicalProfile.TOUCH_PACKS -
                setOf(GameTechnicalProfile.TOUCH_ERGO, GameTechnicalProfile.TOUCH_UNI2CELES))
                .sorted().map { it to it },
            profile.touchProfile,
            onSelect = { v ->
                onUpdateProfile(profile.copy(touchProfile =
                    if (GameTechnicalProfile.validTouchProfile(v)) v else GameTechnicalProfile.TOUCH_AUTO))
            },
            fallback = locale.str(R.string.game_profile_touch_auto),
            hint = locale.str(R.string.game_profile_touch_hint))
        if (profile.modifiedAt > 0) {
            Hint(locale.str(R.string.game_profile_modified,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(profile.modifiedAt))), size = 11.sp)
        } else {
            Hint(locale.str(R.string.game_profile_modified_never), size = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.game_profile_restore_recommended), onClick = onRestoreRecommended,
                modifier = Modifier.weight(1f))
            QuietButton(locale.str(R.string.game_profile_restore_last_working), onClick = onRestoreLastWorking,
                modifier = Modifier.weight(1f), enabled = profile.lastWorking != null)
        }
        QuietButton(locale.str(R.string.game_profile_mark_working), onClick = onMarkWorking,
            modifier = Modifier.fillMaxWidth())
        // Fase 3 de "Fases 1 a 10": la estable, la de Calidad y la
        // experimental se guardan aparte. Guardar la actual en un hueco no
        // toca los otros dos; volver a una guardada tampoco. La experimental
        // nunca sobrescribe la última que funcionó.
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.selector_save_quality), onClick = onSaveQuality,
                modifier = Modifier.weight(1f))
            QuietButton(locale.str(R.string.selector_save_experimental), onClick = onSaveExperimental,
                modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.selector_restore_quality), onClick = onRestoreQuality,
                modifier = Modifier.weight(1f), enabled = profile.quality != null)
            QuietButton(locale.str(R.string.selector_restore_experimental), onClick = onRestoreExperimental,
                modifier = Modifier.weight(1f), enabled = profile.experimental != null)
        }
        if (profile.quality != null || profile.experimental != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                QuietButton(locale.str(R.string.selector_discard_quality), onClick = onDiscardQuality,
                    modifier = Modifier.weight(1f), enabled = profile.quality != null)
                QuietButton(locale.str(R.string.selector_discard_experimental), onClick = onDiscardExperimental,
                    modifier = Modifier.weight(1f), enabled = profile.experimental != null)
            }
        }
        Hint(locale.str(R.string.selector_slots_hint), size = 11.sp)
        if (profile.lastWorking == null) Hint(locale.str(R.string.game_profile_no_last_working), size = 11.sp)
        if (applyFailed) Hint(locale.str(R.string.game_profile_apply_failed), size = 11.sp)
        if (!hasPack) Hint(locale.str(R.string.game_profile_no_pack), size = 11.sp)
        Hint(locale.str(R.string.game_profile_applied_hint), size = 11.sp)
    }
}

/** El texto de cada etapa de arranque (recursos `safeboot_stage_*`). */
private fun bootStageString(stage: BootStage): Int = when (stage) {
    BootStage.REQUESTED -> R.string.safeboot_stage_requested
    BootStage.RUNTIME -> R.string.safeboot_stage_runtime
    BootStage.SHADERS -> R.string.safeboot_stage_shaders
    BootStage.FIRST_IMAGE -> R.string.safeboot_stage_first_image
    BootStage.READY -> R.string.safeboot_stage_ready
}

/** El texto de cada resultado de arranque (recursos `safeboot_outcome_*`). */
private fun bootOutcomeString(outcome: BootOutcome): Int = when (outcome) {
    BootOutcome.UNKNOWN -> R.string.safeboot_outcome_unknown
    BootOutcome.OK -> R.string.safeboot_outcome_ok
    BootOutcome.CRASHED -> R.string.safeboot_outcome_crashed
    BootOutcome.STALLED -> R.string.safeboot_outcome_stalled
    BootOutcome.ABANDONED -> R.string.safeboot_outcome_abandoned
    BootOutcome.FAILED -> R.string.safeboot_outcome_failed
}

/** El texto de cada cambio de recuperación (recursos `safeboot_action_*`). */
private fun recoveryActionString(action: RecoveryAction): Int = when (action) {
    RecoveryAction.RESTORED_LAST_WORKING -> R.string.safeboot_action_restored
    RecoveryAction.SAFE_PRESET -> R.string.safeboot_action_preset
    RecoveryAction.LOWERED_RESOLUTION -> R.string.safeboot_action_resolution
    RecoveryAction.FPS_30 -> R.string.safeboot_action_fps
    RecoveryAction.FIT_PRESENTATION -> R.string.safeboot_action_presentation
    RecoveryAction.ON_DEMAND_SHADERS -> R.string.safeboot_action_shaders
    RecoveryAction.DISABLED_ADVANCED -> R.string.safeboot_action_advanced
    RecoveryAction.CLEARED_PIPELINE_CACHE -> R.string.safeboot_action_cache
}

@Composable
/**
 * La caché de sombreadores de este juego (Fase 1 de "Fases 1 a 10"): su
 * tamaño, su estado, limpiar solo esta y reconstruirla jugando. Sin
 * paquete todavía no hay nada que gestionar. "Reconstruir" limpia y
 * arranca el juego en el mismo toque: el host vuelve a crear la caché
 * mientras se juega.
 */
private fun ShaderCacheSection(
    info: ShaderCacheInfo?,
    clearFailed: Boolean,
    hasPack: Boolean,
    onClear: () -> Unit,
    onRebuild: () -> Unit,
    precacheStatus: ShaderPrecacheStatus? = null,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.shadercache_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.shadercache_hint), size = 11.sp)
        if (!hasPack) {
            Hint(locale.str(R.string.shadercache_no_pack), size = 11.sp)
        } else if (info == null) {
            Hint(locale.str(R.string.shadercache_checking), size = 11.sp)
        } else {
            when (info.status) {
                ShaderCacheStatus.MISSING ->
                    Hint(locale.str(R.string.shadercache_missing), size = 11.sp)
                ShaderCacheStatus.UNKNOWN ->
                    Hint(locale.str(R.string.shadercache_status_unknown), size = 11.sp)
                else -> {
                    Hint(locale.str(R.string.shadercache_size, formatCacheSize(info.sizeBytes)),
                        size = 11.sp)
                    Hint(locale.str(shaderCacheStatusString(info.status)), size = 11.sp)
                    info.key?.let { key ->
                        val driver = if (key.driverLabel == ShaderCacheKey.SYSTEM_DRIVER) {
                            locale.str(R.string.driver_system_default)
                        } else {
                            key.driverLabel
                        }
                        val preset = locale.str(when (key.preset) {
                            GameProfilePreset.COMPATIBILITY -> R.string.game_profile_preset_compatibility
                            GameProfilePreset.BALANCED -> R.string.game_profile_preset_balanced
                            GameProfilePreset.QUALITY -> R.string.game_profile_preset_quality
                        })
                        Hint(locale.str(R.string.shadercache_built_for,
                            listOf(key.gpuRenderer.ifBlank { "?" }, driver, preset)
                                .joinToString(" · ")), size = 11.sp)
                    }
                    if (info.lastModifiedAt > 0L) {
                        Hint(locale.str(R.string.shadercache_last_seen,
                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                                .format(Date(info.lastModifiedAt))), size = 11.sp)
                    }
                    if (info.tmpLeftover) {
                        Hint(locale.str(R.string.shadercache_tmp_note), size = 11.sp)
                    }
                }
            }
            // Ítem 2 de rendimiento (chicas): si el juego ya tiene el
            // calentamiento armado (el próximo arranque calienta lo que
            // dejó la primera partida), ya calentado (el host ya dejó
            // datos) o apagado (bajo demanda).
            precacheStatus?.let { Hint(locale.str(precacheStatusString(it)), size = 11.sp) }
            if (clearFailed) Hint(locale.str(R.string.shadercache_clear_failed), size = 11.sp)
            QuietButton(locale.str(R.string.shadercache_clear), onClick = onClear,
                modifier = Modifier.fillMaxWidth(),
                enabled = info.tmpLeftover ||
                    (info.status != ShaderCacheStatus.MISSING &&
                        info.status != ShaderCacheStatus.UNKNOWN))
            QuietButton(locale.str(R.string.shadercache_rebuild), onClick = onRebuild,
                modifier = Modifier.fillMaxWidth(), enabled = hasPack)
            Hint(locale.str(R.string.shadercache_rebuild_hint), size = 11.sp)
        }
    }
}

private fun shaderCacheStatusString(status: ShaderCacheStatus): Int = when (status) {
    ShaderCacheStatus.OK -> R.string.shadercache_status_ok
    ShaderCacheStatus.STALE_DEVICE -> R.string.shadercache_status_stale_device
    ShaderCacheStatus.STALE_PROFILE -> R.string.shadercache_status_stale_profile
    ShaderCacheStatus.CORRUPT -> R.string.shadercache_status_corrupt
    ShaderCacheStatus.LEGACY -> R.string.shadercache_status_legacy
    ShaderCacheStatus.MISSING -> R.string.shadercache_missing
    ShaderCacheStatus.UNKNOWN -> R.string.shadercache_status_unknown
}

private fun precacheStatusString(status: ShaderPrecacheStatus): Int = when (status) {
    ShaderPrecacheStatus.ARMED -> R.string.shadercache_precache_armed
    ShaderPrecacheStatus.WARMED -> R.string.shadercache_precache_warmed
    ShaderPrecacheStatus.OFF -> R.string.shadercache_precache_off
}

/**
 * La memoria (Fase 2 de "Fases 1 a 10"): la RAM libre y total, el espacio
 * libre y las cachés de los juegos, con la recomendación de preajuste y la
 * oferta de limpieza. Se muestra en la vista general, junto al chequeo de
 * compatibilidad, antes de arrancar el juego.
 *
 * La recomendación solo se aplica si el jugador la acepta (cambia solo el
 * perfil de ESTE juego, por el camino de siempre: `onApplyPreset`) y se
 * puede descartar. La limpieza es solo la caché de sombreadores de este
 * juego (la de la Fase 1) y siempre pide confirmación: nunca se borra
 * nada solo, nunca se tocan las partidas, el paquete de sombreadores, las
 * cachés de otros juegos ni los procesos de otras apps.
 */
@Composable
private fun MemorySection(
    snapshot: MemorySnapshot,
    advice: MemoryCheck.Advice,
    hasPack: Boolean,
    dismissed: Boolean,
    onDismiss: () -> Unit,
    onApplyPreset: (GameProfilePreset) -> Unit,
    onClearCache: () -> Unit,
) {
    val locale = LocalAppLocale.current
    var cleanupConfirm by remember { mutableStateOf(false) }
    if (cleanupConfirm) {
        AlertDialog(
            onDismissRequest = { cleanupConfirm = false },
            title = { Text(locale.str(R.string.memory_cleanup_confirm_title)) },
            text = {
                Text(locale.str(R.string.memory_cleanup_confirm,
                    formatCacheSize(advice.cleanupBytes)),
                    style = MaterialTheme.typography.bodyMedium)
            },
            confirmButton = {
                TextButton(onClick = {
                    cleanupConfirm = false
                    onClearCache()
                }) { Text(locale.str(R.string.memory_cleanup_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { cleanupConfirm = false }) {
                    Text(locale.str(R.string.memory_cleanup_cancel))
                }
            },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.memory_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.memory_hint), size = 11.sp)
        if (snapshot.totalRamBytes > 0L) {
            Hint(locale.str(R.string.memory_ram,
                formatCacheSize(snapshot.availRamBytes),
                formatCacheSize(snapshot.totalRamBytes)), size = 11.sp)
        } else {
            Hint(locale.str(R.string.memory_ram_unknown), size = 11.sp)
        }
        if (snapshot.lowMemory) Hint(locale.str(R.string.memory_low_memory), size = 11.sp)
        if (snapshot.freeSpaceBytes > 0L) {
            Hint(locale.str(R.string.memory_space,
                formatCacheSize(snapshot.freeSpaceBytes)), size = 11.sp)
        } else {
            Hint(locale.str(R.string.memory_space_unknown), size = 11.sp)
        }
        if (snapshot.thisGameCacheBytes > 0L) {
            Hint(locale.str(R.string.memory_cache_this_game,
                formatCacheSize(snapshot.thisGameCacheBytes)), size = 11.sp)
        } else {
            Hint(locale.str(R.string.memory_cache_this_game_none), size = 11.sp)
        }
        if (snapshot.totalCachesBytes > 0L) {
            Hint(locale.str(R.string.memory_cache_total,
                formatCacheSize(snapshot.totalCachesBytes)), size = 11.sp)
        } else {
            Hint(locale.str(R.string.memory_cache_total_none), size = 11.sp)
        }
        if (snapshot.tempBytes > 0L) Hint(locale.str(R.string.memory_tmp_note), size = 11.sp)
        if (advice.reasons.isEmpty()) {
            Hint(locale.str(R.string.memory_ok), size = 11.sp)
        }
        val recommended = advice.recommendedPreset
        if (recommended != null && !dismissed) {
            Text(locale.str(R.string.memory_recommend_title),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            advice.reasons.forEach { reason ->
                when (reason) {
                    MemoryCheck.Reason.LOW_FREE_RAM -> Hint(locale.str(
                        R.string.memory_recommend_reason_low_free_ram,
                        formatCacheSize(snapshot.availRamBytes)), size = 11.sp)
                    MemoryCheck.Reason.LOW_MEMORY_FLAG ->
                        Hint(locale.str(R.string.memory_low_memory), size = 11.sp)
                    MemoryCheck.Reason.LOW_TOTAL_RAM -> Hint(locale.str(
                        R.string.memory_recommend_reason_low_total_ram,
                        formatCacheSize(snapshot.totalRamBytes)), size = 11.sp)
                    MemoryCheck.Reason.LOW_SPACE -> Hint(locale.str(
                        R.string.memory_recommend_reason_low_space,
                        formatCacheSize(snapshot.freeSpaceBytes)), size = 11.sp)
                    // Las razones de limpieza no son razones de preajuste:
                    // la oferta de limpieza las dice en su propio renglón.
                    MemoryCheck.Reason.LARGE_CACHE,
                    MemoryCheck.Reason.LARGE_TOTAL_CACHES -> { }
                }
            }
            QuietButton(locale.str(R.string.memory_apply),
                onClick = { onApplyPreset(recommended) },
                modifier = Modifier.fillMaxWidth())
            QuietButton(locale.str(R.string.memory_dismiss),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth())
        }
        if (advice.suggestCleanup && hasPack) {
            Hint(locale.str(R.string.memory_cleanup_offer,
                formatCacheSize(advice.cleanupBytes)), size = 11.sp)
            QuietButton(locale.str(R.string.memory_cleanup_button),
                onClick = { cleanupConfirm = true },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * El selector automático de configuración (Fase 3 de "Fases 1 a 10"): la
 * decisión (preajuste, resolución, FPS, presentación, sombreadores,
 * avanzadas) y la razón, en la vista general. Solo recomienda: aplicar pone
 * el preajuste recomendado (sus valores son los del preajuste, como en la
 * pestaña Ejecutar) y no aplicarla no cambia nada: el jugador puede cambiar
 * el preajuste a mano cuando quiera.
 */
@Composable
private fun SelectorSection(
    decision: ConfigSelector.Decision,
    currentPreset: GameProfilePreset?,
    onApplyPreset: (GameProfilePreset) -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.selector_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.selector_hint), size = 11.sp)
        Hint(locale.str(R.string.selector_decision_preset,
            locale.str(selectorPresetString(decision.preset))), size = 11.sp)
        Hint(locale.str(R.string.selector_resolution,
            decision.resolutionPercent.toString()), size = 11.sp)
        Hint(locale.str(R.string.selector_fps,
            if (decision.fpsLimit == 0) locale.str(R.string.selector_fps_unlimited)
            else decision.fpsLimit.toString()), size = 11.sp)
        Hint(locale.str(R.string.selector_presentation,
            locale.str(selectorPresentationString(decision.presentation))), size = 11.sp)
        Hint(locale.str(if (decision.shaderCache) R.string.selector_shaders_on
            else R.string.selector_shaders_off), size = 11.sp)
        Hint(locale.str(if (decision.advancedFeatures) R.string.selector_advanced_on
            else R.string.selector_advanced_off), size = 11.sp)
        if (decision.reasons.isEmpty()) {
            Hint(locale.str(R.string.selector_no_pressure), size = 11.sp)
        } else {
            decision.reasons.forEach { reason ->
                Hint(locale.str(selectorReasonString(reason)), size = 11.sp)
            }
        }
        if (currentPreset == decision.preset) {
            Hint(locale.str(R.string.selector_applied), size = 11.sp)
        } else {
            if (currentPreset != null) {
                Hint(locale.str(R.string.selector_differs,
                    locale.str(selectorPresetString(currentPreset))), size = 11.sp)
            }
            QuietButton(locale.str(R.string.selector_apply),
                onClick = { onApplyPreset(decision.preset) },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/** El texto de cada preajuste (recursos `game_profile_preset_*`). */
private fun selectorPresetString(preset: GameProfilePreset): Int = when (preset) {
    GameProfilePreset.COMPATIBILITY -> R.string.game_profile_preset_compatibility
    GameProfilePreset.BALANCED -> R.string.game_profile_preset_balanced
    GameProfilePreset.QUALITY -> R.string.game_profile_preset_quality
}

/** El texto de cada presentación del selector (recursos `selector_presentation_*`). */
private fun selectorPresentationString(presentation: ConfigSelector.Presentation): Int = when (presentation) {
    ConfigSelector.Presentation.FIFO -> R.string.selector_presentation_fifo
    ConfigSelector.Presentation.MAILBOX -> R.string.selector_presentation_mailbox
    ConfigSelector.Presentation.IMMEDIATE -> R.string.selector_presentation_immediate
}

/** El texto de cada razón del selector (recursos `selector_reason_*`). */
private fun selectorReasonString(reason: ConfigSelector.Reason): Int = when (reason) {
    ConfigSelector.Reason.VULKAN_11 -> R.string.selector_reason_vulkan11
    ConfigSelector.Reason.UNKNOWN_VULKAN -> R.string.selector_reason_unknown_vulkan
    ConfigSelector.Reason.LOW_MEMORY -> R.string.selector_reason_low_memory
    ConfigSelector.Reason.BIG_SCREEN -> R.string.selector_reason_big_screen
    ConfigSelector.Reason.BOOT_FAILURES -> R.string.selector_reason_boot_failures
    ConfigSelector.Reason.UNKNOWN_GPU -> R.string.selector_reason_unknown_gpu
    ConfigSelector.Reason.CAPPED_BY_STABLE -> R.string.selector_reason_capped_stable
}

/** El texto de cada razón de recomendación por dispositivo (recursos `devrec_reason_*`). */
private fun deviceRecReasonString(reason: DeviceRecReason): Int = when (reason) {
    DeviceRecReason.GOOD_HISTORY -> R.string.devrec_reason_good_history
    DeviceRecReason.FAILED_ABOVE -> R.string.devrec_reason_failed_above
    DeviceRecReason.FLICKER -> R.string.devrec_reason_flicker
    DeviceRecReason.SHADER_CRASH -> R.string.devrec_reason_shader_crash
    DeviceRecReason.BLACK_SCREEN -> R.string.devrec_reason_black_screen
    DeviceRecReason.GOOD_BOOT -> R.string.devrec_reason_good_boot
}


/**
 * La sonda Vulkan (Prioridad 2, UI): lo que la sonda comprobó de verdad en
 * este teléfono, lo que quedó sin comprobar y por qué se recomienda esta
 * configuración para este juego.
 *
 * No es otra pantalla de compatibilidad: explica la tarjeta de arriba
 * ([DeviceCheckCard]) con los datos reales de [caps] (la versión de Vulkan
 * del sistema, la GPU, el controlador y las funciones de Vulkan) y el motivo
 * principal del veredicto. Lo sin comprobar se dice como tal ("todavía sin
 * comprobar"), distinto de lo que falta de verdad: sin sonda nativa, el
 * renderizado dinámico, el timeline, los imageless framebuffers, BC, ASTC y
 * ETC2 quedan sin comprobar, y eso por sí solo nunca significa "no
 * compatible". El nombre comercial del teléfono no decide nada: la
 * recomendación sale del chequeo y del selector. Solo informa: el botón de
 * ejecutar no lee esto.
 *
 * La línea de texturas es la predicción de [TextureTranscodePolicy] para
 * este juego con el controlador del sistema (la sonda solo mide ese
 * controlador): a dónde irían las texturas BC si el jugador prende el
 * interruptor al portar. Con otro controlador elegido (Turnip) no se muestra:
 * el host vuelve a decidir al arrancar con el controlador activo.
 */
@Composable
private fun ProbeSection(
    caps: DeviceCapabilities,
    result: DeviceCapabilityCheck.Result,
    driverLabel: String,
    gameGraphics: String = "",
    turnipPath: String? = null,
    turnipLabel: String = "",
    turnipProbe: TurnipProbeState? = null,
    onProbeTurnip: (() -> Unit)? = null,
) {
    val locale = LocalAppLocale.current
    // Las seis funciones de Vulkan que solo la sonda nativa comprueba.
    val featureLines = listOf(
        probeTriState(caps.dynamicRendering, R.string.devcap_probe_feat_dynrender),
        probeTriState(caps.timelineSemaphore, R.string.devcap_probe_feat_timeline),
        probeTriState(caps.imagelessFramebuffer, R.string.devcap_probe_feat_imageless),
        probeTriState(caps.bcCompression, R.string.devcap_probe_feat_bc),
        probeTriState(caps.astcCompression, R.string.devcap_probe_feat_astc),
        probeTriState(caps.etc2Compression, R.string.devcap_probe_feat_etc2),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.devcap_probe_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.devcap_probe_hint), size = 11.sp)
        if (caps.probedAt > 0L) {
            Hint(locale.str(R.string.devcap_probe_last_checked,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(caps.probedAt))),
                size = 11.sp)
        } else {
            Hint(locale.str(R.string.devcap_probe_never), size = 11.sp)
        }
        // Qué se comprobó: lo que la sonda de Kotlin lee siempre (sin JNI).
        Text(locale.str(R.string.devcap_probe_verified_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.devcap_probe_vulkan, caps.vulkanVersionString()), size = 11.sp)
        Hint(locale.str(R.string.devcap_probe_vulkan_coarse), size = 11.sp)
        Hint(
            if (caps.glRenderer.isNotBlank()) locale.str(R.string.devcap_probe_gpu, caps.glRenderer)
            else locale.str(R.string.devcap_probe_gpu_unknown),
            size = 11.sp,
        )
        Hint(
            locale.str(R.string.devcap_probe_driver_game,
                if (driverLabel == ShaderCacheKey.SYSTEM_DRIVER) locale.str(R.string.driver_system_default)
                else driverLabel),
            size = 11.sp,
        )
        if (caps.vulkanDriverKind.isNotBlank()) Hint(
            locale.str(R.string.devcap_probe_driver_probed, caps.vulkanDriverKind),
            size = 11.sp,
        )
        Hint(
            if (caps.turnipInstalled) locale.str(R.string.devcap_probe_turnip_yes,
                caps.turnipNames.joinToString(", "))
            else locale.str(R.string.devcap_probe_turnip_no),
            size = 11.sp,
        )
        Hint(
            if (caps.totalRamBytes > 0L) locale.str(R.string.devcap_probe_ram,
                caps.totalRamBytes / (1024L * 1024L * 1024L))
            else locale.str(R.string.devcap_probe_ram_unknown),
            size = 11.sp,
        )
        Hint(probeTriState(if (caps.abisKnown) caps.hasArm64 else null,
            R.string.devcap_probe_feat_arm64), size = 11.sp)
        // La sonda nativa: si corrió, sus funciones en sí o no; si no, quedan
        // sin comprobar (sin sonda nativa, `vulkanExtensionsProbed` es falso).
        if (caps.vulkanExtensionsProbed) {
            Hint(locale.str(R.string.devcap_probe_native_ran, caps.vulkanExtensions.size), size = 11.sp)
            featureLines.forEach { line -> Hint(line, size = 11.sp) }
        } else {
            Hint(locale.str(R.string.devcap_probe_native_pending), size = 11.sp)
            Text(locale.str(R.string.devcap_probe_unchecked_title),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            featureLines.forEach { line -> Hint(line, size = 11.sp) }
            Hint(locale.str(R.string.devcap_probe_unchecked_note), size = 11.sp)
        }
        // Sonda del Turnip instalado (mejoras mejores, ítem 2): lo que mide
        // el controlador que este juego usaría. Solo aparece cuando hay un
        // Turnip que probar; el resultado es efímero y no cambia el
        // veredicto. Si el controlador medido no es Turnip, la línea de la
        // clase lo dice.
        if (turnipPath != null && onProbeTurnip != null) {
            Text(locale.str(R.string.devcap_probe_turnip_action),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            // Qué Turnip se va a probar, solo cuando no es el que la tarjeta
            // ya muestra arriba (con un Turnip elegido, es el mismo).
            if (turnipLabel.isNotBlank() && turnipLabel != driverLabel) {
                Hint(locale.str(R.string.devcap_probe_driver_game, turnipLabel), size = 11.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton(locale.str(R.string.devcap_probe_turnip_probe), onClick = onProbeTurnip,
                    enabled = turnipProbe?.probingId == null)
                if (turnipProbe?.probingId != null) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            val tp = turnipProbe
            if (tp?.probingId != null) {
                Hint(locale.str(R.string.devcap_probe_checking), size = 11.sp)
            } else if (tp?.failed == true) {
                Hint(locale.str(R.string.devcap_probe_turnip_failed), size = 11.sp)
            } else if (tp?.result != null) {
                val r = tp.result
                Hint(locale.str(R.string.devcap_probe_turnip_title, tp.label), size = 11.sp)
                Hint(locale.str(R.string.devcap_probe_turnip_vulkan, r.vulkanVersionString()), size = 11.sp)
                if (r.driver.isNotBlank()) Hint(
                    locale.str(R.string.devcap_probe_driver_probed, r.driver),
                    size = 11.sp,
                )
                Hint(locale.str(R.string.devcap_probe_native_ran, r.extensions.size), size = 11.sp)
                Hint(probeTriState(r.dynamicRendering, R.string.devcap_probe_feat_dynrender), size = 11.sp)
                Hint(probeTriState(r.timelineSemaphore, R.string.devcap_probe_feat_timeline), size = 11.sp)
                Hint(probeTriState(r.imagelessFramebuffer, R.string.devcap_probe_feat_imageless), size = 11.sp)
                Hint(probeTriState(r.bcCompression, R.string.devcap_probe_feat_bc), size = 11.sp)
                Hint(probeTriState(r.astcCompression, R.string.devcap_probe_feat_astc), size = 11.sp)
                Hint(probeTriState(r.etc2Compression, R.string.devcap_probe_feat_etc2), size = 11.sp)
            }
        }
        // Por qué se recomienda esta configuración: el motivo principal del
        // veredicto (lo que falta o lo que no se pudo comprobar) y el preajuste
        // que sale de ahí. La lista completa ya está en la tarjeta de arriba.
        // Texturas BC (ítem 1 de rendimiento): a dónde irían con el
        // controlador del sistema, según lo medido. Solo con ese controlador:
        // con un Turnip elegido, el host decide al arrancar con el activo.
        if (driverLabel == ShaderCacheKey.SYSTEM_DRIVER) {
            textureTranscodeLine(caps, gameGraphics)?.let { line ->
                Hint(line, size = 11.sp)
            }
        }
        Text(locale.str(R.string.devcap_probe_why_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.devcap_probe_why_hint), size = 11.sp)
        val mainCause = result.missing.firstOrNull()?.let { deviceCheckMissingLine(it) }
            ?: result.unverified.firstOrNull()?.let { deviceCheckUnverifiedLine(it) }
        if (mainCause != null) {
            Hint(locale.str(R.string.devcap_probe_why_main, mainCause), size = 11.sp)
        } else {
            Hint(locale.str(R.string.devcap_probe_why_clean), size = 11.sp)
        }
        Hint(locale.str(R.string.devcap_recommended_preset,
            deviceCheckPresetName(result.recommendedPreset)), size = 11.sp)
    }
}

/**
 * El resultado efímero de probar un Turnip instalado (mejoras mejores,
 * ítem 2): no se persiste. `probingId` es la ruta que se está probando
 * (null = no hay prueba en curso); `failed` es que la prueba no pudo
 * medir nada.
 */
private data class TurnipProbeState(
    val label: String,
    val probingId: String? = null,
    val result: VulkanProbeResult? = null,
    val failed: Boolean = false,
)

/** El texto de una función con tres estados: sí, no, todavía sin comprobar. */
@Composable
private fun probeTriState(value: Boolean?, feature: Int): String {
    val name = stringResource(feature)
    return when (value) {
        true -> stringResource(R.string.devcap_probe_state_yes, name)
        false -> stringResource(R.string.devcap_probe_state_no, name)
        null -> stringResource(R.string.devcap_probe_state_unchecked, name)
    }
}

/**
 * La línea de texturas BC para la sonda: la predicción de
 * [TextureTranscodePolicy] como texto, o null cuando no hay nada que decir
 * (un juego con otra interfaz que no es NVN ni OpenGL).
 */
@Composable
private fun textureTranscodeLine(caps: DeviceCapabilities, gameGraphics: String): String? {
    val decision = TextureTranscodePolicy.decide(caps, gameGraphics)
    val res = when (decision.reason) {
        TextureTranscodePolicy.Reason.ASTC -> R.string.tex_predict_astc
        TextureTranscodePolicy.Reason.ETC2 -> R.string.tex_predict_etc2
        TextureTranscodePolicy.Reason.MIXED -> R.string.tex_predict_mixed
        TextureTranscodePolicy.Reason.BC_NATIVE -> R.string.tex_predict_off_bc
        TextureTranscodePolicy.Reason.UNKNOWN -> R.string.tex_predict_off_unknown
        TextureTranscodePolicy.Reason.NO_TARGET -> R.string.tex_predict_off_none
        TextureTranscodePolicy.Reason.GL_GAME -> R.string.tex_predict_off_gl
        TextureTranscodePolicy.Reason.OTHER_API -> return null
    }
    return stringResource(res)
}

/**
 * Las recomendaciones por dispositivo (Fase 6 de "Fases 1 a 10"): la
 * decisión del selector afinada para ESTE teléfono, en la vista general.
 *
 * Muestra la decisión afinada (preajuste, resolución, FPS, presentación,
 * sombreadores) y, por cada recomendación, su razón y su respaldo local
 * (qué pruebas o intentos la sostienen). Sin recomendaciones no inventa
 * nada: dice que todavía no hay historial que respalde ninguna y la
 * recomendación del selector sigue valiendo. Aplicarla pone el preajuste
 * afinado, como en el selector; no aplicarla no cambia nada.
 */
@Composable
private fun DeviceRecSection(
    result: DeviceRecs.Result,
    currentPreset: GameProfilePreset?,
    onApplyPreset: (GameProfilePreset) -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.devrec_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.devrec_hint), size = 11.sp)
        if (result.recommendations.isEmpty()) {
            Hint(locale.str(R.string.devrec_no_recommendations), size = 11.sp)
            return@Column
        }
        Hint(locale.str(R.string.selector_decision_preset,
            locale.str(selectorPresetString(result.refined.preset))), size = 11.sp)
        Hint(locale.str(R.string.selector_resolution,
            result.refined.resolutionPercent.toString()), size = 11.sp)
        Hint(locale.str(R.string.selector_fps,
            if (result.refined.fpsLimit == 0) locale.str(R.string.selector_fps_unlimited)
            else result.refined.fpsLimit.toString()), size = 11.sp)
        Hint(locale.str(R.string.selector_presentation,
            locale.str(selectorPresentationString(result.refined.presentation))), size = 11.sp)
        Hint(locale.str(if (result.refined.shaderCache) R.string.selector_shaders_on
            else R.string.selector_shaders_off), size = 11.sp)
        result.recommendations.forEach { rec ->
            Hint(locale.str(R.string.devrec_reason,
                locale.str(deviceRecReasonString(rec.reason))), size = 11.sp)
            val evidenceText = when (rec.evidence.kind) {
                DeviceRecEvidenceKind.PASSED_TESTS -> locale.str(R.string.devrec_evidence_passed,
                    locale.str(selectorPresetString(
                        rec.evidence.preset ?: GameProfilePreset.COMPATIBILITY)),
                    rec.evidence.count.toString())
                DeviceRecEvidenceKind.FAILED_TESTS -> locale.str(R.string.devrec_evidence_failed,
                    locale.str(selectorPresetString(
                        rec.evidence.preset ?: GameProfilePreset.COMPATIBILITY)),
                    rec.evidence.count.toString())
                DeviceRecEvidenceKind.RECORD_OUTCOME -> locale.str(R.string.devrec_evidence_record,
                    locale.str(compatDbOutcomeString(
                        rec.evidence.outcome ?: CompatDbOutcome.NOT_COMPATIBLE)))
                DeviceRecEvidenceKind.ISSUE -> locale.str(R.string.devrec_evidence_issue,
                    locale.str(compatDbIssueString(
                        rec.evidence.issue ?: CompatGraphicsIssue.FLICKER)))
                DeviceRecEvidenceKind.GOOD_BOOT -> locale.str(R.string.devrec_evidence_good_boot)
            }
            Hint(locale.str(R.string.devrec_evidence, evidenceText), size = 11.sp)
        }
        if (currentPreset == result.refined.preset) {
            Hint(locale.str(R.string.devrec_applied), size = 11.sp)
        } else {
            if (currentPreset != null) {
                Hint(locale.str(R.string.selector_differs,
                    locale.str(selectorPresetString(currentPreset))), size = 11.sp)
            }
            QuietButton(locale.str(R.string.devrec_apply),
                onClick = { onApplyPreset(result.refined.preset) },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * La actualización de perfiles (Fase 7 de "Fases 1 a 10", Parte A):
 * la versión actual y la anterior, cuándo se revisó, las fuentes y la
 * vuelta atrás. Solo metadatos: una actualización nunca descarga juegos,
 * claves ni archivos del runtime. La revisión por red todavía no está
 * conectada en esta versión: el botón anota el intento y la pantalla
 * dice por qué no hay nada nuevo.
 */
@Composable
private fun ProfileUpdateSection(
    state: ProfileUpdateState?,
    onCheck: () -> Unit,
    onRollback: () -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.profileupd_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.profileupd_hint), size = 11.sp)
        if (state == null) {
            Hint(locale.str(R.string.profileupd_never_checked), size = 11.sp)
            return@Column
        }
        Hint(locale.str(R.string.profileupd_current_version,
            if (state.currentVersion <= 0) locale.str(R.string.profileupd_version_builtin)
            else state.currentVersion.toString()), size = 11.sp)
        val index = remember(state.currentIndexJson) {
            state.currentIndexJson.takeIf { it.isNotEmpty() }?.let { ProfileIndexJson.decode(it) }
        }
        index?.let {
            if (it.publishedAt > 0L) {
                Hint(locale.str(R.string.profileupd_published,
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it.publishedAt))),
                    size = 11.sp)
            }
            Hint(locale.str(R.string.profileupd_files, it.files.size.toString()), size = 11.sp)
        }
        if (state.canRollback) {
            Hint(locale.str(R.string.profileupd_previous_kept,
                if (state.previousVersion <= 0) locale.str(R.string.profileupd_version_builtin)
                else state.previousVersion.toString()), size = 11.sp)
        }
        if (state.lastCheckedAt > 0L) {
            Hint(locale.str(R.string.profileupd_last_checked,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(state.lastCheckedAt))),
                size = 11.sp)
        } else {
            Hint(locale.str(R.string.profileupd_never_checked), size = 11.sp)
        }
        when (state.status) {
            ProfileUpdateStatus.APPLIED -> Hint(locale.str(R.string.profileupd_applied), size = 11.sp)
            ProfileUpdateStatus.ROLLED_BACK -> Hint(locale.str(R.string.profileupd_rolled_back), size = 11.sp)
            ProfileUpdateStatus.VERIFY_FAILED -> Hint(locale.str(R.string.profileupd_verify_failed), size = 11.sp)
            ProfileUpdateStatus.CHECK_NOT_CONNECTED -> Hint(locale.str(R.string.profileupd_check_unavailable), size = 11.sp)
            ProfileUpdateStatus.CURRENT -> Hint(locale.str(R.string.profileupd_up_to_date), size = 11.sp)
            ProfileUpdateStatus.IDLE, ProfileUpdateStatus.NEWER_AVAILABLE -> { }
        }
        Hint(locale.str(R.string.profileupd_sources_title), size = 11.sp)
        state.sources.forEach { source ->
            Hint("· ${source.name} — ${source.baseUrl} (${
                locale.str(if (source.kind == ProfileSourceKind.SWITCH_ONE)
                    R.string.profileupd_source_switch_one else R.string.profileupd_source_custom)
            })", size = 11.sp)
        }
        Hint(locale.str(R.string.profileupd_https_only), size = 11.sp)
        Hint(locale.str(R.string.profileupd_only_metadata), size = 11.sp)
        QuietButton(locale.str(R.string.profileupd_check),
            onClick = onCheck, modifier = Modifier.fillMaxWidth())
        if (state.canRollback) {
            QuietButton(locale.str(R.string.profileupd_rollback),
                onClick = onRollback, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * La búsqueda de traducciones y mods (Fase 7 de "Fases 1 a 10", Parte
 * B): las fuentes permitidas, el aviso pendiente, el elemento aceptado,
 * los últimos resultados con su verificación y el historial. Nada se
 * descarga sin aceptación y nada se instala sin verificar (Title ID,
 * versión, región y SHA-256). Con descarga directa, aceptar descarga
 * el archivo solo; sin ella, se instala desde un archivo ya
 * descargado. La región del juego no la conoce la app: un resultado que
 * pide una región concreta queda "sin verificar" hasta que el porteo
 * guarde la región.
 */
@Composable
private fun ModSearchSection(
    detailState: GameDetailUiState,
    titleId: String,
    gameVersion: String,
    onAccept: (ModSearchResult) -> Unit,
    onDismissNotice: () -> Unit,
    onInstallFromFile: (ModSearchResult) -> Unit,
    onUninstall: (ModSearchResult) -> Unit,
    onRestoreOriginal: (ModSearchResult) -> Unit,
    onClearHistory: () -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.modsearch_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.modsearch_hint), size = 11.sp)
        if (!detailState.modSearchEnabled) {
            Hint(locale.str(R.string.modsearch_disabled), size = 11.sp)
            return@Column
        }
        Hint(locale.str(R.string.modsearch_sources_title), size = 11.sp)
        ModSourceId.values().forEach { source ->
            Hint("· ${source.domain} — ${locale.str(
                if (source.kind == ModSourceKind.API)
                    R.string.modsearch_source_api else R.string.modsearch_source_web)}" +
                if (source.downloadNeedsUserKey) " — ${locale.str(R.string.modsearch_source_needs_key)}" else "",
                size = 11.sp)
        }
        Hint(locale.str(R.string.modsearch_search_connected), size = 11.sp)
        when (detailState.modSearchRun) {
            ModSearchRunState.DISABLED -> Hint(locale.str(R.string.modsearch_disabled), size = 11.sp)
            ModSearchRunState.DUE -> Hint(locale.str(R.string.modsearch_search_waiting), size = 11.sp)
            ModSearchRunState.IDLE -> Hint(locale.str(R.string.modsearch_search_idle), size = 11.sp)
            ModSearchRunState.NOTICE_PENDING -> { }
        }
        detailState.modSearchHistory.searches.firstOrNull()?.let { last ->
            Hint(locale.str(R.string.modsearch_last_search,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(last.at))), size = 11.sp)
        }
        detailState.modSearchFailure?.let { failure ->
            Hint(locale.str(when (failure) {
                "hash" -> R.string.modsearch_install_failed_hash
                "safety" -> R.string.modsearch_install_failed_safety
                "download" -> R.string.modsearch_install_failed_download
                "import" -> R.string.modsearch_install_failed_import
                else -> R.string.modsearch_install_failed_match
            }), size = 11.sp)
        }
        // El aviso pendiente: el primer resultado encontrado, con todo lo
        // que el plan pide mostrar, y aceptar o descartar.
        detailState.modSearchNotice?.let { notice ->
            Hint(locale.str(R.string.modsearch_notice_title), size = 11.sp)
            ModSearchResultRows(notice.result, titleId, gameVersion)
            QuietButton(locale.str(R.string.modsearch_accept),
                onClick = { onAccept(notice.result) }, modifier = Modifier.fillMaxWidth())
            QuietButton(locale.str(R.string.modsearch_dismiss),
                onClick = onDismissNotice, modifier = Modifier.fillMaxWidth())
        }
        // El elemento aceptado: se descarga solo cuando hay descarga
        // directa (su hash y su coincidencia se verifican antes); sin
        // ella, falta instalarlo desde el archivo descargado.
        detailState.modSearchAccepted?.let { accepted ->
            Hint(locale.str(R.string.modsearch_accepted), size = 11.sp)
            if (detailState.modSearchDownloading) {
                Hint(locale.str(R.string.modsearch_downloading), size = 11.sp)
            }
            ModSearchResultRows(accepted, titleId, gameVersion)
            QuietButton(locale.str(R.string.modsearch_install_from_file),
                onClick = { onInstallFromFile(accepted) }, modifier = Modifier.fillMaxWidth())
        }
        // Los últimos resultados de este juego, con su verificación.
        val lastResults = detailState.modSearchLastResults
        if (lastResults.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_results_count, lastResults.size.toString()), size = 11.sp)
            lastResults.forEach { found ->
                ModSearchResultRows(found, titleId, gameVersion)
                if (ModSearch.verifyMatch(found, titleId, gameVersion, null) == ModMatch.VERIFIED &&
                    ModSearchSafety.rejectionReason(found) == null) {
                    QuietButton(locale.str(R.string.modsearch_install_from_file),
                        onClick = { onInstallFromFile(found) }, modifier = Modifier.fillMaxWidth())
                }
            }
        } else if (detailState.modSearchHistory.searches.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_found_none), size = 11.sp)
        }
        // El historial: instalaciones con su estado, y desinstalar o
        // restaurar el original cuando algo está instalado.
        Hint(locale.str(R.string.modsearch_history_title), size = 11.sp)
        if (detailState.modSearchHistory.installs.isEmpty()) {
            Hint(locale.str(R.string.modsearch_history_empty), size = 11.sp)
        }
        detailState.modSearchHistory.installs.forEach { record ->
            Hint("· ${record.result.name} (${record.result.source.domain}) — ${
                locale.str(when (record.status) {
                    ModInstallStatus.ACCEPTED -> R.string.modsearch_status_accepted
                    ModInstallStatus.INSTALLED -> R.string.modsearch_status_installed
                    ModInstallStatus.UNINSTALLED -> R.string.modsearch_status_uninstalled
                    ModInstallStatus.RESTORED -> R.string.modsearch_status_restored
                })}", size = 11.sp)
            if (record.status == ModInstallStatus.INSTALLED) {
                QuietButton(locale.str(R.string.modsearch_uninstall),
                    onClick = { onUninstall(record.result) }, modifier = Modifier.fillMaxWidth())
                QuietButton(locale.str(R.string.modsearch_restore_original),
                    onClick = { onRestoreOriginal(record.result) }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (detailState.modSearchHistory.searches.isNotEmpty() ||
            detailState.modSearchHistory.installs.isNotEmpty()) {
            QuietButton(locale.str(R.string.modsearch_clear_history),
                onClick = onClearHistory, modifier = Modifier.fillMaxWidth())
        }
        Hint(locale.str(R.string.modsearch_backup_note), size = 11.sp)
        Hint(locale.str(R.string.modsearch_safety_note), size = 11.sp)
    }
}

/** Las filas de un resultado: todo lo que el plan §8.3 pide mostrar, y su verificación. */
@Composable
private fun ModSearchResultRows(result: ModSearchResult, titleId: String, gameVersion: String) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Hint("· ${result.name} (${locale.str(when (result.kind) {
            ModContentKind.TRANSLATION -> R.string.modsearch_result_kind_translation
            ModContentKind.PATCH -> R.string.modsearch_result_kind_patch
            else -> R.string.modsearch_result_kind_mod
        })} · ${result.source.domain})", size = 11.sp)
        Hint(locale.str(R.string.modsearch_result_author, result.author.ifEmpty { "—" }), size = 11.sp)
        if (result.license.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_license, result.license), size = 11.sp)
        }
        Hint(locale.str(R.string.modsearch_result_title_id, result.titleId), size = 11.sp)
        if (result.targetVersion.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_version, result.targetVersion), size = 11.sp)
        }
        if (result.region.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_region, result.region), size = 11.sp)
        }
        if (result.language.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_language, result.language), size = 11.sp)
        }
        if (result.sizeBytes > 0L) {
            Hint(locale.str(R.string.modsearch_result_size, formatCacheSize(result.sizeBytes)), size = 11.sp)
        }
        if (result.updatedAt > 0L) {
            Hint(locale.str(R.string.modsearch_result_updated,
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(result.updatedAt))), size = 11.sp)
        }
        if (result.sha256.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_hash, result.sha256.take(16) + "…"), size = 11.sp)
        }
        if (result.originUrl.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_origin, result.originUrl), size = 11.sp)
        }
        if (result.instructions.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_instructions, result.instructions), size = 11.sp)
        }
        if (result.limitations.isNotEmpty()) {
            Hint(locale.str(R.string.modsearch_result_limitations, result.limitations), size = 11.sp)
        }
        Hint(locale.str(modSearchMatchString(
            ModSearch.verifyMatch(result, titleId, gameVersion, null))), size = 11.sp)
    }
}

/** El texto de cada resultado de la verificación (recursos `modsearch_match_*`). */
private fun modSearchMatchString(match: ModMatch): Int = when (match) {
    ModMatch.VERIFIED -> R.string.modsearch_match_verified
    ModMatch.UNVERIFIED -> R.string.modsearch_match_unverified
    ModMatch.MISMATCH_TITLE -> R.string.modsearch_match_title
    ModMatch.MISMATCH_VERSION -> R.string.modsearch_match_version
    ModMatch.MISMATCH_REGION -> R.string.modsearch_match_region
}

/** El texto de cada estado de instalación (recursos `modsearch_status_*`). */
private fun modSearchInstallStatusString(status: ModInstallStatus): Int = when (status) {
    ModInstallStatus.ACCEPTED -> R.string.modsearch_status_accepted
    ModInstallStatus.INSTALLED -> R.string.modsearch_status_installed
    ModInstallStatus.UNINSTALLED -> R.string.modsearch_status_uninstalled
    ModInstallStatus.RESTORED -> R.string.modsearch_status_restored
}

/** El texto de cada resultado de la base local (recursos `compatdb_outcome_*`). */
private fun compatDbOutcomeString(outcome: CompatDbOutcome): Int = when (outcome) {
    CompatDbOutcome.RUNS_WELL -> R.string.compatdb_outcome_runs_well
    CompatDbOutcome.LIMITED -> R.string.compatdb_outcome_limited
    CompatDbOutcome.BLACK_SCREEN -> R.string.compatdb_outcome_black_screen
    CompatDbOutcome.CRASH_DURING_SHADERS -> R.string.compatdb_outcome_crash_shaders
    CompatDbOutcome.CRASH_MEMORY -> R.string.compatdb_outcome_crash_memory
    CompatDbOutcome.NOT_COMPATIBLE -> R.string.compatdb_outcome_not_compatible
}

/** El texto de cada incidencia gráfica (recursos `compatdb_issue_*`). */
private fun compatDbIssueString(issue: CompatGraphicsIssue): Int = when (issue) {
    CompatGraphicsIssue.FLICKER -> R.string.compatdb_issue_flicker
    CompatGraphicsIssue.MISSING_TEXTURES -> R.string.compatdb_issue_missing_textures
    CompatGraphicsIssue.WRONG_COLORS -> R.string.compatdb_issue_wrong_colors
}

/**
 * La base local de compatibilidad (Fase 4 de "Fases 1 a 10"): el último
 * resultado registrado de este juego en este teléfono, en la vista general.
 *
 * Muestra la foto del intento (resultado con su fecha, tiempo de arranque,
 * GPU, configuración usada, versión del juego), las incidencias gráficas
 * que el jugador puede anotar, y recomienda la última configuración que
 * funcionó: la del perfil en vivo (`lastWorking`), no la foto vieja del
 * registro. El resultado es el último registrado, no una promesa: un
 * resultado viejo no garantiza que el juego arranque igual ahora. Sin
 * registro, solo dice que todavía no hay ningún intento registrado.
 */
@Composable
private fun CompatDbSection(
    record: CompatDbEntry?,
    lastWorking: GameTechnicalProfile?,
    onRestoreLastWorking: () -> Unit,
    onToggleIssue: (CompatGraphicsIssue) -> Unit,
    onClear: () -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.compatdb_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.compatdb_hint), size = 11.sp)
        if (record == null || record.isEmpty) {
            Hint(locale.str(R.string.compatdb_no_record), size = 11.sp)
            return@Column
        }
        Hint(locale.str(R.string.compatdb_result,
            locale.str(compatDbOutcomeString(record.outcome))), size = 11.sp)
        if (record.recordedAt > 0L) {
            Hint(locale.str(R.string.compatdb_recorded_on,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(record.recordedAt))),
                size = 11.sp)
        }
        val bootTime = CompatDb.formatBootTime(record.bootElapsedMs)
        if (bootTime != null) {
            Hint(locale.str(R.string.compatdb_boot_time, bootTime), size = 11.sp)
        } else {
            Hint(locale.str(R.string.compatdb_boot_time_unknown), size = 11.sp)
        }
        if (record.gpu.isNotEmpty()) {
            Hint(locale.str(R.string.compatdb_gpu, record.gpu), size = 11.sp)
        } else {
            Hint(locale.str(R.string.compatdb_gpu_unknown), size = 11.sp)
        }
        Hint(locale.str(R.string.compatdb_preset_used,
            locale.str(selectorPresetString(record.preset))), size = 11.sp)
        if (record.gameVersion.isNotEmpty()) {
            Hint(locale.str(R.string.compatdb_version, record.gameVersion), size = 11.sp)
        } else {
            Hint(locale.str(R.string.compatdb_version_unknown), size = 11.sp)
        }
        Text(locale.str(R.string.compatdb_issues_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        CompatGraphicsIssue.values().forEach { issue ->
            SwitchRow(locale.str(compatDbIssueString(issue)),
                issue in record.graphicsIssues,
                onChange = { onToggleIssue(issue) })
        }
        if (record.graphicsIssues.isEmpty()) {
            Hint(locale.str(R.string.compatdb_issues_none), size = 11.sp)
        }
        if (lastWorking != null) {
            Hint(locale.str(R.string.compatdb_recommend_last_working,
                locale.str(selectorPresetString(lastWorking.preset))), size = 11.sp)
            QuietButton(locale.str(R.string.compatdb_recommend_apply),
                onClick = onRestoreLastWorking,
                modifier = Modifier.fillMaxWidth())
        } else {
            Hint(locale.str(R.string.compatdb_recommend_none), size = 11.sp)
        }
        Hint(locale.str(R.string.compatdb_disclaimer), size = 11.sp)
        QuietButton(locale.str(R.string.compatdb_clear),
            onClick = onClear,
            modifier = Modifier.fillMaxWidth())
    }
}

private fun comptestOutcomeString(outcome: CompatTestOutcome): Int = when (outcome) {
    CompatTestOutcome.PASSED -> R.string.comptest_outcome_passed
    CompatTestOutcome.FAILED -> R.string.comptest_outcome_failed
    CompatTestOutcome.TIMED_OUT -> R.string.comptest_outcome_timed_out
}

/**
 * La prueba automática de compatibilidad (Fase 5 de "Fases 1 a 10"): arranca
 * el juego una vez y observa el arranque, sin tocar los controles ni jugar.
 * Mientras está en marcha muestra la etapa y el aviso de los 60 segundos,
 * con el botón para cancelarla (cancelar solo deja de observar: el juego
 * sigue como siempre y no se borra nada). Debajo, la comparación: el último
 * informe de cada preajuste, con las mismas filas en los tres.
 */
@Composable
private fun CompatTestSection(
    session: CompatTestSession?,
    reports: List<CompatTestReport>,
    hasPack: Boolean,
    hasProfile: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.comptest_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.comptest_hint), size = 11.sp)
        Hint(locale.str(R.string.comptest_local_only), size = 11.sp)
        if (session != null) {
            Hint(locale.str(R.string.comptest_running), size = 11.sp)
            Hint(locale.str(R.string.comptest_running_stage,
                locale.str(bootStageString(session.lastStage))), size = 11.sp)
            CompatTest.formatDuration(session.lastFirstImageMs)?.let {
                Hint(locale.str(R.string.comptest_first_image, it), size = 11.sp)
            }
            Hint(locale.str(R.string.comptest_running_deadline), size = 11.sp)
            QuietButton(locale.str(R.string.comptest_cancel),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth())
            Hint(locale.str(R.string.comptest_cancel_hint), size = 11.sp)
        } else {
            QuietButton(locale.str(R.string.comptest_run), onClick = onStart,
                modifier = Modifier.fillMaxWidth(), enabled = hasPack && hasProfile)
            if (!hasPack) {
                Hint(locale.str(R.string.lib_run_options_unavailable), size = 11.sp)
            } else if (!hasProfile) {
                Hint(locale.str(R.string.comptest_no_preset), size = 11.sp)
            } else {
                Hint(locale.str(R.string.comptest_run_hint), size = 11.sp)
            }
        }
        Text(locale.str(R.string.comptest_compare_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.comptest_compare_hint), size = 11.sp)
        // Los tres preajustes, cada uno con su último informe y las mismas
        // filas: comparar es leer los tres.
        val latest = reports.sortedByDescending { it.startedAt }
            .groupBy { it.preset }
            .mapValues { it.value.first() }
        listOf(GameProfilePreset.COMPATIBILITY, GameProfilePreset.BALANCED, GameProfilePreset.QUALITY)
            .forEach { preset ->
                Text(locale.str(selectorPresetString(preset)),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val report = latest[preset]
                if (report == null) {
                    Hint(locale.str(R.string.comptest_no_report), size = 11.sp)
                } else {
                    CompatTestReportRows(report)
                }
            }
        if (reports.isNotEmpty()) {
            QuietButton(locale.str(R.string.comptest_clear),
                onClick = onClear,
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Jugar sin portear (Fase 3): el perfil automático de un juego sin perfil — lo que la encuesta adivinó, el primer
 * arranque que el jugador reporta, el reintento con otro ajuste de la tabla de fallos y exportar el perfil.
 * El plan aparece solo después de pedir el reintento; «Portar de nuevo» lleva a Compilaciones con el espacio extra
 * ya puesto en la configuración del juego (cuando el plan lo pide), porque el resto de pasos ya están en el perfil.
 */
@Composable
private fun AutoProfileSection(
    summary: AutoProfileSummary?,
    lastAttempt: String?,
    plan: AutoProfilePlan?,
    retryError: String?,
    exportPath: String?,
    exportFailed: Boolean,
    onRecordAttempt: (String) -> Unit,
    onRetry: () -> Unit,
    onExport: () -> Unit,
    onPortAgain: (Int?) -> Unit,
    onShareExport: (String) -> Unit,
) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.autoprofile_label),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.autoprofile_game_hint), size = 11.sp)
        if (summary != null) {
            Text(locale.str(R.string.autoprofile_guesses),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Hint(locale.str(R.string.autoprofile_guesses_modules, summary.modules.joinToString(", ")), size = 11.sp)
            if (summary.sdk.isNotEmpty()) {
                Hint(locale.str(R.string.autoprofile_guesses_sdk, summary.sdk), size = 11.sp)
            }
            Hint(locale.str(R.string.autoprofile_guesses_graphics,
                summary.graphics ?: locale.str(R.string.autoprofile_graphics_unknown)), size = 11.sp)
            if (summary.guessedMemory.isNotEmpty()) {
                Hint(locale.str(R.string.autoprofile_guesses_memory,
                    summary.guessedMemory.entries.joinToString(" ") { "${it.key} ${it.value}" }), size = 11.sp)
            }
        }
        Text(locale.str(R.string.autoprofile_first_boot),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.autoprofile_first_boot_hint), size = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.autoprofile_started),
                onClick = { onRecordAttempt("started") }, modifier = Modifier.weight(1f))
            QuietButton(locale.str(R.string.autoprofile_black),
                onClick = { onRecordAttempt("black") }, modifier = Modifier.weight(1f))
            QuietButton(locale.str(R.string.autoprofile_closed),
                onClick = { onRecordAttempt("closed") }, modifier = Modifier.weight(1f))
        }
        if (lastAttempt != null) {
            Hint(locale.str(R.string.autoprofile_recorded, locale.str(when (lastAttempt) {
                "started" -> R.string.autoprofile_started
                "black" -> R.string.autoprofile_black
                else -> R.string.autoprofile_closed
            })), size = 11.sp)
        }
        if (plan != null) {
            Text(locale.str(R.string.autoprofile_plan_title),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Hint(plan.reason, size = 11.sp)
            if (plan.matched != null) {
                QuietButton(locale.str(R.string.autoprofile_port_again),
                    onClick = { onPortAgain(plan.aliasHeadroomGb) },
                    modifier = Modifier.fillMaxWidth())
                Hint(locale.str(R.string.autoprofile_port_again_hint), size = 11.sp)
            }
        } else {
            QuietButton(locale.str(R.string.autoprofile_retry), onClick = onRetry,
                modifier = Modifier.fillMaxWidth())
        }
        // El motivo del último reintento fallido, tal como lo dijo el porter (o el texto genérico cuando el
        // porter no dijo nada): queda visible junto al botón de reintentar, hasta que se pide otro reintento.
        if (retryError != null) {
            Hint(locale.str(R.string.autoprofile_retry_error, retryError), size = 11.sp)
        }
        QuietButton(locale.str(R.string.autoprofile_export), onClick = onExport,
            modifier = Modifier.fillMaxWidth())
        if (exportFailed) Hint(locale.str(R.string.autoprofile_export_failed), size = 11.sp)
        if (exportPath != null) {
            Hint(locale.str(R.string.autoprofile_export_saved, exportPath), size = 11.sp)
            QuietButton(locale.str(R.string.autoprofile_share),
                onClick = { onShareExport(exportPath) },
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Las filas de UN informe: las mismas para los tres preajustes, para que
 * los informes se comparen tal cual (mismo juego, mismo formato).
 */
@Composable
private fun CompatTestReportRows(report: CompatTestReport) {
    val locale = LocalAppLocale.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Hint(locale.str(R.string.comptest_outcome,
            locale.str(comptestOutcomeString(report.outcome))), size = 11.sp)
        Hint(locale.str(R.string.comptest_stage,
            locale.str(bootStageString(report.stage))), size = 11.sp)
        val firstImage = CompatTest.formatDuration(report.firstImageMs)
        if (firstImage != null) {
            Hint(locale.str(R.string.comptest_first_image, firstImage), size = 11.sp)
        } else {
            Hint(locale.str(R.string.comptest_first_image_none), size = 11.sp)
        }
        CompatTest.formatDuration(report.bootMs)?.let {
            Hint(locale.str(R.string.comptest_boot_time, it), size = 11.sp)
        }
        if (report.shadersTotal > 0L) {
            Hint(locale.str(R.string.comptest_shaders_of,
                report.shadersCompiled.toString(), report.shadersTotal.toString()), size = 11.sp)
        } else {
            Hint(locale.str(R.string.comptest_shaders, report.shadersCompiled.toString()), size = 11.sp)
        }
        Hint(locale.str(R.string.comptest_presents, report.presents.toString()), size = 11.sp)
        if (report.memoryKnown) {
            Hint(locale.str(R.string.comptest_memory, formatCacheSize(report.memoryApproxBytes)), size = 11.sp)
        } else {
            Hint(locale.str(R.string.comptest_memory_unknown), size = 11.sp)
        }
        if (report.cacheGrowthBytes > 0L) {
            Hint(locale.str(R.string.comptest_cache_growth, formatCacheSize(report.cacheGrowthBytes)), size = 11.sp)
        }
        if (report.fatalLine.isNotEmpty()) {
            Hint(locale.str(R.string.comptest_fatal, report.fatalLine), size = 11.sp)
        }
        if (report.endedAt > 0L) {
            Hint(locale.str(R.string.comptest_tested_on,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(report.endedAt))),
                size = 11.sp)
        }
    }
}

/**
 * Arranque seguro (Fase 3): el último arranque de este juego, el modo seguro
 * (valores mínimos para este arranque), deshacer la recuperación automática
 * y el informe de diagnóstico (ver y compartir).
 *
 * El modo seguro aplica el preajuste de Compatibilidad y lanza el juego en
 * el mismo toque. Deshacer solo aparece cuando hay una recuperación que
 * deshacer; el informe solo cuando hay un arranque registrado. Nada de esto
 * toca otros juegos: el libro y el perfil son por Title ID.
 */
@Composable
private fun SafeBootSection(
    ledger: BootLedgerEntry?,
    reportText: String,
    hasPack: Boolean,
    onSafeMode: () -> Unit,
    onUndoRecovery: () -> Unit,
) {
    val locale = LocalAppLocale.current
    val context = LocalContext.current
    var showReport by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.safeboot_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.safeboot_hint), size = 11.sp)
        if (ledger == null || ledger.isEmpty) {
            Hint(locale.str(R.string.safeboot_never), size = 11.sp)
        } else {
            Hint(locale.str(R.string.safeboot_last_boot,
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ledger.lastStartedAt)),
                locale.str(bootStageString(ledger.lastStage)),
                locale.str(bootOutcomeString(ledger.lastOutcome))), size = 11.sp)
            if (ledger.lastRecoveryActions.isNotEmpty()) {
                Hint(locale.str(R.string.safeboot_last_recovery,
                    ledger.lastRecoveryActions.joinToString(", ") { locale.str(recoveryActionString(it)) }),
                    size = 11.sp)
            }
            if (ledger.consecutiveRecoveries > 0) {
                Hint(locale.str(R.string.safeboot_consecutive, ledger.consecutiveRecoveries), size = 11.sp)
            }
        }
        QuietButton(locale.str(R.string.safeboot_safe_mode), onClick = onSafeMode,
            modifier = Modifier.fillMaxWidth(), enabled = hasPack)
        Hint(locale.str(R.string.safeboot_safe_mode_hint), size = 11.sp)
        QuietButton(locale.str(R.string.safeboot_undo), onClick = onUndoRecovery,
            modifier = Modifier.fillMaxWidth(), enabled = ledger?.canUndoRecovery == true)
        if (ledger?.canUndoRecovery != true) Hint(locale.str(R.string.safeboot_no_recovery), size = 11.sp)
        QuietButton(locale.str(R.string.safeboot_report), onClick = { showReport = true },
            modifier = Modifier.fillMaxWidth(), enabled = ledger != null && !ledger.isEmpty)
    }
    if (showReport) {
        AlertDialog(
            onDismissRequest = { showReport = false },
            modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth(),
            title = {
                Text(locale.str(R.string.safeboot_report_title), fontWeight = FontWeight.Bold)
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(reportText, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, locale.str(R.string.safeboot_report_share_subject))
                        putExtra(Intent.EXTRA_TEXT, reportText)
                    }
                    try {
                        context.startActivity(
                            Intent.createChooser(send, locale.str(R.string.safeboot_report_share_title)))
                    } catch (_: ActivityNotFoundException) {
                        // Sin app para compartir: el informe ya se ve en el diálogo.
                    }
                }) {
                    Text(locale.str(R.string.safeboot_report_share))
                }
            },
            dismissButton = {
                TextButton(onClick = { showReport = false }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }
}

/**
 * El informe de compatibilidad (Fase 8 de "Fases 1 a 10"): el último
 * resultado registrado de este juego en un texto, para revisar, guardar
 * y compartir. El botón abre el diálogo con el informe: ahí se elige
 * si incluye la parte de mods (sí por defecto) y si incluye el registro
 * completo del juego (no por defecto: solo el resumen). Guardar escribe
 * el archivo en la carpeta de informes del juego; Compartir usa
 * `ACTION_SEND`, como el informe de diagnóstico de la Fase 3. Nada se
 * envía solo: el jugador revisa el texto antes de guardar o compartir.
 */
@Composable
private fun CompatReportSection(
    reportText: String,
    includeMods: Boolean,
    includeLogs: Boolean,
    savedPath: String?,
    saveFailed: Boolean,
    onSetIncludeMods: (Boolean) -> Unit,
    onSetIncludeLogs: (Boolean) -> Unit,
    onSave: (String) -> Unit,
    onDismissSaved: () -> Unit,
) {
    val locale = LocalAppLocale.current
    val context = LocalContext.current
    var showReport by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.compatreport_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.compatreport_hint), size = 11.sp)
        Hint(locale.str(R.string.compatreport_disclaimer), size = 11.sp)
        QuietButton(locale.str(R.string.compatreport_export), onClick = { showReport = true },
            modifier = Modifier.fillMaxWidth())
        if (savedPath != null) {
            Hint(locale.str(R.string.compatreport_saved, savedPath), size = 11.sp)
            QuietButton(locale.str(R.string.common_ok), onClick = onDismissSaved,
                modifier = Modifier.fillMaxWidth())
        }
        if (saveFailed) {
            Hint(locale.str(R.string.compatreport_save_failed), size = 11.sp)
        }
    }
    if (showReport) {
        AlertDialog(
            onDismissRequest = { showReport = false },
            modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth(),
            title = {
                Text(locale.str(R.string.compatreport_dialog_title), fontWeight = FontWeight.Bold)
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(reportText, style = MaterialTheme.typography.bodyMedium)
                    SwitchRow(locale.str(R.string.compatreport_include_mods),
                        includeMods, onChange = onSetIncludeMods)
                    SwitchRow(locale.str(R.string.compatreport_include_logs),
                        includeLogs, onChange = onSetIncludeLogs)
                    Hint(locale.str(R.string.compatreport_include_logs_hint), size = 11.sp)
                    // Compartir va aquí, debajo del texto que comparte
                    // (el diálogo solo tiene dos huecos de botón: Guardar
                    // y Cancelar).
                    QuietButton(locale.str(R.string.compatreport_share),
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT,
                                    locale.str(R.string.compatreport_share_subject))
                                putExtra(Intent.EXTRA_TEXT, reportText)
                            }
                            try {
                                context.startActivity(
                                    Intent.createChooser(send,
                                        locale.str(R.string.compatreport_share_title)))
                            } catch (_: ActivityNotFoundException) {
                                // Sin app para compartir: el informe ya se ve en el diálogo.
                            }
                        },
                        modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { onSave(reportText) }) {
                    Text(locale.str(R.string.compatreport_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showReport = false }) {
                    Text(locale.str(R.string.common_cancel))
                }
            },
        )
    }
}

/** Los botones táctiles del editor, en el orden en que se enseñan. */
private val TOUCH_BUTTONS = listOf(
    TouchButton.LEFT_STICK, TouchButton.RIGHT_STICK, TouchButton.DPAD,
    TouchButton.A, TouchButton.B, TouchButton.X, TouchButton.Y,
    TouchButton.L, TouchButton.R, TouchButton.ZL, TouchButton.ZR,
    TouchButton.L3, TouchButton.R3,
    TouchButton.MINUS, TouchButton.PLUS, TouchButton.MENU,
)

/** Las acciones mapeables, en el orden en que se enseñan. */
private val MAPPING_ACTIONS = listOf(
    GameAction.A, GameAction.B, GameAction.X, GameAction.Y,
    GameAction.L, GameAction.R, GameAction.ZL, GameAction.ZR,
    GameAction.L3, GameAction.R3,
    GameAction.MINUS, GameAction.PLUS, GameAction.MENU,
    GameAction.DPAD_UP, GameAction.DPAD_DOWN, GameAction.DPAD_LEFT, GameAction.DPAD_RIGHT,
)

/** Los niveles de vibración, en el orden en que se enseñan. */
private val VIBRATION_LEVELS = listOf(
    VibrationLevel.OFF, VibrationLevel.LOW, VibrationLevel.MEDIUM, VibrationLevel.HIGH,
)

/** Las zonas muertas que ofrece el editor (tanto por ciento). */
private val DEAD_ZONE_OPTIONS = listOf(0, 10, 20, 30, 40, 50)

/** Las sensibilidades que ofrece el editor (tanto por ciento). */
private val SENSITIVITY_OPTIONS = listOf(50, 75, 100, 125, 150)

/** El nombre de un botón táctil (recursos `controls_button_*`). */
private fun touchButtonString(button: TouchButton): Int = when (button) {
    TouchButton.LEFT_STICK -> R.string.controls_button_left_stick
    TouchButton.RIGHT_STICK -> R.string.controls_button_right_stick
    TouchButton.DPAD -> R.string.controls_button_dpad
    TouchButton.A -> R.string.controls_button_a
    TouchButton.B -> R.string.controls_button_b
    TouchButton.X -> R.string.controls_button_x
    TouchButton.Y -> R.string.controls_button_y
    TouchButton.L -> R.string.controls_button_l
    TouchButton.R -> R.string.controls_button_r
    TouchButton.ZL -> R.string.controls_button_zl
    TouchButton.ZR -> R.string.controls_button_zr
    TouchButton.L3 -> R.string.controls_button_l3
    TouchButton.R3 -> R.string.controls_button_r3
    TouchButton.MINUS -> R.string.controls_button_minus
    TouchButton.PLUS -> R.string.controls_button_plus
    TouchButton.MENU -> R.string.controls_button_menu
}

/** El nombre de una acción del juego (los de la cruceta son propios). */
private fun gameActionString(action: GameAction): Int = when (action) {
    GameAction.A -> R.string.controls_button_a
    GameAction.B -> R.string.controls_button_b
    GameAction.X -> R.string.controls_button_x
    GameAction.Y -> R.string.controls_button_y
    GameAction.L -> R.string.controls_button_l
    GameAction.R -> R.string.controls_button_r
    GameAction.ZL -> R.string.controls_button_zl
    GameAction.ZR -> R.string.controls_button_zr
    GameAction.L3 -> R.string.controls_button_l3
    GameAction.R3 -> R.string.controls_button_r3
    GameAction.MINUS -> R.string.controls_button_minus
    GameAction.PLUS -> R.string.controls_button_plus
    GameAction.MENU -> R.string.controls_button_menu
    GameAction.DPAD_UP -> R.string.controls_action_dpad_up
    GameAction.DPAD_DOWN -> R.string.controls_action_dpad_down
    GameAction.DPAD_LEFT -> R.string.controls_action_dpad_left
    GameAction.DPAD_RIGHT -> R.string.controls_action_dpad_right
}

/** El nombre de un nivel de vibración (recursos `controls_gamepad_vibration_*`). */
private fun vibrationString(level: VibrationLevel): Int = when (level) {
    VibrationLevel.OFF -> R.string.controls_gamepad_vibration_off
    VibrationLevel.LOW -> R.string.controls_gamepad_vibration_low
    VibrationLevel.MEDIUM -> R.string.controls_gamepad_vibration_medium
    VibrationLevel.HIGH -> R.string.controls_gamepad_vibration_high
}

/** El texto de un resultado de importación (recursos `controls_import_*`). */
private fun controlImportString(status: ControlImportStatus): Int = when (status) {
    ControlImportStatus.APPLIED -> R.string.controls_import_applied
    ControlImportStatus.APPLIED_VERSION_WARNING -> R.string.controls_import_version_warning
    ControlImportStatus.WRONG_TITLE -> R.string.controls_import_wrong_title
    ControlImportStatus.INVALID -> R.string.controls_import_invalid
}

/** El texto de cada clase de error de audio (recursos `audio_error_kind_*`). */
private fun audioErrorKindString(kind: AudioErrorKind): Int = when (kind) {
    AudioErrorKind.NO_SOUND -> R.string.audio_error_kind_no_sound
    AudioErrorKind.RENDERER_OPEN_FAILED -> R.string.audio_error_kind_renderer_open_failed
    AudioErrorKind.SECOND_RENDERER -> R.string.audio_error_kind_second_renderer
    AudioErrorKind.WORK_BUFFER -> R.string.audio_error_kind_work_buffer
    AudioErrorKind.MALFORMED_COMMAND -> R.string.audio_error_kind_malformed_command
    AudioErrorKind.OUTPUT_START_FAILED -> R.string.audio_error_kind_output_start_failed
    AudioErrorKind.DEVICE_STALL -> R.string.audio_error_kind_device_stall
    AudioErrorKind.RESUME_FAILED -> R.string.audio_error_kind_resume_failed
    AudioErrorKind.SESSION_INTERRUPTED -> R.string.audio_error_kind_session_interrupted
}

/**
 * Los controles de este juego (Fase 9 de "Fases 1 a 10"): el tema táctil
 * que se usa, el editor de posición y tamaño por botón, el mando
 * Bluetooth conectado con su mapeo, sensibilidad, vibración y giroscopio,
 * y el exportar/importar del perfil de controles.
 *
 * El editor no arrastra nada en la pantalla del juego: se toca un botón
 * de la lista y se mueve y se cambia su tamaño con los pasos, viendo los
 * números (eso exigiría tocar el host, fuera de esta fase). Los ajustes
 * son desplazamientos y escala sobre el tema base: el arte lo dibuja el
 * tema (`nxnative/dm/android/themes/`) y sus PNG se regeneran con
 * `devtools/theme_render.py`. El mapeo, la vibración y el giroscopio se
 * guardan por juego, pero el host todavía no los lee (la ayuda lo dice).
 * Conectar o desconectar un mando solo actualiza la lista: el perfil
 * guardado nunca se pierde.
 */
@Composable
private fun ControlsSection(
    profile: GameTechnicalProfile,
    hasPack: Boolean,
    exportSavedPath: String?,
    exportFailed: Boolean,
    importStatus: ControlImportStatus?,
    onUpdateProfile: (GameTechnicalProfile) -> Unit,
    onExport: () -> Unit,
    onImport: (File) -> Unit,
    onDismissExportSaved: () -> Unit,
    onDismissImportStatus: () -> Unit,
    onRequest: (PickerRequest) -> Unit,
) {
    val locale = LocalAppLocale.current
    val context = LocalContext.current
    // Los mandos conectados ahora mismo: la lista se vuelve a leer cuando
    // un mando se conecta o se desconecta (el perfil no se toca).
    var gamepads by remember { mutableStateOf(GamepadProbe.connected(context)) }
    val hasGyro = remember { GamepadProbe.hasGyroscope(context) }
    // Fase 5 de la misión: el mapeo, la zona muerta, la sensibilidad, la
    // vibración y el giroscopio se guardan pero el host todavía no los
    // lee (el propio aviso controls_host_hint lo dice), así que todos
    // los controles de esta sección se muestran deshabilitados y con el
    // chip, sin borrar los valores guardados.
    val gamepadEnabled = InertControls.isEnabled(InertControls.GAMEPAD)
    var selectedButton by remember { mutableStateOf(TouchButton.A) }
    var mappingConflict by remember { mutableStateOf<GameAction?>(null) }
    DisposableEffect(context) {
        val manager = GamepadProbe.inputManager(context)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                gamepads = GamepadProbe.connected(context)
            }
            override fun onInputDeviceRemoved(deviceId: Int) {
                gamepads = GamepadProbe.connected(context)
            }
            override fun onInputDeviceChanged(deviceId: Int) {
                gamepads = GamepadProbe.connected(context)
            }
        }
        manager?.registerInputDeviceListener(listener, null)
        onDispose { manager?.unregisterInputDeviceListener(listener) }
    }
    // El tema que se usa de verdad (la elección guardada manda; en
    // automático, uni2celes para UNDER NIGHT y ergo para los demás).
    val effectiveTheme = TouchTheme.effectiveTheme(profile.touchProfile, profile.titleId)
    val effectiveLabel = when (effectiveTheme) {
        GameTechnicalProfile.TOUCH_ERGO -> locale.str(R.string.game_profile_touch_ergo)
        GameTechnicalProfile.TOUCH_UNI2CELES -> locale.str(R.string.game_profile_touch_uni2celes)
        else -> effectiveTheme
    }
    val controlJsonText = remember(profile) { ControlProfileJson.encode(profile).toString() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.controls_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.controls_hint), size = 11.sp)
        Hint(locale.str(R.string.controls_theme, effectiveLabel), size = 11.sp)
        Hint(locale.str(R.string.controls_theme_hint), size = 11.sp)
        Hint(locale.str(R.string.controls_art_hint), size = 11.sp)
        // ---- El editor de posición y tamaño ----
        Text(locale.str(R.string.controls_editor_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.controls_editor_hint), size = 11.sp)
        TOUCH_BUTTONS.forEach { button ->
            val adjust = profile.touchLayout.adjust(button)
            Row(
                Modifier.fillMaxWidth().clickable { selectedButton = button },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(locale.str(touchButtonString(button)),
                    fontWeight = if (button == selectedButton) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.weight(1f))
                Text(
                    locale.str(R.string.controls_editor_values, adjust.offsetXdp, adjust.offsetYdp,
                        String.format(Locale.US, "%.2f", adjust.scalePercent / 100f)),
                    fontSize = 12.sp,
                )
            }
        }
        val selected = profile.touchLayout.adjust(selectedButton)
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(locale.str(R.string.controls_editor_x))
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        offsetXdp = selected.offsetXdp - TouchButtonAdjust.OFFSET_STEP_DP))))
            }) { Text("−") }
            Text(selected.offsetXdp.toString())
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        offsetXdp = selected.offsetXdp + TouchButtonAdjust.OFFSET_STEP_DP))))
            }) { Text("+") }
            Text(locale.str(R.string.controls_editor_y))
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        offsetYdp = selected.offsetYdp - TouchButtonAdjust.OFFSET_STEP_DP))))
            }) { Text("−") }
            Text(selected.offsetYdp.toString())
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        offsetYdp = selected.offsetYdp + TouchButtonAdjust.OFFSET_STEP_DP))))
            }) { Text("+") }
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(locale.str(R.string.controls_editor_scale))
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        scalePercent = selected.scalePercent - TouchButtonAdjust.SCALE_STEP_PERCENT))))
            }) { Text("−") }
            Text("×" + String.format(Locale.US, "%.2f", selected.scalePercent / 100f))
            TextButton(onClick = {
                onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.withAdjust(
                    selectedButton, selected.copy(
                        scalePercent = selected.scalePercent + TouchButtonAdjust.SCALE_STEP_PERCENT))))
            }) { Text("+") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.controls_editor_reset_button),
                onClick = {
                    onUpdateProfile(profile.copy(
                        touchLayout = profile.touchLayout.resetButton(selectedButton)))
                },
                modifier = Modifier.weight(1f))
            QuietButton(locale.str(R.string.controls_editor_reset_all),
                onClick = {
                    onUpdateProfile(profile.copy(touchLayout = profile.touchLayout.resetAll()))
                },
                modifier = Modifier.weight(1f))
        }
        // ---- El mando Bluetooth ----
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(locale.str(R.string.controls_gamepad_title),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (!gamepadEnabled) ComingSoonChip()
        }
        Hint(locale.str(R.string.controls_gamepad_hint), size = 11.sp)
        if (gamepads.isEmpty()) {
            Hint(locale.str(R.string.controls_gamepad_none), size = 11.sp)
        } else {
            gamepads.forEach { gamepad ->
                Hint(locale.str(R.string.controls_gamepad_connected, gamepad.name), size = 11.sp)
            }
        }
        Text(locale.str(R.string.controls_gamepad_mapping_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.controls_gamepad_mapping_hint), size = 11.sp)
        mappingConflict?.let { conflict ->
            Hint(locale.str(R.string.controls_gamepad_conflict,
                locale.str(gameActionString(conflict))), size = 11.sp)
        }
        MAPPING_ACTIONS.forEach { action ->
            PickRow(locale.str(gameActionString(action)),
                PhysicalButton.ALL.map { it.toString() to PhysicalButton.label(it) },
                profile.gamepad.mapping.keyCodeFor(action)?.toString(),
                onSelect = { v ->
                    v.toIntOrNull()?.let { code ->
                        val next = profile.gamepad.mapping.assign(code, action)
                        if (next == null) {
                            // Ese botón físico ya es otra acción: se enseña
                            // cuál, para que el jugador lo libere primero.
                            mappingConflict = profile.gamepad.mapping.actionFor(code)
                        } else {
                            mappingConflict = null
                            onUpdateProfile(profile.copy(
                                gamepad = profile.gamepad.copy(mapping = next)))
                        }
                    }
                },
                fallback = PhysicalButton.label(GamepadMapping.defaultKeyFor(action)),
                enabled = gamepadEnabled)
        }
        QuietButton(locale.str(R.string.controls_gamepad_reset),
            onClick = {
                mappingConflict = null
                onUpdateProfile(profile.copy(
                    gamepad = profile.gamepad.copy(mapping = profile.gamepad.mapping.reset())))
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = gamepadEnabled)
        PickRow(locale.str(R.string.controls_gamepad_dead_zone),
            DEAD_ZONE_OPTIONS.map { it.toString() to "$it %" },
            profile.gamepad.deadZonePercent.toString(),
            onSelect = { v ->
                onUpdateProfile(profile.copy(gamepad = profile.gamepad.copy(
                    deadZonePercent = v.toIntOrNull()
                        ?: GamepadSettings.DEFAULT_DEAD_ZONE_PERCENT)))
            },
            fallback = "${GamepadSettings.DEFAULT_DEAD_ZONE_PERCENT} %",
            hint = locale.str(R.string.controls_gamepad_dead_zone_hint),
            enabled = gamepadEnabled)
        PickRow(locale.str(R.string.controls_gamepad_stick_scale),
            SENSITIVITY_OPTIONS.map { it.toString() to "$it %" },
            profile.gamepad.stickScalePercent.toString(),
            onSelect = { v ->
                onUpdateProfile(profile.copy(gamepad = profile.gamepad.copy(
                    stickScalePercent = v.toIntOrNull() ?: 100)))
            },
            fallback = "100 %",
            enabled = gamepadEnabled)
        PickRow(locale.str(R.string.controls_gamepad_vibration),
            VIBRATION_LEVELS.map { it.name to locale.str(vibrationString(it)) },
            profile.gamepad.vibration.name,
            onSelect = { v ->
                onUpdateProfile(profile.copy(gamepad = profile.gamepad.copy(
                    vibration = runCatching { VibrationLevel.valueOf(v) }
                        .getOrDefault(VibrationLevel.MEDIUM))))
            },
            fallback = locale.str(R.string.controls_gamepad_vibration_medium),
            enabled = gamepadEnabled)
        if (hasGyro) {
            SwitchRow(locale.str(R.string.controls_gamepad_gyro), profile.gamepad.gyroEnabled,
                note = locale.str(R.string.controls_gamepad_gyro_hint),
                onChange = {
                    onUpdateProfile(profile.copy(
                        gamepad = profile.gamepad.copy(gyroEnabled = it)))
                },
                enabled = gamepadEnabled)
            if (profile.gamepad.gyroEnabled) {
                PickRow(locale.str(R.string.controls_gamepad_gyro_sensitivity),
                    SENSITIVITY_OPTIONS.map { it.toString() to "$it %" },
                    profile.gamepad.gyroSensitivityPercent.toString(),
                    onSelect = { v ->
                        onUpdateProfile(profile.copy(gamepad = profile.gamepad.copy(
                            gyroSensitivityPercent = v.toIntOrNull() ?: 100)))
                    },
                    fallback = "100 %",
                    enabled = gamepadEnabled)
            }
        } else {
            Hint(locale.str(R.string.controls_gamepad_no_gyro), size = 11.sp)
        }
        Hint(locale.str(R.string.controls_host_hint), size = 11.sp)
        // ---- Exportar e importar el perfil de controles ----
        Hint(locale.str(R.string.controls_export_hint), size = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.controls_export), onClick = onExport,
                modifier = Modifier.weight(1f), enabled = hasPack)
            QuietButton(locale.str(R.string.controls_share),
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT,
                            locale.str(R.string.controls_share_subject, profile.titleId))
                        putExtra(Intent.EXTRA_TEXT, controlJsonText)
                    }
                    try {
                        context.startActivity(
                            Intent.createChooser(send, locale.str(R.string.controls_share_title)))
                    } catch (_: ActivityNotFoundException) {
                        // Sin app para compartir: el perfil sigue guardado.
                    }
                },
                modifier = Modifier.weight(1f))
        }
        if (!hasPack) Hint(locale.str(R.string.controls_export_no_pack), size = 11.sp)
        if (exportSavedPath != null) {
            Hint(locale.str(R.string.controls_saved, exportSavedPath), size = 11.sp)
            QuietButton(locale.str(R.string.common_ok), onClick = onDismissExportSaved,
                modifier = Modifier.fillMaxWidth())
        }
        if (exportFailed) {
            Hint(locale.str(R.string.controls_save_failed), size = 11.sp)
        }
        QuietButton(locale.str(R.string.controls_import),
            onClick = {
                onRequest(PickerRequest(PickerMode.FILE, setOf("json"), File("/storage"),
                    locale.str(R.string.controls_import),
                    onPicked = { f -> onImport(f) }))
            },
            modifier = Modifier.fillMaxWidth())
        Hint(locale.str(R.string.controls_import_hint), size = 11.sp)
        if (importStatus != null) {
            Hint(locale.str(controlImportString(importStatus)), size = 11.sp)
            QuietButton(locale.str(R.string.common_ok), onClick = onDismissImportStatus,
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * El audio de este juego (Fase 10 de "Fases 1 a 10"): el volumen, los dos
 * ajustes del renderizador que el host sí expone y el registro de errores
 * de audio.
 *
 * El volumen se guarda por juego, pero el host no tiene ningún interruptor
 * de volumen por juego: hoy no cambia el sonido (la ayuda lo dice). Los
 * dos ajustes del renderizador se escriben en env.txt al guardar y valen
 * en el próximo arranque (el host los lee solo al arrancar). Los errores
 * son los que dejó el registro del host al volver de un juego, más la
 * sesión que se pausó o se bloqueó sin volver; se muestran los 5 últimos.
 */
@Composable
private fun AudioSection(
    profile: GameTechnicalProfile,
    errors: List<AudioError>,
    onUpdateProfile: (GameTechnicalProfile) -> Unit,
    onClearErrors: () -> Unit,
) {
    val locale = LocalAppLocale.current
    val audio = profile.audio
    // Fase 5 de la misión: el volumen se guarda pero el host no tiene
    // ninguna fila de volumen por juego (el aplicador no lo escribe en
    // env.txt), así que el control se muestra deshabilitado y con el
    // chip, sin borrar el valor guardado.
    val volumeEnabled = InertControls.isEnabled(InertControls.AUDIO_VOLUME)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(locale.str(R.string.audio_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Hint(locale.str(R.string.audio_hint), size = 11.sp)
        // ---- El volumen de este juego (pasos de 5, de 0 a 100) ----
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(locale.str(R.string.audio_volume),
                color = if (volumeEnabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            if (!volumeEnabled) ComingSoonChip()
            TextButton(onClick = {
                onUpdateProfile(profile.copy(audio = audio.copy(
                    volumePercent = (audio.volumePercent - AudioSettings.VOLUME_STEP)
                        .coerceIn(AudioSettings.VOLUME_MIN, AudioSettings.VOLUME_MAX))))
            }, enabled = volumeEnabled) { Text("−") }
            Text("${audio.volumePercent} %")
            TextButton(onClick = {
                onUpdateProfile(profile.copy(audio = audio.copy(
                    volumePercent = (audio.volumePercent + AudioSettings.VOLUME_STEP)
                        .coerceIn(AudioSettings.VOLUME_MIN, AudioSettings.VOLUME_MAX))))
            }, enabled = volumeEnabled) { Text("+") }
        }
        Hint(locale.str(R.string.audio_volume_hint), size = 11.sp)
        // ---- Los fotogramas de recuperación del renderizador ----
        PickRow(locale.str(R.string.audio_catchup),
            listOf("default" to locale.str(R.string.audio_catchup_default)) +
                AudioSettings.CATCHUP_OPTIONS.map { it.toString() to "$it" },
            audio.audrenCatchupFrames?.toString(),
            onSelect = { v ->
                onUpdateProfile(profile.copy(audio = audio.copy(
                    audrenCatchupFrames = if (v == "default") null else v.toIntOrNull())))
            },
            fallback = locale.str(R.string.audio_catchup_default),
            hint = locale.str(R.string.audio_catchup_hint))
        // ---- Los búferes de audio de los vídeos ----
        PickRow(locale.str(R.string.audio_movie_slots),
            listOf("default" to locale.str(R.string.audio_movie_slots_default)) +
                AudioSettings.MOVIE_SLOTS_OPTIONS.map { it.toString() to "$it" },
            audio.movieAudioSlots?.toString(),
            onSelect = { v ->
                onUpdateProfile(profile.copy(audio = audio.copy(
                    movieAudioSlots = if (v == "default") null else v.toIntOrNull())))
            },
            fallback = locale.str(R.string.audio_movie_slots_default),
            hint = locale.str(R.string.audio_movie_slots_hint))
        // ---- El registro de errores de audio ----
        Text(locale.str(R.string.audio_errors_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (errors.isEmpty()) {
            Hint(locale.str(R.string.audio_errors_none), size = 11.sp)
        } else {
            errors.take(5).forEach { error ->
                val sounding = when (error.sounding) {
                    true -> " (" + locale.str(R.string.compatreport_text_audio_sounding) + ")"
                    false -> " (" + locale.str(R.string.compatreport_text_audio_silent) + ")"
                    null -> ""
                }
                val detail = if (error.detail.isNotBlank()) " — " + error.detail else ""
                Hint(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(error.at)) +
                    " — " + locale.str(audioErrorKindString(error.kind)) + detail + sounding,
                    size = 11.sp)
            }
            if (errors.size > 5) {
                Hint(locale.str(R.string.audio_errors_more, errors.size - 5), size = 11.sp)
            }
            QuietButton(locale.str(R.string.audio_errors_clear), onClick = onClearErrors,
                modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * 运行前配置（数据包的 env.txt，下次运行生效）：游戏语言与 Vulkan 驱动，选项来自包内的清单文件。
 * 驱动有两个来源：数据包自己带的（写在 drivers.txt 里，宿主在自己旁边找它）和玩家装在 App 里的
 * （在 App 的私有目录里，按绝对路径写进 env.txt）。
 */
@Composable
private fun RunOptions(
    installed: List<Driver>,
    options: RunOptionsSnapshot?,
    failure: Throwable?,
    fpsTarget: Int,
    onSelectLanguage: (String?) -> Unit,
    onSelectDriver: (String?) -> Unit,
    onSelectFpsTarget: (Int) -> Unit,
    onSelectReplay: (EnvSwitchChoice) -> Unit,
    onSelectMenuButton: (EnvSwitchChoice) -> Unit,
    onSelectMovieFast: (EnvSwitchChoice) -> Unit,
    externalDisplay: Boolean,
    onSelectExternalDisplay: (Boolean) -> Unit,
) {
    val systemDriver = stringResource(R.string.driver_system_default)
    val follow = stringResource(R.string.lib_replay_follow)
    val switchChoices = listOf(
        "" to follow,
        "1" to stringResource(R.string.lib_replay_on),
        "0" to stringResource(R.string.lib_replay_off),
    )
    fun valueOf(choice: EnvSwitchChoice) = when (choice) {
        EnvSwitchChoice.ON -> "1"
        EnvSwitchChoice.OFF -> "0"
        EnvSwitchChoice.FOLLOW -> ""
    }
    fun choiceOf(value: String) = when (value) {
        "1" -> EnvSwitchChoice.ON
        "0" -> EnvSwitchChoice.OFF
        else -> EnvSwitchChoice.FOLLOW
    }
    if (options != null) {
        PickRow(stringResource(R.string.lib_section_language), options.languages, options.language,
            onSelect = onSelectLanguage, fallback = systemDriver)
        PickRow(stringResource(R.string.driver_section),
            options.driverChoices(installed.map { it.library.absolutePath to it.label })
                .map { (value, name) -> value to (name ?: systemDriver) }, options.driver,
            // the device's own driver is an empty value, not the absence of the row: the app keeps that choice
            // (an absent row is where the default driver goes)
            onSelect = { value -> onSelectDriver(value) }, fallback = systemDriver,
            hint = stringResource(R.string.driver_pick_hint))
        // 帧率限制：写数据包 settings.txt 的 fps_target=，下次启动生效。只有部分游戏支持（描述里说明）
        PickRow(stringResource(R.string.lib_fps_target),
            listOf("0" to stringResource(R.string.lib_fps_target_game), "60" to "60", "30" to "30"),
            fpsTarget.toString(),
            onSelect = { onSelectFpsTarget(it.toIntOrNull() ?: 0) }, fallback = stringResource(R.string.lib_fps_target_game),
            hint = stringResource(R.string.lib_fps_target_hint))
        PickRow(stringResource(R.string.lib_mt_replay), switchChoices, valueOf(options.replay),
            onSelect = { onSelectReplay(choiceOf(it)) }, fallback = follow,
            hint = stringResource(R.string.lib_mt_replay_hint))
        PickRow(stringResource(R.string.lib_menu_button), switchChoices, valueOf(options.menuButton),
            onSelect = { onSelectMenuButton(choiceOf(it)) }, fallback = follow,
            hint = stringResource(R.string.lib_menu_button_hint))
        PickRow(stringResource(R.string.lib_movie_fast), switchChoices, valueOf(options.movieFast),
            onSelect = { onSelectMovieFast(choiceOf(it)) }, fallback = follow,
            hint = stringResource(R.string.lib_movie_fast_hint))
        // 外接屏：两态开关（它没有档案值可跟随）。开了之后游戏画上插着的显示器，本机变手柄；
        // 旧运行库的游戏要先「重新构建」一次（游戏页），运行库不支持时开了也只是不开。
        SwitchRow(stringResource(R.string.drawer_external_display), options.externalDisplay,
            note = stringResource(R.string.lib_external_display_hint),
            onChange = onSelectExternalDisplay)
    } else {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
    }
    failure?.let { Hint(failureText(LocalAppLocale.current, it), size = 11.sp) }
}

    /**
     * 存档（库页侧）：导出成一个 zip 交给系统文件管理器选地方，导入从系统文件管理器选一个 zip 换进去。
     *
     * 活存档是应用自己的文件（宿主把它挂在 filesDir/save/<titleId>），所以这里直接动它：不写请求文件，
     * 也不用等下次启动游戏。回到库页时游戏已经退出，它不再往存档里写。
     */
    @Composable
    private fun SaveRows(ported: Ported, gameName: String, repository: SaveRepository, io: SaveIo,
                         onToast: (String) -> Unit, showHeading: Boolean = true) {
        val locale = LocalAppLocale.current
        val scope = rememberCoroutineScope()
        val titleId = ported.titleId

        var busy by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf("") }          // 上一次做了什么（留在面板里，不只弹一下）
        var pendingImport by remember { mutableStateOf<SaveSource?>(null) }

        fun doExport(target: SaveTarget) {
            busy = true
            scope.launch {
                val r = repository.export(titleId, gameName, target)
                busy = false
                r.onSuccess {
                    note = locale.str(R.string.lib_exported)
                    onToast(note)
                }.onFailure {
                    note = locale.str(R.string.lib_export_failed, failureText(locale, it))
                    onToast(note)
                }
            }
        }

        fun doImport(source: SaveSource) {
            busy = true
            scope.launch {
                val r = repository.import(titleId, source)
                busy = false
                r.onSuccess {
                    note = locale.str(R.string.lib_imported)
                    onToast(note)
                }.onFailure {
                    note = locale.str(R.string.lib_pack_import_failed, failureText(locale, it))
                    onToast(note)
                }
            }
        }

        // 导出：系统文件管理器（"另存为"）让玩家挑地方，包直接写进去，中间没有放包的地方
        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) doExport(io.target(uri))
        }

        // 导入：系统文件管理器让玩家挑一个包（哪儿来的都行）
        val importLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val source = io.source(uri)
            val other = repository.titleIdInPackage(source.name)
            if (other != null && !other.equals(titleId, ignoreCase = true)) {
                onToast(locale.str(R.string.lib_other_games_save, other))
            } else {
                pendingImport = source
            }
        }

        if (showHeading) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Text(locale.str(R.string.lib_section_saves), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(locale.str(R.string.lib_export_saves), onClick = {
                exportLauncher.launch(repository.suggestedPackageName(titleId, gameName))
            }, modifier = Modifier.weight(1f), enabled = !busy)
            QuietButton(locale.str(R.string.lib_import_saves), onClick = {
                importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            }, modifier = Modifier.weight(1f), enabled = !busy)
        }
        if (note.isNotEmpty()) Hint(note, size = 11.sp)

        // 换进去就是换掉现在的进度：没有备份可退，先问一遍
        pendingImport?.let { source ->
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                title = { Text(locale.str(R.string.lib_import_confirm)) },
                text = { Text(locale.str(R.string.lib_import_confirm_body, source.name)) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingImport = null
                        doImport(source)
                    }) { Text(locale.str(R.string.common_import), color = NxPalette.Building) }
                },
                dismissButton = { TextButton(onClick = { pendingImport = null }) { Text(locale.str(R.string.common_cancel)) } },
            )
        }
    }
