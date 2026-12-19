package com.yeyofone.core.voip.nexacore.android

import com.nexacore.NexaCoreException

/**
 * A log line for a failure reported by the SDK's network observer or audio session: the failure's class and, for an SDK status, the
 * status code. Never the message or the stack trace, which can carry text this adapter does not control (addresses, URIs, peer text).
 */
fun describeFailure(failure: Throwable): String = when (failure) {
    is NexaCoreException -> "NexaCoreException status=${failure.status}"
    else -> failure.javaClass.simpleName.ifEmpty { "Throwable" }
}
