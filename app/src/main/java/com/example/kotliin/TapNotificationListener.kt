package com.example.kotliin

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class TapNotificationListener : NotificationListenerService() {

    private val backendUrl = "http://10.80.244.110:8000/notify"

    private val KEY_AUTO = "auto_check_enabled"
    private val KEY_TRIES = "tries_left"

    private fun autoEnabled(): Boolean =
        getSharedPreferences("prefs", MODE_PRIVATE).getBoolean(KEY_AUTO, false)

    private fun getTries(): Int =
        getSharedPreferences("prefs", MODE_PRIVATE).getInt(KEY_TRIES, 3)

    private fun setTries(v: Int) {
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putInt(KEY_TRIES, v.coerceAtLeast(0)).apply()
    }

    private fun decTryIfPossible(): Boolean {
        val n = getTries()
        return if (n > 0) { setTries(n - 1); true } else false
    }

    override fun onListenerConnected() {
        Log.i("NotiBridge", "Notification listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !autoEnabled()) return

        // Only forward Google Messages (SMS)
        if (sbn.packageName != "com.google.android.apps.messaging") return

        // If no tries left, do not send
        if (getTries() <= 0) {
            Log.i("NotiBridge", "No tries left (public mode) - skipping POST")
            return
        }

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text  = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)

        // ignore noisy background message
        val normalized = (text ?: "").replace("\\s+".toRegex(), " ").trim()
        if (normalized == "Messages is doing work in the background") {
            return
        }

        val linesArr = JSONArray().apply { lines?.forEach { put(it?.toString() ?: "") } }

        val payload = JSONObject().apply {
            put("pkg", sbn.packageName)
            put("title", title)
            put("text", text)
            put("lines", linesArr)
            put("postTime", sbn.postTime)
        }

        Thread {
            try {
                val url = URL(backendUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    doOutput = true
                    connectTimeout = 15_000
                    readTimeout = 15_000
                }
                BufferedOutputStream(conn.outputStream).use { bos ->
                    OutputStreamWriter(bos, Charsets.UTF_8).use { it.write(payload.toString()) }
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    conn.inputStream?.close()
                    // consume a try on success
                    decTryIfPossible()
                    Log.i("NotiBridge", "POST ok ($code). Tries left: ${getTries()}")
                } else {
                    conn.errorStream?.close()
                    Log.e("NotiBridge", "POST err $code")
                }
                conn.disconnect()
            } catch (e: Exception) {
                Log.e("NotiBridge", "POST failed: ${e.message}")
            }
        }.start()
    }
}
