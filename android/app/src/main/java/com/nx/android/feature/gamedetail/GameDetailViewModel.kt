package com.nx.android.feature.gamedetail


import androidx.lifecycle.SavedStateHandle

import androidx.lifecycle.ViewModel

import androidx.lifecycle.viewModelScope

import dagger.hilt.android.lifecycle.HiltViewModel

import com.nx.android.R
import com.nx.android.data.AppLocale
import com.nx.android.data.FpsPinSettings

import com.nx.android.data.Gamespec

import com.nx.android.data.FpsTargetSettings

import com.nx.android.data.ModEntry

import com.nx.android.data.ModImport

import com.nx.android.data.ModSearchNotifier

import com.nx.android.data.ModStore

import com.nx.android.data.PortRunner
import com.nx.android.data.ProfileUpdateHttpClient

import com.nx.android.data.playback.GameTechnicalProfileApplier

import com.nx.android.data.saves.SaveIo

import com.nx.android.domain.GameApkExportService

import com.nx.android.domain.AudioError

import com.nx.android.domain.AudioErrorRepository

import com.nx.android.domain.GameIdentity

import com.nx.android.domain.GameProfilePreset

import com.nx.android.domain.GameTechnicalProfile
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher

import com.nx.android.domain.MemoryCheck

import com.nx.android.domain.BootLedgerEntry

import com.nx.android.domain.BootLedgerRepository

import com.nx.android.domain.BootOutcome

import com.nx.android.domain.CompatTest

import com.nx.android.domain.CompatTestReport

import com.nx.android.domain.CompatTestRepository

import com.nx.android.domain.CompatTestSession

import com.nx.android.domain.DEVICE_REC_RULES_FILE

import com.nx.android.domain.ModInstallRecord

import com.nx.android.domain.ModInstallStatus

import com.nx.android.domain.ModMatch

import com.nx.android.domain.ModSearch

import com.nx.android.domain.ModSearchClient

import com.nx.android.domain.ModSearchEntry

import com.nx.android.domain.ModSearchHistory

import com.nx.android.domain.ModSearchNotice

import com.nx.android.domain.ModSearchRepository

import com.nx.android.domain.ModSearchResult

import com.nx.android.domain.ModSourceId

import com.nx.android.domain.ModSearchRunState

import com.nx.android.domain.ModSearchSafety

import com.nx.android.domain.ProfileIndexJson

import com.nx.android.domain.ProfileUpdate

import com.nx.android.domain.ProfileUpdateRepository

import com.nx.android.domain.ProfileUpdateState

import com.nx.android.domain.CompatDb

import com.nx.android.domain.CompatDbEntry

import com.nx.android.domain.CompatDbRepository

import com.nx.android.domain.CompatReport

import com.nx.android.domain.ControlImportStatus

import com.nx.android.domain.ControlProfileJson

import com.nx.android.domain.CompatGraphicsIssue

import com.nx.android.domain.SafeBootRecovery

import com.nx.android.domain.ShaderCacheInfo

import com.nx.android.domain.ShaderCacheKey

import com.nx.android.domain.ShaderCacheRepository

import com.nx.android.data.ShaderCacheManager

import com.nx.android.domain.PresentationMode

import com.nx.android.domain.library.GameTechnicalProfileRepository

import com.nx.android.domain.saves.SaveRepository

import com.nx.android.domain.playback.EnvSwitchChoice

import com.nx.android.domain.playback.RunOptionsRepository

import com.nx.android.domain.playback.RunOptionsSnapshot

import javax.inject.Inject

import java.io.File

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.NonCancellable

import kotlinx.coroutines.Job

import kotlinx.coroutines.CancellationException

import kotlinx.coroutines.launch

import kotlinx.coroutines.flow.MutableStateFlow

import kotlinx.coroutines.flow.StateFlow

import kotlinx.coroutines.withContext
import org.json.JSONObject


/** Only the small, restorable identity of the open detail panel belongs in its ViewModel. */

/** Jugar sin portear (Fase 3): el plan del siguiente reintento de un juego con perfil automático (porter profiles retry --json): qué fila de la
 *  tabla de fallos coincidió, qué dice, y el paso (espacio extra para el próximo port, o nada que cambiar en el perfil). */
data class AutoProfilePlan(
    val matched: String?,
    val reason: String,
    val aliasHeadroomGb: Int?,
    val rePort: Boolean,
    val gameKey: String?,
)

data class GameDetailUiState(

    val titleId: String? = null,

    val runOptions: RunOptionsSnapshot? = null,

    val runOptionsFailure: Throwable? = null,

    /** 帧率限制（数据包 settings.txt 的 fps_target=）：0 游戏自己的，60/30。始终显示该行 */

    val fpsTarget: Int = 0,

    /** 这一局有没有攻关档案：管理下拉里的「导出AI修复包」按它显隐。 */

    val hasFixPackage: Boolean = false,

    /** 模组页的状态（titleId 还没有时是 null：模组按 title ID 分目录，没有身份就没有模组） */

    val mods: ModsState? = null,

    /** El perfil técnico de este juego (Fase 1): null hasta que se abre un juego. */

    val gameProfile: GameTechnicalProfile? = null,

    /** La última aplicación del perfil al paquete falló (el perfil quedó guardado). */

    val profileApplyFailed: Boolean = false,

    /** El renglón de arranque de este juego (Fase 3): etapa, resultado, recuperaciones. */

    val bootLedger: BootLedgerEntry? = null,

    /** La caché de sombreadores de este juego (Fase 1 de "Fases 1 a 10"): null hasta que se inspecciona. */

    val shaderCache: ShaderCacheInfo? = null,

    /** La última limpieza de la caché falló (el archivo sigue ahí). */

    val shaderCacheClearFailed: Boolean = false,

    /**
     * Lo que suman las cachés de sombreadores de TODOS los juegos (Fase 2
     * de "Fases 1 a 10": los registros de la Fase 1, 0 cuando ningún juego
     * se inspeccionó todavía). La sección de memoria lo muestra junto a la
     * caché de este juego.
     */
    val totalShaderCacheBytes: Long = 0L,

    /** El registro de compatibilidad de este juego (Fase 4 de "Fases 1 a
     *  10"): el último resultado registrado en este teléfono, con la
     *  configuración usada y el tiempo de arranque. Null hasta que se
     *  registre un intento. */
    val compatDb: CompatDbEntry? = null,

    /** La prueba de compatibilidad en marcha de este juego (Fase 5 de
     *  "Fases 1 a 10"): null cuando no hay ninguna. */
    val compatTest: CompatTestSession? = null,

    /** Los informes guardados de las pruebas de este juego (Fase 5 de
     *  "Fases 1 a 10"): los últimos primero, como mucho 3 por preajuste. */
    val compatTestReports: List<CompatTestReport> = emptyList(),

    /** Jugar sin portear (Fase 3): el plan del siguiente reintento (null
     *  hasta que el jugador lo pide), el último primer arranque
     *  registrado ('started' | 'black' | 'closed', null hasta que el
     *  jugador contesta), y el perfil exportado para compartir (null
     *  hasta que la exportación termina; exportFailed cuando falló). El
     *  motivo del último reintento fallido, tal como lo dijo el porter
     *  (null hasta que un reintento falla; un reintento nuevo o un
     *  primer arranque nuevo lo limpian, y al salir del detalle el
     *  estado entero se descarta). */
    val autoProfilePlan: AutoProfilePlan? = null,
    val autoProfileLastAttempt: String? = null,
    val autoProfileExportPath: String? = null,
    val autoProfileExportFailed: Boolean = false,
    val autoProfileRetryError: String? = null,

    /** La actualización de perfiles de este juego (Fase 7 de "Fases 1 a
     *  10", Parte A): la versión actual y la anterior, el estado, cuándo
     *  se revisó y las fuentes. Null hasta que se abre un juego. */
    val profileUpdate: ProfileUpdateState? = null,

    /** Las reglas de recomendaciones actualizadas por la Fase 7 (el texto
     *  del archivo `device_recommendation_rules.json` de la versión
     *  actual): null cuando manda el asset de la app. */
    val profileUpdateRulesJson: String? = null,

    /** La búsqueda de traducciones está prendida (Ajustes; prendida por defecto). */
    val modSearchEnabled: Boolean = true,

    /** Cómo va la búsqueda para este juego (apagada, en espera, debida o con aviso). */
    val modSearchRun: ModSearchRunState = ModSearchRunState.IDLE,

    /** El aviso pendiente de este juego (la búsqueda encontró algo y el jugador no lo aceptó todavía). */
    val modSearchNotice: ModSearchNotice? = null,

    /** El elemento aceptado y pendiente de instalar desde un archivo (null cuando no hay ninguno). */
    val modSearchAccepted: ModSearchResult? = null,

    /** Los resultados de la última búsqueda de este juego. */
    val modSearchLastResults: List<ModSearchResult> = emptyList(),

    /** El historial de búsquedas e instalaciones de traducciones y mods. */
    val modSearchHistory: ModSearchHistory = ModSearchHistory(),

    /** El último fallo al aceptar o instalar (`match`, `hash`, `safety`, `download` o `import`): null cuando no hay. */
    val modSearchFailure: String? = null,

    /** El elemento aceptado se está descargando (la descarga tras aceptar). */
    val modSearchDownloading: Boolean = false,

    /** El informe de compatibilidad incluye la parte de mods (Fase 8 de
     *  "Fases 1 a 10"): sí por defecto, si hay algo que contar. */
    val compatReportIncludeMods: Boolean = true,

    /** El informe incluye el registro completo del juego (Fase 8): no por
     *  defecto, solo el resumen; el registro completo solo si el jugador
     *  lo pide explícitamente. */
    val compatReportIncludeLogs: Boolean = false,

    /** Dónde se guardó el último informe exportado (la ruta completa):
     *  null cuando todavía no se guardó ninguno. */
    val compatReportSavedPath: String? = null,

    /** El último guardado del informe falló (no había paquete o no se
     *  pudo escribir el archivo). */
    val compatReportSaveFailed: Boolean = false,

    /** Dónde se guardó el último perfil de controles exportado (la ruta
     *  completa): null cuando todavía no se exportó ninguno (Fase 9 de
     *  "Fases 1 a 10"). */
    val controlExportSavedPath: String? = null,

    /** La última exportación de controles falló (no había paquete o no se
     *  pudo escribir el archivo). */
    val controlExportFailed: Boolean = false,

    /** Qué pasó en la última importación de controles (Fase 9): null
     *  cuando todavía no se importó nada en esta vista. */
    val controlImportStatus: ControlImportStatus? = null,

    /** Los errores de audio registrados de este juego (Fase 10 de "Fases 1
     *  a 10"): los últimos primero, como mucho 20. */
    val audioErrors: List<AudioError> = emptyList(),

)


