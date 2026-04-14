package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/**
 * IntentExecutor — low-level Intent launching utilities.
 *
 * Provides helper methods used by [AndroidToolSet] for common Intent patterns:
 * - Safe activity launching with FLAG_ACTIVITY_NEW_TASK
 * - Package availability checks
 * - URI construction helpers
 *
 * All methods are stateless. Pass [context] from the calling Activity or Service.
 */
object IntentExecutor {

    private const val TAG = "IntentExecutor"

    /**
     * Launches an [Intent] safely, always adding FLAG_ACTIVITY_NEW_TASK.
     * Returns true on success, false with a logged error on failure.
     */
    fun launch(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch intent ${intent.action}: ${e.message}")
            false
        }
    }

    /**
     * Checks if a package is installed on the device.
     *
     * @param packageName e.g. "com.whatsapp"
     * @return true if installed and queryable
     */
    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * Returns a launch intent for [packageName], or null if not installed.
     */
    fun getLaunchIntent(context: Context, packageName: String): Intent? {
        return context.packageManager.getLaunchIntentForPackage(packageName)
    }

    /**
     * Builds a tel: URI from a raw phone number string.
     * Strips non-digit characters except + (for international numbers).
     *
     * @param raw e.g. "(987) 654-3210" → "tel:9876543210"
     */
    fun buildTelUri(raw: String): Uri {
        val cleaned = raw.filter { it.isDigit() || it == '+' }
        return Uri.parse("tel:$cleaned")
    }

    /**
     * Builds a smsto: URI for pre-filling an SMS recipient.
     *
     * @param raw raw phone number string
     */
    fun buildSmsUri(raw: String): Uri {
        val cleaned = raw.filter { it.isDigit() || it == '+' }
        return Uri.parse("smsto:$cleaned")
    }

    /**
     * Opens the Play Store listing for [packageName].
     * Useful when a tool's target app is not installed.
     */
    fun openPlayStoreListing(context: Context, packageName: String): Boolean {
        val storeIntent = Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse("market://details?id=$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(storeIntent)
            true
        } catch (e: Exception) {
            // Fallback to browser Play Store URL
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try {
                context.startActivity(webIntent)
                true
            } catch (e2: Exception) {
                Log.e(TAG, "Could not open Play Store for $packageName: ${e2.message}")
                false
            }
        }
    }
}
