package com.simsync.app.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.ParcelUuid
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Android is the BLE peripheral (GATT server); the iPhone is the central.
 * All traffic is encrypted with the session keys derived at pairing time.
 */
class BleSync(private val ctx: Context, private val listener: Listener) {

    interface Listener {
        fun onMessage(type: String, json: JSONObject)
        fun onPeerConnected(connected: Boolean)
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("f7a9c2e1-4b3d-4e2f-8a91-6c5d4e3f2a10")
        val CHAR_TO_PHONE: UUID = UUID.fromString("f7a9c2e1-4b3d-4e2f-8a91-6c5d4e3f2a11")
        val CHAR_FROM_PHONE: UUID = UUID.fromString("f7a9c2e1-4b3d-4e2f-8a91-6c5d4e3f2a12")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val DEVICE_NAME = "SimSync"
    }

    private val manager = ctx.getSystemService(BluetoothManager::class.java)
    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var toPhone: BluetoothGattCharacteristic? = null
    private var peer: BluetoothDevice? = null
    private val queue = ConcurrentLinkedQueue<ByteArray>()
    @Volatile private var sending = false
    @Volatile private var chunkSize = 20
    private val assembler = Proto.Assembler()
    @Volatile var advertising = false
        private set

    /** True once a peer is attached and notifications are enabled. */
    val isConnected: Boolean get() = peer != null && toPhone != null

    /** Raised whenever the advertising state changes, so the service can heal it. */
    var onAdvertisingChanged: ((Boolean) -> Unit)? = null

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                peer = device
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (peer?.address == device.address) {
                    peer = null
                    queue.clear()
                    listener.onPeerConnected(false)
                    // Older stacks drop advertising when a connection ends; put it back.
                    if (!advertising && gattServer != null) restartAdvertising()
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            chunkSize = (mtu - 3).coerceIn(20, 240)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (characteristic.uuid == CHAR_FROM_PHONE && !preparedWrite) {
                assembler.add(value)?.let { dispatch(it) }
            }
            if (responseNeeded) {
                try {
                    gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, 0, null)
                } catch (_: Throwable) {
                }
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (responseNeeded) {
                try {
                    gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, 0, null)
                } catch (_: Throwable) {
                }
            }
            if (descriptor.uuid == CCCD && value.isNotEmpty() && (value[0].toInt() and 1) != 0) {
                peer = device
                listener.onPeerConnected(true)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val adapter: BluetoothAdapter = manager?.adapter ?: return false
        if (!adapter.isEnabled) return false
        stop()
        return try {
            val server = manager.openGattServer(ctx, callback) ?: return false
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)

            val notifyChar = BluetoothGattCharacteristic(
                CHAR_TO_PHONE,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            notifyChar.addDescriptor(
                BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE)
            )
            service.addCharacteristic(notifyChar)

            val writeChar = BluetoothGattCharacteristic(
                CHAR_FROM_PHONE,
                BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            service.addCharacteristic(writeChar)

            server.addService(service)
            gattServer = server
            toPhone = notifyChar
            startAdvertising(adapter)
            true
        } catch (t: Throwable) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(adapter: BluetoothAdapter) {
        val adv = adapter.bluetoothLeAdvertiser ?: return
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        try {
            adv.startAdvertising(settings, data, object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                    advertising = true
                    onAdvertisingChanged?.invoke(true)
                }

                override fun onStartFailure(errorCode: Int) {
                    advertising = false
                    onAdvertisingChanged?.invoke(false)
                }
            })
        } catch (_: Throwable) {
            advertising = false
            onAdvertisingChanged?.invoke(false)
        }
    }

    /** Re-arms advertising after the stack dropped it, without rebuilding the server. */
    @SuppressLint("MissingPermission")
    fun restartAdvertising(): Boolean {
        val adapter = manager?.adapter ?: return false
        if (!adapter.isEnabled) return false
        startAdvertising(adapter)
        return advertising
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        try {
            advertiser?.stopAdvertising(object : AdvertiseCallback() {})
        } catch (_: Throwable) {
        }
        try {
            gattServer?.close()
        } catch (_: Throwable) {
        }
        advertiser = null
        gattServer = null
        toPhone = null
        peer = null
        queue.clear()
        sending = false
        advertising = false
    }

    /** Returns false when there is no live link, so the caller can queue the message. */
    fun send(type: String, payload: JSONObject): Boolean {
        if (!isConnected) return false
        val keys = Store.keys() ?: return false
        return try {
            val plain = Proto.encode(type, payload.toString())
            val encrypted = Crypto.encrypt(keys.keyOut, plain)
            queue.addAll(Proto.chunk(encrypted, chunkSize))
            if (queue.size > 4096) queue.poll()
            drain()
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun dispatch(encrypted: ByteArray) {
        val keys = Store.keys() ?: return
        try {
            val plain = Crypto.decrypt(keys.keyIn, encrypted)
            val (type, json) = Proto.decode(plain) ?: return
            listener.onMessage(type, JSONObject(json))
        } catch (_: Throwable) {
            // wrong key or corrupted frame: drop
        }
    }

    @SuppressLint("MissingPermission")
    private fun drain() {
        if (sending) return
        val device = peer ?: return
        val server = gattServer ?: return
        val ch = toPhone ?: return
        val chunk = queue.poll() ?: return
        sending = true
        try {
            ch.value = chunk
            server.notifyCharacteristicChanged(device, ch, false, chunk)
            // The API gives no completion callback for notifications, so pace the chunks.
            handler.postDelayed({
                sending = false
                drain()
            }, 12L)
        } catch (t: Throwable) {
            sending = false
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
}
