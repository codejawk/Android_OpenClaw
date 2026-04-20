package com.example.aiagent

import android.util.Log

/**
 * FastParser — zero-LLM path for common, unambiguous commands.
 *
 * Design rules:
 *  1. Only match when the input is 100% unambiguous. Any doubt → return null (→ LLM).
 *  2. Never match multi-step commands (LLM handles those).
 *  3. Keep patterns simple; prefer false-negative (fall to LLM) over false-positive.
 *
 * Coverage target: ~65-70% of real-world commands matched instantly.
 *
 * Recognized commands:
 *  • take photo / selfie / picture [from front/back] [portrait/panorama/night] [after N sec]
 *  • record video [N sec] [from front/back]
 *  • open <app>          (simple, no further action)
 *  • flashlight / torch on / off
 *  • set alarm for HH:MM
 */
object FastParser {

    private const val TAG = "FastParser"

    // ──────────────────────────────────────────────────────────────────────────
    // Patterns
    // ──────────────────────────────────────────────────────────────────────────

    // Photo capture — "take a photo", "take selfie", "click pic", "snap", etc.
    private val TAKE_PHOTO = Regex(
        """^(?:(?:take|click|capture|snap)\s+(?:a\s+)?(?:(?:portrait|panorama|night|pro|front|back|selfie)\s+)?(?:photo|picture|pic|selfie|snap|image|shot)|(?:take\s+)?selfie\b)$"""
    )

    // Video recording — "record video", "shoot a video", etc.
    private val RECORD_VIDEO = Regex(
        """^(?:record|shoot|capture)\s+(?:a\s+)?(?:\d+\s*(?:sec(?:ond)?s?)?\s+)?video$"""
    )

    // Flashlight / torch — "turn on flashlight", "flashlight off", etc.
    private val FLASHLIGHT = Regex(
        """^(?:(?:(?:turn|switch|put)\s+)?(?:the\s+)?(?:flashlight|torch|flash)\s+(?:on|off)|(?:turn|switch)\s+(?:on|off)\s+(?:the\s+)?(?:flashlight|torch|flash))$"""
    )

    // Simple open — "open chrome", "open the camera app"
    private val OPEN_ONLY = Regex(
        """^open\s+(?:the\s+)?(.+?)(?:\s+app)?$"""
    )

    // Alarm — "set alarm for 7:30", "set an alarm at 7:30 am"
    private val ALARM = Regex(
        """^set\s+(?:an?\s+)?alarm\s+(?:for\s+|at\s+)?(\d{1,2}:\d{2}(?:\s*[ap]m)?)$"""
    )

    // Device Info — "show my phone info", "device status", "model number"
    private val DEVICE_INFO = Regex(
        """^(?:show\s+|get\s+)?(?:my\s+)?(?:phone|device)\s+(?:info|status|model|details)$"""
    )

    // Battery — "what's my battery level", "battery percentage"
    private val BATTERY = Regex(
        """^(?:(?:what's|show|get)\s+(?:my\s+)?battery\s+(?:level|percentage|pct|status)|battery\s+(?:level|percentage|pct|status))$"""
    )

    // Downloads analysis — report only, never delete
    private val ANALYZE_DOWNLOADS = Regex(
        """^(?:(?:check|analy[sz]e|scan|inspect|review|show|get)\s+(?:and\s+analy[sz]e\s+)?(?:my\s+)?downloads?(?:\s+folder)?|(?:downloads?)(?:\s+folder)?\s+(?:analysis|report|scan|status))$"""
    )

    // Battery saver / power saving — "turn off battery saver", "enable power saving"
    private val BATTERY_SAVER = Regex(
        """^(?:(?:turn|switch|set)\s+(on|off|enable|disable)\s+(?:battery\s+saver|power\s+saving(?:\s+mode)?|power\s+save(?:\s+mode)?|low\s+power\s+mode)|(?:turn|switch|set)\s+(?:battery\s+saver|power\s+saving(?:\s+mode)?|power\s+save(?:\s+mode)?|low\s+power\s+mode)\s+(on|off|enable|disable))$"""
    )

    // Settings Toggle — "turn on wifi", "disable bluetooth"
    private val SETTINGS_TOGGLE = Regex(
        """^(?:(?:turn|switch|set)\s+(on|off|enable|disable)\s+(wifi|bluetooth)|(?:turn|switch|set)\s+(wifi|bluetooth)\s+(on|off|enable|disable))$"""
    )

    // App search — "search milk on zepto", "find eggs on blinkit", "order bread from zepto"
    private val APP_SEARCH = Regex(
        """^(?:search|find|order|get|buy)\s+(.+?)\s+(?:on|in|from)\s+(zepto|blinkit|amazon|swiggy|instamart|flipkart|zomato)$"""
    )

    // Contacts — "add contact Johnny 83629382", "save contact mom 12345"
    private val ADD_CONTACT = Regex(
        """^(?:add|create|save)\s+(?:a\s+)?contact\s+(?:named\s+)?(.+?)\s+(\d+)$"""
    )

