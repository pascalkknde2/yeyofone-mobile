package com.yeyofone.app.chat

import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.IncomingText
import com.yeyofone.core.voip.SipTextGateway
import com.yeyofone.core.voip.TextDelivery
import com.yeyofone.core.voip.TextReceipt
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ChatCoordinatorTest {
    private val account = SipAccountId("acc")

    private class FakeGateway : SipTextGateway {
        override val incomingTexts = MutableSharedFlow<IncomingText>(extraBufferCapacity = 8)
        override val textDeliveries = MutableSharedFlow<TextDelivery>(extraBufferCapacity = 8)
        override val textReceipts = MutableSharedFlow<TextReceipt>(extraBufferCapacity = 8)
        val sent = mutableListOf<Triple<SipAccountId, String, String>>()
        val receipts = mutableListOf<Pair<String, String>>()
        override suspend fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String) { receipts += toUser to body }
        var failWith: Throwable? = null
        override suspend fun sendText(accountId: SipAccountId, toUser: String, body: String) {
            failWith?.let { throw it }
            sent += Triple(accountId, toUser, body)
        }
    }

    private fun newStoreFile() = File.createTempFile("chat", ".json").also { it.delete() }

    private fun TestScope.coordinator(
        gateway: FakeGateway,
        file: File = newStoreFile(),
        sender: SipAccountId? = account,
        onIncomingText: (String, String) -> Unit = { _, _ -> },
        onRead: (String) -> Unit = {},
    ) = ChatCoordinator(
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)), ChatStore(file), gateway, { sender },
        now = { testScheduler.currentTime + 1_000 }, answerTimeoutMillis = 20_000,
        onIncomingText = onIncomingText, onRead = onRead,
    ).also { it.start() }

    @Test
    fun `a text is sending until the PBX accepts it`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", " hello ")
        assertEquals(listOf(Triple(account, "1005", "hello")), gateway.sent)
        assertEquals(TextStatus.SENDING, chat.messages.value.single().status)
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = true, code = 202))
        assertEquals(TextStatus.SENT, chat.messages.value.single().status)
    }

    @Test
    fun `a refusal fails the text and retry sends it again`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", "hello")
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = false, code = 480))
        val failed = chat.messages.value.single()
        assertEquals(TextStatus.FAILED, failed.status)
        chat.retry(failed.id)
        assertEquals(2, gateway.sent.size)
        assertEquals(TextStatus.SENDING, chat.messages.value.single().status)
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = true, code = 200))
        assertEquals(TextStatus.SENT, chat.messages.value.single().status)
    }

    @Test
    fun `no answer in time fails the text`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", "hello")
        advanceTimeBy(19_000)
        assertEquals(TextStatus.SENDING, chat.messages.value.single().status)
        advanceTimeBy(2_000)
        assertEquals(TextStatus.FAILED, chat.messages.value.single().status)
    }

    @Test
    fun `an engine error or missing account fails at once`() = runTest {
        val gateway = FakeGateway().apply { failWith = IllegalStateException("Native account does not exist") }
        val chat = coordinator(gateway)
        chat.send("1005", "one")
        assertEquals(TextStatus.FAILED, chat.messages.value.single().status)
        val noAccount = coordinator(FakeGateway(), sender = null)
        noAccount.send("1005", "two")
        assertEquals(TextStatus.FAILED, noAccount.messages.value.single().status)
    }

    @Test
    fun `incoming text is stored, counted unread and survives a restart`() = runTest {
        val file = newStoreFile()
        val gateway = FakeGateway()
        val chat = coordinator(gateway, file)
        gateway.incomingTexts.emit(IncomingText(account, "1001", "hi there"))
        assertEquals(mapOf("1001" to 1), chat.unread.value)
        chat.markRead("1001")
        assertTrue(chat.unread.value.isEmpty())
        chat.send("1001", "pending")
        // A new process: the text still waiting can't be known to have arrived.
        val reopened = coordinator(FakeGateway(), file)
        assertEquals(listOf("hi there", "pending"), reopened.messages.value.map { it.body })
        assertEquals(listOf(TextStatus.RECEIVED, TextStatus.FAILED), reopened.messages.value.map { it.status })
    }

    @Test
    fun `two identical texts are matched to answers in order`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", "ok")
        chat.send("1005", "ok")
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "ok", delivered = true, code = 200))
        assertEquals(listOf(TextStatus.SENT, TextStatus.SENDING), chat.messages.value.map { it.status })
    }

    @Test
    fun `the other app's receipt marks a text delivered`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", "hello")
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = true, code = 202))
        gateway.textReceipts.emit(TextReceipt(account, "1005", "hello"))
        assertEquals(TextStatus.DELIVERED, chat.messages.value.single().status)
        advanceTimeBy(60_000)
        assertEquals(TextStatus.DELIVERED, chat.messages.value.single().status)
    }

    @Test
    fun `accepted by the PBX but never confirmed counts as not delivered`() = runTest {
        val gateway = FakeGateway()
        val chat = coordinator(gateway)
        chat.send("1005", "hello")
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = true, code = 202))
        advanceTimeBy(29_000)
        assertEquals(TextStatus.SENT, chat.messages.value.single().status)
        advanceTimeBy(2_000)
        assertEquals(TextStatus.FAILED, chat.messages.value.single().status)
        // A retry that is then confirmed ends up delivered.
        chat.retry(chat.messages.value.single().id)
        gateway.textDeliveries.emit(TextDelivery(account, "1005", "hello", delivered = true, code = 202))
        gateway.textReceipts.emit(TextReceipt(account, "1005", "hello"))
        assertEquals(TextStatus.DELIVERED, chat.messages.value.single().status)
    }

    @Test
    fun `each incoming text is announced once and reading clears its notification`() = runTest {
        val gateway = FakeGateway()
        val heard = mutableListOf<Pair<String, String>>()
        val read = mutableListOf<String>()
        val chat = coordinator(gateway, onIncomingText = { peer, body -> heard += peer to body }, onRead = { read += it })
        gateway.incomingTexts.emit(IncomingText(account, "1005", "one"))
        gateway.incomingTexts.emit(IncomingText(account, "1005", "two"))
        assertEquals(listOf("1005" to "one", "1005" to "two"), heard)
        chat.markRead("1005")
        assertEquals(listOf("1005"), read)
    }

    @Test
    fun `an incoming text is confirmed to its sender`() = runTest {
        val gateway = FakeGateway()
        coordinator(gateway)
        gateway.incomingTexts.emit(IncomingText(account, "1001", "hi there"))
        assertEquals(listOf("1001" to "hi there"), gateway.receipts)
    }
}

class ChatNotificationIntentTest {
    @Test
    fun `only a plain extension from the open-chat action is accepted`() {
        assertEquals("1005", openChatPeer(ChatNotifications.ACTION_OPEN_CHAT, "1005"))
        assertEquals("a.b_c+d-1", openChatPeer(ChatNotifications.ACTION_OPEN_CHAT, "a.b_c+d-1"))
        assertEquals(null, openChatPeer(ChatNotifications.ACTION_OPEN_CHAT, "../etc"))
        assertEquals(null, openChatPeer(ChatNotifications.ACTION_OPEN_CHAT, "x".repeat(33)))
        assertEquals(null, openChatPeer(ChatNotifications.ACTION_OPEN_CHAT, null))
        assertEquals(null, openChatPeer("android.intent.action.VIEW", "1005"))
    }
}
