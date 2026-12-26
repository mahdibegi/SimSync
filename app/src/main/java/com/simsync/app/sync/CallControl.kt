package com.simsync.app.sync

import android.content.Context
import android.media.AudioManager
import android.telephony.TelephonyManager

/**
 * Remote control of a call that stays on the Android phone. The iPhone acts as
 * the call console: it answers, ends, mutes and switches the speaker, while the
 * voice itself stays on the Android handset (SIM, telephony and call audio all
 * remain on Android, which is what stock Android allows).
 */
object CallControl {

    private fun audio(ctx: Context): AudioManager? = ctx.getSystemService(AudioManager::class.java)

    /** Puts the handset on speaker so the person holding the iPhone can talk into the Android phone. */
    fun setSpeaker(ctx: Context, on: Boolean): Boolean {
        return try {
            val am = audio(ctx) ?: return false
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = on
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun speakerOn(ctx: Context): Boolean = try {
        @Suppress("DEPRECATION")
        audio(ctx)?.isSpeakerphoneOn == true
    } catch (_: Throwable) {
        false
    }

    fun setMute(ctx: Context, muted: Boolean): Boolean {
        return try {
            val am = audio(ctx) ?: return false
            @Suppress("DEPRECATION")
            am.isMicrophoneMute = muted
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isMuted(ctx: Context): Boolean = try {
        @Suppress("DEPRECATION")
        audio(ctx)?.isMicrophoneMute == true
    } catch (_: Throwable) {
        false
    }

    /** Accepts the ringing call through the hidden telephony API. Many OEMs implement it; some do not. */
    fun answer(ctx: Context): Boolean {
        return try {
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            val method = tm.javaClass.getDeclaredMethod("answerRingingCall")
            method.isAccessible = true
            method.invoke(tm)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun hangup(ctx: Context): Boolean {
        return try {
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            val method = tm.javaClass.getDeclaredMethod("endCall")
            method.isAccessible = true
            method.invoke(tm)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
