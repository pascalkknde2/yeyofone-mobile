package com.yeyofone.app.chat

import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.SipTextGateway
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Sends and receives text over the PBX (SIP MESSAGE) and keeps the history on the device. A send is
 * SENDING until the PBX answers; a refusal, an error, or no answer within [answerTimeoutMillis]
 * leaves it FAILED, and the person can retry it.
 */
class ChatCoordinator(
    private val scope: CoroutineScope,
    private val store: ChatStore,
    private val gateway: SipTextGateway,
    /** The account texts are sent from, or null when none is available. */
    private val senderAccount: suspend () -> SipAccountId?,
    private val now: () -> Long = System::currentTimeMillis,
    private val answerTimeoutMillis: Long = 20_000,
    /** How long after the PBX accepts a text the other app has to confirm it before the text counts as not delivered. */
    private val receiptTimeoutMillis: Long = 30_000,
    /** Called for each text that arrives, so the app can notify when it is not on screen. */
    private val onIncomingText: (peer: String, body: String) -> Unit = { _, _ -> },
    /** Called when a conversation is read, so its notification can be removed. */
    private val onRead: (peer: String) -> Unit = {},
) {
    private val all = MutableStateFlow<List<StoredText>>(emptyList())
    private val timeouts = java.util.concurrent.ConcurrentHashMap<String, Job>()
    val messages: StateFlow<List<StoredText>> = all.asStateFlow()

    /** Number of unread incoming texts per person; cleared by [markRead]. */
    private val mutableUnread = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unread: StateFlow<Map<String, Int>> = mutableUnread.asStateFlow()

    fun start() {
        // A send that was still waiting when the app stopped can't be known to have arrived.
        all.value = store.load().map { if (it.status == TextStatus.SENDING) it.copy(status = TextStatus.FAILED) else it }
        scope.launch { gateway.incomingTexts.collect { onIncoming(it.accountId, it.fromUser, it.body) } }
        scope.launch { gateway.textDeliveries.collect { onDelivery(it.toUser, it.body, it.delivered) } }
        scope.launch { gateway.textReceipts.collect { onReceipt(it.fromUser, it.body) } }
    }

    fun send(peer: String, body: String) {
        val text = body.trim()
        if (text.isEmpty() || peer.isBlank()) return
        val message = StoredText(UUID.randomUUID().toString(), peer.trim(), text, now(), outgoing = true, TextStatus.SENDING)
        append(message)
        dispatch(message)
    }

    fun retry(id: String) {
        val message = all.value.firstOrNull { it.id == id && it.status == TextStatus.FAILED } ?: return
        setStatus(id, TextStatus.SENDING)
        dispatch(message)
    }

    fun delete(id: String) = update { list -> list.filterNot { it.id == id } }

    fun markRead(peer: String) {
        mutableUnread.update { it - peer }
        onRead(peer)
    }

    private fun dispatch(message: StoredText) {
        timeouts.remove(message.id)?.cancel()
        timeouts[message.id] = scope.launch {
            delay(answerTimeoutMillis)
            setStatus(message.id, TextStatus.FAILED, onlyIf = TextStatus.SENDING)
        }
        scope.launch {
            val account = senderAccount()
            if (account == null) {
                fail(message.id)
                return@launch
            }
            runCatching { gateway.sendText(account, message.peer, message.body) }.onFailure { fail(message.id) }
        }
    }

    private fun fail(id: String) {
        timeouts.remove(id)?.cancel()
        setStatus(id, TextStatus.FAILED)
    }

    private fun onDelivery(toUser: String, body: String, delivered: Boolean) {
        val pending = all.value.filter { it.outgoing && it.status == TextStatus.SENDING && it.peer == toUser && it.body == body }
            .minByOrNull { it.atMillis } ?: return
        timeouts.remove(pending.id)?.cancel()
        if (!delivered) return setStatus(pending.id, TextStatus.FAILED)
        setStatus(pending.id, TextStatus.SENT)
        // 202 only means the PBX took it; the other app's receipt proves it arrived.
        timeouts[pending.id] = scope.launch {
            delay(receiptTimeoutMillis)
            setStatus(pending.id, TextStatus.FAILED, onlyIf = TextStatus.SENT)
        }
    }

    private fun onReceipt(fromUser: String, body: String) {
        val confirmed = all.value.filter { it.outgoing && it.status == TextStatus.SENT && it.peer == fromUser && it.body == body }
            .minByOrNull { it.atMillis } ?: return
        timeouts.remove(confirmed.id)?.cancel()
        setStatus(confirmed.id, TextStatus.DELIVERED)
    }

    private fun onIncoming(account: SipAccountId, from: String, body: String) {
        scope.launch { runCatching { gateway.sendTextReceipt(account, from, body) } }
        append(StoredText(UUID.randomUUID().toString(), from, body, now(), outgoing = false, TextStatus.RECEIVED))
        mutableUnread.update { it + (from to ((it[from] ?: 0) + 1)) }
        onIncomingText(from, body)
    }

    private fun setStatus(id: String, status: TextStatus, onlyIf: TextStatus? = null) = update { list ->
        list.map { if (it.id == id && (onlyIf == null || it.status == onlyIf)) it.copy(status = status) else it }
    }

    private fun append(message: StoredText) = update { it + message }

    private fun update(change: (List<StoredText>) -> List<StoredText>) {
        val next = synchronized(this) {
            val updated = change(all.value)
            all.value = updated
            updated
        }
        store.save(next)
    }
}
