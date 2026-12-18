package com.dosebox.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Keeps the tablet schedule the page sends us, and sets one alarm per dose time.
 * When an alarm fires we work out which tablets are due today at that time.
 */
object Reminders {
    const val CHANNEL = "doses"
    private const val PREFS = "dosebox"
    private const val KEY_SCHED = "schedule"
    private const val KEY_SLOTS = "slots"
    private const val KEY_PENDING = "pending"

    fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "Tablet reminders", NotificationManager.IMPORTANCE_HIGH)
                ch.description = "Reminds you when tablets are due"
                ch.enableVibration(true)
                nm.createNotificationChannel(ch)
            }
        }
    }

    fun saveSchedule(c: Context, json: String) {
        prefs(c).edit().putString(KEY_SCHED, json).apply()
        rescheduleAll(c)
    }

    private fun schedule(c: Context): JSONObject =
        try { JSONObject(prefs(c).getString(KEY_SCHED, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }

    /** Minutes past midnight for every dose time of every active tablet. */
    private fun slotMinutes(s: JSONObject): Set<Int> {
        val out = sortedSetOf<Int>()
        if (!s.optBoolean("enabled", true)) return out
        val meds = s.optJSONArray("meds") ?: return out
        for (i in 0 until meds.length()) {
            val m = meds.getJSONObject(i)
            if (!m.optBoolean("active", true)) continue
            val doses = m.optJSONArray("doses") ?: continue
            for (j in 0 until doses.length()) {
                val t = parseTime(doses.getJSONObject(j).optString("t")) ?: continue
                out.add(t)
            }
        }
        return out
    }

    fun parseTime(t: String): Int? {
        val p = t.trim().split(":")
        if (p.size != 2) return null
        val h = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    fun fmt(min: Int) = String.format("%02d:%02d", min / 60, min % 60)

    private fun isDue(m: JSONObject, day: LocalDate): Boolean {
        return when (m.optString("freq", "daily")) {
            "weekly" -> {
                val days = m.optJSONArray("days") ?: return false
                val dow = day.dayOfWeek.value // Mon=1..Sun=7
                (0 until days.length()).any { days.optInt(it) == dow }
            }
            "interval" -> {
                val every = m.optInt("every", 1).coerceAtLeast(1)
                val start = try { LocalDate.parse(m.optString("start")) } catch (_: Exception) { return true }
                val diff = ChronoUnit.DAYS.between(start, day)
                diff >= 0 && diff % every == 0L
            }
            else -> true
        }
    }

    /** Lines like "Metformin 1g × 1" for tablets due at this time today. */
    fun dueAt(c: Context, minute: Int, day: LocalDate): List<String> {
        val s = schedule(c)
        if (!s.optBoolean("enabled", true)) return emptyList()
        val meds = s.optJSONArray("meds") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until meds.length()) {
            val m = meds.getJSONObject(i)
            if (!m.optBoolean("active", true) || !isDue(m, day)) continue
            val doses = m.optJSONArray("doses") ?: continue
            for (j in 0 until doses.length()) {
                val d = doses.getJSONObject(j)
                if (parseTime(d.optString("t")) != minute) continue
                val name = (m.optString("name") + " " + m.optString("strength")).trim()
                val q = d.optString("q", "1")
                out.add("$name × $q")
            }
        }
        return out
    }

    private fun pi(c: Context, minute: Int, snooze: Boolean): PendingIntent {
        val i = Intent(c, ReminderReceiver::class.java)
            .setAction(if (snooze) "com.dosebox.SNOOZE_FIRE" else "com.dosebox.FIRE")
            .putExtra("minute", minute)
        val code = if (snooze) 10000 + minute else minute
        return PendingIntent.getBroadcast(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun canExact(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    }

    private fun setAt(c: Context, whenMs: Long, p: PendingIntent) {
        val am = c.getSystemService(AlarmManager::class.java)
        if (canExact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, p)
    }

    fun scheduleSlot(c: Context, minute: Int) {
        val now = LocalDateTime.now()
        var at = LocalDateTime.of(LocalDate.now(), LocalTime.of(minute / 60, minute % 60))
        if (!at.isAfter(now.plusSeconds(5))) at = at.plusDays(1)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        setAt(c, ms, pi(c, minute, false))
    }

    fun snooze(c: Context, minute: Int, mins: Int) {
        setAt(c, System.currentTimeMillis() + mins * 60_000L, pi(c, minute, true))
    }

    fun rescheduleAll(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val old = prefs(c).getString(KEY_SLOTS, "") ?: ""
        for (x in old.split(",")) x.toIntOrNull()?.let { am.cancel(pi(c, it, false)) }
        val slots = slotMinutes(schedule(c))
        for (m in slots) scheduleSlot(c, m)
        prefs(c).edit().putString(KEY_SLOTS, slots.joinToString(",")).apply()
    }

    /** Taps on "Taken" in a notification, waiting for the app to pick them up. */
    fun addPending(c: Context, minute: Int, date: String) {
        val arr = try { JSONArray(prefs(c).getString(KEY_PENDING, "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(JSONObject().put("t", fmt(minute)).put("date", date).put("at", System.currentTimeMillis()))
        prefs(c).edit().putString(KEY_PENDING, arr.toString()).apply()
    }

    fun takePending(c: Context): String {
        val s = prefs(c).getString(KEY_PENDING, "[]") ?: "[]"
        prefs(c).edit().putString(KEY_PENDING, "[]").apply()
        return s
    }
}
