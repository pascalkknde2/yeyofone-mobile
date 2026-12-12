package com.yeyofone.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.IBinder
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import com.yeyofone.core.model.CallDirection
import com.yeyofone.core.model.CallEndReason
import com.yeyofone.core.model.CallId
import com.yeyofone.core.model.CallSession
import com.yeyofone.core.model.CallState
import com.yeyofone.app.data.model.toSipIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

class IncomingCallService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var ringtone: Ringtone? = null
    private var fallbackToneJob: Job? = null
    // The call the alerts below belong to, so they start once per ringing call.
    private var ringingCallId: CallId? = null
    private var vibrator: Vibrator? = null
    private var flipListener: SensorEventListener? = null
    @Volatile private var announcer: TextToSpeech? = null
    private val notifiedMissedCalls = mutableSetOf<CallId>()
    // Calls that have survived RING_SETTLE_DELAY_MS as a genuine ring - see updateCallNotification.
    private val confirmedRingingCalls = mutableSetOf<CallId>()

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(SERVICE_NOTIFICATION_ID, serviceNotification())

        val app = application as YeyoFoneApplication
        serviceScope.launch {
            // Re-evaluate on every foreground/background transition too, not just call-state
            // changes - otherwise backgrounding mid-call (with no further session update) leaves
            // the in-call notification suppressed with no way to hang up from outside the app.
            app.callManager.sessions.combine(AppVisibility.isForegroundFlow) { sessions, _ -> sessions }
                .collectLatest(::updateCallNotification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        stopRinging()
        notifications.cancel(CALL_NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun createChannels() {
        // The previous incoming-call channel vibrated on every notification; a channel's vibration
        // can't be changed once created, so it is replaced.
        notifications.deleteNotificationChannel(OLD_CALL_CHANNEL_ID)
        notifications.createNotificationChannels(
            listOf(
                NotificationChannel(
                    SERVICE_CHANNEL_ID,
                    getString(R.string.background_service_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
                NotificationChannel(
                    CALL_CHANNEL_ID,
                    getString(R.string.incoming_call_channel),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    // The service plays the ringtone and vibration itself, following the receiving
                    // account's Vibrate setting and Flip to Mute.
                    setSound(null, null)
                    enableVibration(false)
                },
                NotificationChannel(
                    MISSED_CHANNEL_ID,
                    getString(R.string.missed_calls_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            ),
        )
    }

    private fun serviceNotification(): Notification = Notification.Builder(this, SERVICE_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_phone)
        .setContentTitle(getString(R.string.ready_for_calls))
        .setContentText(getString(R.string.sip_service_running))
        .setContentIntent(openAppIntent())
        .setOngoing(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .build()

    private suspend fun updateCallNotification(sessions: List<CallSession>) {
        sessions.filter { it.isMissedCall() && notifiedMissedCalls.add(it.id) }.forEach(::notifyMissedCall)
        val active = sessions.lastOrNull { !it.state.isTerminal() }
        if (active == null) {
            stopRinging()
            notifications.cancel(CALL_NOTIFICATION_ID)
            return
        }

        val incoming = active.direction == CallDirection.INCOMING &&
            (active.state == CallState.Incoming || active.state == CallState.Ringing)
        if (incoming && active.id !in confirmedRingingCalls) {
            // CallCoordinator can auto-reject (Allow Incoming, Do Not Disturb, call-capacity) or
            // auto-answer a call within ~30ms of it arriving. Committing to a full-screen intent
            // immediately would fire for calls that are about to vanish again - and a full-screen
            // intent is an implicit new-task launch, which (MainActivity has no special launch
            // mode) spawns a *second* Activity instance with its own fresh ViewModel, discarding
            // any call already in progress. Give the coordinator's own decision a moment to land;
            // collectLatest cancels and restarts this whole call on the next sessions emission, so
            // a call that changes state during the wait never reaches the code below at all.
            delay(RING_SETTLE_DELAY_MS)
            confirmedRingingCalls += active.id
        }
        if (incoming) startRinging(active) else stopRinging()
        if (AppVisibility.isForeground) {
            notifications.cancel(CALL_NOTIFICATION_ID)
            return
        }
        val builder = Notification.Builder(this, CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(
                getString(if (incoming) R.string.incoming_call_title else R.string.call_in_progress),
            )
            .setContentText(active.remoteUri.notificationIdentity())
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(!incoming)

        if (incoming) {
            builder
                .setFullScreenIntent(openAppIntent(), true)
                .addAction(
                    Notification.Action.Builder(
                        null,
                        getString(R.string.decline),
                        actionIntent(ACTION_DECLINE, active.id),
                    ).build(),
                )
                .addAction(
                    Notification.Action.Builder(
                        null,
                        getString(R.string.accept),
                        acceptIntent(active.id),
                    ).build(),
                )
        } else {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.hang_up),
                    actionIntent(ACTION_HANG_UP, active.id),
                ).build(),
            )
        }

        notifications.notify(CALL_NOTIFICATION_ID, builder.build())
    }

    private fun notifyMissedCall(session: CallSession) {
        val id = MISSED_NOTIFICATION_BASE + (session.id.value.hashCode() and Int.MAX_VALUE) % 100_000
        notifications.notify(
            id,
            Notification.Builder(this, MISSED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_phone)
                .setContentTitle(getString(R.string.missed_call_notification))
                .setContentText(session.remoteUri.notificationIdentity())
                .setContentIntent(openAppIntent())
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setAutoCancel(true)
                .build(),
        )
    }

    /**
     * Rings for [session] with the receiving account's alerts: ringtone, Vibrate, Call Announce
     * and Flip to Mute. Called on every session update while the call rings; starts once per call.
     */
    private suspend fun startRinging(session: CallSession) {
        if (ringingCallId == session.id) return
        val app = application as YeyoFoneApplication
        val preferences = app.accountPreferences.observe(session.accountId).first()
        val alerts = RingAlerts.from(preferences, ringerMode())
        Log.i(TAG, "Ringing with $alerts")
        // The flip sensor and the announcer call back on the main thread; this runs on Default.
        synchronized(this) {
            stopRinging()
            ringingCallId = session.id
            playRingtone()
            if (alerts.vibrate) startVibrating()
            if (alerts.flipToMute) watchForFlip()
            if (alerts.announce) announce(session.remoteUri.toSipIdentity().displayName)
        }
    }

    private fun ringerMode(): RingAlerts.RingerMode = when (getSystemService(AudioManager::class.java)?.ringerMode) {
        AudioManager.RINGER_MODE_SILENT -> RingAlerts.RingerMode.SILENT
        AudioManager.RINGER_MODE_VIBRATE -> RingAlerts.RingerMode.VIBRATE
        else -> RingAlerts.RingerMode.NORMAL
    }

    private fun startVibrating() {
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        }
        if (device?.hasVibrator() != true) return
        vibrator = device
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
        @Suppress("DEPRECATION")
        device.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0), attributes)
    }

    private fun watchForFlip() {
        val sensors = getSystemService(SensorManager::class.java) ?: return
        val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val detector = FlipDetector()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (!detector.onAcceleration(event.values[2])) return
                Log.i(TAG, "Phone turned face down: ringing muted")
                // The call keeps ringing silently; it can still be answered or declined.
                silence()
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        flipListener = listener
        sensors.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL)
    }

    /** Speaks the caller's name once, with the ringtone turned down while it does. */
    private fun announce(caller: String) {
        val text = getString(R.string.call_announcement, caller)
        var engine: TextToSpeech? = null
        engine = TextToSpeech(this) { status ->
            val speaker = engine ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS || announcer !== speaker) return@TextToSpeech
            // The accent chosen in Settings › Language; the engine keeps its own voice if it lacks that one.
            runCatching { speaker.language = java.util.Locale.forLanguageTag(com.yeyofone.app.ui.settings.LanguagePreferences.voiceAccent(this)) }
            speaker.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            speaker.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = setRingtoneVolume(ANNOUNCE_DUCK_VOLUME)
                override fun onDone(utteranceId: String?) = setRingtoneVolume(1f)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = setRingtoneVolume(1f)
            })
            speaker.speak(text, TextToSpeech.QUEUE_FLUSH, null, ANNOUNCEMENT_ID)
        }
        announcer = engine
    }

    private fun setRingtoneVolume(volume: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { ringtone?.volume = volume }
    }

    private fun playRingtone() {
        if (ringtone?.isPlaying == true || fallbackToneJob?.isActive == true) return
        val selection = RingtonePreference.selection(this)
        if (selection is RingtonePreference.Selection.Silent) return
        val started = runCatching {
            // Ringtone looping was added in API 28. Older devices use the repeating
            // ToneGenerator below so they remain audible for the entire incoming call.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return@runCatching false
            val uri = when (selection) {
                is RingtonePreference.Selection.Custom -> selection.uri
                else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }
            ringtone = uri?.let { RingtoneManager.getRingtone(this, it) }?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
                play()
            }
            ringtone?.isPlaying == true
        }.onFailure { Log.w(TAG, "Unable to play the system ringtone", it) }.getOrDefault(false)
        if (started) {
            Log.i(TAG, "Incoming-call ringtone started")
            return
        }

        // Some emulators and devices have no configured default ringtone. Keep incoming calls
        // audible in that case instead of silently returning a null Ringtone.
        fallbackToneJob = serviceScope.launch {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_RING, 100) }
                .onFailure { Log.e(TAG, "Unable to create fallback incoming-call tone", it) }
                .getOrNull() ?: return@launch
            Log.i(TAG, "Incoming-call fallback tone started")
            try {
                while (true) {
                    tone.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1_500)
                    delay(2_000)
                }
            } finally {
                tone.stopTone()
                tone.release()
            }
        }
    }

    /** Stops every ringing alert but leaves the call ringing (Flip to Mute). */
    @Synchronized
    private fun silence() {
        runCatching { ringtone?.stop() }
        ringtone = null
        fallbackToneJob?.cancel()
        fallbackToneJob = null
        vibrator?.cancel()
        vibrator = null
        announcer?.let { runCatching { it.stop(); it.shutdown() } }
        announcer = null
        flipListener?.let { getSystemService(SensorManager::class.java)?.unregisterListener(it) }
        flipListener = null
    }

    @Synchronized
    private fun stopRinging() {
        silence()
        ringingCallId = null
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Opens the app straight to the call (no receiver trampoline); see NotificationAccept. */
    private fun acceptIntent(callId: CallId): PendingIntent = PendingIntent.getActivity(
        this,
        ACCEPT_REQUEST_CODE,
        NotificationAccept.intent(this, callId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun actionIntent(action: String, callId: CallId): PendingIntent = PendingIntent.getBroadcast(
        this,
        action.hashCode(),
        Intent(this, CallActionReceiver::class.java).apply {
            this.action = action
            data = Uri.parse("yeyofone://call/${callId.value}/$action")
            putExtra(EXTRA_CALL_ID, callId.value)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ACTION_DECLINE = "com.yeyofone.app.action.DECLINE"
        const val ACTION_HANG_UP = "com.yeyofone.app.action.HANG_UP"
        const val EXTRA_CALL_ID = "call_id"
        private const val ACCEPT_REQUEST_CODE = 1

        private const val TAG = "IncomingCallService"
        private const val SERVICE_CHANNEL_ID = "yeyofone_service"
        private const val CALL_CHANNEL_ID = "incoming_calls_v3"
        private const val OLD_CALL_CHANNEL_ID = "incoming_calls_v2"
        private val VIBRATION_PATTERN = longArrayOf(0, 1_000, 1_000)
        private const val ANNOUNCEMENT_ID = "caller"
        private const val ANNOUNCE_DUCK_VOLUME = 0.2f
        private const val MISSED_CHANNEL_ID = "missed_calls"
        private const val SERVICE_NOTIFICATION_ID = 1001
        private const val CALL_NOTIFICATION_ID = 1002
        private const val MISSED_NOTIFICATION_BASE = 2000
        // Longer than CallCoordinator's auto-reject/auto-answer enforcement (~30ms observed live
        // against sysinfos.co.uk/FreeSWITCH) but short enough a real ring never feels delayed.
        private const val RING_SETTLE_DELAY_MS = 200L

        fun start(context: Context) {
            // Android 12+ can refuse a foreground-service start from a non-exempt background
            // context (ForegroundServiceStartNotAllowedException). Callers such as
            // Application.onCreate() can run in exactly that context, so this must not crash them;
            // a call that arrives while the service isn't running will still show as a missed call.
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, IncomingCallService::class.java))
            }.onFailure { Log.w(TAG, "Could not start IncomingCallService", it) }
        }
    }
}

