package com.example.aiagent.tools

import android.graphics.Bitmap
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService
import com.example.aiagent.LiteRtEngine
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents

/**
 * VisionSearchTool — uses Gemma 4 E2B's vision capability to locate UI elements
 * by looking at a screenshot, rather than parsing the accessibility tree.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  WHY THIS EXISTS
 * ═══════════════════════════════════════════════════════════════════════════
 * React Native apps (Zepto, Blinkit, Swiggy) generate random view IDs on every
 * app update. Accessibility-tree searches time out because the IDs we hardcoded
 * no longer exist in the current version of the app.
 *
 * Visual grounding completely bypasses this: we take a screenshot, send it to
 * Gemma 4's vision encoder, and ask "where is the product search bar?" The model
 * looks at actual pixels — app updates are invisible to it.
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  HOW IT WORKS
 * ═══════════════════════════════════════════════════════════════════════════
 *  1. captureScreenshot()      — grab current screen via AccessibilityService API
 *  2. scaleDown()              — resize to 768px wide (reduces tokens, keeps UI readable)
 *  3. buildVisionPrompt()      — ask Gemma 4 to return ONE JSON coord: {"x":0.5,"y":0.28}
 *  4. queryVisionLlm()         — send bitmap + text to a fresh vision Conversation
 *  5. parseCoords()            — extract x,y floats from model output
 *  6. tap()                    — tap those screen-fraction coordinates
 *
 * ═══════════════════════════════════════════════════════════════════════════
 *  IMPORTANT: SEPARATE CONVERSATION
 * ═══════════════════════════════════════════════════════════════════════════
 * This uses LiteRtEngine.createVisionConversation() — a fresh Conversation with
 * a minimal system instruction, NOT the tool-calling one.  This ensures:
 *  • The tool-calling KV cache is never disturbed.
 *  • The vision query doesn't produce tool-call JSON.
 *  • The conversation is discarded after each use (stateless grounding).
 */
class VisionSearchTool(private val engine: LiteRtEngine) {

    private val TAG = "VisionSearchTool"

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Takes a screenshot of the current screen, asks Gemma 4 to locate [elementDescription],
     * and taps those coordinates if found.
     *
     * @param svc               The live AccessibilityService instance.
     * @param elementDescription Natural-language description of what to find.
     *                           E.g. "product search bar (not delivery address bar)"
     * @param waitAfterTapMs    How long to wait after tapping before returning.
     * @return true if a tap was performed, false if vision grounding failed.
     */
    /**
     * Locates [elementDescription] on screen and taps it.
     *
     * Lookup order:
     *  1. VisionCoordCache — if we've seen this element before, tap instantly (0 LLM tokens)
     *  2. Gemma 4 vision query — screenshot → model → (x, y) fraction → save to cache
     *
     * @param packageName  Package of the foreground app, used as cache namespace.
     *                     E.g. "com.whatsapp", "com.zeptonow.zeptoconsumerapp"
     */
    fun findAndTap(
        svc: AIAgentAccessibilityService,
        elementDescription: String,
        packageName: String = "unknown",
        waitAfterTapMs: Long = 1200
    ): Boolean {
        Log.d(TAG, "findAndTap: looking for '$elementDescription' in $packageName")

        val ctx      = svc.applicationContext
        val cacheKey = VisionCoordCache.buildKey(packageName, elementDescription)

        // ── Step 1: Cache hit — skip LLM entirely ────────────────────────────
        VisionCoordCache.get(ctx, cacheKey)?.let { (xFrac, yFrac) ->
            val (w, h) = svc.getScreenSizePublic()
            Log.d(TAG, "findAndTap: CACHE HIT → tapping (${(w*xFrac).toInt()}, ${(h*yFrac).toInt()})")
            svc.tap(w * xFrac, h * yFrac)
            Thread.sleep(waitAfterTapMs)
            return true
        }

        // ── Step 2: Take screenshot ──────────────────────────────────────────
        val bitmap = svc.captureScreenshotSync(maxWidthPx = 768) ?: run {
            Log.w(TAG, "findAndTap: screenshot unavailable (API<30 or missing canTakeScreenshot capability — re-enable the accessibility service once in Settings)")
            return false
        }
        Log.d(TAG, "findAndTap: screenshot captured ${bitmap.width}×${bitmap.height}")

        // ── Step 3: Ask Gemma 4 vision where the element is ─────────────────
        val coords = queryVisionLlm(bitmap, elementDescription)
        bitmap.recycle()

        if (coords == null) {
            Log.w(TAG, "findAndTap: vision model returned no usable coordinates")
            return false
        }

        val (xFrac, yFrac) = coords
        Log.d(TAG, "findAndTap: vision → x=$xFrac y=$yFrac")

        // Sanity-check: reject obviously wrong values
        if (xFrac !in 0.05f..0.95f || yFrac !in 0.05f..0.95f) {
            Log.w(TAG, "findAndTap: coordinates out of reasonable range — ignoring")
            return false
        }

        // ── Step 4: Tap ──────────────────────────────────────────────────────
        val (screenW, screenH) = svc.getScreenSizePublic()
        svc.tap(screenW * xFrac, screenH * yFrac)
        Thread.sleep(waitAfterTapMs)

        // ── Step 5: Write to cache so next call is instant ───────────────────
        VisionCoordCache.put(ctx, cacheKey, xFrac, yFrac)

        return true
    }

