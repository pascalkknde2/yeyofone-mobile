package com.yeyofone.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.MediaPlayer
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.yeyofone.app.PBX_AGENT_STATUSES
import com.yeyofone.app.PbxClient
import com.yeyofone.app.PbxError
import com.yeyofone.app.PbxFaxBox
import com.yeyofone.app.PbxHotDesk
import com.yeyofone.app.PbxMe
import com.yeyofone.app.PbxQueue
import com.yeyofone.app.PbxReply
import com.yeyofone.app.PbxRingGroup
import com.yeyofone.app.PbxVoicemail
import com.yeyofone.app.R
import com.yeyofone.app.faxDialString
import com.yeyofone.app.parseFaxes
import com.yeyofone.app.parseHotDesk
import com.yeyofone.app.parsePbxMe
import com.yeyofone.app.parseQueues
import com.yeyofone.app.parseRingGroups
import com.yeyofone.app.parseVoicemails
import com.yeyofone.app.ui.theme.*
import com.yeyofone.app.validDesk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PsTab(val label: Int) {
    Voicemail(R.string.ps_tab_voicemail),
    RingGroups(R.string.ps_tab_ring_groups),
    Queues(R.string.ps_tab_queues),
    Fax(R.string.ps_tab_fax),
    HotDesk(R.string.ps_tab_hot_desk),
}

@Composable
private fun PbxError.message(): String = stringResource(
    when (this) {
        PbxError.NotConfigured -> R.string.ps_err_not_configured
        PbxError.KeyRejected -> R.string.ps_err_key
        PbxError.NotInstalled -> R.string.ps_err_not_installed
        PbxError.Permission -> R.string.ps_err_permission
        PbxError.NotFound -> R.string.ps_err_not_found
        PbxError.SwitchDown -> R.string.ps_err_switch
        PbxError.Unreachable -> R.string.ps_err_unreachable
        PbxError.MeetingsOff -> R.string.meeting_not_set_up
        PbxError.InvalidNumber -> R.string.ps_err_fax_number
        PbxError.UnsupportedFile -> R.string.ps_err_fax_type
        PbxError.FileTooLarge -> R.string.ps_err_fax_size
        PbxError.ConversionFailed -> R.string.ps_err_fax_convert
        PbxError.Failed -> R.string.ps_err_failed
    },
)

