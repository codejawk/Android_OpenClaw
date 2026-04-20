package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock

class AlarmTool(private val context: Context) {
    fun set_alarm(hour: Int, minute: Int, label: String = ""): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (label.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Alarm set for %02d:%02d.".format(hour, minute)
        } catch (e: Exception) { "Error setting alarm: ${e.message}" }
    }

    /**
     * Sets a countdown timer for [minutes] minutes (and optionally [seconds] extra seconds).
     * Uses the standard AlarmClock.ACTION_SET_TIMER intent — works with Clock app on all OEMs.
     *
     * @param minutes  Duration in minutes (e.g. 5 for a 5-minute timer)
     * @param seconds  Additional seconds beyond the minutes count (default 0)
     * @param label    Optional label shown in the clock app
     */
    fun set_timer(minutes: Int, seconds: Int = 0, label: String = ""): String {
        val totalSecs = minutes * 60 + seconds
        if (totalSecs <= 0) return "Timer duration must be greater than 0."
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, totalSecs)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)  // show the timer so user can confirm
            if (label.isNotEmpty()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (label.isNotEmpty()) "⏱ Timer set for $minutes min — \"$label\""
            else "⏱ Timer set for $minutes minute${if (minutes == 1) "" else "s"}."
        } catch (e: Exception) { "Error setting timer: ${e.message}" }
    }
}
