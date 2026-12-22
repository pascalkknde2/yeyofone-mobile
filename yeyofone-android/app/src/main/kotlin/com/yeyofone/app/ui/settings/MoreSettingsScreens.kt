package com.yeyofone.app.ui.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeyofone.app.BuildConfig
import com.yeyofone.app.DebugLog
import com.yeyofone.app.R
import com.yeyofone.app.YeyoFoneApplication
import com.yeyofone.app.registrationStatus
import com.yeyofone.app.ui.theme.AccentBlue
import com.yeyofone.app.ui.theme.AccentGreen
import com.yeyofone.app.ui.theme.AccentOrange
import com.yeyofone.app.ui.theme.BackgroundGray
import com.yeyofone.app.ui.theme.BorderLight
import com.yeyofone.app.ui.theme.CardWhite
import com.yeyofone.app.ui.theme.GlassCard
import com.yeyofone.app.ui.theme.InactiveGray
import com.yeyofone.app.ui.theme.AccentRed
import com.yeyofone.app.ui.theme.OrangeLight
import com.yeyofone.app.ui.theme.PrimaryLight
import com.yeyofone.app.ui.theme.SuccessLight
import com.yeyofone.app.ui.theme.TextPrimary
import com.yeyofone.app.ui.theme.TextSecondary
import com.yeyofone.app.diagnostics.Cause
import com.yeyofone.app.diagnostics.ReportAccount
import com.yeyofone.app.diagnostics.buildDiagnosticsReport
import com.yeyofone.app.diagnostics.diagnose
import com.yeyofone.core.model.RegistrationState
import com.yeyofone.core.model.AudioRoute
import com.yeyofone.app.label
import com.yeyofone.core.model.SecurityMode
import com.yeyofone.core.model.SipAccount
import com.yeyofone.core.model.SipAccountId
import com.yeyofone.core.voip.pjsip.AudioCodecInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Settings › More: Advanced (diagnostics), Social (invite and share) and About (version and licenses).

// MARK: Advanced

