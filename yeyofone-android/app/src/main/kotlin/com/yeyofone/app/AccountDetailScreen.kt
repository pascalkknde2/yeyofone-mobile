@file:OptIn(ExperimentalMaterial3Api::class)

package com.yeyofone.app

import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yeyofone.app.ui.theme.AccentGreen
import com.yeyofone.app.ui.theme.AccentOrange
import com.yeyofone.app.ui.theme.AccentRed
import com.yeyofone.app.ui.theme.BorderLight
import com.yeyofone.app.ui.theme.InactiveGray
import com.yeyofone.app.ui.theme.PrimaryLight
import com.yeyofone.app.ui.theme.TextPrimary
import com.yeyofone.app.ui.theme.TextSecondary
import com.yeyofone.app.ui.theme.CardWhite
import com.yeyofone.app.ui.theme.GlassCard
import com.yeyofone.app.ui.theme.TextOnPrimary
import com.yeyofone.core.account.PushCredentialStore
import com.yeyofone.core.model.AccountPreferences
import com.yeyofone.core.model.PreferenceToggle
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.VoipError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Ink get() = TextPrimary
private val Gray get() = TextSecondary
private val GrayMid get() = InactiveGray
private val PageBackground get() = androidx.compose.ui.graphics.Color.Transparent
private val Success get() = AccentGreen
private val Warning get() = AccentOrange
private val Danger get() = AccentRed
private val SwitchTrackOff get() = BorderLight
private val Hairline get() = BorderLight

@Composable
fun AccountDetail(account: SipAccount, viewModel: YeyoFoneViewModel) {
    val registrationState by viewModel.observeRegistration(account.id).collectAsStateWithLifecycle()
    val allPreferences by viewModel.accountPreferences.collectAsStateWithLifecycle()
    val preferences = allPreferences[account.id.value] ?: AccountPreferences()
    var showSignOutDialog by remember { mutableStateOf(false) }
    val appContext = LocalContext.current.applicationContext
    val hasPushCredential by produceState(false, account.id, showSignOutDialog) {
        value = withContext(Dispatchers.IO) { PushCredentialStore.create(appContext).contains(account.id) }
    }

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = Ink,
            onPrimary = TextOnPrimary,
            background = PageBackground,
            surface = GlassCard,
            surfaceVariant = SwitchTrackOff,
            error = Danger,
        ),
    ) {
        if (showSignOutDialog) {
            com.yeyofone.app.ui.settings.SettingsPage(stringResource(R.string.sign_out), onBack = { showSignOutDialog = false }) {
                item {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GlassCard).padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(stringResource(R.string.sign_out_title, account.displayName), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                        Text(stringResource(R.string.sign_out_body), fontSize = 15.sp, color = TextSecondary)
                        if (hasPushCredential) Text(stringResource(R.string.push_signout_note), fontSize = 14.sp, color = TextSecondary)
                    }
                }
                item {
                    com.yeyofone.app.ui.settings.PageButton(stringResource(R.string.sign_out), color = Danger) {
                        showSignOutDialog = false
                        viewModel.setAccountEnabled(account.id, false)
                    }
                }
                item {
                    TextButton(onClick = { showSignOutDialog = false }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel), color = TextSecondary)
                    }
                }
            }
            return@MaterialTheme
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    colors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    title = {
                        Text(stringResource(R.string.account_details), style = MaterialTheme.typography.titleLarge)
                    },
                    navigationIcon = {
                        IconButton(onClick = viewModel::showAccounts) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = Ink,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.editAccount(account.id) }) {
                            Icon(
                                Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.cd_edit_account),
                                tint = Ink,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                Modifier.padding(padding).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item { ProfileHeader(account, registrationState) }
                item {
                    Section(R.string.section_connection) {
                        ConnectionRows(account)
                    }
                }
                item {
                    Section(R.string.section_preferences) {
                        SwitchRow(
                            R.string.pref_auto_answer,
                            preferences.autoAnswer,
                        ) { viewModel.setPreference(account.id, PreferenceToggle.AutoAnswer, it) }
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
                        SwitchRow(
                            R.string.pref_call_waiting,
                            preferences.callWaiting,
                        ) { viewModel.setPreference(account.id, PreferenceToggle.CallWaiting, it) }
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
                        SwitchRow(
                            R.string.pref_voicemail,
                            preferences.voicemail,
                        ) { viewModel.setPreference(account.id, PreferenceToggle.Voicemail, it) }
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
                        SwitchRow(
                            R.string.pref_do_not_disturb,
                            preferences.doNotDisturb,
                        ) { viewModel.setPreference(account.id, PreferenceToggle.DoNotDisturb, it) }
                    }
                }
                item {
                    Section(R.string.section_push_wake) { PushWakeRows(account) }
                }
                item {
                    ActionButtons(account, registrationState, viewModel) { showSignOutDialog = true }
                }
            }
        }

    }
}

