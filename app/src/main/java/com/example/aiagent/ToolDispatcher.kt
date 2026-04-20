package com.example.aiagent

import android.util.Log
import com.example.aiagent.tools.AndroidToolSet
import com.google.ai.edge.litertlm.Conversation
import kotlinx.coroutines.delay

/**
 * ToolDispatcher — orchestrates the full agent pipeline.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  PIPELINE  (3 phases, total latency target: < 3 s)
 * ═══════════════════════════════════════════════════════════════════════════
 *
 *  Phase 0 — FastParser           [ 0 ms ]   zero-LLM path
 *  Handles ~65-70% of real-world commands instantly with deterministic regex.
 *
 *  Phase 1 — QuickLaunch          [ ~0 ms added latency ]   parallel pre-launch
 *  If a known app is mentioned, opens it in a background coroutine BEFORE
 *  waiting for the LLM.
 *
 *  Phase 2 — ToolCallingEngine    [ ~1-2 s ]   Gemma 4 E2B JSON tool calling
 *  Sends only the raw user command (~5-15 tokens); system instruction is
 *  already in the KV-cache prefix.
 *
 *  Phase 3 — Sequential execution
 *  Each ParsedIntent is dispatched to the matching AndroidToolSet method.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  EXTENDING
 * ═══════════════════════════════════════════════════════════════════════════
 *  Add a new action:
 *   1. Add a tool signature to ToolSchema.TOOL_SIGNATURES   (1 line)
 *   2. Add tool → intent mapping in ToolSchema.TOOL_TO_INTENT (1 line)
 *   3. Add a `when` branch below in executeIntent()           (3-5 lines)
 *   4. Implement the method in AndroidToolSet                  (as needed)
 */
