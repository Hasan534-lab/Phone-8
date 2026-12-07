package com.fakecall.phone

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import org.json.JSONObject

/** Schedules and shows the fake incoming call, also when the app is closed or the screen is off. */
object CallLauncher {
    const val ACTION_DECLINE = "com.fakecall.phone.DECLINE"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun alarmIntent(c: Context): PendingIntent =
        PendingIntent.getBroadcast(c, 7, Intent(c, CallReceiver::class.java), FLAGS)

    fun schedule(c: Context, delayMs: Long) {
        if (delayMs <= 0) {
            launch(c)
            return
        }
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val show = PendingIntent.getActivity(c, 8, Intent(c, MainActivity::class.java), FLAGS)
        am.setAlarmClock(
            AlarmManager.AlarmClockInfo(System.currentTimeMillis() + delayMs, show),
            alarmIntent(c)
        )
    }

    fun cancel(c: Context) {
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmIntent(c))
    }

    fun appIntent(c: Context, contact: JSONObject, answered: Boolean, keepRing: Boolean = false): Intent =
        Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("fake_call", true)
            .putExtra("contact", contact.toString())
            .putExtra("answered", answered)
            .putExtra("continue_ring", keepRing)

    fun openApp(c: Context, contact: JSONObject, answered: Boolean, keepRing: Boolean = false) {
        try { c.startActivity(appIntent(c, contact, answered, keepRing)) } catch (e: Exception) { }
    }

    /** Called when the delay is over. */
    fun launch(c: Context) {
        val info = CallData.pick(c)
        val contact = info.getJSONObject("contact")
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val inUse = pm.isInteractive && !km.isKeyguardLocked

        // Phone in use (other app open): banner on top, ringing and vibrating.
        if (inUse && !MainActivity.foreground) {
            RingController.start(c, info.optInt("ringLimit", 0))
            if (!Banner.show(c, info)) headsUp(c, info)
            return
        }
        // Screen off, locked, or our app is open: full-screen call screen.
        fullScreen(c, contact)
    }

    @Suppress("DEPRECATION")
    private fun fullScreen(c: Context, contact: JSONObject) {
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "phone:wake"
        )
        wl.acquire(8000)
        val i = appIntent(c, contact, false)
        try { c.startActivity(i) } catch (e: Exception) { }
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel("call", "Incoming call", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm.createNotificationChannel(ch)
            val pi = PendingIntent.getActivity(c, 1, i, FLAGS)
            val n = Notification.Builder(c, "call")
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle("Incoming call")
                .setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .build()
            nm.notify(1, n)
        } catch (e: Exception) { }
    }

    /** Fallback when "display over other apps" is not allowed: a call notification with buttons. */
    private fun headsUp(c: Context, info: JSONObject) {
        try {
            val contact = info.getJSONObject("contact")
            val name = contact.optString("name")
            val num = contact.optString("num")
            val region = info.optString("region")
            val nm = c.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel("call_banner", "Incoming call banner", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm.createNotificationChannel(ch)
            val openPi = PendingIntent.getActivity(c, 5, appIntent(c, contact, false, true), FLAGS)
            val answerPi = PendingIntent.getActivity(c, 4, appIntent(c, contact, true), FLAGS)
            val declinePi = PendingIntent.getBroadcast(
                c, 3, Intent(c, CallReceiver::class.java).setAction(ACTION_DECLINE), FLAGS
            )
            fun base(): Notification.Builder {
                val b = Notification.Builder(c, "call_banner")
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle(name)
                    .setContentText((num + " " + region).trim())
                    .setCategory(Notification.CATEGORY_CALL)
                    .setOngoing(true)
                    .setContentIntent(openPi)
                if (Build.VERSION.SDK_INT < 31) b.setSubText("Incoming call")
                return b
            }
            var n: Notification? = null
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    val person = android.app.Person.Builder().setName(name).build()
                    n = base().setFullScreenIntent(openPi, true)
                        .setStyle(Notification.CallStyle.forIncomingCall(person, declinePi, answerPi))
                        .build()
                } catch (e: Exception) { n = null }
            }
            if (n == null) {
                n = base()
                    .addAction(Notification.Action.Builder(
                        Icon.createWithResource(c, android.R.drawable.sym_call_missed), "Decline", declinePi).build())
                    .addAction(Notification.Action.Builder(
                        Icon.createWithResource(c, android.R.drawable.sym_action_call), "Answer", answerPi).build())
                    .build()
            }
            nm.notify(2, n!!)
        } catch (e: Exception) { }
    }
}
