package com.example.aiagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * AIAgentAccessibilityService — provides programmatic UI interaction for the AI agent.
 */
class AIAgentAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main)

    companion object {
        private const val TAG = "AIAgentAccessibility"
        var instance: AIAgentAccessibilityService? = null

        private val RECORD_START_DESCRIPTIONS = listOf(
            // Standard video-recording labels — do NOT add generic photo-shutter labels
            // ("Take picture", "Shutter", "Capture") here.  Those descriptions also appear
            // on photo-mode shutters, so including them causes clickRecordButton() to fire
            // the photo shutter (producing a still photo) instead of starting a video.
            // If none of these match, the code correctly falls through to the position-based
            // tap at (50%, 85%) which works for both Samsung and stock camera.
            "Start recording", "Record video", "Record", "Take video", "Video record", "Start video",
            // Korean
            "녹화", "영상 촬영", "동영상 촬영", "시작",
            "Double tap to take a video"
        )
        private val RECORD_STOP_DESCRIPTIONS = listOf(
            "Stop recording", "Stop video", "Stop", "Pause recording", "End recording",
            // Samsung: while actively recording the same shutter button stops it and may
            // retain the generic "Take picture" / "Shutter" description.  These are safe
            // to include here because recording has already started when isStop=true.
            "Take picture", "Take photo", "Shutter", "shutter", "Capture",
            // Korean
            "정지", "녹화 중지", "촬영 중지",
            "Double tap to stop recording", "Double tap to take a photo"
        )

        private const val SAMSUNG_CAMERA_PKG = "com.sec.android.app.camera"
        // AccessibilityNodeInfo.ACTION_IME_ENTER (API 30+) = 0x01000000
        // Using the raw int so it compiles on minSdk 26 without a version guard.
        private const val ACTION_IME_ENTER = 0x01000000
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "Service connected")
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* no-op */ }

    override fun onInterrupt() { instance = null }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    /**
     * Ensures the camera is facing the [requestedFacing] (front/back).
     * Returns true if it's already facing that way or if it successfully switched.
     */
    fun ensureCameraFacing(requestedFacing: String): Boolean {
        val requested = requestedFacing.lowercase()
        val isNowFront = isCurrentlyFrontCamera()
        
        Log.d(TAG, "ensureCameraFacing: requested=$requested, isNowFront=$isNowFront")
        
        if (requested in listOf("front", "selfie") && isNowFront) {
            Log.d(TAG, "Already on front camera, no switch needed.")
            return true
        }
        if (requested == "back" && !isNowFront) {
            Log.d(TAG, "Already on back camera, no switch needed.")
            return true
        }

        return switchCamera(requested)
    }

    fun isCurrentlyFrontCamera(): Boolean {
        // Detect current facing by inspecting the switch button's description.
        // In Samsung/Pixel apps:
        // - "Switch to front camera" -> means we are on BACK.
        // - "Switch to rear camera" -> means we are on FRONT.
        //
        // Uses cameraRoots() to avoid reading agent app UI text as camera state.
        for (root in cameraRoots()) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findAllNodesRecursive(root, nodes)
            for (node in nodes) {
                val desc = (node.contentDescription ?: "").toString().lowercase()
                val text = (node.text ?: "").toString().lowercase()
                val id = (node.viewIdResourceName ?: "").lowercase()
                
                // Common Samsung/Pixel/OnePlus indicators
                if (id.contains("facing") || id.contains("switch") || id.contains("flip") || 
                    id.contains("front_back") || id.contains("camera_toggle") ||
                    desc.contains("switch") || desc.contains("camera facing") || desc.contains("flip") ||
                    desc.contains("selfie") || text.contains("selfie") ||
                    text.contains("switch") || text.contains("flip")) {
                    
                    Log.d(TAG, "isCurrentlyFrontCamera: Found potential switch node: id=$id, desc='$desc', text='$text'")

                    // Logic: "Switch to front" -> we are BACK. "Switch to back" -> we are FRONT.
                    if (desc.contains("to front") || desc.contains("to selfie") || text.contains("to front") || text.contains("to selfie")) return false
                    if (desc.contains("to back") || desc.contains("to rear") || text.contains("to back") || text.contains("to rear")) return true
                    
                    // Specific to some camera apps where it's a state label (e.g. "Front camera selected")
                    if (desc.contains("front") || desc.contains("selfie") || text.contains("front") || text.contains("selfie")) {
                        if (desc.contains("selected") || node.isSelected) return true
                    }
                    if (desc == "front" || desc == "selfie" || text == "front" || text == "selfie") return true
                    if (desc == "back" || desc == "rear" || text == "back" || text == "rear") return false
                }
            }
        }
        return false // Default to back
    }

    fun switchCamera(requestedFacing: String = "front"): Boolean {
        Log.d(TAG, "switchCamera: requested=$requestedFacing")
        Thread.sleep(800) // Give more time for Camera UI to stabilize

        // Check if we are already on the requested facing
        val isNowFront = isCurrentlyFrontCamera()
        val requestedFront = requestedFacing.lowercase() in listOf("front", "selfie")
        
        Log.d(TAG, "switchCamera: isNowFront=$isNowFront, requestedFront=$requestedFront")
        if (requestedFront == isNowFront) {
            Log.d(TAG, "switchCamera: Already on requested facing ($requestedFacing), skipping click.")
            return true
        }

        // Try standard descriptions
        val switchDescs = listOf("Switch camera", "Switch to front", "Switch to back", "Rear camera", "Front camera", "Camera facing", "Flip", "Selfie", "Camera switch")
        for (desc in switchDescs) {
            if (clickNodeByDescription(desc, useAction = true)) {
                Log.d(TAG, "switchCamera: Clicked '$desc' via action")
                Thread.sleep(1500) // Transition delay
                return true
            }
            if (clickNodeByDescription(desc, useAction = false)) {
                Log.d(TAG, "switchCamera: Clicked '$desc' via tap")
                Thread.sleep(1500) // Transition delay
                return true
            }
        }

        // Try IDs
        val switchIds = listOf("switch_camera", "flip_camera", "facing_switcher", "camera_switch", "switch_button", "retake_button", "switch_camera_button", "com.sec.android.app.camera:id/facing_switch_button")
        for (id in switchIds) {
            if (clickNodeByViewId(id)) {
                Log.d(TAG, "switchCamera: Clicked ID '$id'")
                Thread.sleep(1500) // Transition delay
                return true
            }
        }
        
        // Fallback: usually camera switch is near the shutter
        val (w, h) = getScreenSize()
        val fx = w * 0.83f
        val fy = h * 0.85f
        Log.w(TAG, "switchCamera: coordinate fallback → tapping ($fx, $fy)")
        tap(fx, fy)
        Thread.sleep(1500) // Transition delay

        return true
    }

    fun ensureVideoMode(): Boolean {
        Log.d(TAG, "ensureVideoMode: checking current mode...")

        // Quick check — camera opened via INTENT_ACTION_VIDEO_CAMERA usually starts in video
        // mode already. Give it two chances before attempting any switch.
        repeat(2) { attempt ->
            if (isVideoMode()) {
                Log.d(TAG, "ensureVideoMode: Already in video mode (attempt ${attempt + 1})")
                return true
            }
            Thread.sleep(600)
        }

        Log.d(TAG, "ensureVideoMode: Not in video mode yet — attempting switch")

        val targets = listOf("VIDEO", "Video", "동영상", "Vidéo")

        // Priority 1: Direct ID match for Samsung / stock camera mode tabs
        val modeIds = listOf(
            "com.sec.android.app.camera:id/shooting_mode_video",
            "mode_video", "tab_video", "video_mode", "shooting_mode_video", "video_tab"
        )
        for (id in modeIds) {
            if (clickNodeByViewId(id)) {
                Log.d(TAG, "ensureVideoMode: switched via ID '$id'")
                Thread.sleep(1500)
                // Trust the click — Samsung mode tabs don't always expose isSelected
                // so a second isVideoMode() call may still return false even after a
                // successful switch.  Just verify once and proceed.
                val confirmed = isVideoMode()
                Log.d(TAG, "ensureVideoMode: post-click confirmation=$confirmed")
                return true   // proceed regardless; if wrong we'll discover it at record-click time
            }
        }

        // Priority 2: Text match ("VIDEO" / "Video")
        for (target in targets) {
            if (findAndClickByText(target)) {
                Log.d(TAG, "ensureVideoMode: switched via text '$target'")
                Thread.sleep(1500)
                return true
            }
            if (clickNodeByDescription(target, useAction = true)) {
                Log.d(TAG, "ensureVideoMode: switched via desc '$target'")
                Thread.sleep(1500)
                return true
            }
        }

        // Priority 3: Swipe the mode bar right-to-left to reach Video mode
        Log.w(TAG, "ensureVideoMode: no tab found — swiping mode bar")
        val (w, h) = getScreenSize()
        val sy = h * 0.82f
        swipe(w * 0.8f, sy, w * 0.2f, sy)
        Thread.sleep(1500)

        val finalCheck = isVideoMode()
        Log.d(TAG, "ensureVideoMode: final check after swipe=$finalCheck")
        return finalCheck
    }

    fun isVideoMode(): Boolean {
        val videoKeywords = listOf("video", "동영상", "record", "녹화", "recording")

        // ⚠️  MUST use cameraRoots(), NOT allRoots().
        //
        // The agent app itself shows status messages like "recording 3s from front camera…"
        // in its chat UI. If we use allRoots(), the accessibility service reads THAT text
        // and falsely confirms "video mode", so the camera never actually switches.
        // cameraRoots() filters out the agent app's own windows.
        for (root in cameraRoots()) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findAllNodesRecursive(root, nodes)
            for (node in nodes) {
                val text = (node.text ?: "").toString().lowercase()
                val desc = (node.contentDescription ?: "").toString().lowercase()
                val id = (node.viewIdResourceName ?: "").lowercase()

                // 1. Node-ID based detection — most reliable, not fooled by text content.
                //    These IDs only appear in the camera app's video recording UI.
                if (id.contains("timer") || id.contains("recording_time") ||
                    id.contains("video_shutter") || id.contains("stop_video") ||
                    id.contains("video_shutter_button")) {
                    Log.d(TAG, "isVideoMode: Video-specific node ID found: id=$id")
                    return true
                }

                // 2. Description: "stop recording" only appears when actively recording
                if (desc.contains("stop recording")) {
                    Log.d(TAG, "isVideoMode: Stop-recording desc found: desc=$desc")
                    return true
                }

                // 3. Recording timer text — ONLY match sub-1-minute format ("0:03" … "0:59").
                //
                //    WHY: The system clock is always visible in Samsung camera's status bar.
                //    A clock shows "01:49" (1:49 AM) or "13:30" — indistinguishable from a
                //    recording timer at the same regex level when using \d?\d:\d\d.
                //    A genuine recording timer that has been running < 1 minute ALWAYS starts
                //    with "0:" (e.g. "0:03", "0:47").  A system clock NEVER shows "0:XX"
                //    (0 o'clock is displayed as "12:XX" in 12h or "0:XX" only in 24h — but
                //    Samsung status bar defaults to 12h and shows "12:XX", not "0:XX").
                //    For timers ≥ 1 minute we rely on the node-ID check above.
                //
                //    ⚠️  Do NOT revert to \d?\d:\d\d — that matches "01:49" (system clock).
                //
                //    Additionally: skip nodes whose on-screen position is inside the status
                //    bar (top < STATUS_BAR_HEIGHT_PX), because clock widgets live there.
                val statusBarHeightPx = 80   // dp ≈ px on most densities; safe upper bound
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val isInStatusBar = bounds.top < statusBarHeightPx && bounds.height() < 60

                if (!isInStatusBar && text.matches(Regex("0:[0-5][0-9]"))) {
                    Log.d(TAG, "isVideoMode: Recording timer (0:XX) found: text=$text bounds=$bounds")
                    return true
                }
                if (!isInStatusBar && text.matches(Regex("0:[0-5][0-9]:[0-5][0-9]"))) {
                    Log.d(TAG, "isVideoMode: Recording timer (0:XX:XX) found: text=$text bounds=$bounds")
                    return true
                }

                // 4. Mode selector — "Video" tab explicitly selected/checked/focused
                if (videoKeywords.any { text == it || desc == it }) {
                    if (node.isSelected || node.isChecked || node.isFocused) {
                        Log.d(TAG, "isVideoMode: Selected video mode tab found: id=$id desc=$desc text=$text")
                        return true
                    }
                }
            }
        }
        Log.d(TAG, "isVideoMode: No confirmed video mode indicators found")
        return false
    }

    fun clickRecordButton(isStop: Boolean = false): Boolean {
        Log.d(TAG, "clickRecordButton: isStop=$isStop")
        val descriptions = if (isStop) RECORD_STOP_DESCRIPTIONS else RECORD_START_DESCRIPTIONS
        
        // 1. Priority View IDs including device-specific ones
        val stopIds = listOf(
            "com.sec.android.app.camera:id/bottom_shutter_button",
            "com.sec.android.app.camera:id/intent_video_shutter_button",
            "com.sec.android.app.camera:id/recording_stop_button",
            "stop_button", "btn_stop", "stop_video", "stop_video_recording", 
            "video_stop_button", "stop_recording", "btn_done", "done_button"
        )
        val startIds = listOf(
            "com.sec.android.app.camera:id/bottom_shutter_button",
            "com.sec.android.app.camera:id/intent_video_shutter_button",
            "record_button", "btn_record", "start_video", "start_video_recording", 
            "video_shutter", "shutter_button", "video_record_button"
        )
        
        val viewIdFragments = if (isStop) stopIds else startIds

        for (fragment in viewIdFragments) {
            if (clickNodeByViewId(fragment)) {
                Log.d(TAG, "clickRecordButton: clicked via ID '$fragment' isStop=$isStop")
                return true
            }
        }

        // 2. Direct Text Search
        val texts = if (isStop) listOf("Stop", "STOP", "Done", "Finish", "끝내기", "중지")
                    else listOf("Record", "RECORD", "Start", "START")
        for (text in texts) {
            if (findAndClickByText(text)) {
                Log.d(TAG, "clickRecordButton: clicked via text '$text' isStop=$isStop")
                return true
            }
        }

        // 3. Description Search
        for (desc in descriptions) {
            if (clickNodeByDescription(desc, useAction = true)) {
                Log.d(TAG, "clickRecordButton: clicked via desc '$desc' isStop=$isStop")
                return true
            }
            if (clickNodeByDescription(desc, useAction = false)) {
                Log.d(TAG, "clickRecordButton: clicked via desc '$desc' (tap) isStop=$isStop")
                return true
            }
        }

        // 4. Fallback: Bottom center area
        if (clickBottomCenterButton()) {
            Log.d(TAG, "clickRecordButton: clicked via bottom-center fallback isStop=$isStop")
            return true
        }

        // 5. Final resort coordinate
        val (screenW, screenH) = getScreenSize()
        val tx = screenW / 2f
        val ty = screenH * 0.85f
        Log.w(TAG, "clickRecordButton: Final resort tap at ($tx, $ty) isStop=$isStop")
        tap(tx, ty)
        return true
    }

    fun findAndClickByText(text: String): Boolean {
        for (root in allRoots()) {
            val nodes = root.findAccessibilityNodeInfosByText(text)
            if (!nodes.isNullOrEmpty()) {
                for (node in nodes) {
                    if (performClickOnNode(node)) return true
                }
            }
            val manualNode = findNodeByTextRecursive(root, text)
            if (manualNode != null) {
                if (performClickOnNode(manualNode)) return true
            }
        }
        return false
    }

    private fun findNodeByTextRecursive(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val nodeText = node.text?.toString()
        val nodeDesc = node.contentDescription?.toString()
        if (nodeText?.equals(text, ignoreCase = true) == true || 
            nodeDesc?.equals(text, ignoreCase = true) == true) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeByTextRecursive(child, text)
            if (found != null) return found
        }
        return null
    }

    fun findAndClickByDescription(contentDescription: String): Boolean {
        return clickNodeByDescription(contentDescription, useAction = true)
            || clickNodeByDescription(contentDescription, useAction = false)
    }

    fun tap(x: Float, y: Float) {
        Log.d(TAG, "Gesture: Tapping at ($x, $y)")
        val path = Path()
        path.moveTo(x, y)
        path.lineTo(x, y) // ensure path has length for stroke
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
                .build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    super.onCompleted(gestureDescription)
                    Log.d(TAG, "Gesture completed at ($x, $y)")
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    super.onCancelled(gestureDescription)
                    Log.w(TAG, "Gesture cancelled at ($x, $y)")
                }
            }, null
        )
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long = 300L) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
                .build(),
            null, null
        )
    }

    fun waitForNode(
        descCandidates: List<String> = emptyList(),
        idCandidates: List<String> = emptyList(),
        timeoutMs: Long = 6000,
        pollMs: Long = 200
    ): Boolean {
        Log.d(TAG, "waitForNode: timeout=$timeoutMs, descs=$descCandidates, ids=$idCandidates")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (desc in descCandidates) {
                for (root in allRoots()) {
                    if (findNodeByDescription(root, desc) != null) {
                        Log.d(TAG, "waitForNode: Found by description '$desc'")
                        return true
                    }
                }
            }
            for (id in idCandidates) {
                for (root in allRoots()) {
                    if (findNodeByViewId(root, id) != null) {
                        Log.d(TAG, "waitForNode: Found by ID '$id'")
                        return true
                    }
                }
            }
            Thread.sleep(pollMs)
        }
        Log.w(TAG, "waitForNode: TIMEOUT after ${timeoutMs}ms")
        return false
    }

    /**
     * Like [waitForNode] but returns the actual [AccessibilityNodeInfo] that was found
     * instead of a Boolean. This lets callers click the EXACT same node that was detected,
     * avoiding the race condition where the tree changes between detection and use.
     *
     * Critical fix for Blinkit/Zepto: waitForNode found the 'Search' node but then
     * findProductSearchTrigger couldn't find it again. By holding the reference we
     * click the node immediately without a second search.
     *
     * [textCandidates] searches via [AccessibilityNodeInfo.findAccessibilityNodeInfosByText],
     * which matches BOTH node text AND contentDescription.  This is essential for
     * React-Native apps (Zepto, Blinkit) whose search bar is a TextView with visible
     * placeholder text but no separate contentDescription.
     */
    fun waitForNodeRef(
        descCandidates: List<String> = emptyList(),
        idCandidates: List<String> = emptyList(),
        textCandidates: List<String> = emptyList(),
        timeoutMs: Long = 8000,
        pollMs: Long = 200
    ): AccessibilityNodeInfo? {
        Log.d(TAG, "waitForNodeRef: timeout=$timeoutMs, descs=$descCandidates, ids=$idCandidates, texts=$textCandidates")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            // 1. contentDescription search
            for (desc in descCandidates) {
                for (root in allRoots()) {
                    val node = findNodeByDescription(root, desc)
                    if (node != null) {
                        Log.d(TAG, "waitForNodeRef: Found by description '$desc'")
                        return node
                    }
                }
            }
            // 2. viewId search
            for (id in idCandidates) {
                for (root in allRoots()) {
                    val node = findNodeByViewId(root, id)
                    if (node != null) {
                        Log.d(TAG, "waitForNodeRef: Found by ID '$id'")
                        return node
                    }
                }
            }
            // 3. text search — catches React-Native nodes whose text IS the placeholder
            for (text in textCandidates) {
                for (root in allRoots()) {
                    val nodes = root.findAccessibilityNodeInfosByText(text)
                    if (!nodes.isNullOrEmpty()) {
                        // Skip EditText nodes (those are already-open input fields)
                        val match = nodes.firstOrNull { n ->
                            n.isVisibleToUser &&
                            n.className?.toString()?.contains("EditText", ignoreCase = true) != true
                        }
                        if (match != null) {
                            Log.d(TAG, "waitForNodeRef: Found by text '$text'")
                            return match
                        }
                    }
                }
            }
            Thread.sleep(pollMs)
        }
        Log.w(TAG, "waitForNodeRef: TIMEOUT after ${timeoutMs}ms — node not found")
        return null
    }

    /**
     * Waits up to [timeoutMs] for any editable (search input) field to appear in
     * the accessibility tree, then returns it.  Used after clicking a search trigger
     * in apps that open a separate search activity (Zepto, Blinkit, Amazon).
     */
    fun waitForEditableSearchField(pkg: String? = null, timeoutMs: Long = 4000): AccessibilityNodeInfo? {
        Log.d(TAG, "waitForEditableSearchField: pkg=$pkg timeout=$timeoutMs")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val field = findProductSearchEditField(pkg)
            if (field != null) {
                Log.d(TAG, "waitForEditableSearchField: found editable field")
                return field
            }
            Thread.sleep(300)
        }
        Log.w(TAG, "waitForEditableSearchField: timed out")
        return null
    }

    /** Expose screen size for coordinate-based fallbacks in tool classes. */
    fun getScreenSizePublic(): Pair<Float, Float> = getScreenSize()

    /** Expose all window roots so tool classes can scan the accessibility tree. */
    fun allRootsPublic(): List<AccessibilityNodeInfo> = allRoots()

    /** Expose node-by-description search for tool classes. */
    fun findNodeByDescriptionPublic(root: AccessibilityNodeInfo, desc: String): AccessibilityNodeInfo? =
        findNodeByDescription(root, desc)

    // ─────────────────────────────────────────────────────────────────────────
    // Screenshot capture (API 30+ / Android 11+)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Synchronously captures the current screen as a [Bitmap].
     *
     * Uses the AccessibilityService's built-in takeScreenshot() (API 30+).
     * Blocks the calling thread for up to [timeoutMs] ms waiting for the capture.
     *
     * Returns null on API < 30, if capture fails, or if permission is not granted.
     * Callers should always handle null gracefully by falling back to non-vision logic.
     *
     * The returned bitmap is a scaled-down software copy (max [maxWidthPx] wide)
     * suitable for sending directly to the vision LLM without extra memory overhead.
     */
    fun captureScreenshotSync(
        maxWidthPx: Int = 768,
        timeoutMs: Long = 4000
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Log.w(TAG, "captureScreenshotSync: requires Android 11+ (API 30)")
            return null
        }

        val latch   = CountDownLatch(1)
        var result: Bitmap? = null

        // canTakeScreenshot capability must be declared in accessibility_service_config.xml.
        // If it was forgotten or the user hasn't re-enabled the service, catch gracefully.
        try { takeScreenshot(
            /* displayId = */ android.view.Display.DEFAULT_DISPLAY,
            /* executor  = */ Executors.newSingleThreadExecutor(),
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshotResult: ScreenshotResult) {
                    try {
                        // Convert hardware buffer → software Bitmap so we can read pixels
                        val hwBitmap = Bitmap.wrapHardwareBuffer(
                            screenshotResult.hardwareBuffer,
                            screenshotResult.colorSpace
                        ) ?: run { latch.countDown(); return }

                        // Scale down to reduce memory and LLM input token count
                        val scale = maxWidthPx.toFloat() / hwBitmap.width.coerceAtLeast(1)
                        result = if (scale < 1f) {
                            val scaledW = (hwBitmap.width  * scale).toInt()
                            val scaledH = (hwBitmap.height * scale).toInt()
                            Bitmap.createScaledBitmap(hwBitmap, scaledW, scaledH, true)
                                  .copy(Bitmap.Config.ARGB_8888, false)
                        } else {
                            hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                        }
                        hwBitmap.recycle()
                    } catch (e: Exception) {
                        Log.e(TAG, "Screenshot processing failed: ${e.message}")
                    } finally {
                        latch.countDown()
                    }
                }
                override fun onFailure(errorCode: Int) {
                    Log.e(TAG, "takeScreenshot failed with errorCode=$errorCode")
                    latch.countDown()
                }
            }
        ) } catch (se: SecurityException) {
            // canTakeScreenshot not declared in service config XML, or service was
            // enabled before the capability was added.  User must disable + re-enable
            // the accessibility service once to pick up the new capability.
            Log.e(TAG, "captureScreenshotSync: SecurityException — re-enable the accessibility service in Settings. ${se.message}")
            return null
        } catch (e: Exception) {
            Log.e(TAG, "captureScreenshotSync: unexpected error: ${e.message}")
            return null
        }

        val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (!completed) Log.w(TAG, "captureScreenshotSync: timed out after ${timeoutMs}ms")
        return result
    }

    /**
     * Types [text] into the currently-focused editable field.
     * Used by UiActionTool's "type:" step.
     */
    fun typeTextInFocus(text: String): Boolean {
        val bundle = android.os.Bundle().apply {
            putString(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        for (root in allRoots()) {
            val focused = root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.isEditable) {
                return focused.performAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, bundle
                )
            }
        }
        // Fallback: find any editable node
        for (root in allRoots()) {
            val nodes = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
            findAllNodesRecursive(root, nodes)
            val editable = nodes.firstOrNull { it.isEditable } ?: continue
            return editable.performAction(
                android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, bundle
            )
        }
        return false
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Quick Settings panel toggle (used by airplane mode, wifi, bt, etc.)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Expands the Quick Settings panel and taps a tile by its label.
     * Works for tiles like "Airplane mode", "Wi-Fi", "Bluetooth", "Do Not Disturb".
     *
     * @param tileName  Label that appears on the QS tile (case-insensitive match).
     * @param on        Desired state — used only to compose a friendly return message.
     */
    fun expandQuickSettingsAndToggle(tileName: String, on: Boolean): String {
        return try {
            // Expand the notification shade / Quick Settings
            performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            Thread.sleep(600)

            // Pull down again to fully expand Quick Settings (two-finger swipe equivalent)
            val (w, h) = getScreenSize()
            swipe(w / 2f, h * 0.04f, w / 2f, h * 0.5f, 400L)
            Thread.sleep(700)

            // Try to find and click the tile
            val clicked = findAndClickByText(tileName)
                || findAndClickByDescription(tileName)
                || findAndClickByText(tileName.lowercase())

            // Collapse the panel
            performGlobalAction(GLOBAL_ACTION_HOME)

            if (clicked) {
                val state = if (on) "enabled" else "disabled"
                "✅ $tileName $state."
            } else {
                // Fall back: open the dedicated settings screen
                "⚠️ Could not find '$tileName' tile. Opened Quick Settings manually."
            }
        } catch (e: Exception) {
            Log.e(TAG, "expandQuickSettingsAndToggle: ${e.message}")
            "⚠️ Could not toggle '$tileName': ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Toggle a Switch near labelled text (used by BatteryTool, etc.)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Finds a Switch/ToggleButton that is visually near [labelText] in the
     * current accessibility tree and clicks it to achieve the desired [on] state.
     *
     * Strategy:
     *   1. Find a node whose text/desc contains [labelText].
     *   2. Look for a sibling or nearby Switch/CheckBox/ToggleButton.
     *   3. If its checked state already matches [on], skip.  Otherwise click it.
     *
     * Returns true if the toggle was found and acted upon.
     */
    fun toggleSwitchNearText(labelText: String, on: Boolean): Boolean {
        for (root in allRoots()) {
            val allNodes = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
            findAllNodesRecursive(root, allNodes)

            val labels = allNodes.mapNotNull { node ->
                val text = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                if (!text.contains(labelText, ignoreCase = true) &&
                    !desc.contains(labelText, ignoreCase = true)) {
                    return@mapNotNull null
                }
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.isEmpty) return@mapNotNull null
                node to bounds
            }.filter { (_, bounds) ->
                // Ignore toolbar/title matches. In Samsung Settings the screen title
                // "Power saving" sits near the status bar and tapping it does nothing.
                bounds.centerY() > 180
            }.sortedBy { (_, bounds) -> bounds.centerY() }

            if (labels.isEmpty()) continue

            val toggleNodes = allNodes.mapNotNull { node ->
                val cls = node.className?.toString() ?: ""
                val id = node.viewIdResourceName ?: ""
                val text = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                val isToggle = cls.contains("Switch", ignoreCase = true) ||
                               cls.contains("CheckBox", ignoreCase = true) ||
                               cls.contains("ToggleButton", ignoreCase = true) ||
                               id.contains("switch", ignoreCase = true) ||
                               desc.equals("on", ignoreCase = true) ||
                               desc.equals("off", ignoreCase = true) ||
                               text.equals("on", ignoreCase = true) ||
                               text.equals("off", ignoreCase = true)
                if (!isToggle) return@mapNotNull null
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.isEmpty) null else node to bounds
            }

            for ((labelNode, labelBounds) in labels) {
                val rowBounds = clickableAncestorBounds(labelNode) ?: labelBounds
                val switchNode = toggleNodes
                    .filter { (_, bounds) ->
                        val sameRow = Math.abs(bounds.centerY() - labelBounds.centerY()) < 260 ||
                            rowBounds.contains(bounds.centerX(), bounds.centerY())
                        val rightSide = bounds.centerX() >= labelBounds.centerX()
                        sameRow && rightSide
                    }
                    .minByOrNull { (_, bounds) -> Math.abs(bounds.centerY() - labelBounds.centerY()) }
                    ?.first

                if (switchNode != null) {
                    // If already in desired state, do nothing. Some OEM switches do not expose
                    // isCheckable, so only trust isChecked when the class looks like a real toggle.
                    if (switchNode.isCheckable && switchNode.isChecked == on) {
                        Log.d(TAG, "toggleSwitchNearText: '$labelText' already ${if (on) "ON" else "OFF"}")
                        return true
                    }
                    performClickOnNode(switchNode)
                    Log.d(TAG, "toggleSwitchNearText: toggled '$labelText' via switch node → ${if (on) "ON" else "OFF"}")
                    return true
                }

                // Fallback for OEM rows whose switch is not exposed as a separate node:
                // tap the right side of the labelled row, where switches live.
                val (screenW, _) = getScreenSize()
                val tapX = (screenW * 0.88f).coerceAtLeast(rowBounds.right - 90f)
                val tapY = rowBounds.centerY().toFloat()
                Log.d(TAG, "toggleSwitchNearText: tapping right side of '$labelText' row at ($tapX, $tapY)")
                tap(tapX, tapY)
                return true
            }
        }
        return false
    }

    private fun clickableAncestorBounds(node: android.view.accessibility.AccessibilityNodeInfo): android.graphics.Rect? {
        var current: android.view.accessibility.AccessibilityNodeInfo? = node
        repeat(4) {
            val n = current ?: return@repeat
            if (n.isClickable) {
                val bounds = android.graphics.Rect()
                n.getBoundsInScreen(bounds)
                if (!bounds.isEmpty) return bounds
            }
            current = n.parent
        }
        return null
    }

    fun waitForCameraReady(timeoutMs: Long = 6000) = waitForNode(
        descCandidates = listOf("Shutter", "shutter", "Take photo", "Take picture", "Capture", "촬영", "Record", "Video"),
        idCandidates   = listOf("shutter_button", "capture_button", "normal_center_button",
                                "photo_capture_button", "center_button_container", "record_button"),
        timeoutMs = timeoutMs
    )

    fun waitForWhatsAppSendReady(timeoutMs: Long = 6000) = waitForNode(
        descCandidates = listOf("Send", "send"),
        idCandidates   = listOf("send", "send_button", "entry_send", "conversation_send_button"),
        timeoutMs = timeoutMs
    )

    fun clickPhotoShutter(): Boolean {
        val descriptions = listOf(
            "Shutter", "shutter", "Take photo", "Take picture", "Capture",
            "Take a photo", "Take a picture", "Double tap to take a photo",
            "촬영", "사진 촬영", "캡처"
        )
        for (desc in descriptions) {
            if (clickNodeByDescription(desc, useAction = true)) return true
        }
        val ids = listOf(
            "com.sec.android.app.camera:id/bottom_shutter_button",
            "shutter_button", "capture_button", "btn_capture", "btn_shutter",
            "center_button_container", "normal_center_button", "photo_capture_button"
        )
        for (id in ids) {
            if (clickNodeByViewId(id)) return true
        }
        if (clickBottomCenterButton()) return true
        val (w, h) = getScreenSize()
        tap(w / 2f, h * 0.85f)
        return true
    }

    fun switchCameraMode(mode: String): Boolean {
        val modeLabels = when (mode.lowercase()) {
            "photo"    -> listOf("PHOTO", "Photo", "사진")
            "portrait" -> listOf("PORTRAIT", "Portrait", "인물 사진", "Bokeh")
            "panorama" -> listOf("PANORAMA", "Panorama", "파노라마")
            "night"    -> listOf("NIGHT", "Night", "Nightography", "야간", "Night mode")
            "pro"      -> listOf("PRO", "Pro", "전문가")
            "video"    -> listOf("VIDEO", "Video", "동영상")
            else       -> listOf(mode.uppercase(), mode.replaceFirstChar { it.uppercase() })
        }
        for (label in modeLabels) {
            if (findAndClickByText(label) || findAndClickByDescription(label)) return true
        }
        return false
    }

    /**
     * Called AFTER the search trigger has already been clicked and the search input
     * screen is open. Skips the trigger-click step — only finds the EditText and types.
     *
     * Use this when [waitForNodeRef] + [performClickOnNode] already opened the search
     * screen. Calling [searchInApp] in that situation would re-click the trigger (bad).
     */
    fun typeInFoundSearchField(query: String, pkg: String? = null): Boolean {
        Log.d(TAG, "typeInFoundSearchField: query='$query' pkg=$pkg")

        // Primary: look for a proper EditText or React Native input
        val editNode = findProductSearchEditField(pkg)
        if (editNode != null) {
            Log.d(TAG, "typeInFoundSearchField: found edit field, typing")
            return typeInSearchField(editNode, query)
        }

        // Zepto / Blinkit fallback: try typing into whatever node currently has
        // input focus — after tapping the search trigger, the search input should
        // have grabbed focus even if it doesn't appear as "editable" in the tree.
        Log.w(TAG, "typeInFoundSearchField: no editable field — trying focused node")
        val typed = typeTextInFocus(query)
        if (typed) {
            Thread.sleep(1500)  // wait for suggestions to appear
            // 1. Try clicking the first suggestion by text
            if (clickFirstSuggestion(query)) return true
            // 2. Try clicking by position (below the search bar — top ~25% of screen)
            val (w, h) = getScreenSize()
            if (clickFirstSuggestionByPosition((h * 0.22f).toInt())) return true
            // 3. Try submit button or keyboard enter key
            if (!clickSearchSubmitButton()) {
                tap(w * 0.92f, h * 0.90f)
            }
            return true
        }

        Log.w(TAG, "typeInFoundSearchField: no field found at all")
        return false
    }

    /**
     * Types [query] into the product search bar of the foreground app.
     *
     * [packageName] is the app's package ID (e.g. "com.grofers.customerapp").
     * Providing it enables package-specific ViewID lookups which are far more
     * reliable than generic text matching.
     *
     * Strategy:
     *   1. Close any overlays / dialogs (location permission pop-ups, etc.)
     *   2. Find the PRODUCT search bar — not the location/address bar at the top
     *   3. Click it to open the search activity
     *   4. Find the editable field and type the query
     *   5. Submit via IME action or "Search" button
     */
    fun searchInApp(query: String, packageName: String? = null): Boolean {
        Log.d(TAG, "searchInApp: query='$query' pkg=$packageName")
        closeOverlays()
        Thread.sleep(500)

        // Step 1: find and click the search trigger (bar / icon)
        val trigger = findProductSearchTrigger(packageName)
        if (trigger != null) {
            Log.d(TAG, "searchInApp: found search trigger, clicking")
            performClickOnNode(trigger)
            Thread.sleep(1200)   // wait for search activity / keyboard to open
        } else {
            Log.w(TAG, "searchInApp: no search trigger found — trying edit field directly")
        }

        // Step 2: find the real editable search field and type
        val editNode = findProductSearchEditField(packageName)
        if (editNode != null) {
            return typeInSearchField(editNode, query)
        }

        Log.w(TAG, "searchInApp: could not find an editable search field")
        return false
    }

    /**
     * Finds the PRODUCT search bar (not the delivery-address / location bar).
     *
     * Priority:
     *   1. Known package-specific full ViewIDs (most reliable)
     *   2. Generic partial ID match for "search"
     *   3. Text/hint/description match — with aggressive location filtering
     */
    private fun findProductSearchTrigger(pkg: String?): AccessibilityNodeInfo? {
        // ── 1. Package-specific ViewIDs ──────────────────────────────────────
        val pkgIds: List<String> = when (pkg) {
            "com.grofers.customerapp" -> listOf(           // Blinkit
                "com.grofers.customerapp:id/text_view_search_suggestions",
                "com.grofers.customerapp:id/z_search_bar",
                "com.grofers.customerapp:id/search_bar",
                "com.grofers.customerapp:id/search_view",
                "com.grofers.customerapp:id/vsearch_parent",
                "com.grofers.customerapp:id/tv_search_text",
                "com.grofers.customerapp:id/search_box_container"
            )
            "com.zeptonow.zeptoconsumerapp" -> listOf(     // Zepto
                "com.zeptonow.zeptoconsumerapp:id/etSearch",
                "com.zeptonow.zeptoconsumerapp:id/search_bar",
                "com.zeptonow.zeptoconsumerapp:id/search_container",
                "com.zeptonow.zeptoconsumerapp:id/home_search_bar",
                "com.zeptonow.zeptoconsumerapp:id/tvSearch",
                "com.zeptonow.zeptoconsumerapp:id/search_click_view"
            )
            "in.amazon.mShop.android.shopping",
            "com.amazon.mShop.android.shopping" -> listOf( // Amazon
                "in.amazon.mShop.android.shopping:id/chrome_search_hint_view",
                "in.amazon.mShop.android.shopping:id/rs_search_src_text",
                "in.amazon.mShop.android.shopping:id/gw_mobile_search_bar_state0"
            )
            "in.swiggy.android" -> listOf(                 // Swiggy / Instamart
                "in.swiggy.android:id/search_bar",
                "in.swiggy.android:id/iv_search",
                "in.swiggy.android:id/tv_search_text"
            )
            "com.flipkart.android" -> listOf(
                "com.flipkart.android:id/search_widget_textbox"
            )
            else -> emptyList()
        }
        for (id in pkgIds) {
            for (root in allRoots()) {
                findNodeByViewId(root, id)?.let {
                    Log.d(TAG, "findProductSearchTrigger: found via pkg-specific ID '$id'")
                    return it
                }
            }
        }

        // ── 2. Generic partial-ID match for "search" ─────────────────────────
        val genericIds = listOf("search_bar", "search_box", "search_container",
                                 "search_view", "search_widget", "search_input",
                                 "search_hint", "product_search")
        for (id in genericIds) {
            for (root in allRoots()) {
                findNodeByViewId(root, id)?.let {
                    if (!isLocationNode(it)) {
                        Log.d(TAG, "findProductSearchTrigger: found via generic ID '$id'")
                        return it
                    }
                }
            }
        }

        // ── 3. Text / hint / description match with strict location filtering ─
        val (_, screenH) = getScreenSize()
        // Location bar sits in top ~8% of screen; product search bar is 4-42%
        val minY = screenH * 0.04f
        val maxY = screenH * 0.42f

        for (root in allRoots()) {
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            findAllNodesRecursive(root, candidates)

            for (node in candidates) {
                if (!node.isClickable && !node.isEditable && !node.isFocusable) continue
                if (isLocationNode(node)) continue

                val text = node.text?.toString()?.lowercase() ?: ""
                val hint = node.hintText?.toString()?.lowercase() ?: ""
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""

                val hasSearchLabel = listOf(text, hint, desc)
                    .any { (it.contains("search") || it.contains("find") || it.contains("order")) 
                           && !it.contains("location") && !it.contains("address") }
                if (!hasSearchLabel) continue

                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.isEmpty) continue
                if (rect.centerY() < minY || rect.centerY() > maxY) continue

                Log.d(TAG, "findProductSearchTrigger: found via text/desc '$hint$desc'")
                return node
            }
        }
        return null
    }

    /**
     * Returns true if [node] is a delivery-address / location input.
     * These must never be treated as the product search bar.
     */
    private fun isLocationNode(node: AccessibilityNodeInfo): Boolean {
        val locationKeywords = listOf(
            "location", "address", "deliver", "delivery to", "delivering to",
            "pincode", "area", "locality", "city", "enter your location",
            "change location", "select location", "set location", "add address",
            "address_bar", "location_bar", "delivery_location", "deliver to",
            "delivery_text", "location_text", "tv_location", "select address",
            "zip code", "landmark", "apartment", "street"
        )
        val text = node.text?.toString()?.lowercase() ?: ""
        val hint = node.hintText?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val id   = node.viewIdResourceName?.lowercase() ?: ""

        // Blinkit/Zepto specifically uses certain IDs for location/address
        val locationIds = listOf("location", "address", "pincode", "tv_location", "tvlocation", "delivery_to", "address_container")
        if (locationIds.any { id.contains(it) && !id.contains("search") }) return true

        // Blinkit specifically uses an image for its "Lays" banner/promo that sometimes gets matched
        if (id.contains("image") || id.contains("promo") || id.contains("banner")) {
            return true
        }

        return locationKeywords.any { kw ->
            text.contains(kw) || hint.contains(kw) || desc.contains(kw) || id.contains(kw)
        }
    }

    /**
     * After the search trigger has been clicked and the search activity opened,
     * finds the editable search field (EditText).
     */
    private fun findProductSearchEditField(pkg: String?): AccessibilityNodeInfo? {
        for (root in allRoots()) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findAllNodesRecursive(root, nodes)

            // ── Tier 1: proper EditText nodes ───────────────────────────────────
            val editables = nodes.filter { node ->
                val cls = node.className?.toString() ?: ""
                (node.isEditable || cls.contains("EditText", ignoreCase = true))
                && !isLocationNode(node)
            }

            // Prefer fields whose hint/id/text says "search"
            editables.firstOrNull { node ->
                val hint = node.hintText?.toString()?.lowercase() ?: ""
                val id   = node.viewIdResourceName?.lowercase() ?: ""
                val txt  = node.text?.toString()?.lowercase() ?: ""
                hint.contains("search") || id.contains("search") || txt.contains("search")
            }?.let { return it }

            editables.firstOrNull()?.let { return it }

            // ── Tier 2: React Native inputs (isEditable=false, but ACTION_SET_TEXT works) ─
            // React Native wraps its TextInput in a native view that doesn't set
            // isEditable=true in the accessibility tree, but does support
            // ACTION_SET_TEXT.  Identify these by:
            //   • the view is focusable and currently focused (user just tapped it)
            //   • OR its viewId / hint / text contains "search"
            //   • AND it is NOT a location node
            val rnCandidates = nodes.filter { node ->
                !isLocationNode(node) &&
                node.isVisibleToUser &&
                (node.isFocusable || node.isFocused)
            }

            // Highest-priority RN: currently focused (user just tapped the search trigger)
            rnCandidates.firstOrNull { it.isFocused }?.let { node ->
                Log.d(TAG, "findProductSearchEditField: RN focused node ${node.viewIdResourceName}")
                return node
            }

            // Next: RN node whose id/hint/text contains "search"
            rnCandidates.firstOrNull { node ->
                val hint = node.hintText?.toString()?.lowercase() ?: ""
                val id   = node.viewIdResourceName?.lowercase() ?: ""
                val txt  = node.text?.toString()?.lowercase() ?: ""
                hint.contains("search") || id.contains("search") || txt.contains("search")
            }?.let { node ->
                Log.d(TAG, "findProductSearchEditField: RN search-hint node ${node.viewIdResourceName}")
                return node
            }
        }
        return null
    }

    private fun typeInSearchField(node: AccessibilityNodeInfo, text: String): Boolean {
        // Click first to ensure focus — essential for React Native inputs (Zepto/Blinkit)
        // which won't accept ACTION_SET_TEXT unless they're focused.
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        Thread.sleep(400)

        val clearArgs = android.os.Bundle().apply {
            putString(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
        Thread.sleep(200)

        val args = android.os.Bundle().apply {
            putString(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }

        val textSet = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!textSet) {
            // ACTION_SET_TEXT failed — try typeTextInFocus as a last resort for RN inputs
            Log.w(TAG, "typeInSearchField: ACTION_SET_TEXT failed, trying typeTextInFocus")
            typeTextInFocus(text)
        }

        Thread.sleep(1500) // wait for suggestions to populate

        // ── Submit the search ────────────────────────────────────────────────────
        // Try multiple strategies in order of reliability:

        // 1. On-screen search suggestion that matches the typed query
        //    (preferred for Zepto/Blinkit — tapping a suggestion loads results faster)
        if (clickFirstSuggestion(text)) {
            Log.d(TAG, "typeInSearchField: submitted via first suggestion (text match)")
            return true
        }

        // 2. Position-based: tap the topmost clickable row below the search field.
        //    Zepto/Blinkit use React Native views that may have empty text/desc but
        //    appear visually as suggestion rows below the input.
        val nodeRect = Rect()
        node.getBoundsInScreen(nodeRect)
        if (clickFirstSuggestionByPosition(nodeRect.bottom)) {
            Log.d(TAG, "typeInSearchField: submitted via position-based suggestion tap")
            return true
        }

        // 3. IME Enter (works on standard EditText; submits to search results)
        if (node.performAction(ACTION_IME_ENTER)) {
            Log.d(TAG, "typeInSearchField: submitted via ACTION_IME_ENTER")
            return true
        }

        // 4. On-screen "Search" button (common in Zepto/Blinkit after typing)
        if (clickSearchSubmitButton()) {
            Log.d(TAG, "typeInSearchField: submitted via search button")
            return true
        }

        // 5. Keyboard bottom-right tap — covers "Search" / "Go" IME key
        val (w, h) = getScreenSize()
        tap(w * 0.92f, h * 0.90f)
        Thread.sleep(150)
        tap(w * 0.92f, h * 0.85f)

        return true
    }

    /**
     * Taps the first visible suggestion row below [searchBarBottom].
     *
     * Zepto and Blinkit are React Native apps whose suggestion rows often have
     * empty text and contentDescription — accessibility text search misses them.
     * Instead, we collect ALL clickable nodes below the search field and tap the
     * topmost one, which is always the first suggestion.
     *
     * Returns true if a suitable node was found and tapped.
     */
    private fun clickFirstSuggestionByPosition(searchBarBottom: Int): Boolean {
        val (w, h) = getScreenSize()
        // Must be below the search bar and above the bottom nav (85% of screen)
        val minY = maxOf(searchBarBottom, (h * 0.20f).toInt())
        val maxY = (h * 0.85f).toInt()

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        for (root in allRoots()) {
            collectClickableNodes(root).forEach { node ->
                val rect = Rect()
                node.getBoundsInScreen(rect)
                // Must span at least 40% of screen width (a proper row, not an icon)
                if (rect.top >= minY && rect.bottom <= maxY
                    && rect.width() > w * 0.40f && !rect.isEmpty) {
                    candidates.add(node)
                }
            }
        }

        if (candidates.isEmpty()) {
            Log.d(TAG, "clickFirstSuggestionByPosition: no candidates below y=$searchBarBottom")
            return false
        }

        // Sort by Y (top-most = first suggestion)
        val best = candidates.minByOrNull { node ->
            val r = Rect(); node.getBoundsInScreen(r); r.top
        } ?: return false

        val rect = Rect()
        best.getBoundsInScreen(rect)
        Log.d(TAG, "clickFirstSuggestionByPosition: tapping topmost row at y=${rect.top}..${rect.bottom}")
        return performClickOnNode(best)
    }

    fun findAllNodesRecursivePublic(node: AccessibilityNodeInfo?, result: MutableList<AccessibilityNodeInfo>) {
        findAllNodesRecursive(node, result)
    }

    private fun findAllNodesRecursive(node: AccessibilityNodeInfo?, result: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        result.add(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                findAllNodesRecursive(child, result)
            }
        }
    }

    private fun closeOverlays() {
        val closeLabels = listOf("Close", "Dismiss", "x", "X", "SKIP", "Skip", "Okay", "Got it", "Allow", "Confirm", "Proceed")
        for (root in allRoots()) {
            for (label in closeLabels) {
                val nodes = root.findAccessibilityNodeInfosByText(label)
                if (!nodes.isNullOrEmpty()) {
                    for (node in nodes) {
                        if (performClickOnNode(node)) {
                            Thread.sleep(500)
                            return
                        }
                    }
                }
                findNodeByDescription(root, label)?.let { node ->
                    if (performClickOnNode(node)) {
                        Thread.sleep(500)
                        return
                    }
                }
            }
            
            // Special check for full-screen "Close" buttons or scrims (Common in Zepto/Blinkit)
            val clickableNodes = collectClickableNodes(root)
            for (node in clickableNodes) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val isFullScreen = rect.width() >= getScreenSize().first * 0.9f && rect.height() >= getScreenSize().second * 0.9f
                if (isFullScreen && (node.contentDescription?.toString()?.contains("Close", ignoreCase = true) == true || 
                    node.text?.toString()?.contains("Close", ignoreCase = true) == true)) {
                    performClickOnNode(node)
                    Thread.sleep(500)
                    return
                }
            }
        }
    }

    private fun typeInEditField(text: String): Boolean {
        for (root in allRoots()) {
            val editNode = findEditableNode(root) ?: continue
            editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Thread.sleep(300)
            
            // Clear existing text
            val clearArgs = android.os.Bundle().apply {
                putString(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
            Thread.sleep(200)

            val args = android.os.Bundle().apply {
                putString(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                Thread.sleep(1000) // Wait for suggestions to populate
                
                // Try to dismiss the keyboard's "Enter" key or suggestions
                serviceScope.launch(Dispatchers.Main) {
                    // Close any overlay that might have popped up after typing
                    closeOverlays()
                    delay(300)
                    
                    // 1. Try to click a suggestion first - most reliable for apps like Zepto
                    if (!clickFirstSuggestion(text)) {
                        // 2. Try to find a search button on the screen
                        if (!clickSearchSubmitButton()) {
                            // 3. Last resort: Multiple precision taps for various keyboard "Search/Enter" layouts
                            val (w, h) = getScreenSize()
                            // We tap a vertical strip in the bottom-right corner to hit different keyboard heights
                            tap(w * 0.90f, h * 0.92f) // Very low (Gboard / Samsung)
                            delay(150)
                            tap(w * 0.90f, h * 0.85f) // Middle (Gboard)
                            delay(150)
                            tap(w * 0.90f, h * 0.78f) // High (Custom keyboards)
                            
                            // Also try clicking the magnifying glass if it's part of the search bar
                            val rect = Rect()
                            editNode.getBoundsInScreen(rect)
                            tap(rect.right - 50f, rect.centerY().toFloat())
                        }
                    }
                }
                
                serviceScope.launch(Dispatchers.IO) {
                    delay(2500)
                    clickSaveContactButton()
                }
                return true
            }
        }
        return false
    }

    private fun clickFirstSuggestion(query: String): Boolean {
        for (root in allRoots()) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            findClickableNodesContaining(root, query, nodes)
            for (node in nodes) {
                // Don't click the edit box itself
                if (node.className?.toString()?.contains("EditText") == true) continue
                if (performClickOnNode(node)) return true
            }
        }
        return false
    }

    private fun findClickableNodesContaining(node: AccessibilityNodeInfo?, text: String, result: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        val nodeText = node.text?.toString() ?: ""
        val nodeDesc = node.contentDescription?.toString() ?: ""
        if (node.isClickable && (nodeText.contains(text, ignoreCase = true) || nodeDesc.contains(text, ignoreCase = true))) {
            result.add(node)
        }
        for (i in 0 until node.childCount) {
            findClickableNodesContaining(node.getChild(i), text, result)
        }
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        
        // Priority 1: Check for explicit "Search" hint or content description
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val hint = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            node.hintText?.toString()?.lowercase() ?: ""
        } else ""
        
        val isSearchBox = text.contains("search") || desc.contains("search") || hint.contains("search") ||
                          text.contains("find") || desc.contains("find") || hint.contains("find")

        if (isSearchBox && (node.isEditable || node.className?.toString()?.contains("EditText") == true)) {
            return node
        }

        // Priority 2: Standard editable check
        if (node.isEditable || node.className?.toString()?.contains("EditText") == true) {
            // Filter out location bars/address bars if possible
            if (!text.contains("location") && !desc.contains("location") && !hint.contains("location") &&
                !text.contains("address") && !desc.contains("address") && !hint.contains("address")) {
                return node
            }
        }

        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun clickSaveContactButton() {
        val saveLabels = listOf("Save", "Done", "DONE", "SAVE", "Ok", "OK", "Add", "Create")
        for (root in allRoots()) {
            for (label in saveLabels) {
                findNodeByTextRecursive(root, label)?.let { node ->
                    if (performClickOnNode(node)) return
                }
            }
        }
    }

    private fun clickSearchSubmitButton(): Boolean {
        val labels = listOf("Search", "Go", "Done", "Submit", "search", "Search items")
        val ids = listOf("search_button", "search_go_btn", "search_mag_icon", "search_src_text")
        
        for (root in allRoots()) {
            // Try by ID first (often more reliable for icons)
            for (id in ids) {
                findNodeByViewId(root, id)?.let { node ->
                    if (performClickOnNode(node)) return true
                }
            }
            
            // Then by text/desc
            for (label in labels) {
                val node = findNodeByDescription(root, label) ?: findNodeByTextRecursive(root, label) ?: continue
                if (performClickOnNode(node)) return true
            }
        }
        return false
    }

    fun clickWhatsAppCallButton(isVideo: Boolean): Boolean {
        Log.d(TAG, "clickWhatsAppCallButton: isVideo=$isVideo")

        // WhatsApp View IDs (most reliable when present)
        val ids = if (isVideo)
            listOf("video_call", "video_call_btn", "btn_video_call", "videocall_btn", "com.whatsapp:id/video_call_btn")
        else
            listOf("voice_call", "voice_call_btn", "btn_voice_call", "audiocall_btn", "com.whatsapp:id/voice_call_btn")
        for (id in ids) {
            if (clickNodeByViewId(id)) { Log.d(TAG, "clickWhatsAppCallButton: clicked via ID"); return true }
        }

        // Accessibility description — try specific labels first to avoid matching the bottom "Calls" tab
        val descriptions = if (isVideo)
            listOf("Video call", "video call", "Start video call", "مكالمة فيديو", "वीडियो कॉल")
        else
            listOf("Voice call", "voice call", "Start voice call", "Audio call", "مكالمة صوتية", "वॉइस कॉल")
        for (desc in descriptions) {
            // Only click the node if its center Y is in the toolbar region (y > 80dp = ~240px at 3x)
            // This avoids accidentally tapping the bottom nav "Calls" tab or a status-bar element.
            val (_, h) = getScreenSize()
            val toolbarMinY = h * 0.07f   // ~168px  – below status bar
            val toolbarMaxY = h * 0.15f   // ~360px  – below the action bar

            for (root in allRoots()) {
                val node = findNodeByDescription(root, desc) ?: continue
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val cy = rect.centerY().toFloat()
                Log.d(TAG, "clickWhatsAppCallButton: '$desc' bounds=$rect cy=$cy toolbarRange=[$toolbarMinY,$toolbarMaxY]")
                if (cy in toolbarMinY..toolbarMaxY) {
                    // Node is in the toolbar — prefer tapping directly at its center
                    if (!rect.isEmpty) {
                        Log.d(TAG, "clickWhatsAppCallButton: tapping call button at (${rect.centerX()}, ${rect.centerY()})")
                        tap(rect.centerX().toFloat(), rect.centerY().toFloat())
                        return true
                    }
                }
            }
        }

        // Coordinate fallback: WhatsApp chat action bar
        //   Status bar  ≈ 88 px  (device-reported via window insets)
        //   Toolbar h   ≈ 176 px (56dp × 3.0 density)   → center Y ≈ 88 + 88 = 176 px → ~7.3%
        //   Voice-call icon is 2nd-from-right; video-call is 3rd-from-right.
        //   On 1080 px wide: voice ≈ x=890 (82%), video ≈ x=810 (75%)
        val (w, h) = getScreenSize()
        val cy = h * 0.073f   // ≈176 px on 2400-high screen
        val cx = if (isVideo) w * 0.75f else w * 0.82f
        Log.w(TAG, "clickWhatsAppCallButton: coordinate fallback → tapping ($cx, $cy)")
        tap(cx, cy)
        return true
    }

    fun clickWhatsAppSend(): Boolean {
        Log.d(TAG, "clickWhatsAppSend: Attempting to send message")
        val descriptions = listOf("Send", "send", "Send message", "Send voice message", "Send button")
        for (desc in descriptions) {
            if (findAndClickByDescription(desc)) return true
        }
        val ids = listOf("send", "send_button", "entry_send", "conversation_send_button", "btn_send", "com.whatsapp:id/send")
        for (id in ids) {
            if (clickNodeByViewId(id)) return true
        }
        return false
    }

    fun clickNodeByDescription(desc: String, useAction: Boolean = true): Boolean {
        for (root in allRoots()) {
            val found = findNodeByDescription(root, desc) ?: continue
            Log.d(TAG, "clickNodeByDescription: Found '$desc'")
            return if (useAction) {
                performClickOnNode(found)
            } else {
                val rect = Rect()
                found.getBoundsInScreen(rect)
                if (!rect.isEmpty) { 
                    Log.d(TAG, "clickNodeByDescription: Tapping center of '$desc'")
                    tap(rect.centerX().toFloat(), rect.centerY().toFloat())
                    true 
                }
                else false
            }
        }
        return false
    }

    fun clickNodeByViewId(fragment: String): Boolean {
        for (root in allRoots()) {
            val node = findNodeByViewId(root, fragment) ?: continue
            Log.d(TAG, "clickNodeByViewId: Found ID '$fragment'")
            return performClickOnNode(node)
        }
        return false
    }

    fun clickBottomCenterButton(): Boolean {
        val (screenW, screenH) = getScreenSize()
        // Shutter is usually in the bottom 25% of the screen, centered.
        val bottomZoneTop = screenH * 0.70f
        val bottomZoneBottom = screenH * 0.96f
        val centerX = screenW / 2f
        val centerBand = screenW * 0.30f 
        
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = 0
        
        for (root in allRoots()) {
            collectClickableNodes(root).forEach { node ->
                val rect = Rect()
                node.getBoundsInScreen(rect)
                
                if (rect.isEmpty || rect.centerY() < bottomZoneTop || rect.centerY() > bottomZoneBottom || 
                    Math.abs(rect.centerX() - centerX) > centerBand) return@forEach
                
                // Avoid tiny icons or giant backgrounds
                val area = rect.width() * rect.height()
                if (area < 4000) return@forEach // too small for a shutter
                
                if (area > bestArea) { 
                    bestArea = area
                    bestNode = node 
                }
            }
        }
        
        bestNode?.let {
            Log.d(TAG, "clickBottomCenterButton: Clicking best candidate node in bottom-center area")
            return performClickOnNode(it)
        }
        
        // Final fallback: tap absolute coordinates
        Log.w(TAG, "clickBottomCenterButton: No suitable node found, tapping absolute coordinate")
        tap(centerX, screenH * 0.85f)
        return true
    }

    fun performClickOnNode(node: AccessibilityNodeInfo): Boolean {
        // Try ACTION_CLICK on the node itself if it's marked clickable
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "performClickOnNode: Success via ACTION_CLICK on node")
            return true
        }
        
        // Try up to 3 parents (often the click listener is on a container)
        var parent = node.parent
        repeat(3) { level ->
            if (parent != null) {
                if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Log.d(TAG, "performClickOnNode: Success via ACTION_CLICK on parent level ${level + 1}")
                    return true
                }
                parent = parent.parent
            }
        }
        
        // Final fallback: tap the screen coordinates of the node's center
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            val cx = rect.centerX().toFloat()
            val cy = rect.centerY().toFloat()
            Log.d(TAG, "performClickOnNode: Falling back to tap at ($cx, $cy)")
            tap(cx, cy)
            return true
        }
        
        Log.w(TAG, "performClickOnNode: Failed to click or tap node")
        return false
    }

    private fun findNodeByDescription(node: AccessibilityNodeInfo?, desc: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val cd = node.contentDescription?.toString() ?: ""
        if (cd.contains(desc, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            val found = findNodeByDescription(node.getChild(i), desc)
            if (found != null) return found
        }
        return null
    }

    private fun findNodeByViewId(node: AccessibilityNodeInfo?, fragment: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val viewId = node.viewIdResourceName ?: ""
        if (viewId.contains(fragment, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            val found = findNodeByViewId(node.getChild(i), fragment)
            if (found != null) return found
        }
        return null
    }

    private fun collectClickableNodes(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        if (node == null) return emptyList()
        val result = mutableListOf<AccessibilityNodeInfo>()
        if (node.isClickable) result.add(node)
        for (i in 0 until node.childCount) result.addAll(collectClickableNodes(node.getChild(i)))
        return result
    }

    private fun allRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { roots.add(it) }
        try {
            windows?.forEach { win ->
                win.root?.let { if (!roots.any { r -> r.windowId == it.windowId }) roots.add(it) }
            }
        } catch (_: Exception) {}
        return roots
    }

    /**
     * Returns only windows that belong to camera apps — specifically excludes this
     * agent app's own windows (package "com.example.aiagent").
     *
     * WHY THIS MATTERS: The agent app shows status messages like
     * "✅ recording 3s from front camera…" in its chat UI. When [allRoots] is used
     * inside [isVideoMode] / [isCurrentlyFrontCamera], the accessibility service reads
     * that agent text and produces false positives — e.g., thinking the camera is
     * already in video mode when it isn't.
     *
     * Using [cameraRoots] for all camera-state checks prevents this entirely.
     */
    private fun cameraRoots(): List<AccessibilityNodeInfo> {
        val agentPackage = packageName ?: "com.example.aiagent"
        return allRoots().filter { root ->
            val pkg = root.packageName?.toString() ?: ""
            pkg != agentPackage   // exclude agent app; accept camera app + any other app
        }
    }

    private fun getScreenSize(): Pair<Float, Float> {
        return try {
            val dm = resources.displayMetrics
            Log.d(TAG, "getScreenSize: ${dm.widthPixels}x${dm.heightPixels}")
            Pair(dm.widthPixels.toFloat(), dm.heightPixels.toFloat())
        } catch (e: Exception) {
            Log.e(TAG, "getScreenSize failed", e)
            Pair(1080f, 2400f)
        }
    }
}