/** Settings › Phone system: connect the FusionPBX add-on, then voicemail, ring groups, queues and fax. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneSystemScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var connected by remember { mutableStateOf(PbxClient.configured(context)) }
    var me by remember { mutableStateOf(PbxMe()) }
    var address by remember { mutableStateOf(PbxClient.savedUrl(context)) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<PbxError?>(null) }
    var tab by remember { mutableStateOf(PsTab.Voicemail) }
    var voicemails by remember { mutableStateOf<List<PbxVoicemail>>(emptyList()) }
    var groups by remember { mutableStateOf<List<PbxRingGroup>>(emptyList()) }
    var queues by remember { mutableStateOf<List<PbxQueue>>(emptyList()) }
    var faxes by remember { mutableStateOf<List<PbxFaxBox>>(emptyList()) }
    var desks by remember { mutableStateOf<List<PbxHotDesk>>(emptyList()) }
    var deskInput by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var playing by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    var faxNumber by rememberSaveable { mutableStateOf("") }
    var faxDocument by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var faxBox by rememberSaveable { mutableStateOf("") }
    var faxQueued by remember { mutableStateOf(false) }
    val faxDocumentName = remember(faxDocument) { faxDocument?.let { PbxClient.documentName(context, it) ?: it.lastPathSegment }.orEmpty() }
    var confirmDelete by remember { mutableStateOf<PbxVoicemail?>(null) }
    var reload by remember { mutableStateOf(0) }
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    val faxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // Backing out of the picker keeps the document already chosen.
        if (uri != null) { faxDocument = uri; faxQueued = false }
    }

    fun stopPlayback() {
        player[0]?.release(); player[0] = null; playing = null; paused = false
    }
    DisposableEffect(Unit) { onDispose { stopPlayback() } }
    var progress by remember { mutableStateOf(0f) }
    LaunchedEffect(playing) {
        progress = 0f
        while (playing != null) {
            player[0]?.let { if (it.duration > 0) progress = it.currentPosition.toFloat() / it.duration }
            delay(250)
        }
    }

    suspend fun call(action: String, params: Map<String, String> = emptyMap()) =
        withContext(Dispatchers.IO) { PbxClient.call(context, action, params) }

    fun act(action: String, params: Map<String, String>) {
        scope.launch {
            busy = true
            when (val reply = call(action, params)) {
                is PbxReply.Ok -> { error = null; reload++ }
                is PbxReply.Err -> error = reply.error
            }
            busy = false
        }
    }

    // What the user may do, once at connect time and when the page opens.
    LaunchedEffect(connected) {
        if (!connected) return@LaunchedEffect
        when (val reply = call("me")) {
            is PbxReply.Ok -> { me = parsePbxMe(reply.data); error = null }
            is PbxReply.Err -> error = reply.error
        }
    }
    // The open tab's data; queues refresh every few seconds, the rest once a minute.
    LaunchedEffect(connected, tab, reload, me) {
        if (!connected) return@LaunchedEffect
        while (true) {
            val (action, allowed) = when (tab) {
                PsTab.Voicemail -> "voicemails" to me.voicemail
                PsTab.RingGroups -> "ring_groups" to me.ringGroups
                PsTab.Queues -> "queues" to me.queues
                PsTab.Fax -> "faxes" to me.fax
                PsTab.HotDesk -> "hot_desk" to me.hotDesk
            }
            if (allowed) when (val reply = call(action)) {
                is PbxReply.Ok -> {
                    error = null
                    when (tab) {
                        PsTab.Voicemail -> voicemails = parseVoicemails(reply.data)
                        PsTab.RingGroups -> groups = parseRingGroups(reply.data)
                        PsTab.Queues -> queues = parseQueues(reply.data)
                        PsTab.Fax -> faxes = parseFaxes(reply.data)
                        PsTab.HotDesk -> desks = parseHotDesk(reply.data)
                    }
                }
                is PbxReply.Err -> error = reply.error
            }
            delay(if (tab == PsTab.Queues) 5_000 else 60_000)
        }
    }

    confirmDelete?.let { message ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            text = { Text(stringResource(R.string.ps_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    act("voicemail_delete", mapOf("uuid" to message.uuid))
                }) { Text(stringResource(R.string.ps_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }

    SettingsPage(stringResource(R.string.phone_system_title), onBack = onBack, glassBack = true) {
        error?.let { item { PageNote(it.message(), Modifier.padding(bottom = 4.dp)) } }
        if (!connected) {
            item {
                MoreSection(stringResource(R.string.ps_connection)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(address, { address = it; error = null }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ps_address)) }, singleLine = true, enabled = !busy)
                        OutlinedTextField(key, { key = it; error = null }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ps_key)) }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
                    }
                }
            }
            item { PageNote(stringResource(R.string.ps_intro)) }
            item {
                PageButton(stringResource(R.string.ps_connect), enabled = !busy && address.isNotBlank() && key.isNotBlank()) {
                    scope.launch {
                        busy = true
                        when (val reply = withContext(Dispatchers.IO) { PbxClient.connect(context, address, key) }) {
                            is PbxReply.Ok -> { key = ""; error = null; connected = true }
                            is PbxReply.Err -> error = reply.error
                        }
                        busy = false
                    }
                }
            }
            return@SettingsPage
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.ps_connection).uppercase(), Modifier.padding(start = 6.dp),
                    fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp, color = TextSecondary,
                )
                Column(Modifier.fillMaxWidth().shadow(2.dp, RoundedCornerShape(20.dp)).background(GlassCard, RoundedCornerShape(20.dp))) {
                ConnectionRow(stringResource(R.string.ps_connected, me.domain.ifEmpty { PbxClient.savedUrl(context) }), PbxClient.savedUrl(context)) {
                    stopPlayback(); PbxClient.disconnect(context); PbxClient.clearCache(context)
                    connected = false; me = PbxMe(); voicemails = emptyList(); groups = emptyList(); queues = emptyList(); faxes = emptyList(); desks = emptyList()
                }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PsTab.entries.forEach { t ->
                    val on = t == tab
                    Row(
                        Modifier.clip(CircleShape).background(if (on) AccentBlue else GlassCard.copy(alpha = 0.45f))
                            .border(1.dp, if (on) AccentBlue else CardWhite.copy(alpha = 0.55f), CircleShape)
                            .selectable(selected = on, role = Role.Tab) { stopPlayback(); tab = t }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(stringResource(t.label), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, color = if (on) Color.White else TextPrimary)
                        if (t == PsTab.Voicemail && voicemails.isNotEmpty()) {
                            Text(
                                voicemails.size.toString(), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else TextPrimary,
                                modifier = Modifier.background(if (on) Color.White.copy(alpha = 0.24f) else TextPrimary.copy(alpha = 0.08f), CircleShape).padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        }
        val allowed = when (tab) { PsTab.Voicemail -> me.voicemail; PsTab.RingGroups -> me.ringGroups; PsTab.Queues -> me.queues; PsTab.Fax -> me.fax; PsTab.HotDesk -> me.hotDesk }
        if (!allowed) {
            item { PageNote(stringResource(R.string.ps_err_permission)) }
            return@SettingsPage
        }
        when (tab) {
            PsTab.Voicemail -> if (voicemails.isEmpty()) item { EmptyCard(R.string.ps_empty_voicemail_title, R.string.ps_empty_voicemail) } else item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GlassCard)) {
                    voicemails.forEachIndexed { index, m ->
                        if (index > 0) MoreDivider(start = 18.dp)
                        val who = m.callerName.ifEmpty { m.callerNumber }.ifEmpty { stringResource(R.string.ps_unknown_caller) }
                        val whenText = DateUtils.getRelativeTimeSpanString(m.epoch * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                        val isCurrent = playing == m.uuid
                        val length = "${m.seconds / 60}:${"%02d".format(m.seconds % 60)}"
                        Column(
                            // A new message is tinted from its leading edge.
                            Modifier.fillMaxWidth()
                                .background(if (m.heard) Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)) else Brush.horizontalGradient(0f to PrimaryLight, 0.55f to Color.Transparent))
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!m.heard) Box(Modifier.size(8.dp).background(AccentBlue, CircleShape))
                                Text(who, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    stringResource(if (m.heard) R.string.ps_heard else R.string.ps_new),
                                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (m.heard) TextSecondary else AccentBlue,
                                    modifier = Modifier.background(if (m.heard) BackgroundGray else PrimaryLight, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Text("$whenText · $length · ${stringResource(R.string.ps_ext, m.mailbox)}", fontSize = 13.5.sp, color = TextSecondary)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val sounding = isCurrent && !paused
                                ActionPill(
                                    stringResource(if (sounding) R.string.ps_pause else R.string.ps_play), !busy,
                                    icon = if (sounding) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    fill = if (sounding) AccentBlue else PrimaryLight, content = if (sounding) Color.White else AccentBlue,
                                    outline = if (sounding) AccentBlue else AccentBlue.copy(alpha = 0.2f),
                                ) {
                                    if (isCurrent) {
                                        player[0]?.let { if (paused) it.start() else it.pause() }
                                        paused = !paused
                                        return@ActionPill
                                    }
                                    stopPlayback()
                                    scope.launch {
                                        busy = true
                                        val file = withContext(Dispatchers.IO) { PbxClient.voicemailAudio(context, m.uuid) }
                                        busy = false
                                        if (file == null) { error = PbxError.NotFound; return@launch }
                                        runCatching {
                                            player[0] = MediaPlayer().apply {
                                                setDataSource(file.path); prepare()
                                                setOnCompletionListener { stopPlayback() }
                                                start()
                                            }
                                            playing = m.uuid
                                        }.onFailure { stopPlayback(); error = PbxError.Failed }
                                        if (!m.heard) act("voicemail_mark", mapOf("uuid" to m.uuid, "status" to "saved"))
                                    }
                                }
                                ActionPill(stringResource(if (m.heard) R.string.ps_mark_unheard else R.string.ps_mark_heard), !busy) {
                                    act("voicemail_mark", mapOf("uuid" to m.uuid, "status" to if (m.heard) "new" else "saved"))
                                }
                                if (me.voicemailDelete) {
                                    Spacer(Modifier.weight(1f))
                                    // Icon only, so the row fits in the longer languages; the label is read aloud.
                                    Box(
                                        Modifier.size(36.dp).clip(CircleShape).clickable(enabled = !busy, role = Role.Button) { confirmDelete = m },
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Outlined.Delete, stringResource(R.string.ps_delete), tint = AccentRed, modifier = Modifier.size(20.dp)) }
                                }
                            }
                            if (isCurrent) {
                                val box = RoundedCornerShape(10.dp)
                                Row(
                                    Modifier.fillMaxWidth().background(BackgroundGray, box).border(1.dp, BorderLight, box).padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    LinearProgressIndicator(progress = { progress }, Modifier.weight(1f), color = AccentBlue, trackColor = BorderLight)
                                    val at = (progress * m.seconds).toInt()
                                    Text("${at / 60}:${"%02d".format(at % 60)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextSecondary)
                                }
                            }
                        }
                    }
                }
            }

            PsTab.RingGroups -> if (groups.isEmpty()) item { EmptyCard(R.string.ps_empty_ring_groups_title, R.string.ps_empty_ring_groups) } else item {
                MoreSection(stringResource(R.string.ps_tab_ring_groups)) {
                    groups.forEachIndexed { index, g ->
                        if (index > 0) MoreDivider(start = 20.dp)
                        val numbers = g.destinations.filter { it.enabled }.joinToString(", ") { it.number }.ifEmpty { stringResource(R.string.ps_no_destinations) }
                        InfoRow("${g.name} · ${g.extension}", "${g.strategy} · $numbers") {
                            if (me.ringGroupEdit) TextButton(enabled = !busy, onClick = { act("ring_group_toggle", mapOf("uuid" to g.uuid, "enabled" to (!g.enabled).toString())) }) {
                                Text(stringResource(if (g.enabled) R.string.ps_disable else R.string.ps_enable))
                            }
                        }
                    }
                }
            }

            PsTab.Queues -> if (queues.isEmpty()) item { EmptyCard(R.string.ps_empty_queues_title, R.string.ps_empty_queues) } else queues.forEach { q ->
                item(key = q.uuid) {
                    MoreSection("${q.name} · ${q.extension}") {
                        ValueRow(stringResource(R.string.ps_waiting, q.waiting?.toString() ?: "—"), q.strategy)
                        if (q.agents.isEmpty()) PageNote(stringResource(R.string.ps_no_agents), Modifier.padding(20.dp, 8.dp))
                        q.agents.forEach { a ->
                            MoreDivider(start = 20.dp)
                            InfoRow(a.name.ifEmpty { a.id }, "${a.id} · ${a.status.ifEmpty { PBX_AGENT_STATUSES.last() }}") {
                                if (a.mine) Column {
                                    PBX_AGENT_STATUSES.forEach { s ->
                                        TextButton(enabled = !busy && s != a.status, onClick = { act("agent_status", mapOf("uuid" to a.uuid, "status" to s)) }) {
                                            Text(stringResource(when (s) { "Available" -> R.string.ps_status_available; "On Break" -> R.string.ps_status_on_break; else -> R.string.ps_status_logged_out }), fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PsTab.Fax -> {
                if (faxes.isNotEmpty() && me.faxSend) item {
                    val box = faxes.firstOrNull { it.uuid == faxBox } ?: faxes.first()
                    MoreSection(stringResource(R.string.ps_send_fax)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (faxes.size > 1) {
                                Text(stringResource(R.string.ps_fax_send_from), fontSize = 13.sp, color = TextSecondary)
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    faxes.forEach { f ->
                                        val on = f.uuid == box.uuid
                                        ActionPill(
                                            "${f.name} · ${f.extension}", !busy,
                                            fill = if (on) PrimaryLight else KeypadBackground,
                                            content = if (on) AccentBlue else TextPrimary,
                                            outline = if (on) AccentBlue else BorderLight,
                                        ) { faxBox = f.uuid }
                                    }
                                }
                            }
                            OutlinedTextField(
                                faxNumber,
                                { faxNumber = it.filter { c -> c.isDigit() || c in "*#+(). -" }.take(64); faxQueued = false },
                                Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ps_fax_number)) },
                                singleLine = true,
                                enabled = !busy,
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                            )
                            TextButton(enabled = !busy, onClick = { faxPicker.launch(arrayOf("application/pdf", "image/tiff")) }) {
                                Text(faxDocumentName.ifEmpty { stringResource(R.string.ps_choose_fax_file) })
                            }
                            PageButton(
                                stringResource(R.string.ps_send_fax),
                                enabled = !busy && faxDialString(faxNumber) != null && faxDocument != null,
                            ) {
                                val document = faxDocument
                                if (document != null) {
                                    scope.launch {
                                        busy = true
                                        val reply = withContext(Dispatchers.IO) { PbxClient.sendFax(context, box.uuid, faxNumber, document) }
                                        busy = false
                                        when (reply) {
                                            is PbxReply.Ok -> { error = null; faxNumber = ""; faxDocument = null; faxQueued = true; reload++ }
                                            is PbxReply.Err -> error = reply.error
                                        }
                                    }
                                }
                            }
                            if (faxQueued) Text(stringResource(R.string.ps_fax_queued), fontSize = 13.sp, color = TextSecondary)
                        }
                    }
                }
                if (faxes.isEmpty()) item { EmptyCard(R.string.ps_empty_fax_title, R.string.ps_empty_fax) } else faxes.forEach { f ->
                item(key = f.uuid) {
                    MoreSection("${f.name} · ${f.extension}") {
                        f.files.forEachIndexed { index, file ->
                            if (index > 0) MoreDivider(start = 20.dp)
                            val title = if (file.sent) stringResource(R.string.ps_fax_sent_to, file.remote) else stringResource(R.string.ps_fax_from, file.remote.ifEmpty { stringResource(R.string.ps_unknown_caller) })
                            InfoRow(title, DateUtils.getRelativeTimeSpanString(file.epoch * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() + " · " + file.type.uppercase()) {
                                TextButton(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        val saved = withContext(Dispatchers.IO) { PbxClient.faxFile(context, file.uuid) }
                                        busy = false
                                        if (saved == null) { error = PbxError.NotFound; return@launch }
                                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.diagnostics", saved)
                                        val mime = if (saved.extension == "pdf") "application/pdf" else "image/tiff"
                                        runCatching {
                                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                                        }.onFailure { error = PbxError.Failed }
                                    }
                                }) { Text(stringResource(R.string.ps_fax_share)) }
                            }
                        }
                    }
                }
            }
            }
            PsTab.HotDesk -> if (desks.isEmpty()) item { EmptyCard(R.string.ps_empty_hot_desk_title, R.string.ps_empty_hot_desk) } else {
                item { PageNote(stringResource(R.string.ps_hot_desk_intro)) }
                item {
                    MoreSection(stringResource(R.string.ps_tab_hot_desk)) {
                        desks.forEachIndexed { index, d ->
                            if (index > 0) MoreDivider(start = 20.dp)
                            val input = deskInput[d.extension].orEmpty()
                            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                                Text(stringResource(R.string.ps_extension, d.extension), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                Text(
                                    if (d.signedIn) stringResource(R.string.ps_also_ringing, d.desks.joinToString(", ")) else stringResource(R.string.ps_not_signed_in),
                                    fontSize = 13.sp, color = TextSecondary,
                                )
                                if (!d.signedIn) {
                                    OutlinedTextField(
                                        input, { deskInput = deskInput + (d.extension to it.filter { c -> c.isDigit() || c == '*' }) },
                                        Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(stringResource(R.string.ps_desk_number)) },
                                        singleLine = true, enabled = !busy,
                                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                                    )
                                }
                                TextButton(
                                    enabled = !busy && (d.signedIn || validDesk(input, d.extension)),
                                    onClick = {
                                        if (d.signedIn) act("hot_desk_sign_out", mapOf("extension" to d.extension))
                                        else act("hot_desk_sign_in", mapOf("extension" to d.extension, "desk" to input))
                                    },
                                ) { Text(stringResource(if (d.signedIn) R.string.ps_sign_out else R.string.ps_sign_in)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The PBX this phone is connected to, its address with a copy button, and a way to disconnect. */
