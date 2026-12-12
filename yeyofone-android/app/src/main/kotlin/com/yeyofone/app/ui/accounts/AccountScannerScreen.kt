package com.yeyofone.app.ui.accounts

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.yeyofone.app.R
import com.yeyofone.app.ScannedSipAccount
import com.yeyofone.app.ui.theme.*

@Composable
fun AccountScannerScreen(onClose: () -> Unit, onManual: () -> Unit, onScan: (ScannedSipAccount) -> Unit) {
    val context = LocalContext.current
    fun cameraAllowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(cameraAllowed()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !requested) {
            requested = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    LifecycleResumeEffect(Unit) {
        granted = cameraAllowed()
        onPauseOrDispose { }
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(BackgroundGray).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.accounts_title), Modifier.weight(1f), color = TextSecondary,
                style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.close), tint = TextPrimary) }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.scanner_title), fontWeight = FontWeight.Bold, color = TextPrimary,
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.scanner_aim), color = TextSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp)).background(Color(0xff0f172a)), contentAlignment = Alignment.Center) {
                if (granted && problem == 0) {
                    ScannerPreview(onText = { text ->
                        val draft = ScannedSipAccount.parse(text)
                        if (draft == null) problem = R.string.scanner_invalid else onScan(draft)
                    }, onUnavailable = { problem = R.string.scanner_unavailable })
                    Canvas(Modifier.fillMaxSize(.70f)) {
                        val length = 22.dp.toPx()
                        for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
                            val corner = Offset(x, y)
                            drawLine(Color.White, corner, Offset(if (x == 0f) length else x-length, y), 3.dp.toPx(), StrokeCap.Round)
                            drawLine(Color.White, corner, Offset(x, if (y == 0f) length else y-length), 3.dp.toPx(), StrokeCap.Round)
                        }
                    }
                } else {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(if (!granted) R.string.scanner_permission else problem),
                            textAlign = TextAlign.Center, color = Color.White)
                        TextButton(onClick = {
                            if (granted) problem = 0
                            else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                        }) { Text(stringResource(if (granted) R.string.scanner_retry else R.string.scanner_settings), color = Color.White) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onManual) {
                Icon(Icons.Default.Keyboard, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scanner_manual))
            }
        }
    }
}

@Composable
private fun ScannerPreview(onText: (String) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val found by rememberUpdatedState(onText)
    val unavailable by rememberUpdatedState(onUnavailable)
    val camera = remember(context) {
        BarcodeView(context).apply {
            setUseTextureView(true)
            setMarginFraction(0.15)
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            addStateListener(object : CameraPreview.StateListener {
                override fun previewSized() {}
                override fun previewStarted() {}
                override fun previewStopped() {}
                override fun cameraClosed() {}
                override fun cameraError(error: Exception) { unavailable() }
            })
        }
    }
    AndroidView(factory = { camera }, modifier = Modifier.fillMaxSize())
    LifecycleResumeEffect(camera) {
        camera.decodeSingle { result -> result.text?.let { found(it) } }
        camera.resume()
        onPauseOrDispose {
            camera.stopDecoding()
            camera.pause()
        }
    }
}
