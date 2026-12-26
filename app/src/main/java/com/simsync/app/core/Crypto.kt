package com.simsync.app.core

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption between the paired phones.
 * ECDH (P-256) + HKDF-SHA256 -> two AES-256-GCM keys, one per direction.
 * Keys never leave the two devices.
 */
object Crypto {
    class SessionKeys(val keyOut: ByteArray, val keyIn: ByteArray)

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    fun encodePub(kp: KeyPair): String =
        Base64.encodeToString((kp.public as ECPublicKey).encoded, Base64.NO_WRAP)

    fun encodePriv(kp: KeyPair): String =
        Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)

    fun decodePub(b64: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))

    fun decodePriv(b64: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))

    fun sessionKeys(localPriv: PrivateKey, remotePub: PublicKey): SessionKeys {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localPriv)
        ka.doPhase(remotePub, true)
        val secret = ka.generateSecret()
        val salt = "simsync-salt-v1".toByteArray()
        return SessionKeys(
            hkdf(secret, salt, "simsync a2i".toByteArray(), 32),
            hkdf(secret, salt, "simsync i2a".toByteArray(), 32)
        )
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < len) {
            mac.update(t)
            mac.update(info)
            mac.update(byteArrayOf(i.toByte()))
            t = mac.doFinal()
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(len)
    }

    /** Returns nonce(12) || ciphertext || tag(16). */
    fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return nonce + c.doFinal(plain)
    }

    fun decrypt(key: ByteArray, data: ByteArray): ByteArray {
        if (data.size < 28) throw IllegalArgumentException("short frame")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return c.doFinal(data, 12, data.size - 12)
    }
}
