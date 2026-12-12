package com.nx.android.feature.builds

import androidx.compose.material3.Checkbox
import com.nx.android.domain.porting.PortPhase

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.agent.ui.AgentEntry
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.domain.ALIAS_AUTO
import com.nx.android.domain.BuildOptions
import com.nx.android.domain.ConfigSelector
import com.nx.android.domain.GameConfig
import com.nx.android.domain.GameFile
import com.nx.android.domain.GameFolderScanner
import com.nx.android.domain.GameProfilePreset
import com.nx.android.domain.VULKAN_DRIVER_SYSTEM
import com.nx.android.domain.drivers.Driver
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GameInfo
import com.nx.android.data.library.GameProfile
import com.nx.android.domain.GameProfileStatus
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameRead
import com.nx.android.domain.GameStatus
import com.nx.android.domain.InertControls
import com.nx.android.domain.LibraryLogic
import com.nx.android.domain.Ported
import com.nx.android.app.AppActions
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.components.ComingSoonChip
import com.nx.android.core.ui.components.Hint
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.core.ui.components.PickRow
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.components.CompatCard
import com.nx.android.core.ui.components.Section
import com.nx.android.core.ui.components.StatusDot
import com.nx.android.core.ui.components.rememberPageScroll
import com.nx.android.core.ui.elapsedSecs
import com.nx.android.data.DeviceCapsReader
import com.nx.android.domain.CompatibilityCheck
import com.nx.android.core.ui.theme.GlassPanel
import com.nx.android.core.ui.theme.NxPalette
import java.io.File

/** A filename that includes a title ID must agree with the card being rebuilt. Renamed files are allowed. */
private fun sourceMatchesTarget(target: File, candidate: File): Boolean {
    val expected = GameIdentity.titleIdIn(target.name) ?: return true
    return LibraryLogic.sourceMatchesTitle(candidate.name, expected)
}

/**
 * 构建页：发起与跟踪移植的工作台，按移植的顺序排卡——目标（游戏与它的参数）、进度与取消、产物、日志、历史。
 * 游戏库里点「▶ 构建」把游戏带进来（buildsTarget）；开始按钮在这里，前提的检查与说明也在这里。
 *
 * 档案的处理弹窗（在线更新还是本地导入）不在这里画：它要盖住整屏，画在页面里只盖得到顶栏与内容之间
 * 那一条缝（页面是滚动列，遮罩跟着列走）。这里只报一个意图，外层那一层拿它把弹框画在整屏上。
 */
@Composable
fun BuildsRoute(viewModel: BuildsViewModel, keys: String, envReady: Boolean,
                actions: AppActions, onRequest: (PickerRequest) -> Unit, onLog: (String) -> Unit,
                onOpenProfiles: () -> Unit, onOpenGameList: () -> Unit, onOpenAgent: () -> Unit = {},
                onOpenSettings: () -> Unit = {}, agentVisible: Boolean = true) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = LocalAppLocale.current
    // Switch One: lo que este teléfono tiene (Vulkan, Turnip, RAM, espacio): se lee una
    // sola vez al entrar a la página y se pasa hacia abajo, hasta la tarjeta del juego.
    val context = LocalContext.current
    val caps = remember { DeviceCapsReader.read(context) }
    LaunchedEffect(uiState.running) { if (uiState.running) viewModel.buildStarted() }
    // 档案：玩家可能刚导入过，进页面时读一次回执
    LaunchedEffect(Unit) { viewModel.refreshProfiles() }
    // 页面自己要说的话（没有档案的游戏被勾上了实验性移植；el auto-perfil se
    // aplicó en el primer port）：屏幕把它念出来
    LaunchedEffect(viewModel.noticeSeq) {
        when (viewModel.notice) {
            BuildsNotice.EXPERIMENTAL_AUTO -> {
                viewModel.clearNotice()
                actions.onToast(locale.str(R.string.builds_experimental_auto))
            }
            BuildsNotice.AUTO_PROFILE_APPLIED -> {
                viewModel.clearNotice()
                actions.onToast(locale.str(R.string.autoprofile_applied_toast))
            }
            null -> Unit
        }
    }
    BuildsScreen(viewModel.library, viewModel, uiState, keys, envReady, actions,
        caps = caps, onRequest = onRequest, onLog = onLog,
        onImportProfiles = onOpenProfiles, onOpenGameList = onOpenGameList,
        onOpenAgent = onOpenAgent, onOpenSettings = onOpenSettings, agentVisible = agentVisible)
}

