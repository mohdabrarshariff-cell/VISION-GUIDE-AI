package com.example.visionguideai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/** Finds installed apps, contacts and recent calls from what the user said. */
object PhoneHelper {
    class Contact(val name: String, val number: String)

    fun has(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    private fun norm(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    private fun distance(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
        }
        return dp[a.length][b.length]
    }

    /** 0 = no match, 4 = exact. Tolerates small speech-recognition mistakes. */
    private fun score(candidate: String, query: String): Int {
        val c = norm(candidate)
        val q = norm(query)
        if (c.isEmpty() || q.isEmpty()) return 0
        if (c == q) return 4
        if (q.length >= 3 && c.length >= 3) {
            if (c.startsWith(q) || q.startsWith(c)) return 3
            if (c.contains(q) || q.contains(c)) return 2
        }
        for (word in candidate.lowercase().split(" ")) {
            val wn = norm(word)
            if (wn.length >= 4 && q.length >= 4 && distance(wn, q) <= 1) return 1
        }
        if (q.length >= 5 && c.length >= 5 && distance(c, q) <= 2) return 1
        return 0
    }

    /** "friend = Rahul Kumar" lines saved in Settings. */
    fun resolveAlias(ctx: Context, spoken: String): String {
        val raw = ctx.getSharedPreferences("visionguide", Context.MODE_PRIVATE).getString("aliases", "") ?: ""
        val q = norm(spoken)
        for (line in raw.split("\n")) {
            val parts = line.split("=", ":")
            if (parts.size >= 2 && norm(parts[0]) == q) return parts[1].trim()
        }
        return spoken
    }

    fun findContacts(ctx: Context, spoken: String): List<Contact> {
        if (!has(ctx, Manifest.permission.READ_CONTACTS)) return emptyList()
        val query = resolveAlias(ctx, spoken)
        val results = ArrayList<Pair<Int, Contact>>()
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    val s = score(name, query)
                    if (s > 0) results.add(Pair(s, Contact(name, number)))
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        if (results.isEmpty()) return emptyList()
        val best = results.maxOf { it.first }
        return results.filter { it.first == best }
            .map { it.second }
            .distinctBy { c -> c.number.filter { it.isDigit() }.takeLast(10) }
    }

    /** Returns (label, package) of the best matching launchable app, or null. */
    fun findApp(ctx: Context, spoken: String): Pair<String, String>? {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        var best: Pair<String, String>? = null
        var bestScore = 0
        for (info in pm.queryIntentActivities(intent, 0)) {
            val pkg = info.activityInfo.packageName
            if (pkg == ctx.packageName) continue
            val label = info.loadLabel(pm).toString()
            val s = score(label, spoken)
            if (s > bestScore || (s == bestScore && s > 0 && best != null && label.length < best.first.length)) {
                best = Pair(label, pkg)
                bestScore = s
            }
        }
        return if (bestScore >= 1) best else null
    }

    fun recentCalls(ctx: Context, missedOnly: Boolean, limit: Int = 3): List<String> {
        if (!has(ctx, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val out = ArrayList<String>()
        try {
            val selection = if (missedOnly) CallLog.Calls.TYPE + "=" + CallLog.Calls.MISSED_TYPE else null
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
                selection, null, CallLog.Calls.DATE + " DESC"
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val name = c.getString(0)
                    val number = c.getString(1) ?: ""
                    val who = when {
                        !name.isNullOrBlank() -> name
                        number.length >= 4 -> "a number ending " + number.takeLast(4).toCharArray().joinToString(" ")
                        else -> "an unknown number"
                    }
                    val kind = when (c.getInt(2)) {
                        CallLog.Calls.MISSED_TYPE -> "missed call from"
                        CallLog.Calls.INCOMING_TYPE -> "call from"
                        CallLog.Calls.OUTGOING_TYPE -> "you called"
                        else -> "call with"
                    }
                    out.add("$kind $who")
                }
            }
        } catch (e: Exception) { }
        return out
    }
}
