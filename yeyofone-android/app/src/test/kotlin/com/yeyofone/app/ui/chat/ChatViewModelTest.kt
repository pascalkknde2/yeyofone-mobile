package com.yeyofone.app.ui.chat

import com.yeyofone.app.chat.ChatCoordinator
import com.yeyofone.app.chat.ChatStore
import com.yeyofone.app.chat.TextStatus
import com.yeyofone.app.data.model.MessageStatus
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.IncomingText
import com.yeyofone.core.voip.SipTextGateway
import com.yeyofone.core.voip.TextDelivery
import com.yeyofone.core.voip.TextReceipt
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val account = SipAccountId("acc")
    private val gateway = object : SipTextGateway {
        override val incomingTexts = MutableSharedFlow<IncomingText>(extraBufferCapacity = 8)
        override val textDeliveries = MutableSharedFlow<TextDelivery>(extraBufferCapacity = 8)
        override val textReceipts = MutableSharedFlow<TextReceipt>(extraBufferCapacity = 8)
        override suspend fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String) = Unit
        val sent = mutableListOf<Pair<String, String>>()
        override suspend fun sendText(accountId: SipAccountId, toUser: String, body: String) { sent += toUser to body }
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(): ChatViewModel {
        val file = File.createTempFile("chat", ".json").also { it.delete() }
        val coordinator = ChatCoordinator(
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()), ChatStore(file), gateway, { account },
        ).also { it.start() }
        return ChatViewModel(coordinator)
    }

    @Test
    fun `send hands the trimmed text to the PBX and clears the input`() {
        val viewModel = viewModel()
        viewModel.openConversation("1005", "Moto")
        viewModel.onInputChanged("  Hello  ")
        viewModel.sendMessage()

        assertEquals(listOf("1005" to "Hello"), gateway.sent)
        val message = viewModel.uiState.value.messages.single()
        assertEquals("Hello", message.content)
        assertTrue(message.isOutgoing)
        assertEquals(MessageStatus.SENDING, message.status)
        assertEquals("", viewModel.uiState.value.inputText)
    }

    @Test
    fun `blank message or no open conversation sends nothing`() {
        val viewModel = viewModel()
        viewModel.onInputChanged("Hello")
        viewModel.sendMessage()
        viewModel.openConversation("1005", "Moto")
        viewModel.onInputChanged("   ")
        viewModel.sendMessage()
        assertTrue(gateway.sent.isEmpty())
    }

    @Test
    fun `each contact keeps its own conversation`() {
        val viewModel = viewModel()
        viewModel.openConversation("1001", "Pascal")
        viewModel.onInputChanged("Hi Pascal")
        viewModel.sendMessage()

        viewModel.openConversation("1005", "Moto")
        assertEquals("Moto", viewModel.uiState.value.contact?.name)
        assertTrue(viewModel.uiState.value.messages.isEmpty())

        viewModel.openConversation("1001", "Pascal")
        assertEquals(listOf("Hi Pascal"), viewModel.uiState.value.messages.map { it.content })
        assertEquals(setOf("1001"), viewModel.uiState.value.conversations.keys)
    }

    @Test
    fun `a refused text shows as failed`() {
        val viewModel = viewModel()
        viewModel.openConversation("1005", "Moto")
        viewModel.onInputChanged("Hello")
        viewModel.sendMessage()
        gateway.textDeliveries.tryEmit(TextDelivery(account, "1005", "Hello", delivered = false, code = 480))
        assertEquals(MessageStatus.FAILED, viewModel.uiState.value.messages.single().status)
    }

    @Test
    fun `an incoming text is unread until its conversation is opened`() {
        val viewModel = viewModel()
        gateway.incomingTexts.tryEmit(IncomingText(account, "1005", "ping"))
        assertEquals(mapOf("1005" to 1), viewModel.uiState.value.unread)
        viewModel.openConversation("1005", "Moto")
        assertTrue(viewModel.uiState.value.unread.isEmpty())
        assertEquals(listOf("ping"), viewModel.uiState.value.messages.map { it.content })
        assertTrue(TextStatus.RECEIVED.name.isNotEmpty())
    }

    @Test
    fun `call summary conversation is keyed by the caller's extension`() {
        val viewModel = viewModel()
        viewModel.openConversation("sip:1005@sysinfos.co.uk")
        assertEquals("1005", viewModel.uiState.value.contact?.id)
    }
}
