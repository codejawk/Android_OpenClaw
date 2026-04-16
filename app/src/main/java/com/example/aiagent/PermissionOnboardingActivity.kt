package com.example.aiagent

import android.graphics.Typeface
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.aiagent.utils.PermissionManager

/**
 * Startup permission dashboard.
 *
 * Runtime permissions can be requested in-app. Android special permissions
 * cannot be granted programmatically, so each row opens the correct Settings
 * screen where the user toggles access for AI Agent.
 */
class PermissionOnboardingActivity : AppCompatActivity() {

    private lateinit var permissionManager: PermissionManager
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permissionManager = PermissionManager(this)
        buildOnboardingUI()
    }

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized) renderPermissionRows()
    }

    private fun buildOnboardingUI() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Grant Permissions"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, 10)
        })

        root.addView(TextView(this).apply {
            text = "AI Agent needs these permissions for camera, messages, settings controls, app management, and Downloads analysis."
            textSize = 15f
            setPadding(0, 0, 0, 24)
        })

        root.addView(Button(this).apply {
            text = "Grant Runtime Permissions"
            setOnClickListener { permissionManager.requestBasicPermissions() }
        })

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 24, 0, 24)
        }
        root.addView(listContainer)

        root.addView(TextView(this).apply {
            text = "Android requires special permissions to be enabled from Settings. Return here after toggling each one."
            textSize = 13f
            setTextColor(0xFF666666.toInt())
            setPadding(0, 0, 0, 20)
        })

        root.addView(Button(this).apply {
            text = "Continue to AI Agent"
            setOnClickListener { finish() }
        })

        setContentView(scroll)
    }

    private fun renderPermissionRows() {
        listContainer.removeAllViews()

        addRow(
            title = "Runtime permissions",
            reason = "Camera, contacts, calls, SMS, and media access.",
            granted = permissionManager.areBasicPermissionsGranted(),
            button = "Grant",
            action = { permissionManager.requestBasicPermissions() }
        )
        addRow(
            title = "Accessibility service",
            reason = "Needed to tap buttons, switch camera modes, clear cache screens, and control Settings UI.",
            granted = permissionManager.isAccessibilityServiceEnabled(),
            button = "Open Accessibility",
            action = { permissionManager.openAccessibilitySettings() }
        )
        addRow(
            title = "All files access",
            reason = "Needed to analyze the full Downloads folder, including large files and subfolders.",
            granted = permissionManager.isAllFilesAccessGranted(),
            button = "Open Files Access",
            action = { permissionManager.openAllFilesAccessSettings() }
        )
        addRow(
            title = "Modify system settings",
            reason = "Needed for brightness, screen timeout, and auto-rotate commands.",
            granted = permissionManager.isWriteSettingsGranted(),
            button = "Open Settings Access",
            action = { permissionManager.openWriteSettings() }
        )
        addRow(
            title = "Do Not Disturb access",
            reason = "Needed to turn DND on or off.",
            granted = permissionManager.isNotificationPolicyAccessGranted(),
            button = "Open DND Access",
            action = { permissionManager.openNotificationPolicySettings() }
        )
        addRow(
            title = "Usage access",
            reason = "Needed for app usage and data-usage reports.",
            granted = permissionManager.isUsageAccessGranted(),
            button = "Open Usage Access",
            action = { permissionManager.openUsageAccessSettings() }
        )
    }

    private fun addRow(
        title: String,
        reason: String,
        granted: Boolean,
        button: String,
        action: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 22)
        }

        row.addView(TextView(this).apply {
            text = "${if (granted) "Granted" else "Missing"} - $title"
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (granted) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
        })

        row.addView(TextView(this).apply {
            text = reason
            textSize = 13f
            setPadding(0, 4, 0, 8)
        })

        if (!granted) {
            row.addView(Button(this).apply {
                text = button
                setOnClickListener { action() }
            })
        }

        listContainer.addView(row)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionManager.REQUEST_CODE_BASIC) {
            renderPermissionRows()
        }
    }
}