@Composable
fun AdvancedSettingsScreen(
    accounts: List<SipAccount>,
    observeRegistration: (SipAccountId) -> StateFlow<RegistrationState>,
    inCall: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as YeyoFoneApplication
    val scope = rememberCoroutineScope()
    var logEmpty by remember { mutableStateOf(false) }
    val network = rememberNetworkType()
    val codecs by produceState(emptyList<AudioCodecInfo>()) { value = app.audioCodecs() }
    var debugLogSetting by remember { mutableStateOf(DebugLog.isEnabled(context)) }
    val emptyLog = stringResource(R.string.debug_log_empty)
    // Release builds apply the setting when the engine starts; debug builds always log.
    val restartNeeded = !BuildConfig.DEBUG && debugLogSetting != app.debugLogActive

    SettingsPage(stringResource(R.string.settings_advanced), onBack) {
        item {
            MoreSection(stringResource(R.string.advanced_network)) {
                MoreRow(network.icon, AccentBlue, PrimaryLight, stringResource(R.string.advanced_connection), stringResource(network.label))
            }
        }
        item { MicrophoneSection() }
        item { AudioOutputSection(app) }
        item {
            MoreSection(stringResource(R.string.settings_accounts)) {
                if (accounts.isEmpty()) {
                    InfoRow(stringResource(R.string.advanced_no_accounts), stringResource(R.string.advanced_no_accounts_hint))
                }
                accounts.forEachIndexed { index, account ->
                    val state by observeRegistration(account.id).collectAsState()
                    val (label, color) = registrationStatus(account, state)
                    if (index > 0) MoreDivider(start = 20.dp)
                    InfoRow(account.displayName, "sip:${account.username}@${account.server.domain}") {
                        StatusBadge(label, color)
                    }
                    // Say why, and what to do, when the account isn't simply working.
                    val diagnosis = diagnose(account.enabled, network.label != R.string.network_offline, state)
                    if (diagnosis.cause != Cause.WORKING && diagnosis.cause != Cause.CONNECTING && diagnosis.cause != Cause.TURNED_OFF) {
                        val title = stringResource(diagnosis.cause.title) + (diagnosis.code?.let { " ($it)" } ?: "")
                        MoreRow(
                            Icons.Default.Warning, AccentRed, OrangeLight, title,
                            diagnosis.cause.fix?.let { stringResource(it) }.orEmpty(),
                        )
                    }
                }
            }
        }
        item {
            MoreSection(stringResource(R.string.advanced_codecs)) {
                if (codecs.isEmpty()) {
                    InfoRow(
                        stringResource(R.string.advanced_codecs),
                        stringResource(
                            if (app.engineUnsupported) R.string.advanced_engine_unsupported else R.string.advanced_codecs_unavailable,
                        ),
                    )
                }
                codecs.forEachIndexed { index, codec ->
                    if (index > 0) MoreDivider(start = 20.dp)
                    InfoRow(codecName(codec.id), codecDetail(codec.id))
                }
            }
        }
        item {
            MoreSection(stringResource(R.string.diag_support_section)) {
                MoreRow(
                    Icons.Default.Share, AccentBlue, PrimaryLight,
                    stringResource(R.string.diag_share_summary), stringResource(R.string.diag_share_summary_hint),
                    onClick = {
                        val online = network.label != R.string.network_offline
                        val micAllowed = androidx.core.content.ContextCompat.checkSelfPermission(
                            context, android.Manifest.permission.RECORD_AUDIO,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        val text = buildDiagnosticsReport(
                            generatedAt = java.time.Instant.now(),
                            app = "${BuildConfig.VERSION_NAME} (${if (BuildConfig.DEBUG) "debug" else "release"})",
                            system = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            device = "${Build.MANUFACTURER} ${Build.MODEL}",
                            network = when (network.label) {
                                R.string.network_wifi -> "wifi"
                                R.string.network_mobile -> "mobile data"
                                R.string.network_ethernet -> "ethernet"
                                R.string.network_offline -> "offline"
                                else -> "connected"
                            },
                            microphone = if (micAllowed) "allowed" else "not allowed",
                            audioOutput = (app.audioRouteManager.selectedRoute.value?.reportWord() ?: "not chosen") +
                                " (available: ${app.audioRouteManager.availableRoutes.value.joinToString(", ") { it.reportWord() }.ifEmpty { "none" }})",
                            accounts = accounts.map { account ->
                                ReportAccount(
                                    identity = "${account.username}@${account.server.domain}",
                                    transport = account.server.transport.name,
                                    port = account.server.port,
                                    encryption = when (account.server.securityMode) {
                                        SecurityMode.REQUIRE_SECURE -> "required"
                                        SecurityMode.PREFER_SECURE -> "preferred"
                                        SecurityMode.ALLOW_INSECURE -> "optional"
                                    },
                                    srtp = account.nat.srtpEnabled,
                                    ice = account.nat.iceEnabled,
                                    enabled = account.enabled,
                                    diagnosis = diagnose(account.enabled, online, observeRegistration(account.id).value),
                                )
                            },
                            codecs = codecs.map { it.id },
                        )
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "YeyoFone diagnostics")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    },
                )
            }
        }
        item {
            MoreSection(stringResource(R.string.advanced_debugging)) {
                val subtitle = when {
                    BuildConfig.DEBUG -> R.string.debug_log_always_on
                    restartNeeded && debugLogSetting -> R.string.debug_log_pending_on
                    restartNeeded -> R.string.debug_log_pending_off
                    else -> R.string.debug_log_subtitle
                }
                MoreRow(
                    Icons.Default.BugReport, AccentOrange, OrangeLight,
                    stringResource(R.string.debug_log), stringResource(subtitle),
                    onClick = if (BuildConfig.DEBUG) null else ({
                        debugLogSetting = !debugLogSetting
                        DebugLog.setEnabled(context, debugLogSetting)
                    }),
                ) {
                    Switch(
                        modifier = Modifier.semantics { contentDescription = context.getString(R.string.debug_log) },
                        checked = BuildConfig.DEBUG || debugLogSetting,
                        onCheckedChange = { enabled ->
                            debugLogSetting = enabled
                            DebugLog.setEnabled(context, enabled)
                        },
                        enabled = !BuildConfig.DEBUG,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AccentGreen,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = BorderLight,
                            uncheckedBorderColor = Color.Transparent,
                        ),
                    )
                }
                if (restartNeeded) {
                    MoreDivider()
                    MoreRow(
                        Icons.Default.RestartAlt, AccentBlue, PrimaryLight,
                        stringResource(R.string.debug_log_restart),
                        stringResource(if (inCall) R.string.debug_log_restart_in_call else R.string.debug_log_restart_subtitle),
                        onClick = if (inCall) null else ({ DebugLog.restart(context) }),
                    )
                }
                if (app.debugLogActive) {
                    MoreDivider()
                    MoreRow(
                        Icons.Default.Share, AccentBlue, PrimaryLight,
                        stringResource(R.string.debug_log_share),
                        if (logEmpty) emptyLog else stringResource(R.string.debug_log_share_subtitle),
                        onClick = {
                            scope.launch {
                                val intent = withContext(Dispatchers.IO) { runCatching { DebugLog.shareIntent(context) }.getOrNull() }
                                logEmpty = intent == null
                                if (intent != null) context.startActivity(intent)
                            }
                        },
                    )
                }
            }
            Text(
                stringResource(R.string.debug_log_privacy),
                Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp),
                fontSize = 12.sp,
                color = TextSecondary,
            )
        }
    }
}

