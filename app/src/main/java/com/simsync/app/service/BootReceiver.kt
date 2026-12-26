package com.simsync.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.simsync.app.core.Store

/** Restarts the sync service after reboot if the phone was already paired. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Store.init(context)
        if (Store.isPaired) SyncService.start(context)
    }
}
