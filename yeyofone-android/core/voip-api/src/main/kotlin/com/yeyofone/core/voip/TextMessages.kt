package com.yeyofone.core.voip

import com.yeyofone.core.model.SipAccountId
import kotlinx.coroutines.flow.Flow

/** A plain-text chat message from another extension on the account's domain (a SIP MESSAGE, RFC 3428). */
data class IncomingText(val accountId: SipAccountId, val fromUser: String, val body: String)

/**
 * What the PBX did with a text sent earlier. [delivered] is true only for a 2xx answer; the PBX
 * answers 4xx/5xx (for example 480 or 404) when the extension is not registered or doesn't exist.
 */
data class TextDelivery(
    val accountId: SipAccountId,
    val toUser: String,
    val body: String,
    val delivered: Boolean,
    val code: Int,
)

/** The receiving app's confirmation that it got the text [body] sent earlier to [fromUser]. */
data class TextReceipt(val accountId: SipAccountId, val fromUser: String, val body: String)

/** Plain-text chat between extensions. Messages to an extension that is offline are not queued by the PBX. */
interface SipTextGateway {
    val incomingTexts: Flow<IncomingText>
    val textDeliveries: Flow<TextDelivery>
    /** Confirmations from other apps. The PBX answers 202 even when the recipient is offline, so only these prove arrival. */
    val textReceipts: Flow<TextReceipt>
    /** Hands [body] to the PBX for [toUser]; the outcome arrives later on [textDeliveries]. */
    suspend fun sendText(accountId: SipAccountId, toUser: String, body: String)
    /** Tells [toUser]'s app that the text [body] arrived. */
    suspend fun sendTextReceipt(accountId: SipAccountId, toUser: String, body: String)
}