class ToolDispatcher(
    private val conversation: Conversation,
    private val toolSet: AndroidToolSet
) {
    private val TAG = "ToolDispatcher"

    // ─────────────────────────────────────────────────────────────────────────
    // Main entry point
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun sendMessage(userInput: String): String {
        Log.d(TAG, "Input: \"$userInput\"")

        // ══════════════════════════════════════════════════════════════════════
        // PHASE 0 — FastParser: zero-LLM instant path
        // ══════════════════════════════════════════════════════════════════════
        val fastResult = FastParser.tryParse(userInput)
        if (fastResult != null) {
            Log.d(TAG, "FastParser hit — skipping LLM. Intents: ${fastResult.map { it.intent }}")
            return executeAll(fastResult, prelaunchedApp = null, userInput = userInput)
        }

        // App pre-launch is intentionally disabled. Some commands mention an app
        // because they need Android Settings for that app, for example
        // "clean Instagram cache"; opening the app first sends the workflow to
        // the wrong place. Wait for the selected tool, then perform only that.
        val prelaunchedApp: String? = null

        // ══════════════════════════════════════════════════════════════════════
        // PHASE 2 — ToolCallingEngine: Gemma 4 E2B native JSON tool calling
        // ══════════════════════════════════════════════════════════════════════
        val intents = ToolCallingEngine(conversation).selectTools(userInput)

        if (intents.isEmpty()) {
            return "I couldn't understand that.\n" +
                   "Try: \"search milk on zepto\", \"send whatsapp mom hello\", " +
                   "\"set alarm 7:30\", \"show battery detail\", \"clean my downloads\""
        }

        Log.d(TAG, "Executing ${intents.size} step(s): ${intents.map { it.intent }}")

        // ══════════════════════════════════════════════════════════════════════
        // PHASE 3 — Sequential execution
        // ══════════════════════════════════════════════════════════════════════
        return executeAll(intents, prelaunchedApp, userInput)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Execution helpers
    // ─────────────────────────────────────────────────────────────────────────

    private suspend fun executeAll(
        intents: List<ParsedIntent>,
        prelaunchedApp: String?,
        userInput: String
    ): String {
        val results = mutableListOf<String>()

        intents.forEachIndexed { index, intent ->
            if (intents.size > 1) Log.d(TAG, "Step ${index + 1}/${intents.size}: ${intent.intent}")

            // ── Deduplication: skip redundant camera open ─────────────────────
            val isOpenApp = intent.intent in listOf("open_app", "open")
            val requestedApp = intent.get("APP").lowercase()
            val isCameraOpen = intent.intent in listOf("open_app", "open") &&
                requestedApp.let { it.contains("camera") || it == "cam" || it.isBlank() }
            val hasCameraAction = intents.any {
                it.intent in listOf("take_photo", "photo", "picture", "selfie",
                                    "record_video", "video", "record")
            }
            if (isCameraOpen && hasCameraAction) {
                Log.d(TAG, "Skipping redundant 'open camera' — handled by PHOTO/VIDEO step")
                return@forEachIndexed
            }
            if (isOpenApp && requestedApp.isBlank()) {
                Log.d(TAG, "Skipping empty open_app emitted by model")
                return@forEachIndexed
            }

            // ── Deduplication: skip open_app if already pre-launched ──────────
            if (prelaunchedApp != null &&
                intent.intent in listOf("open_app", "open") &&
                intent.get("APP").lowercase().let { req ->
                    req == prelaunchedApp ||
                    req.contains(prelaunchedApp) ||
                    prelaunchedApp.contains(req)
                }
            ) {
                Log.d(TAG, "Skipping redundant open_app for '${intent.get("APP")}' (already pre-launched)")
                return@forEachIndexed
            }

            results.add(executeIntent(normalizeCameraIntent(intent, userInput), userInput))

            if (index < intents.lastIndex) delay(1500)
        }

        return results.joinToString("\n").ifEmpty { "Done." }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Intent → Tool mapping
    // Every intent that ToolCallingEngine or FastParser can produce must have an entry here.
    // ─────────────────────────────────────────────────────────────────────────

    private fun executeIntent(intent: ParsedIntent, userInput: String): String {
        Log.d(TAG, "Execute: ${intent.intent}  params=${intent.params}")

        return when (intent.intent) {

            // ── App launch & search ──────────────────────────────────────────
            "youtube_search", "search_youtube" ->
                toolSet.search_youtube(intent.get("QUERY"))

            "app_search" ->
                toolSet.app_search(intent.get("APP"), intent.get("QUERY"))

            "open_app", "open" ->
                toolSet.open_app(intent.get("APP"))

            // ── Contacts ─────────────────────────────────────────────────────
            "add_contact", "add_contacts", "save_contact", "create_contact" ->
                toolSet.add_contact(intent.get("NAME"), intent.get("PHONE"))

            "delete_contact" ->
                toolSet.delete_contact(intent.get("TARGET").ifEmpty { intent.get("NAME") })

            // ── Phone call ───────────────────────────────────────────────────
            "make_call", "call", "dial" ->
                toolSet.make_call(intent.get("TO"))

            // ── WhatsApp ─────────────────────────────────────────────────────
            "send_whatsapp", "whatsapp_message", "whatsapp" ->
                toolSet.send_whatsapp(intent.get("TO"), intent.get("MSG"))

            "whatsapp_call", "wa_call" ->
                toolSet.whatsapp_call(intent.get("TO"))

            "whatsapp_video_call", "wa_video_call", "video_call" ->
                toolSet.whatsapp_video_call(intent.get("TO"))

            // ── SMS & Email ──────────────────────────────────────────────────
            "send_sms", "sms" ->
                toolSet.send_sms(intent.get("TO"), intent.get("MSG"))

            "send_email", "email" ->
                toolSet.send_email(intent.get("TO"), intent.get("SUBJECT"), intent.get("BODY"))

            "open_gmail_inbox", "gmail_inbox", "read_gmail", "open_inbox" ->
                toolSet.open_gmail_inbox(tapFirst = true)

            // ── Alarm ────────────────────────────────────────────────────────
            "set_alarm", "alarm" -> {
                val (h, m) = parseHHMM(intent.get("TIME"))
                toolSet.set_alarm(h, m)
            }

            // ── Timer ─────────────────────────────────────────────────────────
            "set_timer", "timer", "countdown" -> {
                val mins  = intent.get("MINS").toIntOrNull()
                    ?: intent.get("N").toIntOrNull()
                    ?: intent.get("DURATION").toIntOrNull()
                    ?: 5
                val label = intent.get("LABEL").ifBlank { "" }
                toolSet.set_timer(mins, label)
            }

            // ── Maps navigation ───────────────────────────────────────────────
            "navigate_maps", "maps", "directions", "navigate" ->
                toolSet.navigate_maps(intent.get("TO"))

            // ── Call log ──────────────────────────────────────────────────────
            "get_recent_calls", "recent_calls", "call_log", "call_history" -> {
                val n = intent.get("N").toIntOrNull() ?: 5
                toolSet.get_recent_calls(n)
            }

            // ── Read SMS ──────────────────────────────────────────────────────
            "read_sms", "sms_inbox", "check_sms", "read_messages" -> {
                val from  = intent.get("FROM").ifBlank { intent.get("TO") }
                val count = intent.get("N").toIntOrNull() ?: 5
                toolSet.read_sms(from, count)
            }

            // ── Photo collage widget ──────────────────────────────────────────
            "make_collage", "collage", "photo_collage", "random_collage" -> {
                val year  = intent.get("YEAR").toIntOrNull()  ?: 0
                val month = intent.get("MONTH").toIntOrNull() ?: 0
                val n     = intent.get("N").toIntOrNull()     ?: 9
                toolSet.make_collage(year, month, n)
            }

            // ── Camera — photo ────────────────────────────────────────────────
            "take_photo", "photo", "picture", "selfie" -> {
                val camera = intent.get("CAMERA").ifEmpty { "back" }
                val mode   = intent.get("MODE").ifEmpty   { "photo" }
                val delayS = intent.get("DELAY").toIntOrNull() ?: 0
                toolSet.open_camera(mode, camera, delayS)
            }

            // ── Camera — video ────────────────────────────────────────────────
            "record_video", "video", "record" -> {
                val duration = intent.get("DURATION").toIntOrNull() ?: 10
                val camera   = intent.get("CAMERA").ifEmpty { "back" }
                toolSet.record_video(duration, camera)
            }

            // ── Flashlight ────────────────────────────────────────────────────
            "flashlight" ->
                toolSet.toggle_flashlight(intent.get("STATE").ifEmpty { "on" })

            // ── System info ───────────────────────────────────────────────────
            "get_device_info", "device_info" ->
                toolSet.get_device_info()

            "get_battery_level", "battery_info" ->
                toolSet.get_battery_level()

            "info" -> when (intent.get("TYPE").uppercase()) {
                "BATTERY" -> toolSet.get_battery_level()
                "STORAGE" -> toolSet.get_storage_stats()
                else      -> toolSet.get_device_info()
            }

            // ── Battery — detailed report ─────────────────────────────────────
            "battery_detail" ->
                toolSet.get_battery_detail()

            // ── Battery management ────────────────────────────────────────────
            "toggle_battery_saver" -> {
                val on = intent.get("STATE").ifBlank { inferToggleState(userInput) }
                    .let { it == "on" || it == "true" || it == "enable" }
                toolSet.toggle_battery_saver(on)
            }

            "close_bg_apps", "close_background_apps" ->
                toolSet.close_background_apps()

            // ── Connectivity & settings ───────────────────────────────────────
            "toggle_wifi" ->
                toolSet.toggle_wifi(intent.get("STATE").ifEmpty { "on" })

            "toggle_bluetooth" ->
                toolSet.toggle_bluetooth(intent.get("STATE").ifEmpty { "on" })

            "toggle_airplane_mode" -> {
                val on = intent.get("STATE").let { it == "on" || it == "true" }
                toolSet.toggle_airplane_mode(on)
            }

            "open_settings" ->
                toolSet.open_settings()

            // ── Display & sound ───────────────────────────────────────────────
            "set_volume" -> {
                val level = intent.get("LEVEL").toIntOrNull()
                    ?: intent.get("PCT").toIntOrNull()
                    ?: 50
                toolSet.set_volume(level)
            }

            "mute_volume", "mute" ->
                toolSet.mute_volume()

            "set_brightness" -> {
                val level = intent.get("LEVEL").toIntOrNull()
                    ?: intent.get("PCT").toIntOrNull()
                    ?: 50
                toolSet.set_brightness(level)
            }

            "set_auto_brightness" -> {
                val on = intent.get("STATE").let { it == "on" || it == "true" }
                toolSet.set_auto_brightness(on)
            }

            "set_screen_timeout" -> {
                val secs = intent.get("SECS").toIntOrNull()
                    ?: intent.get("LEVEL").toIntOrNull()
                    ?: intent.get("SECONDS").toIntOrNull()
                    ?: 30
                toolSet.set_screen_timeout(secs)
            }

            "set_auto_rotate" -> {
                val on = intent.get("STATE").let { it == "on" || it == "true" }
                toolSet.set_auto_rotate(on)
            }

            "toggle_dnd" -> {
                val on = intent.get("STATE").let { it == "on" || it == "true" }
                toolSet.toggle_dnd(on)
            }

            "take_screenshot", "screenshot" ->
                toolSet.take_screenshot()

            // ── Storage management ────────────────────────────────────────────
            "get_storage_stats", "storage_stats" ->
                toolSet.get_storage_stats()

            "clear_all_cache", "clear_cache" ->
                intent.get("APP").ifBlank { intent.get("TARGET") }.let { app ->
                    if (app.isBlank()) toolSet.clear_all_cache()
                    else toolSet.clear_app_cache(app)
                }

            "clear_app_cache" ->
                toolSet.clear_app_cache(intent.get("APP"))

            "find_large_files", "large_files" -> {
                val n = intent.get("N").toIntOrNull() ?: 5
                toolSet.find_large_files(n)
            }

            "analyze_downloads", "smart_clean_downloads", "clean_downloads" ->
                toolSet.smart_clean_downloads()

            "delete_old_downloads" ->
                toolSet.delete_old_downloads()

            // ── App management ────────────────────────────────────────────────
            "force_stop_app", "force_stop" ->
                toolSet.force_stop_app(intent.get("APP"))

            "uninstall_app", "uninstall" ->
                toolSet.uninstall_app(intent.get("APP"))

            "get_app_info", "app_info" ->
                toolSet.get_app_info(intent.get("APP"))

            "get_data_usage", "data_usage" ->
                toolSet.get_data_usage()

            "list_installed_apps", "list_apps" ->
                toolSet.list_installed_apps()

            // ── Open-ended UI automation ──────────────────────────────────────
            "execute_ui_steps", "ui_steps", "ui_action" ->
                toolSet.execute_ui_steps(intent.get("STEPS"))

            "navigate_settings", "nav_settings" ->
                toolSet.navigate_settings(intent.get("TARGET"))

            // ── Unknown / fallback ────────────────────────────────────────────
            "unknown" -> {
                val input = intent.get("INPUT")
                Log.w(TAG, "Unknown intent for: \"$input\"")
                "I'm not sure how to handle: \"$input\"\n" +
                "Try: \"search zepto milk\", \"call ahmed\", \"send whatsapp mom hello\", " +
                "\"show battery detail\", \"clean my downloads\", \"set volume 50\""
            }

            else -> {
                Log.w(TAG, "Unrecognised intent: '${intent.intent}'")
                "I don't know how to perform '${intent.intent}' yet."
            }
        }
    }

    private fun normalizeCameraIntent(intent: ParsedIntent, userInput: String): ParsedIntent {
        val isPhoto = intent.intent in listOf("take_photo", "photo", "picture", "selfie")
        val isVideo = intent.intent in listOf("record_video", "video", "record")
        if (!isPhoto && !isVideo) return intent

        val params = intent.params.toMutableMap()
        if (intent.get("CAMERA").isBlank()) {
            params["CAMERA"] = inferCameraFacing(userInput)
        }
        if (isPhoto && intent.get("MODE").isBlank()) {
            params["MODE"] = "photo"
        }
        if (isPhoto && intent.get("DELAY").isBlank()) {
            params["DELAY"] = "0"
        }
        if (isVideo && intent.get("DURATION").isBlank()) {
            params["DURATION"] = "10"
        }
        return intent.copy(params = params)
    }

    private fun inferCameraFacing(userInput: String): String {
        val t = userInput.lowercase()
        return when {
            t.contains("front") || t.contains("selfie") || t.contains(" me") || t.contains(" my ") -> "front"
            t.contains("back") || t.contains("rear") -> "back"
            else -> "back"
        }
    }

    private fun inferToggleState(userInput: String): String {
        val t = userInput.lowercase()
        return if (t.contains("off") || t.contains("disable") || t.contains("turn down")) {
            "off"
        } else {
            "on"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    /** Parses "HH:MM", "H:M", "HH:MM am/pm" → (hour24, minute). Falls back to 7:00. */
    private fun parseHHMM(time: String): Pair<Int, Int> {
        val t = time.lowercase().replace(Regex("\\s*(am|pm).*"), "").trim()
        val parts = t.split(":")
        var hour   = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 7
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0

        if (time.lowercase().contains("pm") && hour < 12) hour += 12
        if (time.lowercase().contains("am") && hour == 12) hour = 0

        return Pair(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }
}