/** Codec IDs look like `G722/16000/1`; show the familiar name for the common ones. */
private fun codecName(id: String): String {
    val name = id.substringBefore('/')
    return when (name.uppercase()) {
        "G722" -> "G.722"
        "PCMU" -> "G.711 μ-law (PCMU)"
        "PCMA" -> "G.711 A-law (PCMA)"
        "OPUS" -> "Opus"
        "SPEEX" -> "Speex"
        else -> name
    }
}

@Composable
private fun codecDetail(id: String): String {
    val rate = id.split('/').getOrNull(1)?.toIntOrNull() ?: return id
    val kHz = rate / 1000
    // G.722 advertises 8000 in SDP for historical reasons but samples at 16 kHz; PJSIP reports 16000.
    return stringResource(if (rate >= 16_000) R.string.codec_wideband else R.string.codec_narrowband, kHz)
}

/** Where call audio goes now, and what else is available. */
@Composable
private fun AudioOutputSection(app: YeyoFoneApplication) {
    val available by app.audioRouteManager.availableRoutes.collectAsState()
    val selected by app.audioRouteManager.selectedRoute.collectAsState()
    MoreSection(stringResource(R.string.diag_audio_output_section)) {
        MoreRow(
            Icons.AutoMirrored.Filled.VolumeUp, AccentBlue, PrimaryLight,
            selected?.label() ?: stringResource(R.string.diag_audio_output_chosen_at_call),
            if (available.isEmpty()) stringResource(R.string.diag_audio_none_found)
            else stringResource(R.string.diag_audio_available, available.map { it.label() }.joinToString(", ")),
        )
    }
}

/** Whether the microphone is allowed now; re-read when the app comes back to the foreground. */
@Composable
internal fun rememberMicrophoneAllowed(): Boolean {
    val context = LocalContext.current
    fun allowed() = androidx.core.content.ContextCompat.checkSelfPermission(
        context, android.Manifest.permission.RECORD_AUDIO,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(allowed()) }
    // Back from the system settings page, the answer may have changed.
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = allowed()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return granted
}

/** Opens this app's page in the system settings, where the microphone can be allowed. */
internal fun openAppSettings(context: android.content.Context) {
    context.startActivity(
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)),
    )
}

/** Whether the microphone is allowed, with a way to the system setting when it isn't. */
@Composable
private fun MicrophoneSection() {
    val context = LocalContext.current
    val granted = rememberMicrophoneAllowed()
    MoreSection(stringResource(R.string.diag_microphone_section)) {
        MoreRow(
            Icons.Default.Mic,
            if (granted) AccentBlue else AccentRed,
            if (granted) PrimaryLight else OrangeLight,
            stringResource(if (granted) R.string.diag_mic_allowed else R.string.diag_mic_denied),
            stringResource(if (granted) R.string.diag_mic_allowed_hint else R.string.diag_mic_denied_fix),
            onClick = if (granted) null else ({ openAppSettings(context) }),
        )
    }
}

