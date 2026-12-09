package com.yeyofone.core.voip.nexacore

/** A scripted NexaCore engine. Single-threaded by construction (the adapter calls it from one thread). */
class FakeNexaCorePort(var capabilities0: NcCapabilities = NcCapabilities(tls = true, srtp = true, callTransfer = true, concurrentCalls = true, callHandoff = true, turn = true)) : NexaCorePort {
    override val capabilities: NcCapabilities get() = capabilities0

    class FakeCall(val ref: NcCallRef, val account: NcAccountRef, var state: NcCallState, var direction: NcDirection, var remote: String) {
        var outcome = NcCallOutcome.NONE
        var failure = NcCallFailure.NONE
        var held = false
        var muted = false
        var secure = true
        var sipStatus: Int? = null
        var sipReason: String? = null
        var transfer = NcTransfer(NcTransferState.NONE, null, null)
        var dtmf = ""
        var header = ""
        var dialog = NcDialog("call-id-1", "local1", "remote1")
    }

    class FakeAccount(val ref: NcAccountRef) {
        var state = NcRegistrationState.IDLE
        var failure = NcRegistrationFailure.NONE
        var info = NcRegistrationInfo(null, null)
        var configuration: NcAccountConfiguration? = null
    }

    // ---- script ----
    var grantedExpirySeconds = 300
    var autoRegister = true
    val accounts = linkedMapOf<NcAccountRef, FakeAccount>()
    val calls = linkedMapOf<NcCallRef, FakeCall>()
    val queue = ArrayDeque<NcEvent>()
    val commands = mutableListOf<String>()
    val messages = ArrayDeque<NcIncomingMessage>()
    val sentMessages = mutableListOf<String>()
    var configureCount = 0
    var registerCount = 0
    var snapshotCount = 0
    var started = false
    var closed = false
    var closeFailuresLeft = 0
    /** Status returned by the next command of this name; consumed once. */
    val failNext = mutableMapOf<String, Int>()
    var stallOperations = false
    /** Number of [awaitOperation] slices that report "pending" before a call-start completes. */
    var stallSlices = 0
    var pollFailure: RuntimeException? = null
    var skipRevisions = 0
    var nextCallDirection = NcDirection.OUTGOING

    private var revision = 0L
    private var slot = 0
    private var sequence = 0L
    private val results = HashMap<NcOperationRef, NcOperationResult>()
    private val released = mutableSetOf<NcOperationRef>()
    val releasedOperations: Set<NcOperationRef> get() = released
    val cancelledOperations = mutableListOf<NcOperationRef>()

    private fun push(kind: NcEventKind, account: NcAccountRef? = null, call: NcCallRef? = null) {
        revision += 1 + skipRevisions
        skipRevisions = 0
        queue += NcEvent(revision, kind, account, call)
    }

    private fun op(status: Int = NcStatus.OK, account: NcAccountRef? = null, call: NcCallRef? = null, name: String): NcOperationRef {
        commands += name
        val ref = NcOperationRef(1, ++sequence)
        results[ref] = NcOperationResult(!stallOperations, failNext.remove(name) ?: status, account, call)
        return ref
    }

