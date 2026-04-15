package com.example.aiagent

import android.util.Log

/**
 * ToolSchema — single source of truth for all tool definitions.
 *
 * ═══════════════════════════════════════════════════════════════════════
 *  WHY THIS EXISTS
 * ═══════════════════════════════════════════════════════════════════════
 * Previously the LLM was given a 350-token system prompt full of examples
 * to produce text templates like "SEARCH zepto milk".  Gemma 4 E2B has
 * native JSON tool-calling built in — we just need to give it the tool
 * signatures and it outputs:
 *
 *   {"tool":"search","args":{"app":"zepto","q":"milk"}}
 *
 * That is structured, directly parseable, and needs ZERO examples.
 *
 * ═══════════════════════════════════════════════════════════════════════
 *  TOKEN BUDGET
 * ═══════════════════════════════════════════════════════════════════════
 * Old system prompt (with examples): ~350 tokens sent on every inference.
 * New system instruction (this file): ~110 tokens, loaded ONCE into the
 * KV-cache prefix via ConversationConfig.systemInstruction.  Subsequent
 * user messages pay ≈0 extra tokens for the system context because the
 * KV state is already populated.
 *
 * ═══════════════════════════════════════════════════════════════════════
 *  TOOL SIGNATURE FORMAT  (tool-DSL, most compact representation)
 * ═══════════════════════════════════════════════════════════════════════
 *  name(param:hint, param:hint, ...)
 *  Hints are short value examples so the model knows what to put there.
 *  Gemma 4 E2B is trained on tool-calling and infers usage from names alone;
 *  the hints just prevent hallucinated param names.
 */
object ToolSchema {

    private const val TAG = "ToolSchema"

    // ─────────────────────────────────────────────────────────────────────────
    // System instruction — injected into ConversationConfig.systemInstruction
    // so LiteRT-LM caches the KV prefix; user messages are then incremental.
    // ─────────────────────────────────────────────────────────────────────────

    private val TOOL_SIGNATURES =
        "search(app,q) " +
        "open(app) " +
        "youtube(q) " +
        "call(to) " +
        "wa_msg(to,text) " +       // WhatsApp text message — renamed from msg to match wa_* family
        "wa_call(to) " +
        "wa_video(to) " +
        "sms(to,text) " +
        "email(to,sub,body) " +
        "photo(face:front|back,mode:photo|portrait|panorama|night|pro) " +
        "video(face:front|back,secs:10) " +
        "alarm(hh:07,mm:00) " +
        "flash(on:true|false) " +
        "wifi(on:true|false) " +
        "bt(on:true|false) " +
        "battery() " +
        "device() " +
        "settings() " +
        "add_contact(name,phone) " +
        "del_contact(name)"

