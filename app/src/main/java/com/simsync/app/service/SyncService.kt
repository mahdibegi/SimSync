package com.simsync.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.simsync.app.App
import com.simsync.app.MainActivity
import com.simsync.app.R
import com.simsync.app.core.BleSync
import com.simsync.app.core.Store
import com.simsync.app.sync.CallControl
import com.simsync.app.sync.CallMonitor
import com.simsync.app.sync.HistoryCollector
import com.simsync.app.sync.Outbound
import com.simsync.app.sync.SmsReceiver
import org.json.JSONArray
import org.json.JSONObject

/** Foreground service that owns the BLE link and all phone watchers. */
class SyncService : Service(), BleSync.Listener {

    private var ble: BleSync? = null
    private var smsReceiver: SmsReceiver? = null
    private var callMonitor: CallMonitor? = null
    @Volatile private var callActive = false
    @Volatile private var ringing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification())
        startEngine()
        return START_STICKY
    }

    private fun startEngine() {
        if (ble != null) return
        val b = BleSync(this, this)
        ble = b
        SyncState.ble = b

        val filter = IntentFilter("android.provider.Telephony.SMS_RECEIVED")
        val recv = SmsReceiver { address, body, date, sub -> onIncomingSms(address, body, date, sub) }
        try {
            registerReceiver(recv, filter, Context.RECEIVER_EXPORTED)
            smsReceiver = recv
        } catch (_: Throwable) {
        }

        val monitor = CallMonitor(
            this,
            emit = { type, payload -> b.send(type, payload) },
            onState = { state, number -> onCallState(state, number) }
        )
        monitor.start()
        callMonitor = monitor

        val ok = b.start()
        SyncState.advertising.value = ok
        SyncState.running.value = true
    }

    private fun onIncomingSms(address: String, body: String, date: Long, sub: Int) {
        val b = ble ?: return
        val name = HistoryCollector.contact(this, address).optString("name")
        b.send(
            "sms.in",
            JSONObject()
                .put("address", address)
                .put("body", body)
                .put("date", date)
                .put("sub", sub)
                .put("name", name)
        )
    }

    override fun onPeerConnected(connected: Boolean) {
        SyncState.connected.value = connected
        if (connected) {
            ble?.send("hello", JSONObject().put("id", Store.deviceId).put("name", Build.MODEL))
            SyncState.lastEvent.value = "peer_connected"
        }
    }

    override fun onMessage(type: String, json: JSONObject) {
        SyncState.lastEvent.value = type
        val b = ble ?: return
        when (type) {
            "hello" -> {
                // Phone is asking for the Android side's identity; reply and push state.
                b.send("hello", JSONObject().put("id", Store.deviceId).put("name", Build.MODEL))
            }
            "history.req" -> pushHistory()
            "sms.send" -> Outbound.sendSms(this, json)
            "call.dial" -> Outbound.dial(this, json)
            "call.answer" -> {
                if (!CallControl.answer(this)) {
                    b.send("call.answer.error", JSONObject().put("reason", "unsupported_on_device"))
                }
            }
            "call.reject", "call.hangup" -> {
                if (!CallControl.hangup(this)) {
                    b.send("call.reject.error", JSONObject().put("reason", "unsupported_on_device"))
                }
            }
            "call.speaker" -> {
                val on = json.optBoolean("on", false)
                val ok = CallControl.setSpeaker(this, on)
                sendCallConsole(ok && CallControl.speakerOn(this) == on)
            }
            "call.mute" -> {
                val muted = json.optBoolean("muted", false)
                val ok = CallControl.setMute(this, muted)
                sendCallConsole(!ok || CallControl.isMuted(this) == muted)
            }
            "call.state.req" -> sendCallConsole(true)
        }
    }

    /** Tells the iPhone what the call console on this phone is currently doing. */
    private fun sendCallConsole(ok: Boolean) {
        ble?.send(
            "call.console",
            JSONObject()
                .put("ok", ok)
                .put("speaker", CallControl.speakerOn(this))
                .put("muted", CallControl.isMuted(this))
                .put("active", callActive)
        )
    }

    private fun onCallState(state: Int, number: String) {
        when (state) {
            android.telephony.TelephonyManager.CALL_STATE_OFFHOOK -> {
                callActive = true
                ble?.send("call.console", JSONObject().put("ok", true).put("active", true)
                    .put("speaker", CallControl.speakerOn(this)).put("muted", CallControl.isMuted(this)))
            }
            android.telephony.TelephonyManager.CALL_STATE_IDLE -> {
                if (callActive) {
                    callActive = false
                    CallControl.setMute(this, false)
                    CallControl.setSpeaker(this, false)
                    ble?.send("call.console", JSONObject().put("ok", true).put("active", false)
                        .put("speaker", false).put("muted", false))
                    ble?.send("call.ended", JSONObject().put("number", number))
                }
            }
        }
    }

    private fun pushHistory() {
        val b = ble ?: return
        val payload = JSONObject()
            .put("sms", HistoryCollector.sms(this, 50))
            .put("calls", HistoryCollector.callLog(this, 100))
        b.send("history.snapshot", payload)
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, App.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("SimSync")
            .setContentText("SMS & call sync is running")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onDestroy() {
        try {
            smsReceiver?.let { unregisterReceiver(it) }
        } catch (_: Throwable) {
        }
        callMonitor?.stop()
        ble?.stop()
        SyncState.running.value = false
        SyncState.connected.value = false
        SyncState.advertising.value = false
        SyncState.ble = null
        ble = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.simsync.app.action.STOP"
        private const val NOTIF_ID = 7

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, SyncService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, SyncService::class.java).setAction(ACTION_STOP))
        }
    }
}
