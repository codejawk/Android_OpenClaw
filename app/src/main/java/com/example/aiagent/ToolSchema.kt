package com.example.aiagent

import android.util.Log

/**
 * ToolSchema — single source of truth for all tool definitions.
 *
 * ═══════════════════════════════════════════════════════════════════════
 *  WHY THIS EXISTS
 * ═══════════════════════════════════════════════════════════════════════
 * Gemma 4 E2B has native JSON tool-calling built in.  We give it compact
 * tool signatures and it outputs:
 *
 *   {"tool":"search","args":{"app":"zepto","q":"milk"}}
 *
 * That is structured, directly parseable, and needs ZERO examples.
 *
 * ═══════════════════════════════════════════════════════════════════════
 *  TOKEN BUDGET
 * ═══════════════════════════════════════════════════════════════════════
 * The system instruction is loaded ONCE into the KV-cache prefix via
 * ConversationConfig.systemInstruction.  Subsequent user messages pay
 * ≈ 0 extra tokens for the system context.
 */
object ToolSchema {

    private const val TAG = "ToolSchema"

    // ─────────────────────────────────────────────────────────────────────────
    // Tool signatures — ultra-compact DSL loaded into the KV-cache prefix once
    // ─────────────────────────────────────────────────────────────────────────

    private val TOOL_SIGNATURES =
        // ── App / search / media ────────────────────────────────────────────
        "search(app,q) " +
        "open(app) " +
        "youtube(q) " +
        // ── Communication ───────────────────────────────────────────────────
        "call(to) " +
        "wa_msg(to,text) " +
        "wa_call(to) " +
        "wa_video(to) " +
        "sms(to,text) " +
        "email(to,sub,body) " +
        "gmail_inbox() " +          // open Gmail and tap the first/latest email
        "recent_calls(n:5) " +      // show last N calls from call log
        "read_sms(from,n:5) " +     // read last N SMS from contact or inbox
        // ── Contacts ────────────────────────────────────────────────────────
        "add_contact(name,phone) " +
        "del_contact(name) " +
        // ── Camera ──────────────────────────────────────────────────────────
        // face and mode are REQUIRED — always include them with their default values
        "photo(face:\"back\",mode:\"photo\") " +
        "video(face:\"back\",secs:10) " +
        // ── Alarms / timer / flashlight ─────────────────────────────────────
        "alarm(hh:07,mm:00) " +
        "timer(mins:5,label:\"\") " +
        "flash(on:true|false) " +
        // ── Connectivity ────────────────────────────────────────────────────
        "wifi(on:true|false) " +
        "bt(on:true|false) " +
        "airplane(on:true|false) " +
        // ── System info ─────────────────────────────────────────────────────
        "battery() " +
        "battery_detail() " +
        "device() " +
        "storage() " +
        "settings() " +
        // ── Display & sound ─────────────────────────────────────────────────
        "volume(pct:0-100) " +
        "mute() " +
        "brightness(pct:0-100) " +
        "auto_brightness(on:true|false) " +
        "screen_timeout(secs:30) " +
        "auto_rotate(on:true|false) " +
        "dnd(on:true|false) " +
        "screenshot() " +
        // ── Battery management ───────────────────────────────────────────────
        "battery_saver(on:true|false) " +
        "close_bg_apps() " +
        // ── Storage management ───────────────────────────────────────────────
        "clear_cache() " +
        "clear_app_cache(app) " +
        "large_files(n:5) " +
        "analyze_downloads() " +
        "clean_downloads() " +
        "delete_old_downloads() " +
        // ── App management ───────────────────────────────────────────────────
        "force_stop(app) " +
        "uninstall(app) " +
        "app_info(app) " +
        "data_usage() " +
        "list_apps() " +
        // ── Open-ended UI automation ─────────────────────────────────────────
        "ui_steps(steps) " +
        "nav_settings(target) " +
        // ── Maps ────────────────────────────────────────────────────────────
        "maps(to) " +
        // ── Collage widget ───────────────────────────────────────────────────
        // year=0 → all time; month=0 → entire year; n=9 default
        "collage(year:0,month:0,n:9)"

