package com.example.aiagent.tools

import android.content.Context
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService
import com.example.aiagent.LiteRtEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SearchTool(
    private val context: Context,
    private val launcherTool: LauncherTool,
    var liteRtEngine: LiteRtEngine? = null   // injected after LLM loads
) {
    private val TAG = "SearchTool"

    // Lazily created so it's only instantiated once the engine is ready
    private val visionTool: VisionSearchTool? get() =
        liteRtEngine?.let { VisionSearchTool(it) }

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
            "com.zeptonow.zeptoconsumerapp" -> listOf(   // Zepto (IDs change per app update)
                "etSearch", "tvSearch", "search_click_view",
                "search_bar", "search_container", "home_search_bar",
                "searchBar", "searchContainer", "search_input",
                "product_search", "searchEditText", "search_text",
                "search_bar_container", "search_hint", "search_box"
            )
            "in.swiggy.android"             -> listOf("search_bar", "iv_search", "tv_search_text")
            "com.flipkart.android"          -> listOf("search_widget_textbox")
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" -> listOf(
                "chrome_search_hint_view", "rs_search_src_text", "gw_mobile_search_bar_state0"
            )
            else -> listOf("search_bar", "search_box", "search_view", "search_widget", "search_input")
        }

        // Description candidates — cast wide net for any app.
        // These match via contentDescription (contains-check, case-insensitive).
        val descCandidates = listOf(
            "Search", "search",
            "Search products", "Search for products",
            "Search items", "Search here",
            "What are you looking for?", "What are you looking for",
            "Search groceries", "Search for groceries",
            "Find products", "Find items",
            "Search for groceries, essentials & more",
            "Search for products, brands & more",
            "Search products, brands and more",
            "Search for items"
        )

        // Text candidates — matches via findAccessibilityNodeInfosByText (text OR desc).
        // Critical for React-Native apps (Zepto, Blinkit) where the search bar is a
        // TextView whose visible placeholder is its only identifiable attribute.
        val textCandidates = when (pkg) {
            "com.zeptonow.zeptoconsumerapp" -> listOf(
                "Search", "Search for", "Search products", "Search groceries"
            )
            "com.grofers.customerapp" -> listOf(
                "Search", "Search for", "Search products", "Search items"
            )
            else -> listOf("Search", "Search for")
        }

        Log.d(TAG, "performSearch: waiting for search bar in $appName (pkg=$pkg)")

        val searchNode = svc.waitForNodeRef(
            descCandidates = descCandidates,
            idCandidates   = searchBarIds,
            textCandidates = textCandidates,
            timeoutMs      = 12000   // 12s — Zepto/Blinkit load slowly on first open
        )

        if (searchNode != null) {
            // ── Step 2a: Click the found node directly (no second tree traversal) ──
            Log.d(TAG, "performSearch: clicking search node directly")
            svc.performClickOnNode(searchNode)

            // ── Step 3: Wait for the editable field to appear then type ──────────
            // Zepto and Blinkit open a separate search activity after clicking the
            // trigger.  Don't use a fixed sleep — poll for the EditText instead.
            // This is faster on snappy devices and more reliable on slow ones.
            val editField = svc.waitForEditableSearchField(pkg, timeoutMs = 3000)
            val typed = if (editField != null) {
                svc.typeInFoundSearchField(query, pkg)
            } else {
                // EditText not found yet — give it one more second then try typing
                Thread.sleep(1000)
                svc.typeInFoundSearchField(query, pkg)
            }
            if (!typed) {
                Log.w(TAG, "performSearch: no edit field after node click, falling back")
                coordinateFallback(svc, pkg, query)
            }
        } else {
            // ── Step 2b: Vision grounding — ask Gemma 4 where the search bar is ──
            // React Native apps (Zepto, Blinkit) have random view IDs that change with
            // every app update — accessibility tree search is blind to those changes.
            // Vision grounding reads actual pixels so it's update-proof.
            val visionDescription = buildVisionDescription(appName, pkg)
            val vision = visionTool
            val visionTapped = if (vision != null) {
                Log.d(TAG, "performSearch: trying vision grounding for $appName")
                vision.findAndTap(svc, visionDescription, waitAfterTapMs = 1500)
            } else {
                Log.d(TAG, "performSearch: vision engine not ready — skipping")
                false
            }

            if (visionTapped) {
                // Vision tapped what it believes is the search bar — now type the query
                Log.d(TAG, "performSearch: vision tapped search bar — attempting to type")
                val typed = svc.typeInFoundSearchField(query, pkg)
                if (!typed) {
                    Log.w(TAG, "performSearch: vision tap succeeded but no editable field found — trying searchInApp")
                    svc.searchInApp(query, pkg)
                }
            } else {
                // ── Step 2c: Hardcoded coordinate fallback (last resort) ──────────
                Log.w(TAG, "performSearch: vision failed — using coordinate fallback for $appName")
                coordinateFallback(svc, pkg, query)
            }
        }
    }

    /**
     * Last-resort: tap the known screen position of the PRODUCT search bar for each app.
     *
     * Key lessons from real-device failures:
     *  - Zepto/Blinkit have TWO bars: a location/address bar near the top (~14%)
     *    and the product search bar below it (~26-30%). Tapping 14% opens the location
     *    dialog, not the search screen — so we MUST use the higher Y value.
     *  - After any tap, check whether a location dialog appeared (Back to dismiss it)
     *    before trying to type.
     */
    private fun coordinateFallback(
        svc: AIAgentAccessibilityService,
        pkg: String?,
        query: String
    ) {
        val (w, h) = svc.getScreenSizePublic()

        // Per-app PRODUCT search bar position (x%, y%)
        // NOTE: these are the PRODUCT search bars, NOT the address/location bars at the top.
        // Positions are tried in order — first hit that opens an EditText wins.
        val yPositions = when (pkg) {
            "com.zeptonow.zeptoconsumerapp"   -> listOf(0.19f, 0.24f, 0.28f, 0.32f) // Zepto: varies by version
            "com.grofers.customerapp"         -> listOf(0.19f, 0.22f, 0.26f, 0.30f) // Blinkit
            "in.swiggy.android"               -> listOf(0.18f, 0.22f, 0.26f)        // Swiggy
            "com.application.zomato"          -> listOf(0.18f, 0.22f, 0.26f)        // Zomato
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" -> listOf(0.09f, 0.12f)             // Amazon (single bar)
            else                              -> listOf(0.19f, 0.22f, 0.28f, 0.14f) // Generic
        }

        for (yPct in yPositions) {
            val tapX = w * 0.50f
            val tapY = h * yPct
            Log.d(TAG, "coordinateFallback: trying ($tapX, $tapY) on ${w}x${h}")
            svc.tap(tapX, tapY)
            Thread.sleep(1500) // Wait for whatever opened

            // If a location/address overlay appeared, dismiss it and try next Y
            if (isLocationOverlayVisible(svc)) {
                Log.w(TAG, "coordinateFallback: location overlay appeared at y=$yPct — dismissing")
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                Thread.sleep(800)
                continue // try next Y position
            }

            // Try to find an editable search field and type
            val typed = svc.typeInFoundSearchField(query, pkg)
            if (typed) {
                Log.d(TAG, "coordinateFallback: typed query at y=$yPct ✓")
                return
            }

            // No editable field appeared — might have opened wrong thing; go back and retry
            Log.w(TAG, "coordinateFallback: no edit field at y=$yPct — backing out")
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Thread.sleep(600)
        }

        // All Y positions failed — delegate to the full searchInApp flow as absolute last resort
        Log.w(TAG, "coordinateFallback: all positions failed, delegating to searchInApp")
        svc.searchInApp(query, pkg)
    }

    /**
     * Returns a clear natural-language description of the search bar for each app,
     * so the vision model knows exactly what NOT to confuse it with.
     */
    private fun buildVisionDescription(appName: String, pkg: String?): String {
        val appLabel = appName.replaceFirstChar { it.uppercase() }
        return when (pkg) {
            "com.zeptonow.zeptoconsumerapp",
            "com.grofers.customerapp" ->
                "PRODUCT search bar in $appLabel (the one for searching items like milk, bread — " +
                "NOT the delivery address/location bar at the very top of the screen)"
            "in.swiggy.android" ->
                "search bar for searching restaurants or food items in Swiggy (not the location bar)"
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" ->
                "main search bar at the top of Amazon for searching products"
            "com.flipkart.android" ->
                "product search bar at the top of Flipkart"
            else ->
                "main product or content search bar in $appLabel"
        }
    }

    /**
     * Returns true if the accessibility tree currently shows a location/address
     * input overlay — which means we accidentally tapped the location bar.
     */
    private fun isLocationOverlayVisible(svc: AIAgentAccessibilityService): Boolean {
        val locationSignals = listOf(
            "Enter your delivery location", "Search location", "Enter location",
            "Deliver to", "Select delivery location", "Change location",
            "Search for area", "Enter area, street name", "Search area or landmark",
            "Add delivery address", "Search your area"
        )
        return locationSignals.any { signal ->
            svc.waitForNode(
                descCandidates = listOf(signal),
                timeoutMs = 400,  // very short — just peeking
                pollMs    = 100
            )
        }
    }
}
