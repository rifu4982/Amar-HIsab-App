package com.rifat.amarhisab

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = try {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AmarHisab:ReminderWakeLock").apply {
                acquire(5000L)
            }
        } catch (_: Exception) {
            null
        }

        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return

            val msg = prefs.getString(KEY_MESSAGE, DEFAULT_MSG) ?: DEFAULT_MSG
            val soundId = prefs.getString(KEY_SOUND, "tone_coin") ?: "tone_coin"
            showNotification(context, msg, soundId)

            // Immediately schedule the next exact alarm slot
            scheduleNextAlarm(context)
        } finally {
            try {
                if (wl != null && wl.isHeld) wl.release()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "amar_hisab_rem_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_START_TIME = "start_time"
        private const val KEY_INTERVAL_HOURS = "interval_hours"
        private const val KEY_QUIET_NIGHT = "quiet_night"
        private const val KEY_CUSTOM_TIMES = "custom_times"
        private const val KEY_MESSAGE = "message"
        private const val KEY_SOUND = "sound"
        private const val KEY_NEXT_TRIGGER_MS = "next_trigger_ms"
        private const val DEFAULT_MSG = "Ajker hishab lekha hoyeche to ??"
        private const val REQ_CODE = 7701
        private const val SHOW_REQ_CODE = 7704
        private const val NOTIF_ID = 7702

        fun saveConfigAndSchedule(
            context: Context,
            enabled: Boolean,
            startTime: String,
            intervalHours: Int,
            quietNight: Boolean,
            customTimesCsv: String,
            message: String,
            soundId: String
        ): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putString(KEY_START_TIME, startTime.ifBlank { "10:00" })
                .putInt(KEY_INTERVAL_HOURS, intervalHours.coerceIn(0, 24))
                .putBoolean(KEY_QUIET_NIGHT, quietNight)
                .putString(KEY_CUSTOM_TIMES, customTimesCsv.trim())
                .putString(KEY_MESSAGE, message.ifBlank { DEFAULT_MSG })
                .putString(KEY_SOUND, soundId.ifBlank { "tone_coin" })
                .apply()

            return if (enabled) {
                scheduleNextAlarm(context)
            } else {
                cancelAlarm(context)
                "OFF"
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
                    customTimesCsv = "",
                    message = DEFAULT_MSG,
                    soundId = "tone_coin"
                )
            } else if (prefs.getBoolean(KEY_ENABLED, false)) {
                scheduleNextAlarm(context)
            }
        }

        fun getNextAlarmDisplay(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return "OFF"
            val ms = prefs.getLong(KEY_NEXT_TRIGGER_MS, 0L)
            if (ms <= System.currentTimeMillis()) {
                return scheduleNextAlarm(context)
            }
            return formatTriggerTime(ms)
        }

        fun cancelAlarm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(buildPendingIntent(context))
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putLong(KEY_NEXT_TRIGGER_MS, 0L).apply()
        }

        fun scheduleNextAlarm(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_ENABLED, false)) return "OFF"

            val startStr = prefs.getString(KEY_START_TIME, "10:00") ?: "10:00"
            val intervalH = prefs.getInt(KEY_INTERVAL_HOURS, 5).coerceIn(0, 24)
            val quietNight = prefs.getBoolean(KEY_QUIET_NIGHT, true)
            val customCsv = prefs.getString(KEY_CUSTOM_TIMES, "") ?: ""

            val now = System.currentTimeMillis()
            val candidates = mutableListOf<Long>()

            // 1. Collect upcoming repeating slots (from startTime every intervalH hours)
            if (intervalH > 0) {
                val (startH, startM) = parseHourMin(startStr, 10, 0)
                val base = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, startH)
                    set(Calendar.MINUTE, startM)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                // Check from yesterday to tomorrow+1 so we never miss a wrap-around slot
                base.add(Calendar.DAY_OF_YEAR, -1)
                var guard = 0
                while (guard < 72) {
                    val t = base.timeInMillis
                    val h = base.get(Calendar.HOUR_OF_DAY)
                    if (t > now + 1500L && (!quietNight || !isQuietHour(h))) {
                        candidates.add(t)
                        break
                    }
                    base.add(Calendar.HOUR_OF_DAY, intervalH)
                    guard++
                }
            }

            // 2. Collect ALL custom exact times (always honored at exact chosen time, today or tomorrow)
            customCsv.split(",")
                .map { it.trim() }
                .filter { it.contains(":") }
                .forEach { slot ->
                    val (ch, cm) = parseHourMin(slot, -1, -1)
                    if (ch in 0..23 && cm in 0..59) {
                        val c = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, ch)
                            set(Calendar.MINUTE, cm)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        if (c.timeInMillis <= now + 1500L) {
                            c.add(Calendar.DAY_OF_YEAR, 1)
                        }
                        candidates.add(c.timeInMillis)
                    }
                }

            val nextMs = candidates.minOrNull() ?: return "No time set"

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = buildPendingIntent(context)
            am.cancel(pi)

            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.canScheduleExactAlarms()
            } else {
                true
            }

            try {
                if (canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    // setAlarmClock fires at the EXACT second even in Doze mode and Xiaomi/HyperOS battery saver!
                    val showIntent = Intent(context, MainActivity::class.java)
                    val showFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                    val showPi = PendingIntent.getActivity(context, SHOW_REQ_CODE, showIntent, showFlags)
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(nextMs, showPi), pi)
                } else if (canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, nextMs, pi)
                }
            } catch (_: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, nextMs, pi)
                }
            }

            prefs.edit().putLong(KEY_NEXT_TRIGGER_MS, nextMs).apply()
            return formatTriggerTime(nextMs)
        }

        private fun parseHourMin(str: String, defH: Int, defM: Int): Pair<Int, Int> {
            val parts = str.split(":")
            val h = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: defH
            val m = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: defM
            return Pair(h, m)
        }

        private fun isQuietHour(hour24: Int): Boolean = hour24 >= 23 || hour24 < 8

        private fun formatTriggerTime(ms: Long): String {
            val nowCal = Calendar.getInstance()
            val trgCal = Calendar.getInstance().apply { timeInMillis = ms }
            val isToday = nowCal.get(Calendar.YEAR) == trgCal.get(Calendar.YEAR) &&
                nowCal.get(Calendar.DAY_OF_YEAR) == trgCal.get(Calendar.DAY_OF_YEAR)
            val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))
            return if (isToday) "Today $timeStr" else "Tomorrow $timeStr"
        }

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
            val channelId = "amar_hisab_rem_v2_$soundId"
            val soundUri = getSoundUri(context, soundId)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (nm.getNotificationChannel(channelId) == null) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val ch = NotificationChannel(
                        channelId,
                        "Amar Hisab Reminder ($soundId)",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Exact daily Amar Hisab expense reminders"
                        enableLights(true)
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 220, 100, 220)
                        setSound(soundUri, attrs)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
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
                    .setVibrate(longArrayOf(0, 220, 100, 220))
            }

            val largeIcon = try {
                BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
            } catch (_: Exception) {
                null
            }

            val finalMsg = message.ifBlank { DEFAULT_MSG }
            builder
                .setSmallIcon(R.drawable.ic_notif_hisab)
                .setContentTitle("Amar Hisab")
                .setContentText(finalMsg)
                .setStyle(Notification.BigTextStyle().bigText(finalMsg))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
            if (largeIcon != null) builder.setLargeIcon(largeIcon)

            nm.notify(NOTIF_ID, builder.build())
        }
    }
}
