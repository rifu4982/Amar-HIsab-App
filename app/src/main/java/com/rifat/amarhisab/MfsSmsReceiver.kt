package com.rifat.amarhisab

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class MfsSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (messages.isEmpty()) return

            val grouped = LinkedHashMap<String, StringBuilder>()
            for (msg in messages) {
                val sender = msg.displayOriginatingAddress ?: msg.originatingAddress ?: "SMS"
                val part = msg.displayMessageBody ?: msg.messageBody ?: ""
                val sb = grouped.getOrPut(sender) { StringBuilder() }
                sb.append(part)
            }

            for ((sender, sb) in grouped) {
                MfsEventStore.enqueue(context.applicationContext, sender, sb.toString(), "sms")
            }
        } catch (_: Exception) {
        }
    }
}
