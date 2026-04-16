package com.example.aiagent.tools

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService

/**
 * AppManagerTool — force-stop, uninstall, app info, and data-usage reporting.
 *
 * All destructive operations (force-stop, uninstall) navigate to the system
 * Settings UI via an Intent and then use the Accessibility Service to tap
 * the confirmation buttons — because Android does not expose direct APIs
 * for these actions to third-party apps.
 */
class AppManagerTool(private val context: Context) {

    private val TAG = "AppManagerTool"

    // ─────────────────────────────────────────────────────────────────────────
    // Force stop an app
    // ─────────────────────────────────────────────────────────────────────────

    fun force_stop_app(appName: String): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running. Enable it in Settings → Accessibility."

        val pkg = resolvePackage(appName)
            ?: return "⚠️ Could not find app '$appName' on this device."

        return try {
            // Open app details → Force Stop button is on this screen
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Thread.sleep(1800)

            val clicked = svc.findAndClickByText("Force stop")
                || svc.findAndClickByText("Force Stop")
                || svc.findAndClickByText("FORCE STOP")

            if (clicked) {
                Thread.sleep(800)
                // Confirm the dialog
                svc.findAndClickByText("OK")
                    || svc.findAndClickByText("Ok")
                    || svc.findAndClickByText("Force stop")
                "🛑 Force stopped '$appName'. App is no longer running."
            } else {
                "⚠️ Opened app settings for '$appName' — tap 'Force stop' to stop it."
            }
        } catch (e: Exception) {
            Log.e(TAG, "force_stop_app: ${e.message}")
            "⚠️ Could not force stop '$appName': ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Uninstall an app
    // ─────────────────────────────────────────────────────────────────────────

    fun uninstall_app(appName: String): String {
        val pkg = resolvePackage(appName)
            ?: return "⚠️ Could not find app '$appName' on this device."

        // System apps cannot be uninstalled
        return try {
            val appInfo = context.packageManager.getApplicationInfo(pkg, 0)
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) {
                return "⚠️ '$appName' is a system app and cannot be uninstalled."
            }

            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.parse("package:$pkg")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "🗑️ Uninstall screen opened for '$appName' — tap 'OK' to confirm."
        } catch (e: Exception) {
            Log.e(TAG, "uninstall_app: ${e.message}")
            "⚠️ Could not start uninstall for '$appName': ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // App info (size, version, permissions summary)
    // ─────────────────────────────────────────────────────────────────────────

    fun get_app_info(appName: String): String {
        val pm = context.packageManager
        val pkg = resolvePackage(appName)
            ?: return "⚠️ Could not find app '$appName' on this device."

        return try {
            val appInfo = pm.getApplicationInfo(pkg, 0)
            val pkgInfo = pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_PERMISSIONS)

            val label   = pm.getApplicationLabel(appInfo).toString()
            val version = pkgInfo.versionName ?: "Unknown"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                pkgInfo.longVersionCode else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()

            val isSystem = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
            val isEnabled = appInfo.enabled

            // Get install / update time
            val installTime = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                .format(java.util.Date(pkgInfo.firstInstallTime))
            val updateTime  = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                .format(java.util.Date(pkgInfo.lastUpdateTime))

            // Permissions count
            val permCount = pkgInfo.requestedPermissions?.size ?: 0

            // App size via StorageStats (API 26+)
            val sizeStr = getAppSizeString(pkg)

            buildString {
                appendLine("📱 App Info: $label")
                appendLine("─────────────────────────────")
                appendLine("Package  : $pkg")
                appendLine("Version  : $version (build $versionCode)")
                appendLine("Size     : $sizeStr")
                appendLine("Status   : ${if (isEnabled) "✅ Enabled" else "❌ Disabled"}${if (isSystem) " • 🔒 System app" else ""}")
                appendLine("Installed: $installTime")
                appendLine("Updated  : $updateTime")
                append  ("Permissions: $permCount requested")
            }
        } catch (e: Exception) {
            Log.e(TAG, "get_app_info: ${e.message}")
            "⚠️ Could not get app info for '$appName': ${e.message}"
        }
    }

    private fun getAppSizeString(pkg: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "N/A"
        return try {
            val storageStatsManager = context.getSystemService(Context.STORAGE_STATS_SERVICE)
                as android.app.usage.StorageStatsManager
            val uid = context.packageManager.getApplicationInfo(pkg, 0).uid
            // Use the standard internal storage UUID (never null for internal storage)
            val stats = storageStatsManager.queryStatsForUid(
                android.os.storage.StorageManager.UUID_DEFAULT, uid
            )
            val totalBytes = stats.appBytes + stats.dataBytes + stats.cacheBytes
            formatBytes(totalBytes)
        } catch (_: Exception) { "N/A" }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Data usage report (requires PACKAGE_USAGE_STATS permission)
    // ─────────────────────────────────────────────────────────────────────────

    fun get_data_usage(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            return "⚠️ Data usage stats require Android 5.1+"
        }

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return "⚠️ Could not access usage stats service."

        // Check if permission is granted
        val now = System.currentTimeMillis()
        val weekAgo = now - 7 * 24 * 60 * 60 * 1000L
        val statsMap = usm.queryUsageStats(UsageStatsManager.INTERVAL_WEEKLY, weekAgo, now)

        if (statsMap.isNullOrEmpty()) {
            // Need to ask user to grant Usage Access
            context.startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "⚠️ Please grant 'Usage access' permission for this app, then try again."
        }

        // Get top 10 apps by foreground time
        val pm = context.packageManager
        val sorted = statsMap
            .filter { it.totalTimeInForeground > 0 }
            .sortedByDescending { it.totalTimeInForeground }
            .take(10)

        if (sorted.isEmpty()) return "📊 No usage data available for the past 7 days."

        return buildString {
            appendLine("📊 App Usage — Last 7 Days")
            appendLine("──────────────────────────")
            sorted.forEachIndexed { i, stat ->
                val label = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(stat.packageName, 0)).toString()
                } catch (_: Exception) { stat.packageName }
                val mins = stat.totalTimeInForeground / 60_000
                val h = mins / 60
                val m = mins % 60
                val timeStr = when {
                    h > 0   -> "${h}h ${m}m"
                    m > 0   -> "${m}m"
                    else    -> "< 1m"
                }
                appendLine("${i + 1}. $label  —  $timeStr")
            }
            append("(Foreground usage only)")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // List all installed user apps
    // ─────────────────────────────────────────────────────────────────────────

    fun list_installed_apps(): String {
        return try {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(0)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
                .map { pm.getApplicationLabel(it).toString() }
                .distinct()
                .sorted()

            if (apps.isEmpty()) return "📱 No user-installed apps found."

            buildString {
                appendLine("📱 Installed Apps (${apps.size} total)")
                appendLine("─────────────────────────────────")
                apps.forEachIndexed { i, name ->
                    if (i < 20) appendLine("${i + 1}. $name")
                }
                if (apps.size > 20) append("… and ${apps.size - 20} more")
            }
        } catch (e: Exception) {
            "⚠️ Could not list apps: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private fun resolvePackage(appName: String): String? {
        val pm = context.packageManager
        return try {
            pm.getInstalledApplications(0).firstOrNull { info ->
                val label = pm.getApplicationLabel(info).toString()
                label.equals(appName, ignoreCase = true) ||
                label.lowercase().contains(appName.lowercase()) ||
                info.packageName.contains(appName.lowercase())
            }?.packageName
        } catch (e: Exception) { null }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
        val value = bytes / Math.pow(1024.0, digitGroups.toDouble())
        return "%.1f %s".format(value, units[digitGroups.coerceAtMost(units.lastIndex)])
    }
}
