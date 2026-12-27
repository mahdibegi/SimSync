package com.simsync.app.sync

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Reads SMS, call log and contact info from the phone. */
object HistoryCollector {

    private fun granted(ctx: Context, perm: String) =
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    fun sms(ctx: Context, limit: Int = 50): JSONArray {
        val arr = JSONArray()
        if (!granted(ctx, android.Manifest.permission.READ_SMS)) return arr
        try {
            ctx.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf("_id", "address", "body", "date", "type", "sub_id", "thread_id"),
                null, null, "date DESC LIMIT $limit"
            )?.use { c ->
                while (c.moveToNext()) {
                    arr.put(
                        JSONObject()
                            .put("id", c.getLong(0))
                            .put("address", c.getString(1) ?: "")
                            .put("body", c.getString(2) ?: "")
                            .put("date", c.getLong(3))
                            .put("type", c.getInt(4))
                            .put("sub", c.getInt(5))
                            .put("threadId", c.getLong(6))
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return arr
    }

    fun threadIdFor(ctx: Context, address: String): Long = try {
        Telephony.Threads.getOrCreateThreadId(ctx, address)
    } catch (_: Throwable) {
        -1L
    }

    fun callLog(ctx: Context, limit: Int = 100): JSONArray {
        val arr = JSONArray()
        if (!granted(ctx, android.Manifest.permission.READ_CALL_LOG)) return arr
        try {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null, null, "${CallLog.Calls.DATE} DESC LIMIT $limit"
            )?.use { c ->
                while (c.moveToNext()) {
                    arr.put(
                        JSONObject()
                            .put("number", c.getString(0) ?: "")
                            .put("name", c.getString(1) ?: "")
                            .put("type", c.getInt(2))
                            .put("date", c.getLong(3))
                            .put("duration", c.getLong(4))
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return arr
    }

    fun contact(ctx: Context, number: String): JSONObject {
        val out = JSONObject().put("number", number).put("name", "").put("photo", "")
        if (!com.simsync.app.core.Store.syncContacts) return out
        if (!granted(ctx, android.Manifest.permission.READ_CONTACTS) || number.isBlank()) return out
        try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    out.put("name", c.getString(0) ?: "")
                    val thumb = c.getString(1)
                    if (!thumb.isNullOrBlank()) {
                        ctx.contentResolver.openInputStream(Uri.parse(thumb))?.use { input ->
                            val bos = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                if (total + n > 30000) break
                                bos.write(buf, 0, n)
                                total += n
                            }
                            out.put("photo", Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun latestCallNumber(ctx: Context): String {
        if (!granted(ctx, android.Manifest.permission.READ_CALL_LOG)) return ""
        return try {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER),
                null, null, "${CallLog.Calls.DATE} DESC LIMIT 1"
            )?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" } ?: ""
        } catch (_: Throwable) {
            ""
        }
    }
}
