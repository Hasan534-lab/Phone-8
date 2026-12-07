package com.fakecall.phone

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * Detects the volume-button shortcut while the screen is off.
 * Two detectors are used, whichever the phone delivers:
 *  1) the accessibility key-event filter
 *  2) a silent media session that receives the volume keys while the screen is off
 */
class ShortcutService : AccessibilityService() {

    private var count = 0
    private var last = 0L
    private var session: MediaSession? = null
    private var track: AudioTrack? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> startSession()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> stopSession()
            }
        }
    }

    private fun prefs() = getSharedPreferences("sc", MODE_PRIVATE)

    override fun onServiceConnected() {
        super.onServiceConnected()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (!(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) startSession()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(ev: KeyEvent): Boolean {
        val k = ev.keyCode
        if (k != KeyEvent.KEYCODE_VOLUME_DOWN && k != KeyEvent.KEYCODE_VOLUME_UP) return false
        if (ev.action == KeyEvent.ACTION_DOWN) note("accessibility")
        if (RingController.ringing) {
            if (ev.action == KeyEvent.ACTION_DOWN) RingController.silence()
            return true
        }
        val sp = prefs()
        if (!sp.getBoolean("on", true)) return false
        val screenOff = !(getSystemService(POWER_SERVICE) as PowerManager).isInteractive
        if (sp.getBoolean("off", true) && !screenOff) return false
        if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) registerPress(k)
        return screenOff   // swallow the key while the screen is off
    }

    private fun note(via: String) {
        val sp = prefs()
        sp.edit().putLong("seenAt", System.currentTimeMillis()).putString("seenVia", via)
            .putInt("seenCnt", sp.getInt("seenCnt", 0) + 1).apply()
    }

    private fun registerPress(k: Int) {
        val sp = prefs()
        if (!sp.getBoolean("on", true)) return
        val btn = sp.getString("btn", "down")
        val match = btn == "any" ||
            (btn == "down" && k == KeyEvent.KEYCODE_VOLUME_DOWN) ||
            (btn == "up" && k == KeyEvent.KEYCODE_VOLUME_UP)
        if (!match) return
        val now = SystemClock.uptimeMillis()
        count = if (now - last <= 800) count + 1 else 1
        last = now
        if (count >= sp.getInt("cnt", 2)) {
            count = 0
            sp.edit().putLong("trigAt", System.currentTimeMillis()).apply()
            buzz()
            CallLauncher.schedule(this, (sp.getFloat("delay", 1f) * 1000).toLong())
        }
    }

    private fun buzz() {
        try {
            val v = getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun startSession() {
        if (session != null || !prefs().getBoolean("on", true)) return
        try {
            val s = MediaSession(this, "phone-shortcut")
            s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE)
                    .build()
            )
            s.setPlaybackToRemote(object : VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) {
                    note("media session")
                    if (direction < 0) registerPress(KeyEvent.KEYCODE_VOLUME_DOWN)
                    else if (direction > 0) registerPress(KeyEvent.KEYCODE_VOLUME_UP)
                }
            })
            s.isActive = true
            session = s
            startSilence()
        } catch (e: Exception) {
            session = null
        }
    }

    private fun startSilence() {
        try {
            val rate = 8000
            val bytes = ByteArray(rate * 2)
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(bytes, 0, bytes.size)
            t.setLoopPoints(0, rate, -1)
            t.play()
            track = t
        } catch (e: Exception) { }
    }

    private fun stopSession() {
        try { track?.stop(); track?.release() } catch (e: Exception) { }
        track = null
        try { session?.isActive = false; session?.release() } catch (e: Exception) { }
        session = null
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (e: Exception) { }
        stopSession()
        super.onDestroy()
    }
}
