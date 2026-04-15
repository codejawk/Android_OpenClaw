package com.example.aiagent

import android.util.Log
import com.example.aiagent.tools.AndroidToolSet
import com.google.ai.edge.litertlm.Conversation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ToolDispatcher — orchestrates the full agent pipeline.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  PIPELINE  (3 phases, total latency target: < 3 s)
 * ═══════════════════════════════════════════════════════════════════════════
 *
 *  Phase 0 — FastParser           [ 0 ms ]   zero-LLM path
 *  ──────────────────────────────────────────────────────────────────────────
 *  Handles ~65-70% of real-world commands instantly with deterministic regex.
 *  If FastParser returns a result → skip LLM entirely, execute immediately.
 *  Only misses: multi-step commands ("call X AND message Y"), ambiguous phrasings.
 *
 *  Phase 1 — QuickLaunch          [ ~0 ms added latency ]   parallel pre-launch
 *  ──────────────────────────────────────────────────────────────────────────
 *  If a known app is mentioned, opens it in a background coroutine BEFORE
 *  waiting for the LLM.  The app is already loading while Gemma thinks.
 *  Time saved: full LLM inference time (~1.5 s) from user-perceived latency.
 *
 *  Phase 2 — ToolCallingEngine    [ ~1-2 s ]   Gemma 4 E2B JSON tool calling
 *  ──────────────────────────────────────────────────────────────────────────
 *  NEW: sends only the raw user command (~5-15 tokens) to the LLM.
 *  The system instruction (tool definitions) is already in the KV-cache
 *  prefix — the model never re-reads those 110 tokens.
 *  Output: {"tool":"search","args":{"app":"zepto","q":"milk"}}
 *  Fallback chain: JSON → template (SEARCH/CALL/…) → legacy (INTENT: |…)
 *
 *  Phase 3 — Sequential execution
 *  ──────────────────────────────────────────────────────────────────────────
 *  Each ParsedIntent is dispatched to the matching AndroidToolSet method.
 *  Smart deduplication: skips redundant app-opens already handled by Phase 1.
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
        // FastParser handles clear, single-step commands deterministically.
        // If it matches → skip LLM entirely → execute immediately → return.
        // This saves ~1.5 s for the majority of commands.
        val fastResult = FastParser.tryParse(userInput)
        if (fastResult != null) {
            Log.d(TAG, "FastParser hit — skipping LLM. Intents: ${fastResult.map { it.intent }}")
            return executeAll(fastResult, prelaunchedApp = null, userInput = userInput)
        }

        // ══════════════════════════════════════════════════════════════════════
        // PHASE 1 — QuickLaunch: parallel app pre-open
        // ══════════════════════════════════════════════════════════════════════
        // Detect a known app name (0 ms) and open it in a separate coroutine
        // so the app is already loading while the LLM (Phase 2) is thinking.
        val prelaunchedApp = QuickLaunch.detectApp(userInput)
        if (prelaunchedApp != null) {
            Log.d(TAG, "QuickLaunch: pre-opening '$prelaunchedApp' in background")
            CoroutineScope(Dispatchers.IO).launch {
                toolSet.open_app(prelaunchedApp)
            }
        }

        // ══════════════════════════════════════════════════════════════════════
        // PHASE 2 — ToolCallingEngine: Gemma 4 E2B native JSON tool calling
        // ══════════════════════════════════════════════════════════════════════
        // We pass ONLY the user command text; the system instruction (tool defs)
        // is already in the conversation's KV-cache prefix — ~0 extra tokens.
        val intents = ToolCallingEngine(conversation).selectTools(userInput)

        if (intents.isEmpty()) {
            return "I couldn't understand that.\n" +
                   "Try: \"search milk on zepto\", \"send whatsapp mom hello\", \"set alarm 7:30\""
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
            // PHOTO/VIDEO steps open the camera themselves; an explicit "open camera"
            // step from the model is therefore redundant and would double-open it.
            val isCameraOpen = intent.intent in listOf("open_app", "open") &&
                intent.get("APP").lowercase().let { it.contains("camera") || it == "cam" }
            val hasCameraAction = intents.any {
                it.intent in listOf("take_photo", "photo", "picture", "selfie",
                                    "record_video", "video", "record")
            }
            if (isCameraOpen && hasCameraAction) {
                Log.d(TAG, "Skipping redundant 'open camera' — handled by PHOTO/VIDEO step")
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

            results.add(executeIntent(intent))

            if (index < intents.lastIndex) delay(1500)
        }

        return results.joinToString("\n").ifEmpty { "Done." }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Intent → Tool mapping
    // Every intent that ToolCallingEngine or FastParser can produce must have an entry here.
    // ─────────────────────────────────────────────────────────────────────────

    private fun executeIntent(intent: ParsedIntent): String {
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

            // ── Alarm ────────────────────────────────────────────────────────
            "set_alarm", "alarm" -> {
                val (h, m) = parseHHMM(intent.get("TIME"))
                toolSet.set_alarm(h, m)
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
                "STORAGE" -> toolSet.open_storage_settings()
                else      -> toolSet.get_device_info()
            }

            // ── Connectivity & settings ───────────────────────────────────────
            "toggle_wifi" ->
                toolSet.toggle_wifi(intent.get("STATE").ifEmpty { "on" })

            "toggle_bluetooth" ->
                toolSet.toggle_bluetooth(intent.get("STATE").ifEmpty { "on" })

            "open_settings" ->
                toolSet.open_settings()

            // ── Unknown / fallback ────────────────────────────────────────────
            "unknown" -> {
                val input = intent.get("INPUT")
                Log.w(TAG, "Unknown intent for: \"$input\"")
                "I'm not sure how to handle: \"$input\"\n" +
                "Try: \"search zepto milk\", \"call ahmed\", \"send whatsapp mom hello\", " +
                "\"add contact John 9876543210\", \"set alarm 07:30\""
            }

            else -> {
                Log.w(TAG, "Unrecognised intent: '${intent.intent}'")
                "I don't know how to perform '${intent.intent}' yet."
            }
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
