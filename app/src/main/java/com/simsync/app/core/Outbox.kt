package com.simsync.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Messages produced while the iPhone is out of range. Stored on disk so they
 * survive the phone sleeping or the service being restarted, and handed back in
 * the order they were produced once the link returns.
 */
object Outbox {

    private const val MAX_ITEMS = 200
    private val lock = Any()
    private var file: File? = null

    fun init(ctx: Context) {
        if (file == null) file = File(ctx.applicationContext.filesDir, "outbox.json")
    }

    fun add(type: String, payload: JSONObject) {
        val target = file ?: return
        synchronized(lock) {
            var arr = read(target)
            arr.put(JSONObject().put("type", type).put("payload", payload.toString()))
            while (arr.length() > MAX_ITEMS) arr = dropOldest(arr)
            write(target, arr)
        }
    }

    fun size(): Int = synchronized(lock) { file?.let { read(it).length() } ?: 0 }

    /**
     * Sends queued items oldest first. [send] returns true when the item was
     * accepted; the first failure stops the drain and leaves the rest queued.
     */
    fun drain(send: (String, JSONObject) -> Boolean): Int {
        val target = file ?: return 0
        synchronized(lock) {
            val arr = read(target)
            val remaining = JSONArray()
            var sent = 0
            var blocked = false
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (blocked) {
                    remaining.put(item)
                    continue
                }
                val type = item.optString("type")
                val payload = try {
                    JSONObject(item.optString("payload"))
                } catch (_: Throwable) {
                    JSONObject()
                }
                if (send(type, payload)) sent++ else {
                    blocked = true
                    remaining.put(item)
                }
            }
            write(target, remaining)
            return sent
        }
    }

    fun clear() {
        val target = file ?: return
        synchronized(lock) { write(target, JSONArray()) }
    }

    private fun dropOldest(arr: JSONArray): JSONArray {
        val next = JSONArray()
        for (i in 1 until arr.length()) next.put(arr.opt(i))
        return next
    }

    private fun read(target: File): JSONArray {
        return try {
            if (target.exists()) JSONArray(target.readText())
            else JSONArray()
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun write(target: File, arr: JSONArray) {
        try {
            target.writeText(arr.toString())
        } catch (_: Throwable) {
        }
    }
}