/** 模组页的一次快照：列表、选中、包自带 overlay 的冲突、导入的进行与失败 */

data class ModsState(

    val mods: List<ModEntry> = emptyList(),

    /** 玩家选中的模组 id；null = 关 */

    val selected: String? = null,

    /** 包的 env.txt 自己写了 DM_ROMFS_OVERLAY：选中的模组明确不套（详情页提示重启也没用） */

    val conflict: Boolean = false,

    val importing: Boolean = false,

    /** 上一次导入失败的话（成功即清） */

    val failure: String? = null,

)



@HiltViewModel

class GameDetailViewModel @Inject constructor(

    private val savedStateHandle: SavedStateHandle,

    val saveRepository: SaveRepository,

    val saveIo: SaveIo,

    private val runOptionsRepository: RunOptionsRepository,

    /** The export of a finished port as a game of its own (an APK the player installs). */

    val exportService: GameApkExportService,

    /** 那口导出状态：活儿在前台 ExportService 里跑，界面从这口看进度与结果 */

    val exportState: com.nx.android.appstate.ExportState,

    /** 导出身份（包名/作者/邮箱/描述）按 titleId 存着，弹框打开自动预填 */

    val apkMetaStore: com.nx.android.domain.ApkMetaStore,

    /** 档案有没有：只读，游戏页的下拉靠它决定给不给「导出AI修复包」。 */

    private val fixPackages: Gamespec.Presence,

    /** 模组库的工厂（CoreModule 提供：prefs 壳 + mods 目录，按 title ID 分目录） */

    private val modsOf: (@JvmSuppressWildcards (String) -> ModStore?),

    /** Los perfiles técnicos por juego (Fase 1): un perfil por Title ID. */

    private val profileRepository: GameTechnicalProfileRepository,

    /** El libro de arranques por juego (Fase 3): etapas y recuperaciones. */

    private val bootLedgerRepository: BootLedgerRepository,

    /** El registro de la caché de sombreadores por juego (Fase 1 de "Fases 1 a 10"). */

    private val shaderCacheRepository: ShaderCacheRepository,

    /** La base local de compatibilidad por juego (Fase 4 de "Fases 1 a 10"). */

    private val compatDbRepository: CompatDbRepository,

    /** La prueba automática de compatibilidad por juego (Fase 5 de "Fases 1 a 10"). */

    private val compatTestRepository: CompatTestRepository,

    /** La actualización de perfiles (Fase 7 de "Fases 1 a 10", Parte A). */

    private val profileUpdateRepository: ProfileUpdateRepository =
        ProfileUpdateRepository.inMemory(),

    /** La búsqueda de traducciones y mods (Fase 7 de "Fases 1 a 10", Parte B). */

    private val modSearchRepository: ModSearchRepository =
        ModSearchRepository.inMemory(),

    /** El cliente de red de la búsqueda (Fase 7b): Nexus Mods conectado; el resto devuelve vacío. */

    private val modSearchClient: ModSearchClient = ModSearchClient.noop(),

    /** El cliente de red de las actualizaciones de perfiles (Fase 7b). */

    private val profileUpdateClient: ProfileUpdateHttpClient = ProfileUpdateHttpClient.noop(),

    /** La notificación del sistema cuando la búsqueda encuentra algo (Fase 7b). */

    private val modSearchNotifier: ModSearchNotifier = ModSearchNotifier.noop(),

    /** El registro de errores de audio por juego (Fase 10 de "Fases 1 a 10"). */

    private val audioErrorRepository: AudioErrorRepository =
        AudioErrorRepository.inMemory(),

    /** Jugar sin portear (Fase 3): el perfil automático corre el porter en
     *  el teléfono (intento, reintento, exportar) con el mismo PortRunner
     *  que los chequeos del entorno; Hilt ya provee los tres (EnvCheckState
     *  los recibe igual). */
    private val environmentSetup: EnvironmentSetup,
    private val guestLauncher: GuestProcessLauncher,
    private val locale: AppLocale,

) : ViewModel() {

    private val mutableUiState = MutableStateFlow(

        GameDetailUiState(savedStateHandle[KEY_TITLE_ID]),

    )

    val uiState: StateFlow<GameDetailUiState> = mutableUiState

    private var activePack: File? = null

    private var runOptionsJob: Job? = null

    private var modStore: ModStore? = null

    private var modJob: Job? = null

    /** La búsqueda automática en marcha (Fase 7b): una sola a la vez por detalle. */

    private var modSearchJob: Job? = null

    /** La versión del juego abierto (para el perfil: `Ported.display`). */

    private var profileGameVersion: String = ""

    /** La prueba en marcha, con lo observado en vivo (Fase 5 de "Fases 1 a
     *  10"): los ticks no escriben en disco, solo la pantalla en memoria. */
    private var liveCompatTest: CompatTestSession? = null


    fun open(titleId: String, pack: File?, gameVersion: String = "") {

        val changed = mutableUiState.value.titleId != titleId

        savedStateHandle[KEY_TITLE_ID] = titleId

        activePack = pack

        modStore = if (titleId.isBlank()) null else modsOf(titleId)

        mutableUiState.value = if (changed) {

            GameDetailUiState(titleId, hasFixPackage = fixPackages.has(titleId))

        } else {

            mutableUiState.value.copy(hasFixPackage = fixPackages.has(titleId))

        }

        // Fase 1: el perfil técnico de este juego (por Title ID, no global). Un perfil
        // nuevo se siembra con lo que el paquete ya hace —el límite de FPS y la
        // presentación que trae, y la resolución dinámica si su fila existe— para
        // que el primer perfil no diga otra cosa que el juego.
        profileGameVersion = gameVersion
        if (titleId.isNotBlank()) {
            var profile = profileRepository.profileFor(titleId, gameVersion)
            if (!profileRepository.has(titleId) && pack != null) {
                GameTechnicalProfileApplier.readFpsLimit(pack)?.let { profile = profile.copy(fpsLimit = it) }
                profile = profile.copy(
                    presentationMode = if (GameTechnicalProfileApplier.readStretch(pack)) PresentationMode.FILL
                                       else PresentationMode.FIT,
                )
                GameTechnicalProfileApplier.readDynScale(pack)?.let { profile = profile.copy(resolutionScale = it) }
                // Fase 10: los ajustes de audio que el paquete ya trae (el
                // perfil del juego los puso al portar): se siembran igual
                // que la resolución dinámica, para que el primer guardado
                // no quite la fila que el juego necesita.
                GameTechnicalProfileApplier.readAudrenCatchupFrames(pack)?.let { frames ->
                    profile = profile.copy(audio = profile.audio.copy(audrenCatchupFrames = frames))
                }
                GameTechnicalProfileApplier.readMovieAudioSlots(pack)?.let { slots ->
                    profile = profile.copy(audio = profile.audio.copy(movieAudioSlots = slots))
                }
            } else if (pack != null) {
                // Audio (2026-12-03, UNDER NIGHT): el perfil del juego puede
                // traer filas de audio en env.txt aunque el perfil técnico ya
                // exista (el juego se portó antes de que existieran): si el
                // perfil no tiene valor, se siembra el del paquete para que
                // el primer guardado no quite la fila que el juego necesita.
                // Solo rellena nulos; un valor que el jugador puso no se toca.
                if (profile.audio.audrenCatchupFrames == null) {
                    GameTechnicalProfileApplier.readAudrenCatchupFrames(pack)?.let { frames ->
                        profile = profile.copy(audio = profile.audio.copy(audrenCatchupFrames = frames))
                    }
                }
                if (profile.audio.movieAudioSlots == null) {
                    GameTechnicalProfileApplier.readMovieAudioSlots(pack)?.let { slots ->
                        profile = profile.copy(audio = profile.audio.copy(movieAudioSlots = slots))
                    }
                }
            }
            mutableUiState.value = mutableUiState.value.copy(
                gameProfile = profile,
                // Fase 3: el renglón de arranque de este juego (etapa, resultado,
                // recuperaciones): se lee al abrir el detalle.
                bootLedger = bootLedgerRepository.entryFor(titleId),
                // Fase 1 de "Fases 1 a 10": la última inspección guardada de la
                // caché de este juego (se revalida al abrir, con la clave
                // actual, en refreshShaderCache).
                shaderCache = shaderCacheRepository.recordFor(titleId)?.let {
                    ShaderCacheInfo.fromRecord(it, System.currentTimeMillis())
                },
                shaderCacheClearFailed = false,
                // Fase 2 de "Fases 1 a 10": lo que suman las cachés de todos
                // los juegos (sus registros; un juego sin registro no suma).
                totalShaderCacheBytes = MemoryCheck.totalCacheBytes(
                    shaderCacheRepository.allRecords()),
                // Fase 4 de "Fases 1 a 10": el último resultado registrado
                // de este juego (si lo hay: un juego sin intentos no tiene
                // registro; el registro se deriva del libro al abrir, en
                // refreshCompatDb, cuando hay un arranque nuevo).
                compatDb = compatDbRepository.recordFor(titleId),
                // Fase 10 de "Fases 1 a 10": los errores de audio
                // registrados de este juego (los últimos primero).
                audioErrors = audioErrorRepository.errorsFor(titleId),
            )
        }

        // Fase 5 de "Fases 1 a 10": la prueba en marcha de este juego (si
        // la hay y no caducó: una sesión caducada se olvida en silencio,
        // sin informe, como un intento abandonado) y sus informes
        // guardados (para comparar los tres preajustes).
        if (titleId.isNotBlank()) {
            val now = System.currentTimeMillis()
            val session = compatTestRepository.sessionFor(titleId)
            liveCompatTest = if (session != null && session.isExpired(now)) {
                compatTestRepository.removeSession(titleId)
                null
            } else {
                session
            }
            mutableUiState.value = mutableUiState.value.copy(
                compatTest = liveCompatTest,
                compatTestReports = compatTestRepository.reportsFor(titleId),
            )
        }

        // Fase 7 de "Fases 1 a 10": la actualización de perfiles y la
        // búsqueda de traducciones de este juego (el estado del índice,
        // las reglas actualizadas, si la búsqueda está prendida, el aviso
        // pendiente y el historial).
        if (titleId.isNotBlank()) {
            refreshProfileUpdateState()
            refreshModSearchState()
            // Fase 7b: la búsqueda automática toca (pasó el día desde la
            // última): corre en segundo plano y avisa si encuentra algo.
            if (mutableUiState.value.modSearchRun == ModSearchRunState.DUE) {
                if (modSearchJob?.isActive != true) {
                    modSearchJob = viewModelScope.launch { runModSearchNow() }
                }
            }
        }

        refreshMods()

        if (pack != null) {

            runOptionsJob?.cancel()

            runOptionsJob = viewModelScope.launch {

                val target = FpsTargetSettings.read(pack)   // 几百字节的 settings.txt，直接在调用处读（ViewModel 测试的可控调度器不覆盖真实 IO 线程）

                if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                    mutableUiState.value.copy(fpsTarget = target)

                runCatching { runOptionsRepository.read(pack) }.fold(

                    onSuccess = { snapshot ->

                        if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                            mutableUiState.value.copy(runOptions = snapshot, runOptionsFailure = null)

                    },

                    onFailure = { failure ->

                        if (failure is CancellationException) throw failure

                        if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                            mutableUiState.value.copy(runOptionsFailure = failure)

                    },

                )

            }

        }

    }



    private val replay: EnvSwitchChoice get() = mutableUiState.value.runOptions?.replay ?: EnvSwitchChoice.FOLLOW

    private val menuButton: EnvSwitchChoice get() = mutableUiState.value.runOptions?.menuButton ?: EnvSwitchChoice.FOLLOW

    private val movieFast: EnvSwitchChoice get() = mutableUiState.value.runOptions?.movieFast ?: EnvSwitchChoice.FOLLOW

    private val externalDisplay: Boolean get() = mutableUiState.value.runOptions?.externalDisplay ?: false



    fun selectLanguage(language: String?) = updateRunOptions(language, mutableUiState.value.runOptions?.driver, replay, menuButton, movieFast, externalDisplay)


    fun selectDriver(driver: String?) = updateRunOptions(mutableUiState.value.runOptions?.language, driver, replay, menuButton, movieFast, externalDisplay)


    fun selectReplay(value: EnvSwitchChoice) = updateRunOptions(mutableUiState.value.runOptions?.language, mutableUiState.value.runOptions?.driver, value, 
menuButton, movieFast, externalDisplay)


    fun selectMenuButton(value: EnvSwitchChoice) = updateRunOptions(mutableUiState.value.runOptions?.language, mutableUiState.value.runOptions?.driver, replay, 
value, movieFast, externalDisplay)


    fun selectMovieFast(value: EnvSwitchChoice) = updateRunOptions(mutableUiState.value.runOptions?.language, mutableUiState.value.runOptions?.driver, replay, 
menuButton, value, externalDisplay)


    fun selectExternalDisplay(value: Boolean) = updateRunOptions(mutableUiState.value.runOptions?.language, mutableUiState.value.runOptions?.driver, replay, 
menuButton, movieFast, value)


    /** 帧率限制：写数据包 settings.txt 的 fps_target=，下次启动游戏生效（宿主只在启动时读一次） */

    fun selectFpsTarget(target: Int) {

        val pack = activePack ?: return

        val titleId = mutableUiState.value.titleId ?: return

        viewModelScope.launch {

            FpsTargetSettings.write(pack, target)   // 几百字节的 settings.txt，直接在调用处写（同上）

            if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                mutableUiState.value.copy(fpsTarget = target)

            // La fila vieja y el perfil son el mismo límite: el perfil se pone al día
            // (y el pin del gobernador sigue al nuevo valor).
            val current = mutableUiState.value.gameProfile
            if (current != null && current.fpsLimit != target) {
                val updated = current.copy(
                    fpsLimit = if (FpsTargetSettings.valid(target)) target else 0)
                profileRepository.save(updated)
                if (mutableUiState.value.titleId == titleId) mutableUiState.value =
                    mutableUiState.value.copy(gameProfile = updated)
                FpsPinSettings.write(pack, GameTechnicalProfileApplier.fpsPinFor(updated.fpsLimit))
            }

        }

    }

    // ---- Perfil técnico del juego (Fase 1): un perfil por Title ID ----

    /**
     * Guarda el perfil (otro juego no se entera: la clave es el Title ID) y lo
     * aplica al paquete; la fila vieja del límite de FPS se pone al día sola.
     */
    fun updateProfile(profile: GameTechnicalProfile) {
        val titleId = mutableUiState.value.titleId ?: return
        if (profile.titleId != titleId) return
        profileRepository.save(profile)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profile, fpsTarget = profile.fpsLimit, profileApplyFailed = false)
        applyProfile(profile)
    }

    /** El preajuste: los valores del preajuste, la identidad y lo guardado intactos. */
    fun selectPreset(preset: GameProfilePreset) {
        val current = mutableUiState.value.gameProfile ?: return
        updateProfile(current.withPreset(preset))
    }

    /** Vuelve al perfil recomendado (Compatibilidad); la última funcional se conserva. */
    fun restoreRecommended() {
        val titleId = mutableUiState.value.titleId ?: return
        val restored = profileRepository.restoreRecommended(titleId, profileGameVersion)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = restored, fpsTarget = restored.fpsLimit, profileApplyFailed = false)
        applyProfile(restored)
    }

    /** Vuelve a la última configuración marcada como funcional (si la hay). */
    fun restoreLastWorking() {
        val titleId = mutableUiState.value.titleId ?: return
        val restored = profileRepository.restoreLastWorking(titleId) ?: return
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = restored, fpsTarget = restored.fpsLimit, profileApplyFailed = false)
        applyProfile(restored)
    }

    /** Marca los ajustes actuales como la última configuración funcional. */
    fun markWorking() {
        val titleId = mutableUiState.value.titleId ?: return
        profileRepository.markWorking(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profileRepository.profileFor(titleId, profileGameVersion))
    }

    // ---- Perfiles guardados (Fase 3 de "Fases 1 a 10"): estable, Calidad y
    // experimental, cada uno en su hueco. Guardar o volver a uno nunca toca
    // los otros dos: probar algo experimental nunca sobrescribe la última
    // configuración que funcionó (la estable). ----

    /** Guarda los ajustes actuales como la configuración de Calidad. */
    fun saveCurrentAsQuality() {
        val titleId = mutableUiState.value.titleId ?: return
        profileRepository.saveQuality(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profileRepository.profileFor(titleId, profileGameVersion))
    }

    /** Guarda los ajustes actuales como la configuración experimental. */
    fun saveCurrentAsExperimental() {
        val titleId = mutableUiState.value.titleId ?: return
        profileRepository.saveExperimental(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profileRepository.profileFor(titleId, profileGameVersion))
    }

    /** Vuelve a la configuración de Calidad guardada (si la hay). */
    fun restoreQuality() {
        val titleId = mutableUiState.value.titleId ?: return
        val restored = profileRepository.restoreQuality(titleId) ?: return
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = restored, fpsTarget = restored.fpsLimit, profileApplyFailed = false)
        applyProfile(restored)
    }

    /** Vuelve a la configuración experimental guardada (si la hay). */
    fun restoreExperimental() {
        val titleId = mutableUiState.value.titleId ?: return
        val restored = profileRepository.restoreExperimental(titleId) ?: return
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = restored, fpsTarget = restored.fpsLimit, profileApplyFailed = false)
        applyProfile(restored)
    }

    /** Borra la configuración de Calidad guardada (la actual no se toca). */
    fun discardQuality() {
        val titleId = mutableUiState.value.titleId ?: return
        profileRepository.discardQuality(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profileRepository.profileFor(titleId, profileGameVersion))
    }

    /** Borra la configuración experimental guardada (la actual no se toca). */
    fun discardExperimental() {
        val titleId = mutableUiState.value.titleId ?: return
        profileRepository.discardExperimental(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            gameProfile = profileRepository.profileFor(titleId, profileGameVersion))
    }

    // ---- Arranque seguro (Fase 3) ----

    /**
     * Arma el modo seguro para el próximo arranque: el perfil pasa a los
     * valores mínimos (preajuste Compatibilidad) y el lanzamiento que sigue
     * queda marcado como seguro en el libro. La pantalla lanza el juego
     * justo después (el aviso caduca a los 60 s si no se lanza).
     */
    fun prepareSafeMode() {
        val titleId = mutableUiState.value.titleId ?: return
        val current = mutableUiState.value.gameProfile ?: return
        updateProfile(SafeBootRecovery.safeProfile(current))
        bootLedgerRepository.armSafeMode(titleId, System.currentTimeMillis())
        mutableUiState.value = mutableUiState.value.copy(
            bootLedger = bootLedgerRepository.entryFor(titleId))
    }

    /**
     * Deshace la última recuperación automática: vuelve el perfil que había
     * antes de la recuperación (la última funcional guardada no se toca) y
     * marca que no se vuelva a aplicar sola hasta el próximo arranque bueno.
     * Sin recuperación que deshacer, no hace nada.
     */
    fun undoRecovery() {
        val titleId = mutableUiState.value.titleId ?: return
        val restored = bootLedgerRepository.undoRecovery(titleId) ?: return
        val current = mutableUiState.value.gameProfile
        val profile = restored.copy(
            titleId = titleId,
            gameVersion = profileGameVersion,
            lastWorking = current?.lastWorking,
            // Las guardadas se conservan: deshacer no borra la de Calidad ni
            // la experimental (la recuperación venía del libro, sin huecos).
            quality = current?.quality,
            experimental = current?.experimental,
        )
        updateProfile(profile)
        mutableUiState.value = mutableUiState.value.copy(
            bootLedger = bootLedgerRepository.entryFor(titleId))
    }

    // ---- Caché de sombreadores (Fase 1 de "Fases 1 a 10") ----

    /**
     * Reinspecciona la caché de este juego con la clave actual (GPU,
     * controlador, versión de la app, versión del juego y perfil). Corre en
     * IO: validar el archivo puede hashear hasta 256 MB. El resultado se
     * guarda en el registro (o se olvida si ya no hay archivo) y se muestra
     * en el detalle. La pantalla la llama cada vez que cambia la clave
     * (al abrir el detalle, al cambiar de controlador o de perfil).
     */
    fun refreshShaderCache(key: ShaderCacheKey) {
        val titleId = mutableUiState.value.titleId ?: return
        if (key.titleId != titleId) return
        val pack = activePack ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val info = ShaderCacheManager.inspect(pack, key, shaderCacheRepository.recordFor(titleId))
            if (info.record != null) shaderCacheRepository.save(info.record)
            else shaderCacheRepository.remove(titleId)
            if (mutableUiState.value.titleId == titleId) {
                mutableUiState.value = mutableUiState.value.copy(
                    shaderCache = info,
                    // Fase 2 de "Fases 1 a 10": el total cambia si la
                    // inspección guardó o borró un registro.
                    totalShaderCacheBytes = MemoryCheck.totalCacheBytes(
                        shaderCacheRepository.allRecords()),
                )
            }
        }
    }

    /**
     * Borra la caché de ESTE juego (su `vk_pipeline_cache.bin` y su `.tmp`
     * si quedó uno): síncrono, es un borrado. Nunca toca `shaders.dmsv`, el
     * registro, las partidas ni otros juegos. Si no se pudo borrar, la
     * pantalla lo dice y el registro queda como estaba. La reconstrucción
     * es jugar: el host vuelve a crear la caché mientras el juego corre
     * (la pantalla arranca el juego justo después cuando se pide
     * "Reconstruir").
     */
    fun clearShaderCache() {
        val titleId = mutableUiState.value.titleId ?: return
        val pack = activePack ?: return
        val cleared = ShaderCacheManager.clear(pack)
        if (!cleared) {
            mutableUiState.value = mutableUiState.value.copy(shaderCacheClearFailed = true)
            return
        }
        shaderCacheRepository.remove(titleId)
        mutableUiState.value = mutableUiState.value.copy(
            shaderCache = ShaderCacheInfo.missing(titleId),
            shaderCacheClearFailed = false,
            // Fase 2 de "Fases 1 a 10": sin el registro de este juego, el
            // total baja lo que pesaba su caché.
            totalShaderCacheBytes = MemoryCheck.totalCacheBytes(
                shaderCacheRepository.allRecords()),
        )
    }

    // ---- Base local de compatibilidad (Fase 4 de "Fases 1 a 10") ----

    /**
     * Registra el último arranque de este juego en la base local, si trae
     * un resultado nuevo que registrar. La base UNE el libro y el perfil,
     * no los copia: el registro es la foto fechada de ese intento (versión,
     * GPU, preajuste usado, tiempo, resultado) y apunta al arranque del
     * libro por su hora de inicio.
     *
     * No hace nada cuando no hay arranque nuevo (el registro ya describe
     * el último arranque del libro) ni cuando el libro no trae un resultado
     * que registrar (nunca se arrancó, o el jugador salió antes de que se
     * pudiera decir nada: un intento abandonado no pisa el último resultado
     * conocido). La pantalla la llama al abrir el detalle, con la GPU de
     * este teléfono y la presión de memoria de ahora mismo.
     *
     * @param gpuRenderer la GPU de este teléfono (`GL_RENDERER`).
     * @param memoryPressure había poca memoria al registrar (RAM libre,
     *   marca de poca memoria, RAM total o espacio, los umbrales de
     *   [MemoryCheck]): con poca memoria, un cierre se lee como cierre por
     *   memoria. Es contexto, no una prueba del motivo del cierre.
     */
    fun refreshCompatDb(gpuRenderer: String, memoryPressure: Boolean) {
        val titleId = mutableUiState.value.titleId ?: return
        val ledger = bootLedgerRepository.entryFor(titleId)
        val existing = compatDbRepository.recordFor(titleId)
        // Ya registrado para este arranque: nada nuevo que anotar.
        if (existing != null && existing.isCurrentFor(ledger)) {
            if (mutableUiState.value.compatDb != existing) {
                mutableUiState.value = mutableUiState.value.copy(compatDb = existing)
            }
            return
        }
        // Las incidencias de un intento anterior no pasan al nuevo: cada
        // intento empieza sin incidencias anotadas.
        val derived = CompatDb.derive(ledger, mutableUiState.value.gameProfile,
            gpuRenderer, memoryPressure, System.currentTimeMillis()) ?: return
        compatDbRepository.save(derived)
        mutableUiState.value = mutableUiState.value.copy(compatDb = derived)
    }

    /**
     * Anota (o quita, si ya estaba) una incidencia gráfica en el registro
     * de este juego. Sin registro no hay nada que anotar. El resultado se
     * recalcula: una incidencia nueva en un juego que iniciaba bien lo
     * pasa a "inicia con limitaciones", y quitar la última lo devuelve a
     * "inicia bien". El libro y el perfil no se tocan.
     */
    fun toggleGraphicsIssue(issue: CompatGraphicsIssue) {
        val titleId = mutableUiState.value.titleId ?: return
        val current = compatDbRepository.recordFor(titleId) ?: return
        val updated = CompatDb.reclassify(
            current.withToggledIssue(issue),
            bootLedgerRepository.entryFor(titleId),
        )
        compatDbRepository.save(updated)
        mutableUiState.value = mutableUiState.value.copy(compatDb = updated)
    }

    /**
     * Olvida el registro de compatibilidad de este juego (el jugador lo
     * borró). El libro de arranques y el perfil técnico no se tocan: al
     * abrir el detalle de nuevo, el último arranque se vuelve a registrar
     * si trae un resultado.
     */
    fun clearCompatDb() {
        val titleId = mutableUiState.value.titleId ?: return
        compatDbRepository.remove(titleId)
        mutableUiState.value = mutableUiState.value.copy(compatDb = null)
    }

    // ---- Prueba automática de compatibilidad (Fase 5 de "Fases 1 a 10") ----

    /**
     * Arma la prueba de este juego y la deja en marcha: la pantalla lanza
     * el juego justo después (con la configuración actual, sin tocar los
     * controles). La prueba solo observa: registra si aparece la primera
     * imagen, el tiempo de arranque, los sombreadores compilados y la
     * memoria aproximada. Dura como mucho 60 segundos y se puede cancelar
     * en cualquier momento.
     *
     * No hace nada si ya hay una prueba en marcha o si todavía no hay
     * perfil técnico (sin preajuste no hay nada que comparar).
     *
     * @param gpuRenderer la GPU de este teléfono (`GL_RENDERER`).
     * @param freeRamBytes la RAM libre antes de arrancar.
     * @param cacheBytesBefore el tamaño de `vk_pipeline_cache.bin` antes de arrancar.
     */
    fun startCompatTest(gpuRenderer: String, freeRamBytes: Long, cacheBytesBefore: Long) {
        val titleId = mutableUiState.value.titleId ?: return
        val profile = mutableUiState.value.gameProfile ?: return
        if (liveCompatTest != null) return
        val now = System.currentTimeMillis()
        val session = CompatTestSession(
            titleId = titleId,
            preset = profile.preset,
            gameVersion = profileGameVersion,
            gpu = gpuRenderer,
            startedAt = now,
            deadlineMs = now + CompatTest.MAX_DURATION_MS,
            freeRamBeforeBytes = freeRamBytes.coerceAtLeast(0L),
            cacheBytesBefore = cacheBytesBefore.coerceAtLeast(0L),
        )
        liveCompatTest = session
        compatTestRepository.saveSession(session)
        mutableUiState.value = mutableUiState.value.copy(compatTest = session)
    }

    /**
     * Un tick de observación mientras el juego corre (la pantalla lo llama
     * cada 5 segundos con el registro del host, la caché y la RAM libre de
     * ahora). Actualiza lo observado en vivo y cierra la prueba cuando
     * toca, sin tocar el juego:
     * - El juego llegó a presentar imágenes (READY con algo dibujado): se
     *   cierra como PASSED en ese momento, sin esperar a que el jugador
     *   salga del juego.
     * - Pasaron los 60 segundos: se cierra sola como TIMED_OUT con lo
     *   observado hasta ahí (el juego sigue corriendo; su salida después
     *   la registra el flujo normal, sin reescribir este informe).
     * Sin prueba en marcha, no hace nada.
     */
    fun observeCompatTest(
        logText: String,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
    ) {
        val titleId = mutableUiState.value.titleId ?: return
        val session = liveCompatTest ?: return
        if (session.titleId != titleId) return
        val signals = CompatTest.parseLog(logText)
        if (now >= session.deadlineMs) {
            closeCompatTest(CompatTest.finishTimeout(session, signals, cacheBytesNow,
                freeRamNowBytes, lowMemoryNow, now))
            return
        }
        val updated = CompatTest.observed(session, signals)
        if (signals.reachedReady) {
            closeCompatTest(CompatTest.finishReady(updated, signals, cacheBytesNow,
                freeRamNowBytes, lowMemoryNow, now))
            return
        }
        liveCompatTest = updated
        mutableUiState.value = mutableUiState.value.copy(compatTest = updated)
    }

    /**
     * Cierra la prueba porque el proceso del juego terminó (la pantalla lo
     * llama cuando el libro trae el final de este arranque). El informe se
     * guarda solo si el libro trae un resultado que registrar: un intento
     * abandonado cierra la prueba sin informe (salir no es fallar, igual
     * que la Fase 4) y un final que no es de este arranque no toca nada.
     */
    fun finishCompatTest(
        logText: String,
        cacheBytesNow: Long,
        freeRamNowBytes: Long,
        lowMemoryNow: Boolean,
        now: Long,
    ) {
        val titleId = mutableUiState.value.titleId ?: return
        val session = liveCompatTest ?: return
        if (session.titleId != titleId) return
        val ledger = bootLedgerRepository.entryFor(titleId)
        val signals = CompatTest.parseLog(logText)
        val report = CompatTest.finishFromLedger(session, ledger, signals, cacheBytesNow,
            freeRamNowBytes, lowMemoryNow, now)
        if (report == null) {
            // Abandonado: se cierra sin informe. Sin final todavía (o de
            // otro arranque): la prueba sigue en marcha.
            if (ledger.lastStartedAt == session.startedAt &&
                ledger.lastOutcome == BootOutcome.ABANDONED
            ) {
                compatTestRepository.removeSession(titleId)
                liveCompatTest = null
                mutableUiState.value = mutableUiState.value.copy(compatTest = null)
            }
            return
        }
        closeCompatTest(report)
    }

    /**
     * Cancela la prueba en marcha: solo deja de observar. No se guarda
     * informe, no se borra nada y el juego sigue corriendo como siempre,
     * sin tocar. Sin prueba en marcha, no hace nada.
     */
    fun cancelCompatTest() {
        val titleId = mutableUiState.value.titleId ?: return
        if (liveCompatTest == null) return
        compatTestRepository.removeSession(titleId)
        liveCompatTest = null
        mutableUiState.value = mutableUiState.value.copy(compatTest = null)
    }

    /** Olvida los informes guardados de este juego (el jugador los borró). */
    fun clearCompatTestReports() {
        val titleId = mutableUiState.value.titleId ?: return
        compatTestRepository.clearReports(titleId)
        mutableUiState.value = mutableUiState.value.copy(compatTestReports = emptyList())
    }

    // ---- Perfil automático (Jugar sin portear, Fase 3) ----

    /** Registra el primer arranque de este juego (arrancó / negro / se cerró) en attempts/ del dir del perfil. */
    fun recordAttempt(profileDir: String, result: String, logFile: String?, aliasHeadroom: Int) {
        PortRunner(environmentSetup, guestLauncher, locale::str) { _ -> }
            .recordAttempt(profileDir, result, logFile, aliasHeadroom) { code ->
                // Un intento nuevo deja sin efecto el plan anterior y el error de un reintento fallido: el
                // reintento se pide otra vez, con este intento.
                if (code == 0) mutableUiState.value = mutableUiState.value.copy(
                    autoProfileLastAttempt = result, autoProfilePlan = null, autoProfileRetryError = null)
            }
    }

    /** Pide el plan del siguiente reintento (porter profiles retry --json): la tabla de fallos ya aplicó el paso del
     *  perfil en el disco (una clave de textura) o dice el espacio extra para el próximo port; el plan queda en el
     *  estado para que la pantalla lo enseñe y ofrezca portar de nuevo. Cuando el reintento falla, el plan queda en
     *  null (el botón de reintentar vuelve) y el motivo que dijo el porter queda en el estado para que la pantalla
     *  lo enseñe, en vez del texto genérico. */
    fun retryProfile(profileDir: String, logFile: String?, aliasHeadroom: Int) {
        // Un reintento nuevo deja sin efecto el error anterior: la pantalla lo enseña solo hasta que se pide otro.
        mutableUiState.value = mutableUiState.value.copy(autoProfileRetryError = null)
        val buf = StringBuilder()
        PortRunner(environmentSetup, guestLauncher, locale::str) { line -> buf.appendLine(line) }
            .retryProfile(profileDir, logFile, aliasHeadroom) { code ->
                if (code == 0) {
                    val plan = runCatching { JSONObject(buf.toString()) }.getOrNull()?.let { json ->
                        val step = json.optJSONObject("step")
                        AutoProfilePlan(
                            matched = json.optString("matched").takeIf { it.isNotEmpty() },
                            reason = json.optString("reason"),
                            aliasHeadroomGb = step?.optInt("alias_headroom_gb", -1)?.takeIf { it >= 0 },
                            rePort = step?.optBoolean("re-port", false) ?: false,
                            gameKey = step?.optJSONArray("game_key")?.let { arr ->
                                if (arr.length() >= 1) arr.optString(0) else null
                            },
                        )
                    }
                    mutableUiState.value = mutableUiState.value.copy(autoProfilePlan = plan, autoProfileRetryError = null)
                } else {
                    // El porter ya dijo el motivo en sus líneas [RED]; sin ellas (el proceso no llegó a arrancar,
                    // o lo mató el sistema), la pantalla enseña el texto genérico.
                    val reason = retryErrorText(buf.toString()) ?: locale.str(R.string.autoprofile_retry_failed)
                    mutableUiState.value = mutableUiState.value.copy(autoProfilePlan = null, autoProfileRetryError = reason)
                }
            }
    }

    /** Exporta el perfil de este juego (game.tsv, encuesta, intentos) como un zip que profiles import lee de vuelta. */
    fun exportProfile(profileDir: String, outZip: String) {
        PortRunner(environmentSetup, guestLauncher, locale::str) { _ -> }
            .exportProfile(profileDir, outZip) { code ->
                mutableUiState.value = mutableUiState.value.copy(
                    autoProfileExportPath = if (code == 0) outZip else null,
                    autoProfileExportFailed = code != 0,
                )
            }
    }

    fun dismissAutoProfileExport() {
        mutableUiState.value = mutableUiState.value.copy(autoProfileExportPath = null, autoProfileExportFailed = false)
    }

    // ---- Actualización de perfiles (Fase 7 de "Fases 1 a 10", Parte A) ----

    /** Lee el estado del índice y las reglas actualizadas al estado de la pantalla. */
    private fun refreshProfileUpdateState() {
        val state = profileUpdateRepository.state()
        mutableUiState.value = mutableUiState.value.copy(
            profileUpdate = state,
            profileUpdateRulesJson = profileUpdateRepository.currentFileText(DEVICE_REC_RULES_FILE),
        )
    }

    /**
     * Busca actualizaciones de perfiles (Fase 7b: la llamada de red ya
     * está conectada): descarga el índice de las fuentes permitidas,
     * lo verifica y lo aplica cuando es más nuevo. Sin respuesta de
     * ninguna fuente, se anota "no conectado"; con un índice que no se
     * puede leer ni verificar, el estado dice que la verificación
     * falló; sin índice publicado, los perfiles están al día.
     */
    fun checkProfileUpdate() {
        viewModelScope.launch { checkProfileUpdateNow() }
    }

    /** La revisión en sí (suspende hasta terminar; las pruebas la llaman directamente). */
    suspend fun checkProfileUpdateNow() {
        val now = System.currentTimeMillis()
        val fetch = withContext(Dispatchers.IO) {
            runCatching { profileUpdateClient.fetchLatest(profileUpdateRepository.sources()) }.getOrNull()
        }
        if (fetch == null || !fetch.reached) {
            profileUpdateRepository.recordCheck(now, false)
            refreshProfileUpdateState()
            return
        }
        val index = fetch.index
        if (index == null) {
            if (fetch.indexBroken) profileUpdateRepository.recordVerifyFailed(now, "hash_mismatch")
            else profileUpdateRepository.recordCheck(now, true)
            refreshProfileUpdateState()
            return
        }
        if (index.version <= profileUpdateRepository.state().currentVersion) {
            profileUpdateRepository.recordCheck(now, true)
            refreshProfileUpdateState()
            return
        }
        applyProfileIndex(fetch.indexJson, fetch.files)
    }

    /**
     * Aplica un índice ya descargado con sus archivos: el repositorio lo
     * verifica (hash del índice, versión más nueva, hash y tamaño de cada
     * archivo) antes de guardar nada, y conserva la versión anterior.
     * Un índice que no es un índice o que no verifica no cambia nada.
     */
    fun applyProfileIndex(indexJson: String, files: Map<String, String>) {
        val index = ProfileIndexJson.decode(indexJson) ?: return
        profileUpdateRepository.applyIndex(index, files)
        refreshProfileUpdateState()
    }

    /** Vuelve a la versión anterior de perfiles (y deja la actual como anterior). */
    fun rollbackProfileIndex() {
        profileUpdateRepository.rollback()
        refreshProfileUpdateState()
    }

    // ---- Búsqueda de traducciones y mods (Fase 7 de "Fases 1 a 10", Parte B) ----

    /** Lee si la búsqueda está prendida, el aviso, los últimos resultados y el historial. */
    private fun refreshModSearchState() {
        val titleId = mutableUiState.value.titleId ?: return
        val enabled = modSearchRepository.enabled()
        val notice = modSearchRepository.noticeFor(titleId)
        val run = when {
            !enabled -> ModSearchRunState.DISABLED
            notice != null -> ModSearchRunState.NOTICE_PENDING
            ModSearch.shouldAutoSearch(enabled, modSearchRepository.lastSearchAt(titleId),
                System.currentTimeMillis()) -> ModSearchRunState.DUE
            else -> ModSearchRunState.IDLE
        }
        mutableUiState.value = mutableUiState.value.copy(
            modSearchEnabled = enabled,
            modSearchRun = run,
            modSearchNotice = notice,
            modSearchLastResults = modSearchRepository.lastResultsFor(titleId),
            modSearchHistory = modSearchRepository.history(),
        )
    }

    /** Prende o apaga la búsqueda de traducciones (la misma clave que Ajustes). */
    fun setModSearchEnabled(on: Boolean) {
        modSearchRepository.setEnabled(on)
        refreshModSearchState()
    }

    /** Prende o apaga una fuente de la búsqueda (las 4 prendidas por defecto). */
    fun setModSearchSourceEnabled(source: ModSourceId, on: Boolean) {
        modSearchRepository.setSourceEnabled(source, on)
        refreshModSearchState()
    }

    /** Descarta el aviso pendiente de este juego (sin instalar nada). */
    fun dismissModSearchNotice() {
        val titleId = mutableUiState.value.titleId ?: return
        modSearchRepository.clearNotice(titleId)
        refreshModSearchState()
    }

    /**
     * La entrada del cliente de red (Fase 7b: la llama
     * [runModSearchNow] por fuente): anota la búsqueda con sus
     * resultados, guarda los últimos de este juego y deja el aviso si
     * algo es para este juego. Los resultados de otros juegos no dejan
     * aviso.
     */
    fun deliverModSearchResults(source: ModSourceId,
                                results: List<ModSearchResult>) {
        val titleId = mutableUiState.value.titleId ?: return
        val now = System.currentTimeMillis()
        val forGame = results.filter {
            ModSearch.normalizeTitleId(it.titleId) == ModSearch.normalizeTitleId(titleId)
        }
        modSearchRepository.recordSearch(ModSearchEntry(now, source, titleId, forGame.size), forGame)
        if (forGame.isNotEmpty()) {
            modSearchRepository.setNotice(ModSearchNotice(titleId, source, forGame[0], forGame.size, now))
        }
        refreshModSearchState()
    }

    /**
     * La búsqueda automática de este juego (Fase 7b: la llamada de red
     * ya está conectada): por cada fuente prendida, busca por el
     * nombre del juego, anota la búsqueda y deja el aviso cuando algo
     * es para este juego; cuando encuentra algo, avisa también con la
     * notificación del sistema. Suspende hasta que todas las fuentes
     * contestaron; [open] la lanza cuando toca. Una fuente que no
     * contesta no tumba a las demás. Si el jugador cambió de juego
     * mientras buscaba, no se anota nada (la próxima apertura vuelve
     * a tocar).
     */
    suspend fun runModSearchNow() {
        val titleId = mutableUiState.value.titleId ?: return
        if (!modSearchRepository.enabled()) return
        if (!ModSearch.shouldAutoSearch(true, modSearchRepository.lastSearchAt(titleId),
                System.currentTimeMillis())) return
        val gameName = activePack?.let { GameIdentity.displayName(it) }.orEmpty()
        if (gameName.isBlank()) return
        val sources = modSearchRepository.sourcesEnabled()
        val perSource = withContext(Dispatchers.IO) {
            ModSourceId.values().filter { it in sources }.map { source ->
                source to runCatching {
                    modSearchClient.search(source, titleId, gameName, profileGameVersion)
                }.getOrDefault(emptyList())
            }
        }
        if (mutableUiState.value.titleId != titleId) return
        var totalFound = 0
        var noticeSource: ModSourceId? = null
        for ((source, results) in perSource) {
            val forGame = results.filter {
                ModSearch.normalizeTitleId(it.titleId) == ModSearch.normalizeTitleId(titleId)
            }
            deliverModSearchResults(source, results)
            if (forGame.isNotEmpty()) {
                totalFound += forGame.size
                noticeSource = source
            }
        }
        if (totalFound > 0 && noticeSource != null) {
            modSearchNotifier.notifyFound(titleId, gameName, totalFound, noticeSource)
        }
    }

    /**
     * Acepta el elemento exacto: solo si la coincidencia es verificada
     * (Title ID, versión y región contra el juego abierto) y el
     * resultado pasa la seguridad (hash publicado, página HTTPS). Con
     * descarga directa, el archivo se descarga solo y se instala en
     * cuanto verifica ([downloadAndInstallAccepted]); sin descarga
     * directa, el jugador lo baja desde la página y lo instala desde
     * un archivo descargado. Queda anotado como aceptado y el aviso
     * se quita.
     */
    fun acceptModSearchResult(result: ModSearchResult) {
        val titleId = mutableUiState.value.titleId ?: return
        if (ModSearch.verifyMatch(result, titleId, profileGameVersion, null) != ModMatch.VERIFIED) {
            mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "match")
            return
        }
        if (ModSearchSafety.rejectionReason(result) != null) {
            mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "safety")
            return
        }
        modSearchRepository.recordInstall(ModInstallRecord(
            result = result,
            acceptedAt = System.currentTimeMillis(),
            backupNote = "mod_layer",
        ))
        modSearchRepository.clearNotice(titleId)
        val hasDirectDownload = result.downloadUrl.isNotEmpty() &&
            ProfileUpdate.isHttpsOrigin(result.downloadUrl)
        mutableUiState.value = mutableUiState.value.copy(
            modSearchAccepted = result,
            modSearchFailure = null,
            modSearchDownloading = hasDirectDownload,
        )
        refreshModSearchState()
        if (hasDirectDownload) {
            viewModelScope.launch { downloadAndInstallAccepted(result) }
        }
    }

    /**
     * Descarga el elemento aceptado y lo instala (suspende hasta que
     * la descarga y la verificación terminan; la importación en sí
     * sigue siendo asíncrona, con su propio progreso en la pestaña
     * Mods). Sin enlace de descarga directa no hay nada que hacer (el
     * jugador lo baja desde la página y lo instala desde un archivo).
     * Una descarga que falla o un archivo que no verifica no instala
     * nada y lo dice; el elemento aceptado queda, para instalarlo
     * desde un archivo. El archivo temporal se borra cuando la
     * importación termina (o enseguida, si no arrancó).
     */
    suspend fun downloadAndInstallAccepted(result: ModSearchResult) {
        if (result.downloadUrl.isBlank() || !ProfileUpdate.isHttpsOrigin(result.downloadUrl)) {
            mutableUiState.value = mutableUiState.value.copy(modSearchDownloading = false)
            return
        }
        val zip = withContext(Dispatchers.IO) {
            runCatching { modSearchClient.downloadToTemp(result.downloadUrl) }.getOrNull()
        }
        if (zip == null || !zip.isFile) {
            mutableUiState.value = mutableUiState.value.copy(
                modSearchDownloading = false,
                modSearchFailure = "download",
            )
            return
        }
        val started = installModSearchResult(result, zip) { runCatching { zip.delete() } }
        mutableUiState.value = mutableUiState.value.copy(modSearchDownloading = false)
        if (!started) runCatching { zip.delete() }
    }

    /**
     * Instala el elemento aceptado desde un archivo ya descargado: la
     * coincidencia y el SHA-256 del archivo se verifican antes de tocar
     * nada; si verifican, el archivo va por el camino de importación de
     * siempre ([importMod]: exactamente una carpeta `romfs`, sin enlaces
     * ni salidas del directorio) y queda anotado como aceptado hasta
     * que la importación termina: solo entonces queda anotado como
     * instalado, con su copia de seguridad (el original nunca se
     * tocó). Si algo no verifica, o la importación falla, no se
     * instala nada y la pantalla lo dice. Devuelve si la importación
     * arrancó; [onImportDone] avisa cuando termina (para borrar un
     * archivo temporal, por ejemplo).
     */
    fun installModSearchResult(
        result: ModSearchResult,
        zip: File,
        onImportDone: ((Boolean) -> Unit)? = null,
    ): Boolean {
        val titleId = mutableUiState.value.titleId ?: return false
        if (ModSearch.verifyMatch(result, titleId, profileGameVersion, null) != ModMatch.VERIFIED) {
            mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "match")
            return false
        }
        if (ModSearchSafety.rejectionReason(result) != null) {
            mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "safety")
            return false
        }
        if (!ModSearch.verifyDownload(zip, result)) {
            mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "hash")
            return false
        }
        val zipSha256 = ModSearch.sha256Hex(zip)
        modSearchRepository.recordInstall(ModInstallRecord(
            result = result,
            acceptedAt = System.currentTimeMillis(),
            zipName = zip.name,
            zipSha256 = zipSha256,
            status = ModInstallStatus.ACCEPTED,
            backupNote = "mod_layer",
        ))
        mutableUiState.value = mutableUiState.value.copy(
            modSearchAccepted = null,
            modSearchFailure = null,
        )
        importMod(zip) { ok ->
            if (mutableUiState.value.titleId != titleId) {
                onImportDone?.invoke(ok)
                return@importMod
            }
            if (ok) {
                modSearchRepository.markInstalled(result.id, zip.name, zipSha256, System.currentTimeMillis())
            } else {
                mutableUiState.value = mutableUiState.value.copy(modSearchFailure = "import")
            }
            refreshModSearchState()
            onImportDone?.invoke(ok)
        }
        refreshModSearchState()
        return true
    }

    /**
     * Desinstala una traducción: quita su capa de la lista de mods (la
     * importación guarda el nombre del ZIP, que es como se la encuentra)
     * y lo anota. Si ya no está en la lista, igual queda anotado: no
     * había nada que quitar.
     */
    fun uninstallModSearchResult(result: ModSearchResult) {
        uninstallModSearchRecord(result, ModInstallStatus.UNINSTALLED)
    }

    /**
     * Restaura la copia original: lo mismo que desinstalar, dicho de
     * otra forma — con la capa de mod no hay archivos que reponer porque
     * los originales nunca se tocaron — pero queda anotado como
     * restauración para que el historial diga qué se hizo.
     */
    fun restoreModSearchOriginal(result: ModSearchResult) {
        uninstallModSearchRecord(result, ModInstallStatus.RESTORED)
    }

    private fun uninstallModSearchRecord(result: ModSearchResult, status: ModInstallStatus) {
        val installed = modSearchRepository.history().installs
            .firstOrNull { it.result.id == result.id }
        val zipName = installed?.zipName.orEmpty()
        val modId = if (zipName.isEmpty()) null
            else mutableUiState.value.mods?.mods?.firstOrNull { it.name == zipName }?.id
        if (modId != null) deleteMod(modId)
        modSearchRepository.updateInstall(result.id, status, System.currentTimeMillis())
        refreshModSearchState()
    }

    /** Olvida el historial de búsquedas e instalaciones (los mods instalados no se tocan). */
    fun clearModSearchHistory() {
        modSearchRepository.clearHistory()
        refreshModSearchState()
    }

    // ---- Informe de compatibilidad (Fase 8 de "Fases 1 a 10") ----

    /** Incluye o no la parte de mods en el informe (sí por defecto, si hay algo que contar). */
    fun setCompatReportIncludeMods(on: Boolean) {
        mutableUiState.value = mutableUiState.value.copy(compatReportIncludeMods = on)
    }

    /** Incluye o no el registro completo del juego (no por defecto: solo el resumen). */
    fun setCompatReportIncludeLogs(on: Boolean) {
        mutableUiState.value = mutableUiState.value.copy(compatReportIncludeLogs = on)
    }

    /** Olvida dónde se guardó el informe (la nota de "guardado en..." se esconde). */
    fun dismissCompatReportSaved() {
        mutableUiState.value = mutableUiState.value.copy(
            compatReportSavedPath = null, compatReportSaveFailed = false)
    }

    /**
     * Guarda el informe en la carpeta de informes del juego
     * (`<paquete>/reports/<Title ID>-<fecha>.txt`): el jugador ya lo
     * revisó en pantalla antes de guardar. Sin paquete no hay dónde
     * guardarlo. Lanza la versión que suspende; las pruebas la llaman
     * directamente.
     */
    fun saveCompatReport(text: String) {
        viewModelScope.launch { saveCompatReportNow(text) }
    }

    /**
     * El guardado en sí (suspende hasta terminar; las pruebas la llaman
     * directamente). Devuelve la ruta completa del archivo guardado, o
     * null cuando no se pudo guardar (sin juego abierto, sin paquete, o
     * no se pudo escribir). La pantalla enseña la ruta o el fallo.
     */
    suspend fun saveCompatReportNow(text: String): String? {
        val titleId = mutableUiState.value.titleId
        val pack = activePack
        if (titleId.isNullOrBlank() || pack == null) {
            mutableUiState.value = mutableUiState.value.copy(
                compatReportSaveFailed = true, compatReportSavedPath = null)
            return null
        }
        val now = System.currentTimeMillis()
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(pack, CompatReport.REPORTS_DIR)
                dir.mkdirs()
                val file = File(dir, CompatReport.fileName(titleId, now))
                file.writeText(text)
                file.absolutePath
            }.getOrNull()
        }
        mutableUiState.value = if (saved != null) {
            mutableUiState.value.copy(compatReportSavedPath = saved, compatReportSaveFailed = false)
        } else {
            mutableUiState.value.copy(compatReportSaveFailed = true, compatReportSavedPath = null)
        }
        return saved
    }

    // ---- Controles y mando (Fase 9 de "Fases 1 a 10") ----

    /** Olvida dónde se guardó el perfil de controles (la nota se esconde). */
    fun dismissControlExportSaved() {
        mutableUiState.value = mutableUiState.value.copy(
            controlExportSavedPath = null, controlExportFailed = false)
    }

    /** Olvida qué pasó en la última importación (la nota se esconde). */
    fun dismissControlImportStatus() {
        mutableUiState.value = mutableUiState.value.copy(controlImportStatus = null)
    }

    /**
     * Exporta el perfil de controles de este juego (tema, diseño táctil y
     * ajustes del mando) a la carpeta de controles del paquete
     * (`<paquete>/controls/<Title ID>-controls.json`). Sin paquete no hay
     * dónde guardarlo. Lanza la versión que suspende; las pruebas la
     * llaman directamente.
     */
    fun exportControlProfile() {
        viewModelScope.launch { exportControlProfileNow() }
    }

    /**
     * La exportación en sí (suspende hasta terminar; las pruebas la llaman
     * directamente). Devuelve la ruta completa del archivo guardado, o
     * null cuando no se pudo exportar (sin juego abierto, sin perfil, sin
     * paquete, o no se pudo escribir). La pantalla enseña la ruta o el
     * fallo, y el JSON también se puede compartir desde el diálogo.
     */
    suspend fun exportControlProfileNow(): String? {
        val titleId = mutableUiState.value.titleId
        val profile = mutableUiState.value.gameProfile
        val pack = activePack
        if (titleId.isNullOrBlank() || profile == null || pack == null) {
            mutableUiState.value = mutableUiState.value.copy(
                controlExportFailed = true, controlExportSavedPath = null)
            return null
        }
        val text = ControlProfileJson.encode(profile).toString()
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(pack, ControlProfileJson.CONTROLS_DIR)
                dir.mkdirs()
                val file = File(dir, ControlProfileJson.fileName(titleId))
                file.writeText(text)
                file.absolutePath
            }.getOrNull()
        }
        mutableUiState.value = if (saved != null) {
            mutableUiState.value.copy(controlExportSavedPath = saved, controlExportFailed = false)
        } else {
            mutableUiState.value.copy(controlExportFailed = true, controlExportSavedPath = null)
        }
        return saved
    }

    /**
     * Importa un perfil de controles desde un archivo (la pantalla lo
     * elige con el selector de archivos). Lanza la versión que suspende;
     * las pruebas la llaman directamente.
     */
    fun importControlProfile(file: File) {
        viewModelScope.launch { importControlProfileNow(file) }
    }

    /**
     * La importación en sí (suspende hasta terminar; las pruebas la llaman
     * directamente). Devuelve qué pasó: el perfil se aplica solo cuando el
     * archivo es de este juego (con aviso si es de otra versión); un
     * archivo de otro juego o que no se entiende no se aplica y el perfil
     * queda como estaba. Un archivo mayor que el tope no se lee.
     */
    suspend fun importControlProfileNow(file: File): ControlImportStatus {
        val titleId = mutableUiState.value.titleId
        val current = mutableUiState.value.gameProfile
        if (titleId.isNullOrBlank() || current == null) {
            mutableUiState.value = mutableUiState.value.copy(
                controlImportStatus = ControlImportStatus.INVALID)
            return ControlImportStatus.INVALID
        }
        val text = withContext(Dispatchers.IO) {
            runCatching {
                if (!file.isFile || file.length() > ControlProfileJson.MAX_IMPORT_BYTES) {
                    null
                } else {
                    file.readText(Charsets.UTF_8)
                }
            }.getOrNull()
        }
        val result = if (text == null) {
            ControlImportStatus.INVALID
        } else {
            val decoded = ControlProfileJson.decode(text, titleId, profileGameVersion)
            if (decoded.status == ControlImportStatus.APPLIED ||
                decoded.status == ControlImportStatus.APPLIED_VERSION_WARNING) {
                updateProfile(current.copy(
                    touchProfile = decoded.touchTheme,
                    touchLayout = decoded.touchLayout,
                    gamepad = decoded.gamepad,
                ))
            }
            decoded.status
        }
        mutableUiState.value = mutableUiState.value.copy(controlImportStatus = result)
        return result
    }

    // ---- Audio y estabilidad (Fase 10 de "Fases 1 a 10") ----

    /** Olvida el registro de errores de audio de este juego (el jugador lo borró). */
    fun clearAudioErrors() {
        val titleId = mutableUiState.value.titleId ?: return
        audioErrorRepository.clear(titleId)
        mutableUiState.value = mutableUiState.value.copy(audioErrors = emptyList())
    }

    /** Guarda el informe, olvida la sesión y actualiza la pantalla. */
    private fun closeCompatTest(report: CompatTestReport) {
        val titleId = report.titleId
        compatTestRepository.saveReport(report)
        compatTestRepository.removeSession(titleId)
        liveCompatTest = null
        if (mutableUiState.value.titleId == titleId) {
            mutableUiState.value = mutableUiState.value.copy(
                compatTest = null,
                compatTestReports = compatTestRepository.reportsFor(titleId),
            )
        }
    }

    /**
     * Aplica el perfil al paquete (en IO: son varios archivos). Sin paquete no hay
     * nada que aplicar: el perfil queda guardado y se aplica al guardar de nuevo.
     * Si falla, la pantalla lo dice (el perfil guardado no se pierde).
     */
    private fun applyProfile(profile: GameTechnicalProfile) {
        val pack = activePack ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = GameTechnicalProfileApplier.apply(pack, profile)
            if (!ok && mutableUiState.value.titleId == profile.titleId) {
                mutableUiState.value = mutableUiState.value.copy(profileApplyFailed = true)
            }
        }
    }


    private fun updateRunOptions(language: String?, driver: String?, replay: EnvSwitchChoice,
                                 menuButton: EnvSwitchChoice, movieFast: EnvSwitchChoice, externalDisplay: Boolean) {

        val pack = activePack ?: return

        val titleId = mutableUiState.value.titleId ?: return

        runOptionsJob?.cancel()

        runOptionsJob = viewModelScope.launch {

            runCatching { runOptionsRepository.update(pack, language, driver, replay, menuButton, movieFast, externalDisplay) }.fold(

                onSuccess = { snapshot ->

                    if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                        mutableUiState.value.copy(runOptions = snapshot, runOptionsFailure = null)

                },

                onFailure = { failure ->

                    if (failure is CancellationException) throw failure

                    if (mutableUiState.value.titleId == titleId) mutableUiState.value =

                        mutableUiState.value.copy(runOptionsFailure = failure)

                },

            )

        }

    }



    // ---- 模组（详情抽屉的「模组」页）：列表与选中读 data/ModStore，导入走 data/ModImport ----


    /** 选中一个模组（null = 关）；改选后重启游戏才生效，界面照实说 */

    fun selectMod(id: String?) {

        modStore?.select(id)

        refreshMods()

    }



    /** 删一个模组（选中的是它时 store 一并清了选择） */

    fun deleteMod(id: String) {

        modStore?.remove(id)

        refreshMods()

    }



    /**
     * 导入一个模组 ZIP：活儿在 IO 线程上（解压可能几百 MB），失败的话原样带回来给界面。
     * 完成后重读列表；新导入的模组不自动选中——玩家自己挑。
     * [onDone] avisa si la importación terminó bien (true) o si no
     * pudo ni arrancar o falló (false): sin tienda de mods o con otra
     * importación en marcha, avisa false enseguida; si se cancela,
     * también avisa false. Se avisa exactamente una vez.
     */

    fun importMod(zip: File, onDone: ((Boolean) -> Unit)? = null) {

        val store = modStore ?: run { onDone?.invoke(false); return }

        if (mutableUiState.value.mods?.importing == true) {
            onDone?.invoke(false)
            return
        }

        updateMods { it.copy(importing = true, failure = null) }

        modJob?.cancel()

        modJob = viewModelScope.launch {

            val titleId = mutableUiState.value.titleId

            val outcome = runCatching { withContext(Dispatchers.IO) { ModImport().import(zip, store.gameDir) } }

            // 收尾段不可取消：导入可能已经把目录发布出去了，元数据（名字与 romfs 路径）必须跟上，
            // 不然下次打开就是一个「已缺失」的幽灵条目（outcome 里的取消在 NonCancellable 里照常抛）

            withContext(NonCancellable) {

                try {

                    outcome.fold(

                        onSuccess = { imported -> store.add(imported.id, zip.name, imported.rel) },

                        onFailure = { failure ->

                            if (failure is CancellationException) throw failure

                        },

                    )

                    if (mutableUiState.value.titleId == titleId) {

                        updateMods { it.copy(importing = false, failure = outcome.exceptionOrNull()?.message) }

                        refreshMods()

                    }

                } finally {

                    onDone?.invoke(outcome.isSuccess)

                }

            }

        }

    }


    /** 只动 mods 那一块的放法（runOptions 与别的字段不动）；字段要不要清由调用方的 copy 写明 */

    private fun updateMods(transform: (ModsState) -> ModsState) {

        mutableUiState.value = mutableUiState.value.copy(mods = transform(mutableUiState.value.mods ?: ModsState()))

    }



    /** 重读模组列表、选中与包自带 overlay 的冲突（列表是几条目录项，主线程上读不碍事） */

    private fun refreshMods() {

        val store = modStore ?: return

        val env = activePack?.let { File(it, "env.txt") }

        updateMods { it.copy(

            mods = store.list(),

            selected = store.selected(),

            conflict = store.packOverlayConflict(env),

        ) }

    }



    fun close(titleId: String) {

        if (mutableUiState.value.titleId != titleId) return

        runOptionsJob?.cancel()

        runOptionsJob = null

        modJob?.cancel()

        modJob = null

        // La búsqueda automática también se para: sus resultados son de
        // este juego y al cerrar ya no se anotan (la próxima apertura
        // vuelve a tocar), y una búsqueda vieja en marcha no debe
        // bloquear la del próximo juego que se abra.
        modSearchJob?.cancel()

        modSearchJob = null

        modStore = null

        activePack = null

        profileGameVersion = ""

        liveCompatTest = null

        savedStateHandle[KEY_TITLE_ID] = null

        mutableUiState.value = GameDetailUiState()

    }



    private companion object {

        const val KEY_TITLE_ID = "gameDetailTitleId"

        /**
         * El motivo de un reintento fallido, tal como lo dijo el porter: sus líneas [RED], sin el prefijo, en
         * orden. Null cuando el porter no dijo nada (el proceso no llegó a arrancar, o lo mató el sistema): la
         * pantalla enseña entonces el texto genérico. La línea de salida (exit code) no empieza por [RED] y no
         * entra: no dice el motivo.
         */
        fun retryErrorText(output: String): String? {
            val red = output.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("[RED] ") }
                .map { it.removePrefix("[RED] ").trim() }
                .filter { it.isNotEmpty() }
                .toList()
            return red.joinToString("\n").takeIf { it.isNotEmpty() }
        }

    }

}

