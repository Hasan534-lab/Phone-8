package com.fakecall.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/** Rings and vibrates natively while the banner is shown (the app itself may not be open). */
object RingController {
    @Volatile var ringing = false
    private var ring: Ringtone? = null
    private var focus: AudioFocusRequest? = null
    private val h = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null

    fun start(c: Context, limitSec: Int) {
        if (ringing) return
        ringing = true
        val app = c.applicationContext
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
            am.requestAudioFocus(req)
            focus = req
        } catch (e: Exception) { }
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ring = RingtoneManager.getRingtone(app, uri)
            if (Build.VERSION.SDK_INT >= 28) ring?.isLooping = true
            ring?.play()
        } catch (e: Exception) { }
        try {
            val v = app.getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        } catch (e: Exception) { }
        timeout?.let { h.removeCallbacks(it) }
        if (limitSec > 0) {
            val r = Runnable {
                stop(app)
                Banner.hide(app)
            }
            timeout = r
            h.postDelayed(r, limitSec * 1000L)
        }
    }

    /** Volume button: silence the sound but keep the call. */
    fun silence() {
        try { ring?.stop() } catch (e: Exception) { }
    }

    fun stop(c: Context) {
        val app = c.applicationContext
        ringing = false
        timeout?.let { h.removeCallbacks(it) }
        timeout = null
        try { ring?.stop() } catch (e: Exception) { }
        ring = null
        try { app.getSystemService(Vibrator::class.java).cancel() } catch (e: Exception) { }
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            focus?.let { am.abandonAudioFocusRequest(it) }
        } catch (e: Exception) { }
        focus = null
    }
}
