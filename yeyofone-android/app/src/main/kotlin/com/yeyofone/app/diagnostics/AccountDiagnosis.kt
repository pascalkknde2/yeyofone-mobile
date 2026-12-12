package com.yeyofone.app.diagnostics

import androidx.annotation.StringRes
import com.yeyofone.app.R
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.VoipError

/** Why an account is, or isn't, registered, in terms a person can act on. */
/** [code] is a fixed English word for support summaries, whatever language the app is shown in. */
enum class Cause(@StringRes val title: Int, @StringRes val fix: Int?, val code: String) {
    WORKING(R.string.diag_working, null, "working"),
    TURNED_OFF(R.string.diag_turned_off, R.string.diag_turned_off_fix, "turned_off"),
    CONNECTING(R.string.diag_connecting, null, "connecting"),
    NO_INTERNET(R.string.diag_no_internet, R.string.diag_no_internet_fix, "no_internet"),
    WRONG_CREDENTIALS(R.string.diag_wrong_credentials, R.string.diag_wrong_credentials_fix, "wrong_credentials"),
    UNKNOWN_EXTENSION(R.string.diag_unknown_extension, R.string.diag_unknown_extension_fix, "unknown_extension"),
    SERVER_NOT_FOUND(R.string.diag_server_not_found, R.string.diag_server_not_found_fix, "server_not_found"),
    SERVER_NOT_ANSWERING(R.string.diag_server_not_answering, R.string.diag_server_not_answering_fix, "server_not_answering"),
    SECURE_CONNECTION_FAILED(R.string.diag_secure_failed, R.string.diag_secure_failed_fix, "secure_connection_failed"),
    SERVER_REFUSED(R.string.diag_server_refused, R.string.diag_server_refused_fix, "server_refused"),
    SETTINGS_INVALID(R.string.diag_settings_invalid, R.string.diag_settings_invalid_fix, "settings_invalid"),
    NOT_REGISTERED(R.string.diag_not_registered, R.string.diag_not_registered_fix, "not_registered"),
}

/** [code] is the SIP status when the server refused, for display only. */
data class Diagnosis(val cause: Cause, val code: Int? = null)

fun diagnose(enabled: Boolean, online: Boolean, state: RegistrationState): Diagnosis = when {
    !enabled -> Diagnosis(Cause.TURNED_OFF)
    state is RegistrationState.Registered || state is RegistrationState.Refreshing -> Diagnosis(Cause.WORKING)
    // Offline explains everything else, so it is reported before a failure the missing network caused.
    !online -> Diagnosis(Cause.NO_INTERNET)
    state is RegistrationState.Registering -> Diagnosis(Cause.CONNECTING)
    state is RegistrationState.Failed -> when (val error = state.error) {
        is VoipError.Authentication -> Diagnosis(Cause.WRONG_CREDENTIALS)
        is VoipError.SipResponse -> when (error.code) {
            401, 403, 407 -> Diagnosis(Cause.WRONG_CREDENTIALS, error.code)
            404 -> Diagnosis(Cause.UNKNOWN_EXTENSION, error.code)
            408, 480, 503 -> Diagnosis(Cause.SERVER_NOT_ANSWERING, error.code)
            else -> Diagnosis(Cause.SERVER_REFUSED, error.code)
        }
        is VoipError.Dns -> Diagnosis(Cause.SERVER_NOT_FOUND)
        is VoipError.Tls -> Diagnosis(Cause.SECURE_CONNECTION_FAILED)
        is VoipError.Network, is VoipError.Transport -> Diagnosis(Cause.SERVER_NOT_ANSWERING)
        is VoipError.InvalidConfiguration -> Diagnosis(Cause.SETTINGS_INVALID)
        else -> Diagnosis(Cause.NOT_REGISTERED)
    }
    else -> Diagnosis(Cause.NOT_REGISTERED)
}