    // Delete Contact — "delete contact Johnny"
    private val DELETE_CONTACT = Regex(
        """^(?:delete|remove)\s+(?:the\s+)?contact\s+(?:named\s+)?(.+)$"""
    )

    // WhatsApp Call — "whatsapp call Johnny", "wa video call mom"
    private val WHATSAPP_CALL = Regex(
        """^(?:whatsapp|wa)\s+(?:video\s+)?call\s+(?:to\s+)?(.+)$"""
    )

    // WhatsApp Call (alternate phrasing) — "video call mom on whatsapp", "call Farhan via whatsapp"
    private val WHATSAPP_CALL_ALT = Regex(
        """^(?:(video)\s+)?call\s+(?:to\s+)?(.+?)\s+(?:on|via|using|through)\s+whatsapp$"""
    )

    // Optional "after N seconds/sec/s" delay suffix
    private val AFTER_DELAY = Regex("""after\s+(\d+)\s*(?:sec(?:ond)?s?|s\b)""")

    // Duration in seconds anywhere in the string
    private val DURATION_SEC = Regex("""(\d+)\s*(?:sec(?:ond)?s?)\b""")

    // Action verbs that make "open X …" ambiguous → must go to LLM
    private val ACTION_VERBS = setOf(
        "search", "find", "look", "play", "watch", "listen", "send", "message",
        "call", "navigate", "post", "upload", "download", "check", "buy",
        "order", "book", "show", "read", "type", "go to", "stream",
        "take", "click", "record", "photo", "picture", "video", "selfie", "pic", "snap"
    )

    // ──────────────────────────────────────────────────────────────────────────
    // Public API
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Attempts to parse [input] without the LLM.
     *
     * @return List<ParsedIntent> if recognised, or **null** to fall through to LLM.
     */
    fun tryParse(input: String): List<ParsedIntent>? {
        val raw = input.trim()
        val t   = raw.lowercase()

        // Camera commands often arrive as "open camera and take a photo from front camera".
        // Treat the camera-open part as redundant and execute the actual capture directly.
        if (looksLikePhotoCommand(t) && !looksLikeShareOrSendCommand(t)) {
            return parsePhotoCommand(t)
        }
        if (looksLikeVideoCommand(t) && !looksLikeShareOrSendCommand(t)) {
            return parseVideoCommand(t)
        }

        // Multi-step or complex commands containing "and" or "then" always go to LLM
        if (t.contains(" and ") || t.contains(" then ")) return null

        // ── Take photo ────────────────────────────────────────────────────────
        if (TAKE_PHOTO.containsMatchIn(t)) {
            return parsePhotoCommand(t)
        }

        // ── Record video ──────────────────────────────────────────────────────
        if (RECORD_VIDEO.containsMatchIn(t)) {
            return parseVideoCommand(t)
        }

        // ── Flashlight ────────────────────────────────────────────────────────
        if (FLASHLIGHT.containsMatchIn(t)) {
            val state = if (t.contains("off") || t.contains("disable")) "off" else "on"
            log("flashlight state=$state")
            return listOf(ParsedIntent("flashlight", mapOf("STATE" to state)))
        }

        // ── Alarm ─────────────────────────────────────────────────────────────
        ALARM.find(t)?.let { m ->
            val time = m.groupValues[1].trim()
            log("set_alarm time=$time")
            return listOf(ParsedIntent("set_alarm", mapOf("TIME" to time)))
        }

        // ── Device Info ───────────────────────────────────────────────────────
        if (DEVICE_INFO.containsMatchIn(t)) {
            log("get_device_info")
            return listOf(ParsedIntent("get_device_info", emptyMap()))
        }

        // ── Battery ───────────────────────────────────────────────────────────
        if (BATTERY.containsMatchIn(t)) {
            log("get_battery_level")
            return listOf(ParsedIntent("get_battery_level", emptyMap()))
        }

        // ── Downloads Analysis ───────────────────────────────────────────────
        if (ANALYZE_DOWNLOADS.containsMatchIn(t)) {
            log("analyze_downloads")
            return listOf(ParsedIntent("analyze_downloads", emptyMap()))
        }

        // ── Battery Saver / Power Saving ─────────────────────────────────────
        BATTERY_SAVER.find(t)?.let { m ->
            val state = (m.groupValues.getOrNull(1).orEmpty()
                .ifEmpty { m.groupValues.getOrNull(2).orEmpty() })
                .lowercase()
            val normState = if (state in listOf("on", "enable")) "on" else "off"
            log("toggle_battery_saver state=$normState")
            return listOf(ParsedIntent("toggle_battery_saver", mapOf("STATE" to normState)))
        }

        // ── Settings Toggle ───────────────────────────────────────────────────
        SETTINGS_TOGGLE.find(t)?.let { m ->
            val g1 = m.groupValues[1].lowercase()
            val g2 = m.groupValues[2].lowercase()
            
            val (state, item) = if (g1 in listOf("wifi", "bluetooth")) {
                Pair(g2, g1)
            } else {
                Pair(g1, g2)
            }
            
            val normState = if (state in listOf("on", "enable")) "on" else "off"
            val intent = if (item == "wifi") "toggle_wifi" else "toggle_bluetooth"
            
            log("$intent state=$normState")
            return listOf(ParsedIntent(intent, mapOf("STATE" to normState)))
        }

        // ── App Search ────────────────────────────────────────────────────────
        APP_SEARCH.find(t)?.let { m ->
            val query = m.groupValues[1].trim()
            val app = m.groupValues[2].trim()
            log("app_search app=$app query=$query")
            return listOf(ParsedIntent("app_search", mapOf("APP" to app, "QUERY" to query)))
        }

        // ── Add Contact ───────────────────────────────────────────────────────
        ADD_CONTACT.find(t)?.let { m ->
            val name = m.groupValues[1].trim()
            val phone = m.groupValues[2].trim()
            log("add_contact name=$name phone=$phone")
            return listOf(ParsedIntent("add_contact", mapOf("NAME" to name, "PHONE" to phone)))
        }

        // ── Delete Contact ────────────────────────────────────────────────────
        DELETE_CONTACT.find(t)?.let { m ->
            val target = m.groupValues[1].trim()
            log("delete_contact target=$target")
            return listOf(ParsedIntent("delete_contact", mapOf("TARGET" to target)))
        }

        // ── WhatsApp Call ─────────────────────────────────────────────────────
        WHATSAPP_CALL.find(t)?.let { m ->
            val recipient = m.groupValues[1].trim()
            val isVideo = t.contains("video")
            val intent = if (isVideo) "whatsapp_video_call" else "whatsapp_call"
            log("$intent recipient=$recipient")
            return listOf(ParsedIntent(intent, mapOf("TO" to recipient)))
        }

        // ── WhatsApp Call (alternate phrasing) ────────────────────────────────
        // Handles: "video call mom on whatsapp", "call Farhan via whatsapp"
        WHATSAPP_CALL_ALT.find(t)?.let { m ->
            val isVideo = m.groupValues[1].isNotBlank()  // "video" capture group
            val recipient = m.groupValues[2].trim()
            val intent = if (isVideo) "whatsapp_video_call" else "whatsapp_call"
            log("$intent (alt) recipient=$recipient")
            return listOf(ParsedIntent(intent, mapOf("TO" to recipient)))
        }

        // ── Open <app> — only if no action verb follows ───────────────────────
        OPEN_ONLY.find(t)?.let { m ->
            val app = m.groupValues[1].trim()
            if (!ACTION_VERBS.any { t.contains(it) }) {
                log("open_app app=$app")
                return listOf(ParsedIntent("open_app", mapOf("APP" to app)))
            }
        }

        // No match → fall through to LLM
        return null
    }