@Composable
private fun BuildsScreen(lib: LibraryState, viewModel: BuildsViewModel, uiState: BuildsUiState,
                         keys: String, envReady: Boolean, actions: AppActions,
                         caps: CompatibilityCheck.DeviceCaps,
                         onRequest: (PickerRequest) -> Unit, onLog: (String) -> Unit,
                         onImportProfiles: () -> Unit, onOpenGameList: () -> Unit,
                         onOpenAgent: () -> Unit, onOpenSettings: () -> Unit = {},
                         agentVisible: Boolean = true) {
    val locale = LocalAppLocale.current
    val running = uiState.running
    val target = uiState.target?.let(::File) ?: uiState.gameFile.takeIf { running }?.let { File(it) }
    val selected = uiState.history.firstOrNull { it.id == viewModel.selectedBuildId }
    val current = uiState.history.firstOrNull { it.id == viewModel.port.buildId }
    // El resultado del escaneo de carpeta: null = sin diálogo.
    var scanResults by remember { mutableStateOf<List<GameFolderScanner.ScannedGame>?>(null) }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberPageScroll()).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            selected != null -> TaskDetail(
                lib, selected, viewModel, actions, onLog,
                active = selected.id == viewModel.port.buildId && running,
                onBack = { viewModel.closeBuild() },
            )
            target != null && viewModel.preparing && !running ->
                TargetCard(lib, uiState, viewModel, keys, envReady, target, actions, onRequest, onOpenSettings, caps = caps)
            current != null -> TaskDetail(
                lib, current, viewModel, actions, onLog,
                active = running,
                onBack = { viewModel.closeBuild() },
            )
            running -> ProgressCard(uiState, actions)
            else -> {
                Section(stringResource(R.string.builds_start_title)) {
                    Text(stringResource(R.string.builds_start_hint), style = MaterialTheme.typography.bodyMedium)
                    // 档案：App 不带档案，玩家自己导入一份。没有档案的时候，移植只能盲猜
                    val profiles = viewModel.profilesCount
                    val ported = viewModel.profilesPorted
                    if (profiles > 0) {
                        Hint(
                            if (ported > 0) stringResource(R.string.builds_profiles_ready_ported, profiles, ported)
                            else stringResource(R.string.builds_profiles_ready, profiles),
                            size = 11.sp,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.builds_profiles_missing), style = MaterialTheme.typography.bodySmall,
                                color = NxPalette.Building)
                            TextButton(
                                onClick = onImportProfiles,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 30.dp),
                            ) {
                                Text(stringResource(R.string.builds_profiles_import),
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    // prod.keys：无 [标题ID] 标签的文件靠它识别，移植的解包也靠它（弱提示，不拦着选文件）
                    if (keys.isBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.builds_keys_missing), style = MaterialTheme.typography.bodySmall,
                                color = NxPalette.Building)
                            TextButton(
                                onClick = onOpenSettings,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 30.dp),
                            ) {
                                Text(stringResource(R.string.builds_keys_setup),
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    // The main action and the secondary one: picking the file is what this page is for, the list is there to be read
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CapsuleButton(stringResource(R.string.builds_choose_game_file), onClick = {
                            onRequest(PickerRequest(PickerMode.FILE, GAME_FILE_EXTENSIONS, viewModel.gamePickerStart(),
                                locale.str(R.string.builds_choose_game_file), onPicked = { viewModel.setTarget(it) }))
                        }, modifier = Modifier.weight(1f))
                        QuietButton(stringResource(R.string.builds_scan_folder), onClick = {
                            onRequest(PickerRequest(PickerMode.DIR, emptySet(), viewModel.gamePickerStart(),
                                locale.str(R.string.builds_scan_folder_pick), onPicked = { dir ->
                                    viewModel.rememberGameFolderDir(dir)
                                    scanResults = GameFolderScanner.scan(dir)
                                }))
                        })
                        QuietButton(stringResource(R.string.builds_game_list), onClick = onOpenGameList)
                    }
                    // Los últimos juegos elegidos: tocar uno lo pone como destino sin buscar el archivo.
                    val recentFiles = viewModel.recentGameFiles()
                    if (recentFiles.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(R.string.builds_recent_files),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            recentFiles.forEach { f ->
                                TextButton(
                                    onClick = { viewModel.setTarget(f) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.heightIn(min = 30.dp),
                                ) {
                                    Text(
                                        f.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (uiState.history.isNotEmpty()) History(uiState, viewModel)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    // 助手的入口：贴在页面的右下角，不拖。它在滚动列外面，滚到哪儿都在那儿
    Box(Modifier.align(Alignment.BottomEnd).padding(24.dp)) {
        if (agentVisible) {
            AgentEntry(onClick = onOpenAgent)
        }
    }
    // El resultado del escaneo de carpeta: tocar un archivo lo pone como destino.
    scanResults?.let { results ->
        GameFolderScanDialog(
            results = results,
            onPick = { f -> scanResults = null; viewModel.setTarget(f) },
            onDismiss = { scanResults = null },
        )
    }
    }
}

@Composable
private fun TaskDetail(lib: LibraryState, record: PortState.Record, viewModel: BuildsViewModel,
                       actions: AppActions, onLog: (String) -> Unit, active: Boolean,
                       onBack: () -> Unit) {
    val lines = viewModel.logTail(record.id)
    // 取消移植要先问一句：这会掐掉正在跑的构建，误点了就没了
    var confirmCancel by remember { mutableStateOf(false) }
    // 进行中的这一轮：秒表从它的起点算（record.seconds 是结束时才写下的时长，进行中永远是 0）
    val secs = if (active) elapsedSecs(record.startedAt) else record.seconds
    Section(stringResource(R.string.builds_result)) {
        Text(File(record.game).name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        // 状态与用时在同一行：名字下面就是「什么结果、多久」
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhaseChip(if (active) PortPhase.RUNNING else record.phase)
            Text(
                stringResource(R.string.builds_history_seconds, (secs / 60).toString(), (secs % 60).toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (active) {
            // 阶段名与进度条要等移植器报出阶段才有；取消按钮不能等它——开局那一段也得能中止
            if (viewModel.port.stageName.isNotEmpty()) {
                Text(viewModel.port.stageName, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { viewModel.port.progress }, modifier = Modifier.fillMaxWidth().height(6.dp))
            }
            QuietButton(stringResource(R.string.builds_cancel_port), { confirmCancel = true }, modifier = Modifier.fillMaxWidth())
        }
        record.config?.let { config ->
            val options = listOfNotNull(
                stringResource(R.string.builds_touch_game).takeIf { config.touch },
                stringResource(R.string.builds_60fps).takeIf { config.fps60 },
                stringResource(R.string.builds_experimental).takeIf { config.experimental },
                stringResource(R.string.damaged_allow).takeIf { config.allowDamaged },
                stringResource(R.string.tex_transcode_allow).takeIf { config.textureTranscode },
                if (config.aliasHeadroom >= 0) stringResource(R.string.builds_alias_short, config.aliasHeadroom) else null,
                config.vulkanDriver.takeIf { it.isNotBlank() }?.let { vkd ->
                    stringResource(R.string.autoprofile_driver_short, when (vkd) {
                        VULKAN_DRIVER_SYSTEM -> stringResource(R.string.driver_system_default)
                        else -> viewModel.installedDrivers.firstOrNull { it.library.absolutePath == vkd }?.label
                            ?: File(vkd).name
                    })
                },
                stringResource(R.string.builds_mt_replay).takeIf { config.mtReplay },
                stringResource(R.string.builds_low_mem).takeIf { config.lowMem },
                config.sharedFont.takeIf { it.isNotBlank() }?.let { stringResource(R.string.builds_shared_font_short, File(it).name) },
            ).ifEmpty { listOf(stringResource(R.string.builds_default_options)) }
            Hint(stringResource(R.string.builds_used_options, options.joinToString(" · ")))
        }
        if (record.legacy) Text(stringResource(R.string.builds_log_legacy), style = MaterialTheme.typography.bodySmall)
        else if (!record.logAvailable) Text(stringResource(R.string.builds_log_unavailable), style = MaterialTheme.typography.bodySmall,
            color = NxPalette.Danger)
        LogTail(lines)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onLog(record.id) }) { Text(stringResource(R.string.builds_log_view)) }
            if (record.logAvailable && lines.isNotEmpty()) TextButton(onClick = { actions.onShareBuildLog(record.id) }) {
                Text(stringResource(R.string.builds_log_share))
            }
        }
        // 这里不放「运行」：产物可能已经被删了，跑之前得重新判断。游戏库那边才是跑游戏的地方
        if (record.phase != PortPhase.DONE && lib.portOf(File(record.game)) != null)
            Hint(stringResource(R.string.builds_old_pack_still_usable))
        // 底部一行：再次构建与返回并排，一样宽。还在跑的时候没有返回——这一页只剩这一件事
        if (!active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(stringResource(R.string.builds_build_again), {
                val file = File(record.game)
                // El reintento parte de las opciones guardadas del juego, no de
                // la foto del intento fallido: record.config ya no sabe del
                // interruptor que el jugador prendió en la tarjeta después de
                // ese porteo (y la tarjeta se reinicia con esa foto). Solo
                // cuando no hay nada guardado se usa la foto del registro.
                viewModel.setTarget(
                    file,
                    BuildOptions.retryConfig(if (lib.hasConfig(file)) lib.configOf(file) else null, record.config),
                    savedConfigMissing = record.config == null,
                )
            }, modifier = Modifier.weight(1f))
            QuietButton(stringResource(R.string.common_back), onBack, modifier = Modifier.weight(1f))
        }
    }
    if (confirmCancel) CancelConfirmDialog(onCancel = actions.onCancelPort, onDismiss = { confirmCancel = false })
}

/**
 * 取消移植的确认框：结果卡与进度卡上是同一个动作，就用同一个问法。
 * The confirmation for cancelling a port: the result card and the progress card ask the same way.
 */
@Composable
private fun CancelConfirmDialog(onCancel: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.builds_cancel_confirm_title)) },
        text = { Text(stringResource(R.string.builds_cancel_confirm_text)) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onCancel() }) {
                Text(stringResource(R.string.builds_cancel_port), color = NxPalette.Danger)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * Lo que el escaneo de carpeta encontró: los juegos de esa carpeta,
 * agrupados por title ID con la base primero. Tocar un archivo lo pone
 * como destino del port (y recuerda la carpeta). Un archivo sin title ID
 * en el nombre sale en su propio grupo como sin identificar.
 */
@Composable
private fun GameFolderScanDialog(
    results: List<GameFolderScanner.ScannedGame>,
    onPick: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.builds_scan_title)) },
        text = {
            if (results.isEmpty()) {
                Text(stringResource(R.string.builds_scan_empty))
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(results) { game ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                game.name + (game.titleId?.let { " [$it]" } ?: ""),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            if (game.titleId == null) {
                                Text(
                                    stringResource(R.string.builds_scan_unknown),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            game.files.forEach { f ->
                                Text(
                                    f.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().clickable { onPick(f) }
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

// ---- 目标卡（未运行时）：游戏与参数，开始按钮 ------------------------------------------------------------------

@Composable
private fun TargetCard(lib: LibraryState, port: BuildsUiState, viewModel: BuildsViewModel, keys: String, envReady: Boolean,
                       f: File, actions: AppActions, onRequest: (PickerRequest) -> Unit,
                       onOpenSettings: () -> Unit = {}, caps: CompatibilityCheck.DeviceCaps) {
    val locale = LocalAppLocale.current
    val status = lib.statusOf(f)
    var cfg by remember(f.absolutePath, viewModel.preparedConfig) {
        mutableStateOf(viewModel.preparedConfig ?: lib.configOf(f))
    }
    // 配置默认展开：选中游戏后玩家一眼看到当前选项
    var configOpen by remember(f.absolutePath) { mutableStateOf(true) }
    val storageOk = actions.storageOk()
    val canStart = f.isFile && f.canRead() && envReady && storageOk && !port.running && keys.isNotBlank() && status != GameStatus.PORTING
    val info = viewModel.gameInfo.info
    // Switch One: el chequeo de compatibilidad — el perfil del juego elegido y lo que
    // este teléfono tiene: el veredicto sale antes de portar (el tamaño del archivo
    // base es lo que mira el espacio libre).
    val profile = info?.titleId?.takeIf { it.isNotEmpty() }?.let { lib.profileOf(it) }
    val compat = remember(info?.titleId, f.length(), caps) {
        CompatibilityCheck.check(profile, info, caps, gameFileSizeBytes = f.length())
    }

    // 三张卡，一件事一张：目标（是哪个游戏、文件在哪）· 识别到的文件 · 构建选项
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section(stringResource(R.string.builds_target)) {
            // 身份块：状态徽章、游戏名、title ID、库的状态
            TargetIdentity(f, info, status, lib.portOf(f), profile)

            // 来源行：文件在哪（整条路径，省略中间的目录；按一下看全的）＋ 更换 / 清除
            // 名字就是文件名的时候（没有档案），路径只给到文件夹——文件名上面已经写着
            val source = if (info?.name?.isNotEmpty() == true) f.absolutePath else (f.parentFile?.path ?: f.absolutePath)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.builds_source, shortPath(source)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { actions.onToast(f.absolutePath) },
                )
                QuietButton(stringResource(R.string.builds_change), onClick = {
                    onRequest(PickerRequest(PickerMode.FILE, GAME_FILE_EXTENSIONS,
                        viewModel.gamePickerStart(), locale.str(R.string.builds_choose_game_file),
                        onPicked = { nf ->
                            if (sourceMatchesTarget(f, nf)) viewModel.setTarget(nf)
                            else actions.onToast(locale.str(R.string.lib_source_mismatch))
                        }))
                })
                QuietButton(stringResource(R.string.builds_clear), onClick = { viewModel.setTarget(null) })
            }
            if (viewModel.preparedConfigWasMissing) Hint(stringResource(R.string.builds_config_missing_saved))
        }

        // Switch One: el chequeo de compatibilidad, antes de portar. El botón de portar
        // no se bloquea: el aviso es lo que cambia.
        CompatCard(compat, modifier = Modifier.fillMaxWidth())

        // Ítem 3 de rendimiento: el auto-perfil por hardware — lo que este
        // teléfono elegiría para este juego y por qué, con el botón para
        // aplicarlo cuando la tarjeta todavía no lo lleva puesto.
        viewModel.autoProfile?.let { decision ->
            AutoProfileCard(decision, cfg, onApply = {
                viewModel.applyAutoProfileNow(f, cfg)?.let { cfg = it }
            })
        }

        // 识别到的文件：移植器认出了什么、从哪认出的、这一轮打哪个版本，以及文件该怎么放
        val readError = viewModel.gameInfo.error
        if (info != null || viewModel.gameInfo.reading || readError != null) {
            Section(stringResource(R.string.builds_files_title)) {
                when {
                    viewModel.gameInfo.reading -> Hint(stringResource(R.string.builds_files_reading))
                    // 读取失败：原因就地给出（porter 的原文，不翻译），不弹窗、不拦着构建
                    readError != null -> {
                        Text(stringResource(R.string.builds_inspect_failed),
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                            color = NxPalette.Danger, fontSize = 11.sp)
                        Text(
                            when {
                                readError.message.isNotEmpty() -> readError.message
                                readError.kind == GameRead.Kind.ENV_NOT_READY -> stringResource(R.string.builds_inspect_env_not_ready)
                                readError.kind == GameRead.Kind.TIMEOUT -> stringResource(R.string.builds_inspect_timeout)
                                else -> stringResource(R.string.builds_inspect_no_answer)
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                        // 这类失败配上（或修好）prod.keys 就能读：给指引与设置入口
                        if (readError.mentionsKeys) {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.builds_keys_for_error), style = MaterialTheme.typography.bodySmall,
                                    fontSize = 11.sp, color = NxPalette.Building)
                                TextButton(
                                    onClick = onOpenSettings,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.heightIn(min = 30.dp),
                                ) {
                                    Text(stringResource(R.string.builds_keys_setup),
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    info != null -> {
                        if (info.base.isNotEmpty()) {
                            FileLine(stringResource(R.string.builds_files_base), info.base,
                                onClick = { actions.onToast(info.base) })
                        }
                        FileList(stringResource(R.string.builds_files_update), info.updates, actions)
                        FileList(stringResource(R.string.builds_files_dlc), info.dlc, actions)
                        if (info.packVersion.isNotEmpty()) {
                            Text(stringResource(R.string.builds_info_pack, info.packVersion),
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
                        }
                        Hint(stringResource(R.string.builds_files_hint), size = 11.sp)
                        // 档案包：这一版有、玩家那一份没有（提示去导入，不拦着构建）
                        if (viewModel.packStale) Text(
                            stringResource(R.string.builds_profiles_pack_stale),
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp, color = NxPalette.Building,
                        )
                    }
                }
            }
        }

        // 构建选项：选项（可收起）与开始按钮
        OptionsCard(open = configOpen, onToggle = { configOpen = !configOpen }) {
            if (configOpen) {
                ConfigRow(stringResource(R.string.builds_touch_game), cfg.touch,
                    onChange = { cfg = cfg.copy(touch = it); lib.setConfig(f, cfg) })
                ConfigRow(stringResource(R.string.builds_60fps), cfg.fps60,
                    onChange = { cfg = cfg.copy(fps60 = it); lib.setConfig(f, cfg) })
                // La capa universal (Fase 6, producto): sin perfil y sin etapa de porteo; el host universal carga
                // el juego con las constantes deducidas de sus archivos (game.cfg del paquete), sus shaders se
                // traducen en el teléfono y, si una corrida falla, el siguiente paquete aplica solo la recuperación.
                // El texto de ayuda es el aviso honesto de beta: qué esperar y qué hacer si falla.
                ConfigRow(stringResource(R.string.builds_universal), cfg.universal,
                    onChange = { cfg = cfg.copy(universal = it); lib.setConfig(f, cfg) })
                Hint(stringResource(R.string.builds_universal_hint), size = 11.sp)
                // Jugar sin portear (Fase 3): para un juego sin perfil el port experimental no es una opción que el jugador
                // elija — el porter lo hace así siempre (BuildOptions.withExperimental lo marca solo) — así que la casilla se
                // sustituye por la etiqueta «Perfil automático (experimental)» y lo que la encuesta adivinó.
                if (info?.experimental == true) {
                    Text(stringResource(R.string.autoprofile_label),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Hint(stringResource(R.string.autoprofile_game_hint), size = 11.sp)
                } else {
                    ConfigRow(stringResource(R.string.builds_experimental), cfg.experimental,
                        onChange = { cfg = cfg.copy(experimental = it); lib.setConfig(f, cfg) })
                }
                ConfigRow(stringResource(R.string.damaged_allow), cfg.allowDamaged,
                    onChange = { cfg = cfg.copy(allowDamaged = it); lib.setConfig(f, cfg) })
                Hint(stringResource(R.string.damaged_allow_hint), size = 11.sp)
                // La transcodificación de texturas BC (Fase 5 de la misión
                // del transcodificador): el host ya transcodifica
                // (nvn_bc_transcode, Fases 1–4), así que el interruptor
                // está vivo y el pedido llega al port como cualquier otro
                // ajuste; el valor guardado de antes se respeta.
                ConfigRow(stringResource(R.string.tex_transcode_allow), cfg.textureTranscode,
                    onChange = { cfg = cfg.copy(textureTranscode = it); lib.setConfig(f, cfg) })
                Hint(stringResource(R.string.tex_transcode_allow_hint), size = 11.sp)
                AliasRow(cfg.aliasHeadroom) { cfg = cfg.copy(aliasHeadroom = it); lib.setConfig(f, cfg) }
                Hint(stringResource(R.string.builds_alias_hint), size = 11.sp)
                // Ítem 3 de rendimiento: el controlador Vulkan que se empaqueta
                // en el port (Auto = decide el perfil; Sistema = el del
                // dispositivo aunque el perfil pida Turnip; Turnip = la .so
                // instalada que se empaqueta). El auto-perfil lo preselecciona.
                DriverRow(cfg.vulkanDriver, viewModel.installedDrivers) { cfg = cfg.copy(vulkanDriver = it); lib.setConfig(f, cfg) }
                Hint(stringResource(R.string.autoprofile_driver_hint), size = 11.sp)
                // Ítem 3 de rendimiento: la repetición multihilo del port (antes
                // no tenía interruptor en esta tarjeta: solo existía el texto).
                // El auto-perfil la preselecciona; en el detalle del juego se
                // puede cambiar por lanzamiento sin volver a portar.
                ConfigRow(stringResource(R.string.builds_mt_replay), cfg.mtReplay,
                    onChange = { cfg = cfg.copy(mtReplay = it); lib.setConfig(f, cfg) })
                Hint(stringResource(R.string.builds_mt_replay_hint), size = 11.sp)
                // 玩家自己的覆盖：系统字体、固件 dump、多线程回放
                PathOptionRow(
                    label = stringResource(R.string.builds_shared_font),
                    value = cfg.sharedFont,
                    empty = stringResource(R.string.builds_shared_font_default),
                    onPick = {
                        onRequest(PickerRequest(PickerMode.FILE, setOf("ttf"), null,
                            locale.str(R.string.builds_shared_font_pick), onPicked = { file ->
                                cfg = cfg.copy(sharedFont = file.absolutePath); lib.setConfig(f, cfg)
                            }))
                    },
                    onClear = { cfg = cfg.copy(sharedFont = ""); lib.setConfig(f, cfg) },
                )
                Hint(stringResource(R.string.builds_shared_font_hint), size = 11.sp)
                // 固件是整机级的一份，设置页管：这里只管这一轮游戏的事
                // 内存紧张的机器：着色器翻译少开几个进程，慢一些，但不被系统杀
                ConfigRow(stringResource(R.string.builds_low_mem), cfg.lowMem,
                    onChange = { cfg = cfg.copy(lowMem = it); lib.setConfig(f, cfg) })
                Hint(stringResource(R.string.builds_low_mem_hint), size = 11.sp)
            }

            if (!canStart) {
                // Sin motivo que decir (p. ej. el juego se está portando: el botón de
                // abajo ya lo dice) no se pinta un Text vacío.
                val blockedReason: String? = when {
                    !envReady -> stringResource(R.string.builds_need_env)
                    !storageOk -> stringResource(R.string.builds_need_storage)
                    keys.isBlank() -> stringResource(R.string.builds_need_keys)
                    !f.isFile -> stringResource(R.string.builds_source_missing)
                    !f.canRead() -> stringResource(R.string.builds_needs_storage)
                    port.running -> stringResource(R.string.builds_one_at_a_time, File(port.gameFile).name)
                    else -> null
                }
                if (blockedReason != null) {
                    Text(
                        blockedReason,
                        color = NxPalette.Building, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (status != GameStatus.PORTING) {
                CapsuleButton(stringResource(R.string.builds_start_action), {
                    // Lo que se va a portar queda guardado como las opciones del
                    // juego: si no, el próximo "Portar de nuevo" partiría de una
                    // foto más vieja que lo que realmente corrió.
                    lib.setConfig(f, cfg)
                    actions.onStartPort(f, cfg)
                }, enabled = canStart, modifier = Modifier.fillMaxWidth())
            } else {
                Hint(stringResource(R.string.builds_porting))
            }
        }
    }
}

/** 构建选项卡：标题行点一下收起/展开选项，下面永远是开始构建的按钮 */
@Composable
private fun OptionsCard(open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GlassPanel(modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { onToggle() },
        ) {
            Text(stringResource(R.string.builds_options_title),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** 认到的文件的一行：分类标签 + 文件名（+ 它在哪个子文件夹里） */
@Composable
private fun FileLine(label: String, name: String, folder: String = "", onClick: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().let { if (onClick == null) it else it.clickable { onClick() } },
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp, modifier = Modifier.width(32.dp))
        Text(name, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (folder.isNotEmpty()) {
            Text(stringResource(R.string.builds_files_folder, folder),
                style = MaterialTheme.typography.bodySmall, color = NxPalette.Brand, fontSize = 11.sp)
        }
    }
}

/** 一类文件：本体旁边的更新或 DLC。多了只列前几个，其余的说明还有多少（点一下全列出来） */
@Composable
private fun FileList(label: String, files: List<GameFile>, actions: AppActions) {
    if (files.isEmpty()) return
    val shown = files.take(2)
    for (f in shown) {
        FileLine(label, f.name, f.folder, onClick = { actions.onToast(f.detail()) })
    }
    if (files.size > shown.size) {
        Text(stringResource(R.string.builds_files_more, files.size - shown.size),
            style = MaterialTheme.typography.bodySmall, color = NxPalette.Brand, fontSize = 11.sp,
            modifier = Modifier
                .padding(start = 40.dp)
                .clickable { actions.onToast(files.joinToString("\n") { it.detail() }) })
    }
}

/** 一个文件说全了：名字、版本与它所在的子文件夹 */
private fun GameFile.detail(): String =
    listOf(name, version.takeIf { it.isNotEmpty() }?.let { "($it)" }, folder.takeIf { it.isNotEmpty() }?.let { "$it/" })
        .filterNotNull().joinToString("  ")

/**
 * 目标卡的身份块：这是哪个游戏（状态徽章 + 名字）、它的 title ID、这一轮会打包哪个版本，
 * 以及同一文件夹里有多少更新与 DLC。
 *
 * 名字与 title ID 各只在这里出现一次；源文件的路径另起一行。
 * 移植器的读数没回来之前不显示猜测出来的东西：徽章、计数与打包版本都等它。
 */
@Composable
private fun TargetIdentity(f: File, info: GameInfo?, status: GameStatus, ported: Ported?,
                       profile: GameProfile? = null) {
    // 名字：读数回来后用档案里的（没有就用文件名的）
    val name = info?.name?.takeIf { it.isNotEmpty() } ?: GameIdentity.labelFor(f, ported)
    val titleId = info?.titleId?.takeIf { it.isNotEmpty() } ?: GameIdentity.titleIdIn(f.name)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (info != null) ProfileChip(info.status)
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        if (titleId != null || status != GameStatus.NOT_PORTED) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (titleId != null) {
                    Text(titleId, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
                // Switch One: el juego solo funciona con Vulkan 1.3 (Turnip). La marca vive en el perfil
                // (android.tsv: requires vulkan13); sin perfil no hay aviso.
                if (profile?.requires?.contains("vulkan13") == true) {
                    Text(
                        stringResource(R.string.lib_needs_vulkan13),
                        style = MaterialTheme.typography.bodySmall,
                        color = NxPalette.Danger, fontSize = 11.sp,
                    )
                }
                // 库的状态：只有非常态才出现（"未移植" 是默认态，不占位）
                if (status != GameStatus.NOT_PORTED) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusDot(statusColor(status), 8.dp)
                        Text(statusLabel(status), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/** 档案状态：一种状态一个颜色，与游戏库那张卡上的是同一套 */
@Composable
private fun ProfileChip(status: GameProfileStatus) {
    val (label, color) = when (status) {
        GameProfileStatus.PLAYABLE -> stringResource(R.string.builds_info_playable) to NxPalette.Ready
        GameProfileStatus.WIP -> stringResource(R.string.builds_info_wip) to NxPalette.Building
        GameProfileStatus.BOOTS -> stringResource(R.string.builds_info_boots) to NxPalette.Building
        GameProfileStatus.EXPERIMENTAL -> stringResource(R.string.builds_info_experimental) to NxPalette.Unbuilt
        GameProfileStatus.IOS_ONLY -> stringResource(R.string.builds_info_ios_only) to NxPalette.Unbuilt
        GameProfileStatus.UNSUPPORTED -> stringResource(R.string.builds_info_unsupported) to NxPalette.Brand
    }
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusDot(color, 8.dp)
            Text(label, fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

/** 路径省略中间：头一段与最后两段留着，中间用省略号（文件在哪，一眼看得出；全路径按一下就看全了） */
internal fun shortPath(path: String): String {
    val parts = path.split('/').filter { it.isNotEmpty() }
    if (parts.size <= 4) return path
    return "/" + parts[0] + "/…/" + parts.takeLast(2).joinToString("/")
}

// ---- 进度卡（运行时） -------------------------------------------------------------------------------------------

@Composable
private fun ProgressCard(port: BuildsUiState, actions: AppActions) {
    val secs = elapsedSecs(port.startedAt)
    // 取消也要问一句：这一下就把正在跑的构建掐掉了
    var confirmCancel by remember { mutableStateOf(false) }
    Section(stringResource(R.string.builds_port_action)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhaseChip(port.phase)
            Text(
                File(port.gameFile).name,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), maxLines = 2,
            )
            if (port.startedAt > 0) {
                Text(stringResource(R.string.builds_minutes_seconds, secs / 60, secs % 60),
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (port.progress > 0f || port.stageName.isNotEmpty()) {
            LinearProgressIndicator(
                progress = { port.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = NxPalette.Building,
            )
            if (port.stageName.isNotEmpty()) {
                Text(
                    stringResource(R.string.port_stage_of, port.stageOf, port.stages, port.stageName) +
                        (if (port.stageStep.isEmpty()) "" else " · ${port.stageStep}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (port.phase == PortPhase.RUNNING) {
            QuietButton(stringResource(R.string.builds_cancel_port), { confirmCancel = true }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (confirmCancel) CancelConfirmDialog(onCancel = actions.onCancelPort, onDismiss = { confirmCancel = false })
}

/** The log's last lines (mono, the failures red) */
@Composable
fun LogTail(log: List<String>, height: Dp = 160.dp, lines: Int = 30) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Black.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(log.size) { scroll.scrollTo(log.size * 1000) }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 60.dp, max = height)
                .verticalScroll(scroll).padding(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val shown = log.takeLast(lines)
                if (shown.isEmpty()) {
                    Text(stringResource(R.string.builds_no_output), style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    for (line in shown) {
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (line.startsWith("[RED]")) NxPalette.Danger else MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

/** One color per outcome, the same the library's cards and the settings wear */
@Composable
fun PhaseChip(p: PortPhase) {
    val color = phaseColor(p)
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusDot(color, 8.dp)
            Text(phaseLabel(p), fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * 一种结局一个颜色，一个词。状态卡与历史行共用这一套，写两次就会写歪。
 * One color and one word per outcome: the status card and the history rows share this map.
 *
 * 失败是红（构建本身没成），中断是橙（进程被杀，不是构建的错），取消是灰（玩家自己叫停的）。
 * Failed is red, interrupted is orange (the process died, not the build), cancelled is grey (the player stopped it).
 */
private fun phaseColor(p: PortPhase) = when (p) {
    PortPhase.RUNNING -> NxPalette.Building
    PortPhase.DONE -> NxPalette.Ready
    PortPhase.FAILED -> NxPalette.Danger
    PortPhase.INTERRUPTED -> NxPalette.Brand
    PortPhase.CANCELLED, PortPhase.IDLE -> NxPalette.Unbuilt
}

@Composable
private fun phaseLabel(p: PortPhase) = when (p) {
    PortPhase.RUNNING -> stringResource(R.string.common_porting)
    PortPhase.DONE -> stringResource(R.string.common_done)
    PortPhase.FAILED -> stringResource(R.string.common_failed)
    PortPhase.CANCELLED -> stringResource(R.string.common_cancelled)
    PortPhase.INTERRUPTED -> stringResource(R.string.common_interrupted)
    PortPhase.IDLE -> stringResource(R.string.common_idle)
}

private fun statusColor(s: GameStatus) = when (s) {
    GameStatus.NOT_PORTED -> NxPalette.Unbuilt
    GameStatus.PORTING -> NxPalette.Building
    GameStatus.DONE -> NxPalette.Ready
}

@Composable
private fun statusLabel(s: GameStatus): String = when (s) {
    GameStatus.NOT_PORTED -> stringResource(R.string.common_not_ported)
    GameStatus.PORTING -> stringResource(R.string.common_porting)
    GameStatus.DONE -> stringResource(R.string.common_done)
}

/**
 * Una opción de portado con su casilla. `enabled = false` la muestra
 * deshabilitada (la casilla no responde); `showComingSoon` pone el chip
 * "Próximamente" junto a la etiqueta (Fase 5 de la misión: el ajuste se
 * guarda pero el host todavía no lo lee, sin borrar el valor guardado).
 */
@Composable
private fun ConfigRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit,
                      enabled: Boolean = true, showComingSoon: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant)
        if (showComingSoon) ComingSoonChip()
    }
}

/**
 * 一行「玩家的覆盖」：标签 + 现在的值（空时写默认）+ 选 / 清。
 * 字体是文件、固件是文件夹；清掉就是回到默认（自带的那份字体 / 不带固件）。
 */
@Composable
private fun PathOptionRow(label: String, value: String, empty: String, onPick: () -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (value.isBlank()) empty else shortPath(value),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        QuietButton(stringResource(R.string.builds_change), onClick = onPick)
        if (value.isNotBlank()) QuietButton(stringResource(R.string.builds_clear), onClick = onClear)
    }
}

/**
 * 额外地址空间（别名区）：Auto 或玩家手动指定的 GB 数。Auto 不带数值，移植器自己决定
 * （档案调通过的版本不加，没调通过的加 8 GB）；它编译进宿主的内存布局，改了要重新构建。
 */
private val ALIAS_CHOICES = listOf(ALIAS_AUTO, 0, 8, 16, 24, 32, 48)

@Composable
private fun AliasRow(headroom: Int, onChange: (Int) -> Unit) {
    val auto = stringResource(R.string.builds_alias_auto)
    PickRow(
        label = stringResource(R.string.builds_alias_headroom),
        options = ALIAS_CHOICES.map { it.toString() to (if (it < 0) auto else "$it GB") },
        current = headroom.toString(),
        onSelect = { onChange(it.toIntOrNull() ?: ALIAS_AUTO) },
        fallback = auto,
    )
}

/**
 * Ítem 3 de rendimiento: el auto-perfil por hardware en la tarjeta del juego.
 * Lo que este teléfono elegiría para este juego y por qué: controlador,
 * alias, multihilo, poca memoria y el preajuste con resolución del selector.
 * Solo informa y ofrece aplicar: el port usa lo que diga la tarjeta, y el
 * jugador puede cambiar cada cosa a mano en las opciones de abajo.
 */
@Composable
private fun AutoProfileCard(
    decision: ConfigSelector.PortDecision,
    cfg: GameConfig,
    onApply: () -> Unit,
) {
    val locale = LocalAppLocale.current
    val runtime = decision.runtime
    // Lo que la decisión dice para el controlador, en el mismo idioma que la
    // tarjeta de opciones ("" = Auto, "system" = el del dispositivo, si no la
    // ruta de la .so del Turnip).
    val decisionDriverValue = when (decision.driver) {
        ConfigSelector.PortDriver.TURNIP -> decision.driverLibraryPath
        ConfigSelector.PortDriver.SYSTEM -> VULKAN_DRIVER_SYSTEM
        ConfigSelector.PortDriver.AUTO -> ""
    }
    val applied = cfg.vulkanDriver == decisionDriverValue &&
        cfg.aliasHeadroom == decision.aliasHeadroom &&
        cfg.mtReplay == decision.mtReplay && cfg.lowMem == decision.lowMem &&
        cfg.textureTranscode == decision.textureTranscode
    Section(stringResource(R.string.autoprofile_title)) {
        Hint(stringResource(R.string.autoprofile_hint), size = 11.sp)
        Hint(stringResource(R.string.autoprofile_driver, when (decision.driver) {
            ConfigSelector.PortDriver.TURNIP -> decision.driverLabel
            ConfigSelector.PortDriver.SYSTEM -> stringResource(R.string.driver_system_default)
            ConfigSelector.PortDriver.AUTO -> stringResource(R.string.builds_alias_auto)
        }), size = 11.sp)
        Hint(stringResource(R.string.autoprofile_alias_auto), size = 11.sp)
        Hint(stringResource(if (decision.mtReplay) R.string.autoprofile_mt_on else R.string.autoprofile_mt_off), size = 11.sp)
        Hint(stringResource(if (decision.lowMem) R.string.autoprofile_lowmem_on else R.string.autoprofile_lowmem_off), size = 11.sp)
        Hint(stringResource(if (decision.textureTranscode) R.string.autoprofile_tex_on else R.string.autoprofile_tex_off), size = 11.sp)
        Hint(stringResource(R.string.selector_decision_preset,
            locale.str(autoprofilePresetString(runtime.preset))), size = 11.sp)
        Hint(stringResource(R.string.selector_resolution, runtime.resolutionPercent.toString()), size = 11.sp)
        decision.reasons.forEach { reason ->
            Hint(stringResource(autoprofilePortReasonString(reason)), size = 11.sp)
        }
        runtime.reasons.forEach { reason ->
            Hint(stringResource(autoprofileRuntimeReasonString(reason)), size = 11.sp)
        }
        if (applied) {
            Hint(stringResource(R.string.selector_applied), size = 11.sp)
        } else {
            QuietButton(stringResource(R.string.selector_apply), onClick = onApply, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** El texto de cada razón del auto-perfil (recursos `autoprofile_reason_*`). */
private fun autoprofilePortReasonString(reason: ConfigSelector.PortReason): Int = when (reason) {
    ConfigSelector.PortReason.REQUIRES_VULKAN13 -> R.string.autoprofile_reason_requires_vulkan13
    ConfigSelector.PortReason.NO_TURNIP_INSTALLED -> R.string.autoprofile_reason_no_turnip
    ConfigSelector.PortReason.NO_TURNIP_FOR_GPU -> R.string.autoprofile_reason_no_turnip_gpu
    ConfigSelector.PortReason.PROBE_NO_DYNAMIC_RENDERING -> R.string.autoprofile_reason_probe_no_dynamic
    ConfigSelector.PortReason.VULKAN_13_SYSTEM -> R.string.autoprofile_reason_vulkan13_system
    ConfigSelector.PortReason.MT_CORES -> R.string.autoprofile_reason_mt_cores
    ConfigSelector.PortReason.MT_OFF_NO_SIGNAL -> R.string.autoprofile_reason_mt_off
    ConfigSelector.PortReason.LOW_MEMORY -> R.string.autoprofile_reason_low_memory
    ConfigSelector.PortReason.ALIAS_AUTO_PORTER -> R.string.autoprofile_reason_alias_auto
    ConfigSelector.PortReason.TEX_AUTO_ON -> R.string.autoprofile_reason_tex_on
    ConfigSelector.PortReason.TEX_OFF_UNKNOWN -> R.string.autoprofile_reason_tex_unknown
    ConfigSelector.PortReason.TEX_OFF_NO_TARGET -> R.string.autoprofile_reason_tex_none
}

/**
 * El texto de cada razón del selector (recursos `selector_reason_*`): el mismo
 * mapa que `GameDetailScreen.selectorReasonString`, duplicado porque es
 * privado allí y esta tarjeta no es el detalle del juego.
 */
private fun autoprofileRuntimeReasonString(reason: ConfigSelector.Reason): Int = when (reason) {
    ConfigSelector.Reason.VULKAN_11 -> R.string.selector_reason_vulkan11
    ConfigSelector.Reason.UNKNOWN_VULKAN -> R.string.selector_reason_unknown_vulkan
    ConfigSelector.Reason.LOW_MEMORY -> R.string.selector_reason_low_memory
    ConfigSelector.Reason.BIG_SCREEN -> R.string.selector_reason_big_screen
    ConfigSelector.Reason.BOOT_FAILURES -> R.string.selector_reason_boot_failures
    ConfigSelector.Reason.UNKNOWN_GPU -> R.string.selector_reason_unknown_gpu
    ConfigSelector.Reason.CAPPED_BY_STABLE -> R.string.selector_reason_capped_stable
}

/** El texto de cada preajuste (recursos `game_profile_preset_*`): el mismo mapa que el detalle del juego. */
private fun autoprofilePresetString(preset: GameProfilePreset): Int = when (preset) {
    GameProfilePreset.COMPATIBILITY -> R.string.game_profile_preset_compatibility
    GameProfilePreset.BALANCED -> R.string.game_profile_preset_balanced
    GameProfilePreset.QUALITY -> R.string.game_profile_preset_quality
}

/**
 * El controlador Vulkan del port: Auto, el del dispositivo o un Turnip
 * instalado. Como AliasRow, con PickRow: el valor es lo que se guarda en
 * [GameConfig.vulkanDriver] ("" = Auto, "system" = el del dispositivo, si no
 * la ruta de la .so). Un controlador borrado después muestra su nombre de
 * archivo, como hace PickRow con lo que ya no está en la lista.
 */
@Composable
private fun DriverRow(current: String, installed: List<Driver>, onChange: (String) -> Unit) {
    val auto = stringResource(R.string.builds_alias_auto)
    val system = stringResource(R.string.driver_system_default)
    PickRow(
        label = stringResource(R.string.driver_section),
        options = listOf("" to auto, VULKAN_DRIVER_SYSTEM to system) +
            installed.map { it.library.absolutePath to it.label },
        current = current,
        onSelect = onChange,
        fallback = auto,
    )
}

/** Recent attempts: one row opens the result and log belonging to that attempt. */
@Composable
private fun History(port: BuildsUiState, viewModel: BuildsViewModel) {
    Section(stringResource(R.string.builds_history)) {
        for (r in port.history) {
            Column(Modifier.fillMaxWidth().clickable { viewModel.openBuild(r.id) }.padding(vertical = 8.dp)) {
                Text(File(r.game).name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, fontWeight = FontWeight.Bold)
                // 用时与状态：状态带着自己的颜色，一眼扫过去就知道哪次成了
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.builds_history_seconds, r.seconds / 60, r.seconds % 60),
                        style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("·", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    StatusDot(phaseColor(r.phase), 6.dp)
                    Text(
                        phaseLabel(r.phase),
                        style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                        color = phaseColor(r.phase),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        Hint(stringResource(R.string.builds_history_retention))
    }
}
