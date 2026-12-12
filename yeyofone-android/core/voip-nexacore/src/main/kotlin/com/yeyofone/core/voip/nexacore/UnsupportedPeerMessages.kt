package com.yeyofone.core.voip.nexacore

import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.model.VoipError
import com.yeyofone.core.voip.PeerMessage
import com.yeyofone.core.voip.SipPeerMessageGateway
import com.yeyofone.core.voip.VoipException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Conference rosters travel as SIP MESSAGEs with the content type application/vnd.yeyofone.conference+json. NexaCore's MESSAGE
 * API has a closed content-type list (text/plain, application/json, application/octet-stream), so it can neither send nor receive
 * them. Conference merge is outside the replacement scope (O10), so this gateway reports nothing and refuses to send.
 */
object UnsupportedPeerMessages : SipPeerMessageGateway {
    override val peerMessages: Flow<PeerMessage> = emptyFlow()
    override suspend fun sendPeerMessage(accountId: SipAccountId, toUser: String, body: String) {
        throw VoipException(VoipError.Native("Peer messages are not supported by NexaCore"))
    }
}
