package com.dosebox.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Alarms are wiped when the phone restarts or the app updates, so set them again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminders.rescheduleAll(c)
    }
}