    private fun parsePhotoCommand(t: String): List<ParsedIntent> {
        val facing = when {
            t.contains("front") || t.contains("selfie") -> "front"
            t.contains("back") || t.contains("rear")    -> "back"
            // "take a picture of me" → likely selfie; "take a picture" alone → back
            t.contains(" me") || t.contains(" my ")     -> "front"
            else                                        -> "back"
        }
        val mode = when {
            t.contains("portrait") -> "portrait"
            t.contains("panorama") -> "panorama"
            t.contains("night")    -> "night"
            t.contains("pro")      -> "pro"
            else                   -> "photo"
        }
        val delay = AFTER_DELAY.find(t)?.groupValues?.getOrNull(1) ?: "0"
        log("take_photo facing=$facing mode=$mode delay=$delay")
        return listOf(ParsedIntent("take_photo",
            mapOf("CAMERA" to facing, "MODE" to mode, "DELAY" to delay)))
    }

    private fun parseVideoCommand(t: String): List<ParsedIntent> {
        val facing = if (t.contains("front") || t.contains("selfie")) "front" else "back"
        val duration = DURATION_SEC.find(t)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 10
        log("record_video facing=$facing duration=$duration")
        return listOf(ParsedIntent("record_video",
            mapOf("CAMERA" to facing, "DURATION" to "$duration")))
    }

    private fun looksLikePhotoCommand(t: String): Boolean {
        val hasCameraAction = listOf("take", "click", "capture", "snap", "open camera").any { t.contains(it) }
        val hasPhotoWord = listOf("photo", "picture", "pic", "selfie", "image", "shot").any { t.contains(it) }
        return hasCameraAction && hasPhotoWord
    }

    private fun looksLikeVideoCommand(t: String): Boolean {
        val hasCameraAction = listOf("record", "shoot", "capture", "open camera").any { t.contains(it) }
        return hasCameraAction && t.contains("video")
    }

    private fun looksLikeShareOrSendCommand(t: String): Boolean {
        return listOf("send", "share", "whatsapp", "sms", "email", "message").any { t.contains(it) }
    }

    private fun log(msg: String) = Log.d(TAG, "FastParser hit: $msg")
}
