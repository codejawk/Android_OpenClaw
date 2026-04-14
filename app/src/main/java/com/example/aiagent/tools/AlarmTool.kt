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
}
