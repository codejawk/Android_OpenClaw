package com.example.aiagent.utils

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * PermissionManager — runtime permission helper.
 *
 * Android distinguishes two types of permissions used by this app:
 *
 * 1. RUNTIME permissions — requested via the standard requestPermissions() dialog:
 *    CAMERA, READ_CONTACTS, WRITE_CONTACTS, SEND_SMS, CALL_PHONE
 *
 * 2. SPECIAL permissions — cannot be requested via dialog; must send the user to
 *    a specific Settings screen:
 *    - WRITE_SETTINGS  → Settings.ACTION_MANAGE_WRITE_SETTINGS (brightness control)
 *    - ACCESS_NOTIFICATION_POLICY → Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS (DND)
 *
 * Special permissions are checked in [AndroidToolSet] at call time (not here),
 * because they redirect to Settings pages rather than showing a dialog.
 */
class PermissionManager(private val activity: Activity) {

    companion object {
        const val REQUEST_CODE_BASIC = 1001

        // The set of standard runtime permissions the app needs
        val BASIC_PERMISSIONS = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CALL_PHONE
        )
    }

    /**
     * Returns true if all [BASIC_PERMISSIONS] have been granted.
     */
    fun areBasicPermissionsGranted(): Boolean {
        return BASIC_PERMISSIONS.all { permission ->
            ContextCompat.checkSelfPermission(activity, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Returns a list of permissions from [BASIC_PERMISSIONS] that have not yet been granted.
     */
    fun getMissingPermissions(): List<String> {
        return BASIC_PERMISSIONS.filter { permission ->
            ContextCompat.checkSelfPermission(activity, permission) !=
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Requests all missing permissions from [BASIC_PERMISSIONS] in a single dialog.
     * The result is delivered to [Activity.onRequestPermissionsResult].
     */
    fun requestBasicPermissions() {
        val missing = getMissingPermissions()
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(
                activity,
                missing.toTypedArray(),
                REQUEST_CODE_BASIC
            )
        }
    }

    /**
     * Checks if a specific permission is granted.
     */
    fun isGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(activity, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    /**
     * Returns a user-facing description of each permission and why the app needs it.
     * Used by [PermissionOnboardingActivity] to display the rationale screen.
     */
    fun getPermissionDescriptions(): List<PermissionInfo> = listOf(
        PermissionInfo(
            permission = Manifest.permission.CAMERA,
            title = "Camera",
            reason = "Required to take photos and record videos via voice commands."
        ),
        PermissionInfo(
            permission = Manifest.permission.READ_CONTACTS,
            title = "Read Contacts",
            reason = "Needed to look up contacts when placing calls or sending messages."
        ),
        PermissionInfo(
            permission = Manifest.permission.WRITE_CONTACTS,
            title = "Write Contacts",
            reason = "Required to add new contacts via the 'add contact' command."
        ),
        PermissionInfo(
            permission = Manifest.permission.SEND_SMS,
            title = "Send SMS",
            reason = "Required to open the SMS app with a pre-filled message."
        ),
        PermissionInfo(
            permission = Manifest.permission.CALL_PHONE,
            title = "Make Calls",
            reason = "Needed to open the dialer when you say 'call someone'."
        )
    )
}

/** Metadata about a permission for display in the onboarding UI. */
data class PermissionInfo(
    val permission: String,
    val title: String,
    val reason: String
)
