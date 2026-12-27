package com.simsync.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import androidx.core.app.NotificationCompat
import com.simsync.app.App
import com.simsync.app.MainActivity
import com.simsync.app.R
import com.simsync.app.core.BleSync
import com.simsync.app.core.Store
import com.simsync.app.sync.CallControl
import com.simsync.app.sync.CallMonitor
import com.simsync.app.sync.HistoryCollector
import com.simsync.app.sync.MmsCollector
import com.simsync.app.sync.Outbound
import com.simsync.app.sync.SmsReceiver
import org.json.JSONArray
import org.json.JSONObject

/** Foreground service that owns the BLE link and all phone watchers. */
class SyncService : Service(), BleSync.Listener {

    private var ble: BleSync? = null
    private var smsReceiver: SmsReceiver? = null
    private var callMonitor: CallMonitor? = null
    private var mmsObserver: ContentObserver? = null
    private var lastMmsId: Long = 0L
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

        lastMmsId = MmsCollector.latestId(this)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                Thread { pushNewMms() }.start()
            }
        }
        try {
            contentResolver.registerContentObserver(android.provider.Telephony.Mms.CONTENT_URI, true, observer)
            mmsObserver = observer
        } catch (_: Throwable) {
        }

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
                .put("threadId", HistoryCollector.threadIdFor(this, address))
        )
    }

    /** Sends any MMS that arrived since the last check. Runs on a background thread. */
    private fun pushNewMms() {
        val b = ble ?: return
        try {
            val fresh = MmsCollector.since(this, lastMmsId)
            for (i in 0 until fresh.length()) {
                val mms = fresh.getJSONObject(i)
                val id = mms.optLong("id")
                if (id > lastMmsId) lastMmsId = id
                b.send("mms.in", decorate(mms))
            }
        } catch (_: Throwable) {
        }
    }

    /** Adds contact names for the participants so the iPhone can show them. */
    private fun decorate(mms: JSONObject): JSONObject {
        val names = JSONObject()
        val from = mms.optString("from")
        if (from.isNotBlank()) names.put(from, HistoryCollector.contact(this, from).optString("name"))
        val to = mms.optJSONArray("to")
        if (to != null) {
            for (i in 0 until to.length()) {
                val addr = to.optString(i)
                if (addr.isNotBlank() && !names.has(addr)) {
                    names.put(addr, HistoryCollector.contact(this, addr).optString("name"))
                }
            }
        }
        mms.put("names", names)
        return mms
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
            "sms.send" -> Outbound.sendReply(this, json)
            "mms.part.req" -> sendMmsPart(json)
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
        Thread {
            try {
                val payload = JSONObject()
                    .put("sms", HistoryCollector.sms(this, 50))
                    .put("calls", HistoryCollector.callLog(this, 100))
                val mms = JSONArray()
                val recent = MmsCollector.list(this, 40)
                for (i in 0 until recent.length()) mms.put(decorate(recent.getJSONObject(i)))
                payload.put("mms", mms)
                b.send("history.snapshot", payload)
            } catch (_: Throwable) {
            }
        }.start()
    }

    /** Reads one MMS attachment and streams it to the iPhone in base64 chunks. */
    private fun sendMmsPart(json: JSONObject) {
        val b = ble ?: return
        val partId = json.optLong("partId", -1L)
        val mmsId = json.optLong("mmsId", -1L)
        if (partId <= 0) return
        Thread {
            try {
                val (mime, bytes) = MmsCollector.part(this, partId) ?: run {
                    b.send("mms.part.error", JSONObject().put("partId", partId).put("reason", "unreadable"))
                    return@Thread
                }
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val chunk = 24000
                val total = maxOf(1, (encoded.length + chunk - 1) / chunk)
                for (i in 0 until total) {
                    val start = i * chunk
                    val end = minOf(encoded.length, start + chunk)
                    b.send(
                        "mms.part",
                        JSONObject()
                            .put("partId", partId)
                            .put("mmsId", mmsId)
                            .put("mime", mime)
                            .put("index", i)
                            .put("total", total)
                            .put("data", encoded.substring(start, end))
                    )
                }
            } catch (_: Throwable) {
            }
        }.start()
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
        try {
            mmsObserver?.let { contentResolver.unregisterContentObserver(it) }
        } catch (_: Throwable) {
        }
        mmsObserver = null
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
