package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService

/**
 * BatteryTool — battery details, battery-saver toggle, and background app management.
 */
class BatteryTool(private val context: Context) {

    private val TAG = "BatteryTool"

    // ─────────────────────────────────────────────────────────────────────────
    // Detailed battery report
    // ─────────────────────────────────────────────────────────────────────────

    fun get_battery_detail(): String {
        return try {
            val intent: Intent? = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            if (intent == null) return "⚠️ Could not read battery information."

            val level  = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale  = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct    = if (level >= 0 && scale > 0) (level * 100 / scale) else -1

            val tempC  = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) / 10.0
            val voltMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
            val voltV  = voltMv / 1000.0

            val health = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
                BatteryManager.BATTERY_HEALTH_GOOD          -> "✅ Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT      -> "🔥 Overheating"
                BatteryManager.BATTERY_HEALTH_DEAD          -> "💀 Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE  -> "⚡ Over Voltage"
                BatteryManager.BATTERY_HEALTH_COLD          -> "🥶 Cold"
                else                                        -> "Unknown"
            }

            val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
                BatteryManager.BATTERY_STATUS_CHARGING     -> "⚡ Charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING  -> "🔋 Discharging"
                BatteryManager.BATTERY_STATUS_FULL         -> "✅ Full"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "⏸️ Not Charging"
                else                                       -> "Unknown"
            }

            val plugged = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)) {
                BatteryManager.BATTERY_PLUGGED_AC   -> "AC Adapter"
                BatteryManager.BATTERY_PLUGGED_USB  -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                else -> "Unplugged"
            }

            // Battery level emoji
            val lvlEmoji = when {
                pct >= 80 -> "🟢"
                pct >= 40 -> "🟡"
                pct >= 15 -> "🟠"
                else      -> "🔴"
            }

            // Temperature warning
            val tempWarning = when {
                tempC > 45 -> "  ⚠️ CRITICAL — battery very hot!"
                tempC > 40 -> "  ⚠️ High temperature"
                tempC < 5  -> "  🥶 Low temperature — may affect performance"
                else       -> ""
            }

            buildString {
                appendLine("🔋 Battery Report")
                appendLine("─────────────────")
                appendLine("$lvlEmoji Level   : $pct%")
                appendLine("   Status  : $status ($plugged)")
                appendLine("   Health  : $health")
                appendLine("   Temp    : ${tempC}°C$tempWarning")
                append  ("   Voltage : ${voltV}V")
            }
        } catch (e: Exception) {
            Log.e(TAG, "get_battery_detail: ${e.message}")
            "⚠️ Could not read battery info: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Battery saver toggle
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Tries accessibility-based navigation to Settings > Battery > Battery Saver.
     * On Android 9+ there's also ACTION_BATTERY_SAVER_SETTINGS intent as a deep link.
     */
    fun toggle_battery_saver(on: Boolean): String {
        val currentState = isBatterySaverOn()
        if (currentState == on) {
            return if (on) {
                "🔋 Battery Saver is already enabled."
            } else {
                "🔋 Battery Saver is already disabled."
            }
        }

        // Android 9+ has a direct intent to the battery saver settings page
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return try {
                context.startActivity(
                    Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                Thread.sleep(1500)

                val svc = AIAgentAccessibilityService.instance
                if (svc != null) {
                    // Prefer the actual switch/row near the label. Plain label clicks can
                    // open a subpage or toggle the wrong direction on OEM Settings screens.
                    val toggled = svc.toggleSwitchNearText("Battery Saver", on)
                        || svc.toggleSwitchNearText("Power saving", on)
                        || svc.toggleSwitchNearText("Power saving mode", on)
                        || svc.findAndClickByText(if (on) "Turn on now" else "Turn off now")
                        || svc.findAndClickByText(if (on) "Turn on" else "Turn off")

                    if (toggled) {
                        Thread.sleep(1200)
                        val verified = isBatterySaverOn()
                        when {
                            verified == on && on ->
                                "🔋 Battery Saver enabled. Screen dimmed, background activity limited."
                            verified == on ->
                                "🔋 Battery Saver disabled."
                            on ->
                                "⚠️ I tapped the Battery Saver control, but Android still reports it is off."
                            else ->
                                "⚠️ I tapped the Battery Saver control, but Android still reports it is on."
                        }
                    } else {
                        "🔋 Opened Battery Saver settings — please toggle it ${if (on) "on" else "off"}."
                    }
                } else {
                    "🔋 Opened Battery Saver settings — please toggle it ${if (on) "on" else "off"}."
                }
            } catch (e: Exception) {
                "⚠️ Could not open Battery Saver settings: ${e.message}"
            }
        } else {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "🔋 Opened Settings — navigate to Battery > Battery Saver."
        }
    }

    private fun isBatterySaverOn(): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isPowerSaveMode
        } catch (e: Exception) {
            Log.w(TAG, "isBatterySaverOn: ${e.message}")
            false
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Close all background apps
    // ─────────────────────────────────────────────────────────────────────────

    fun close_background_apps(): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running. Enable it in Settings → Accessibility."

        return try {
            // Open recent apps overview
            svc.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
            )
            Thread.sleep(800)

            // Try "Close all" / "Clear all" button (Samsung, Xiaomi, OnePlus, etc.)
            val cleared = svc.findAndClickByText("Close all")
                || svc.findAndClickByText("Clear all")
                || svc.findAndClickByText("Close All")
                || svc.findAndClickByText("CLOSE ALL")
                || svc.findAndClickByDescription("Close all apps")
                || svc.findAndClickByDescription("Clear all")

            Thread.sleep(500)

            if (cleared) {
                "⚡ All background apps closed. RAM freed up."
            } else {
                // Fallback: swipe cards away manually (up to 15 apps)
                val (w, h) = svc.getScreenSizePublic()
                var count = 0
                repeat(15) {
                    Thread.sleep(200)
                    svc.swipe(w / 2f, h * 0.5f, w / 2f, h * 0.1f, 200L)
                    count++
                }
                svc.performGlobalAction(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                )
                "⚡ Closed ~$count background apps."
            }
        } catch (e: Exception) {
            "⚠️ Could not close background apps: ${e.message}"
        }
    }
}
