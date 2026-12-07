package com.fakecall.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject

/** The incoming-call banner drawn over other apps (Huawei or Samsung look). */
object Banner {
    private var view: WebView? = null
    private val h = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun show(c: Context, info: JSONObject): Boolean {
        if (!Settings.canDrawOverlays(c)) return false
        return try {
            hide(c)
            val app = c.applicationContext
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = app.resources.displayMetrics
            val sam = info.optString("theme") == "samsung"
            val hPx = (dm.widthPixels * (if (sam) 0.50f else 0.395f)).toInt()
            val wv = WebView(app)
            wv.setBackgroundColor(0)
            wv.settings.javaScriptEnabled = true
            wv.addJavascriptInterface(Bridge(app, info), "NB")
            val html = app.assets.open("banner.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .replace("/*DATA*/null", info.toString().replace("</", "<\\/"))
            wv.loadDataWithBaseURL("https://appassets.androidx.net/", html, "text/html", "UTF-8", null)
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, hPx, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP
            lp.y = statusBarHeight(app)
            wm.addView(wv, lp)
            view = wv
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun statusBarHeight(c: Context): Int {
        val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) c.resources.getDimensionPixelSize(id) else 0
    }

    fun hide(c: Context) {
        val v = view ?: return
        view = null
        try {
            val wm = c.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(v)
        } catch (e: Exception) { }
        try { v.destroy() } catch (e: Exception) { }
    }

    class Bridge(val c: Context, val info: JSONObject) {
        @JavascriptInterface
        fun answer() {
            h.post {
                RingController.stop(c)
                hide(c)
                CallLauncher.openApp(c, info.getJSONObject("contact"), true)
            }
        }

        @JavascriptInterface
        fun open() {
            h.post {
                hide(c)
                CallLauncher.openApp(c, info.getJSONObject("contact"), false, true)
            }
        }

        @JavascriptInterface
        fun decline() {
            h.post {
                RingController.stop(c)
                hide(c)
            }
        }
    }
}
