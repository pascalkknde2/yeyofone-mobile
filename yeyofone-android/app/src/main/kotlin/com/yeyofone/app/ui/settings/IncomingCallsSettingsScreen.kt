package com.yeyofone.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneForwarded
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeyofone.core.account.AccountValidator
import com.yeyofone.core.model.AccountPreferences
import com.yeyofone.core.model.ForwardingState
import com.yeyofone.core.model.PreferenceToggle
import com.yeyofone.app.ForwardingClient
import com.yeyofone.app.R
import com.yeyofone.app.RingtonePreference
import com.yeyofone.app.ui.theme.*
import com.yeyofone.app.ui.theme.GlassCard

private val RingtoneOrange get() = AccentOrange
private val RingtoneOrangeLight get() = OrangeLight
private val SettingPink get() = Pink
private val SettingPinkLight get() = PinkLight

@Composable
fun IncomingCallsSettingsScreen(
    preferences: AccountPreferences,
    forwarding: ForwardingState,
    onBack: () -> Unit,
    onToggle: (PreferenceToggle, Boolean) -> Unit,
    onSaveForwarding: (ForwardingState, (ForwardingClient.Result) -> Unit) -> Unit,
    onOpenAudioSettings: () -> Unit,
) {
    val context = LocalContext.current
    var showForwarding by remember { mutableStateOf(false) }
    var forwardingEnabled by remember { mutableStateOf(false) }
    var forwardingNumber by remember { mutableStateOf("") }
    var forwardingError by remember { mutableStateOf<String?>(null) }
    var forwardingSaving by remember { mutableStateOf(false) }

    if (showForwarding) {
        val invalidNumberMessage = stringResource(R.string.call_forwarding_invalid_number)
        val saveFailedMessage = stringResource(R.string.call_forwarding_save_failed)
        val notSetUpMessage = stringResource(R.string.call_forwarding_not_set_up)
        val rejectedMessage = stringResource(R.string.call_forwarding_rejected)
        val notFoundMessage = stringResource(R.string.call_forwarding_not_found)
        SettingsPage(stringResource(R.string.call_forwarding_setting), onBack = { if (!forwardingSaving) showForwarding = false }) {
            item {
                MoreSection(stringResource(R.string.call_forwarding_setting)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.call_forwarding_enable), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                        val forwardingLabel = stringResource(R.string.call_forwarding_enable)
                        Switch(
                            modifier = Modifier.semantics { contentDescription = forwardingLabel },
                            checked = forwardingEnabled,
                            onCheckedChange = { forwardingEnabled = it; forwardingError = null },
                            enabled = !forwardingSaving,
                        )
                    }
                    MoreDivider(start = 20.dp)
                    OutlinedTextField(
                        value = forwardingNumber,
                        onValueChange = { forwardingNumber = it; forwardingError = null },
                        label = { Text(stringResource(R.string.forward_to_number)) },
                        singleLine = true,
                        enabled = forwardingEnabled && !forwardingSaving,
                        isError = forwardingError != null,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            }
            forwardingError?.let { message ->
                item { Text(message, Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
            item { PageNote(stringResource(R.string.call_forwarding_note)) }
            item {
                PageButton(stringResource(if (forwardingSaving) R.string.saving else R.string.save), enabled = !forwardingSaving) {
                    val trimmed = forwardingNumber.trim()
                    if (forwardingEnabled && !AccountValidator.isValidPhoneDestination(trimmed)) {
                        forwardingError = invalidNumberMessage
                        return@PageButton
                    }
                    forwardingSaving = true
                    val newState = ForwardingState(forwardingEnabled, trimmed.takeIf { forwardingEnabled })
                    onSaveForwarding(newState) { result ->
                        forwardingSaving = false
                        forwardingError = when (result) {
                            is ForwardingClient.Result.Success -> null.also { showForwarding = false }
                            ForwardingClient.Result.Invalid -> invalidNumberMessage
                            ForwardingClient.Result.NotConfigured -> notSetUpMessage
                            ForwardingClient.Result.Rejected -> rejectedMessage
                            ForwardingClient.Result.NotFound -> notFoundMessage
                            is ForwardingClient.Result.Failed -> saveFailedMessage
                        }
                    }
                }
            }
        }
        return
    }

    Scaffold(containerColor = Color.Transparent) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = TextPrimary) }
                Text(stringResource(R.string.incoming_calls_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, top = 24.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item {
                    IncomingGroup(stringResource(R.string.general_section)) {
                        IncomingToggleRow(Icons.Default.Notifications, AccentBlue, PrimaryLight, R.string.allow_incoming_calls, R.string.allow_incoming_calls_subtitle, preferences.allowIncoming) { onToggle(PreferenceToggle.AllowIncoming, it) }
                        IncomingDivider()
                        Row(Modifier.fillMaxWidth().clickable(onClick = onOpenAudioSettings).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            IncomingIcon(Icons.Default.MusicNote, RingtoneOrange, RingtoneOrangeLight)
                            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.ringtone_setting), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                Text(RingtonePreference.title(context), fontSize = 13.sp, color = TextSecondary)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = InactiveGray)
                        }
                        IncomingDivider()
                        IncomingToggleRow(Icons.Default.Vibration, Purple, PurpleLight, R.string.vibrate_setting, R.string.vibrate_subtitle, preferences.vibrate) { onToggle(PreferenceToggle.Vibrate, it) }
                    }
                }
                item {
                    IncomingGroup(stringResource(R.string.call_handling_section)) {
                        IncomingToggleRow(Icons.Default.PhoneInTalk, AccentBlue, PrimaryLight, R.string.call_waiting_setting, R.string.call_waiting_subtitle, preferences.callWaiting) { onToggle(PreferenceToggle.CallWaiting, it) }
                        IncomingDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                forwardingEnabled = forwarding.enabled
                                forwardingNumber = forwarding.destination.orEmpty()
                                forwardingError = null
                                showForwarding = true
                            }.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IncomingIcon(Icons.Default.PhoneForwarded, AccentBlue, PrimaryLight)
                            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(R.string.call_forwarding_setting), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                val destination = forwarding.destination
                                Text(
                                    if (forwarding.enabled && !destination.isNullOrBlank()) {
                                        stringResource(R.string.call_forwarding_active, destination)
                                    } else {
                                        stringResource(R.string.call_forwarding_subtitle)
                                    },
                                    fontSize = 13.sp,
                                    color = TextSecondary,
                                )
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = InactiveGray)
                        }
                        IncomingDivider()
                        IncomingToggleRow(Icons.Default.DoNotDisturbOn, SettingPink, SettingPinkLight, R.string.do_not_disturb_setting, R.string.do_not_disturb_subtitle, preferences.doNotDisturb) { onToggle(PreferenceToggle.DoNotDisturb, it) }
                    }
                }
                item {
                    IncomingGroup(stringResource(R.string.advanced_section)) {
                        IncomingToggleRow(Icons.Default.Vibration, Purple, PurpleLight, R.string.flip_to_mute_setting, R.string.flip_to_mute_subtitle, preferences.flipToMute) { onToggle(PreferenceToggle.FlipToMute, it) }
                        IncomingDivider()
                        IncomingToggleRow(Icons.Default.Notifications, AccentBlue, PrimaryLight, R.string.call_announce_setting, R.string.call_announce_subtitle, preferences.announceCaller) { onToggle(PreferenceToggle.AnnounceCaller, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun IncomingGroup(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title.uppercase(), Modifier.padding(start = 4.dp, bottom = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = InactiveGray, letterSpacing = 1.sp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GlassCard)) { content() }
    }
}

@Composable
private fun IncomingIcon(icon: ImageVector, tint: Color, background: Color) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(background), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun IncomingToggleRow(icon: ImageVector, tint: Color, background: Color, title: Int, subtitle: Int, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        IncomingIcon(icon, tint, background)
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Text(stringResource(subtitle), fontSize = 13.sp, color = TextSecondary)
        }
        val label = stringResource(title)
        Switch(modifier = Modifier.semantics { contentDescription = label }, checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun IncomingDivider() { HorizontalDivider(Modifier.padding(start = 72.dp), color = BorderLight.copy(alpha = .55f)) }
