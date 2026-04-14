package com.example.aiagent

import android.util.Log

/**
 * LocalParser — a fast, regex-based intent recognizer.
 * 
 * If the user's command matches a known pattern, we skip the LLM entirely.
 * This reduces latency from ~5-10s down to <10ms for common tasks.
 */
class LocalParser {
    private val TAG = "LocalParser"

    fun parse(input: String): List<ParsedIntent>? {
        val cleanInput = input.trim().lowercase()
        
        // 1. SPECIFIC YouTube Search: Must mention "youtube" or "yt"
        // Patterns: "open youtube and search X", "search X on youtube", "youtube search X"
        val ytRegex = Regex("""(?:open\s+)?(?:youtube|yt)\s+(?:and\s+)?search\s+(?:for\s+)?(.+)|search\s+(?:for\s+)?(.+?)\s+on\s+(?:youtube|yt)""")
        ytRegex.find(cleanInput)?.let { match ->
            val query = match.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } 
                     ?: match.groupValues.getOrNull(2)
            if (query != null && query.trim().isNotEmpty()) {
                return listOf(ParsedIntent("youtube_search", mapOf("QUERY" to query.trim())))
            }
        }

        // 2. App Search: "open Y and search for X", "search for X on Y", "check for X on Y"
        // Avoid matching "youtube" here as it's handled above specifically.
        val appSearchRegex = Regex("""open\s+((?!youtube|yt).+?)\s+and\s+(?:search|find|check)\s+(?:for\s+)?(.+)|(?:search|find|check)\s+(?:for\s+)?(.+?)\s+on\s+((?!youtube|yt).+)""")
        appSearchRegex.find(cleanInput)?.let { match ->
            val app: String
            val query: String
            
            if (match.groupValues[1].isNotEmpty()) {
                app = match.groupValues[1].trim()
                query = match.groupValues[2].trim()
            } else {
                query = match.groupValues[3].trim()
                app = match.groupValues[4].trim()
            }

            if (app.isNotEmpty() && query.isNotEmpty()) {
                val finalQuery = cleanSearchQuery(query)
                return listOf(ParsedIntent("app_search", mapOf("APP" to app, "QUERY" to finalQuery)))
            }
        }

        // 3. Save Contact: "save contact X Y", "add contact X Y"
        val saveContactRegex = Regex("""(?:save|add)\s+contacts?\s+(.+?)\s+(\+?\d+)""")
        saveContactRegex.find(cleanInput)?.let { match ->
            val name = match.groupValues[1].trim()
            val phone = match.groupValues[2].trim()
            return listOf(ParsedIntent("add_contact", mapOf("NAME" to name, "PHONE" to phone)))
        }

        // 4. WhatsApp Call: "call on whatsapp X", "whatsapp call X", "video call X on whatsapp"
        if (cleanInput.contains("whatsapp")) {
            val videoCallRegex = Regex("""(?:video\s+call|whatsapp\s+video\s+call)\s+(?:to\s+)?(.+)""")
            videoCallRegex.find(cleanInput)?.let { match ->
                val contact = match.groupValues[1].replace("on whatsapp", "").trim()
                if (contact.isNotEmpty()) return listOf(ParsedIntent("whatsapp_video_call", mapOf("TO" to contact)))
            }
            
            val waCallRegex = Regex("""(?:call\s+on\s+whatsapp|whatsapp\s+call)\s+(.+)""")
            waCallRegex.find(cleanInput)?.let { match ->
                val contact = match.groupValues[1].trim()
                if (contact.isNotEmpty()) return listOf(ParsedIntent("whatsapp_call", mapOf("TO" to contact)))
            }
        }

        // 5. WhatsApp Message: "send whatsapp to X message Y", "whatsapp X Y"
        val waMsgRegex = Regex("""(?:send\s+)?whatsapp\s+(?:to\s+)?(.+?)\s+(?:saying|message)?\s*(.+)""")
        waMsgRegex.find(cleanInput)?.let { match ->
            val contact = match.groupValues[1].trim()
            val msg = match.groupValues[2].trim()
            if (contact.isNotEmpty() && msg.isNotEmpty()) {
                return listOf(ParsedIntent("send_whatsapp", mapOf("TO" to contact, "MSG" to msg)))
            }
        }

        // 6. Phone Call: "call X"
        val callRegex = Regex("""call\s+(.+)""")
        callRegex.find(cleanInput)?.let { match ->
            val contact = match.groupValues[1].trim()
            if (contact.isNotEmpty()) return listOf(ParsedIntent("make_call", mapOf("TO" to contact)))
        }

        // 7. Alarms: "set alarm for HH:MM"
        val alarmRegex = Regex("""set\s+(?:an\s+)?alarm\s+(?:for\s+)?(\d{1,2}[:.]\d{2})\s*(am|pm)?""")
        alarmRegex.find(cleanInput)?.let { match ->
            val time = match.groupValues[1].replace(".", ":")
            val ampm = match.groupValues[2]
            return listOf(ParsedIntent("set_alarm", mapOf("TIME" to "$time $ampm".trim())))
        }

        // 8. Flashlight: "turn on/off flashlight/torch"
        val torchRegex = Regex("""turn\s+(on|off)\s+(?:the\s+)?(?:flashlight|torch)""")
        torchRegex.find(cleanInput)?.let { match ->
            val state = match.groupValues[1]
            return listOf(ParsedIntent("flashlight", mapOf("STATE" to state)))
        }

        // 9. Photo/Selfie
        if (cleanInput.contains("selfie") || cleanInput.contains("front camera")) {
            return listOf(ParsedIntent("take_photo", mapOf("CAMERA" to "front", "MODE" to "photo")))
        }
        if (cleanInput.contains("take a photo") || cleanInput.contains("take a picture")) {
            return listOf(ParsedIntent("take_photo", mapOf("CAMERA" to "back", "MODE" to "photo")))
        }

        // 10. Open App (Generic fallback for open): "open X"
        val openRegex = Regex("""(?:open|launch)\s+(.+)""")
        openRegex.find(cleanInput)?.let { match ->
            val app = match.groupValues[1].trim()
            if (app.isNotEmpty()) return listOf(ParsedIntent("open_app", mapOf("APP" to app)))
        }

        return null // No local match, proceed to LLM
    }

    /**
     * Cleans search queries by removing filler words like "price", "cost", etc.
     */
    private fun cleanSearchQuery(query: String): String {
        return query.lowercase()
            .replace(Regex("""\b(price|cost|rate|of|for|amount)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /** 
     * Cleans the user's prompt for the LLM by removing filler words 
     * and formatting it more clearly.
     */
    fun cleanPromptForLLM(input: String): String {
        val cleaned = input.lowercase()
            .replace(Regex("""\b(please|can you|could you|kindly|for me|i want to|i need to)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        
        return """
            USER COMMAND: $cleaned
            
            TASK:
            1. Analyze the cleaned user command above.
            2. Determine the exact intent and parameters.
            3. Output the structured INTENT plan.
            
            If you cannot fulfill the request exactly, find the closest possible tool match.
        """.trimIndent()
    }
}
