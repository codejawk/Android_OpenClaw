package com.example.aiagent

import android.util.Log
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation

/**
 * ToolCallingEngine — the new "brain" of the agent.
 *
 * Replaces PromptNormalizer.  Instead of teaching the LLM a custom text-template
 * language ("SEARCH zepto milk"), this engine uses Gemma 4 E2B's native JSON
 * tool-calling capability.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  BEFORE (PromptNormalizer approach)
 * ═══════════════════════════════════════════════════════════════════════════
 *  • System prompt: 350 tokens of rules + 21 examples, embedded in every call
 *  • LLM output:    "SEARCH zepto milk"  (text template)
 *  • Parsing:       Custom string-split parser, fragile on edge cases
 *  • Examples needed so model learns the format
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  AFTER (ToolCallingEngine approach)
 * ═══════════════════════════════════════════════════════════════════════════
 *  • System instruction: 110 tokens, loaded ONCE into LiteRT-LM KV prefix cache
 *  • LLM output:    {"tool":"search","args":{"app":"zepto","q":"milk"}}
 *  • Parsing:       Direct JSON → ParsedIntent, no fragile string splits
 *  • Zero examples needed — Gemma 4 is trained on this exact format
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  3-TIER FALLBACK
 * ═══════════════════════════════════════════════════════════════════════════
 *  Priority 1 → JSON tool-call lines  (new native format)
 *  Priority 2 → Legacy template lines  (SEARCH / CALL / PHOTO …)
 *  Priority 3 → Legacy pipe format     (INTENT: | KEY: …)
 *
 * The fallbacks ensure zero regression if the model occasionally produces
 * the old format (e.g. after a reset that loads a different system prompt).
 */
class ToolCallingEngine(private val conversation: Conversation) {

    companion object {
        private const val TAG = "ToolCallingEngine"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Core method
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Sends [userInput] to the LLM and returns a structured list of [ParsedIntent]s
     * ready for ToolDispatcher to execute.
     *
     * The system instruction (tool definitions + rules) is already embedded in
     * the [Conversation]'s KV-cache prefix via ConversationConfig.systemInstruction —
     * so we only send the raw user command as the message, maximising token efficiency.
     */
    suspend fun selectTools(userInput: String): List<ParsedIntent> {
        Log.d(TAG, "Selecting tools for: \"$userInput\"")

        return try {
            // The conversation already has the system instruction cached in the KV prefix.
            // We send ONLY the user's command — ~5-15 tokens vs ~350 with old approach.
            val response = conversation.sendMessage(userInput)

            val raw = response.contents.contents
                .filterIsInstance<Content.Text>()
                .joinToString("\n") { it.text }
                .trim()

            Log.d(TAG, "LLM raw output:\n$raw")
            resolveIntents(raw, userInput)

        } catch (e: Exception) {
            Log.e(TAG, "LLM inference failed: ${e.message}")
            listOf(ParsedIntent("unknown", mapOf("INPUT" to userInput)))
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Resolution chain: JSON → template → legacy → unknown
    // ─────────────────────────────────────────────────────────────────────────

    private fun resolveIntents(raw: String, originalInput: String): List<ParsedIntent> {

        // ── Priority 1: JSON tool-call lines ─────────────────────────────────
        // e.g.  {"tool":"search","args":{"app":"zepto","q":"milk"}}
        val jsonIntents = ToolSchema.parseAllToolCalls(raw)
        if (jsonIntents.isNotEmpty()) {
            Log.d(TAG, "[JSON] ${jsonIntents.size} tool(s): ${jsonIntents.map { it.intent }}")
            return jsonIntents
        }

        // ── Priority 2: Legacy flat-token template lines ──────────────────────
        // e.g.  SEARCH zepto milk  /  CALL asma  /  PHOTO front portrait
        val templateIntents = ParsedIntent.parseSimple(raw)
        if (templateIntents.isNotEmpty()) {
            Log.d(TAG, "[TEMPLATE] ${templateIntents.size} intent(s): ${templateIntents.map { it.intent }}")
            return templateIntents
        }

        // ── Priority 3: Legacy pipe-separated INTENT: format ─────────────────
        // e.g.  INTENT: app_search | APP: zepto | QUERY: milk
        val legacyIntents = ParsedIntent.parseAll(raw)
        if (legacyIntents.isNotEmpty()) {
            Log.d(TAG, "[LEGACY] ${legacyIntents.size} intent(s): ${legacyIntents.map { it.intent }}")
            return legacyIntents
        }

        // ── Priority 4: Unknown ──────────────────────────────────────────────
        Log.w(TAG, "No recognisable tool output — returning UNKNOWN. Raw:\n$raw")
        return listOf(ParsedIntent("unknown", mapOf("RAW" to raw, "INPUT" to originalInput)))
    }
}
