package com.simsync.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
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
import com.simsync.app.core.Outbox
import com.simsync.app.core.Store
import com.simsync.app.sync.CallControl
import com.simsync.app.sync.CallMonitor
import com.simsync.app.sync.HistoryCollector
import com.simsync.app.sync.MmsCollector
import com.simsync.app.sync.Outbound
import com.simsync.app.sync.SimSettings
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
    private var btReceiver: BroadcastReceiver? = null
    private val watchdog = Handler(Looper.getMainLooper())
    private val watchdogTask = object : Runnable {
        override fun run() {
            if (ble != null) {
                if (!advertisingNow()) forceRestartLink()
            }
            watchdog.postDelayed(this, WATCHDOG_MS)
        }
    }
    @Volatile private var callActive = false
    @Volatile private var ringing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Outbox.init(this)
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

    /** The system may kill a sticky service to reclaim memory; put the link back. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (Store.isPaired) startForegroundService(Intent(this, SyncService::class.java))
        super.onTaskRemoved(rootIntent)
    }

    private fun advertisingNow(): Boolean = ble?.advertising == true

    private fun startEngine() {
        if (ble != null) return
        val b = BleSync(this, this)
        ble = b
        SyncState.ble = b
        b.onAdvertisingChanged = { on -> SyncState.advertising.value = on }

        val filter = IntentFilter("android.provider.Telephony.SMS_RECEIVED")
        val recv = SmsReceiver { address, body, date, sub -> onIncomingSms(address, body, date, sub) }
        try {
            registerReceiver(recv, filter, Context.RECEIVER_EXPORTED)
            smsReceiver = recv
        } catch (_: Throwable) {
        }

        registerBluetoothReceiver()

        val monitor = CallMonitor(
            this,
            emit = { type, payload ->
                // Calls are only mirrored when the user allows call events, and a
                // silent contact's calls stay private too.
                val number = payload.optString("number")
                if (Store.syncCalls && !Store.isSilent(number)) dispatch(type, payload)
            },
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
        watchdog.removeCallbacks(watchdogTask)
        watchdog.postDelayed(watchdogTask, WATCHDOG_MS)
    }

    /** Bluetooth was turned off and on again: rebuild the server and advertise. */
    private fun registerBluetoothReceiver() {
        val filter = IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val state = intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)
                if (state == android.bluetooth.BluetoothAdapter.STATE_ON) {
                    forceRestartLink()
                } else if (state == android.bluetooth.BluetoothAdapter.STATE_TURNING_OFF) {
                    SyncState.advertising.value = false
                }
            }
        }
        try {
            registerReceiver(receiver, filter)
            btReceiver = receiver
        } catch (_: Throwable) {
        }
    }

    /** Re-arms advertising, rebuilding the GATT server when the stack lost it. */
    private fun forceRestartLink() {
        val b = ble ?: return
        if (b.isConnected) {
            // Keep the live link; only advertising needs re-arming.
            b.restartAdvertising()
            SyncState.advertising.value = b.advertising
            return
        }
        if (!b.start()) {
            // Server could not be rebuilt; retry on the next watchdog tick.
            return
        }
        SyncState.advertising.value = b.advertising
        SyncState.connected.value = false
    }

    /**
     * Sends now when the link is live, otherwise parks the message in the outbox
     * so it goes out in order once the iPhone is back in range. Very large
     * payloads (attachment chunks, history) are not parked.
     */
    private fun dispatch(type: String, payload: JSONObject): Boolean {
        val b = ble
        if (b != null && b.isConnected && b.send(type, payload)) return true
        val size = payload.toString().length
        if (size <= OUTBOX_MAX_CHARS) Outbox.add(type, payload)
        return false
    }

    private fun flushOutbox() {
        Outbox.drain { type, payload ->
            val b = ble ?: return@drain false
            if (!b.isConnected) return@drain false
            b.send(type, payload)
        }
    }

    private fun onIncomingSms(address: String, body: String, date: Long, sub: Int) {
        if (!Store.syncSms || Store.isSilent(address)) return
        val name = HistoryCollector.contact(this, address).optString("name")
        dispatch(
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
        try {
            val fresh = MmsCollector.since(this, lastMmsId)
            for (i in 0 until fresh.length()) {
                val mms = fresh.getJSONObject(i)
                val id = mms.optLong("id")
                if (id > lastMmsId) lastMmsId = id
                if (Store.syncSms && !Store.isSilent(mms.optString("from"))) {
                    dispatch("mms.in", decorate(mms))
                }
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
            // Anything produced while the iPhone was away goes out now, oldest first.
            flushOutbox()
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
                    dispatch("call.answer.error", JSONObject().put("reason", "unsupported_on_device"))
                }
            }
            "call.reject", "call.hangup" -> {
                if (!CallControl.hangup(this)) {
                    dispatch("call.reject.error", JSONObject().put("reason", "unsupported_on_device"))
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
            "settings.req" -> sendSettings()
            "settings.set" -> {
                SimSettings.apply(this, json)
                sendSettings()
            }
        }
    }

    private fun sendSettings() {
        ble?.send("settings.state", SimSettings.state(this))
    }

    /** Tells the iPhone what the call console on this phone is currently doing. */
    private fun sendCallConsole(ok: Boolean) {
        dispatch(
            "call.console",
            JSONObject()
                .put("ok", ok)
                .put("speaker", CallControl.speakerOn(this))
                .put("muted", CallControl.isMuted(this))
                .put("active", callActive)
        )
    }

    private fun onCallState(state: Int, number: String) {
        if (!Store.syncCalls) return
        when (state) {
            android.telephony.TelephonyManager.CALL_STATE_OFFHOOK -> {
                callActive = true
                dispatch("call.console", JSONObject().put("ok", true).put("active", true)
                    .put("speaker", CallControl.speakerOn(this)).put("muted", CallControl.isMuted(this)))
            }
            android.telephony.TelephonyManager.CALL_STATE_IDLE -> {
                if (callActive) {
                    callActive = false
                    CallControl.setMute(this, false)
                    CallControl.setSpeaker(this, false)
                    dispatch("call.console", JSONObject().put("ok", true).put("active", false)
                        .put("speaker", false).put("muted", false))
                    dispatch("call.ended", JSONObject().put("number", number))
                }
            }
        }
    }

    private fun pushHistory() {
        val b = ble ?: return
        Thread {
            try {
                val payload = JSONObject()
                if (Store.syncSms) {
                    payload.put("sms", visibleSms(HistoryCollector.sms(this, 50)))
                    val mms = JSONArray()
                    val recent = MmsCollector.list(this, 40)
                    for (i in 0 until recent.length()) {
                        val m = recent.getJSONObject(i)
                        if (!Store.isSilent(m.optString("from"))) mms.put(decorate(m))
                    }
                    payload.put("mms", mms)
                } else {
                    payload.put("sms", JSONArray()).put("mms", JSONArray())
                }
                payload.put("calls", if (Store.syncCalls) visibleCalls(HistoryCollector.callLog(this, 100)) else JSONArray())
                b.send("history.snapshot", payload)
            } catch (_: Throwable) {
            }
        }.start()
    }

    /** Drops messages from silent contacts out of a snapshot. */
    private fun visibleSms(arr: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val address = item.optString("address")
            if (Store.isSilent(address)) continue
            // A group thread is silenced only when every participant is silent.
            out.put(item)
        }
        return out
    }

    private fun visibleCalls(arr: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (Store.isSilent(item.optString("number"))) continue
            out.put(item)
        }
        return out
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
        watchdog.removeCallbacks(watchdogTask)
        try {
            smsReceiver?.let { unregisterReceiver(it) }
        } catch (_: Throwable) {
        }
        try {
            btReceiver?.let { unregisterReceiver(it) }
        } catch (_: Throwable) {
        }
        btReceiver = null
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
        private const val WATCHDOG_MS = 60_000L
        /** Larger payloads (attachment chunks, snapshots) are never parked offline. */
        private const val OUTBOX_MAX_CHARS = 64_000

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, SyncService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, SyncService::class.java).setAction(ACTION_STOP))
        }
    }
}
