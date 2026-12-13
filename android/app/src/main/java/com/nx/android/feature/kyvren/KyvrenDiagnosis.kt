package com.nx.android.feature.kyvren

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.agent.runtime.AgentModelProfile
import com.nx.android.agent.runtime.AgentModelStore
import com.nx.android.data.AssistantFixClient
import com.nx.android.data.StubFixStore
import com.nx.android.domain.GameEntry
import com.nx.android.domain.StubFix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * La tarjeta de diagnóstico de KYVREN (Sistema Dual, Fase 5): qué limita a
 * este juego según su última corrida medida, la propuesta de una
 * excepción de una línea (asistente, regla conocida o la mano del
 * jugador) y los botones que actúan. Nada se aplica sin el toque del
 * jugador: «Probar arreglo» guarda la línea validada y la raíz reprepara
 * y vuelve a lanzar.
 *
 * Edward revirtió su decisión de quitar la IA («Con IA: conectá el
 * asistente»): el asistente se configura en Configuración con su clave,
 * escrita por él en la app; aquí solo se le pregunta con el summary y los
 * stubs saneados, y su respuesta pasa por la validación determinista del
 * dominio antes de mostrarse como aplicable.
 */

private val DiagPanel = Color(0xFF17171D)
private val DiagRed = Color(0xFFE30613)
private val DiagWhite = Color(0xFFFFFFFF)
private val DiagMuted = Color(0xFFB9B9C4)

