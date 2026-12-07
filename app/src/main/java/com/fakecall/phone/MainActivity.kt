package com.fakecall.phone

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.min
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.OutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var ring: Ringtone? = null
    private var prox: PowerManager.WakeLock? = null
    private var focusReq: AudioFocusRequest? = null
    private var pageReady = false
    private var pendingCall = false
    private var byShortcut = false
    private var ringing = false
    private var lastFire = 0L
    private var contactJson: String? = null
    private var answeredFlag = false
    private var endDelayMs = 0L
    private lateinit var cover: View
    private var pendingFire = false
    private var resumedFlag = false
    private var continueRing = false

    companion object {
        @Volatile var foreground = false
    }
    private var outStream: OutputStream? = null
    private var outUri: Uri? = null

    private val pickFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
            fileCb = null
        }
    private val pickContactLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val uri = r.data?.data
            if (r.resultCode == RESULT_OK && uri != null) Thread { handlePicked(uri) }.start()
        }
    private val askContacts =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { launchPicker() }
    private val askPerms =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        cover = View(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        setContentView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1))
            addView(cover, FrameLayout.LayoutParams(-1, -1))
        })
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val needed = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) askPerms.launch(missing.toTypedArray())

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
        }
        WebView.setWebContentsDebuggingEnabled(true)
        web.setBackgroundColor(0xFF000000.toInt())

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                tryFire()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }

            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Toast.makeText(this@MainActivity, "JS error: " + m.message(), Toast.LENGTH_LONG).show()
                }
                return true
            }

            override fun onShowFileChooser(
                w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams
            ): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    pickFile.launch(p.createIntent())
                    true
                } catch (e: Exception) {
                    fileCb = null
                    false
                }
            }
        }
        web.addJavascriptInterface(Bridge(), "Android")

        val html = try {
            assets.open("index.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            null
        }
        if (html != null) {
            web.loadDataWithBaseURL(
                "https://appassets.androidx.net/assets/index.html", html,
                "text/html", "UTF-8", null
            )
        } else {
            web.loadData(
                "<body style='background:#000;color:#fff;font:18px sans-serif;padding:24px'>" +
                    "index.html is missing from app/src/main/assets/</body>",
                "text/html", "UTF-8"
            )
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun isVolume(k: Int) = k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP

    // While ringing, a volume button silences the ringer (like a normal call).
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((ringing || RingController.ringing) && isVolume(keyCode)) {
            RingController.silence()
            ring?.stop()
            web.evaluateJavascript("window.silenceRing&&window.silenceRing()", null)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if ((ringing || RingController.ringing) && isVolume(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra("fake_call", false) != true) return
        i.removeExtra("fake_call")
        contactJson = i.getStringExtra("contact")
        answeredFlag = i.getBooleanExtra("answered", false)
        continueRing = i.getBooleanExtra("continue_ring", false) && RingController.ringing && !answeredFlag
        if (!continueRing) RingController.stop(this)
        Banner.hide(this)
        val now = SystemClock.elapsedRealtime()
        if (now - lastFire < 3000) return   // ignore duplicate launches
        lastFire = now
        byShortcut = true
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        NotificationManagerCompat.from(this).cancel(1)
        NotificationManagerCompat.from(this).cancel(2)
        showCover()
        pendingFire = true
        tryFire()
    }

    private fun fireCall() {
        val c = contactJson ?: "null"
        web.evaluateJavascript("window.shortcutCall&&window.shortcutCall($c,$answeredFlag,$continueRing)", null)
    }

    private fun tryFire() {
        if (pendingFire && pageReady && resumedFlag) {
            pendingFire = false
            fireCall()
        }
    }

    private fun showCover() {
        cover.visibility = View.VISIBLE
        cover.postDelayed({ if (!pendingFire) hideCover() }, 4000)
    }

    private fun hideCover() {
        cover.visibility = View.GONE
    }

    private fun setEdge(on: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, !on)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.isAppearanceLightStatusBars = false
        c.isAppearanceLightNavigationBars = false
    }

    private fun launchPicker() {
        try {
            pickContactLauncher.launch(
                Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)
            )
        } catch (e: Exception) {
            Toast.makeText(this, "No contacts app found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handlePicked(uri: Uri) {
        var name = ""
        var num = ""
        var photoUri: String? = null
        try {
            contentResolver.query(
                uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_URI), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: ""
                    num = c.getString(1) ?: ""
                    photoUri = c.getString(2)
                }
            }
        } catch (e: Exception) { }
        var data = ""
        val pu = photoUri
        if (pu != null) {
            try {
                contentResolver.openInputStream(Uri.parse(pu))?.use { ins ->
                    val bmp = BitmapFactory.decodeStream(ins)
                    if (bmp != null) {
                        val m = min(bmp.width, bmp.height)
                        val sq = Bitmap.createBitmap(bmp, (bmp.width - m) / 2, (bmp.height - m) / 2, m, m)
                        val sc = Bitmap.createScaledBitmap(sq, 256, 256, true)
                        val bo = ByteArrayOutputStream()
                        sc.compress(Bitmap.CompressFormat.JPEG, 85, bo)
                        data = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
                    }
                }
            } catch (e: Exception) { }
        }
        val js = JSONObject().put("name", name).put("num", num).put("photo", data).toString()
        runOnUiThread {
            web.evaluateJavascript("window.onContactPicked&&window.onContactPicked($js)", null)
        }
    }

    private fun setProximity(on: Boolean) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (on) {
            if (prox == null &&
                pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)
            ) {
                prox = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "phone:prox")
                prox?.acquire(60 * 60 * 1000L)
            }
        } else {
            prox?.let { if (it.isHeld) it.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
            prox = null
        }
    }

    private fun setCallAudio(on: Boolean) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = if (on) AudioManager.MODE_IN_COMMUNICATION else AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        am.isSpeakerphoneOn = false
    }

    private fun setFocus(on: Boolean) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (on) {
            if (focusReq != null) return
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { }
                .build()
            am.requestAudioFocus(req)
            focusReq = req
        } else {
            focusReq?.let { am.abandonAudioFocusRequest(it) }
            focusReq = null
        }
    }

    inner class Bridge {
        // ---- shortcut settings
        @JavascriptInterface
        fun saveShortcut(on: Boolean, btn: String, count: Int, onlyOff: Boolean, delay: Double) {
            getSharedPreferences("sc", MODE_PRIVATE).edit()
                .putBoolean("on", on)
                .putString("btn", btn)
                .putInt("cnt", count)
                .putBoolean("off", onlyOff)
                .putFloat("delay", delay.toFloat())
                .apply()
        }

        @JavascriptInterface
        fun isServiceEnabled(): Boolean {
            val s = Settings.Secure.getString(
                contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return s.contains(packageName) && s.contains("ShortcutService")
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        @JavascriptInterface
        fun openBatterySettings() {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        @JavascriptInterface
        fun hasOverlay(): Boolean = Settings.canDrawOverlays(this@MainActivity)

        @JavascriptInterface
        fun openOverlaySettings() {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }

        @JavascriptInterface
        fun canFullScreen(): Boolean {
            if (Build.VERSION.SDK_INT < 34) return true
            return getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        }

        @JavascriptInterface
        fun openFullScreenSettings() {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))
                    )
                } else {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    )
                }
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun shortcutDebug(): String {
            val sp = getSharedPreferences("sc", MODE_PRIVATE)
            fun f(x: Long) = if (x == 0L) "never"
            else java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(x))
            return "Last volume key seen: " + f(sp.getLong("seenAt", 0)) + " (" +
                sp.getString("seenVia", "-") + "), total " + sp.getInt("seenCnt", 0) +
                ". Last shortcut trigger: " + f(sp.getLong("trigAt", 0))
        }

        @JavascriptInterface
        fun uiReady() {
            runOnUiThread { cover.postDelayed({ hideCover() }, 120) }
        }

        @JavascriptInterface
        fun edge(on: Boolean) {
            runOnUiThread { setEdge(on) }
        }

        @JavascriptInterface
        fun pickContact() {
            runOnUiThread {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED
                ) launchPicker()
                else askContacts.launch(Manifest.permission.READ_CONTACTS)
            }
        }

        @JavascriptInterface
        fun saveData(json: String) {
            CallData.save(this@MainActivity, json)
        }

        @JavascriptInterface
        fun endDelay(ms: Int) {
            endDelayMs = ms.toLong()
        }

        @JavascriptInterface
        fun shareMedia(uri: String, mime: String) {
            try {
                val i = Intent(Intent.ACTION_SEND).setType(mime)
                    .putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }

        // ---- scheduling (works with the app closed and the screen off)
        @JavascriptInterface
        fun scheduleCall(delayMs: Long) {
            CallLauncher.schedule(this@MainActivity, delayMs)
        }

        @JavascriptInterface
        fun cancelCall() {
            CallLauncher.cancel(this@MainActivity)
        }

        // ---- ringing
        @JavascriptInterface
        fun ringStart() {
            runOnUiThread {
                ring?.stop()
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ring = RingtoneManager.getRingtone(this@MainActivity, uri)
                if (Build.VERSION.SDK_INT >= 28) ring?.isLooping = true
                ring?.play()
            }
        }

        @JavascriptInterface
        fun ringStop() {
            runOnUiThread {
                RingController.stop(this@MainActivity)
                ring?.stop()
                ring = null
            }
        }

        @JavascriptInterface
        fun setRinging(on: Boolean) {
            ringing = on
        }

        @JavascriptInterface
        fun focus(on: Boolean) {
            runOnUiThread { setFocus(on) }
        }

        @JavascriptInterface
        fun keepOn(on: Boolean) {
            runOnUiThread {
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        // ---- in-call state
        @JavascriptInterface
        fun callState(active: Boolean, rec: Boolean) {
            runOnUiThread {
                setProximity(active)
                // Voice-call audio mode lowers microphone quality, so skip it while recording.
                if (active) { if (!rec) setCallAudio(true) } else setCallAudio(false)
                if (!active && byShortcut) {
                    byShortcut = false
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    if (Build.VERSION.SDK_INT >= 27) {
                        setShowWhenLocked(false)
                        setTurnScreenOn(false)
                    }
                    val away = Runnable { showCover(); moveTaskToBack(true) }
                    if (endDelayMs > 0) web.postDelayed(away, endDelayMs) else away.run()
                }
            }
        }

        @JavascriptInterface
        fun setSpeaker(on: Boolean) {
            runOnUiThread {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = on
            }
        }

        // ---- saving recordings to the gallery / deleting them
        @JavascriptInterface
        fun fileBegin(name: String, mime: String): Boolean {
            if (Build.VERSION.SDK_INT < 29) return false
            return try {
                val video = mime.startsWith("video")
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC) + "/Phone"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val coll = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                val uri = contentResolver.insert(coll, cv) ?: return false
                outUri = uri
                outStream = contentResolver.openOutputStream(uri)
                outStream != null
            } catch (e: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun fileChunk(b64: String) {
            try { outStream?.write(Base64.decode(b64, Base64.DEFAULT)) } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun fileEnd(): String {
            return try {
                outStream?.flush()
                outStream?.close()
                outStream = null
                val u = outUri ?: return ""
                val cv = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(u, cv, null, null)
                outUri = null
                u.toString()
            } catch (e: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun deleteMedia(uri: String): Boolean {
            return try {
                contentResolver.delete(Uri.parse(uri), null, null) > 0
            } catch (e: Exception) {
                false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        resumedFlag = true
        tryFire()
        if (!byShortcut && !pendingFire) cover.postDelayed({ hideCover() }, 300)
    }

    override fun onPause() {
        foreground = false
        resumedFlag = false
        super.onPause()
    }

    override fun onDestroy() {
        ring?.stop()
        setProximity(false)
        setCallAudio(false)
        setFocus(false)
        web.destroy()
        super.onDestroy()
    }
}
