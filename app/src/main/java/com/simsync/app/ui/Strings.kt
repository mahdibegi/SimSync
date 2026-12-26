package com.simsync.app.ui

import java.util.Locale

/** Minimal bilingual strings (English / Persian). */
object Strings {
    fun t(lang: String, key: String): String {
        val fa = lang == "fa"
        return when (key) {
            "app_name" -> if (fa) "سیم‌سینک" else "SimSync"
            "tagline" -> if (fa) "پیامک و تماس‌های اندروید را روی آیفون داشته باشید"
                else "Your Android texts & calls, on your iPhone"
            "status_connected" -> if (fa) "متصل به آیفون" else "Connected to iPhone"
            "status_waiting" -> if (fa) "در انتظار آیفون" else "Waiting for iPhone"
            "status_stopped" -> if (fa) "سرویس خاموش است" else "Sync is stopped"
            "start_sync" -> if (fa) "روشن کردن سینک" else "Start sync"
            "stop_sync" -> if (fa) "خاموش کردن سینک" else "Stop sync"
            "permissions" -> if (fa) "دسترسی‌های لازم" else "Required permissions"
            "permissions_desc" -> if (fa) "برای همگام‌سازی، این دسترسی‌ها لازم است. هیچ داده‌ای به سرور فرستاده نمی‌شود."
                else "These permissions are needed for sync. Nothing is uploaded to any server."
            "grant" -> if (fa) "اعطای دسترسی" else "Grant permissions"
            "pairing" -> if (fa) "جفت‌سازی با آیفون" else "Pair with iPhone"
            "show_qr" -> if (fa) "نمایش QR من" else "Show my QR"
            "scan_qr" -> if (fa) "اسکن QR آیفون" else "Scan iPhone QR"
            "paired" -> if (fa) "جفت‌شده" else "Paired"
            "not_paired" -> if (fa) "جفت‌نشده" else "Not paired"
            "unpair" -> if (fa) "حذف جفت‌سازی" else "Unpair"
            "qr_hint" -> if (fa) "آیفون خود را باز کنید و QR زیر را در iTell/SimSync اسکن کنید، سپس QR آیفون را اینجا اسکن کنید."
                else "Open SimSync on your iPhone and scan this QR, then scan the iPhone's QR here."
            "scan_hint" -> if (fa) "دوربین را روی QR نمایش‌داده‌شده در آیفون بگیرید."
                else "Point the camera at the QR shown on your iPhone."
            "language" -> if (fa) "زبان" else "Language"
            "close" -> if (fa) "بستن" else "Close"
            "call_console_title" -> if (fa) "کنترل تماس از آیفون" else "Call control from iPhone"
            "call_console_desc" -> if (fa) "تماس روی همین گوشی می‌ماند؛ آیفون جواب می‌دهد، قطع می‌کند، بلندگو و بی‌صدا را کنترل می‌کند. گوشی را روی بلندگو بگذارید تا از آیفون حرف بزنید."
                else "The call stays on this phone; the iPhone answers, hangs up, and controls speaker and mute. Put this phone on speaker to talk from your iPhone."
            else -> key
        }
    }

    fun isFa(lang: String) = lang.lowercase(Locale.ROOT).startsWith("fa")
}
