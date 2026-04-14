package com.example.aiagent

import android.util.Log
import com.example.aiagent.tools.AndroidToolSet
import com.google.ai.edge.litertlm.Conversation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ToolDispatcher — the executor that runs the agent's plan.
 *
 * Pipeline:
 *   User input  →  PromptNormalizer (LLM)  →  List<ParsedIntent>  →  execute sequentially
 *
 * The LLM always runs first and produces a structured plan. ToolDispatcher never
 * tries to guess intent itself — it only maps intent names to tool calls.
 * This keeps execution simple, deterministic, and easy to extend.
 *
 * Adding a new action = add one `when` branch + implement the tool in AndroidToolSet.
 */
class ToolDispatcher(
    private val conversation: Conversation,
    private val toolSet: AndroidToolSet
) {
    private val TAG = "ToolDispatcher"

    suspend fun sendMessage(userInput: String): String {
        Log.d(TAG, "Input: $userInput")

        // ── Phase 1: Instant app pre-launch ───────────────────────────────────
        // Scan input for a known app name (~0ms). If found, open it IMMEDIATELY
        // so the app is already launching while the LLM (1-2s) processes the command.
        // This shaves the full LLM inference time off the "time to first visible action".
        //
        //   Without parallel:  [LLM 1.5s] → open app → wait for load → search  ≈ 5s
        //   With parallel:     open app NOW + [LLM 1.5s in background] → search ≈ 3s
        val prelaunchedApp = QuickLaunch.detectApp(userInput)
        if (prelaunchedApp != null) {
            Log.d(TAG, "Phase1 pre-launch: $prelaunchedApp")
            // Launch in a separate coroutine so open_app (which scans installed apps
            // and may take 1-2s) does NOT block the LLM from starting immediately.
            CoroutineScope(Dispatchers.IO).launch { toolSet.open_app(prelaunchedApp) }
        }

        // ── Phase 2: LLM produces the full structured plan ────────────────────
        // The LLM is the sole "brain" — it understands ANY phrasing and returns 
        // the exact sequence of steps.
        val intents = PromptNormalizer(conversation).normalize(userInput)

        if (intents.isEmpty()) {
            return "I couldn't understand that.\nTry: \"search milk on zepto\", \"send whatsapp mom hello\", \"set alarm 7:30\""
        }

        Log.d(TAG, "Executing ${intents.size} step(s): ${intents.map { it.intent }}")

        // ── Phase 3: Execute each step sequentially ───────────────────────────
        val results = mutableListOf<String>()
        intents.forEachIndexed { index, intent ->
            if (intents.size > 1) Log.d(TAG, "Step ${index + 1}/${intents.size}: ${intent.intent}")

            // Skip a redundant open_app in two cases:
            //  A) We already pre-launched this app in Phase 1.
            //  B) This is "open camera" but a PHOTO or VIDEO step exists elsewhere
            //     in the plan — those steps open the camera themselves.
            val isCameraOpenIntent = intent.intent in listOf("open_app", "open") &&
                intent.get("APP").lowercase().let { it.contains("camera") || it == "cam" }
            val hasCameraAction = intents.any {
                it.intent in listOf("take_photo", "photo", "picture", "selfie", "record_video", "video", "record")
            }
            if (isCameraOpenIntent && hasCameraAction) {
                Log.d(TAG, "Skipping redundant 'open camera' — camera will be opened by the PHOTO/VIDEO step")
                return@forEachIndexed
            }

            if (prelaunchedApp != null &&
                intent.intent in listOf("open_app", "open") &&
                intent.get("APP").lowercase().let { req ->
                    req == prelaunchedApp || req.contains(prelaunchedApp) || prelaunchedApp.contains(req)
                }
            ) {
                Log.d(TAG, "Skipping redundant open_app for '${intent.get("APP")}' (already pre-launched)")
                return@forEachIndexed
            }

            val result = executeIntent(intent)
            results.add(result)

            if (index < intents.lastIndex) delay(1500)
        }

        return results.joinToString("\n").ifEmpty { "Done." }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Intent → Tool mapping
    // Every intent the LLM can produce must have an entry here.
    // ──────────────────────────────────────────────────────────────────────────

    private fun executeIntent(intent: ParsedIntent): String {
        Log.d(TAG, "Execute: ${intent.intent}  params=${intent.params}")

        return when (intent.intent) {

            // ── YouTube search ───────────────────────────────────────────────
            "youtube_search", "search_youtube" ->
                toolSet.search_youtube(intent.get("QUERY"))

            // ── In-app search (zepto, blinkit, amazon, etc.) ─────────────────
            "app_search" ->
                toolSet.app_search(intent.get("APP"), intent.get("QUERY"))

            // ── Open any app ─────────────────────────────────────────────────
            "open_app", "open" ->
                toolSet.open_app(intent.get("APP"))

            // ── Contacts ─────────────────────────────────────────────────────
            "add_contact", "add_contacts", "save_contact", "create_contact" ->
                toolSet.add_contact(intent.get("NAME"), intent.get("PHONE"))

            "delete_contact" ->
                toolSet.delete_contact(intent.get("TARGET"))

            // ── Phone call ───────────────────────────────────────────────────
            "make_call", "call", "dial" ->
                toolSet.make_call(intent.get("TO"))

            // ── WhatsApp message ─────────────────────────────────────────────
            "send_whatsapp", "whatsapp_message", "whatsapp" ->
                toolSet.send_whatsapp(intent.get("TO"), intent.get("MSG"))

            // ── WhatsApp voice call ───────────────────────────────────────────
            "whatsapp_call", "wa_call" ->
                toolSet.whatsapp_call(intent.get("TO"))

            // ── WhatsApp video call ───────────────────────────────────────────
            "whatsapp_video_call", "wa_video_call", "video_call" ->
                toolSet.whatsapp_video_call(intent.get("TO"))

            // ── Email ────────────────────────────────────────────────────────
            "send_email", "email" ->
                toolSet.send_email(intent.get("TO"), intent.get("SUBJECT"), intent.get("BODY"))

            // ── SMS ──────────────────────────────────────────────────────────
            "send_sms", "sms" ->
                toolSet.send_sms(intent.get("TO"), intent.get("MSG"))

            // ── Alarm ────────────────────────────────────────────────────────
            "set_alarm", "alarm" -> {
                val (h, m) = parseHHMM(intent.get("TIME"))
                toolSet.set_alarm(h, m)
            }

            // ── Camera — photo ────────────────────────────────────────────────
            "take_photo", "photo", "picture", "selfie" -> {
                val camera = intent.get("CAMERA").ifEmpty { "back" }
                val mode   = intent.get("MODE").ifEmpty { "photo" }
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

            // ── System Info & Settings ────────────────────────────────────────
            "get_device_info", "device_info" ->
                toolSet.get_device_info()

            "get_battery_level", "battery_info" ->
                toolSet.get_battery_level()

            "info" -> {
                when (intent.get("TYPE").uppercase()) {
                    "BATTERY" -> toolSet.get_battery_level()
                    "STORAGE" -> toolSet.open_storage_settings()
                    else -> toolSet.get_device_info()
                }
            }

            "toggle_wifi" ->
                toolSet.toggle_wifi(intent.get("STATE").ifEmpty { "on" })

            "toggle_bluetooth" ->
                toolSet.toggle_bluetooth(intent.get("STATE").ifEmpty { "on" })

            "open_settings" ->
                toolSet.open_settings()

            // ── Unknown / fallback ────────────────────────────────────────────
            "unknown" -> {
                val input = intent.get("INPUT")
                Log.w(TAG, "Unknown intent for: $input")
                "I'm not sure how to handle: \"$input\"\n" +
                "Try: \"open youtube search cats\", \"send whatsapp mom hello\", " +
                "\"add contact John 9876543210\", \"set alarm 07:30\""
            }

            else -> {
                Log.w(TAG, "Unrecognised intent: ${intent.intent}")
                "I don't know how to perform '${intent.intent}' yet."
            }
        }
    }

    /** Parses "HH:MM", "H:M", "HH:MM am/pm" → (hour24, minute). Falls back to 7:00. */
    private fun parseHHMM(time: String): Pair<Int, Int> {
        val t = time.lowercase().replace(Regex("\\s*(am|pm).*"), "").trim()
        val parts = t.split(":")
        var hour   = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 7
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0

        // 12-hour → 24-hour
        if (time.lowercase().contains("pm") && hour < 12) hour += 12
        if (time.lowercase().contains("am") && hour == 12) hour = 0

        return Pair(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }
}
