package com.example.aiagent

/**
 * ParsedIntent — one action step extracted from the LLM's structured plan.
 *
 * Supports TWO output formats from the LLM:
 *
 * NEW (simple, fast) format — one keyword per line:
 *   SEARCH zepto milk
 *   CALL asma
 *   PHOTO front portrait
 *   MSG mom dinner is ready
 *
 * LEGACY (pipe-separated INTENT:) format — kept as fallback:
 *   INTENT: youtube_search | QUERY: Iran US war
 *   INTENT: send_whatsapp  | TO: mom | MSG: check this out
 *
 * @param intent  lowercase action name, e.g. "youtube_search", "send_whatsapp"
 * @param params  key→value map, keys are UPPERCASE, e.g. "QUERY" → "Iran US war"
 */
data class ParsedIntent(
    val intent: String,
    val params: Map<String, String>
) {
    /** Case-insensitive parameter lookup. Returns empty string if missing. */
    fun get(key: String): String =
        params[key.uppercase()]
            ?: params[key.lowercase()]
            ?: ""

    companion object {

        // ──────────────────────────────────────────────────────────────────────
        // NEW: simple flat-token format parser
        // ──────────────────────────────────────────────────────────────────────

        /**
         * Parses the compact LLM output produced by the new short system prompt.
         *
         * Each non-blank line is one command: KEYWORD [arg1] [arg2] ...
         *   SEARCH zepto milk            → app_search  {APP:zepto, QUERY:milk}
         *   CALL ahmed                   → make_call   {TO:ahmed}
         *   MSG mom dinner is ready      → send_whatsapp {TO:mom, MSG:dinner is ready}
         *   PHOTO front portrait         → take_photo  {CAMERA:front, MODE:portrait}
         *   etc.
         *
         * Lines that don't start with a known keyword are silently ignored, so
         * any LLM prose won't pollute the result.
         */
        fun parseSimple(raw: String): List<ParsedIntent> {
            return raw.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line -> parseSimpleLine(line) }
        }

        private fun parseSimpleLine(line: String): ParsedIntent? {
            // Split into tokens — first token is the command keyword
            val tokens = line.split(Regex("\\s+"))
            if (tokens.isEmpty()) return null

            val cmd = tokens[0].uppercase()

            // Helper to safely get optional tokens
            fun arg(i: Int, default: String = "") = tokens.getOrElse(i) { default }
            // Join tokens from index i onward as a single string
            fun rest(fromIdx: Int) = tokens.drop(fromIdx).joinToString(" ")

            return when (cmd) {
                "OPEN"     -> ParsedIntent("open_app",
                    mapOf("APP" to rest(1)))

                "YOUTUBE"  -> ParsedIntent("youtube_search",
                    mapOf("QUERY" to rest(1)))

                "SEARCH"   -> ParsedIntent("app_search",
                    mapOf("APP" to arg(1), "QUERY" to rest(2)))

                "CALL"     -> ParsedIntent("make_call",
                    mapOf("TO" to rest(1)))

                "MSG"      -> ParsedIntent("send_whatsapp",
                    mapOf("TO" to arg(1), "MSG" to rest(2)))

                "WA_MSG"   -> ParsedIntent("send_whatsapp",
                    mapOf("TO" to arg(1), "MSG" to rest(2)))

                "WA_CALL"  -> ParsedIntent("whatsapp_call",
                    mapOf("TO" to rest(1)))

                "WA_VIDEO" -> ParsedIntent("whatsapp_video_call",
                    mapOf("TO" to rest(1)))

                "SMS"      -> ParsedIntent("send_sms",
                    mapOf("TO" to arg(1), "MSG" to rest(2)))

                "CONTACT"  -> ParsedIntent("add_contact",
                    mapOf("NAME" to arg(1), "PHONE" to arg(2)))

                "DELETE"   -> ParsedIntent("delete_contact",
                    mapOf("TARGET" to rest(1)))

                "EMAIL"    -> ParsedIntent("send_email",
                    mapOf("TO" to arg(1), "SUBJECT" to arg(2, "Regarding"), "BODY" to rest(3)))

                "ALARM"    -> ParsedIntent("set_alarm",
                    mapOf("TIME" to arg(1, "07:00")))

                "PHOTO"    -> ParsedIntent("take_photo",
                    mapOf(
                        "CAMERA" to arg(1, "back").lowercase(),
                        "MODE"   to arg(2, "photo").lowercase(),
                        "DELAY"  to arg(3, "0")
                    ))

                "VIDEO"    -> ParsedIntent("record_video",
                    mapOf(
                        "CAMERA"   to arg(1, "back").lowercase(),
                        "DURATION" to arg(2, "5")
                    ))

                "FLASH"    -> ParsedIntent("flashlight",
                    mapOf("STATE" to arg(1, "on").lowercase()))

                "INFO"     -> ParsedIntent("info", 
                    mapOf("TYPE" to arg(1, "DEVICE").uppercase()))
                
                "BATTERY"  -> ParsedIntent("info", mapOf("TYPE" to "BATTERY"))
                "STORAGE"  -> ParsedIntent("info", mapOf("TYPE" to "STORAGE"))
                "WIFI"     -> ParsedIntent("toggle_wifi", mapOf("STATE" to arg(1, "on")))
                "BLUETOOTH"-> ParsedIntent("toggle_bluetooth", mapOf("STATE" to arg(1, "on")))
                "SETTINGS" -> ParsedIntent("open_settings", emptyMap())

                else -> null   // unknown keyword — ignore
            }
        }

        // ──────────────────────────────────────────────────────────────────────
        // LEGACY: pipe-separated INTENT: format parser (kept as fallback)
        // ──────────────────────────────────────────────────────────────────────

        /**
         * Parses the legacy LLM output format into a list of ParsedIntents.
         *
         * Each line that contains "INTENT:" is treated as one action step.
         * Parameters are separated by " | " and split on the first ":".
         *
         * Example input:
         *   INTENT: add_contact | NAME: john | PHONE: 9876543210
         *   INTENT: make_call | TO: john
         */
        fun parseAll(raw: String): List<ParsedIntent> {
            return raw.lines()
                .filter { it.contains("INTENT:", ignoreCase = true) }
                .mapNotNull { line -> parseLegacyLine(line.trim()) }
        }

        private fun parseLegacyLine(line: String): ParsedIntent? {
            // Split on " | " to get individual key:value segments
            val segments = line.split(Regex("""\s*\|\s*"""))
            if (segments.isEmpty()) return null

            // First segment must contain "INTENT:"
            val intentSegment = segments.firstOrNull {
                it.contains("INTENT:", ignoreCase = true)
            } ?: return null

            val intent = intentSegment
                .replace(Regex("(?i)intent:\\s*"), "")
                .trim()
                .lowercase()
                .replace(" ", "_")   // normalise spaces → underscores

            if (intent.isEmpty()) return null

            // Remaining segments are params
            val params = mutableMapOf<String, String>()
            segments.drop(1).forEach { seg ->
                val colon = seg.indexOf(':')
                if (colon > 0) {
                    val key   = seg.substring(0, colon).trim().uppercase()
                    val value = seg.substring(colon + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) params[key] = value
                }
            }

            return ParsedIntent(intent, params)
        }
    }
}
