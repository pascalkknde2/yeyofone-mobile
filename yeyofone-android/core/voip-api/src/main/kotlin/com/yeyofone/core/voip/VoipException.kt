package com.yeyofone.core.voip

import com.yeyofone.core.model.VoipError

/**
 * A failure that already has its user-safe classification. Backends throw it so coordinators keep the
 * category (for example a configuration error is not retried like a network error) instead of guessing
 * from message text. [message] is [VoipError.safeMessage]: it never carries credentials, addresses or SIP text.
 */
class VoipException(val error: VoipError) : IllegalStateException(error.safeMessage)
