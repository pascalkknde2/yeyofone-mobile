package com.yeyofone.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yeyofone.app.R
import com.yeyofone.app.diagnostics.CheckState
import com.yeyofone.app.diagnostics.SetupCheckKind
import com.yeyofone.app.diagnostics.readyForEchoCall
import com.yeyofone.app.diagnostics.setupChecks
import com.yeyofone.app.ui.theme.AccentBlue
import com.yeyofone.app.ui.theme.AccentGreen
import com.yeyofone.app.ui.theme.AccentOrange
import com.yeyofone.app.ui.theme.AccentRed
import com.yeyofone.app.ui.theme.OrangeLight
import com.yeyofone.app.ui.theme.PrimaryLight
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import kotlinx.coroutines.flow.StateFlow

/**
 * "Test your setup": the account is registered, the microphone is allowed, and then a call to an echo
 * number that plays your voice back, so one call shows whether audio works in both directions.
 */
@Composable
fun SetupTestScreen(
    account: SipAccount,
    observeRegistration: (SipAccountId) -> StateFlow<RegistrationState>,
    onCallEcho: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val registration by observeRegistration(account.id).collectAsState()
    val online = rememberNetworkType().label != R.string.network_offline
    val micAllowed = rememberMicrophoneAllowed()
    val checks = setupChecks(account.enabled, online, registration, micAllowed)
    val ready = checks.readyForEchoCall()
    var echoNumber by rememberSaveable { mutableStateOf("*9196") }

    SettingsPage(stringResource(R.string.setup_test_title), onBack) {
        item { PageNote(stringResource(R.string.setup_test_intro)) }
        item {
            MoreSection(stringResource(R.string.setup_checks_section)) {
                checks.forEachIndexed { index, check ->
                    if (index > 0) MoreDivider()
                    val (icon, tint, background) = when (check.state) {
                        CheckState.PASS -> Triple(Icons.Default.CheckCircle, AccentGreen, PrimaryLight)
                        CheckState.WAITING -> Triple(Icons.Default.HourglassTop, AccentOrange, OrangeLight)
                        CheckState.FAIL -> Triple(
                            if (check.kind == SetupCheckKind.MICROPHONE) Icons.Default.Mic else Icons.Default.Warning,
                            AccentRed, OrangeLight,
                        )
                    }
                    when (check.kind) {
                        SetupCheckKind.REGISTRATION -> MoreRow(
                            icon, tint, background,
                            when (check.state) {
                                CheckState.PASS -> stringResource(R.string.setup_registered)
                                CheckState.WAITING -> stringResource(R.string.diag_connecting)
                                CheckState.FAIL -> check.cause?.let { stringResource(it.title) }.orEmpty()
                            },
                            if (check.state == CheckState.FAIL) check.cause?.fix?.let { stringResource(it) }.orEmpty()
                            else stringResource(R.string.setup_registered_hint, account.server.domain),
                        )
                        SetupCheckKind.MICROPHONE -> MoreRow(
                            icon, tint, background,
                            stringResource(if (check.state == CheckState.PASS) R.string.diag_mic_allowed else R.string.diag_mic_denied),
                            stringResource(if (check.state == CheckState.PASS) R.string.diag_mic_allowed_hint else R.string.diag_mic_denied_fix),
                            onClick = if (check.state == CheckState.PASS) null else ({ openAppSettings(context) }),
                        )
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.setup_echo_hint))
                OutlinedTextField(
                    value = echoNumber,
                    onValueChange = { echoNumber = it.filter { c -> c.isDigit() || c in "*#+" }.take(32) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.setup_echo_number)) },
                    singleLine = true,
                )
                Button(
                    onClick = { onCallEcho(echoNumber.trim()) },
                    enabled = ready && echoNumber.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                ) { Text(stringResource(R.string.setup_echo_call)) }
                if (!ready) Text(stringResource(R.string.setup_fix_first), color = AccentBlue)
            }
        }
    }
}
