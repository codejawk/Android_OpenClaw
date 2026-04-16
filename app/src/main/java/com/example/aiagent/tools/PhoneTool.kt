package com.example.aiagent.tools

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService

/**
 * PhoneTool — display, sound, and connectivity controls.
 *
 * Tools: volume, brightness, screen_timeout, auto_rotate, dnd, screenshot, airplane_mode
 *
 * Note on WRITE_SETTINGS: brightness and screen_timeout require the user to grant
 * "Modify system settings" permission via Settings.ACTION_MANAGE_WRITE_SETTINGS.
 * The app already declares WRITE_SETTINGS in the manifest; if the permission is not
 * yet granted at runtime we open the grant screen and return an instructional message.
 */
class PhoneTool(private val context: Context) {

    private val TAG = "PhoneTool"

    // ─────────────────────────────────────────────────────────────────────────
    // Volume
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Set media + ring volume to [level] (0–100).
     * Special values: -1 = mute, -2 = max.
     * "up"/"down" keywords are handled in ToolDispatcher before calling here.
     */
    fun set_volume(level: Int): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return try {
            val normalised = when {
                level < 0   -> 0
                level > 100 -> 100
                else        -> level
            }
            val maxMedia = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val maxRing  = am.getStreamMaxVolume(AudioManager.STREAM_RING)
            val targetMedia = (normalised * maxMedia / 100f).toInt()
            val targetRing  = (normalised * maxRing  / 100f).toInt()

            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetMedia, 0)
            am.setStreamVolume(AudioManager.STREAM_RING,  targetRing,  0)

            if (normalised == 0) {
                "🔇 Volume muted."
            } else {
                "🔊 Volume set to $normalised%."
            }
        } catch (e: Exception) {
            Log.e(TAG, "set_volume error: ${e.message}")
            "⚠️ Could not set volume: ${e.message}"
        }
    }

    fun mute_volume(): String = set_volume(0)

    // ─────────────────────────────────────────────────────────────────────────
    // Screen brightness
    // ─────────────────────────────────────────────────────────────────────────

    fun set_brightness(level: Int): String {
        // Requires WRITE_SETTINGS (special permission — user must grant it once)
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Modify system settings' permission, then try again."
        }
        return try {
            val clamped = level.coerceIn(0, 100)
            // Android uses 0–255 scale internally
            val androidValue = (clamped * 255 / 100f).toInt().coerceIn(1, 255)
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                androidValue
            )
            "☀️ Brightness set to $clamped%."
        } catch (e: Exception) {
            Log.e(TAG, "set_brightness error: ${e.message}")
            "⚠️ Could not set brightness: ${e.message}"
        }
    }

    fun set_auto_brightness(on: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Modify system settings' permission, then try again."
        }
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (on) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            if (on) "☀️ Auto-brightness enabled." else "☀️ Auto-brightness disabled."
        } catch (e: Exception) {
            "⚠️ Could not change auto-brightness: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Screen timeout
    // ─────────────────────────────────────────────────────────────────────────

    fun set_screen_timeout(seconds: Int): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Modify system settings' permission, then try again."
        }
        return try {
            val ms = seconds * 1000
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_OFF_TIMEOUT,
                ms
            )
            val label = when {
                seconds < 60  -> "${seconds}s"
                seconds == 60 -> "1 min"
                else          -> "${seconds / 60} min"
            }
            "⏱️ Screen timeout set to $label."
        } catch (e: Exception) {
            "⚠️ Could not set screen timeout: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Auto-rotate
    // ─────────────────────────────────────────────────────────────────────────

    fun set_auto_rotate(on: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Modify system settings' permission, then try again."
        }
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (on) 1 else 0
            )
            if (on) "🔄 Auto-rotate enabled." else "🔒 Auto-rotate disabled (portrait lock)."
        } catch (e: Exception) {
            "⚠️ Could not change auto-rotate: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Do Not Disturb
    // ─────────────────────────────────────────────────────────────────────────

    fun toggle_dnd(on: Boolean): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Do Not Disturb access', then try again."
        }
        return try {
            nm.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_NONE
                else    NotificationManager.INTERRUPTION_FILTER_ALL
            )
            if (on) "🔕 Do Not Disturb enabled. All notifications silenced."
            else    "🔔 Do Not Disturb disabled. Notifications restored."
        } catch (e: Exception) {
            "⚠️ Could not change DND: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Screenshot
    // ─────────────────────────────────────────────────────────────────────────

    fun take_screenshot(): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running. Enable it in Settings → Accessibility."

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            "📸 Screenshot taken."
        } else {
            "⚠️ Screenshot via accessibility requires Android 9+."
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Airplane mode (via accessibility — can't toggle programmatically without root)
    // ─────────────────────────────────────────────────────────────────────────

    fun toggle_airplane_mode(on: Boolean): String {
        val svc = AIAgentAccessibilityService.instance
        return if (svc != null) {
            // Try Quick Settings panel first (faster)
            svc.expandQuickSettingsAndToggle("Airplane mode", on)
        } else {
            // Fall back to opening Settings
            context.startActivity(
                Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "✈️ Opening Airplane mode settings — please toggle it ${if (on) "on" else "off"}."
        }
    }
}
