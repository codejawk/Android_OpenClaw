package com.example.aiagent.widget

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.aiagent.tools.CollageTool
import java.io.File
import java.io.FileNotFoundException

/**
 * CollageContentProvider — a minimal read-only ContentProvider that serves the
 * collage JPEG file stored in the app's private files directory to the launcher
 * process hosting the home-screen widget.
 *
 * Why this exists:
 *   Widget RemoteViews run inside the launcher process, which has no access to
 *   the app's private files directory (filesDir). The Android Binder 1-MB IPC
 *   limit also makes passing a raw Bitmap unreliable for large images.
 *   A ContentProvider is the idiomatic solution: we expose a single URI that
 *   the launcher reads as a file stream, with zero permission boilerplate.
 *
 * Authority: com.example.aiagent.collage_provider
 * URI:       content://com.example.aiagent.collage_provider/widget_collage
 */
class CollageContentProvider : ContentProvider() {

    private val TAG = "CollageContentProvider"

    override fun onCreate(): Boolean = true

    /**
     * Opens the saved collage JPEG file for reading.
     * Called automatically by RemoteViews.setImageViewUri() in the widget.
     *
     * We intentionally ignore any query parameters (e.g. ?v=<timestamp>) on
     * the URI — they exist purely to bust the launcher's image cache by making
     * each update look like a "new" URI.  The underlying file is always the same:
     * CollageTool.COLLAGE_FILE in the app's private files directory.
     */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        Log.d(TAG, "openFile: $uri  mode=$mode")
        val file = File(context!!.filesDir, CollageTool.COLLAGE_FILE)
        if (!file.exists()) {
            Log.w(TAG, "Collage file not found: ${file.absolutePath}")
            throw FileNotFoundException("No collage generated yet: ${file.absolutePath}")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // ── Unused ContentProvider boilerplate ───────────────────────────────────

    override fun getType(uri: Uri): String = "image/jpeg"
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.example.aiagent.collage_provider"

        /** The content:// URI the widget ImageView points to. */
        val COLLAGE_URI: Uri = Uri.parse("content://$AUTHORITY/widget_collage")
    }
}
