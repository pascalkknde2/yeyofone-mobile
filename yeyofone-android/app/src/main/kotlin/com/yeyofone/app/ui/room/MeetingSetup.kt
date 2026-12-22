package com.yeyofone.app.ui.room

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeyofone.app.MeetingPage
import com.yeyofone.app.MeetingStart
import com.yeyofone.app.PbxClient
import com.yeyofone.app.PbxColleague
import com.yeyofone.app.PbxReply
import com.yeyofone.app.PbxScheduledMeeting
import com.yeyofone.app.R
import com.yeyofone.app.meetingInitials
import com.yeyofone.app.meetingInvitationText
import com.yeyofone.app.meetingLink
import com.yeyofone.app.meetingRoomFromLink
import com.yeyofone.app.newMeetingRoom
import com.yeyofone.app.parsePbxColleagues
import com.yeyofone.app.parsePbxMeetings
import com.yeyofone.app.ui.theme.AccentBlue
import com.yeyofone.app.ui.theme.AccentGreen
import com.yeyofone.app.ui.theme.AccentOrange
import com.yeyofone.app.ui.theme.AccentRed
import com.yeyofone.app.ui.theme.BackgroundGray
import com.yeyofone.app.ui.theme.BorderLight
import com.yeyofone.app.ui.theme.CardWhite
import com.yeyofone.app.ui.theme.DangerLight
import com.yeyofone.app.ui.theme.InactiveGray
import com.yeyofone.app.ui.theme.OrangeLight
import com.yeyofone.app.ui.theme.PrimaryLight
import com.yeyofone.app.ui.theme.RadioBorder
import com.yeyofone.app.ui.theme.TextPrimary
import com.yeyofone.app.ui.theme.TextSecondary
import com.yeyofone.app.upcomingMeetings
import com.yeyofone.app.validMeetingEmail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val AVATAR_PALETTE = listOf(0xFF567A9D, 0xFF6B709D, 0xFF946E78, 0xFF5A847E, 0xFF8D8064, 0xFF697D9A)

@Composable
private fun SetupAvatar(id: String, name: String, size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(AVATAR_PALETTE[(id.hashCode() and 0x7fffffff) % AVATAR_PALETTE.size])),
        contentAlignment = Alignment.Center,
    ) { Text(meetingInitials(name.ifEmpty { id }), color = Color.White, fontSize = (size * 0.38f).sp, fontWeight = FontWeight.SemiBold) }
}

private fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("YeyoFone", text))
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun nextFullHour(): Long = Calendar.getInstance().apply {
    add(Calendar.HOUR_OF_DAY, 1)
    set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** A pill holding two choices, the chosen one filled. With `fill` the choices share the full width. */
@Composable
private fun Segment(labels: List<String>, selected: Int, fill: Boolean = false, onSelect: (Int) -> Unit) {
    Row((if (fill) Modifier.fillMaxWidth() else Modifier).clip(CircleShape).background(BorderLight.copy(alpha = 0.7f)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Text(
                label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = if (on) Color.White else TextSecondary,
                modifier = (if (fill) Modifier.weight(1f) else Modifier).clip(CircleShape).background(if (on) AccentBlue else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onSelect(index) }.padding(horizontal = 24.dp, vertical = 10.dp),
            )
        }
    }
}

/** A white card with a small capitals label over its content. */
@Composable
private fun SetupCard(label: String, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().shadow(1.dp, shape).background(CardWhite, shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label.uppercase(), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, color = TextSecondary)
        content()
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextPrimary, modifier = Modifier.padding(top = 4.dp))

/** Camera or microphone when joining: blue when on, red when off. */
@Composable
private fun DeviceToggle(on: Boolean, label: String, icon: ImageVector, modifier: Modifier, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val tint = if (on) AccentBlue else AccentRed
    Row(
        modifier.clip(shape).background(if (on) PrimaryLight else DangerLight).border(1.5.dp, tint.copy(alpha = 0.3f), shape)
            .toggleable(value = on, role = Role.Switch) { onToggle() }.padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

/** The grey pills that open the date and time pickers. */
@Composable
private fun PickerPill(text: String, onClick: () -> Unit) = Text(
    text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary,
    modifier = Modifier.clip(CircleShape).background(BackgroundGray).border(1.5.dp, BorderLight, CircleShape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
)

/**
 * Before a meeting: pick colleagues and a time, copy or share the link, or join one that is
 * coming up. `onJoin` gets the room and whether the camera and microphone should start on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeetingSetupContent(
    myName: String,
    start: MeetingStart,
    joining: Boolean,
    error: Int?,
    onJoin: (room: String, camera: Boolean, mic: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Links are the PBX's web page once the add-on's address is known.
    LaunchedEffect(Unit) { MeetingPage.set(PbxClient.savedUrl(context)) }
    var tab by remember { mutableStateOf(start.tab) }
    var title by remember { mutableStateOf("") }
    // The room is chosen once, so a link that was copied keeps working.
    val room = remember { newMeetingRoom("meeting") }
    var camera by remember { mutableStateOf(true) }
    var mic by remember { mutableStateOf(true) }
    var later by remember { mutableStateOf(start.later) }
    var atMillis by remember { mutableStateOf(nextFullHour()) }
    var colleagues by remember { mutableStateOf<List<PbxColleague>?>(null) }
    var colleaguesFailed by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(listOf<String>()) }
    var guests by remember { mutableStateOf(listOf<String>()) }
    var email by remember { mutableStateOf("") }
    var emailBad by remember { mutableStateOf(false) }
    var meetings by remember { mutableStateOf<List<PbxScheduledMeeting>?>(null) }
    var meetingsFailed by remember { mutableStateOf(false) }
    var joinText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        val reply = withContext(Dispatchers.IO) { PbxClient.call(context, "colleagues") }
        if (reply is PbxReply.Ok) colleagues = parsePbxColleagues(reply.data) else colleaguesFailed = true
    }
    LaunchedEffect(reload) {
        meetingsFailed = false
        val reply = withContext(Dispatchers.IO) { PbxClient.call(context, "meetings") }
        if (reply is PbxReply.Ok) meetings = parsePbxMeetings(reply.data) else meetingsFailed = true
    }

    val timeFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val effectiveTitle = title.trim().ifEmpty { stringResource(R.string.meeting_default_title) }
    val startSeconds = if (later) atMillis / 1000 else 0L
    val laterOk = !later || atMillis > System.currentTimeMillis() - 60_000
    val invitedCount = picked.size + guests.size
    val canSchedule = !busy && laterOk
    val savedText = stringResource(R.string.meeting_saved)
    val savedCopiedText = stringResource(R.string.meeting_saved_copied)
    val nameOf = { extension: String -> colleagues?.firstOrNull { it.extension == extension }?.name?.ifEmpty { extension } ?: extension }

    /** Saves the meeting on the PBX so invited colleagues see it; true when it worked. */
    suspend fun save(): Boolean {
        problem = null
        val reply = withContext(Dispatchers.IO) {
            PbxClient.call(
                context, "meeting_save",
                mapOf("title" to effectiveTitle, "room" to room, "start" to startSeconds.toString(), "invited" to picked.joinToString(","), "guests" to guests.joinToString(",")),
            )
        }
        if (reply !is PbxReply.Ok) problem = R.string.meeting_save_failed
        return reply is PbxReply.Ok
    }
    fun invitation() = meetingInvitationText(effectiveTitle, room, startSeconds, myName, if (startSeconds > 0) timeFormat.format(Date(atMillis)) else "")

    Column(modifier.fillMaxWidth()) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        item { Segment(listOf(stringResource(R.string.meeting_tab_new), stringResource(R.string.meeting_tab_upcoming)), tab, fill = true) { tab = it } }
        if (error != null || problem != null) {
            item { Text(stringResource(error ?: problem!!), color = AccentRed, fontSize = 13.sp) }
        }
        if (message != null && error == null && problem == null) {
            item { Text(stringResource(message!!), color = TextSecondary, fontSize = 13.sp) }
        }
        if (tab == 0) {
            item {
                SetupCard(stringResource(R.string.meeting_title_label)) {
                    OutlinedTextField(
                        value = title, onValueChange = { title = it.take(60) }, singleLine = true, shape = RoundedCornerShape(12.dp),
                        placeholder = { Text(stringResource(R.string.meeting_title_hint)) }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item {
                SetupCard(stringResource(R.string.meeting_when)) {
                    Segment(listOf(stringResource(R.string.meeting_now), stringResource(R.string.meeting_later)), if (later) 1 else 0) { later = it == 1 }
                    if (later) {
                        val cal = Calendar.getInstance().apply { timeInMillis = atMillis }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.meeting_date_time), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, modifier = Modifier.align(Alignment.CenterVertically))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PickerPill(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(atMillis))) {
                                    DatePickerDialog(context, { _, y, m, d ->
                                        atMillis = Calendar.getInstance().apply { timeInMillis = atMillis; set(y, m, d) }.timeInMillis
                                    }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                                }
                                PickerPill(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))) {
                                    TimePickerDialog(context, { _, h, min ->
                                        atMillis = Calendar.getInstance().apply { timeInMillis = atMillis; set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min) }.timeInMillis
                                    }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context)).show()
                                }
                            }
                        }
                        if (!laterOk) Text(stringResource(R.string.meeting_time_past), color = AccentRed, fontSize = 13.sp)
                    }
                }
            }
            item {
                SetupCard(stringResource(R.string.meeting_camera_mic)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        DeviceToggle(camera, stringResource(if (camera) R.string.meeting_camera_on else R.string.meeting_camera_off),
                            if (camera) Icons.Outlined.Videocam else Icons.Outlined.VideocamOff, Modifier.weight(1f)) { camera = !camera }
                        DeviceToggle(mic, stringResource(if (mic) R.string.meeting_mic_on else R.string.meeting_mic_off),
                            if (mic) Icons.Outlined.Mic else Icons.Filled.MicOff, Modifier.weight(1f)) { mic = !mic }
                    }
                }
            }
            item {
                SetupCard(stringResource(R.string.meeting_colleagues)) {
                val list = colleagues
                when {
                    colleaguesFailed -> Text(stringResource(R.string.meeting_colleagues_unavailable), color = TextSecondary, fontSize = 13.sp)
                    list == null -> Text(stringResource(R.string.meeting_loading), color = TextSecondary, fontSize = 13.sp)
                    list.isEmpty() -> Text(stringResource(R.string.meeting_colleagues_empty), color = TextSecondary, fontSize = 13.sp)
                    else -> {
                        if (list.size > 10) {
                            OutlinedTextField(
                                value = filter, onValueChange = { filter = it }, singleLine = true, shape = RoundedCornerShape(12.dp),
                                placeholder = { Text(stringResource(R.string.meeting_search_colleagues)) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        val needle = filter.trim().lowercase()
                        val shown = list.filter { needle.isEmpty() || "${it.name} ${it.extension}".lowercase().contains(needle) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            shown.forEach { c ->
                                val on = c.extension in picked
                                Row(
                                    Modifier.clip(RoundedCornerShape(28.dp)).background(CardWhite)
                                        .border(BorderStroke(2.dp, if (on) AccentGreen else BorderLight), RoundedCornerShape(28.dp))
                                        .clickable { picked = if (on) picked - c.extension else picked + c.extension }
                                        .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    SetupAvatar(c.extension, c.name, 32)
                                    Column {
                                        Text(c.name.ifEmpty { c.extension }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(c.extension, fontSize = 11.sp, color = TextSecondary)
                                    }
                                    if (on) Icon(Icons.Filled.Check, null, tint = AccentGreen, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                }
            }
            item {
                SetupCard(stringResource(R.string.meeting_email_title)) {
                    fun addEmail() {
                        val value = email.trim()
                        if (value.isEmpty()) return
                        if (!validMeetingEmail(value)) { emailBad = true; return }
                        emailBad = false
                        if (value !in guests && guests.size < 20) guests = guests + value
                        email = ""
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = email, onValueChange = { email = it; emailBad = false }, singleLine = true, shape = RoundedCornerShape(12.dp), isError = emailBad,
                            placeholder = { Text(stringResource(R.string.meeting_email_hint), maxLines = 1) },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = ::addEmail, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(52.dp)) {
                            Text(stringResource(R.string.meeting_add), color = TextPrimary)
                        }
                    }
                    if (emailBad) Text(stringResource(R.string.meeting_email_bad), color = AccentRed, fontSize = 13.sp)
                    if (invitedCount == 0) {
                        Text(stringResource(R.string.meeting_nobody_invited), color = InactiveGray, fontSize = 13.5.sp, fontStyle = FontStyle.Italic)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            (picked.map { nameOf(it) to { picked = picked - it } } + guests.map { it to { guests = guests - it } }).forEach { (label, remove) ->
                                Row(
                                    Modifier.clip(CircleShape).background(PrimaryLight).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Icon(Icons.Filled.Close, stringResource(R.string.meeting_remove), tint = AccentBlue, modifier = Modifier.size(20.dp).clip(CircleShape).clickable { remove() })
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item {
                SetupCard(stringResource(R.string.meeting_join_by_link)) {
                    val target = meetingRoomFromLink(joinText)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = joinText, onValueChange = { joinText = it }, singleLine = true, shape = RoundedCornerShape(12.dp),
                            placeholder = { Text("yeyofone://meeting/…", maxLines = 1) }, modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { target?.let { onJoin(it, camera, mic) } }, enabled = target != null && !joining,
                            shape = RoundedCornerShape(12.dp), modifier = Modifier.height(52.dp),
                        ) { Text(stringResource(R.string.meeting_join), fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
            item { SectionTitle(stringResource(R.string.meeting_upcoming_title)) }
            val list = meetings?.let { upcomingMeetings(it, System.currentTimeMillis() / 1000) }
            when {
                meetingsFailed -> item {
                    val shape = RoundedCornerShape(16.dp)
                    Row(
                        Modifier.fillMaxWidth().shadow(1.dp, shape).background(CardWhite, shape).border(1.dp, BorderLight, shape).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(36.dp).background(OrangeLight, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Info, null, tint = AccentOrange, modifier = Modifier.size(18.dp))
                        }
                        Text(stringResource(R.string.meeting_upcoming_failed), color = TextSecondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                        Button(
                            onClick = { reload++ },
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryLight, contentColor = AccentBlue),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) { Text(stringResource(R.string.meeting_try_again), fontWeight = FontWeight.Bold) }
                    }
                }
                list == null -> item { Text(stringResource(R.string.meeting_loading), color = TextSecondary, fontSize = 13.sp) }
                list.isEmpty() -> item { Text(stringResource(R.string.meeting_none_upcoming), color = TextSecondary, fontSize = 13.sp) }
                else -> items(list, key = { it.id }) { m ->
                    Column(
                        Modifier.fillMaxWidth().shadow(1.dp, RoundedCornerShape(16.dp)).background(CardWhite, RoundedCornerShape(16.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(m.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (m.start == 0L) stringResource(R.string.meeting_happening_now) else timeFormat.format(Date(m.start * 1000))) +
                                " · " + (if (m.mine) stringResource(R.string.meeting_you_host) else m.host.ifEmpty { m.hostExtension }) +
                                " · " + stringResource(R.string.meeting_people_invited, m.invited.size + m.guests.size + 1),
                            fontSize = 13.sp, color = TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onJoin(m.room, camera, mic) }, enabled = !joining, shape = CircleShape) { Text(stringResource(R.string.meeting_join)) }
                            OutlinedButton(onClick = { copyToClipboard(context, meetingLink(m.room)); message = R.string.meeting_link_copied }, shape = CircleShape) { Text(stringResource(R.string.meeting_copy_short)) }
                            OutlinedButton(
                                onClick = { share(context, meetingInvitationText(m.title, m.room, m.start, m.host, if (m.start > 0) timeFormat.format(Date(m.start * 1000)) else "")) },
                                shape = CircleShape,
                            ) { Icon(Icons.Filled.Share, stringResource(R.string.meeting_share_link), modifier = Modifier.size(18.dp)) }
                            if (m.mine) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val reply = withContext(Dispatchers.IO) { PbxClient.call(context, "meeting_delete", mapOf("id" to m.id)) }
                                            if (reply is PbxReply.Ok) meetings = meetings?.filter { it.id != m.id } else problem = R.string.meeting_delete_failed
                                        }
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRed),
                                ) { Text(stringResource(R.string.meeting_delete)) }
                            }
                        }
                    }
                }
            }
        }
        item { Box(Modifier.size(10.dp)) }
    }
    if (tab == 0) {
        // The actions stay at the bottom while the cards scroll.
        HorizontalDivider(color = BorderLight)
        Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { copyToClipboard(context, meetingLink(room)); message = R.string.meeting_link_copied },
                    modifier = Modifier.weight(1f).height(46.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = CardWhite, contentColor = TextPrimary),
                ) {
                    Icon(Icons.Filled.Link, null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                    Text(stringResource(R.string.meeting_copy_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedIconButton(
                    onClick = { share(context, invitation()) }, modifier = Modifier.size(46.dp),
                    border = BorderStroke(1.dp, RadioBorder), colors = IconButtonDefaults.outlinedIconButtonColors(containerColor = CardWhite),
                ) {
                    Icon(Icons.Filled.Share, stringResource(R.string.meeting_share_link), tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (later) {
                    Button(
                        enabled = canSchedule,
                        onClick = {
                            scope.launch {
                                busy = true; message = null
                                if (save()) {
                                    val keep = guests.isNotEmpty()
                                    if (keep) copyToClipboard(context, invitation())
                                    message = if (keep) R.string.meeting_saved_copied else R.string.meeting_saved
                                    reload++
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryLight, contentColor = AccentBlue),
                    ) { Text(stringResource(R.string.meeting_schedule_invite), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2) }
                }
                Button(
                    enabled = !busy && !joining && !later,
                    onClick = {
                        scope.launch {
                            busy = true
                            // Colleagues you picked see a meeting that is happening now.
                            if (invitedCount == 0 || save()) onJoin(room, camera, mic)
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text(stringResource(if (joining) R.string.meeting_joining else R.string.meeting_start), fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }
    }
    }
}