    /**
     * Queries Gemma 4 with a screenshot + text prompt asking for UI element coordinates.
     * Returns (x, y) as screen fractions [0.0–1.0], or null if the model fails.
     */
    fun queryVisionLlm(bitmap: Bitmap, elementDescription: String): Pair<Float, Float>? {
        // Run in a coroutine-friendly way if needed, but here we block for the result
        // as this is usually called from a background thread in CommunicationTool.
        val conv = kotlinx.coroutines.runBlocking {
            engine.createVisionConversation()
        } ?: run {
            Log.w(TAG, "queryVisionLlm: engine not ready")
            return null
        }

        return try {
            val prompt =
                "Find the $elementDescription in this screenshot.\n" +
                "Return ONLY a JSON with tap coordinates as screen fractions (0.0 to 1.0).\n" +
                "x=0.0 is left edge, x=1.0 is right edge. y=0.0 is top, y=1.0 is bottom.\n" +
                "Example: {\"x\":0.50,\"y\":0.28}\n" +
                "No other text. Just the JSON object."

            // LiteRT-LM multimodal: Contents.of() accepts Content objects.
            // Convert Bitmap to ByteArray and wrap in Content.ImageBytes.
            val stream = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 80, stream)
            val imageBytes = stream.toByteArray()

            val contents = Contents.of(
                Content.ImageBytes(imageBytes),
                Content.Text(prompt)
            )
            val response = conv.sendMessage(contents)

            val raw = response.contents.contents
                .filterIsInstance<Content.Text>()
                .joinToString("") { it.text }
                .trim()

            Log.d(TAG, "queryVisionLlm: raw response = '$raw'")
            parseCoords(raw)

        } catch (e: Exception) {
            Log.e(TAG, "queryVisionLlm: inference failed — ${e.message}")
            null
        } finally {
            // Close vision conversation — it's one-shot
            try { conv.close() } catch (_: Exception) {}
            // CRITICAL: restore the tool-calling conversation so the next user command works.
            // createVisionConversation() closed the existing session; resetConversationBlocking()
            // recreates it with the system instruction KV-cached.
            try { engine.resetConversationBlocking() } catch (e: Exception) {
                Log.e(TAG, "queryVisionLlm: failed to restore tool session — ${e.message}")
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Coordinate parsing
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Parses {"x":0.50,"y":0.28} from the model's text output.
     *
     * Handles:
     *  • Perfect JSON:  {"x":0.50,"y":0.28}
     *  • Verbose JSON:  {"x": 0.5, "y": 0.28}
     *  • Quoted floats: {"x":"0.5","y":"0.28"}
     *  • Integer pixels (if model gives 540,672 instead of fractions) — we normalise them
     *    using known reference screen size 1080×2400 as fallback
     */
    internal fun parseCoords(raw: String): Pair<Float, Float>? {
        // Extract numeric values for "x" and "y" keys
        val xPattern = Regex(""""x"\s*:\s*"?([\d.]+)"?""")
        val yPattern = Regex(""""y"\s*:\s*"?([\d.]+)"?""")

        val xStr = xPattern.find(raw)?.groupValues?.getOrNull(1) ?: return null
        val yStr = yPattern.find(raw)?.groupValues?.getOrNull(1) ?: return null

        val x = xStr.toFloatOrNull() ?: return null
        val y = yStr.toFloatOrNull() ?: return null

        // Model might return pixel coords (e.g. x=540, y=672) instead of fractions.
        // If values > 1.0, normalise against typical 1080×2400 reference — better than rejecting.
        val normX = if (x > 1.0f) x / 1080f else x
        val normY = if (y > 1.0f) y / 2400f else y

        return Pair(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f))
    }
}