@Composable
internal fun KyvrenDiagnosisCard(
    entry: GameEntry,
    firmwareImported: Boolean,
    assistant: AssistantFixClient,
    onSavedFix: (StubFix.Proposal) -> Unit,
    onReprepare: () -> Unit,
    onAutoDriver: () -> Unit,
    onImportFirmware: () -> Unit,
    onShareLog: () -> Unit,
    onShareRecipe: (String) -> Unit,
    onDelete: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember(entry.key) { mutableStateOf<StubFixStore.Snapshot?>(null) }
    var proposal by remember(entry.key) { mutableStateOf<StubFix.Proposal?>(null) }
    var note by remember(entry.key) { mutableStateOf("") }
    var asking by remember(entry.key) { mutableStateOf(false) }
    var manualOpen by remember(entry.key) { mutableStateOf(false) }
    var manualKind by remember(entry.key) { mutableStateOf("env") }
    var manualValue by remember(entry.key) { mutableStateOf("") }
    var manualReason by remember(entry.key) { mutableStateOf("") }
    var deleteConfirm by remember(entry.key) { mutableStateOf(false) }

    LaunchedEffect(entry.key) {
        val pack = entry.pack?.pack
        val snap = if (pack == null) null else withContext(Dispatchers.IO) {
            StubFixStore.read(pack, entry.titleId)
        }
        snapshot = snap
        if (snap != null && proposal == null) {
            proposal = StubFix.deterministicProposal(entry.titleId, snap.logText, snap.existing)
        }
    }

    val snap = snapshot
    val card = StubFix.card(
        titleId = entry.titleId,
        summary = snap?.summary,
        logText = snap?.logText.orEmpty(),
        driverRuleMarker = snap?.driverMarker,
        manualDriverRow = snap?.manualDriverRow,
        fpsTarget = snap?.fpsTarget,
        firmwareImported = firmwareImported,
        hasUserLines = snap?.userLines?.isNotEmpty() == true,
    )

    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DiagPanel)
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Text("Diagnóstico", color = DiagWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        if (entry.pack == null) {
            Text(
                "Este juego todavía no tiene paquete en KYVREN: al prepararlo y jugarlo, " +
                    "aquí va a decir qué lo limita con datos reales de la corrida.",
                color = DiagMuted, fontSize = 13.sp,
            )
        } else if (snap == null) {
            Text("Leyendo la última corrida…", color = DiagMuted, fontSize = 13.sp)
        } else {
            card.limits.forEach { line ->
                Text("• $line", color = DiagMuted, fontSize = 13.sp)
                Spacer(Modifier.height(3.dp))
            }
            if (snap.existing.isNotEmpty()) {
                Text(
                    "Líneas de excepción que ya tiene (${snap.existing.size}/${StubFix.MAX_LINES}): " +
                        snap.existing.joinToString(", ") { "${it.kind} ${it.value}" },
                    color = DiagMuted, fontSize = 12.5.sp,
                )
                Spacer(Modifier.height(3.dp))
            }
        }

        proposal?.let { current ->
            Spacer(Modifier.height(8.dp))
            Text(current.source.label, color = DiagWhite, fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold)
            Text(
                "${current.line.kind}  ${current.line.value}",
                color = DiagWhite, fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            )
            Text(current.line.reason, color = DiagMuted, fontSize = 13.sp)
            val verdict = snap?.let { StubFix.validate(entry.titleId, it.existing, current) }
            if (verdict is StubFix.Verdict.Rejected) {
                Text("No se puede aplicar: ${verdict.why}", color = DiagRed, fontSize = 13.sp)
            }
        }
        if (note.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(note, color = DiagMuted, fontSize = 13.sp)
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (proposal != null && snap != null &&
                StubFix.validate(entry.titleId, snap.existing, proposal!!) == StubFix.Verdict.Ok
            ) {
                DiagChip("Probar arreglo", true) {
                    val pack = entry.pack?.pack ?: return@DiagChip
                    val current = proposal!!
                    scope.launch {
                        val verdict = withContext(Dispatchers.IO) {
                            StubFixStore.saveProposal(pack, entry.titleId, current)
                        }
                        when (verdict) {
                            StubFix.Verdict.Ok -> {
                                note = "Línea guardada. Repreparo con el arreglo y vuelvo a lanzar."
                                snapshot = withContext(Dispatchers.IO) {
                                    StubFixStore.read(pack, entry.titleId)
                                }
                                onSavedFix(current)
                            }
                            is StubFix.Verdict.Rejected -> note = "No se aplicó: ${verdict.why}"
                        }
                    }
                }
            }
            DiagChip(if (asking) "Preguntando…" else "Pedir propuesta al asistente", false) {
                if (asking) return@DiagChip
                val pack = entry.pack?.pack
                if (pack == null || snap == null) {
                    note = "Primero prepará y jugá el juego: la propuesta sale de su corrida real."
                    return@DiagChip
                }
                asking = true
                scope.launch {
                    val (system, user) = StubFix.assistantPrompt(
                        titleId = entry.titleId,
                        gameName = entry.label,
                        summary = snap.summary,
                        logExcerpt = snap.logText,
                        casesExcerpt = withContext(Dispatchers.IO) {
                            StubFixStore.cases(context, entry.titleId)
                        },
                        existing = snap.existing,
                    )
                    val answer = withContext(Dispatchers.IO) { assistant.ask(system, user) }
                    asking = false
                    answer.onSuccess { text ->
                        when (val parsed = StubFix.parseAssistantReply(text)) {
                            is StubFix.Answer.Fix -> {
                                proposal = parsed.proposal
                                note = "El asistente propuso una línea: revisala y tocá " +
                                    "«Probar arreglo» si te convence. Nada se aplicó todavía."
                            }
                            is StubFix.Answer.Safe -> {
                                proposal = null
                                note = "El asistente no propone arreglo: ${parsed.noFix.reason}"
                            }
                            null -> note = "El asistente respondió algo que no se pudo " +
                                "validar como propuesta: no se aplicó nada."
                        }
                    }.onFailure { error ->
                        note = error.message ?: "El asistente no respondió."
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagChip("Escribir mi excepción", manualOpen) { manualOpen = !manualOpen }
            if (StubFix.Action.AUTO_DRIVER in card.actions) {
                DiagChip("Usar driver automático y jugar", false) { onAutoDriver() }
            }
            if (StubFix.Action.REPREPARE_SHADERS in card.actions) {
                DiagChip("Traducir shaders y jugar", false) { onReprepare() }
            }
        }
        if (manualOpen) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("env", "cfg", "sdk").forEach { kind ->
                    DiagChip(kind, manualKind == kind) { manualKind = kind }
                }
            }
            Spacer(Modifier.height(8.dp))
            DiagField(
                value = manualValue,
                hint = when (manualKind) {
                    "env" -> "DM_MOVIE_AUDIO_SLOTS=32"
                    "cfg" -> "fps_target=30"
                    else -> "online_sdk=1"
                },
            ) { manualValue = it }
            Spacer(Modifier.height(8.dp))
            DiagField(manualReason, "Motivo: qué viste en la corrida") { manualReason = it }
            Spacer(Modifier.height(8.dp))
            DiagChip("Usar esta línea", true) {
                val mine = StubFix.Proposal(
                    StubFix.Line(manualKind, manualValue.trim(), manualReason.trim()),
                    StubFix.Source.USER,
                )
                val verdict = snap?.let { StubFix.validate(entry.titleId, it.existing, mine) }
                if (verdict is StubFix.Verdict.Rejected) {
                    note = "No se puede aplicar: ${verdict.why}"
                } else {
                    proposal = mine
                    note = "Tu línea pasó la validación: tocá «Probar arreglo» para aplicarla."
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Compartir registro siempre visible, también si el juego no funciona.
            DiagChip("Compartir registro", false) { onShareLog() }
            if (StubFix.Action.IMPORT_FIRMWARE in card.actions) {
                DiagChip("Importar firmware", false) { onImportFirmware() }
            }
            if (StubFix.Action.SHARE_RECIPE in card.actions && snap != null) {
                DiagChip("Compartir receta", false) {
                    onShareRecipe(
                        StubFix.recipe(entry.label, entry.titleId, snap.summary, snap.userLines)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Resolución adaptativa (Fase 1): auto por defecto donde es seguro;
            // si se ve mal, este toque lo apaga en este juego y vuelve a 1.0.
            DiagChip("Se ve mal", false) {
                val pack = entry.pack?.pack
                if (pack == null) {
                    note = "Este juego todavía no tiene paquete: no hay resolución adaptativa que apagar."
                } else {
                    scope.launch {
                        val verdict = withContext(Dispatchers.IO) {
                            StubFixStore.saveDrsOff(pack, entry.titleId)
                        }
                        note = when (verdict) {
                            StubFix.Verdict.Ok ->
                                "Resolución adaptativa apagada en este juego: al volver a jugar va a escala 1.0, como antes."
                            is StubFix.Verdict.Rejected -> "No se aplicó: ${verdict.why}"
                        }
                        if (verdict == StubFix.Verdict.Ok) {
                            snapshot = withContext(Dispatchers.IO) {
                                StubFixStore.read(pack, entry.titleId)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagChip(
                if (deleteConfirm) "Tocá de nuevo: eliminar por completo" else "Eliminar juego",
                deleteConfirm,
            ) {
                if (!deleteConfirm) {
                    deleteConfirm = true
                    onToast(
                        "Se elimina el paquete y el trabajo de preparación de la biblioteca. " +
                            "Tu archivo del juego y tus guardados no se tocan."
                    )
                } else {
                    onDelete()
                }
            }
        }
    }
}

@Composable
private fun DiagChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = DiagWhite,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) DiagRed else Color(0xFF23232B))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun DiagField(
    value: String,
    hint: String,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = DiagWhite, fontSize = 14.sp),
        cursorBrush = SolidColor(DiagRed),
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF23232B))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(hint, color = DiagMuted, fontSize = 14.sp)
            }
            inner()
        },
    )
}

/**
 * La configuración del asistente en KYVREN: endpoint compatible con
 * OpenAI, modelo y la clave que Edward escribe en la app. Se guarda en
 * el mismo almacén del asistente compartido (clave cifrada en el
 * teléfono, nunca en chat ni en el repo) y queda como modelo activo.
 */
@Composable
internal fun KyvrenAssistantSettings(
    models: AgentModelStore,
    assistant: AssistantFixClient,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var endpoint by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val profile = withContext(Dispatchers.IO) { models.active() }
        if (profile != null) {
            endpoint = profile.baseUrl
            model = profile.modelName
        }
        status = assistant.missing()
            ?: "Asistente listo: la tarjeta de diagnóstico puede pedirle propuestas."
    }

    Column {
        Text(
            "Asistente para arreglos (opcional): con tu endpoint y tu clave, la tarjeta " +
                "de diagnóstico de cada juego le pide una propuesta de una línea desde la " +
                "corrida real. Tu clave la escribís vos aquí, queda cifrada en tu teléfono " +
                "y solo viaja a tu endpoint cuando pedís una propuesta, junto al resumen " +
                "de la corrida y los stubs (sin rutas ni contenido del juego). Sin " +
                "asistente, la tarjeta igual funciona con reglas conocidas.",
            color = DiagMuted, fontSize = 13.5.sp,
        )
        Spacer(Modifier.height(10.dp))
        DiagField(endpoint, "Endpoint, ej. https://api.ejemplo.com/v1") { endpoint = it }
        Spacer(Modifier.height(8.dp))
        DiagField(model, "Modelo, ej. el nombre que da tu proveedor") { model = it }
        Spacer(Modifier.height(8.dp))
        DiagField(key, "Tu clave (queda en tu teléfono)", password = true) { key = it }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagChip("Guardar asistente", true) {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        val existing = models.list().firstOrNull { it.id == PROFILE_ID }
                        val useKey = key.trim().ifBlank { existing?.apiKey.orEmpty() }
                        if (endpoint.isBlank() || model.isBlank() || useKey.isBlank()) {
                            false
                        } else {
                            models.save(
                                AgentModelProfile(
                                    id = PROFILE_ID,
                                    providerId = "custom",
                                    label = "KYVREN diagnóstico",
                                    baseUrl = endpoint.trim(),
                                    modelName = model.trim(),
                                    apiKey = useKey,
                                )
                            ).isSuccess && models.setActive(PROFILE_ID).isSuccess
                        }
                    }
                    key = ""
                    status = if (saved) {
                        "Asistente guardado y activo. Tu clave quedó en tu teléfono."
                    } else {
                        "Completá endpoint, modelo y clave para guardar el asistente."
                    }
                    onToast(status)
                }
            }
        }
        if (status.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(status, color = DiagMuted, fontSize = 13.sp)
        }
    }
}

private const val PROFILE_ID = "kyvren-fase5"
