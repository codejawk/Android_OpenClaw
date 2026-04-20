package com.example.aiagent.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import com.example.aiagent.R
import com.example.aiagent.tools.CollageTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.DateFormatSymbols

/**
 * CollageWidgetProvider — AppWidgetProvider for the home-screen photo collage widget.
 *
 * Widget lifecycle:
 *  • onEnabled()  — first instance added; nothing special needed
 *  • onUpdate()   — called when widget is first placed or after reboot; shows
 *                   the saved collage if one exists, otherwise shows placeholder
 *  • onReceive()  — handles the Refresh button broadcast (ACTION_REFRESH)
 *  • onDisabled() — last instance removed; nothing special needed
 *
 * Updating from a tool call:
 *   CollageTool calls updateAllWidgets() after saving the new collage file.
 *   updateAllWidgets() builds a RemoteViews pointing to the new file via
 *   CollageContentProvider and pushes it to the AppWidgetManager.
 */
class CollageWidgetProvider : AppWidgetProvider() {

    private val TAG = "CollageWidgetProvider"

    companion object {
        const val ACTION_REFRESH = "com.example.aiagent.COLLAGE_REFRESH"
        private const val EXTRA_YEAR  = "year"
        private const val EXTRA_MONTH = "month"
        private const val EXTRA_COUNT = "photo_count"

        /**
         * Builds and pushes a RemoteViews update to all widget instances.
         * Called by CollageTool after the new collage JPEG has been saved.
         */
        fun updateAllWidgets(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: IntArray,
            year: Int    = 0,
            month: Int   = 0,
            photoCount: Int = 0
        ) {
            val views = buildRemoteViews(context, year, month, photoCount)
            manager.updateAppWidget(widgetIds, views)
            Log.d("CollageWidgetProvider", "Updated ${widgetIds.size} widget(s)")
        }

        /**
         * Constructs the RemoteViews for the widget.
         *
         * Image: CollageContentProvider serves the saved JPEG file.
         * Label: shows filter info (e.g. "June 2024 · 9 photos") at the bottom.
         * Refresh button: sends ACTION_REFRESH broadcast → CollageTool reruns.
         *
         * Cache-busting: Android launchers cache images loaded via content:// URI.
         * If we always pass the same URI, the launcher shows the OLD image even
         * after the JPEG file has been overwritten.  We defeat this by appending
         * a ?v=<timestamp> query parameter — the launcher sees a "new" URL on
         * every update and re-fetches from CollageContentProvider, which ignores
         * the query param and simply returns the latest file on disk.
         */
        private fun buildRemoteViews(
            context: Context,
            year: Int,
            month: Int,
            photoCount: Int,
            label: String? = null
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_collage)

            // ── Cache-busted image URI ─────────────────────────────────────────
            val versionedUri = CollageContentProvider.COLLAGE_URI.buildUpon()
                .appendQueryParameter("v", System.currentTimeMillis().toString())
                .build()
            views.setImageViewUri(R.id.collage_image, versionedUri)

            // ── Bottom label ──────────────────────────────────────────────────
            views.setTextViewText(R.id.collage_label, label ?: buildLabel(year, month, photoCount))

            // ── Refresh button PendingIntent ───────────────────────────────────
            val refreshIntent = Intent(context, CollageWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(EXTRA_YEAR,  year)
                putExtra(EXTRA_MONTH, month)
                putExtra(EXTRA_COUNT, photoCount)
            }
            val refreshPi = PendingIntent.getBroadcast(
                context, 0, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.refresh_btn, refreshPi)

            return views
        }

        private fun buildLabel(year: Int, month: Int, photoCount: Int): String {
            val parts = mutableListOf<String>()
            if (month in 1..12) parts.add(DateFormatSymbols().months[month - 1])
            if (year > 0)       parts.add("$year")
            if (photoCount > 0) parts.add("$photoCount photos")
            return if (parts.isEmpty()) "📸 Random photos" else "📸 " + parts.joinToString(" · ")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // AppWidgetProvider lifecycle
    // ─────────────────────────────────────────────────────────────────────────

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        Log.d(TAG, "onUpdate: ${appWidgetIds.size} widget(s)")
        // On first add or after reboot: show saved collage (cache-busted URI)
        // if one exists, otherwise the ContentProvider throws FileNotFoundException
        // and the ImageView shows nothing — the hint label guides the user.
        val views = buildRemoteViews(context, year = 0, month = 0, photoCount = 0)
        manager.updateAppWidget(appWidgetIds, views)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        if (intent.action == ACTION_REFRESH) {
            Log.d(TAG, "Refresh button tapped")
            val year  = intent.getIntExtra(EXTRA_YEAR, 0)
            val month = intent.getIntExtra(EXTRA_MONTH, 0)

            val manager   = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, CollageWidgetProvider::class.java)
            val widgetIds = manager.getAppWidgetIds(component)

            // ── Step 1: show "⏳ Updating…" immediately ──────────────────────
            // Replace the label with a loading message so the user knows
            // something is happening. The image stays visible (old collage).
            if (widgetIds.isNotEmpty()) {
                val loadingViews = buildRemoteViews(
                    context, year, month, photoCount = 0,
                    label = "⏳ Updating collage…"
                )
                manager.updateAppWidget(widgetIds, loadingViews)
            }

            // ── Step 2: rebuild collage in background ────────────────────────
            CoroutineScope(Dispatchers.IO).launch {
                val tool = CollageTool(context)
                val result = tool.makeCollage(year = year, month = month)
                Log.d(TAG, "Refresh result: $result")
                // Step 3: push new image (cache-busted URI) + restored label
                // The widget image will now show the freshly-generated collage.
                val freshIds = manager.getAppWidgetIds(component)
                if (freshIds.isNotEmpty()) {
                    updateAllWidgets(context, manager, freshIds, year, month,
                        photoCount = 0 /* count re-evaluated inside makeCollage */)
                }
            }
        }
    }

    override fun onEnabled(context: Context) {
        Log.d(TAG, "First widget instance added")
    }

    override fun onDisabled(context: Context) {
        Log.d(TAG, "Last widget instance removed")
    }
}
