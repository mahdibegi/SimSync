package com.simsync.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simsync.app.core.Outbox

/**
 * Keeps the sync service out of Doze: offers the battery-optimisation exemption
 * and shows how many messages are waiting for the iPhone to come back in range.
 */
@Composable
fun KeepAliveCard(lang: String) {
    val ctx = LocalContext.current
    val fa = lang == "fa"
    var exempt by remember { mutableStateOf(isExempt(ctx)) }
    var queued by remember { mutableStateOf(Outbox.size()) }

    LaunchedEffect(queued) { /* refreshes when recomposed */ }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(if (exempt) Color(0xFF2EA043) else Color(0xFFD29922), CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (exempt) (if (fa) "در حالت بهینه‌سازی باتری معاف است" else "Exempt from battery optimisation")
                    else (if (fa) "بهینه‌سازی باتری فعال است" else "Battery optimisation is on"),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (fa) "اندروید ممکن است سرویس را در حالت Doze متوقف کند. با معاف کردن، اتصال در پس‌زمینه پایدار می‌ماند."
                else "Android may pause the service during Doze. Exempting it keeps the background link steady.",
                color = Color(0xFF9BA7B4),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                (if (fa) "پیام‌های در صف: " else "Queued messages: ") + queued,
                color = Color(0xFFC9D1D9),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!exempt) {
                    TextButton(onClick = { requestExemption(ctx) }) {
                        Text(if (fa) "درخواست معافیت" else "Request exemption")
                    }
                } else {
                    Text(
                        if (fa) "مستقل از Doze اجرا می‌شود" else "Runs outside Doze",
                        color = Color(0xFF2EA043),
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    exempt = isExempt(ctx)
                    queued = Outbox.size()
                }) { Text(if (fa) "بررسی دوباره" else "Check again") }
            }
        }
    }
}

private fun isExempt(ctx: Context): Boolean {
    return try {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(ctx.packageName)
    } catch (_: Throwable) {
        false
    }
}

private fun requestExemption(ctx: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    } catch (_: Throwable) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            Toast.makeText(ctx, "Settings unavailable", Toast.LENGTH_SHORT).show()
        }
    }
}
