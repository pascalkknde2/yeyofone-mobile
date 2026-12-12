package com.yeyofone.app

import android.app.Application
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.yeyofone.core.account.RoomAccountPreferencesRepository
import com.yeyofone.core.account.RoomAccountRepository
import com.yeyofone.core.account.RoomCallHistoryRepository
import com.yeyofone.core.account.RoomContactRepository
import com.yeyofone.core.account.RoomForwardingStateRepository
import com.yeyofone.core.calling.CallCoordinator
import com.yeyofone.core.calling.HandoffCoordinator
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.registration.AndroidNetworkStatus
import com.yeyofone.core.registration.RegistrationCoordinator
import com.yeyofone.core.voip.pjsip.AudioCodecInfo
import com.yeyofone.core.voip.pjsip.PjsipEngineConfiguration
import com.yeyofone.core.voip.EngineState
import com.yeyofone.core.voip.pjsip.SipTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class YeyoFoneApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val accountRepository by lazy { RoomAccountRepository.create(this) }
    val callHistory by lazy { RoomCallHistoryRepository.create(this) }
    val accountPreferences by lazy { RoomAccountPreferencesRepository.create(this) }
    val forwardingState by lazy { RoomForwardingStateRepository.create(this) }
    internal val forwardingCoordinator by lazy { AndroidForwardingCoordinator(this, forwardingState) }
    val contacts by lazy { RoomContactRepository.create(this) }
    /**
     * Whether this process runs the engine with detailed logs: always in debug builds, and in
     * release builds when Settings › Advanced › Debug log was on at startup. Read once, because
     * PJSIP's log settings only apply when the engine starts.
     */
    val debugLogActive by lazy { BuildConfig.DEBUG || DebugLog.isEnabled(this) }
    /**
     * The process's one SIP stack. PJSIP unless the build asks for NexaCore and contains it (see [VoipStack.create]);
     * chosen once here and never changed while the process lives, so a call never moves between stacks.
     */
    internal val voip by lazy {
        VoipStack.create(
            buildDefault = BuildConfig.VOIP_BACKEND,
            remoteValue = null,
            pjsip = PjsipEngineConfiguration(
                transports = SIP_TRANSPORTS,
                // Same Contact on every launch, so restarts don't leave stale PBX bindings.
                localPorts = SipPortPreference.ports(this, SIP_TRANSPORTS),
                // Release: PJSIP errors only and no network identifiers in media logs (SEC-08),
                // unless the user turned on the debug log.
                logLevel = if (debugLogActive) 3 else 1,
                verboseDiagnostics = debugLogActive,
            ),
            nexaCorePort = NexaCoreBackend.portFactory(this),
        )
    }
    private val engine get() = voip.engine
    /** Messages between this app and apps on other extensions (conference rosters). */
    val peerMessages: com.yeyofone.core.voip.SipPeerMessageGateway get() = voip.peers
    /** Round trip, jitter and loss of a live call, for the call screen (null on a stack that does not measure it). */
    suspend fun callQuality(callId: String): com.yeyofone.core.voip.CallQuality? = voip.calls.callQuality(callId)
    /** Text chat with other extensions, kept on this device. Started with the application so texts arrive while a screen is closed. */
    val chat by lazy {
        com.yeyofone.app.chat.ChatCoordinator(
            applicationScope,
            com.yeyofone.app.chat.ChatStore(java.io.File(filesDir, "chat.json")),
            voip.texts,
            senderAccount = { accountRepository.observeAccounts().first().firstOrNull { it.enabled }?.id },
            onIncomingText = { peer, body ->
                // While a screen is showing, the unread count is enough; otherwise notify.
                if (startedActivities == 0) applicationScope.launch {
                    val name = contacts.observeAll().first().firstOrNull { it.number.trim() == peer }?.displayName ?: peer
                    com.yeyofone.app.chat.ChatNotifications.show(this@YeyoFoneApplication, peer, name, body)
                }
            },
            onRead = { peer -> com.yeyofone.app.chat.ChatNotifications.cancel(this, peer) },
        )
    }
    val registration by lazy {
        RegistrationCoordinator(
            accountRepository,
            RoomAccountRepository.secretProvider(this),
            voip.registration,
            AndroidNetworkStatus(this),
            applicationScope,
        )
    }
    /** The engine's enabled audio codecs in the order they are offered, for Settings › Advanced. */
    suspend fun audioCodecs(): List<AudioCodecInfo> = voip.audioCodecs()
    /** True when the chosen SIP stack has no native library for this device's ABI, so calling can't work here. */
    val engineUnsupported: Boolean get() = voip.nativeLibraryMissing
    val callManager by lazy {
        CallCoordinator(accountRepository, voip.calls, applicationScope, callHistory, accountPreferences, handoff = voip.handoff, audioRoutes = audioRouteManager)
    }
    /** Continue calls across this account's devices (see HandoffCoordinator). */
    val handoff by lazy {
        HandoffCoordinator(accountRepository, registration, callManager, voip.handoff, applicationScope, android.os.Build.MODEL)
    }
    val audioRouteManager by lazy { AndroidAudioRouteManager(this) }
    internal val pushRegistrar by lazy { PushRegistrar(this, applicationScope) }
    internal val relayPushHandler by lazy {
        RelayPushHandler(
            this, applicationScope, callManager,
            reregisterAccounts = { accountRepository.observeAccounts().first().filter { it.enabled }.forEach { registration.register(it.id) } },
        )
    }

    /** Activities that are visible now; zero means the app is in the background. */
    @Volatile private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        com.yeyofone.app.chat.ChatNotifications.ensureChannel(this)
        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) { startedActivities++ }
            override fun onActivityStopped(activity: android.app.Activity) { startedActivities-- }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        // Starting here (not just from MainActivity.onCreate()) ensures the SIP registration and
        // incoming-call notification path come up whenever the process is created for any reason
        // - including a push-triggered cold start - not only when the user opens the UI.
        IncomingCallService.start(this)
        pushRegistrar.resumePendingRevocations()
        relayPushHandler.start()
        handoff.start()
        chat.start()
        // onNewToken is only guaranteed when Firebase creates or rotates a token. Fetch the
        // existing token too, so accounts added after the initial FCM registration can enroll.
        runCatching { FirebaseMessaging.getInstance().token }
            .onSuccess { task ->
                task.addOnSuccessListener(::onFcmTokenAvailable)
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Unable to fetch the FCM token", error)
                    }
            }
            .onFailure { error -> Log.w(TAG, "Firebase Messaging is unavailable", error) }
        applicationScope.launch {
            engine.start()
            (engine.state.value as? EngineState.Failed)?.let { Log.e("YeyoFoneEngine", "Calling engine failed: ${it.error.safeMessage}") }
            var previous = emptyMap<SipAccountId, SipAccount>()
            accountRepository.observeAccounts().collectLatest { accounts ->
                val current = accounts.associateBy { it.id }
                previous.values.filter { it.id !in current }.forEach { removed ->
                    registration.unregister(removed.id)
                    // The relay registration must not outlive the account.
                    pushRegistrar.revoke(removed.id, removed.username)
                }
                accounts.forEach { account ->
                    val before = previous[account.id]
                    val changed = before != account
                    if (account.enabled && changed) registration.register(account.id)
                    if (!account.enabled && changed) registration.unregister(account.id)
                    when {
                        !changed -> Unit
                        // The credential was issued for the old extension; it cannot be reused.
                        before != null && before.username != account.username ->
                            pushRegistrar.revoke(account.id, before.username)
                        // Signed out/disabled: stop wakes for this account and revoke its device.
                        !account.enabled -> pushRegistrar.revoke(account.id, account.username)
                        // Covers a token that arrived before this account existed or was enabled;
                        // onNewToken fires only on rotation. Also re-validates on every start.
                        else -> pushRegistrar.register(account)
                    }
                }
                previous = current
            }
        }
    }

    internal fun onFcmTokenAvailable(token: String) {
        if (token.isBlank()) return
        PushRelayClient.saveToken(this, token)
        applicationScope.launch {
            pushRegistrar.onTokenRefreshed(accountRepository.observeAccounts().first())
        }
    }

    override fun onTerminate() {
        applicationScope.cancel()
        voip.close()
        super.onTerminate()
    }

    private companion object {
        const val TAG = "YeyoFonePush"
    }
}

private val SIP_TRANSPORTS = setOf(SipTransport.UDP, SipTransport.TCP, SipTransport.TLS)
