package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import com.example.aiagent.AIAgentAccessibilityService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * StorageTool — storage management, smart downloads cleanup, and cache clearing.
 *
 * clear_all_cache / clear_app_cache use the Accessibility Service to navigate
 * through Settings because Android does not expose a direct API for this.
 */
class StorageTool(private val context: Context) {

    private val TAG = "StorageTool"

    private data class DownloadEntry(
        val name: String,
        val size: Long,
        val lastModified: Long,
        val path: String
    ) {
        val nameWithoutExtension: String
            get() = name.substringBeforeLast('.', name)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Storage stats
    // ─────────────────────────────────────────────────────────────────────────

    fun get_storage_stats(): String {
        return try {
            val internal = StatFs(Environment.getDataDirectory().absolutePath)
            val external = StatFs(Environment.getExternalStorageDirectory().absolutePath)

            val intTotal = internal.totalBytes
            val intFree  = internal.availableBytes
            val intUsed  = intTotal - intFree

            val extTotal = external.totalBytes
            val extFree  = external.availableBytes
            val extUsed  = extTotal - extFree

            buildString {
                appendLine("📦 Storage Report")
                appendLine("─────────────────")
                appendLine("Internal storage:")
                appendLine("  Used : ${formatBytes(intUsed)} / ${formatBytes(intTotal)}")
                appendLine("  Free : ${formatBytes(intFree)} (${(intFree * 100 / intTotal)}%)")
                appendLine()
                appendLine("SD / External:")
                appendLine("  Used : ${formatBytes(extUsed)} / ${formatBytes(extTotal)}")
                append  ("  Free : ${formatBytes(extFree)} (${(extFree * 100 / extTotal)}%)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "get_storage_stats: ${e.message}")
            "⚠️ Could not read storage stats: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Clear ALL app cache (via Settings > Storage > Clear cached data)
    // ─────────────────────────────────────────────────────────────────────────

    fun clear_all_cache(): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running. Enable it in Settings → Accessibility."

        return try {
            // Open internal storage settings
            context.startActivity(
                Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            Thread.sleep(1800)

            // Tap "Cached data" or "Other apps" depending on the ROM
            val tapped = svc.findAndClickByText("Cached data")
                || svc.findAndClickByText("Cached Data")
                || svc.findAndClickByText("Junk files")
                || svc.findAndClickByText("Temporary files")

            if (tapped) {
                Thread.sleep(800)
                // Confirm dialog
                svc.findAndClickByText("OK")
                    || svc.findAndClickByText("Clear")
                    || svc.findAndClickByText("Delete")
                "🧹 Clearing all app cache… Done! Tap OK in any confirmation dialog."
            } else {
                // Fallback: navigate to Settings > Storage directly
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                "🧹 Opened storage settings — tap 'Cached data' then 'OK' to clear."
            }
        } catch (e: Exception) {
            "⚠️ Cache clear error: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Clear specific app's cache
    // ─────────────────────────────────────────────────────────────────────────

    fun clear_app_cache(appName: String): String {
        val svc = AIAgentAccessibilityService.instance
            ?: return "⚠️ Accessibility service not running."

        return try {
            // Resolve package name from app name
            val pkg = resolvePackage(appName)
                ?: return "⚠️ Could not find app '$appName' on this device."

            // Open app's detail settings directly via intent
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$pkg")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Thread.sleep(1500)

            // Tap Storage (some ROMs have Storage & cache)
            val openedStorage = svc.findAndClickByText("Storage")
                || svc.findAndClickByText("Storage & cache")
                || svc.findAndClickByText("Storage and cache")
                || svc.findAndClickByText("Storage usage")
                || svc.findAndClickByText("Usage")

            if (!openedStorage) {
                return "🧹 Opened '$appName' app settings — tap 'Storage' then 'Clear cache'."
            }

            Thread.sleep(1200)

            // Tap Clear Cache
            val cleared = svc.findAndClickByText("Clear cache")
                || svc.findAndClickByText("CLEAR CACHE")
                || svc.findAndClickByText("Clear Cache")
                || svc.findAndClickByDescription("Clear cache")
                || svc.findAndClickByDescription("Clear Cache")

            if (cleared) "🧹 Cache cleared for '$appName'."
            else "🧹 Opened '$appName' storage settings — tap 'Clear cache' to finish."
        } catch (e: Exception) {
            "⚠️ Could not clear cache for '$appName': ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Find large files
    // ─────────────────────────────────────────────────────────────────────────

    fun find_large_files(topN: Int = 5): String {
        return try {
            data class FileEntry(val name: String, val size: Long, val path: String)
            val files = mutableListOf<FileEntry>()

            // Query MediaStore for all files sorted by size descending
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATA
            )
            val cursor = context.contentResolver.query(
                uri, projection, null, null,
                "${MediaStore.Files.FileColumns.SIZE} DESC"
            )

            cursor?.use {
                val nameCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val pathCol = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                var count = 0
                while (it.moveToNext() && count < topN) {
                    val size = it.getLong(sizeCol)
                    if (size > 10 * 1024 * 1024) { // only files > 10 MB
                        files.add(FileEntry(
                            it.getString(nameCol) ?: "Unknown",
                            size,
                            it.getString(pathCol) ?: ""
                        ))
                        count++
                    }
                }
            }

            if (files.isEmpty()) return "✅ No files larger than 10 MB found."

            buildString {
                appendLine("📂 Top ${files.size} large files:")
                appendLine("─────────────────────────────")
                files.forEachIndexed { i, f ->
                    appendLine("${i + 1}. ${f.name}")
                    append  ("   ${formatBytes(f.size)}")
                    if (i < files.lastIndex) appendLine()
                }
            }
        } catch (e: Exception) {
            "⚠️ Could not scan files: ${e.message}"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Downloads analysis
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Scans the Downloads folder and reports:
     *  • Duplicate files (same name, possibly multiple copies)
     *  • Files not opened / modified in 90+ days
     *
     * Does NOT delete anything automatically — returns a formatted report
     * so the user decides what to remove.
     */
    fun smart_clean_downloads(): String {
        return try {
            val allFiles = scanDownloads()
            if (allFiles.isEmpty()) {
                return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    !Environment.isExternalStorageManager()) {
                    "📥 I could not read Downloads. Grant 'All files access' for this app, then try again."
                } else {
                    "📥 Downloads folder is empty or not readable."
                }
            }

            val now      = System.currentTimeMillis()
            val days90   = TimeUnit.DAYS.toMillis(90)
            val days30   = TimeUnit.DAYS.toMillis(30)

            // ── Duplicates: group by base name (strip (1), (2) suffixes) ──────
            val nameGroups = allFiles.groupBy { f ->
                f.nameWithoutExtension
                    .replace(Regex("""\s*\(\d+\)$"""), "")  // strip " (1)", " (2)"
                    .trim()
                    .lowercase()
            }
            val duplicateGroups = nameGroups.filter { (_, files) -> files.size > 1 }
            val duplicateSizeBytes = duplicateGroups.values.sumOf { files ->
                // Count all but the newest as "wasted" space
                files.sortedByDescending { it.lastModified }.drop(1).sumOf { it.size }
            }

            // ── Old files: last modified > 90 days ───────────────────────────
            val oldFiles = allFiles.filter { now - it.lastModified > days90 }
            val oldSizeBytes = oldFiles.sumOf { it.size }

            // ── Moderately old: 30-90 days ────────────────────────────────────
            val mediumOldFiles = allFiles.filter {
                val age = now - it.lastModified
                age in days30..days90
            }
            val mediumSizeBytes = mediumOldFiles.sumOf { it.size }

            val sdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

            buildString {
                appendLine("📥 Downloads Analysis Report")
                appendLine("─────────────────────────")
                appendLine("Total files  : ${allFiles.size}")
                appendLine("Total size   : ${formatBytes(allFiles.sumOf { it.size })}")
                appendLine()

                // Duplicate files section
                if (duplicateGroups.isNotEmpty()) {
                    appendLine("🔁 DUPLICATES  (${duplicateGroups.size} groups, ${formatBytes(duplicateSizeBytes)} reclaimable)")
                    duplicateGroups.entries.take(5).forEach { (name, files) ->
                        appendLine("  • \"$name\"  ×${files.size}  " +
                            "(${formatBytes(files.sumOf { it.size })})")
                    }
                    if (duplicateGroups.size > 5)
                        appendLine("  …and ${duplicateGroups.size - 5} more groups")
                    appendLine()
                } else {
                    appendLine("✅ No duplicates found.")
                    appendLine()
                }

                // Old files section
                if (oldFiles.isNotEmpty()) {
                    appendLine("⏳ NOT OPENED IN 3+ MONTHS  (${oldFiles.size} files, ${formatBytes(oldSizeBytes)})")
                    oldFiles.take(5).forEach { f ->
                        appendLine("  • ${f.name}  (${formatBytes(f.size)})  " +
                            "— last modified ${sdf.format(Date(f.lastModified))}")
                    }
                    if (oldFiles.size > 5)
                        appendLine("  …and ${oldFiles.size - 5} more")
                    appendLine()
                } else {
                    appendLine("✅ No files older than 3 months.")
                    appendLine()
                }

                // Medium old files
                if (mediumOldFiles.isNotEmpty()) {
                    appendLine("📅 UNUSED 1–3 MONTHS  (${mediumOldFiles.size} files, ${formatBytes(mediumSizeBytes)})")
                    appendLine()
                }

                // Total savings estimate
                val totalReclaimable = duplicateSizeBytes + oldSizeBytes
                if (totalReclaimable > 0) {
                    appendLine("💡 You could free up ${formatBytes(totalReclaimable)} by removing")
                    appendLine("   duplicates and files unused for 3+ months.")
                    append  ("   No files were deleted.")
                } else {
                    append("✅ No cleanup candidates found. No files were deleted.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "smart_clean_downloads: ${e.message}")
            "⚠️ Could not scan downloads: ${e.message}"
        }
    }

    private fun scanDownloads(): List<DownloadEntry> {
        val byKey = linkedMapOf<String, DownloadEntry>()

        mediaStoreDownloadEntries().forEach { entry ->
            val key = entry.path.ifBlank { entry.name }.lowercase()
            byKey[key] = entry
        }

        val downloadsDir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        )
        fileSystemDownloadEntries(downloadsDir).forEach { entry ->
            val key = entry.path.ifBlank { entry.name }.lowercase()
            byKey.putIfAbsent(key, entry)
        }

        Log.d(TAG, "scanDownloads: found ${byKey.size} file(s)")
        return byKey.values.toList()
    }

    private fun mediaStoreDownloadEntries(): List<DownloadEntry> {
        val entries = mutableListOf<DownloadEntry>()
        return try {
            val uri = MediaStore.Files.getContentUri("external")
            val projection = mutableListOf(
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.RELATIVE_PATH
            )
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                projection += MediaStore.Files.FileColumns.DATA
            }

            val selection = "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/%")

            context.contentResolver.query(uri, projection.toTypedArray(), selection, args, null)
                ?.use { cursor ->
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                    val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    val relPathCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
                    val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                    } else {
                        -1
                    }

                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameCol) ?: continue
                        val size = cursor.getLong(sizeCol).coerceAtLeast(0L)
                        if (size == 0L) continue
                        val modified = cursor.getLong(modifiedCol) * 1000L
                        val relPath = cursor.getString(relPathCol) ?: "${Environment.DIRECTORY_DOWNLOADS}/"
                        val path = if (dataCol >= 0) {
                            cursor.getString(dataCol) ?: "$relPath$name"
                        } else {
                            "$relPath$name"
                        }
                        entries += DownloadEntry(name, size, modified, path)
                    }
                }

            Log.d(TAG, "mediaStoreDownloadEntries: ${entries.size}")
            entries
        } catch (e: Exception) {
            Log.w(TAG, "mediaStoreDownloadEntries failed: ${e.message}")
            entries
        }
    }

    private fun fileSystemDownloadEntries(root: File): List<DownloadEntry> {
        if (!root.exists()) return emptyList()
        val entries = mutableListOf<DownloadEntry>()
        val stack = ArrayDeque<File>()
        stack.add(root)

        while (stack.isNotEmpty()) {
            val file = stack.removeLast()
            val children = try {
                file.listFiles()
            } catch (_: Exception) {
                null
            } ?: continue

            children.forEach { child ->
                when {
                    child.isDirectory -> stack.add(child)
                    child.isFile -> entries += DownloadEntry(
                        name = child.name,
                        size = child.length(),
                        lastModified = child.lastModified(),
                        path = child.absolutePath
                    )
                }
            }
        }

        Log.d(TAG, "fileSystemDownloadEntries: ${entries.size}")
        return entries
    }

    /**
     * Actually deletes files not modified in 90+ days from Downloads.
     * Called after user confirms via "delete old downloads" or similar.
     */
    fun delete_old_downloads(): String {
        return try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS
            )
            val now    = System.currentTimeMillis()
            val days90 = TimeUnit.DAYS.toMillis(90)

            val oldFiles = downloadsDir.listFiles()
                ?.filter { it.isFile && now - it.lastModified() > days90 }
                ?: emptyList()

            if (oldFiles.isEmpty()) return "✅ No files older than 3 months in Downloads."

            var deleted = 0
            var freedBytes = 0L
            oldFiles.forEach { f ->
                val size = f.length()
                if (f.delete()) { deleted++; freedBytes += size }
            }
            "🗑️ Deleted $deleted old file(s), freed ${formatBytes(freedBytes)}."
        } catch (e: Exception) {
            "⚠️ Delete error: ${e.message}"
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

    internal fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
        val value = bytes / Math.pow(1024.0, digitGroups.toDouble())
        return "%.1f %s".format(value, units[digitGroups.coerceAtMost(units.lastIndex)])
    }
}
