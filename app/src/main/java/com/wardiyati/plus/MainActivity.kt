package com.wardiyati.plus

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeAlarms.createChannels(this)
        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = true
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                if (uri.scheme == "http" || uri.scheme == "https") {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    return true
                }
                return false
            }
        }
        webView.addJavascriptInterface(WardiyatiBridge(this), "WardiyatiNative")
        setContentView(webView)
        if (savedInstanceState == null) {
            webView.loadUrl("file:///android_asset/index.html")
        } else {
            webView.restoreState(savedInstanceState)
        }
        requestNotificationPermission()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) publishNativeStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::webView.isInitialized) webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    internal fun publishStatusFromBridge() = publishNativeStatus()

    private fun publishNativeStatus() {
        val alarmManager = getSystemService(AlarmManager::class.java)
        val notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val exactAllowed = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()
        val batteryExempt = Build.VERSION.SDK_INT < 23 ||
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val status = JSONObject()
            .put("notifications", notificationsAllowed)
            .put("exactAlarms", exactAllowed)
            .put("batteryExempt", batteryExempt)
            .put("scheduleReady", true)
        webView.post {
            webView.evaluateJavascript(
                "window.onNativeStatus && window.onNativeStatus(${JSONObject.quote(status.toString())})",
                null
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}

class WardiyatiBridge(private val activity: MainActivity) {
    @JavascriptInterface
    fun scheduleEvents(json: String): String = try {
        NativeAlarms.saveAndSchedule(activity, JSONArray(json))
        "scheduled"
    } catch (_: Exception) {
        "error"
    }

    @JavascriptInterface
    fun showNotification(message: String, mode: String) {
        activity.runOnUiThread {
            NativeAlarms.notify(activity, "manual_${System.currentTimeMillis()}", message)
        }
    }

    @JavascriptInterface
    fun openAlarmSettings() {
        activity.runOnUiThread {
            try {
                val alarmManager = activity.getSystemService(AlarmManager::class.java)
                when {
                    Build.VERSION.SDK_INT >= 31 && !alarmManager.canScheduleExactAlarms() -> {
                        activity.startActivity(
                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${activity.packageName}"))
                        )
                    }
                    Build.VERSION.SDK_INT >= 23 &&
                        !activity.getSystemService(PowerManager::class.java)
                            .isIgnoringBatteryOptimizations(activity.packageName) -> {
                        activity.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${activity.packageName}"))
                        )
                    }
                    else -> activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${activity.packageName}"))
                    )
                }
            } catch (_: Exception) {
                activity.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}"))
                )
            }
        }
    }

    @JavascriptInterface
    fun onAppReady() {
        activity.runOnUiThread { activity.publishStatusFromBridge() }
    }
}
