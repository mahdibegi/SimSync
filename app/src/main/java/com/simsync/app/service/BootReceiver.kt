package com.simsync.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.simsync.app.core.Outbox
import com.simsync.app.core.Store

/** Restarts the sync service after reboot or an app update if the phone was paired. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        Store.init(context)
        Outbox.init(context)
        if (Store.isPaired) SyncService.start(context)
    }
}
