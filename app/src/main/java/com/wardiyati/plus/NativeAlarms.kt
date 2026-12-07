package com.wardiyati.plus

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor

object NativeAlarms {
    private const val PREF = "native_schedule"
    private const val EVENTS = "events"
    const val CHANNEL = "wardiyati_alerts"
    const val PLAY_CHANNEL = "wardiyati_audio"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "تنبيهات الورديات", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "تنبيهات الوردية والبريك والصلاة"
                // Audio is played by the foreground service. Keep notifications from
                // adding a second, unrelated system sound on top of the alarm.
                setSound(null, null)
                enableVibration(false)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(PLAY_CHANNEL, "صوت التنبيهات", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    /** Syncs the WebView's current schedule with Android without resetting unchanged alarms. */
    @Synchronized
    fun saveAndSchedule(context: Context, events: JSONArray) {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val manager = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val previous = readEvents(prefs.getString(EVENTS, "[]"))
        val oldById = indexById(previous)
        val newById = indexById(events)

        // Cancel alarms removed from the page (e.g. a disabled alert or ended break).
        for ((id, oldItem) in oldById) {
            if (!newById.containsKey(id)) manager.cancel(pendingIntent(context, oldItem))
        }

        val effective = JSONArray()
        for ((id, requested) in newById) {
            val old = oldById[id]
            val oldAt = old?.optLong("at", 0L) ?: 0L
            val requestedAt = requested.optLong("at", 0L)
            // The page recomputes this one stable ID every minute. Keep Android's
            // already-booked occurrence until it fires, or it would move forever.
            val keepPendingSalawat = id == "salawat_recurring" && old != null && oldAt > now + 1_000L
            val selected = if (keepPendingSalawat) old!! else requested
            val selectedAt = selected.optLong("at", 0L)
            if (selectedAt > now) effective.put(selected)

            val unchanged = old != null && oldAt == requestedAt && old.toString() == requested.toString() && oldAt > now + 1_000L
            if (!keepPendingSalawat && !unchanged) {
                if (old != null) manager.cancel(pendingIntent(context, old))
                scheduleOne(context, manager, selected)
            }
        }
        prefs.edit().putString(EVENTS, effective.toString()).commit()
    }

    /** AlarmManager clears alarms on reboot; never assume a saved PendingIntent is still armed. */
    @Synchronized
    fun restoreSavedSchedule(context: Context, recalculateWallClock: Boolean = false) {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val manager = context.getSystemService(AlarmManager::class.java)
        val saved = readEvents(prefs.getString(EVENTS, "[]"))
        val restored = JSONArray()
        val now = System.currentTimeMillis()
        for (i in 0 until saved.length()) {
            var item = saved.optJSONObject(i) ?: continue
            if (recalculateWallClock) item = applyWallClock(item)
            if (item.optLong("at", 0L) <= now) {
                if (item.optLong("repeatMs", 0L) > 0L) item = nextOccurrence(item, now) ?: continue
                else continue
            }
            restored.put(item)
            scheduleOne(context, manager, item)
        }
        prefs.edit().putString(EVENTS, restored.toString()).commit()
    }

    private fun readEvents(raw: String?): JSONArray = try { JSONArray(raw ?: "[]") } catch (_: Exception) { JSONArray() }

    private fun indexById(array: JSONArray): LinkedHashMap<String, JSONObject> {
        val result = linkedMapOf<String, JSONObject>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isNotBlank()) result[id] = item
        }
        return result
    }

    private fun pendingIntent(context: Context, item: JSONObject): PendingIntent {
        val id = item.optString("id", "event")
        val intent = Intent(context, AlarmReceiver::class.java)
            .setData(Uri.parse("wardiyati://alarm/${Uri.encode(id)}"))
            .putExtra("event", item.toString())
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context, 991, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleOne(context: Context, manager: AlarmManager, item: JSONObject) {
        val triggerAt = item.optLong("at", 0L)
        if (triggerAt <= System.currentTimeMillis()) return
        val operation = pendingIntent(context, item)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            } else {
                // AlarmClock alarms are exact and are not throttled like a large batch
                // of setExactAndAllowWhileIdle alarms during Doze.
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showPendingIntent(context)), operation)
            }
        } catch (_: SecurityException) {
            try { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation) } catch (_: Exception) { }
        } catch (_: Exception) {
            try { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation) } catch (_: Exception) { }
        }
    }

    fun rescheduleRepeat(context: Context, item: JSONObject) {
        val next = nextOccurrence(item, System.currentTimeMillis()) ?: return
        persistRecurringEvent(context, next)
        scheduleOne(context, context.getSystemService(AlarmManager::class.java), next)
    }

    /** Calculate from the previous occurrence, preserving the configured hourly rhythm. */
    private fun nextOccurrence(item: JSONObject, now: Long): JSONObject? {
        val repeatMs = item.optLong("repeatMs", 0L)
        if (repeatMs <= 0L) return null
        val next = JSONObject(item.toString())
        val windows = item.optJSONArray("windows")
        var nextAt: Long
        if (windows == null) {
            val previousAt = item.optLong("at", now)
            val steps = maxOf(1L, floor((now - previousAt).coerceAtLeast(0L).toDouble() / repeatMs).toLong() + 1L)
            nextAt = previousAt + steps * repeatMs
        } else {
            var index = item.optInt("windowIndex", 0).coerceAtLeast(0)
            var found = false
            nextAt = 0L
            while (index < windows.length()) {
                val window = windows.optJSONObject(index)
                if (window == null) { index++; continue }
                val start = window.optLong("start")
                val end = window.optLong("end")
                val base = maxOf(now, start - 1L)
                val candidate = if (base < start) start else start + ((base - start) / repeatMs + 1L) * repeatMs
                if (candidate < end) {
                    nextAt = candidate
                    found = true
                    break
                }
                index++
            }
            if (!found) return null
            next.put("windowIndex", index)
        }
        if (nextAt <= now) nextAt = now + repeatMs
        next.put("at", nextAt)
        return next
    }

    private fun persistRecurringEvent(context: Context, next: JSONObject) {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val old = readEvents(prefs.getString(EVENTS, "[]"))
        val updated = JSONArray()
        var replaced = false
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("id") == next.optString("id")) {
                updated.put(next)
                replaced = true
            } else updated.put(item)
        }
        if (!replaced) updated.put(next)
        prefs.edit().putString(EVENTS, updated.toString()).commit()
    }

    private fun applyWallClock(item: JSONObject): JSONObject {
        val wall = item.optJSONObject("wall") ?: return item
        return try {
            val calendar = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.YEAR, wall.optInt("y"))
                set(java.util.Calendar.MONTH, wall.optInt("mo"))
                set(java.util.Calendar.DAY_OF_MONTH, wall.optInt("day"))
                set(java.util.Calendar.HOUR_OF_DAY, wall.optInt("h"))
                set(java.util.Calendar.MINUTE, wall.optInt("mi"))
                set(java.util.Calendar.SECOND, wall.optInt("sec"))
                set(java.util.Calendar.MILLISECOND, wall.optInt("ms"))
            }
            JSONObject(item.toString()).put("at", calendar.timeInMillis)
        } catch (_: Exception) { item }
    }

    fun wasAlreadyDelivered(context: Context, item: JSONObject): Boolean {
        val id = item.optString("id")
        val at = item.optLong("at", 0L)
        val prefs = context.getSharedPreferences("delivered_alarms", Context.MODE_PRIVATE)
        val key = "last_${id.hashCode()}"
        if (prefs.getLong(key, Long.MIN_VALUE) == at) return true
        prefs.edit().putLong(key, at).apply()
        return false
    }

    fun notify(context: Context, id: String, message: String, kind: String = "normal") {
        createChannels(context)
        val notificationId = when {
            kind == "salawat" -> 7301
            kind == "adhan" -> 7302
            id.startsWith("break") -> 7303
            kind == "prePrayer" -> 7304
            id.startsWith("shift") -> 7305
            else -> id.hashCode()
        }
        val stopIntent = Intent(context, StopReceiver::class.java).putExtra("notification_id", notificationId)
        val stopPending = PendingIntent.getBroadcast(
            context, notificationId, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("الورديات بلس")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .addAction(android.R.drawable.ic_media_pause, "إيقاف الرنين", stopPending)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(notificationId, notification)
    }
}