    /**
     * Ultra-compact system instruction (~120 tokens).
     * Rules are minimal — the model already knows JSON tool calling.
     * No examples needed; the tool signatures are self-documenting.
     *
     * KEY ADDITIONS vs original:
     *  • "No markdown. No arrays." — prevents ```json fences and [...] wrapping
     *  • "Compact, one line per call." — prevents pretty-printed multi-line JSON
     *  Both of these caused the parser to miss valid tool calls in early testing.
     */
    val SYSTEM_INSTRUCTION = buildString {
        append("Android phone controller. Output ONLY raw JSON tool calls. No prose. No markdown. No arrays.\n")
        append("Each tool call on its own line, compact: {\"tool\":\"NAME\",\"args\":{PARAMS}}\n")
        append("Multi-step: one JSON object per line, in order.\n")
        append("Strip network names (jio airtel vodafone vi bsnl) from contact names.\n")
        append("Default camera face=back. PHOTO/VIDEO open camera — never prepend open(camera).\n")
        append("TOOLS: ")
        append(TOOL_SIGNATURES)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Mapping: short JSON tool name  →  internal intent name used by ToolDispatcher
    // ─────────────────────────────────────────────────────────────────────────

    private val TOOL_TO_INTENT = mapOf(
        "search"      to "app_search",
        "open"        to "open_app",
        "youtube"     to "youtube_search",
        "call"        to "make_call",
        "wa_msg"      to "send_whatsapp",
        "wa_call"     to "whatsapp_call",
        "wa_video"    to "whatsapp_video_call",
        "sms"         to "send_sms",
        "email"       to "send_email",
        "photo"       to "take_photo",
        "video"       to "record_video",
        "alarm"       to "set_alarm",
        "flash"       to "flashlight",
        "wifi"        to "toggle_wifi",
        "bt"          to "toggle_bluetooth",
        "battery"     to "info",
        "device"      to "info",
        "settings"    to "open_settings",
        "add_contact" to "add_contact",
        "del_contact" to "delete_contact",
    )

    // ─────────────────────────────────────────────────────────────────────────
    // Mapping: JSON arg key (short)  →  UPPERCASE key ToolDispatcher expects
    // ─────────────────────────────────────────────────────────────────────────

    private val ARG_REMAP = mapOf(
        "app"   to "APP",
        "q"     to "QUERY",
        "to"    to "TO",
        "text"  to "MSG",
        "sub"   to "SUBJECT",
        "body"  to "BODY",
        "face"  to "CAMERA",
        "mode"  to "MODE",
        "secs"  to "DURATION",
        "hh"    to "HH",
        "mm"    to "MM",
        "on"    to "STATE",
        "name"  to "NAME",
        "phone" to "PHONE",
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
     *
     * Strategy: strip fences → scan character-by-character counting brace depth
     * to extract each complete {...} block → parse each block independently.
     * This is format-agnostic and never fails on whitespace / newlines.
     */
    fun parseAllToolCalls(raw: String): List<ParsedIntent> {
        // Step 1: strip markdown code fences (```json, ```)
        val cleaned = raw
            .replace(Regex("""```\w*\s*"""), "")
            .replace("```", "")
            .trim()

        // Step 2: extract all {...} blocks by brace-depth counting.
        // Works on both compact and pretty-printed JSON, and ignores prose / array brackets.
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
     * Uses explicit brace-depth tracking so it handles nested objects (e.g. "args":{...})
     * and multi-line pretty-printed JSON equally well.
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
                    // Only keep blocks that look like tool calls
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
     * Parses a single JSON tool-call line into a [ParsedIntent].
     * Uses lightweight manual parsing (no library) to keep the APK lean.
     *
     * Input:  {"tool":"search","args":{"app":"zepto","q":"milk"}}
     * Output: ParsedIntent("app_search", {APP:zepto, QUERY:milk})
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

        // battery / device → need TYPE param for the "info" intent branch
        if (toolName == "battery") params["TYPE"] = "BATTERY"
        if (toolName == "device")  params["TYPE"] = "DEVICE"

        // alarm → ToolDispatcher expects TIME="HH:MM"; merge hh + mm
        if (intent == "set_alarm") {
            val hh = params.remove("HH") ?: "07"
            val mm = params.remove("MM") ?: "00"
            params["TIME"] = "${hh.padStart(2, '0')}:${mm.padStart(2, '0')}"
        }

        // wifi/bt/flash → STATE values: true→on, false→off
        if (intent in setOf("toggle_wifi", "toggle_bluetooth", "flashlight")) {
            params["STATE"]?.let { v ->
                params["STATE"] = if (v.equals("true", ignoreCase = true) ||
                                       v.equals("on",   ignoreCase = true)) "on" else "off"
            }
        }

        Log.d(TAG, "Parsed: $toolName → $intent  params=$params")
        return ParsedIntent(intent, params)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Minimal JSON helpers — no Gson/Moshi dependency needed for this structure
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
     * Handles string values only — sufficient for our tool-call args.
     */
    private fun parseStringPairs(json: String): Map<String, String> {
        val result  = mutableMapOf<String, String>()
        val pattern = Regex(""""(\w+)"\s*:\s*"([^"]*)"""")
        pattern.findAll(json).forEach { m ->
            result[m.groupValues[1]] = m.groupValues[2]
        }
        return result
    }
}
