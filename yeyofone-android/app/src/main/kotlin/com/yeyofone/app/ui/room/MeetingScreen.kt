package com.yeyofone.app.ui.room

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import io.livekit.android.room.track.DataPublishReliability
import com.yeyofone.app.MEETING_CHAT_MAX
import com.yeyofone.app.MEETING_NOTES_MAX
import com.yeyofone.app.meetingChatReceived
import com.yeyofone.app.meetingClipNotes
import com.yeyofone.app.meetingNotesKey
import com.yeyofone.app.meetingHandReceived
import com.yeyofone.app.meetingNameReceived
import com.yeyofone.app.meetingNameText
import com.yeyofone.app.meetingShownName
import com.yeyofone.app.meetingChatText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.yeyofone.app.PbxClient
import com.yeyofone.app.PbxError
import com.yeyofone.app.PbxReply
import com.yeyofone.app.R
import com.yeyofone.app.meetingBaseName
import com.yeyofone.app.meetingClock
import com.yeyofone.app.meetingInitials
import com.yeyofone.app.parsePbxMeetingPass
import com.yeyofone.app.ui.theme.AccentGreen
import com.yeyofone.app.ui.theme.AccentRed
import com.yeyofone.app.ui.theme.BackgroundGray
import com.yeyofone.app.ui.theme.CardWhite
import com.yeyofone.app.ui.theme.InactiveGray
import com.yeyofone.app.ui.theme.TextPrimary
import com.yeyofone.app.ui.theme.TextSecondary
import com.yeyofone.app.validRoomName
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.projection.MediaProjectionManager
import livekit.org.webrtc.RendererCommon
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A random id that keeps this phone apart from the user's other devices in a room. */
private fun meetingDeviceId(context: Context): String {
    val prefs = context.getSharedPreferences("yeyofone_meeting", Context.MODE_PRIVATE)
    return prefs.getString("device", null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }
}

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private val AVATAR_COLORS = listOf(0xFF567A9D, 0xFF6B709D, 0xFF946E78, 0xFF5A847E, 0xFF8D8064, 0xFF697D9A)
private val StageDark = Color(0xFF1B1F27)
private val TileDark = Color(0xFF262A31)
// A soft red for hang-up, like the design, rather than the alarm red used for errors.
private val HangUp = Color(0xFFD9695F)

private val Participant.key: String get() = identity?.value ?: sid.value

/** Everything a tile needs, read once per redraw so the tiles always show the current state. */
private data class Person(
    val key: String,
    val name: String,
    val self: Boolean,
    val muted: Boolean,
    val speaking: Boolean,
    val hand: Boolean,
    /** True when this person announced a name, so the label can show it. */
    val named: Boolean,
    val video: VideoTrack?,
    /** What this person shares from their screen, if anything. */
    val screen: VideoTrack?,
)

private fun Participant.toPerson(self: Boolean, guest: String, hand: Boolean, announced: String?): Person {
    val camera = getTrackPublication(Track.Source.CAMERA)
    return Person(
        key = key,
        name = meetingShownName(announced, name.orEmpty()).ifEmpty { guest },
        self = self,
        muted = !isMicrophoneEnabled,
        speaking = isSpeaking,
        hand = hand,
        named = announced != null,
        video = if (camera?.muted == false) camera.track as? VideoTrack else null,
        screen = getTrackPublication(Track.Source.SCREEN_SHARE)?.takeIf { !it.muted }?.track as? VideoTrack,
    )
}

