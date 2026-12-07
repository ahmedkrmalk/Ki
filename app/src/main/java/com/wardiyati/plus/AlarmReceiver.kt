package com.wardiyati.plus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.app.NotificationManager
import org.json.JSONObject

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val raw = intent.getStringExtra("event") ?: return
        val event = try { JSONObject(raw) } catch (_: Exception) { return }
        val id = event.optString("id", System.currentTimeMillis().toString())
        val kind = event.optString("kind", "normal")
        val mode = event.optString("mode", "both")
        val title = event.optString("title", "تنبيه من الورديات بلس")

        // AlarmManager can redeliver after process/device timing races. Ignore
        // a second delivery of the same scheduled timestamp.
        if (NativeAlarms.wasAlreadyDelivered(context, event)) return

        NativeAlarms.notify(context, id, title, kind)
        if (mode != "notify") {
            val serviceIntent = Intent(context, AlarmAudioService::class.java)
                .putExtra("kind", kind)
                .putExtra("mode", mode)
                .putExtra("title", title)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(serviceIntent)
                else context.startService(serviceIntent)
            } catch (_: Exception) { }
        }
        NativeAlarms.rescheduleRepeat(context, event)
    }
}

class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.stopService(Intent(context, AlarmAudioService::class.java))
        val notificationId = intent.getIntExtra("notification_id", -1)
        if (notificationId >= 0) {
            context.getSystemService(NotificationManager::class.java).cancel(notificationId)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val wallClockChanged = action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED
        try {
            NativeAlarms.restoreSavedSchedule(context, recalculateWallClock = wallClockChanged)
        } catch (_: Exception) { }
    }
}
