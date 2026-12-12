package com.yeyofone.app.diagnostics

import com.yeyofone.core.model.RegistrationState

enum class CheckState { PASS, FAIL, WAITING }

enum class SetupCheckKind { REGISTRATION, MICROPHONE }

/** One line of the "Test your setup" screen; [cause] explains a failed registration. */
data class SetupCheck(val kind: SetupCheckKind, val state: CheckState, val cause: Cause? = null)

/**
 * What must be true before an echo call is worth placing: the account is registered and the
 * microphone is allowed. A registration that is still connecting is WAITING, not a failure.
 */
fun setupChecks(enabled: Boolean, online: Boolean, registration: RegistrationState, micAllowed: Boolean): List<SetupCheck> {
    val diagnosis = diagnose(enabled, online, registration)
    val registrationCheck = when (diagnosis.cause) {
        Cause.WORKING -> SetupCheck(SetupCheckKind.REGISTRATION, CheckState.PASS)
        Cause.CONNECTING -> SetupCheck(SetupCheckKind.REGISTRATION, CheckState.WAITING)
        else -> SetupCheck(SetupCheckKind.REGISTRATION, CheckState.FAIL, diagnosis.cause)
    }
    val micCheck = SetupCheck(SetupCheckKind.MICROPHONE, if (micAllowed) CheckState.PASS else CheckState.FAIL)
    return listOf(registrationCheck, micCheck)
}

fun List<SetupCheck>.readyForEchoCall(): Boolean = all { it.state == CheckState.PASS }
