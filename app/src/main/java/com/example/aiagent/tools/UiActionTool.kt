package com.example.aiagent.tools

import android.content.Context
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService

/**
 * UiActionTool — open-ended UI automation via the Accessibility Service.
 *
 * Handles arbitrary, multi-step navigation tasks that don't fit neatly into
 * a single-function tool.  The agent describes the steps it wants as a
 * semicolon-separated action list, and this class executes them in order.
 *
 * Supported atomic actions:
 *   tap_text:<text>          — find a node by visible text and tap it
 *   tap_desc:<description>   — find a node by content-description and tap it
 *   tap_id:<view-id-fragment>— find a node by viewId fragment and tap it
 *   swipe_up / swipe_down / swipe_left / swipe_right
 *   back                     — press the system Back button
 *   home                     — press the system Home button
 *   wait:<ms>                — pause execution for <ms> milliseconds
 *   scroll_up / scroll_down  — gentle one-swipe scroll
 *   type:<text>              — type text into the currently-focused field
 *
 * Example action string:
 *   "tap_text:Settings; tap_text:Display; tap_text:Dark theme; tap_desc:OFF"
 */
class UiActionTool(private val context: Context) {

    private val TAG = "UiActionTool"

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Execute a semicolon-separated list of UI actions.
     *
     * Returns a formatted summary of what happened.
     */
    fun execute_ui_steps(stepsRaw: String): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running. Enable it in Settings → Accessibility."

        val steps = stepsRaw
            .split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (steps.isEmpty()) return "⚠️ No valid UI steps provided."

        val log = mutableListOf<String>()
        var successCount = 0

        steps.forEach { step ->
            Log.d(TAG, "execute_ui_steps: step='$step'")
            val ok = executeStep(svc, step, log)
            if (ok) successCount++
            Thread.sleep(600) // brief settle time between steps
        }

        return buildString {
            appendLine("🤖 UI Automation — ${successCount}/${steps.size} steps succeeded")
            appendLine("─────────────────────────────────────────")
            log.forEach { appendLine(it) }
            if (successCount == steps.size) {
                append("✅ All steps completed successfully.")
            } else {
                append("⚠️ Some steps may need manual intervention.")
            }
        }
    }

    /**
     * Navigate to a specific Settings screen by a descriptive name.
     * E.g. "battery saver", "display brightness", "wi-fi", "notifications"
     */
    fun navigate_settings(target: String): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running."

        val settingsIntent = mapSettingsTarget(target)
        return if (settingsIntent != null) {
            try {
                context.startActivity(settingsIntent)
                Thread.sleep(1200)
                "⚙️ Opened ${target.replaceFirstChar { it.uppercase() }} settings."
            } catch (e: Exception) {
                "⚠️ Could not open '$target' settings: ${e.message}"
            }
        } else {
            // Fall back: open main settings and try to tap the section
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            Thread.sleep(1500)
            val found = svc.findAndClickByText(target.replaceFirstChar { it.uppercase() })
                || svc.findAndClickByText(target.lowercase())
            if (found) "⚙️ Navigated to '$target' settings."
            else "⚙️ Opened main settings — could not find '$target' automatically."
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Step executor
    // ─────────────────────────────────────────────────────────────────────────

    private fun executeStep(
        svc: AIAgentAccessibilityService,
        step: String,
        log: MutableList<String>
    ): Boolean {
        val colon = step.indexOf(':')
        val action = if (colon > 0) step.substring(0, colon).trim().lowercase() else step.trim().lowercase()
        val arg    = if (colon > 0) step.substring(colon + 1).trim() else ""

        return when (action) {
            "tap_text" -> {
                val ok = svc.findAndClickByText(arg)
                log += if (ok) "  ✅ Tapped '$arg'" else "  ❌ Could not find '$arg'"
                ok
            }
            "tap_desc" -> {
                val ok = svc.findAndClickByDescription(arg)
                log += if (ok) "  ✅ Tapped (desc) '$arg'" else "  ❌ Could not find desc '$arg'"
                ok
            }
            "tap_id" -> {
                val ok = svc.clickNodeByViewId(arg)
                log += if (ok) "  ✅ Tapped ID '$arg'" else "  ❌ Could not find ID '$arg'"
                ok
            }
            "swipe_up", "scroll_up" -> {
                val (w, h) = svc.getScreenSizePublic()
                svc.swipe(w / 2f, h * 0.7f, w / 2f, h * 0.3f, 400L)
                log += "  ✅ Scrolled up"
                true
            }
            "swipe_down", "scroll_down" -> {
                val (w, h) = svc.getScreenSizePublic()
                svc.swipe(w / 2f, h * 0.3f, w / 2f, h * 0.7f, 400L)
                log += "  ✅ Scrolled down"
                true
            }
            "swipe_left" -> {
                val (w, h) = svc.getScreenSizePublic()
                svc.swipe(w * 0.8f, h / 2f, w * 0.2f, h / 2f, 400L)
                log += "  ✅ Swiped left"
                true
            }
            "swipe_right" -> {
                val (w, h) = svc.getScreenSizePublic()
                svc.swipe(w * 0.2f, h / 2f, w * 0.8f, h / 2f, 400L)
                log += "  ✅ Swiped right"
                true
            }
            "back" -> {
                val ok = svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                log += if (ok) "  ✅ Pressed Back" else "  ❌ Back failed"
                ok
            }
            "home" -> {
                val ok = svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                log += if (ok) "  ✅ Pressed Home" else "  ❌ Home failed"
                ok
            }
            "recents" -> {
                val ok = svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)
                log += if (ok) "  ✅ Opened recents" else "  ❌ Recents failed"
                ok
            }
            "wait" -> {
                val ms = arg.toLongOrNull() ?: 1000L
                Thread.sleep(ms.coerceIn(100, 5000))
                log += "  ✅ Waited ${ms}ms"
                true
            }
            "type" -> {
                // Type text into the currently focused/editable field
                val typed = try {
                    svc.typeTextInFocus(arg)
                } catch (_: Exception) { false }
                log += if (typed) "  ✅ Typed '$arg'" else "  ❌ Could not type '$arg'"
                typed
            }
            else -> {
                log += "  ⚠️ Unknown action: '$action'"
                false
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Settings intent mapping
    // ─────────────────────────────────────────────────────────────────────────

    private fun mapSettingsTarget(target: String): android.content.Intent? {
        val t = target.lowercase()
        val action = when {
            t.contains("battery") || t.contains("power")       -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
            t.contains("wifi") || t.contains("wi-fi")          -> android.provider.Settings.ACTION_WIFI_SETTINGS
            t.contains("bluetooth")                            -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
            t.contains("display") || t.contains("brightness")  -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
            t.contains("sound") || t.contains("volume")        -> android.provider.Settings.ACTION_SOUND_SETTINGS
            t.contains("storage")                              -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            t.contains("notification")                         -> android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
            t.contains("app") || t.contains("application")     -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
            t.contains("location") || t.contains("gps")        -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
            t.contains("accessibility")                        -> android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
            t.contains("language")                             -> android.provider.Settings.ACTION_LOCALE_SETTINGS
            t.contains("date") || t.contains("time")           -> android.provider.Settings.ACTION_DATE_SETTINGS
            t.contains("developer")                            -> android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            t.contains("nfc")                                  -> android.provider.Settings.ACTION_NFC_SETTINGS
            t.contains("airplane")                             -> android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS
            else -> null
        } ?: return null

        return android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
