package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.IncomingText
import com.yeyofone.core.voip.SipTextGateway
import com.yeyofone.core.voip.TextDelivery
import com.yeyofone.core.voip.TextReceipt
import com.yeyofone.core.voip.VoipException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Plain-text chat between extensions. The NexaCore port sends only application/json MESSAGEs today, so this gateway reports nothing
 * and refuses to send; chat on a NexaCore build stays unavailable until the engine path for text/plain is wired and tested.
 */
object UnsupportedTextMessages : SipTextGateway {
    override val incomingTexts: Flow<IncomingText> = emptyFlow()
    override val textDeliveries: Flow<TextDelivery> = emptyFlow()
    override val textReceipts: Flow<TextReceipt> = emptyFlow()
    override suspend fun sendText(accountId: SipAccountId, toUser: String, body: String) {
        throw VoipException(VoipError.Native("Text messages are not supported by NexaCore"))
    }
    override suspend fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String) {
        throw VoipException(VoipError.Native("Text messages are not supported by NexaCore"))
    }
}