/** A video meeting room: the pass comes from the PBX add-on, the media goes through LiveKit. */
@Composable
fun MeetingScreen(myName: String = "", start: com.yeyofone.app.MeetingStart = com.yeyofone.app.MeetingStart(), onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    // Whether the camera and microphone start on, as chosen before joining.
    var startCamera by remember { mutableStateOf(true) }
    var startMic by remember { mutableStateOf(true) }
    var room by remember { mutableStateOf<Room?>(null) }
    var joined by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var changes by remember { mutableIntStateOf(0) }
    var pinned by remember { mutableStateOf<String?>(null) }
    var lastSpeaker by remember { mutableStateOf<String?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    val messages = remember { mutableStateListOf<ChatLine>() }
    var chatOpen by remember { mutableStateOf(false) }
    var unread by remember { mutableIntStateOf(0) }
    var chatFailed by remember { mutableStateOf(false) }
    // Private notes for this room: kept on this phone, never sent to anyone.
    var notes by remember { mutableStateOf("") }
    var notesOpen by remember { mutableStateOf(false) }
    // Who has a hand up, by identity. Hands travel over the data channel, like chat.
    var hands by remember { mutableStateOf(setOf<String>()) }
    // Names people announced over the data channel, by identity; the PBX name is the fallback.
    var names by remember { mutableStateOf(mapOf<String, String>()) }
    val myAnnounced = meetingNameText(myName)

    // Who is recording the meeting, by identity; desktops say so over the data channel.
    var recorders by remember { mutableStateOf(setOf<String>()) }

    BackHandler(onBack = onClose)
    // Leaving the screen, for any reason, releases the camera and microphone.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            room?.disconnect()
            room?.release()
        }
    }
    LaunchedEffect(room) {
        val current = room ?: return@LaunchedEffect
        current.events.collect { event ->
            changes++
            when (event) {
                is RoomEvent.Disconnected -> joined = false
                // The stage follows the last other person who spoke.
                is RoomEvent.ActiveSpeakersChanged ->
                    event.speakers.firstOrNull { it !== current.localParticipant }?.let { lastSpeaker = it.key }
                is RoomEvent.ParticipantDisconnected -> {
                    hands = hands - event.participant.key
                    names = names - event.participant.key
                    recorders = recorders - event.participant.key
                }
                // Someone who joins late learns about a hand that is already up.
                is RoomEvent.ParticipantConnected -> {
                    if (myAnnounced != null) launch { current.localParticipant.publishData(myAnnounced.toByteArray(), DataPublishReliability.RELIABLE, "name") }
                    if (current.localParticipant.key in hands) {
                        launch { current.localParticipant.publishData("1".toByteArray(), DataPublishReliability.RELIABLE, "hand") }
                    }
                }
                is RoomEvent.DataReceived -> if (event.topic == "name") {
                    val announced = meetingNameReceived(event.data)
                    val who = event.participant
                    if (announced != null && who != null) {
                        // A name from someone new gets ours back, in case our first one arrived before they knew us.
                        val firstTime = who.key !in names
                        names = names + (who.key to announced)
                        if (firstTime && myAnnounced != null) launch { current.localParticipant.publishData(myAnnounced.toByteArray(), DataPublishReliability.RELIABLE, "name") }
                    }
                } else if (event.topic == "hand") {
                    val up = meetingHandReceived(event.data)
                    val who = event.participant
                    if (up != null && who != null) hands = if (up) hands + who.key else hands - who.key
                } else if (event.topic == "rec") {
                    // The same "1" or "0" as a raised hand.
                    val on = meetingHandReceived(event.data)
                    val who = event.participant
                    if (on != null && who != null) recorders = if (on) recorders + who.key else recorders - who.key
                } else if (event.topic == "chat") {
                    meetingChatReceived(event.data)?.let { text ->
                        messages += ChatLine(event.participant?.let { meetingShownName(names[it.key], it.name.orEmpty()) }.orEmpty(), text, false)
                        if (messages.size > 200) messages.removeAt(0)
                        if (!chatOpen) unread++
                    }
                }
                else -> Unit
            }
        }
    }
    LaunchedEffect(joined) {
        if (!joined) return@LaunchedEffect
        seconds = 0
        while (true) {
            delay(1000)
            seconds++
        }
    }

    fun join() {
        if (joining) return
        joining = true
        error = null
        scope.launch {
            try {
                val reply = withContext(Dispatchers.IO) {
                    PbxClient.call(context, "meeting_token", mapOf("room" to name.trim(), "device" to meetingDeviceId(context)))
                }
                val pass = (reply as? PbxReply.Ok)?.let { parsePbxMeetingPass(it.data) }
                if (pass == null) {
                    error = when ((reply as? PbxReply.Err)?.error) {
                        PbxError.MeetingsOff -> R.string.meeting_not_set_up
                        PbxError.NotConfigured, PbxError.KeyRejected -> R.string.meeting_connect_pbx
                        else -> R.string.meeting_failed
                    }
                    return@launch
                }
                room?.release()
                val next = LiveKit.create(context.applicationContext)
                room = next
                recorders = emptySet()
                next.connect(pass.url, pass.token)
                joined = true
                if (myAnnounced != null) next.localParticipant.publishData(myAnnounced.toByteArray(), DataPublishReliability.RELIABLE, "name")
                notes = meetingClipNotes(context.getSharedPreferences("yeyofone_meeting", Context.MODE_PRIVATE).getString(meetingNotesKey(name), "").orEmpty())
                // Join even without a camera or microphone.
                if (startMic && context.has(Manifest.permission.RECORD_AUDIO)) next.localParticipant.setMicrophoneEnabled(true)
                if (startCamera && context.has(Manifest.permission.CAMERA)) next.localParticipant.setCameraEnabled(true)
                if (!context.has(Manifest.permission.RECORD_AUDIO) || !context.has(Manifest.permission.CAMERA)) error = R.string.meeting_allow
                changes++
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                room?.disconnect()
                joined = false
                error = R.string.meeting_failed
            } finally {
                joining = false
            }
        }
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { join() }

    // A tapped invitation link: enter that room at once, camera and microphone on, unless already in one.
    val linkRoom = start.join
    LaunchedEffect(linkRoom) {
        if (linkRoom != null && room == null && !joining) {
            name = linkRoom
            startCamera = true
            startMic = true
            permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }
    // Sharing the screen needs the system's own "start recording or casting" approval each time.
    val sharePermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val me = room?.localParticipant
        if (result.resultCode == Activity.RESULT_OK && data != null && me != null) {
            scope.launch {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(NotificationChannel("meeting_share", context.getString(R.string.meeting_share_title), NotificationManager.IMPORTANCE_LOW))
                val notice = Notification.Builder(context, "meeting_share")
                    .setContentTitle(context.getString(R.string.meeting_share_title))
                    .setSmallIcon(android.R.drawable.ic_menu_share)
                    .setOngoing(true)
                    .build()
                try {
                    me.setScreenShareEnabled(true, ScreenCaptureParams(data, 7101, notice, { changes++ }))
                } catch (_: Exception) {
                    error = R.string.meeting_share_failed
                }
                changes++
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = BackgroundGray, contentColor = TextPrimary) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val current = room
            // Reading the counter redraws everything below after each room event.
            val tick = changes
            if (joined && current != null && tick >= 0) {
                val guest = stringResource(R.string.meeting_guest)
                val me = current.localParticipant
                val people = listOf(me.toPerson(true, guest, me.key in hands, myAnnounced)) + current.remoteParticipants.values.map { it.toPerson(false, guest, it.key in hands, names[it.key]) }
                val others = people.filter { !it.self }
                // On the stage: the person you picked, else whoever spoke last, else the first other person.
                val onStage = people.firstOrNull { it.key == pinned }
                    ?: others.firstOrNull { it.screen != null }
                    ?: others.firstOrNull { it.key == lastSpeaker }
                    ?: others.firstOrNull()
                    ?: people.first()
                // Someone starting to share takes the stage, even from a person you had picked.
                val sharer = others.firstOrNull { it.screen != null }?.key
                LaunchedEffect(sharer) { if (sharer != null) pinned = null }
                val microphoneOn = me.isMicrophoneEnabled
                val cameraOn = me.isCameraEnabled

                TopBar(
                    title = name.trim(),
                    subtitle = context.resources.getQuantityString(R.plurals.meeting_people, people.size, people.size) + " · " + meetingClock(seconds),
                    onBack = onClose,
                )
                error?.let { Text(stringResource(it), color = AccentRed, fontSize = 13.sp) }
                if (recorders.isNotEmpty()) Text("● " + stringResource(R.string.meeting_recording), color = AccentRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (me.isScreenShareEnabled) Text(stringResource(R.string.meeting_share_you), color = AccentRed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Stage(current, onStage, Modifier.weight(1f))
                val below = people.filter { it.key != onStage.key }
                if (below.isNotEmpty()) {
                    // Three across, like the design; more people scroll sideways.
                    val tileWidth = (LocalConfiguration.current.screenWidthDp.dp - 24.dp - 20.dp) / 3
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(below, key = { it.key }) { person ->
                            Thumb(current, person, tileWidth) { pinned = if (pinned == person.key) null else person.key }
                        }
                    }
                }
                ControlBar(
                    microphoneOn = microphoneOn,
                    cameraOn = cameraOn,
                    onMicrophone = {
                        scope.launch { runCatching { me.setMicrophoneEnabled(!me.isMicrophoneEnabled) }; changes++ }
                    },
                    onCamera = {
                        scope.launch { runCatching { me.setCameraEnabled(!me.isCameraEnabled) }; changes++ }
                    },
                    onNotes = { notesOpen = true },
                    sharing = me.isScreenShareEnabled,
                    onShare = {
                        if (me.isScreenShareEnabled) {
                            scope.launch { runCatching { me.setScreenShareEnabled(false) }; changes++ }
                        } else {
                            val manager = context.getSystemService(MediaProjectionManager::class.java)
                            sharePermission.launch(manager.createScreenCaptureIntent())
                        }
                    },
                    handUp = me.key in hands,
                    onHand = {
                        val up = me.key !in hands
                        scope.launch {
                            val sent = me.publishData((if (up) "1" else "0").toByteArray(), DataPublishReliability.RELIABLE, "hand")
                            if (sent.isSuccess) hands = if (up) hands + me.key else hands - me.key else error = R.string.meeting_hand_failed
                        }
                    },
                    unread = unread,
                    onChat = { chatOpen = true; unread = 0 },
                    onSwitchCamera = {
                        val track = me.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack
                        if (track != null) {
                            val front = track.options.position != CameraPosition.BACK
                            scope.launch { runCatching { track.switchCamera(position = if (front) CameraPosition.BACK else CameraPosition.FRONT) } }
                        }
                    },
                    onLeave = onClose,
                )
                if (notesOpen) {
                    NotesSheet(
                        notes = notes,
                        onChange = { text ->
                            val clipped = meetingClipNotes(text)
                            notes = clipped
                            context.getSharedPreferences("yeyofone_meeting", Context.MODE_PRIVATE).edit().putString(meetingNotesKey(name), clipped).apply()
                        },
                        onClose = { notesOpen = false },
                    )
                }
                if (chatOpen) {
                    ChatSheet(
                        messages = messages,
                        failed = chatFailed,
                        onSend = { raw ->
                            val text = meetingChatText(raw)
                            if (text != null) {
                                scope.launch {
                                    val sent = me.publishData(text.toByteArray(), DataPublishReliability.RELIABLE, "chat")
                                    if (sent.isSuccess) {
                                        chatFailed = false
                                        messages += ChatLine("", text, true)
                                        if (messages.size > 200) messages.removeAt(0)
                                    } else {
                                        chatFailed = true
                                    }
                                }
                            }
                        },
                        onClose = { chatOpen = false },
                    )
                }
            } else {
                SetupHeader(onBack = onClose)
                MeetingSetupContent(
                    myName = myName,
                    start = start,
                    joining = joining,
                    error = error,
                    onJoin = { room, camera, mic ->
                        name = room
                        startCamera = camera
                        startMic = mic
                        permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The set-up screen's header: a round back button and the title, straight on the background. */
@Composable
private fun SetupHeader(onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.size(44.dp).background(CardWhite, CircleShape)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.meeting_leave), tint = TextPrimary)
        }
        Text(stringResource(R.string.meeting_title), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
    }
}

/** The rounded bar at the top: a back button, the room name and who is in it. */
@Composable
private fun TopBar(title: String, subtitle: String?, onBack: () -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = CardWhite, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(BackgroundGray).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.meeting_leave), tint = TextPrimary) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextPrimary)
                if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Avatar(person: Person, size: Int) {
    val color = Color(AVATAR_COLORS[(person.key.hashCode() and 0x7fffffff) % AVATAR_COLORS.size])
    Box(Modifier.size(size.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(meetingInitials(person.name), color = Color.White, fontSize = (size * 0.38f).sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The big picture: the person in focus. */
@Composable
private fun Stage(room: Room, person: Person, modifier: Modifier) {
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(StageDark), contentAlignment = Alignment.Center) {
        if (person.screen != null && !person.self) VideoView(room, person.screen, mirrored = false, fit = true)
        else if (person.video != null) VideoView(room, person.video, mirrored = person.self) else Avatar(person, 96)
        Row(
            Modifier.align(Alignment.TopStart).padding(12.dp).clip(CircleShape).background(Color(0x66000000)).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.padding(4.dp).size(26.dp).clip(CircleShape).background(Color(0xFFF1F1F1)), contentAlignment = Alignment.Center) {
                Text(meetingInitials(person.name).take(1), color = Color(0xFF0F172A), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                if (person.self) { if (person.named) "${person.name} (${stringResource(R.string.meeting_you)})" else stringResource(R.string.meeting_you) } else person.name,
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
        }
        if (person.muted) MutedBadge(Modifier.align(Alignment.TopEnd).padding(12.dp), 28)
        if (person.hand) HandBadge(Modifier.align(Alignment.BottomStart).padding(12.dp), 32)
    }
}

/** A raised hand: an amber circle, easy to spot on a tile. */
@Composable
private fun HandBadge(modifier: Modifier, size: Int) {
    Box(modifier.size(size.dp).clip(CircleShape).background(Color(0xFFFBBF24)), contentAlignment = Alignment.Center) {
        Text("✋", fontSize = (size * 0.55f).sp)
    }
}

@Composable
private fun MutedBadge(modifier: Modifier, size: Int) {
    Box(modifier.size(size.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.MicOff, null, tint = Color.White, modifier = Modifier.size((size * 0.6f).dp))
    }
}

/** A small tile under the stage; tap it to bring that person to the stage. */
@Composable
private fun Thumb(room: Room, person: Person, width: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.width(width).height(116.dp).clip(shape).background(TileDark)
            .then(if (person.speaking) Modifier.border(BorderStroke(2.dp, AccentGreen), shape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (person.video != null) VideoView(room, person.video, mirrored = person.self) else Avatar(person, 48)
        if (person.muted) MutedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp), 24)
        if (person.hand) HandBadge(Modifier.align(Alignment.TopStart).padding(6.dp), 24)
        Text(
            if (person.self) { if (person.named) "${person.name} (${stringResource(R.string.meeting_you)})" else stringResource(R.string.meeting_you) } else person.name,
            Modifier.align(Alignment.BottomCenter).padding(6.dp).clip(CircleShape).background(Color(0xCCFFFFFF)).padding(horizontal = 8.dp, vertical = 2.dp),
            color = Color(0xFF0F172A), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, tint: Color = TextPrimary, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(BackgroundGray).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (enabled) tint else InactiveGray.copy(alpha = .5f)) }
}

/** The bottom bar: microphone, camera, record (coming soon), more, and hang up. */
@Composable
private fun ControlBar(
    microphoneOn: Boolean,
    cameraOn: Boolean,
    onMicrophone: () -> Unit,
    onCamera: () -> Unit,
    onNotes: () -> Unit,
    sharing: Boolean,
    onShare: () -> Unit,
    handUp: Boolean,
    onHand: () -> Unit,
    unread: Int,
    onChat: () -> Unit,
    onSwitchCamera: () -> Unit,
    onLeave: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(32.dp), color = CardWhite, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RoundButton(
                if (microphoneOn) Icons.Outlined.Mic else Icons.Outlined.MicOff,
                stringResource(if (microphoneOn) R.string.meeting_mute else R.string.meeting_unmute),
                tint = if (microphoneOn) TextPrimary else AccentRed,
                onClick = onMicrophone,
            )
            RoundButton(
                if (cameraOn) Icons.Outlined.Videocam else Icons.Outlined.VideocamOff,
                stringResource(if (cameraOn) R.string.meeting_camera_off else R.string.meeting_camera_on),
                tint = if (cameraOn) TextPrimary else AccentRed,
                onClick = onCamera,
            )
            Box {
                RoundButton(Icons.Outlined.ChatBubbleOutline, stringResource(R.string.meeting_chat), onClick = onChat)
                if (unread > 0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(HangUp),
                        contentAlignment = Alignment.Center,
                    ) { Text(if (unread > 9) "9+" else unread.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }
            }
            Box {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Color(0xFF0F172A)).clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.MoreHoriz, stringResource(R.string.meeting_more), tint = Color.White) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.meeting_notes)) },
                        onClick = { menu = false; onNotes() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(if (sharing) R.string.meeting_share_stop else R.string.meeting_share_start)) },
                        onClick = { menu = false; onShare() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(if (handUp) R.string.meeting_hand_lower else R.string.meeting_hand_raise)) },
                        onClick = { menu = false; onHand() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.meeting_switch_camera)) },
                        onClick = { menu = false; onSwitchCamera() },
                    )
                }
            }
            Box(
                Modifier.weight(1f).height(52.dp).clip(CircleShape).background(HangUp).clickable(onClick = onLeave),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.CallEnd, stringResource(R.string.meeting_leave), tint = Color.White) }
        }
    }
}

