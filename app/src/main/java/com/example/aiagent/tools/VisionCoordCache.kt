package com.example.aiagent.tools

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * VisionCoordCache — persists successful Gemma 4 vision coordinates to disk.
 *
 * WHY:
 *  Gemma 4 vision inference takes ~2–4 seconds and burns battery. Once we've
 *  found a button's position (e.g. the WhatsApp voice-call icon), there's no
 *  reason to ask the model again for the same button — WhatsApp's layout doesn't
 *  change between calls. We cache the (x, y) fraction and tap directly next time.
 *
 * DESIGN:
 *  • Cache key: "<packageName>:<element_slug>"  e.g. "com.whatsapp:voice_call_button"
 *  • Cache file: <filesDir>/vision_coord_cache.json  (private to the app)
 *  • TTL: 7 days.  After that, the entry is evicted and a fresh vision query runs.
 *  • Thread-safe: all public methods are @Synchronized.
 *
 * USAGE:
 *  val key = VisionCoordCache.buildKey("com.whatsapp", "voice call button")
 *  val cached = VisionCoordCache.get(context, key)
 *  if (cached != null) { tap(cached.first, cached.second) }
 *  else { /* run vision LLM */ VisionCoordCache.put(context, key, x, y) }
 */
object VisionCoordCache {

    private const val TAG = "VisionCoordCache"
    private const val CACHE_FILENAME = "vision_coord_cache.json"
    private const val TTL_MS = 7L * 24 * 60 * 60 * 1000   // 7 days

    private data class Entry(val x: Float, val y: Float, val ts: Long)

    private val mem = mutableMapOf<String, Entry>()   // in-memory mirror
    private var loaded = false

    // ─────────────────────────────────────────────────────────────────────────
    // Key builder
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Normalises [description] to a stable slug so minor phrasing differences
     * ("Voice call button" vs "voice call btn") still hit the same cache entry.
     */
    fun buildKey(packageName: String, description: String): String {
        val slug = description.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return "$packageName:$slug"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns cached (xFrac, yFrac) for [key], or null if not cached / expired.
     */
    @Synchronized
    fun get(context: Context, key: String): Pair<Float, Float>? {
        ensureLoaded(context)
        val entry = mem[key] ?: return null
        val age = System.currentTimeMillis() - entry.ts
        if (age > TTL_MS) {
            mem.remove(key)
            Log.d(TAG, "EXPIRE  '$key' (age=${age / 1000}s)")
            save(context)
            return null
        }
        Log.d(TAG, "HIT     '$key' → (${entry.x}, ${entry.y})  age=${age / 1000}s")
        return Pair(entry.x, entry.y)
    }

    /**
     * Stores a successful (xFrac, yFrac) result for [key] and persists to disk.
     */
    @Synchronized
    fun put(context: Context, key: String, x: Float, y: Float) {
        ensureLoaded(context)
        mem[key] = Entry(x, y, System.currentTimeMillis())
        save(context)
        Log.d(TAG, "WRITE   '$key' → ($x, $y)")
    }

    /**
     * Removes a single entry — call this if a cached coordinate is found to be
     * wrong (e.g. the element moved after a WhatsApp update).
     */
    @Synchronized
    fun invalidate(context: Context, key: String) {
        ensureLoaded(context)
        if (mem.remove(key) != null) {
            save(context)
            Log.d(TAG, "INVALIDATE '$key'")
        }
    }

    /**
     * Wipes the entire cache — useful for testing or after major app updates.
     */
    @Synchronized
    fun clear(context: Context) {
        mem.clear()
        cacheFile(context).delete()
        loaded = false
        Log.d(TAG, "CLEARED all entries")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internals
    // ─────────────────────────────────────────────────────────────────────────

    private fun cacheFile(context: Context) =
        File(context.filesDir, CACHE_FILENAME)

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val file = cacheFile(context)
        if (!file.exists()) return
        try {
            val json = JSONObject(file.readText())
            val now  = System.currentTimeMillis()
            for (key in json.keys()) {
                val obj = json.getJSONObject(key)
                val ts  = obj.getLong("ts")
                if (now - ts < TTL_MS) {
                    mem[key] = Entry(
                        x  = obj.getDouble("x").toFloat(),
                        y  = obj.getDouble("y").toFloat(),
                        ts = ts
                    )
                }
            }
            Log.d(TAG, "Loaded ${mem.size} entries from disk")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load cache: ${e.message}")
        }
    }

    private fun save(context: Context) {
        try {
            val json = JSONObject()
            mem.forEach { (key, e) ->
                json.put(key, JSONObject().apply {
                    put("x",  e.x.toDouble())
                    put("y",  e.y.toDouble())
                    put("ts", e.ts)
                })
            }
            cacheFile(context).writeText(json.toString(2))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save cache: ${e.message}")
        }
    }
}
