package com.rifat.amarhisab

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import java.util.Calendar

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return

        val quietNight = prefs.getBoolean(KEY_QUIET_NIGHT, true)
        val nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val inQuiet = quietNight && (nowHour >= 23 || nowHour < 8)

        if (!inQuiet) {
            val msg = prefs.getString(KEY_MESSAGE, DEFAULT_MSG) ?: DEFAULT_MSG
            val soundId = prefs.getString(KEY_SOUND, "tone_coin") ?: "tone_coin"
            showNotification(context, msg, soundId)
        }

        // Schedule the next repeating reminder (+intervalHours)
        scheduleNextAlarm(context)
    }

    companion object {
        private const val PREFS_NAME = "amar_hisab_rem_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_START_TIME = "start_time"
        private const val KEY_INTERVAL_HOURS = "interval_hours"
        private const val KEY_QUIET_NIGHT = "quiet_night"
        private const val KEY_MESSAGE = "message"
        private const val KEY_SOUND = "sound"
        private const val DEFAULT_MSG = "Ajker hishab lekha hoyeche to ??"
        private const val REQ_CODE = 7701
        private const val NOTIF_ID = 7702

        fun saveConfigAndSchedule(
            context: Context,
            enabled: Boolean,
            startTime: String,
            intervalHours: Int,
            quietNight: Boolean,
            message: String,
            soundId: String
        ) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putString(KEY_START_TIME, startTime)
                .putInt(KEY_INTERVAL_HOURS, intervalHours.coerceIn(1, 24))
                .putBoolean(KEY_QUIET_NIGHT, quietNight)
                .putString(KEY_MESSAGE, message.ifBlank { DEFAULT_MSG })
                .putString(KEY_SOUND, soundId.ifBlank { "tone_coin" })
                .apply()

            if (enabled) {
                scheduleNextAlarm(context)
            } else {
                cancelAlarm(context)
            }
        }

        fun ensureDefaultScheduled(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.contains(KEY_ENABLED)) {
                saveConfigAndSchedule(
                    context = context,
                    enabled = true,
                    startTime = "10:00",
                    intervalHours = 5,
                    quietNight = true,
                    message = DEFAULT_MSG,
                    soundId = "tone_coin"
                )
            } else if (prefs.getBoolean(KEY_ENABLED, false)) {
                scheduleNextAlarm(context)
            }
        }

        fun cancelAlarm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(buildPendingIntent(context))
        }

        fun scheduleNextAlarm(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return

            val startStr = prefs.getString(KEY_START_TIME, "10:00") ?: "10:00"
            val parts = startStr.split(":")
            val startH = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 10
            val startM = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            val intervalH = prefs.getInt(KEY_INTERVAL_HOURS, 5).coerceIn(1, 24)
            val quietNight = prefs.getBoolean(KEY_QUIET_NIGHT, true)

            val now = System.currentTimeMillis()
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, startH)
                set(Calendar.MINUTE, startM)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            // Advance from today's daily start time in steps of intervalH until in the future (and outside quiet night)
            var guard = 0
            while ((cal.timeInMillis <= now + 30_000L || (quietNight && isQuietHour(cal.get(Calendar.HOUR_OF_DAY)))) && guard < 48) {
                cal.add(Calendar.HOUR_OF_DAY, intervalH)
                guard++
            }

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = buildPendingIntent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            }
        }

        private fun isQuietHour(hour24: Int): Boolean = hour24 >= 23 || hour24 < 8

        private fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, ReminderReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            return PendingIntent.getBroadcast(context, REQ_CODE, intent, flags)
        }

        private fun getSoundUri(context: Context, soundId: String): Uri {
            val resId = when (soundId) {
                "tone_coin" -> R.raw.tone_coin
                "tone_soft_bell" -> R.raw.tone_soft_bell
                "tone_pop_marimba" -> R.raw.tone_pop_marimba
                "tone_zen_drop" -> R.raw.tone_zen_drop
                else -> 0
            }
            return if (resId != 0) {
                Uri.parse("android.resource://${context.packageName}/$resId")
            } else {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }
        }

        fun showNotification(context: Context, message: String, soundId: String) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "amar_hisab_rem_$soundId"
            val soundUri = getSoundUri(context, soundId)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (nm.getNotificationChannel(channelId) == null) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val ch = NotificationChannel(
                        channelId,
                        "Hisab Reminder ($soundId)",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Daily Amar Hisab expense reminders"
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 180, 90, 180)
                        setSound(soundUri, attrs)
                    }
                    nm.createNotificationChannel(ch)
                }
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val openPi = PendingIntent.getActivity(context, 7703, openIntent, openFlags)

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, channelId)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setSound(soundUri)
                    .setVibrate(longArrayOf(0, 180, 90, 180))
            }

            val notif = builder
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Amar Hisab")
                .setContentText(message.ifBlank { DEFAULT_MSG })
                .setStyle(Notification.BigTextStyle().bigText(message.ifBlank { DEFAULT_MSG }))
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build()

            nm.notify(NOTIF_ID, notif)
        }
    }
}