internal class NetworkType(val label: Int, val icon: ImageVector)

/** The default network's type, updated as it changes. */
@Composable
internal fun rememberNetworkType(): NetworkType {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(ConnectivityManager::class.java) }
    var capabilities by remember { mutableStateOf(manager.getNetworkCapabilities(manager.activeNetwork)) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                capabilities = networkCapabilities
            }

            override fun onLost(network: Network) {
                capabilities = null
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    val current = capabilities
    return when {
        current == null -> NetworkType(R.string.network_offline, Icons.Default.WifiOff)
        current.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType(R.string.network_wifi, Icons.Default.Wifi)
        current.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType(R.string.network_mobile, Icons.Default.SignalCellularAlt)
        current.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType(R.string.network_ethernet, Icons.Default.Wifi)
        else -> NetworkType(R.string.network_connected, Icons.Default.Wifi)
    }
}

@Composable
private fun StatusBadge(label: String, color: Color) {
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

// MARK: Social

@Composable
fun SocialScreen(account: SipAccount?, onBack: () -> Unit) {
    val context = LocalContext.current
    val invite = if (account != null) {
        stringResource(R.string.social_invite_message, account.username)
    } else {
        stringResource(R.string.social_invite_message_no_account)
    }
    val card = account?.let {
        listOf(it.displayName, stringResource(R.string.dashboard_extension, it.username), "sip:${it.username}@${it.server.domain}")
            .joinToString("\n")
    }

    SettingsPage(stringResource(R.string.settings_social), onBack) {
        item {
            MoreSection(stringResource(R.string.social_share_section)) {
                MoreRow(
                    Icons.Default.PersonAdd, AccentGreen, SuccessLight,
                    stringResource(R.string.social_invite), stringResource(R.string.social_invite_subtitle),
                    onClick = { shareText(context, invite) },
                )
                MoreDivider()
                MoreRow(
                    Icons.Default.ContactPage,
                    if (card != null) AccentBlue else InactiveGray,
                    if (card != null) PrimaryLight else BackgroundGray,
                    stringResource(R.string.social_contact),
                    stringResource(if (card != null) R.string.social_contact_subtitle else R.string.social_no_account),
                    onClick = card?.let { { shareText(context, it) } },
                )
            }
        }
    }
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

// MARK: About

@Composable
fun AboutScreen(onLicenses: () -> Unit, onBack: () -> Unit) {
    SettingsPage(stringResource(R.string.settings_about), onBack) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(76.dp).clip(RoundedCornerShape(20.dp)).background(AccentBlue), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Call, null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
                Text("YeyoFone", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text(
                    stringResource(R.string.about_version_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()),
                    fontSize = 14.sp,
                    color = TextSecondary,
                )
            }
        }
        item {
            MoreSection(stringResource(R.string.about_app)) {
                ValueRow(stringResource(R.string.about_version), BuildConfig.VERSION_NAME)
                MoreDivider(start = 20.dp)
                ValueRow(stringResource(R.string.about_build), BuildConfig.VERSION_CODE.toString())
                MoreDivider(start = 20.dp)
                ValueRow(stringResource(R.string.about_android), Build.VERSION.RELEASE)
            }
        }
        item {
            MoreSection(stringResource(R.string.about_legal)) {
                MoreRow(
                    Icons.Default.Description, AccentBlue, PrimaryLight,
                    stringResource(R.string.about_licenses), stringResource(R.string.about_licenses_subtitle),
                    onClick = onLicenses,
                )
            }
        }
    }
}

private class License(val name: String, val license: String, val description: Int, val url: String)

private val engineLicenses = listOf(
    License("PJSIP", "GNU GPL v2", R.string.licenses_pjsip, "https://www.pjsip.org"),
    License("OpenSSL", "Apache 2.0", R.string.licenses_openssl, "https://www.openssl.org"),
)