    /**
     * Ultra-compact system instruction (~180 tokens), loaded once into KV-cache.
     *
     * Rules:
     *  - Output ONLY raw JSON tool calls, no prose, no markdown, no arrays.
     *  - Each tool call on its own line: {"tool":"NAME","args":{PARAMS}}
     *  - Multi-step: one JSON object per line, in order.
     *  - Default camera face=back.
     *  - PHOTO/VIDEO open camera — never prepend open(camera).
     *  - Strip network names (jio airtel vodafone vi bsnl) from contact names.
     */
    val SYSTEM_INSTRUCTION = buildString {
        append("Android phone controller. Output ONLY raw JSON tool calls. No prose. No markdown. No arrays.\n")
        append("Each tool call on its own line, compact: {\"tool\":\"NAME\",\"args\":{PARAMS}}\n")
        append("Multi-step: one JSON object per line, in order.\n")
        append("Infer the user's practical goal from natural language; do not choose unrelated tools.\n")
        append("Strip network names (jio airtel vodafone vi bsnl) from contact names.\n")
        append("TOOL MEANINGS:\n")
        append("  mute=silence media/ring volume. dnd=avoid interruptions/notifications/calls.\n")
        append("  close_bg_apps=only when user asks close/kill/clear recent/background apps or free RAM; not for meetings.\n")
        append("  battery_saver=power saving/low battery/save battery. brightness dims screen.\n")
        append("  clear_app_cache(app)=clear cache for one named app; do not open that app.\n")
        append("  analyze_downloads=report files/duplicates/old downloads; never deletes.\n")
        append("SITUATION INFERENCE:\n")
        append("  meeting/class/cinema/focus/do not disturb/busy → dnd(on=true) and mute().\n")
        append("  save battery/low battery/optimize battery → close_bg_apps(), battery_saver(on=true), brightness(pct=30).\n")
        append("  night/sleep → mute(), dnd(on=true), brightness(pct=20), screen_timeout(secs=30).\n")
        // Camera rules — critical: face must always be output, open(camera) never emitted
        append("CAMERA RULES:\n")
        append("  1. photo and video ALWAYS include face arg. Default face=back.\n")
        append("  2. front/selfie/front camera/self → face=\"front\"\n")
        append("  3. back/rear/back camera → face=\"back\"\n")
        append("  4. NEVER call open(camera) before photo or video. They open camera by themselves.\n")
        append("EXAMPLES:\n")
        append("  'take selfie' → {\"tool\":\"photo\",\"args\":{\"face\":\"front\",\"mode\":\"photo\"}}\n")
        append("  'take photo from front camera' → {\"tool\":\"photo\",\"args\":{\"face\":\"front\",\"mode\":\"photo\"}}\n")
        append("  'take a photo' → {\"tool\":\"photo\",\"args\":{\"face\":\"back\",\"mode\":\"photo\"}}\n")
        append("  'record 10 sec video' → {\"tool\":\"video\",\"args\":{\"face\":\"back\",\"secs\":10}}\n")
        append("  'whatsapp call Gori new' → {\"tool\":\"wa_call\",\"args\":{\"to\":\"Gori new\"}}\n")
        append("  'whatsapp video call Farhan' → {\"tool\":\"wa_video\",\"args\":{\"to\":\"Farhan\"}}\n")
        append("  'video call mom on whatsapp' → {\"tool\":\"wa_video\",\"args\":{\"to\":\"mom\"}}\n")
        append("  'open Gmail and read first email' → {\"tool\":\"gmail_inbox\",\"args\":{}}\n")
        append("For check/analyze/scan downloads use analyze_downloads. Never use delete_old_downloads unless user explicitly says delete.\n")
        append("  'set timer 5 minutes' → {\"tool\":\"timer\",\"args\":{\"mins\":5,\"label\":\"\"}}\n")
        append("  'navigate to Connaught Place' → {\"tool\":\"maps\",\"args\":{\"to\":\"Connaught Place\"}}\n")
        append("  'show recent calls' → {\"tool\":\"recent_calls\",\"args\":{\"n\":5}}\n")
        append("  'read sms from Mom' → {\"tool\":\"read_sms\",\"args\":{\"from\":\"Mom\",\"n\":5}}\n")
        append("COLLAGE RULES: collage puts random photos on home screen widget. year/month are integers.\n")
        append("  'random collage' → {\"tool\":\"collage\",\"args\":{\"year\":0,\"month\":0,\"n\":9}}\n")
        append("  'collage from 2025' → {\"tool\":\"collage\",\"args\":{\"year\":2025,\"month\":0,\"n\":9}}\n")
        append("  'collage from June 2024' → {\"tool\":\"collage\",\"args\":{\"year\":2024,\"month\":6,\"n\":9}}\n")
        append("  'make a collage of my photos from December 2023' → {\"tool\":\"collage\",\"args\":{\"year\":2023,\"month\":12,\"n\":9}}\n")
        append("For volume/brightness use integer 0-100. For on/off flags use true/false strings.\n")
        append("TOOLS: ")
        append(TOOL_SIGNATURES)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Mapping: short JSON tool name  →  internal intent name used by ToolDispatcher
    // ─────────────────────────────────────────────────────────────────────────

    private val TOOL_TO_INTENT = mapOf(
        // App / search
        "search"           to "app_search",
        "open"             to "open_app",
        "youtube"          to "youtube_search",
        // Communication
        "call"             to "make_call",
        "wa_msg"           to "send_whatsapp",
        "wa_call"          to "whatsapp_call",
        "wa_video"         to "whatsapp_video_call",
        "sms"              to "send_sms",
        "email"            to "send_email",
        "gmail_inbox"      to "open_gmail_inbox",
        "recent_calls"     to "get_recent_calls",
        "read_sms"         to "read_sms",
        // Contacts
        "add_contact"      to "add_contact",
        "del_contact"      to "delete_contact",
        // Camera
        "photo"            to "take_photo",
        "video"            to "record_video",
        // Alarm / timer / flash
        "alarm"            to "set_alarm",
        "timer"            to "set_timer",
        "flash"            to "flashlight",
        // Connectivity
        "wifi"             to "toggle_wifi",
        "bt"               to "toggle_bluetooth",
        "airplane"         to "toggle_airplane_mode",
        // System info
        "battery"          to "info",
        "battery_detail"   to "battery_detail",
        "device"           to "info",
        "storage"          to "info",
        "settings"         to "open_settings",
        // Display & sound
        "volume"           to "set_volume",
        "mute"             to "mute_volume",
        "brightness"       to "set_brightness",
        "auto_brightness"  to "set_auto_brightness",
        "screen_timeout"   to "set_screen_timeout",
        "auto_rotate"      to "set_auto_rotate",
        "dnd"              to "toggle_dnd",
        "screenshot"       to "take_screenshot",
        // Battery management
        "battery_saver"    to "toggle_battery_saver",
        "close_bg_apps"    to "close_bg_apps",
        // Storage management
        "clear_cache"      to "clear_all_cache",
        "clear_app_cache"  to "clear_app_cache",
        "large_files"      to "find_large_files",
        "analyze_downloads" to "analyze_downloads",
        "clean_downloads"  to "smart_clean_downloads",
        "delete_old_downloads" to "delete_old_downloads",
        // App management
        "force_stop"       to "force_stop_app",
        "uninstall"        to "uninstall_app",
        "app_info"         to "get_app_info",
        "data_usage"       to "get_data_usage",
        "list_apps"        to "list_installed_apps",
        // Open-ended UI
        "ui_steps"         to "execute_ui_steps",
        "nav_settings"     to "navigate_settings",
        "maps"             to "navigate_maps",
        "collage"          to "make_collage",
    )

    // ─────────────────────────────────────────────────────────────────────────
    // Mapping: JSON arg key (short)  →  UPPERCASE key ToolDispatcher expects
    // ─────────────────────────────────────────────────────────────────────────

    private val ARG_REMAP = mapOf(
        "app"    to "APP",
        "q"      to "QUERY",
        "to"     to "TO",
        "text"   to "MSG",
        "sub"    to "SUBJECT",
        "body"   to "BODY",
        "face"   to "CAMERA",
        "mode"   to "MODE",
        "secs"   to "DURATION",
        "hh"     to "HH",
        "mm"     to "MM",
        "on"     to "STATE",
        "name"   to "NAME",
        "phone"  to "PHONE",
        "pct"    to "LEVEL",
        "n"      to "N",
        "steps"  to "STEPS",
        "target" to "TARGET",
        "mins"   to "MINS",
        "label"  to "LABEL",
        "from"   to "FROM",
        "year"   to "YEAR",
        "month"  to "MONTH",
    )

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Extracts all tool-call JSON objects from [raw] LLM output and converts
     * each to a [ParsedIntent] that ToolDispatcher already knows how to execute.
     *
     * Robust against all model output variations observed in the wild:
     *
     *  ✓ Compact single-line:   {"tool":"youtube","args":{"q":"cats"}}
     *  ✓ Pretty-printed:        {\n  "tool": "youtube",\n  "args": {...}\n}
     *  ✓ Markdown code fences:  ```json\n{...}\n```
     *  ✓ Wrapped in array:      [{...}, {...}]
     *  ✓ Multiple objects:      {...}\n{...}
     */
    fun parseAllToolCalls(raw: String): List<ParsedIntent> {
        // Step 1: strip markdown code fences
        val cleaned = raw
            .replace(Regex("""```\w*\s*"""), "")
            .replace("```", "")
            .trim()

        // Step 2: extract all {...} blocks by brace-depth counting
        val blocks = extractJsonBlocks(cleaned)
        Log.d(TAG, "Found ${blocks.size} JSON block(s) in LLM output")

        // Step 3: parse each block into a ParsedIntent
        return blocks.mapNotNull { block ->
            try {
                parseToolCall(block)
            } catch (e: Exception) {
                Log.w(TAG, "Could not parse tool-call block: ${block.take(80)} — ${e.message}")
                null
            }
        }
    }

    /**
     * Scans [text] and returns every complete `{...}` block that contains a "tool" key.
     * Uses explicit brace-depth tracking so it handles nested objects and multi-line JSON.
     */
    private fun extractJsonBlocks(text: String): List<String> {
        val results = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '{') {
                var depth = 0
                var end   = -1
                for (j in i until text.length) {
                    when (text[j]) {
                        '{'  -> depth++
                        '}'  -> {
                            depth--
                            if (depth == 0) { end = j; break }
                        }
                    }
                }
                if (end >= 0) {
                    val block = text.substring(i, end + 1)
                    if (block.contains("\"tool\"")) results.add(block)
                    i = end + 1
                } else {
                    break // unclosed brace — give up scanning
                }
            } else {
                i++
            }
        }
        return results
    }

    /**
     * Parses a single JSON tool-call block into a [ParsedIntent].
     */
    fun parseToolCall(json: String): ParsedIntent? {
        val toolName = extractString(json, "tool") ?: return null
        val intent   = TOOL_TO_INTENT[toolName] ?: toolName.replace("-", "_")

        val argsBlock = extractArgsBlock(json) ?: "{}"
        val rawArgs   = parseStringPairs(argsBlock)

        // Remap short JSON arg keys → UPPERCASE param keys ToolDispatcher expects
        val params = mutableMapOf<String, String>()
        rawArgs.forEach { (k, v) ->
            val key = ARG_REMAP[k] ?: k.uppercase()
            params[key] = v
        }

        // ── Tool-specific param fixups ─────────────────────────────────────

        // battery / device / storage → need TYPE param for the "info" intent branch
        if (toolName == "battery") params["TYPE"] = "BATTERY"
        if (toolName == "device")  params["TYPE"] = "DEVICE"
        if (toolName == "storage") params["TYPE"] = "STORAGE"

        // alarm → ToolDispatcher expects TIME="HH:MM"; merge hh + mm
        if (intent == "set_alarm") {
            val hh = params.remove("HH") ?: "07"
            val mm = params.remove("MM") ?: "00"
            params["TIME"] = "${hh.padStart(2, '0')}:${mm.padStart(2, '0')}"
        }

        // wifi/bt/flash/airplane/dnd/battery_saver/auto_brightness/auto_rotate
        // STATE values: true→on, false→off
        val boolIntents = setOf(
            "toggle_wifi", "toggle_bluetooth", "flashlight",
            "toggle_airplane_mode", "toggle_dnd", "toggle_battery_saver",
            "set_auto_brightness", "set_auto_rotate"
        )
        if (intent in boolIntents) {
            if (params["STATE"].isNullOrBlank()) {
                val looseState = rawArgs["on"]
                    ?: rawArgs["state"]
                    ?: rawArgs["enabled"]
                    ?: rawArgs["true"]
                if (looseState != null) params["STATE"] = looseState
            }
            params["STATE"]?.let { v ->
                params["STATE"] = if (v.equals("true", ignoreCase = true) ||
                                       v.equals("on",   ignoreCase = true)) "on" else "off"
            }
        }

        // volume/brightness/screen_timeout — LEVEL param from pct/secs
        if (intent in setOf("set_volume", "set_brightness")) {
            params["LEVEL"] = params["LEVEL"] ?: params["PCT"] ?: "50"
        }
        if (intent == "set_screen_timeout") {
            params["SECS"] = params["SECS"] ?: params["LEVEL"] ?: "30"
        }

        Log.d(TAG, "Parsed: $toolName → $intent  params=$params")
        return ParsedIntent(intent, params)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Minimal JSON helpers
    // ─────────────────────────────────────────────────────────────────────────

    /** Extract the string value for [key] from a flat JSON object. */
    private fun extractString(json: String, key: String): String? {
        val pattern = Regex(""""$key"\s*:\s*"([^"]+)"""")
        return pattern.find(json)?.groupValues?.getOrNull(1)
    }

    /** Extract the full `{...}` block that is the value of "args". */
    private fun extractArgsBlock(json: String): String? {
        val argsIdx = json.indexOf("\"args\"")
        if (argsIdx < 0) return null
        val braceIdx = json.indexOf('{', argsIdx)
        if (braceIdx < 0) return null

        var depth = 0
        for (i in braceIdx until json.length) {
            when (json[i]) {
                '{'  -> depth++
                '}'  -> {
                    depth--
                    if (depth == 0) return json.substring(braceIdx, i + 1)
                }
            }
        }
        return null
    }

    /**
     * Parse all "key":"value" pairs from a simple JSON object.
     * Also handles numeric values (no quotes) for volume/brightness/timeout.
     */
    private fun parseStringPairs(json: String): Map<String, String> {
        val result  = mutableMapOf<String, String>()
        // String values: "key":"value"
        val strPat = Regex(""""(\w+)"\s*:\s*"([^"]*)"""")
        strPat.findAll(json).forEach { m ->
            result[m.groupValues[1]] = m.groupValues[2]
        }
        // Numeric values: "key":123  or  "key":true/false  (only if not already set)
        val numPat = Regex(""""(\w+)"\s*:\s*([0-9]+|true|false)""")
        numPat.findAll(json).forEach { m ->
            val k = m.groupValues[1]
            if (!result.containsKey(k)) result[k] = m.groupValues[2]
        }
        // Tolerate malformed model output like {true:false}; use the value later
        // as a boolean STATE fallback for tools such as battery_saver.
        val looseBoolPat = Regex("""\b(\w+)\s*:\s*(true|false)\b""")
        looseBoolPat.findAll(json).forEach { m ->
            val k = m.groupValues[1]
            if (!result.containsKey(k)) result[k] = m.groupValues[2]
        }
        return result
    }
}
