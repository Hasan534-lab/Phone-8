package com.fakecall.phone

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == CallLauncher.ACTION_DECLINE) {
            RingController.stop(context)
            Banner.hide(context)
            context.getSystemService(NotificationManager::class.java).cancel(2)
        } else {
            CallLauncher.launch(context)
        }
    }
}
