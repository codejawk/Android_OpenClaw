package com.example.aiagent.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

class LauncherTool(private val context: Context) {
    private val TAG = "LauncherTool"

    companion object {
        val PACKAGE_MAP = mapOf(
            "youtube"     to "com.google.android.youtube",
            "whatsapp"    to "com.whatsapp",
            "instagram"   to "com.instagram.android",
            "facebook"    to "com.facebook.katana",
            "twitter"     to "com.twitter.android",
            "telegram"    to "org.telegram.messenger",
            "snapchat"    to "com.snapchat.android",
            "chrome"      to "com.android.chrome",
            "gmail"       to "com.google.android.gm",
            "maps"        to "com.google.android.apps.maps",
            "gpay"        to "com.google.android.apps.nbu.paisa.user",
            "calculator"  to "com.google.android.calculator",
            "calendar"    to "com.google.android.calendar",
            "clock"       to "com.google.android.deskclock",
            "spotify"     to "com.spotify.music",
            "netflix"     to "com.netflix.mediaclient",
            "amazon"      to "in.amazon.mShop.android.shopping",
            "flipkart"    to "com.flipkart.android",
            "meesho"      to "com.meesho.supply",
            "myntra"      to "com.myntra.android",
            "ajio"        to "com.ril.ajio",
            "zepto"       to "com.zeptonow.zeptoconsumerapp",
            "blinkit"     to "com.grofers.customerapp",
            "swiggy"      to "in.swiggy.android",
            "zomato"      to "com.application.zomato",
            "bigbasket"   to "com.bigbasket",
            "jiomart"     to "com.jio.jiomart",
            "dunzo"       to "com.dunzo.user",
            "instamart"   to "in.swiggy.android",
            "phonepe"     to "com.phonepe.app",
            "paytm"       to "net.one97.paytm",
            "settings"    to "com.android.settings",
            "camera"      to "com.android.camera2"
        )
    }

    fun open_app(appName: String): String {
        var name = appName.lowercase().trim()
            .replace(Regex("""^(open|launch|start|run|the)\s+"""), "")
            .replace(Regex("""\s+app$"""), "")
            .trim()

        if (name.isEmpty()) return "Which app should I open?"

        val knownPkg = PACKAGE_MAP.entries
            .firstOrNull { name.contains(it.key) }?.value

        if (knownPkg != null) {
            val intent = context.packageManager.getLaunchIntentForPackage(knownPkg)
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening ${name.replaceFirstChar { it.uppercase() }}…"
            }
        }

        return try {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(0)

            apps.firstOrNull { pm.getApplicationLabel(it).toString().lowercase() == name }
                ?.let { app ->
                    pm.getLaunchIntentForPackage(app.packageName)?.let { intent ->
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return "Opening ${pm.getApplicationLabel(app)}…"
                    }
                }

            apps.firstOrNull { pm.getApplicationLabel(it).toString().lowercase().contains(name) }
                ?.let { app ->
                    pm.getLaunchIntentForPackage(app.packageName)?.let { intent ->
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        return "Opening ${pm.getApplicationLabel(app)}…"
                    }
                }

            "App '$name' not found on this device."
        } catch (e: Exception) {
            Log.e(TAG, "Error finding app: ${e.message}")
            "Error launching '$name': ${e.message}"
        }
    }

    /**
     * Opens Google Maps and starts turn-by-turn navigation to [destination].
     *
     * Uses the standard geo: URI with the ?q= query form so Maps handles
     * geocoding (address, landmark, or coordinates all work).
     * Falls back to a Google Maps web search URL if the Maps app isn't installed.
     *
     * Examples:
     *   navigate_maps("Connaught Place, Delhi")
     *   navigate_maps("nearest hospital")
     *   navigate_maps("28.6139,77.2090")
     */
    fun navigate_maps(destination: String): String {
        val dest = destination.trim()
        if (dest.isEmpty()) return "Where should I navigate to?"

        return try {
            // geo:0,0?q=<query> opens Maps with a search and lets the user start nav
            val uri = Uri.parse("geo:0,0?q=${Uri.encode(dest)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "🗺️ Opening Maps for \"$dest\"…"
        } catch (e: Exception) {
            // Maps not installed — open in browser
            Log.w(TAG, "Maps app not found, opening in browser: ${e.message}")
            try {
                val webUri = Uri.parse("https://www.google.com/maps/search/${Uri.encode(dest)}")
                val webIntent = Intent(Intent.ACTION_VIEW, webUri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(webIntent)
                "🗺️ Opening Maps in browser for \"$dest\"…"
            } catch (e2: Exception) {
                "Error opening Maps: ${e2.message}"
            }
        }
    }

    fun search_youtube(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return open_app("youtube")
        return try {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra("query", q)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Searching YouTube for '$q'…"
        } catch (e: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(webIntent)
                "Searching YouTube via browser for '$q'…"
            } catch (e2: Exception) { "Error: ${e2.message}" }
        }
    }
}
