package com.simsync.app.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage

/** Receives incoming SMS while the sync service is running and hands them to it. */
class SmsReceiver(private val onSms: (address: String, body: String, date: Long, sub: Int) -> Unit) : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            val pdus = intent.extras?.get("pdus") as? Array<*> ?: return
            val format = intent.extras?.getString("format")
            val bySender = LinkedHashMap<String, StringBuilder>()
            var date = System.currentTimeMillis()
            var sub = -1
            for (p in pdus) {
                val pdu = p as? ByteArray ?: continue
                val msg: SmsMessage = if (format != null) SmsMessage.createFromPdu(pdu, format) else SmsMessage.createFromPdu(pdu)
                val addr = msg.displayOriginatingAddress ?: continue
                date = msg.timestampMillis
                bySender.getOrPut(addr) { StringBuilder() }.append(msg.displayMessageBody ?: "")
                try {
                    sub = intent.getIntExtra("subscription", -1)
                } catch (_: Throwable) {
                }
            }
            for ((addr, body) in bySender) {
                onSms(addr, body.toString(), date, sub)
            }
        } catch (_: Throwable) {
        }
    }
}