@Composable
private fun ConnectionRow(title: String, url: String, onDisconnect: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1_400); copied = false } }
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 16.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The dot stays beside the first line when a long address wraps the title.
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.padding(top = 6.dp).size(9.dp).background(AccentGreen, CircleShape))
                Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(url, Modifier.weight(1f, fill = false), fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = TextSecondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PBX", url))
                        copied = true
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy, stringResource(R.string.ps_copy_url), tint = if (copied) AccentGreen else TextSecondary, modifier = Modifier.size(14.dp))
                }
            }
        }
        ActionPill(stringResource(R.string.ps_disconnect), true, onClick = onDisconnect)
    }
}

/** A small rounded button, outlined unless given other colors. */
@Composable
private fun ActionPill(
    label: String,
    enabled: Boolean,
    icon: ImageVector? = null,
    fill: Color = KeypadBackground,
    content: Color = TextPrimary,
    outline: Color = BorderLight,
    onClick: () -> Unit,
) = Row(
    Modifier.clip(CircleShape).background(fill).border(1.dp, outline, CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    val tint = content.copy(alpha = if (enabled) 1f else 0.4f)
    if (icon != null) Icon(icon, null, tint = tint, modifier = Modifier.size(15.dp))
    Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
}

/** Nothing to show in a tab: an icon, a short title and why. */
@Composable
private fun EmptyCard(title: Int, detail: Int) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GlassCard).padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(44.dp).background(BackgroundGray, CircleShape).border(1.dp, BorderLight, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Call, null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        }
        Text(stringResource(title), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextPrimary, textAlign = TextAlign.Center)
        Text(stringResource(detail), fontSize = 13.5.sp, color = TextSecondary, textAlign = TextAlign.Center)
    }
}
