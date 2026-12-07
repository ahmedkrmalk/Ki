package com.wardiyati.plus

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

class AlarmAudioService : Service() {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val stopTask = Runnable { stopSelf() }
    private val foregroundId = 8821

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val kind = intent?.getStringExtra("kind") ?: "normal"
        val mode = intent?.getStringExtra("mode") ?: "both"
        val title = intent?.getStringExtra("title") ?: "تنبيه من الورديات بلس"

        val stopIntent = Intent(this, StopReceiver::class.java).putExtra("notification_id", foregroundId)
        val stopPending = PendingIntent.getBroadcast(
            this, foregroundId, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, NativeAlarms.PLAY_CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("الورديات بلس")
            .setContentText(title)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "إيقاف", stopPending)
            .build()

        startForeground(foregroundId, notification)
        handler.removeCallbacks(stopTask)
        releasePlayer()

        if (mode == "both" || mode == "sound") startAlarmSound(kind)
        if (mode == "both" || mode == "vibrate") startVibration()

        handler.postDelayed(stopTask, 120_000L)
        return START_NOT_STICKY
    }

    private fun startAlarmSound(kind: String) {
        try {
            val rawId = when (kind) {
                "adhan" -> R.raw.adhan
                "salawat" -> R.raw.salawat
                else -> 0
            }
            val uri = if (rawId != 0) {
                Uri.parse("android.resource://$packageName/$rawId")
            } else {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            player = MediaPlayer.create(this, uri, null, attributes, 0)
            // Keep the CPU awake while the alarm is audibly playing, including with the screen off.
            player?.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            player?.isLooping = kind == "normal" || kind == "salawat"
            player?.start()
        } catch (_: Exception) {
            releasePlayer()
        }
    }

    private fun startVibration() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            val pattern = longArrayOf(0, 350, 180, 350, 250, 500)
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        } catch (_: Exception) {
            // Vibration is optional on devices without a vibrator.
        }
    }

    private fun releasePlayer() {
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(stopTask)
        releasePlayer()
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java).cancel()
            }
        } catch (_: Exception) { }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        getSystemService(NotificationManager::class.java).cancel(foregroundId)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
