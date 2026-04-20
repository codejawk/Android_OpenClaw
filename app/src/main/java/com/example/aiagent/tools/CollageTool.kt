package com.example.aiagent.tools

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import com.example.aiagent.widget.CollageEngine
import com.example.aiagent.widget.CollageWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar

/**
 * CollageTool — fetches photos from MediaStore, builds a collage, and pushes
 * it to the home-screen widget via CollageWidgetProvider.
 *
 * Supported filters:
 *   • No filter    → random photos from all time
 *   • year only    → random from that calendar year
 *   • year + month → random from that specific month
 *
 * The collage is saved as a JPEG file in the app's private files directory and
 * served to the widget's ImageView through CollageContentProvider, which avoids
 * the Binder 1-MB IPC limit that applies to raw Bitmap transfers.
 */
class CollageTool(private val context: Context) {

    private val TAG = "CollageTool"

    companion object {
        /** Filename used for the on-disk collage served to the widget. */
        const val COLLAGE_FILE = "widget_collage.jpg"

        /** How many photos to pick for the collage (9 = 3×3 grid). */
        private const val DEFAULT_PHOTO_COUNT = 9
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Builds a collage and pushes it to the home-screen widget.
     *
     * @param year   Calendar year to filter by (0 = all years)
     * @param month  Calendar month 1–12 (0 = entire year)
     * @param count  Number of photos to include (default 9)
     * @return Human-readable result message
     */
    suspend fun makeCollage(year: Int = 0, month: Int = 0, count: Int = DEFAULT_PHOTO_COUNT): String =
        withContext(Dispatchers.IO) {
            Log.d(TAG, "makeCollage: year=$year month=$month count=$count")

            // 1. Query photos from MediaStore
            val photoUris = queryPhotos(year, month, count)
            if (photoUris.isEmpty()) {
                return@withContext buildFilterDescription(year, month).let { desc ->
                    "📭 No photos found${if (desc.isNotEmpty()) " for $desc" else ""}."
                }
            }

            // 2. Load bitmaps (thumbnails — fast and small enough for the widget)
            val bitmaps = loadThumbnails(photoUris)
            if (bitmaps.isEmpty()) {
                return@withContext "Could not load photos. Check storage permissions."
            }

            // 3. Build collage
            val collageBitmap = CollageEngine.build(bitmaps, outputSize = 720)
            bitmaps.forEach { it.recycle() }

            // 4. Save to file (served to widget via CollageContentProvider)
            val saved = saveCollageFile(collageBitmap)
            collageBitmap.recycle()
            if (!saved) return@withContext "Failed to save collage. Check storage."

            // 5. Push to widget
            val widgetCount = updateWidget(year, month, photoUris.size)

            val desc = buildFilterDescription(year, month)
            val label = if (desc.isNotEmpty()) "($desc)" else "(random)"
            return@withContext if (widgetCount > 0) {
                "🖼️ Collage ready $label — ${photoUris.size} photos on your widget!"
            } else {
                "🖼️ Collage saved $label — add the \"AI Agent\" widget to your home screen to see it.\n" +
                "Long-press home screen → Widgets → AI Agent Collage."
            }
        }

    // ─────────────────────────────────────────────────────────────────────────
    // MediaStore querying
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns up to [count] random photo URIs from MediaStore, optionally
     * filtered by [year] and/or [month].
     *
     * NOTE: We do NOT pass "RANDOM() LIMIT N" in the sort order.
     * On Android 10+ (API 29+) ContentResolver rejects SQL functions and LIMIT
     * in the sortOrder string (throws SQLiteException → "near 'RANDOM': syntax error"
     * / "invalid token LIMIT").  Instead we fetch a larger pool ordered by date,
     * shuffle in Kotlin, and take the first [count] items.
     */
    private fun queryPhotos(year: Int, month: Int, count: Int): List<Uri> {
        val projection = arrayOf(MediaStore.Images.Media._ID)

        val (selection, selectionArgs) = buildDateFilter(year, month)

        // Order by newest first; no LIMIT clause — Android 10+ rejects SQL in sortOrder
        val sortOrder = "${MediaStore.Images.Media.DATE_TAKEN} DESC"

        // Fetch a pool of candidates (at most 200) then pick randomly in Kotlin.
        // 200 is large enough to give good variety without loading too many rows.
        val poolSize = maxOf(count * 10, 200)

        val cursor = context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection, selectionArgs,
            sortOrder
        ) ?: run {
            Log.w(TAG, "MediaStore query returned null cursor")
            return emptyList()
        }

        val pool = mutableListOf<Uri>()
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            var rows = 0
            while (c.moveToNext() && rows < poolSize) {
                val id = c.getLong(idCol)
                pool.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id))
                rows++
            }
        }

        // Shuffle and take exactly [count] (or fewer if not enough photos)
        pool.shuffle()
        val uris = pool.take(count)
        Log.d(TAG, "queryPhotos: pool=${pool.size} → returning ${uris.size} random photos")
        return uris
    }

    /**
     * Builds the WHERE clause for a date-range filter.
     *
     * Returns Pair(selection, selectionArgs) — both null when no filter needed.
     */
    private fun buildDateFilter(year: Int, month: Int): Pair<String?, Array<String>?> {
        if (year <= 0) return Pair(null, null)

        val cal = Calendar.getInstance()

        val start: Long
        val end: Long

        if (month in 1..12) {
            // Specific month
            cal.set(year, month - 1, 1, 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
            start = cal.timeInMillis

            cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            cal.set(Calendar.HOUR_OF_DAY, 23)
            cal.set(Calendar.MINUTE, 59)
            cal.set(Calendar.SECOND, 59)
            end = cal.timeInMillis
        } else {
            // Entire year
            cal.set(year, 0, 1, 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
            start = cal.timeInMillis

            cal.set(year, 11, 31, 23, 59, 59)
            end = cal.timeInMillis
        }

        val col = MediaStore.Images.Media.DATE_TAKEN
        return Pair(
            "$col >= ? AND $col <= ?",
            arrayOf(start.toString(), end.toString())
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Bitmap loading
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Loads square thumbnails for each URI. Uses the system thumbnail API on
     * Android 10+ for speed; falls back to manual sub-sampling decode on older.
     */
    private fun loadThumbnails(uris: List<Uri>): List<Bitmap> {
        val bitmaps = mutableListOf<Bitmap>()
        val thumbSize = Size(400, 400)

        for (uri in uris) {
            try {
                val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, thumbSize, null)
                } else {
                    val id = ContentUris.parseId(uri)
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Thumbnails.getThumbnail(
                        context.contentResolver,
                        id,
                        MediaStore.Images.Thumbnails.MINI_KIND,
                        null
                    )
                }
                if (bmp != null) bitmaps.add(bmp)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load thumbnail for $uri: ${e.message}")
                // Try full decode with aggressive sub-sampling as fallback
                try {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)?.let { bitmaps.add(it) }
                    }
                } catch (e2: Exception) {
                    Log.w(TAG, "Fallback decode also failed: ${e2.message}")
                }
            }
        }
        Log.d(TAG, "loadThumbnails: loaded ${bitmaps.size}/${uris.size}")
        return bitmaps
    }

    // ─────────────────────────────────────────────────────────────────────────
    // File + widget update
    // ─────────────────────────────────────────────────────────────────────────

    /** Saves the collage bitmap as JPEG to private files dir. Returns success. */
    private fun saveCollageFile(bitmap: Bitmap): Boolean {
        return try {
            val file = File(context.filesDir, COLLAGE_FILE)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            Log.d(TAG, "Collage saved: ${file.absolutePath} (${file.length() / 1024} KB)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "saveCollageFile error: ${e.message}")
            false
        }
    }

    /**
     * Notifies all active CollageWidget instances to reload the collage image.
     * Returns the number of widget instances updated.
     */
    private fun updateWidget(year: Int, month: Int, photoCount: Int): Int {
        val manager = AppWidgetManager.getInstance(context)
        val component = ComponentName(context, CollageWidgetProvider::class.java)
        val widgetIds = manager.getAppWidgetIds(component)

        if (widgetIds.isEmpty()) return 0

        // Delegate update to the provider — it will read the saved file and
        // push a RemoteViews update for each widget instance.
        CollageWidgetProvider.updateAllWidgets(context, manager, widgetIds, year, month, photoCount)
        return widgetIds.size
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Label helpers
    // ─────────────────────────────────────────────────────────────────────────

    private fun buildFilterDescription(year: Int, month: Int): String {
        if (year <= 0) return ""
        val monthName = if (month in 1..12) {
            java.text.DateFormatSymbols().months[month - 1]
        } else null
        return if (monthName != null) "$monthName $year" else "$year"
    }
}
