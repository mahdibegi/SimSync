package com.simsync.app.sync

import android.content.Context
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import org.json.JSONObject

/** Watches the phone's call state and emits call events for the iPhone. */
class CallMonitor(
    private val ctx: Context,
    private val emit: (String, JSONObject) -> Unit,
    private val onState: (Int, String) -> Unit = { _, _ -> }
) {

    private val tm: TelephonyManager? = ctx.getSystemService(TelephonyManager::class.java)
    private var currentNumber: String = ""

    private val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            try {
                when (state) {
                    TelephonyManager.CALL_STATE_RINGING -> {
                        currentNumber = HistoryCollector.latestCallNumber(ctx)
                        val name = HistoryCollector.contact(ctx, currentNumber).optString("name")
                        emit("call.incoming", JSONObject().put("number", currentNumber).put("name", name))
                        onState(state, currentNumber)
                    }
                    TelephonyManager.CALL_STATE_OFFHOOK -> {
                        if (currentNumber.isBlank()) currentNumber = HistoryCollector.latestCallNumber(ctx)
                        emit("call.active", JSONObject().put("number", currentNumber))
                        onState(state, currentNumber)
                    }
                    TelephonyManager.CALL_STATE_IDLE -> {
                        if (currentNumber.isNotBlank()) {
                            emit("call.ended", JSONObject().put("number", currentNumber))
                            currentNumber = ""
                        }
                        onState(state, "")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun start() {
        try {
            tm?.registerTelephonyCallback(ctx.mainExecutor, callback)
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        try {
            tm?.unregisterTelephonyCallback(callback)
        } catch (_: Throwable) {
        }
    }
}