    // ---- far end scripting ----
    fun call(ref: NcCallRef) = calls.getValue(ref)
    fun onlyCall(): FakeCall = calls.values.single()
    fun lastCall(): FakeCall = calls.values.last()
    fun incomingCall(from: String = "sip:1001@pbx.example.com", account: NcAccountRef = accounts.keys.first(), header: String = ""): FakeCall {
        val ref = NcCallRef(1, 1, ++slot)
        val call = FakeCall(ref, account, NcCallState.INCOMING, NcDirection.INCOMING, from).also { it.header = header }
        calls[ref] = call
        push(NcEventKind.CALL_CHANGED, call = ref)
        return call
    }
    fun setCallState(call: FakeCall, state: NcCallState, outcome: NcCallOutcome = NcCallOutcome.NONE, failure: NcCallFailure = NcCallFailure.NONE, sipStatus: Int? = call.sipStatus) {
        call.state = state; call.outcome = outcome; call.failure = failure; call.sipStatus = sipStatus
        push(if (state == NcCallState.ENDED) NcEventKind.CALL_ENDED else NcEventKind.CALL_CHANGED, call = call.ref)
    }
    fun setRegistration(account: FakeAccount, state: NcRegistrationState, failure: NcRegistrationFailure = NcRegistrationFailure.NONE, info: NcRegistrationInfo = account.info) {
        account.state = state; account.failure = failure; account.info = info
        push(NcEventKind.ACCOUNT_CHANGED, account = account.ref)
    }
    fun setTransfer(call: FakeCall, state: NcTransferState, sip: Int? = null, progress: Int? = null) {
        call.transfer = NcTransfer(state, sip, progress)
        push(NcEventKind.CALL_TRANSFER, call = call.ref)
    }
    fun incomingMessage(account: NcAccountRef, from: String, body: String, json: Boolean = true) {
        messages += NcIncomingMessage(json, from, body.toByteArray())
        push(NcEventKind.MESSAGE_RECEIVED, account = account)
    }
    /** A change the engine made without queueing an event (what an event overflow loses). */
    fun silentCallState(call: FakeCall, state: NcCallState, outcome: NcCallOutcome) { call.state = state; call.outcome = outcome }

    // ---- NexaCorePort ----
    override fun configureRecovery(enabled: Boolean) { commands += "recovery:$enabled" }
    override fun start() { started = true }
    override fun stop() { started = false }
    override fun close(timeoutMilliseconds: Int) {
        if (closeFailuresLeft > 0) { closeFailuresLeft--; throw NexaCoreStatusException(NcStatus.TIMEOUT) }
        closed = true
    }

    override fun addAccount(): NcOperationRef {
        val ref = NcAccountRef(1, 1, ++slot)
        accounts[ref] = FakeAccount(ref)
        return op(account = ref, name = "addAccount")
    }
    override fun configureAccount(account: NcAccountRef, configuration: NcAccountConfiguration): NcOperationRef {
        configureCount++
        accounts.getValue(account).configuration = configuration
        return op(name = "configureAccount")
    }
    override fun registerAccount(account: NcAccountRef): NcOperationRef {
        registerCount++
        val fake = accounts.getValue(account)
        fake.state = NcRegistrationState.REGISTERING
        push(NcEventKind.ACCOUNT_CHANGED, account = account)
        if (autoRegister) setRegistration(fake, NcRegistrationState.REGISTERED, info = NcRegistrationInfo(200, grantedExpirySeconds))
        return op(name = "registerAccount")
    }
    override fun unregisterAccount(account: NcAccountRef): NcOperationRef {
        val fake = accounts.getValue(account)
        val status = if (fake.state == NcRegistrationState.IDLE) NcStatus.INVALID_STATE else NcStatus.OK
        fake.state = NcRegistrationState.IDLE
        return op(status, name = "unregisterAccount")
    }
    override fun removeAccount(account: NcAccountRef): NcOperationRef {
        accounts.remove(account)
        return op(name = "removeAccount")
    }
    override fun accountSnapshot(account: NcAccountRef): NcAccountSnapshot {
        val fake = accounts[account] ?: throw NexaCoreStatusException(NcStatus.NOT_FOUND)
        return NcAccountSnapshot(account, fake.state, fake.failure)
    }
    override fun registrationInfo(account: NcAccountRef): NcRegistrationInfo =
        (accounts[account] ?: throw NexaCoreStatusException(NcStatus.NOT_FOUND)).info

    override fun awaitOperation(operation: NcOperationRef, kind: NcOperationKind, timeoutMilliseconds: Int): NcOperationResult {
        val result = results[operation] ?: return NcOperationResult(true, NcStatus.NOT_FOUND)
        if (stallSlices > 0 && kind == NcOperationKind.CALL) { stallSlices--; return NcOperationResult(false, NcStatus.OK) }
        return result
    }
    override fun releaseOperation(operation: NcOperationRef) { released += operation }
    override fun cancelOperation(operation: NcOperationRef) { cancelledOperations += operation }

    override fun startCall(account: NcAccountRef, target: String, replaces: String): NcOperationRef {
        val ref = NcCallRef(1, 1, ++slot)
        val call = FakeCall(ref, account, NcCallState.OUTGOING, nextCallDirection, target)
        calls[ref] = call
        push(NcEventKind.CALL_CHANGED, call = ref)
        commands += "replaces:${replaces.isNotEmpty()}"
        return op(call = ref, name = "startCall")
    }

