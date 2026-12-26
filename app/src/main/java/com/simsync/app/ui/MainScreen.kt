package com.simsync.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simsync.app.core.Pairing
import com.simsync.app.core.Store
import com.simsync.app.service.SyncService
import com.simsync.app.service.SyncState
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun MainScreen() {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    var lang by remember { mutableStateOf(Store.lang) }
    var showQr by remember { mutableStateOf(false) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var scannedPair by remember { mutableStateOf(Store.isPaired) }

    val running by SyncState.running.collectAsStateWithLifecycle()
    val connected by SyncState.connected.collectAsStateWithLifecycle()
    val advertising by SyncState.advertising.collectAsStateWithLifecycle()

    fun t(key: String) = Strings.t(lang, key)

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    val qrScanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val ok = Pairing.acceptQr(result.contents)
        if (ok) {
            scannedPair = true
            Toast.makeText(ctx, t("paired"), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(ctx, t("not_paired"), Toast.LENGTH_SHORT).show()
        }
    }

    val notifPerm = if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    val permissions = arrayOf(
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.CAMERA,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE
    ) + notifPerm

    fun missing(): Array<String> = permissions.filter {
        ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
    }.toTypedArray()

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF1F6FEB),
            background = Color(0xFF0E1116),
            surface = Color(0xFF161B22)
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(12.dp))
                Text(t("app_name"), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(4.dp))
                Text(t("tagline"), fontSize = 14.sp, color = Color(0xFF9BA7B4), textAlign = TextAlign.Center)

                Spacer(Modifier.height(16.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (dotColor, label) = when {
                        connected -> Color(0xFF2EA043) to t("status_connected")
                        running -> Color(0xFFD29922) to t("status_waiting")
                        else -> Color(0xFF6E7681) to t("status_stopped")
                    }
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(dotColor, CircleShape)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = Color(0xFFC9D1D9), fontSize = 15.sp)
                }

                Spacer(Modifier.height(20.dp))

                Button(
                    onClick = {
                        val m = missing()
                        if (m.isNotEmpty()) {
                            permLauncher.launch(m)
                        } else if (!Store.isPaired) {
                            Toast.makeText(ctx, t("pairing"), Toast.LENGTH_SHORT).show()
                        } else if (running) {
                            SyncService.stop(ctx)
                        } else {
                            SyncService.start(ctx)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) Color(0xFFB62324) else MaterialTheme.colorScheme.primary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(if (running) t("stop_sync") else t("start_sync"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(28.dp))
                HorizontalDivider(color = Color(0xFF21262D))
                Spacer(Modifier.height(20.dp))

                Text(t("pairing"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Spacer(Modifier.height(10.dp))

                Text(
                    if (scannedPair) "${t("paired")} — ${Store.remoteId}" else t("not_paired"),
                    color = if (scannedPair) Color(0xFF2EA043) else Color(0xFFD29922),
                    fontSize = 14.sp
                )

                Spacer(Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            qrBitmap = Pairing.qrBitmap(Pairing.myQrPayload())
                            showQr = true
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) { Text(t("show_qr")) }

                    OutlinedButton(
                        onClick = { qrScanLauncher.launch(Pairing.scanOptions(t("scan_hint"))) },
                        shape = RoundedCornerShape(12.dp)
                    ) { Text(t("scan_qr")) }
                }

                if (scannedPair) {
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = {
                        Store.clearPairing()
                        scannedPair = false
                    }) { Text(t("unpair"), color = Color(0xFFF85149)) }
                }

                Spacer(Modifier.height(20.dp))

                if (showQr) {
                    qrBitmap?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "QR",
                            modifier = Modifier
                                .size(260.dp)
                                .background(Color.White, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t("qr_hint"), fontSize = 13.sp, color = Color(0xFF9BA7B4), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { showQr = false }) { Text(t("close")) }
                }

                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = Color(0xFF21262D))
                Spacer(Modifier.height(14.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(t("language"), color = Color(0xFFC9D1D9), fontSize = 15.sp)
                    Row {
                        FilterChip(
                            selected = lang == "en",
                            onClick = { lang = "en"; Store.lang = "en" },
                            label = { Text("English") }
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = lang == "fa",
                            onClick = { lang = "fa"; Store.lang = "fa" },
                            label = { Text("فارسی") }
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(t("permissions_desc"), fontSize = 12.sp, color = Color(0xFF6E7681), textAlign = TextAlign.Center)
                if (missing().isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { permLauncher.launch(missing()) }) { Text(t("grant")) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
