package com.simsync.app.service

import com.simsync.app.core.BleSync
import kotlinx.coroutines.flow.MutableStateFlow

/** Live state shared between the service and the Compose UI. */
object SyncState {
    val running = MutableStateFlow(false)
    val connected = MutableStateFlow(false)
    val advertising = MutableStateFlow(false)
    val lastEvent = MutableStateFlow("")

    @Volatile
    var ble: BleSync? = null
}