private fun String.notificationIdentity(): String {
    val identity = toSipIdentity()
    return if (identity.displayName == identity.extension) identity.extension
    else "${identity.displayName} · Ext. ${identity.extension}"
}

/** Process-level visibility shared by the activity and the notification service. */
internal object AppVisibility {
    private val mutableIsForeground = MutableStateFlow(false)
    val isForegroundFlow: StateFlow<Boolean> = mutableIsForeground.asStateFlow()
    var isForeground: Boolean
        get() = mutableIsForeground.value
        set(value) {
            mutableIsForeground.value = value
        }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getStringExtra(IncomingCallService.EXTRA_CALL_ID)?.let(::CallId) ?: return
        val pendingResult = goAsync()
        val manager = (context.applicationContext as YeyoFoneApplication).callManager
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                // Accept is not handled here: starting an activity from a notification's
                // broadcast receiver is blocked on Android 12+. It opens MainActivity instead.
                when (intent.action) {
                    IncomingCallService.ACTION_DECLINE -> manager.reject(callId)
                    IncomingCallService.ACTION_HANG_UP -> manager.end(callId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/** Starts the incoming-call service after a reboot and after the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Both broadcasts are exempt from Android 12's background foreground-service start limits.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            IncomingCallService.start(context)
        }
    }
}

private fun CallState.isTerminal(): Boolean = this is CallState.Disconnected || this is CallState.Failed

private fun CallSession.isMissedCall(): Boolean =
    direction == CallDirection.INCOMING && connectedAt == null && state.isTerminal() &&
        // Answered on another device of this account: not missed.
        state != CallState.Disconnected(CallEndReason.ELSEWHERE)
