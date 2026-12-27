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

    /**
     * Sends a reply to a group thread, or to a single sender. [participants] is
     * present for group threads; a plain SMS goes out when it is absent.
     */
    fun sendReply(ctx: Context, json: JSONObject) {
        if (ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val body = json.getString("body")
            val sub = json.optInt("sub", -1)
            val participants = json.optJSONArray("participants")
            if (participants != null && participants.length() > 1) {
                sendGroupSms(ctx, participants, body, sub)
                // Modern Android sends a group reply as an MMS, which needs the phone's
                // default SMS app to pick it up; the SMS copies above reach every member.
                return
            }
            val number = if (participants != null && participants.length() == 1)
                participants.getString(0) else json.getString("number")
            sendSms(ctx, JSONObject().put("number", number).put("body", body).put("sub", sub))
        } catch (_: Throwable) {
        }
    }

    private fun sendGroupSms(ctx: Context, participants: org.json.JSONArray, body: String, sub: Int) {
        val sm = pickSmsManager(sub)
        val parts = sm.divideMessage(body)
        for (i in 0 until participants.length()) {
            val number = participants.optString(i)
            if (number.isBlank()) continue
            try {
                if (parts.size <= 1) sm.sendTextMessage(number, null, body, null, null)
                else sm.sendMultipartTextMessage(number, null, parts, null, null)
            } catch (_: Throwable) {
            }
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

    private fun pickSmsManager(sub: Int): SmsManager {
        val chosen = if (sub > 0) sub else com.simsync.app.core.Store.defaultSim
        return if (chosen > 0) {
            try {
                SmsManager.getSmsManagerForSubscriptionId(chosen)
            } catch (_: Throwable) {
                SmsManager.getDefault()
            }
        } else SmsManager.getDefault()
    }
}
