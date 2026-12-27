package com.simsync.app.sync

import android.content.Context
import android.telephony.SubscriptionManager
import com.simsync.app.core.Store
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sync preferences shared between both phones: which SIM replies go out on,
 * which contacts stay private, and which kinds of events are mirrored.
 * Android keeps the truth; the iPhone edits it over the link.
 */
object SimSettings {

    /** Active SIMs, so a dual-SIM phone can pick the one used for replies. */
    fun sims(ctx: Context): JSONArray {
        val arr = JSONArray()
        try {
            val sm = ctx.getSystemService(SubscriptionManager::class.java) ?: return arr
            val list = sm.activeSubscriptionInfoList ?: return arr
            for (info in list) {
                val name = info.displayName?.toString()?.ifBlank { null }
                    ?: info.carrierName?.toString()
                    ?: ("SIM " + info.subscriptionId)
                arr.put(
                    JSONObject()
                        .put("id", info.subscriptionId)
                        .put("name", name)
                        .put("number", info.number ?: "")
                )
            }
        } catch (_: Throwable) {
        }
        return arr
    }

    fun state(ctx: Context): JSONObject = JSONObject()
        .put("sim", Store.defaultSim)
        .put("sims", sims(ctx))
        .put("silent", JSONArray(Store.silentContacts().toList()))
        .put("sms", Store.syncSms)
        .put("calls", Store.syncCalls)
        .put("contacts", Store.syncContacts)

    /** Applies a partial update: only the keys present in [json] change. */
    fun apply(ctx: Context, json: JSONObject) {
        if (json.has("sim")) Store.defaultSim = json.optInt("sim", -1)
        if (json.has("silent")) {
            val arr = json.optJSONArray("silent") ?: JSONArray()
            val set = HashSet<String>()
            for (i in 0 until arr.length()) set.add(arr.optString(i))
            Store.setSilent(set)
        }
        if (json.has("sms")) Store.syncSms = json.optBoolean("sms", true)
        if (json.has("calls")) Store.syncCalls = json.optBoolean("calls", true)
        if (json.has("contacts")) Store.syncContacts = json.optBoolean("contacts", true)
    }
}