@Composable
private fun ProfileHeader(account: SipAccount, registrationState: RegistrationState) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(96.dp).background(PrimaryLight, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(84.dp).background(Ink, CircleShape).border(3.dp, CardWhite, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(76.dp).border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
                ) {
                    Text(
                        account.displayName.initials(),
                        modifier = Modifier.align(Alignment.Center),
                        color = TextOnPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Text(
            account.displayName,
            modifier = Modifier.padding(top = 16.dp),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Ink,
            letterSpacing = (-0.3).sp,
        )
        Text(
            stringResource(R.string.extension_value, account.username),
            modifier = Modifier.padding(top = 4.dp),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = Gray,
            letterSpacing = 0.2.sp,
        )
        val (label, statusColor) = registrationStatus(account, registrationState)
        Box(Modifier.padding(top = 12.dp)) {
            StatusBadge(label, statusColor)
        }
    }
}

@Composable
private fun Section(titleRes: Int, content: @Composable () -> Unit) {
    Column {
        Text(
            stringResource(titleRes),
            Modifier.padding(start = 4.dp, bottom = 8.dp),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Gray,
            letterSpacing = 0.5.sp,
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = GlassCard,
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(vertical = 8.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun ConnectionRows(account: SipAccount) {
    InfoRow(R.string.label_sip_server, account.server.domain, mono = true)
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
    InfoRow(R.string.label_username, account.username, mono = true)
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
    InfoRow(R.string.label_password, stringResource(R.string.password_masked), mono = true)
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Hairline)
    InfoRow(R.string.label_transport, account.server.transport.name)
}

@Composable
private fun InfoRow(labelRes: Int, value: String, mono: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(labelRes), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink)
        Text(
            value,
            fontSize = if (mono) 14.sp else 15.sp,
            fontWeight = FontWeight.Normal,
            color = Gray,
            fontFamily = if (mono) FontFamily.Monospace else null,
        )
    }
}

@Composable
private fun SwitchRow(labelRes: Int, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val label = stringResource(labelRes)
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink)
        Switch(
            modifier = Modifier.semantics { contentDescription = label },
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Success,
                uncheckedTrackColor = SwitchTrackOff,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun ActionButtons(
    account: SipAccount,
    registrationState: RegistrationState,
    viewModel: YeyoFoneViewModel,
    onSignOut: () -> Unit,
) {
    val registrationBusy = registrationState is RegistrationState.Registering ||
        registrationState is RegistrationState.Refreshing
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = {
                if (account.enabled) viewModel.reregister(account.id)
                else viewModel.setAccountEnabled(account.id, true)
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = TextOnPrimary),
            enabled = !registrationBusy,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (account.enabled) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Text(
                    stringResource(if (account.enabled) R.string.re_register_account else R.string.sign_in),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Button(
            onClick = { viewModel.showSetupTest(account.id) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ink.copy(alpha = 0.08f), contentColor = Ink),
        ) {
            Text(stringResource(R.string.setup_test_button), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        if (account.enabled) {
            Button(
                onClick = onSignOut,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Danger.copy(alpha = 0.1f),
                    contentColor = Danger,
                ),
            ) {
                Text(stringResource(R.string.sign_out), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        var confirmDelete by remember { mutableStateOf(false) }
        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete), color = Danger, fontWeight = FontWeight.SemiBold)
        }
        if (confirmDelete) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDelete = false },
                text = { Text(stringResource(R.string.confirm_delete)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        viewModel.deleteAccount(account.id) { viewModel.showAccounts() }
                    }) { Text(stringResource(R.string.delete), color = Danger) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        }
    }
}

@Composable
private fun StatusBadge(label: String, statusColor: Color) {
    Surface(color = statusColor.copy(alpha = 0.1f), shape = RoundedCornerShape(percent = 50)) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier.size(12.dp).background(statusColor.copy(alpha = 0.2f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(8.dp).background(statusColor, CircleShape))
            }
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = statusColor)
        }
    }
}

/** Registration label and color, shared by the account page and Settings › Advanced. */
@Composable
internal fun registrationStatus(account: SipAccount, registrationState: RegistrationState): Pair<String, Color> = when {
    !account.enabled -> stringResource(R.string.status_disabled) to GrayMid
    registrationState is RegistrationState.Registered || registrationState is RegistrationState.Refreshing ->
        stringResource(R.string.status_registered) to Success
    registrationState is RegistrationState.Registering -> stringResource(R.string.status_registering) to Warning
    registrationState is RegistrationState.Failed && registrationState.error is VoipError.Tls ->
        stringResource(R.string.status_secure_connection_failed) to Danger
    registrationState is RegistrationState.Failed -> stringResource(R.string.status_registration_failed) to Danger
    registrationState is RegistrationState.Unregistering -> stringResource(R.string.status_unregistering) to GrayMid
    else -> stringResource(R.string.status_not_registered) to GrayMid
}

private fun String.initials(): String {
    val words = trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    return if (words.isEmpty()) "?" else words.take(2).joinToString("") { it.first().uppercase() }
}
