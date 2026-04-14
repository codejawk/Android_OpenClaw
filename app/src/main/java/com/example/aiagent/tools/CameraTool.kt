package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService
import kotlinx.coroutines.*

class CameraTool(private val context: Context) {
    private val TAG = "CameraTool"

    /**
     * Minimum time to wait after firing a camera intent before querying the
     * accessibility tree.  Without this guard, waitForCameraReady() can return
     * in ~160ms on stale nodes from a *previous* camera session that are still
     * lingering in the accessibility window list.  The camera app itself takes
     * 1-2 seconds to appear and become the active window.
     */
    private val CAMERA_LAUNCH_GUARD_MS = 1800L

    /**
     * Opens the camera, optionally switches [facing] / [mode], waits an optional
     * [afterSeconds] user-requested delay, then automatically fires the shutter.
     */
    fun open_camera(mode: String = "photo", facing: String = "back", afterSeconds: Int = 0): String {
        val svc = AIAgentAccessibilityService.instance
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)

            CoroutineScope(Dispatchers.IO).launch {
                // Guard: let the camera app actually become the active window before
                // querying the accessibility tree. Without this, waitForCameraReady()
                // can fire on stale nodes from a previous session in ~160ms.
                delay(CAMERA_LAUNCH_GUARD_MS)

                // Step 1 — poll until the shutter button is visible (camera fully loaded)
                svc?.waitForCameraReady(timeoutMs = 6000)

                // Step 2 — ensure camera is facing the right way (front/back)
                Log.d(TAG, "open_camera: ensuring facing=$facing")
                delay(300)
                val switchPerformed = svc?.ensureCameraFacing(facing) ?: false
                if (switchPerformed) {
                    delay(3000)   // sensor reinit + transition animation
                }

                // Step 3 — switch mode (portrait, panorama, night…)
                val normMode = mode.lowercase()
                if (normMode != "photo") {
                    svc?.switchCameraMode(normMode)
                    delay(800)
                }

                // Step 4 — optional user-requested delay ("take photo after 3 seconds")
                if (afterSeconds > 0) {
                    Log.d(TAG, "open_camera: waiting ${afterSeconds}s before shutter")
                    delay(afterSeconds * 1000L)
                }

                // Step 5 — fire the shutter
                Log.d(TAG, "open_camera: clicking shutter (facing=$facing mode=$normMode)")
                svc?.clickPhotoShutter()
            }

            val modeLabel  = if (mode.lowercase() == "photo") "" else " in $mode mode"
            val delayLabel = if (afterSeconds > 0) " after ${afterSeconds}s" else ""
            "Taking photo from ${facing} camera${modeLabel}${delayLabel}…"
        } catch (e: Exception) { "Error opening camera: ${e.message}" }
    }

    fun record_video(duration: Int = 10, facing: String = "back"): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "Enable Accessibility Service to record video."

        val intent = Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            context.startActivity(intent)

            CoroutineScope(Dispatchers.IO).launch {
                // ── Guard: wait for camera app to actually become the active window ──
                // Without this, waitForCameraReady() fires after ~160ms on STALE nodes
                // from a previous camera session still in the accessibility window list.
                // The camera app itself takes 1-2 seconds to open.
                delay(CAMERA_LAUNCH_GUARD_MS)

                // ── Step 1: Wait for camera UI to be ready ──────────────────────────
                val ready = svc.waitForCameraReady(timeoutMs = 6000)
                if (!ready) {
                    Log.w(TAG, "record_video: camera not ready after ${CAMERA_LAUNCH_GUARD_MS + 6000}ms")
                }

                // ── Step 2: Switch to Video mode ────────────────────────────────────
                // isVideoMode() now uses cameraRoots() which filters out the agent
                // app's own windows, so "recording 3s from front camera…" status text
                // in the chat UI will no longer produce a false positive here.
                val inVideoMode = svc.ensureVideoMode()
                Log.d(TAG, "record_video: ensureVideoMode result=$inVideoMode")
                delay(1200)   // let video mode animation settle

                // ── Step 3: Switch to requested facing ──────────────────────────────
                val switched = svc.ensureCameraFacing(facing)
                Log.d(TAG, "record_video: ensureCameraFacing($facing) switched=$switched")
                if (switched) {
                    delay(2500)   // sensor reinit after flip
                    svc.waitForCameraReady(timeoutMs = 4000)
                }

                // ── Step 4: Start recording ─────────────────────────────────────────
                Log.d(TAG, "record_video: clicking record start")
                svc.clickRecordButton(isStop = false)

                // ── Step 5: Record for requested duration ───────────────────────────
                delay(duration * 1000L)

                // ── Step 6: Stop recording ──────────────────────────────────────────
                Log.d(TAG, "record_video: clicking record stop")
                svc.clickRecordButton(isStop = true)
            }

            "Recording ${duration}s from ${facing} camera…"
        } catch (e: Exception) { "Error starting recording: ${e.message}" }
    }
}
