package com.simsync.app.sync

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Reads MMS conversations: participants (so group threads stay separate), text
 * parts, and attachment metadata. Attachment bytes are only read on request.
 */
object MmsCollector {

    private val PART_URI: Uri = Uri.parse("content://mms/part")
    private const val MAX_IMAGE_DIM = 900
    private const val MAX_RAW_BYTES = 256 * 1024

    fun list(ctx: Context, limit: Int = 50): JSONArray = query(ctx, null, limit)

    /** MMS newer than [afterId], oldest first. */
    fun since(ctx: Context, afterId: Long): JSONArray = query(ctx, afterId, 20)

    fun latestId(ctx: Context): Long {
        if (!allowed(ctx)) return 0
        return try {
            ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), null, null, "_id DESC LIMIT 1")
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun allowed(ctx: Context) =
        ctx.checkSelfPermission(android.Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private fun query(ctx: Context, afterId: Long?, limit: Int): JSONArray {
        val arr = JSONArray()
        if (!allowed(ctx)) return arr
        val selection = if (afterId != null) "_id > ?" else null
        val args = if (afterId != null) arrayOf(afterId.toString()) else null
        val order = if (afterId != null) "_id ASC LIMIT $limit" else "date DESC LIMIT $limit"
        try {
            ctx.contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                arrayOf("_id", "thread_id", "date", "msg_box"),
                selection, args, order
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val item = JSONObject()
                        .put("id", id)
                        .put("threadId", c.getLong(1))
                        .put("date", c.getLong(2) * 1000L) // MMS stores seconds
                        .put("type", c.getInt(3))
                    val (from, to) = addresses(ctx, id)
                    item.put("from", from)
                    item.put("to", to)
                    item.put("self", selfNumber(ctx))
                    val parts = parts(ctx, id)
                    item.put("body", parts.first)
                    item.put("parts", parts.second)
                    arr.put(item)
                }
            }
        } catch (_: Throwable) {
        }
        return arr
    }

    /**
     * This phone's own number, so the iPhone can leave it out of a group's title.
     * iOS cannot fill this in; Android only knows it when the carrier exposes it.
     */
    fun selfNumber(ctx: Context): String {
        try {
            val sm = ctx.getSystemService(android.telephony.SubscriptionManager::class.java) ?: return ""
            val info = sm.activeSubscriptionInfoList ?: return ""
            for (sub in info) {
                val number = sub.number ?: continue
                if (number.isNotBlank()) return number
            }
        } catch (_: Throwable) {
        }
        return ""
    }

    private fun addresses(ctx: Context, mmsId: Long): Pair<String, JSONArray> {
        var from = ""
        val to = JSONArray()
        try {
            val uri = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, mmsId)
                .buildUpon().appendPath("addr").build()
            ctx.contentResolver.query(uri, arrayOf("address", "type"), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val address = c.getString(0) ?: continue
                    if (address.isBlank()) continue
                    when (c.getInt(1)) {
                        137 -> from = address // Mms.ADDR_FROM
                        151, 130 -> if (!contains(to, address)) to.put(address) // TO / CC
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return from to to
    }

    private fun contains(arr: JSONArray, value: String): Boolean {
        for (i in 0 until arr.length()) if (arr.optString(i) == value) return true
        return false
    }

    /** Returns (text body, attachment metadata array). */
    private fun parts(ctx: Context, mmsId: Long): Pair<String, JSONArray> {
        val body = StringBuilder()
        val attachments = JSONArray()
        try {
            ctx.contentResolver.query(
                PART_URI, arrayOf("_id", "ct", "name", "text", "_size"),
                "mid = ?", arrayOf(mmsId.toString()), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val partId = c.getLong(0)
                    val mime = c.getString(1) ?: ""
                    val name = c.getString(2) ?: ""
                    val text = c.getString(3)
                    val size = c.getLong(4)
                    if (mime.startsWith("text/") && text != null) {
                        if (body.isNotEmpty()) body.append("\n")
                        body.append(text)
                    } else if (mime.isNotBlank()) {
                        attachments.put(
                            JSONObject()
                                .put("partId", partId)
                                .put("mime", mime)
                                .put("name", name)
                                .put("size", size)
                        )
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return body.toString() to attachments
    }

    /**
     * Reads one attachment part. Images are downscaled and recompressed so they
     * travel over the BLE link in reasonable time.
     */
    fun part(ctx: Context, partId: Long): Pair<String, ByteArray>? {
        if (!allowed(ctx)) return null
        return try {
            val uri = ContentUris.withAppendedId(PART_URI, partId)
            val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
            val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (mime.startsWith("image/")) shrinkImage(raw, mime) else mime to raw.copyOf(minOf(raw.size, MAX_RAW_BYTES))
        } catch (_: Throwable) {
            null
        }
    }

    private fun shrinkImage(raw: ByteArray, mime: String): Pair<String, ByteArray> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return mime to raw
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_DIM || bounds.outHeight / sample > MAX_IMAGE_DIM) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return mime to raw
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 65, out)
        return "image/jpeg" to out.toByteArray()
    }
}
