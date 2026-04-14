package com.example.aiagent

import android.util.Log

/**
 * QuickLaunch — instant (< 1ms) app-name detector.
 *
 * Role in the pipeline:
 *   ToolDispatcher calls detectApp() BEFORE starting the LLM.
 *   If an app is detected, it is opened immediately so the app is already
 *   launching while the LLM (1-2s) processes the full command.
 *
 *   Example — "search milk on zepto":
 *     T=0ms   QuickLaunch detects "zepto" → open_app("zepto") fires
 *     T=0ms   LLM starts processing in parallel
 *     T=1500ms LLM returns [app_search APP=zepto QUERY=milk]
 *     T=1500ms Zepto is already open → searchInApp("milk") runs immediately
 *     WITHOUT parallel launch: open_app would happen AFTER the LLM (T=1500ms),
 *     delaying everything by the full LLM inference time.
 *
 * Rules:
 *   1. Only detect apps — never guess the action. That's the LLM's job.
 *   2. Skip camera/video commands — those need the full LLM pipeline to handle
 *      mode, facing, and shutter correctly.
 *   3. If multiple apps are mentioned (compare on zepto and blinkit) return the
 *      FIRST one; the LLM handles the multi-step plan.
 */
object QuickLaunch {

    private const val TAG = "QuickLaunch"

    // All apps the agent knows about — must match PACKAGE_MAP keys in AndroidToolSet
    private val KNOWN_APPS = listOf(
        // Quick commerce (highest priority — most common use case)
        "zepto", "blinkit", "swiggy", "zomato", "bigbasket", "jiomart", "dunzo",
        // E-commerce
        "amazon", "flipkart", "meesho", "myntra", "ajio",
        // Social / messaging
        "whatsapp", "instagram", "telegram", "snapchat", "facebook", "twitter",
        // Google / utilities
        "youtube", "gmail", "maps", "chrome", "spotify", "netflix",
        // Payments
        "phonepe", "paytm", "gpay"
        // Note: "camera" intentionally excluded — handled entirely by LLM pipeline
        //       to correctly set mode (portrait/night) and facing (front/back)
    )

    // Commands that indicate complex Accessibility flows — let the LLM own these fully
    private val SKIP_KEYWORDS = listOf(
        "take", "photo", "picture", "selfie", "record", "video", "camera",
        "shoot", "snap", "capture", "portrait", "panorama", "night"
    )

    /**
     * Scans [input] for a known app name.
     * Returns the app key (e.g. "zepto") if found and the command is safe to pre-launch,
     * or null to let the LLM handle everything.
     */
    fun detectApp(input: String): String? {
        val t = input.trim().lowercase()

        // Never pre-launch for camera / complex Accessibility commands
        if (SKIP_KEYWORDS.any { t.contains(it) }) {
            Log.d(TAG, "Skipping pre-launch (camera/complex command)")
            return null
        }

        val found = KNOWN_APPS.firstOrNull { t.contains(it) }
        if (found != null) Log.d(TAG, "Detected app: $found")
        return found
    }
}