private val libraryLicenses = listOf(
    License("AndroidX", "Apache 2.0", R.string.licenses_androidx, "https://developer.android.com/jetpack/androidx"),
    License("kotlinx.coroutines", "Apache 2.0", R.string.licenses_coroutines, "https://github.com/Kotlin/kotlinx.coroutines"),
    License("Coil", "Apache 2.0", R.string.licenses_coil, "https://coil-kt.github.io/coil/"),
    License("Firebase Cloud Messaging", "Apache 2.0", R.string.licenses_firebase, "https://github.com/firebase/firebase-android-sdk"),
)

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    SettingsPage(stringResource(R.string.about_licenses), onBack) {
        listOf(R.string.licenses_engine to engineLicenses, R.string.licenses_libraries to libraryLicenses).forEach { (title, licenses) ->
            item {
                MoreSection(stringResource(title)) {
                    licenses.forEachIndexed { index, item ->
                        if (index > 0) MoreDivider(start = 20.dp)
                        Column(
                            Modifier.fillMaxWidth().clickable { uriHandler.openUri(item.url) }.padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                Text(item.license, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AccentBlue)
                            }
                            Text(stringResource(item.description), fontSize = 13.sp, color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

// MARK: Shared layout

@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    glassBack: Boolean = false,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Scaffold(containerColor = Color.Transparent, snackbarHost = { snackbar?.let { SnackbarHost(it) } }) { insets ->
        Column(Modifier.fillMaxSize().padding(bottom = insets.calculateBottomPadding())) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding()
                    .padding(start = 12.dp, top = 8.dp, end = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The frosted round button some pages use over the artwork.
                val glass = if (glassBack) Modifier.padding(start = 4.dp, end = 10.dp).size(40.dp).background(GlassCard.copy(alpha = 0.6f), CircleShape) else Modifier
                IconButton(onClick = onBack, modifier = glass) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back), tint = TextPrimary)
                }
                Text(title, fontSize = if (glassBack) 22.sp else 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, top = 24.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun MoreSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title.uppercase(),
            Modifier.padding(start = 4.dp, bottom = 8.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = InactiveGray,
            letterSpacing = 1.sp,
        )
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(GlassCard)
                .border(1.dp, BorderLight.copy(alpha = .55f), RoundedCornerShape(20.dp)),
            content = content,
        )
    }
}

/** Icon tile, title and subtitle; a chevron shows when it's tappable and there is no trailing content. */
@Composable
internal fun MoreRow(
    icon: ImageVector,
    iconTint: Color,
    iconBackground: Color,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(iconBackground), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Text(subtitle, fontSize = 13.sp, color = TextSecondary)
        }
        when {
            trailing != null -> Box(Modifier.padding(start = 8.dp)) { trailing() }
            onClick != null -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = InactiveGray)
        }
    }
}

@Composable
internal fun InfoRow(title: String, detail: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Text(detail, fontSize = 13.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}

@Composable
internal fun ValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
        Text(value, fontSize = 15.sp, color = TextSecondary)
    }
}

@Composable
internal fun MoreDivider(start: androidx.compose.ui.unit.Dp = 72.dp) {
    Spacer(Modifier.fillMaxWidth().padding(start = start).height(1.dp).background(BorderLight.copy(alpha = .55f)))
}

/** One choice in a list of options; the chosen one shows a check mark. */
@Composable
internal fun OptionRow(title: String, selected: Boolean, subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (enabled) TextPrimary else InactiveGray)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = TextSecondary)
        }
        if (selected) Icon(Icons.Default.Check, null, tint = AccentBlue)
    }
}

/** A short explanatory paragraph under or between sections. */
@Composable
internal fun PageNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = TextSecondary)
}

/** The page's main action, full width. */
@Composable
internal fun PageButton(text: String, enabled: Boolean = true, color: Color = AccentBlue, onClick: () -> Unit) {
    androidx.compose.material3.Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

private fun AudioRoute.reportWord(): String = when (this) {
    AudioRoute.Earpiece -> "earpiece"
    AudioRoute.Speaker -> "speaker"
    is AudioRoute.WiredHeadset -> "wired headset"
    is AudioRoute.Bluetooth -> "bluetooth"
}
