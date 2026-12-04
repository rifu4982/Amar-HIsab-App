package com.rifat.amarhisab

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

object MfsEventStore {
    private const val PREF_NAME = "amar_hisab_mfs_queue"
    private const val KEY_QUEUE = "pending_events"
    private const val MAX_QUEUE = 50

    private val MFS_KEYWORDS = listOf(
        "bkash", "nagad", "rocket", "16216", "dbbl",
        "trxid", "txnid", "cash out", "cash in", "send money",
        "payment tk", "add money", "mobile recharge", "bill pay",
        "বিকাশ", "নগদ", "রকেট"
    )

    private val IGNORE_KEYWORDS = listOf(
        "otp", "verification code", "secret code", "never share",
        "do not share", "pin reset", "up to tk", "win tk", "get up to",
        "ভেরিফিকেশন কোড", "গোপন কোড", "কখনো শেয়ার"
    )

    fun isRelevantMfsMessage(sender: String, body: String): Boolean {
        val combined = "${sender.lowercase()} ${body.lowercase()}"
        if (IGNORE_KEYWORDS.any { combined.contains(it) }) return false
        val hasMfs = MFS_KEYWORDS.any { combined.contains(it) }
        if (!hasMfs) return false
        val hasAmount = Regex("(tk|bdt|৳|টাকা)", RegexOption.IGNORE_CASE).containsMatchIn(body)
        return hasAmount
    }

    @Synchronized
    fun enqueue(context: Context, sender: String, body: String, source: String) {
        val cleanSender = sender.trim().ifEmpty { "MFS" }
        val cleanBody = body.trim()
        if (cleanBody.isEmpty() || !isRelevantMfsMessage(cleanSender, cleanBody)) return

        // If MainActivity is currently open in foreground, deliver live immediately!
        if (MainActivity.deliverLiveMfsEvent(cleanSender, cleanBody, source)) {
            return
        }

        // Otherwise queue offline in SharedPreferences until app opens
        try {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(prefs.getString(KEY_QUEUE, "[]") ?: "[]")
            } catch (_: Exception) {
                JSONArray()
            }

            // Simple dedupe against last queued body
            if (arr.length() > 0) {
                val last = arr.optJSONObject(arr.length() - 1)
                if (last != null && last.optString("body") == cleanBody) return
            }

            val obj = JSONObject().apply {
                put("sender", cleanSender)
                put("body", cleanBody)
                put("source", source)
                put("ts", System.currentTimeMillis())
            }
            arr.put(obj)

            val trimmed = JSONArray()
            val start = if (arr.length() > MAX_QUEUE) arr.length() - MAX_QUEUE else 0
            for (i in start until arr.length()) {
                trimmed.put(arr.get(i))
            }
            prefs.edit().putString(KEY_QUEUE, trimmed.toString()).apply()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun drainPendingBase64(context: Context): String? {
        return try {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_QUEUE, "[]") ?: "[]"
            val arr = JSONArray(raw)
            if (arr.length() == 0) return null
            prefs.edit().putString(KEY_QUEUE, "[]").apply()
            Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }
}
