package com.fakecall.phone

import android.app.Activity
import android.os.Bundle

/** Target of the phone's own accessibility shortcut (hold both volume buttons). Starts the call and closes. */
class ShortcutTargetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = getSharedPreferences("sc", MODE_PRIVATE)
        sp.edit().putLong("trigAt", System.currentTimeMillis()).apply()
        CallLauncher.schedule(this, (sp.getFloat("delay", 1f) * 1000).toLong())
        finish()
    }
}
