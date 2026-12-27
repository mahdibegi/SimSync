package com.simsync.app.core

import android.content.Context
import android.content.SharedPreferences
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec

/** Local persistent state: key pair, pairing info, language. Nothing is ever uploaded. */
object Store {
    private const val PREFS = "simsync"
    private lateinit var prefs: SharedPreferences
    private var cachedKeys: Crypto.SessionKeys? = null

    fun init(ctx: Context) {
        if (!::prefs.isInitialized) prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    var lang: String
        get() = prefs.getString("lang", "en") ?: "en"
        set(v) = prefs.edit().putString("lang", v).apply()

    val isPaired: Boolean get() = prefs.getString("remotePub", null) != null
    val remoteId: String get() = prefs.getString("remoteId", "") ?: ""
    val deviceId: String
        get() {
            prefs.getString("myId", null)?.let { return it }
            val rnd = ByteArray(4).also { SecureRandom().nextBytes(it) }
            val id = "android-" + rnd.joinToString("") { "%02x".format(it) }
            prefs.edit().putString("myId", id).apply()
            return id
        }

    fun ensureLocalKeys(): KeyPair {
        val priv = prefs.getString("priv", null)
        val pub = prefs.getString("pub", null)
        if (priv != null && pub != null) {
            val kp = KeyPairFactory.rebuild(priv, pub)
            if (kp != null) return kp
        }
        val kp = Crypto.newKeyPair()
        prefs.edit()
            .putString("priv", Crypto.encodePriv(kp))
            .putString("pub", Crypto.encodePub(kp))
            .apply()
        return kp
    }

    fun localPubB64(): String = prefs.getString("pub", null) ?: Crypto.encodePub(ensureLocalKeys())

    fun savePairing(remoteId: String, remotePubB64: String) {
        prefs.edit()
            .putString("remoteId", remoteId)
            .putString("remotePub", remotePubB64)
            .apply()
        cachedKeys = null
    }

    fun clearPairing() {
        prefs.edit().remove("remoteId").remove("remotePub").apply()
        cachedKeys = null
    }

    fun keys(): Crypto.SessionKeys? {
        cachedKeys?.let { return it }
        val remote = prefs.getString("remotePub", null) ?: return null
        val priv = prefs.getString("priv", null) ?: return null
        return try {
            val k = Crypto.sessionKeys(Crypto.decodePriv(priv), Crypto.decodePub(remote))
            cachedKeys = k
            k
        } catch (t: Throwable) {
            null
        }
    }

    // MARK: Sync settings

    /** Subscription id used for replies; -1 means the phone's default SIM. */
    var defaultSim: Int
        get() = prefs.getInt("defaultSim", -1)
        set(v) = prefs.edit().putInt("defaultSim", v).apply()

    var syncSms: Boolean
        get() = prefs.getBoolean("syncSms", true)
        set(v) = prefs.edit().putBoolean("syncSms", v).apply()

    var syncCalls: Boolean
        get() = prefs.getBoolean("syncCalls", true)
        set(v) = prefs.edit().putBoolean("syncCalls", v).apply()

    var syncContacts: Boolean
        get() = prefs.getBoolean("syncContacts", true)
        set(v) = prefs.edit().putBoolean("syncContacts", v).apply()

    /** Last 8 digits, so +98 912… and 0912… count as the same number. */
    fun normalize(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length > 8) digits.takeLast(8) else digits
    }

    fun silentContacts(): Set<String> =
        (prefs.getStringSet("silent", emptySet()) ?: emptySet()).toSet()

    fun setSilent(numbers: Set<String>) {
        val clean = numbers.map { normalize(it) }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putStringSet("silent", clean).apply()
    }

    fun addSilent(number: String) {
        val key = normalize(number)
        if (key.isEmpty()) return
        setSilent(silentContacts() + key)
    }

    fun removeSilent(number: String) {
        setSilent(silentContacts() - normalize(number))
    }

    fun isSilent(number: String): Boolean {
        val key = normalize(number)
        return key.isNotEmpty() && silentContacts().contains(key)
    }
}

private object KeyPairFactory {
    fun rebuild(privB64: String, pubB64: String): KeyPair? = try {
        KeyPair(Crypto.decodePub(pubB64), Crypto.decodePriv(privB64))
    } catch (t: Throwable) {
        null
    }
}
