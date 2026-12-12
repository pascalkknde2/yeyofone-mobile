package com.yeyofone.app.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.yeyofone.app.ScannedSipAccount
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yeyofone.app.R
import com.yeyofone.app.ui.components.AccountCard
import com.yeyofone.app.ui.components.BottomNavigationBar
import com.yeyofone.app.ui.components.SETTINGS_NAVIGATION
import com.yeyofone.app.ui.theme.InactiveGray
import com.yeyofone.app.ui.theme.TextPrimary
import com.yeyofone.app.ui.theme.TextSecondary
import com.yeyofone.app.ui.theme.CardWhite
import com.yeyofone.core.model.SipAccount

@Composable
fun AccountsScreen(
    accounts: List<SipAccount>,
    onAdd: () -> Unit,
    onScan: (ScannedSipAccount) -> Unit,
    onOpen: (SipAccount) -> Unit,
    onEnabledChange: (SipAccount, Boolean) -> Unit,
    onNavigationItemSelected: (Int) -> Unit,
) {
    val context = LocalContext.current
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { text ->
            val draft = ScannedSipAccount.parse(text)
            if (draft != null) onScan(draft)
            else Toast.makeText(context, R.string.invalid_account_qr, Toast.LENGTH_LONG).show()
        }
    }
    // Only SIP accounts can be created and registered. IAX and WebRTC were listed as empty
    // choices; they come back only with a concrete provider and an interoperability test (M17).

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = { BottomNavigationBar(SETTINGS_NAVIGATION, onNavigationItemSelected) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, top = 14.dp, end = 12.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.accounts_title),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        letterSpacing = (-0.5).sp,
                    )
                    Row {
                        IconButton(onClick = {
                            scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setBeepEnabled(false).setBarcodeImageEnabled(false)
                                .setPrompt(context.getString(R.string.scan_account_qr)))
                        }) {
                            Icon(Icons.Default.QrCodeScanner, stringResource(R.string.scan_account_qr), tint = TextPrimary)
                        }
                        IconButton(onClick = onAdd) {
                            Icon(Icons.Default.Add, stringResource(R.string.add_account), tint = TextPrimary)
                        }
                    }
                }
            }

            if (accounts.isNotEmpty()) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(accounts, key = { it.id.value }) { account ->
                        AccountCard(
                            account = account,
                            onEnabledChange = { onEnabledChange(account, it) },
                            onClick = { onOpen(account) },
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        stringResource(R.string.no_accounts_for_type, stringResource(R.string.sip_accounts_tab)),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.tap_add_sip_account),
                        fontSize = 14.sp,
                        color = InactiveGray,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
