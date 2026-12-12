package com.yeyofone.app.diagnostics

/** How much of a call is protected from someone on the network. */
enum class Protection {
    /** Call setup over TLS and the audio over SRTP. */
    ENCRYPTED,
    /** TLS for call setup only; the audio travels in the clear. */
    SETUP_ONLY,
    /** SRTP, but its keys were sent over an unprotected connection, so anyone watching could decrypt it. */
    AUDIO_KEYS_EXPOSED,
    NONE,
}

/** [tls] is the account's transport; [srtp] is whether the call's audio is SRTP, null until known. */
fun protectionOf(tls: Boolean, srtp: Boolean?): Protection? = when {
    srtp == null -> null
    tls && srtp -> Protection.ENCRYPTED
    tls -> Protection.SETUP_ONLY
    srtp -> Protection.AUDIO_KEYS_EXPOSED
    else -> Protection.NONE
}
