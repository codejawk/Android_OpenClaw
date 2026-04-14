package com.example.aiagent

import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.aiagent.utils.PermissionManager

/**
 * PermissionOnboardingActivity — shown on first launch to explain and request permissions.
 *
 * Shows a list of required permissions with rationale, then requests them all at once.
 * The two special permissions (WRITE_SETTINGS, ACCESS_NOTIFICATION_POLICY) cannot be
 * requested here — they are handled inline in AndroidToolSet when the relevant tool is
 * first called, redirecting the user to the appropriate system settings screen.
 *
 * After granting or denying, the user is returned to MainActivity.
 */
class PermissionOnboardingActivity : AppCompatActivity() {

    private lateinit var permissionManager: PermissionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionManager = PermissionManager(this)

        // If all permissions are already granted, skip onboarding
        if (permissionManager.areBasicPermissionsGranted()) {
            finish()
            return
        }

        buildOnboardingUI()
    }

    private fun buildOnboardingUI() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 72, 48, 48)
        }

        // Title
        root.addView(TextView(this).apply {
            text = "Permissions Required"
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        // Subtitle
        root.addView(TextView(this).apply {
            text = "AI Agent needs the following permissions to control your device:"
            textSize = 15f
            setPadding(0, 0, 0, 32)
        })

        // Permission list
        permissionManager.getPermissionDescriptions().forEach { info ->
            root.addView(TextView(this).apply {
                text = "• ${info.title}\n  ${info.reason}"
                textSize = 14f
                setPadding(0, 0, 0, 20)
                setLineSpacing(4f, 1.0f)
            })
        }

        // Note about special permissions
        root.addView(TextView(this).apply {
            text = "\nNote: Brightness control and Do Not Disturb require additional " +
                "permissions that will be requested when you first use those commands."
            textSize = 13f
            setTextColor(0xFF757575.toInt())
            setPadding(0, 16, 0, 48)
        })

        // Grant button
        root.addView(Button(this).apply {
            text = "Grant Permissions & Continue"
            setOnClickListener {
                permissionManager.requestBasicPermissions()
            }
        })

        setContentView(root)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionManager.REQUEST_CODE_BASIC) {
            // Return to MainActivity regardless of grant result
            // Denied permissions will be handled gracefully in each tool at call time
            finish()
        }
    }
}
