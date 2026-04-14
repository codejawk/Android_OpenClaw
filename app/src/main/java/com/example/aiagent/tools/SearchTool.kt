package com.example.aiagent.tools

import android.content.Context
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SearchTool(private val context: Context, private val launcherTool: LauncherTool) {
    private val TAG = "SearchTool"

    /**
     * Opens [appName] and searches for [query] using AccessibilityService.
     *
     * STRATEGY (ordered by reliability):
     *
     * 1. Open the app (already happening via QuickLaunch pre-launch in ToolDispatcher).
     * 2. waitForNodeRef — poll for the search bar node by description + package-specific IDs.
     *    Returns the ACTUAL node reference so we can click it immediately without a
     *    second tree traversal (fixes the Blinkit race condition).
     * 3. Click the found node directly → opens search input screen.
     * 4. Wait for an editable field to appear → type the query.
     * 5. FALLBACK: If waitForNodeRef times out (Zepto / React-Native apps with
     *    non-standard IDs), tap at the known screen coordinates for the search bar.
     */
    fun app_search(appName: String, query: String): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility Service is not enabled.\nGo to Settings → Accessibility → AI Agent → Enable."

        val key = appName.trim().lowercase()
        val pkg = LauncherTool.PACKAGE_MAP[key]

        val openResult = launcherTool.open_app(appName)
        if (openResult.contains("not found", ignoreCase = true)
            || openResult.startsWith("Which")
            || openResult.startsWith("Error")
        ) return openResult

        CoroutineScope(Dispatchers.IO).launch {
            performSearch(svc, pkg, appName, query)
        }

        return "Searching '$query' on ${appName.replaceFirstChar { it.uppercase() }}…"
    }

    private fun performSearch(
        svc: AIAgentAccessibilityService,
        pkg: String?,
        appName: String,
        query: String
    ) {
        // ── Step 1: Wait for the app's search bar (with node reference) ────────
        // Package-specific IDs — partial match is fine (findNodeByViewId uses contains())
        val searchBarIds = when (pkg) {
            "com.grofers.customerapp"       -> listOf(   // Blinkit
                "z_search_bar", "search_bar", "vsearch_parent",
                "text_view_search_suggestions", "tv_search_text", "search_box_container"
            )
            "com.zeptonow.zeptoconsumerapp" -> listOf(   // Zepto
                "etSearch", "tvSearch", "search_click_view",
                "search_bar", "search_container", "home_search_bar"
            )
            "in.swiggy.android"             -> listOf("search_bar", "iv_search", "tv_search_text")
            "com.flipkart.android"          -> listOf("search_widget_textbox")
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" -> listOf(
                "chrome_search_hint_view", "rs_search_src_text", "gw_mobile_search_bar_state0"
            )
            else -> listOf("search_bar", "search_box", "search_view", "search_widget", "search_input")
        }

        // Description candidates — cast wide net for any app
        val descCandidates = listOf(
            "Search", "search",
            "Search products", "Search for products",
            "Search items", "Search here",
            "What are you looking for?", "What are you looking for",
            "Search groceries", "Search for groceries",
            "Find products"
        )

        Log.d(TAG, "performSearch: waiting for search bar in $appName (pkg=$pkg)")

        val searchNode = svc.waitForNodeRef(
            descCandidates = descCandidates,
            idCandidates   = searchBarIds,
            timeoutMs      = 10000   // 10s — some apps (Zepto) load slowly
        )

        if (searchNode != null) {
            // ── Step 2a: Click the found node directly (no second tree traversal) ──
            Log.d(TAG, "performSearch: clicking search node directly")
            svc.performClickOnNode(searchNode)
            Thread.sleep(1000)   // wait for search screen / keyboard

            // ── Step 3: Find edit field and type ─────────────────────────────────
            // Use typeInFoundSearchField — NOT searchInApp — because we already
            // clicked the trigger. searchInApp would re-click it (causing dismiss).
            val typed = svc.typeInFoundSearchField(query, pkg)
            if (!typed) {
                Log.w(TAG, "performSearch: no edit field after node click, falling back")
                coordinateFallback(svc, pkg, query)
            }
        } else {
            // ── Step 2b: Coordinate fallback (React Native / stubborn apps) ───────
            Log.w(TAG, "performSearch: waitForNodeRef timed out — using coordinate fallback for $appName")
            coordinateFallback(svc, pkg, query)
        }
    }

    /**
     * Last-resort: tap the known screen position of the search bar for each app,
     * then let searchInApp find the edit field and type.
     *
     * These coordinates are based on the typical layout of each Indian quick-commerce
     * app on a standard 1080×2400 screen. The search bar is always near the top.
     *
     * Y = 15% means 360px from top on a 2400px screen — right where Zepto/Blinkit
     * put their search bars.
     */
    private fun coordinateFallback(
        svc: AIAgentAccessibilityService,
        pkg: String?,
        query: String
    ) {
        val (w, h) = svc.getScreenSizePublic()

        // Per-app known search bar position (x%, y%)
        val (xPct, yPct) = when (pkg) {
            "com.zeptonow.zeptoconsumerapp"   -> Pair(0.50f, 0.14f)  // Zepto: top bar
            "com.grofers.customerapp"         -> Pair(0.50f, 0.13f)  // Blinkit: top bar
            "in.swiggy.android"               -> Pair(0.50f, 0.13f)  // Swiggy
            "com.application.zomato"          -> Pair(0.50f, 0.15f)  // Zomato
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" -> Pair(0.50f, 0.09f) // Amazon
            else                              -> Pair(0.50f, 0.14f)  // Generic
        }

        val tapX = w * xPct
        val tapY = h * yPct
        Log.d(TAG, "coordinateFallback: tapping ($tapX, $tapY) on ${w}x${h}")
        svc.tap(tapX, tapY)
        Thread.sleep(1200)   // wait for search screen / keyboard to open

        // Only look for the edit field now — the tap already opened the search screen.
        // typeInFoundSearchField skips the trigger-click that searchInApp would do.
        val typed = svc.typeInFoundSearchField(query, pkg)
        if (!typed) {
            // Absolute last resort: delegate full flow to searchInApp which has
            // its own fallback chain (generic IDs, Y-band check, etc.)
            Log.w(TAG, "coordinateFallback: typeInFoundSearchField failed, delegating to searchInApp")
            svc.searchInApp(query, pkg)
        }
    }
}
