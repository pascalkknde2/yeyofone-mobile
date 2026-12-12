package com.yeyofone.app.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.yeyofone.app.chat.ChatCoordinator
import com.yeyofone.app.chat.StoredText
import com.yeyofone.app.chat.TextStatus
import com.yeyofone.app.data.model.ChatContact
import com.yeyofone.app.data.model.ChatMessage
import com.yeyofone.app.data.model.MessageStatus
import com.yeyofone.app.data.model.toSipIdentity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ChatUiState(
    /** Null until a conversation is opened (e.g. from a call summary). */
    val contact: ChatContact? = null,
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isContactTyping: Boolean = false,
    /** Every stored conversation, keyed by [ChatContact.id] (the contact's number). */
    val conversations: Map<String, List<ChatMessage>> = emptyMap(),
    /** Unread incoming texts per contact number. */
    val unread: Map<String, Int> = emptyMap(),
)

class ChatViewModel(private val chat: ChatCoordinator) : ViewModel() {
    private val contact = MutableStateFlow<ChatContact?>(null)
    private val input = MutableStateFlow("")
    private val mutableUiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = mutableUiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(chat.messages, chat.unread, contact, input) { stored, unread, open, text ->
                val conversations = stored.groupBy { it.peer }.mapValues { (_, list) -> list.sortedBy { it.atMillis }.map { it.toChatMessage() } }
                ChatUiState(
                    contact = open,
                    messages = open?.let { conversations[it.id] }.orEmpty(),
                    inputText = text,
                    conversations = conversations,
                    unread = unread,
                )
            }.collect { mutableUiState.value = it }
        }
    }

    fun onInputChanged(text: String) {
        input.value = text.take(MAX_MESSAGE_LENGTH)
    }

    fun sendMessage() {
        val open = contact.value ?: return
        val text = input.value.trim()
        if (text.isEmpty()) return
        input.value = ""
        chat.send(open.id, text)
    }

    fun retry(id: String) = chat.retry(id)

    fun delete(id: String) = chat.delete(id)

    /** Opens the conversation with the caller of an ended call. */
    fun openConversation(remoteUri: String) {
        val identity = remoteUri.toSipIdentity()
        openConversation(identity.extension.ifEmpty { remoteUri }, identity.displayName)
    }

    /** Opens (or reopens, keeping its messages) the conversation with [number]. */
    fun openConversation(number: String, name: String) {
        val id = number.trim()
        if (contact.value?.id != id) input.value = ""
        contact.value = ChatContact(id, name.ifBlank { id }, statusText = "")
        chat.markRead(id)
    }

    /** Called while a conversation is on screen, so texts that arrive meanwhile don't stay unread. */
    fun markOpenConversationRead() {
        contact.value?.let { chat.markRead(it.id) }
    }

    class Factory(private val chat: ChatCoordinator) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(chat) as T
    }

    companion object {
        private const val MAX_MESSAGE_LENGTH = 2_000
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

        internal fun StoredText.toChatMessage() = ChatMessage(
            id = id,
            content = body,
            timestamp = TIME_FORMAT.format(Instant.ofEpochMilli(atMillis).atZone(ZoneId.systemDefault())),
            isOutgoing = outgoing,
            status = when (status) {
                TextStatus.SENDING -> MessageStatus.SENDING
                TextStatus.FAILED -> MessageStatus.FAILED
                TextStatus.DELIVERED -> MessageStatus.DELIVERED
                else -> MessageStatus.SENT
            },
        )
    }
}
