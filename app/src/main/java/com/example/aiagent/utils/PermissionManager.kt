package com.example.aiagent.utils

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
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

        // Core runtime permissions requested through the standard Android dialog.
        private val CORE_RUNTIME_PERMISSIONS = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CALL_LOG
        )
    }

    /**
     * Returns true if all [BASIC_PERMISSIONS] have been granted.
     */
    fun areBasicPermissionsGranted(): Boolean {
        return getRuntimePermissions().all { permission ->
            ContextCompat.checkSelfPermission(activity, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun areRecommendedPermissionsGranted(): Boolean {
        return areBasicPermissionsGranted() &&
            isAccessibilityServiceEnabled() &&
            isAllFilesAccessGranted() &&
            isWriteSettingsGranted() &&
            isNotificationPolicyAccessGranted() &&
            isUsageAccessGranted()
    }

    /**
     * Returns a list of permissions from [BASIC_PERMISSIONS] that have not yet been granted.
     */
    fun getMissingPermissions(): List<String> {
        return getRuntimePermissions().filter { permission ->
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

    fun getRuntimePermissions(): Array<String> {
        val permissions = CORE_RUNTIME_PERMISSIONS.toMutableList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.READ_MEDIA_IMAGES
            permissions += Manifest.permission.READ_MEDIA_VIDEO
            permissions += Manifest.permission.READ_MEDIA_AUDIO
        } else {
            permissions += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return permissions.toTypedArray()
    }

    fun isAllFilesAccessGranted(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            try {
                activity.startActivity(intent)
            } catch (_: Exception) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    fun isWriteSettingsGranted(): Boolean = Settings.System.canWrite(activity)

    fun openWriteSettings() {
        activity.startActivity(
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
        )
    }

    fun isNotificationPolicyAccessGranted(): Boolean {
        val nm = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.isNotificationPolicyAccessGranted
    }

    fun openNotificationPolicySettings() {
        activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    }

    fun isUsageAccessGranted(): Boolean {
        val appOps = activity.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                activity.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                activity.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccessSettings() {
        activity.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val am = activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { service ->
                service.resolveInfo.serviceInfo.packageName == activity.packageName
            }
    }

    fun openAccessibilitySettings() {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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
        ),
        PermissionInfo(
            permission = "Storage access",
            title = "Storage and Media",
            reason = "Needed to analyze Downloads and find large or duplicate files."
        )
    )
}

/** Metadata about a permission for display in the onboarding UI. */
data class PermissionInfo(
    val permission: String,
    val title: String,
    val reason: String
)
