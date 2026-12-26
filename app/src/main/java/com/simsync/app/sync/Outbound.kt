package com.simsync.app.sync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.SmsManager
import org.json.JSONObject

/** Actions requested by the iPhone: send an SMS from this phone's SIM, or dial a number. */
object Outbound {

    fun sendSms(ctx: Context, json: JSONObject) {
        if (ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val number = json.getString("number")
            val body = json.getString("body")
            val sub = json.optInt("sub", -1)
            val sm = pickSmsManager(sub)
            val parts = sm.divideMessage(body)
            if (parts.size <= 1) {
                sm.sendTextMessage(number, null, body, null, null)
            } else {
                sm.sendMultipartTextMessage(number, null, parts, null, null)
            }
        } catch (_: Throwable) {
        }
    }

    fun dial(ctx: Context, json: JSONObject) {
        if (ctx.checkSelfPermission(android.Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return
        try {
            val number = json.getString("number")
            val i = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Throwable) {
        }
    }

    private fun pickSmsManager(sub: Int): SmsManager =
        if (sub > 0) {
            try {
                SmsManager.getSmsManagerForSubscriptionId(sub)
            } catch (_: Throwable) {
                SmsManager.getDefault()
            }
        } else SmsManager.getDefault()
}