    override fun callCommand(call: NcCallRef, command: NcCallCommand, payload: String): NcOperationRef {
        val fake = calls[call] ?: return op(NcStatus.NOT_FOUND, name = command.name)
        val ref = op(name = command.name)
        if (results.getValue(ref).status != NcStatus.OK) return ref
        when (command) {
            NcCallCommand.ANSWER -> setCallState(fake, NcCallState.CONNECTED)
            NcCallCommand.HANGUP -> setCallState(fake, NcCallState.TERMINATING)
            NcCallCommand.HOLD -> { fake.held = true; push(NcEventKind.CALL_CHANGED, call = call) }
            NcCallCommand.RESUME -> { fake.held = false; push(NcEventKind.CALL_CHANGED, call = call) }
            NcCallCommand.MUTE -> { fake.muted = true; push(NcEventKind.CALL_CHANGED, call = call) }
            NcCallCommand.UNMUTE -> { fake.muted = false; push(NcEventKind.CALL_CHANGED, call = call) }
            NcCallCommand.DTMF -> fake.dtmf += payload
            NcCallCommand.RELEASE -> calls.remove(call)
        }
        return ref
    }

    override fun transferBlind(call: NcCallRef, target: String): NcOperationRef {
        val ref = op(name = "transferBlind")
        if (results.getValue(ref).status == NcStatus.OK) setTransfer(calls.getValue(call), NcTransferState.PENDING)
        return ref
    }
    override fun transferAttended(call: NcCallRef, replacing: NcCallRef): NcOperationRef = op(name = "transferAttended")
    override fun expectHandoff(call: NcCallRef, windowMilliseconds: Int): NcOperationRef = op(name = "expectHandoff:$windowMilliseconds")

    private fun callOrThrow(call: NcCallRef) = calls[call] ?: throw NexaCoreStatusException(NcStatus.NOT_FOUND)
    override fun callSnapshot(call: NcCallRef): NcCallSnapshot = callOrThrow(call).let {
        NcCallSnapshot(it.state, it.outcome, it.account, it.remote, it.held, it.muted, it.secure)
    }
    override fun callHeader(call: NcCallRef, name: String): String = callOrThrow(call).header
    override fun callSipResult(call: NcCallRef): NcSipResult = callOrThrow(call).let { NcSipResult(it.direction, it.sipStatus, it.sipReason) }
    override fun callFailure(call: NcCallRef): NcCallFailure = callOrThrow(call).failure
    override fun callTransfer(call: NcCallRef): NcTransfer = callOrThrow(call).transfer
    override fun callDialog(call: NcCallRef): NcDialog {
        val fake = callOrThrow(call)
        if (fake.state != NcCallState.CONNECTED) throw NexaCoreStatusException(NcStatus.INVALID_STATE)
        return fake.dialog
    }
    override fun sendJsonMessage(account: NcAccountRef, target: String, body: ByteArray): NcOperationRef {
        sentMessages += String(body)
        return op(name = "sendMessage:$target")
    }
    override fun readMessage(account: NcAccountRef): NcIncomingMessage? = messages.removeFirstOrNull()

    val networkReports = mutableListOf<Triple<Long, Long, Boolean>>()
    var observeFailures = ArrayDeque<Int>()
    override fun observeNetwork(generation: Long, sequence: Long, online: Boolean) {
        observeFailures.removeFirstOrNull()?.let { throw NexaCoreStatusException(it) }
        networkReports += Triple(generation, sequence, online)
    }

    override fun pollEvent(): NcEvent? {
        pollFailure?.let { pollFailure = null; throw it }
        return queue.removeFirstOrNull()
    }
    override fun snapshot(): NcSnapshot {
        snapshotCount++
        return NcSnapshot(
            revision, false,
            accounts.values.map { NcAccountSnapshot(it.ref, it.state, it.failure) },
            calls.values.map { it.ref to NcCallSnapshot(it.state, it.outcome, it.account, it.remote, it.held, it.muted, it.secure) },
        )
    }
    override fun acknowledgeSnapshot(snapshot: NcSnapshot) { commands += "ack" }
}
