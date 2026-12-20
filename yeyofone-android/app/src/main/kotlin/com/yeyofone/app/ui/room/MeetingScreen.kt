package com.yeyofone.app.ui.room

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.yeyofone.app.PbxClient
import com.yeyofone.app.PbxError
import com.yeyofone.app.PbxReply
import com.yeyofone.app.R
import com.yeyofone.app.parsePbxMeetingPass
import com.yeyofone.app.validRoomName
import io.livekit.android.LiveKit
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.participant.Participant
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A random id that keeps this phone apart from the user's other devices in a room. */
private fun meetingDeviceId(context: Context): String {
    val prefs = context.getSharedPreferences("yeyofone_meeting", Context.MODE_PRIVATE)
    return prefs.getString("device", null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }
}

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** A video meeting room: the pass comes from the PBX add-on, the media goes through LiveKit. */
@Composable
fun MeetingScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var room by remember { mutableStateOf<Room?>(null) }
    var joined by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var changes by remember { mutableIntStateOf(0) }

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
        room?.events?.collect { event ->
            changes++
            if (event is io.livekit.android.events.RoomEvent.Disconnected) joined = false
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
                next.connect(pass.url, pass.token)
                joined = true
                // Join even without a camera or microphone.
                if (context.has(Manifest.permission.RECORD_AUDIO)) next.localParticipant.setMicrophoneEnabled(true)
                if (context.has(Manifest.permission.CAMERA)) next.localParticipant.setCameraEnabled(true)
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

    Surface(Modifier.fillMaxSize(), color = Color(0xFF15171C), contentColor = Color.White) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(if (joined) name.trim() else stringResource(R.string.meeting_title))
                TextButton(onClick = onClose) { Text(stringResource(R.string.meeting_leave)) }
            }
            error?.let { Text(stringResource(it), color = Color(0xFFFF9AA2)) }
            val current = room
            if (joined && current != null) {
                // Reading the counter redraws the tiles after each room event.
                changes.let {
                    val people: List<Participant> = listOf(current.localParticipant) + current.remoteParticipants.values
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(160.dp),
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(people, key = { person -> person.sid.value }) { person ->
                            Tile(current, person, self = person === current.localParticipant, changes = it)
                        }
                    }
                    Controls(current, changes = it) { changes++ }
                }
            } else {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text(stringResource(R.string.meeting_room_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.meeting_room_hint), color = Color(0xFFAAB0BD))
                Button(
                    onClick = { permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                    enabled = validRoomName(name) && !joining,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.meeting_join)) }
            }
        }
    }
}

@Composable
private fun Controls(room: Room, changes: Int, changed: () -> Unit) {
    val scope = rememberCoroutineScope()
    val me = room.localParticipant
    // Reading the counter redraws the labels after each room event.
    val microphone = changes >= 0 && me.isMicrophoneEnabled
    val camera = changes >= 0 && me.isCameraEnabled
    val onDark = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
    fun toggle(action: suspend () -> Unit) {
        scope.launch {
            runCatching { action() }
            changed()
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { toggle { me.setMicrophoneEnabled(!me.isMicrophoneEnabled) } }, colors = onDark) {
                Text(stringResource(if (microphone) R.string.meeting_mute else R.string.meeting_unmute))
            }
            OutlinedButton(onClick = { toggle { me.setCameraEnabled(!me.isCameraEnabled) } }, colors = onDark) {
                Text(stringResource(if (camera) R.string.meeting_camera_off else R.string.meeting_camera_on))
            }
        }
        TextButton(onClick = {
            val track = me.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack ?: return@TextButton
            val front = track.options.position != CameraPosition.BACK
            toggle { track.switchCamera(position = if (front) CameraPosition.BACK else CameraPosition.FRONT) }
        }) { Text(stringResource(R.string.meeting_switch_camera)) }
    }
}

@Composable
private fun Tile(room: Room, person: Participant, self: Boolean, changes: Int) {
    val publication = person.getTrackPublication(Track.Source.CAMERA)
    val video = if (changes >= 0 && publication?.muted == false) publication.track as? VideoTrack else null
    val name = person.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.meeting_guest)
    Box(
        Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF222630)),
        contentAlignment = Alignment.Center,
    ) {
        if (video != null) VideoView(room, video, mirrored = self) else Text(name.take(1).uppercase())
        Text(
            if (self) "$name (${stringResource(R.string.meeting_you)})" else name,
            Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color(0x8C000000)).padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun VideoView(room: Room, track: VideoTrack, mirrored: Boolean) {
    var shown by remember { mutableStateOf<TextureViewRenderer?>(null) }
    AndroidView(
        factory = { context -> TextureViewRenderer(context).also { room.initVideoRenderer(it); shown = it } },
        update = { it.setMirror(mirrored) },
        onRelease = { it.release(); shown = null },
        modifier = Modifier.fillMaxSize(),
    )
    DisposableEffect(track, shown) {
        val renderer = shown
        renderer?.let(track::addRenderer)
        onDispose { renderer?.let(track::removeRenderer) }
    }
}
