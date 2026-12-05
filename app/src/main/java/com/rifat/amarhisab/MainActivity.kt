package com.rifat.amarhisab

import android.Manifest
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.graphics.BitmapFactory
import android.app.PendingIntent
import android.app.NotificationChannel
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val FILE_CHOOSER_REQ = 1001
    private val NOTIF_PERM_REQ = 1002
    private val GOOGLE_ACCT_REQ = 1004

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        ReminderReceiver.ensureDefaultScheduled(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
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

            webViewClient = WebViewClient()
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

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIF_PERM_REQ)
            }
        }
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
        if (requestCode == GOOGLE_ACCT_REQ && resultCode == RESULT_OK && data != null) {
            val email = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            if (!email.isNullOrBlank() && this::webView.isInitialized) {
                val safe = email.replace("'", "\\'")
                runOnUiThread {
                    webView.evaluateJavascript("window.onGoogleAccountPicked && window.onGoogleAccountPicked('$safe')", null)
                }
            }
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
        fun pickGoogleAccount() {
            runOnUiThread {
                try {
                    val intent = AccountManager.newChooseAccountIntent(
                        null, null, arrayOf("com.google"),
                        "Choose your Gmail account for Amar Hisab",
                        null, null, null
                    )
                    startActivityForResult(intent, GOOGLE_ACCT_REQ)
                } catch (_: Exception) {
                    if (this@MainActivity::webView.isInitialized) {
                        webView.evaluateJavascript("window.onGooglePickerFallback && window.onGooglePickerFallback()", null)
                    }
                }
            }
        }

        @JavascriptInterface
        fun sendGmailEmail(email: String, subject: String, body: String) {
            runOnUiThread {
                try {
                    val uri = Uri.parse(
                        "mailto:${Uri.encode(email)}?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}"
                    )
                    val intent = Intent(Intent.ACTION_SENDTO, uri)
                    startActivity(Intent.createChooser(intent, "Send via Gmail"))
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun saveExcelReport(fileName: String, htmlContent: String): Boolean {
            return try {
                val bytes = ("\uFEFF" + htmlContent).toByteArray(Charsets.UTF_8)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/vnd.ms-excel")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        return true
                    }
                } else {
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                    val out = File(dir, fileName)
                    FileOutputStream(out).use { it.write(bytes) }
                    return true
                }
                false
            } catch (_: Exception) {
                false
            }
        }


        @JavascriptInterface
        fun postWelcomeWebhook(urlStr: String, jsonBody: String) {
            Thread {
                var conn: HttpURLConnection? = null
                try {
                    val url = URL(urlStr)
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 10000
                        readTimeout = 10000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                    conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                } catch (_: Exception) {
                } finally {
                    conn?.disconnect()
                }
            }.start()
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "4.1.0"
            } catch (e: Exception) {
                "4.1.0"
            }
        }


        @JavascriptInterface
        fun showUpdateNotification(version: String, downloadUrl: String) {
            runOnUiThread {
                try {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val chId = "amar_hisab_updates"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val ch = NotificationChannel(chId, "App Updates", NotificationManager.IMPORTANCE_HIGH).apply {
                            description = "Alerts when a new Amar Hisab update is available"
                            enableVibration(true)
                        }
                        nm.createNotificationChannel(ch)
                    }
                    val targetUrl = if (downloadUrl.isNotBlank()) downloadUrl else "https://github.com/rifu4982/Amar-HIsab-App/releases"
                    val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pi = PendingIntent.getActivity(this@MainActivity, 4100, openIntent, piFlags)
                    val largeIco = try {
                        BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
                    } catch (_: Exception) { null }

                    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Notification.Builder(this@MainActivity, chId)
                    } else {
                        @Suppress("DEPRECATION")
                        Notification.Builder(this@MainActivity)
                    }
                    builder
                        .setSmallIcon(R.drawable.ic_notif_hisab)
                        .setContentTitle("🚀 Amar Hisab v$version Update Available!")
                        .setContentText("Tap to download the latest Amar Hisab update.")
                        .setAutoCancel(true)
                        .setContentIntent(pi)
                    if (largeIco != null) builder.setLargeIcon(largeIco)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                        @Suppress("DEPRECATION")
                        builder.setPriority(Notification.PRIORITY_HIGH)
                    }
                    nm.notify(4100, builder.build())
                } catch (_: Exception) {
                }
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
