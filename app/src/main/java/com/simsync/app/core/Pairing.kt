package com.simsync.app.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject

/** QR pairing. The QR carries {v, id, pub} — the device id and the ECDH public key. */
object Pairing {

    fun myQrPayload(): String {
        val kp = Store.ensureLocalKeys()
        return JSONObject()
            .put("v", 1)
            .put("id", Store.deviceId)
            .put("pub", Crypto.encodePub(kp))
            .toString()
    }

    fun qrBitmap(text: String, size: Int = 720): Bitmap {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }

    fun scanOptions(prompt: String): ScanOptions =
        ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt(prompt)
            .setBeepEnabled(false)
            .setOrientationLocked(false)

    /** Parses the scanned QR and stores the pairing. Returns true on success. */
    fun acceptQr(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return try {
            val o = JSONObject(text)
            val id = o.optString("id")
            val pub = o.optString("pub")
            if (id.isBlank() || pub.isBlank()) return false
            // Validate the key before saving.
            Crypto.decodePub(pub)
            Store.savePairing(id, pub)
            true
        } catch (t: Throwable) {
            false
        }
    }
}