@Composable
private fun VideoView(room: Room, track: VideoTrack, mirrored: Boolean, fit: Boolean = false) {
    var shown by remember { mutableStateOf<TextureViewRenderer?>(null) }
    AndroidView(
        factory = { context -> TextureViewRenderer(context).also { room.initVideoRenderer(it); shown = it } },
        update = {
            it.setMirror(mirrored)
            // A shared screen is shown whole, never cropped.
            if (fit) it.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        },
        onRelease = { it.release(); shown = null },
        modifier = Modifier.fillMaxSize(),
    )
    DisposableEffect(track, shown) {
        val renderer = shown
        renderer?.let(track::addRenderer)
        onDispose { renderer?.let(track::removeRenderer) }
    }
}

private data class ChatLine(val from: String, val text: String, val mine: Boolean)

/** The chat: what people wrote so far, and a box to write more. Messages last only as long as the meeting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatSheet(messages: List<ChatLine>, failed: Boolean, onSend: (String) -> Unit, onClose: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = CardWhite) {
        Column(Modifier.fillMaxWidth().height(520.dp).padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            Text(stringResource(R.string.meeting_chat), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            if (messages.isEmpty()) {
                Text(
                    stringResource(R.string.meeting_chat_empty),
                    Modifier.weight(1f).fillMaxWidth().padding(top = 32.dp),
                    color = TextSecondary, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            } else {
                LazyColumn(Modifier.weight(1f).padding(top = 10.dp), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(messages.size) { index ->
                        val line = messages[index]
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (line.mine) Alignment.End else Alignment.Start) {
                            Text(if (line.mine) stringResource(R.string.meeting_you) else line.from.ifEmpty { stringResource(R.string.meeting_guest) }, fontSize = 11.sp, color = TextSecondary)
                            Text(
                                line.text,
                                Modifier.clip(RoundedCornerShape(16.dp)).background(if (line.mine) Color(0xFF2563EB) else BackgroundGray).padding(horizontal = 12.dp, vertical = 8.dp),
                                color = if (line.mine) Color.White else TextPrimary, fontSize = 15.sp,
                            )
                        }
                    }
                }
            }
            if (failed) Text(stringResource(R.string.meeting_chat_failed), color = AccentRed, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(MEETING_CHAT_MAX) },
                    placeholder = { Text(stringResource(R.string.meeting_chat_hint)) },
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (meetingChatText(draft) != null) { onSend(draft); draft = "" } }),
                )
                Button(onClick = { onSend(draft); draft = "" }, enabled = meetingChatText(draft) != null) { Text(stringResource(R.string.meeting_send)) }
            }
        }
    }
}

/** A private notepad for this meeting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesSheet(notes: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = CardWhite) {
        Column(Modifier.fillMaxWidth().height(520.dp).padding(horizontal = 16.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.meeting_notes), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(stringResource(R.string.meeting_notes_private), fontSize = 13.sp, color = TextSecondary)
            OutlinedTextField(
                value = notes,
                onValueChange = { onChange(it.take(MEETING_NOTES_MAX)) },
                placeholder = { Text(stringResource(R.string.meeting_notes_hint)) },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
