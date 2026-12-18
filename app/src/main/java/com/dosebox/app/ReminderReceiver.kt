package com.dosebox.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val minute = i.getIntExtra("minute", -1)
        if (minute < 0) return
        val nm = c.getSystemService(NotificationManager::class.java)
        when (i.action) {
            "com.dosebox.FIRE" -> {
                Reminders.scheduleSlot(c, minute)          // set tomorrow's alarm first
                show(c, minute, LocalDate.now())
            }
            "com.dosebox.SNOOZE_FIRE" -> show(c, minute, LocalDate.now())
            "com.dosebox.TAKEN" -> {
                Reminders.addPending(c, minute, i.getStringExtra("date") ?: LocalDate.now().toString())
                nm.cancel(minute)
            }
            "com.dosebox.SNOOZE" -> {
                Reminders.snooze(c, minute, 10)
                nm.cancel(minute)
            }
            "com.dosebox.TEST" -> show(c, minute, LocalDate.now(), test = true)
        }
    }

    private fun action(c: Context, act: String, minute: Int, date: String, code: Int): PendingIntent {
        val i = Intent(c, ReminderReceiver::class.java).setAction(act)
            .putExtra("minute", minute).putExtra("date", date)
        return PendingIntent.getBroadcast(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun show(c: Context, minute: Int, day: LocalDate, test: Boolean = false) {
        val lines = if (test) listOf("This is a test reminder") else Reminders.dueAt(c, minute, day)
        if (lines.isEmpty()) return
        Reminders.ensureChannel(c)
        val open = PendingIntent.getActivity(c, 0,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = (if (test) "Dose Box" else "Tablets due") + " · " + Reminders.fmt(minute)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, Reminders.CHANNEL)
                else @Suppress("DEPRECATION") Notification.Builder(c)
        b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(lines.joinToString(", "))
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
        if (!test) {
            val d = day.toString()
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Taken",
                action(c, "com.dosebox.TAKEN", minute, d, 20000 + minute)).build())
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Snooze 10 min",
                action(c, "com.dosebox.SNOOZE", minute, d, 30000 + minute)).build())
        }
        c.getSystemService(NotificationManager::class.java).notify(minute, b.build())
    }
}
