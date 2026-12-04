package com.rifat.amarhisab

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MfsNotificationListener : NotificationListenerService() {

    private val MFS_PACKAGES = setOf(
        "com.bKash.customerapp",
        "com.konasl.nagad",
        "com.dbbl.mbs.apps.main",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.samsung.android.messaging",
        "com.xiaomi.mms"
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return

            val extras = sbn.notification?.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
            val fullBody = if (!bigText.isNullOrEmpty()) bigText else text
            if (fullBody.isEmpty()) return

            val combined = "$title $fullBody".lowercase()
            val isKnownMfsPkg = MFS_PACKAGES.contains(pkg)
            val mentionsMfs = combined.contains("bkash") || combined.contains("nagad") ||
                combined.contains("rocket") || combined.contains("16216") ||
                combined.contains("বিকাশ") || combined.contains("নগদ") || combined.contains("রকেট")

            if (!isKnownMfsPkg && !mentionsMfs) return

            val senderLabel = when {
                pkg == "com.bKash.customerapp" -> "bKash"
                pkg == "com.konasl.nagad" -> "Nagad"
                pkg == "com.dbbl.mbs.apps.main" -> "Rocket"
                title.isNotEmpty() -> title
                else -> "MFS"
            }

            MfsEventStore.enqueue(applicationContext, senderLabel, "$title $fullBody".trim(), "notif")
        } catch (_: Exception) {
        }
    }
}
