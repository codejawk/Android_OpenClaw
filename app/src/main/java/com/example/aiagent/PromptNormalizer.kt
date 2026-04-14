package com.example.aiagent

import android.util.Log
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation

/**
 * PromptNormalizer — the "brain" of the agent.
 *
 * Given ANY natural language command, this class uses the on-device LLM to produce
 * a compact, fixed-template action plan.
 *
 * NEW OUTPUT FORMAT (simpler, fewer tokens → faster generation on small models):
 *   COMMAND arg1 arg2 ...
 *
 * Example:
 *   SEARCH zepto milk
 *   CALL asma
 *   PHOTO front portrait
 *   MSG mom dinner is ready
 *
 * The system prompt is kept intentionally short to reduce LLM context load.
 * ParsedIntent.parseSimple() converts these lines into typed ParsedIntent objects.
 */
class PromptNormalizer(private val conversation: Conversation) {

    companion object {
        private const val TAG = "PromptNormalizer"

        /**
         * System prompt that converts natural language to standard templates.
         */
        private val SYSTEM_PROMPT = """
You are a phone assistant. Convert the user's command into standard action templates.

### RULES:
1. Output ONLY the template lines. NO explanation, NO punctuation at end.
2. Multi-step: one template per line, in order.
3. CALL/MSG/WA_CALL/WA_VIDEO: person name ONLY — strip network names: jio airtel vodafone vi bsnl.
4. Default camera = back. "selfie" or "front camera" = front.
5. PHOTO/VIDEO already open the camera — NEVER output OPEN camera before PHOTO or VIDEO.
6. OPEN is only for opening an app with NO further action (e.g. "open chrome").
7. "search X on Y" or "find X in Y" → SEARCH Y X.
8. "youtube search X" or "watch X on youtube" → YOUTUBE X.
9. Strip filler: a, the, please, can you, for me.

### TEMPLATES:
OPEN <app>
YOUTUBE <query>
SEARCH <app> <query>
CALL <name>
MSG <name> <message>
WA_CALL <name>
WA_VIDEO <name>
SMS <number> <message>
CONTACT <name> <phone>
DELETE <name>
EMAIL <to> <subject> <body>
ALARM <HH:MM>
PHOTO <front|back> <photo|portrait|panorama|night|pro>
VIDEO <front|back> <seconds>
FLASH <on|off>
INFO <DEVICE|BATTERY|STORAGE>
WIFI <on|off>
BLUETOOTH <on|off>
SETTINGS

### EXAMPLES:
User: open camera and record 3 second video from front camera
Output: VIDEO front 3

User: take a selfie
Output: PHOTO front photo

User: take portrait photo from front
Output: PHOTO front portrait

User: take a photo from back camera
Output: PHOTO back photo

User: open camera take picture
Output: PHOTO back photo

User: search milk on zepto
Output: SEARCH zepto milk

User: compare milk on zepto and blinkit
Output:
SEARCH zepto milk
SEARCH blinkit milk

User: find shoes amazon
Output: SEARCH amazon shoes

User: open youtube and search cats
Output: YOUTUBE cats

User: delete contact john
Output: DELETE john

User: add contact asma 9876543210
Output: CONTACT asma 9876543210

User: call asma jio and message her hello
Output:
CALL asma
MSG asma hello

User: call ahmed airtel
Output: CALL ahmed

User: whatsapp video call asma
Output: WA_VIDEO asma

User: set alarm 7:30 am
Output: ALARM 07:30

User: record 15 second video from front
Output: VIDEO front 15

User: open settings
Output: SETTINGS

User: turn on wifi
Output: WIFI on

User: battery status
Output: INFO BATTERY

User: turn on torch
Output: FLASH on

User:
""".trimIndent()
    }

    /**
     * Sends [userInput] through the LLM and returns a structured List<ParsedIntent>.
     *
     * Falls back to a single UNKNOWN intent if the LLM produces unparseable output,
     * so ToolDispatcher can always show a helpful error rather than crashing.
     */
    suspend fun normalize(userInput: String): List<ParsedIntent> {
        Log.d(TAG, "Normalizing: \"$userInput\"")

        return try {
            val fullPrompt = "$SYSTEM_PROMPT $userInput\n"
            val response = conversation.sendMessage(fullPrompt)

            val raw = response.contents.contents
                .filterIsInstance<Content.Text>()
                .joinToString("\n") { it.text }
                .trim()

            Log.d(TAG, "LLM raw output:\n$raw")

            // Try new simple format first, fall back to legacy INTENT: pipe format
            val intents = ParsedIntent.parseSimple(raw).ifEmpty {
                ParsedIntent.parseAll(raw)
            }

            if (intents.isNotEmpty()) {
                Log.d(TAG, "Parsed ${intents.size} intent(s): ${intents.map { it.intent }}")
                intents
            } else {
                Log.w(TAG, "No recognisable commands in LLM output, returning UNKNOWN")
                listOf(ParsedIntent("unknown", mapOf("RAW" to raw, "INPUT" to userInput)))
            }
        } catch (e: Exception) {
            Log.e(TAG, "LLM normalization failed: ${e.message}")
            listOf(ParsedIntent("unknown", mapOf("INPUT" to userInput)))
        }
    }
}
