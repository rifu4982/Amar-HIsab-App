package com.rifat.amarhisab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    companion object {
        @Volatile
        private var activeRef: WeakReference<MainActivity>? = null

        fun deliverLiveMfsEvent(sender: String, body: String, source: String): Boolean {
            val act = activeRef?.get() ?: return false
            if (act.isFinishing || act.isDestroyed) return false
            return act.pushLiveMfsToWebView(sender, body, source)
        }
    }

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pageReady = false
    private val FILE_CHOOSER_REQ = 1001
    private val NOTIF_PERM_REQ = 1002
    private val SMS_PERM_REQ = 1003

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeRef = WeakReference(this)

        requestNotificationPermissionIfNeeded()
        ReminderReceiver.ensureDefaultScheduled(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                cacheMode = WebSettings.LOAD_DEFAULT
                builtInZoomControls = false
                displayZoomControls = false
                setSupportZoom(false)
                useWideViewPort = true
                loadWithOverviewMode = true
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    flushPendingMfsEvents()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    return try {
                        startActivityForResult(Intent.createChooser(intent, "Select Background Photo"), FILE_CHOOSER_REQ)
                        true
                    } catch (e: Exception) {
                        filePathCallback = null
                        false
                    }
                }
            }

            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }

        setContentView(webView)
    }

    override fun onResume() {
        super.onResume()
        activeRef = WeakReference(this)
        if (pageReady) {
            flushPendingMfsEvents()
        }
    }

    private fun pushLiveMfsToWebView(sender: String, body: String, source: String): Boolean {
        if (!pageReady || !this::webView.isInitialized) return false
        return try {
            val payload = JSONObject().apply {
                put("sender", sender)
                put("body", body)
                put("source", source)
            }.toString()
            val b64 = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            runOnUiThread {
                if (this::webView.isInitialized) {
                    webView.evaluateJavascript("window.onIncomingMfsLiveB64 && window.onIncomingMfsLiveB64('$b64')", null)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun flushPendingMfsEvents() {
        val b64 = MfsEventStore.drainPendingBase64(this) ?: return
        runOnUiThread {
            if (this::webView.isInitialized) {
                webView.evaluateJavascript("window.onIncomingMfsBatch && window.onIncomingMfsBatch('$b64')", null)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIF_PERM_REQ)
            }
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
            flat.contains(packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun hasSmsPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER_REQ) {
            val result = if (resultCode == RESULT_OK && data?.data != null) {
                arrayOf(data.data!!)
            } else {
                null
            }
            filePathCallback?.onReceiveValue(result)
            filePathCallback = null
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (this::webView.isInitialized) {
            webView.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : 'exit'") { res ->
                if (res == null || !res.contains("handled")) {
                    runOnUiThread { super.onBackPressed() }
                }
            }
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        activeRef = null
        if (this::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun shareText(title: String, text: String) {
            runOnUiThread {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, title)
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(intent, title))
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "4.0.0"
            } catch (e: Exception) {
                "4.0.0"
            }
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            runOnUiThread {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun getMfsPermissionStatus(): String {
            val smsOk = hasSmsPermission()
            val notifOk = isNotificationListenerEnabled()
            return "{\"smsOk\":$smsOk,\"notifOk\":$notifOk}"
        }

        @JavascriptInterface
        fun requestSmsPermission() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !hasSmsPermission()) {
                    requestPermissions(
                        arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS),
                        SMS_PERM_REQ
                    )
                }
            }
        }

        @JavascriptInterface
        fun openNotifListenerSettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    } catch (_: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun openAppDetailsSettings() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun scheduleReminder(
            enabled: Boolean,
            startTime: String,
            intervalHours: Int,
            quietNight: Boolean,
            customTimesCsv: String,
            message: String,
            soundId: String
        ): String {
            if (enabled) {
                runOnUiThread { requestNotificationPermissionIfNeeded() }
            }
            return ReminderReceiver.saveConfigAndSchedule(
                context = this@MainActivity,
                enabled = enabled,
                startTime = startTime,
                intervalHours = intervalHours,
                quietNight = quietNight,
                customTimesCsv = customTimesCsv,
                message = message,
                soundId = soundId
            )
        }

        @JavascriptInterface
        fun getNotifStatus(): String {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                nm.areNotificationsEnabled()
            } else true
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val exactOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.canScheduleExactAlarms()
            } else true
            val nextText = ReminderReceiver.getNextAlarmDisplay(this@MainActivity).replace("\"", "'")
            return "{\"notifOk\":$notifOk,\"exactOk\":$exactOk,\"nextText\":\"$nextText\"}"
        }

        @JavascriptInterface
        fun openNotifSettings() {
            runOnUiThread {
                try {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        }
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun sendTestNotification(message: String, soundId: String) {
            runOnUiThread {
                requestNotificationPermissionIfNeeded()
                ReminderReceiver.showNotification(this@MainActivity, message, soundId)
            }
        }

        @JavascriptInterface
        fun fetchLatestRelease(callbackName: String) {
            Thread {
                var conn: HttpURLConnection? = null
                try {
                    val url = URL("https://api.github.com/repos/rifu4982/Amar-HIsab-App/releases/latest")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("User-Agent", "AmarHisab-Android")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                    val b64 = Base64.encodeToString(body.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    val ok = code in 200..299
                    runOnUiThread {
                        if (this@MainActivity::webView.isInitialized) {
                            webView.evaluateJavascript("window['$callbackName'] && window['$callbackName']($ok, '$b64')", null)
                        }
                    }
                } catch (e: Exception) {
                    val errB64 = Base64.encodeToString((e.message ?: "network_error").toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    runOnUiThread {
                        if (this@MainActivity::webView.isInitialized) {
                            webView.evaluateJavascript("window['$callbackName'] && window['$callbackName'](false, '$errB64')", null)
                        }
                    }
                } finally {
                    conn?.disconnect()
                }
            }.start()
        }
    }
}
