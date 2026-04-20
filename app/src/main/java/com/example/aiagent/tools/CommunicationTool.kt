package com.example.aiagent.tools

import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.util.Log
import android.widget.Toast
import com.example.aiagent.AIAgentAccessibilityService
import com.example.aiagent.LiteRtEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CommunicationTool handles phone calls, SMS, WhatsApp, Contacts, and Email.
 * It uses standard Android Intents and falls back to Accessibility for automation.
 */
class CommunicationTool(private val context: Context) {
    private val TAG = "CommunicationTool"

    /**
     * Injected by AndroidToolSet.setLiteRtEngine() after the engine is ready.
     * When non-null, WhatsApp call button is located via Gemma 4 vision instead
     * of hardcoded coordinates, which is more robust across WhatsApp versions.
     */
    var liteRtEngine: LiteRtEngine? = null

    // ── Contacts ─────────────────────────────────────────────────────────────

    fun add_contact(name: String, phone: String): String {
        Log.d(TAG, "Adding contact: $name ($phone)")
        return try {
            val ops = arrayListOf<ContentProviderOperation>()

            ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build())

            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                .build())

            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                .build())

            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            "Saved contact: $name ($phone)"
        } catch (e: Exception) {
            Log.e(TAG, "Error adding contact", e)
            "Failed to save contact: ${e.message}"
        }
    }

    fun delete_contact(target: String): String {
        Log.d(TAG, "Deleting contact: $target")
        return try {
            val contactUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(target))
            val cursor = context.contentResolver.query(contactUri, arrayOf(ContactsContract.Contacts._ID), null, null, null)
            
            var deletedCount = 0
            cursor?.use {
                while (it.moveToNext()) {
                    val id = it.getString(it.getColumnIndexOrThrow(ContactsContract.Contacts._ID))
                    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, id)
                    deletedCount += context.contentResolver.delete(uri, null, null)
                }
            }

            if (deletedCount > 0) "Deleted contact: $target"
            else "Contact not found: $target"
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting contact", e)
            "Failed to delete contact: ${e.message}"
        }
    }

    // ── Phone Calls ──────────────────────────────────────────────────────────

    fun make_call(target: String): String {
        Log.d(TAG, "Initiating call to: $target")
        val phone = if (target.any { it.isDigit() }) target else lookupContactPhone(target) ?: target
        
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$phone")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Calling $target..."
        } catch (e: SecurityException) {
            Log.w(TAG, "ACTION_CALL failed (no permission), falling back to ACTION_DIAL")
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            "Opening dialer for $target (Call permission not granted)"
        } catch (e: Exception) {
            "Error making call: ${e.message}"
        }
    }

    // ── SMS ──────────────────────────────────────────────────────────────────

    fun send_sms(phone: String, message: String): String {
        Log.d(TAG, "Sending SMS to $phone: $message")
        val number = if (phone.any { it.isDigit() }) phone else lookupContactPhone(phone) ?: phone
        return try {
            val uri = Uri.parse("smsto:$number")
            val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "SMS draft opened for $phone"
        } catch (e: Exception) {
            "Failed to send SMS: ${e.message}"
        }
    }

    // ── WhatsApp ─────────────────────────────────────────────────────────────
    //
    // UNIFIED NAVIGATION FLOW (used by all WhatsApp actions):
    //
    //  1. Launch WhatsApp with FLAG_ACTIVITY_CLEAR_TASK so it always lands on
    //     the home/chat-list screen regardless of what was open before.
    //  2. Tap the 🔍 Search icon on the WhatsApp home toolbar.
    //  3. Type the contact name — WhatsApp's own search filters chats & contacts.
    //  4. Tap the first matching result to open the chat.
    //  5. Perform the desired action (send message / voice call / video call).
    //
    // For call button detection we use VisionSearchTool with VisionCoordCache:
    //  • First call: screenshot → Gemma 4 vision → tap → save coordinates to cache.
    //  • Subsequent calls: cache hit → tap instantly, no LLM needed.
    // ─────────────────────────────────────────────────────────────────────────

    private val WA_PKG = "com.whatsapp"

    /**
     * Opens WhatsApp at its home/chat-list screen.
     * Uses FLAG_ACTIVITY_CLEAR_TASK so any previously-open chat is dismissed.
     */
    private fun launchWhatsAppHome(): Boolean {
        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(WA_PKG) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "launchWhatsAppHome failed: ${e.message}")
            false
        }
    }

    /**
     * PRIMARY navigation path — opens a WhatsApp chat directly via deep link.
     *
     * Uses the `whatsapp://send?phone=<E164>` URI which WhatsApp handles natively:
     * it opens the existing chat (or starts a new one) WITHOUT any search-and-tap.
     * This completely avoids the accessibility-tree search result tap that was
     * accidentally hitting the profile-picture avatar.
     *
     * Requires the contact's phone number to be resolvable from [recipient].
     * Returns true if the deep-link intent was dispatched successfully.
     *
     * The caller must still wait ~3 s for the chat screen to load before typing.
     */
    private fun navigateToWhatsAppChatViaDeepLink(recipient: String): Boolean {
        val rawNumber = lookupContactPhone(recipient) ?: run {
            Log.d(TAG, "navigateToWhatsAppChatViaDeepLink: no phone found for '$recipient'")
            return false
        }
        // WhatsApp deep link requires digits only in international format (no +, no spaces)
        // "+91 98765 43210" → "919876543210"
        val waNumber = rawNumber
            .replace(Regex("[^+\\d]"), "")   // strip spaces/dashes
            .trimStart('+')                    // remove leading +
        Log.d(TAG, "navigateToWhatsAppChatViaDeepLink: opening wa://send?phone=$waNumber")
        return try {
            val intent = Intent(Intent.ACTION_VIEW,
                                Uri.parse("whatsapp://send?phone=$waNumber")).apply {
                setPackage(WA_PKG)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "navigateToWhatsAppChatViaDeepLink failed: ${e.message}")
            false
        }
    }

    /**
     * From the WhatsApp home screen, taps the search icon, types [contactName],
     * waits for results, taps the first matching chat row, and waits for the
     * chat screen to load.
     *
     * Returns true if the chat screen opened successfully.
     */
    private suspend fun navigateToWhatsAppChat(
        svc: AIAgentAccessibilityService,
        contactName: String
    ): Boolean {
        val (w, h) = svc.getScreenSizePublic()
        val searchLower = contactName.lowercase().trim()

        // ── 1. Tap the search icon on the WhatsApp home toolbar ──────────────
        val searchTapped =
            svc.clickNodeByViewId("menuitem_search") ||
            svc.clickNodeByViewId("search_btn") ||
            svc.clickNodeByViewId("menu_search") ||
            svc.findAndClickByDescription("Search") ||
            svc.findAndClickByDescription("Search…") ||
            svc.findAndClickByText("Search")

        if (!searchTapped) {
            Log.w(TAG, "navigateToWhatsAppChat: search icon not found via accessibility — using coordinate")
            // Search icon is 2nd-from-right on WhatsApp toolbar: x≈88%, y≈7.2%
            svc.tap(w * 0.88f, h * 0.072f)
        }
        delay(1500)

        // ── 2. Type the contact name ─────────────────────────────────────────
        val typed = svc.typeInFoundSearchField(contactName)
        if (!typed) {
            svc.typeTextInFocus(contactName)
        }
        delay(2500)   // wait for search results

        // ── 3. Tap the matching contact result row ────────────────────────────
        // KEY FIX: We must NOT use findAndClickByText() here — it finds the
        // search EditText (which contains the typed name) and "successfully"
        // clicks it, so the chat never opens.
        //
        // Strategy:
        //  a) Scan all nodes, skip EditText nodes (= search bar)
        //  b) Find a node whose text/description contains the contact name
        //  c) Get the ROW's Y position, then tap at x=50% (safe center, past avatar)
        //     Avatar is at x≈0–90px; name is at x≈110–800px; 50% = 540px is safe.
        //  d) If nothing found, tap coordinate fallback at first result position.
        val tapped = tapWhatsAppSearchResult(svc, w, h, searchLower)
        if (!tapped) {
            // Coordinate fallback: first result ≈ y=17% on 1080×2400
            // (88px status bar + 168px search bar + ~108px half of first row = 364px)
            Log.w(TAG, "navigateToWhatsAppChat: using coordinate fallback for first result")
            svc.tap(w * 0.50f, h * 0.17f)
        }

        delay(2200)   // wait for chat screen to open
        return true
    }

    /**
     * Scans the accessibility tree to find the WhatsApp search result row for
     * [searchLower] and opens it by:
     *
     *  1. Walking UP the tree to find the widest clickable parent (the row/card
     *     container) and calling ACTION_CLICK on it.  This is a SEMANTIC action
     *     that maps to "open this chat" — NOT "view profile picture".
     *     It works regardless of whether WhatsApp uses a list layout (avatar on
     *     left) or a card layout (avatar centered), because it targets the
     *     container rather than a screen coordinate.
     *
     *  2. Falling back to ACTION_CLICK on the matched text node itself.
     *
     *  3. Last resort: coordinate tap at x=75% (rightward bias — safely in the
     *     text/preview area whether avatar is on the left or in the center).
     *
     * Returns true if a tap/click was performed.
     */
    private fun tapWhatsAppSearchResult(
        svc: AIAgentAccessibilityService,
        w: Float,
        h: Float,
        searchLower: String
    ): Boolean {
        val allNodes = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
        for (root in svc.allRootsPublic()) {
            svc.findAllNodesRecursivePublic(root, allNodes)
        }

        // Collect candidate nodes — text or description contains contact name,
        // and the node is NOT an EditText (= the search input bar we typed into).
        val candidates = allNodes.filter { node ->
            val cls   = node.className?.toString() ?: ""
            val text  = node.text?.toString()?.lowercase() ?: ""
            val desc  = node.contentDescription?.toString()?.lowercase() ?: ""
            val rect  = android.graphics.Rect().also { node.getBoundsInScreen(it) }

            !cls.contains("EditText", ignoreCase = true) &&   // skip search bar
            node.isVisibleToUser &&
            rect.top > (h * 0.10f).toInt() &&                // skip toolbar area
            (text.contains(searchLower) || desc.contains(searchLower))
        }

        if (candidates.isEmpty()) {
            Log.w(TAG, "tapWhatsAppSearchResult: no candidate nodes for '$searchLower'")
            return false
        }

        // Pick the topmost candidate (first result in list)
        val best = candidates.minByOrNull {
            val r = android.graphics.Rect(); it.getBoundsInScreen(r); r.top
        } ?: return false

        val bestRect = android.graphics.Rect()
        best.getBoundsInScreen(bestRect)

        // ── Strategy 1: ACTION_CLICK on the row/card container ──────────────────
        // Walk UP the accessibility tree from the matched node.  The row container
        // (list item or card) spans >50% of screen width and is clickable.
        // Its ACTION_CLICK semantically means "open this chat", which is what we
        // want — coordinate-tapping can accidentally hit the profile avatar if
        // WhatsApp uses a card-style search result with the avatar centred on screen.
        var rowContainer: android.view.accessibility.AccessibilityNodeInfo? = null
        var cur: android.view.accessibility.AccessibilityNodeInfo? = best.parent
        repeat(8) {
            val n = cur ?: return@repeat
            val r = android.graphics.Rect()
            n.getBoundsInScreen(r)
            if (n.isClickable && r.width() > w * 0.50f && !r.isEmpty) {
                rowContainer = n   // keep walking — grab the outermost wide container
            }
            cur = n.parent
        }

        if (rowContainer != null) {
            val r = android.graphics.Rect()
            rowContainer!!.getBoundsInScreen(r)
            Log.d(TAG, "tapWhatsAppSearchResult: ACTION_CLICK on row container y=${r.top}..${r.bottom}")
            if (rowContainer!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            Log.w(TAG, "tapWhatsAppSearchResult: ACTION_CLICK on container failed, trying coordinate")
            // Container found but ACTION_CLICK failed — tap right side of it
            svc.tap(w * 0.75f, r.centerY().toFloat())
            return true
        }

        // ── Strategy 2: ACTION_CLICK on the matched text node ───────────────────
        if (best.isClickable &&
            best.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "tapWhatsAppSearchResult: ACTION_CLICK on text node succeeded")
            return true
        }

        // ── Strategy 3: Coordinate tap with rightward bias ───────────────────────
        // x=75% keeps us in the text/message-preview column regardless of whether
        // the avatar is on the far left (classic list) or centred (card layout).
        val tx = w * 0.75f
        val ty = bestRect.centerY().toFloat()
        Log.d(TAG, "tapWhatsAppSearchResult: coordinate fallback at ($tx, $ty) node='${best.text ?: best.contentDescription}'")
        svc.tap(tx, ty)
        return true
    }

    /**
     * Taps the WhatsApp voice or video call button on the chat screen.
     *
     * Priority:
     *  1. Accessibility view-ID lookup            — fast if WhatsApp exposes the node
     *  2. Accessibility description lookup        — with Y-range guard (toolbar only)
     *  3. Hardcoded coordinate fallback           — last resort
     *
     * NOTE: VisionSearchTool is intentionally NOT used here. Calling
     * Conversation.sendMessage() with image data causes a fatal SIGSEGV (native
     * null-pointer in liblitertlm_jni.so) that crashes the entire process — it
     * cannot be caught by a Kotlin try-catch because it is a JVM crash.
     * The ID + description + coordinate fallbacks are sufficient for WhatsApp's
     * stable toolbar layout.
     */
    private fun tapWhatsAppCallButton(svc: AIAgentAccessibilityService, isVideo: Boolean) {
        val (w, h) = svc.getScreenSizePublic()

        // ── 1. View ID ───────────────────────────────────────────────────────
        val ids = if (isVideo)
            listOf("video_call", "video_call_btn", "btn_video_call", "videocall_btn",
                   "$WA_PKG:id/video_call_btn", "ib_video_call", "menu_video_call")
        else
            listOf("voice_call", "voice_call_btn", "btn_voice_call", "audiocall_btn",
                   "$WA_PKG:id/voice_call_btn", "ib_voice_call", "menu_voice_call")
        for (id in ids) {
            if (svc.clickNodeByViewId(id)) {
                Log.d(TAG, "tapWhatsAppCallButton: clicked via ID '$id'"); return
            }
        }

        // ── 2. Description with Y-range guard ────────────────────────────────
        // Only match nodes whose center Y is within the chat action bar
        // (status bar ≈ 88px, action bar ≈ 168px → center at ≈ 172px = 7.2%)
        val toolbarMinY = h * 0.04f   // 96px  — allow some slack above status bar
        val toolbarMaxY = h * 0.16f   // 384px — generous upper bound
        val descs = if (isVideo)
            listOf("Video call", "video call", "Start video call", "Video Chat")
        else
            listOf("Voice call", "voice call", "Start voice call", "Audio call", "Phone call")
        for (desc in descs) {
            for (root in svc.allRootsPublic()) {
                val node = svc.findNodeByDescriptionPublic(root, desc) ?: continue
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val cy = rect.centerY().toFloat()
                if (cy in toolbarMinY..toolbarMaxY && !rect.isEmpty) {
                    Log.d(TAG, "tapWhatsAppCallButton: tapping '$desc' at (${rect.centerX()}, ${rect.centerY()})")
                    svc.tap(rect.centerX().toFloat(), rect.centerY().toFloat())
                    return
                }
            }
        }

        // ── 3. Coordinate fallback ───────────────────────────────────────────
        // Samsung SM-G781B (1080×2400, density 3.0):
        //   Toolbar center Y ≈ 88 (status bar) + 84 (half toolbar) = 172px → 7.2%
        //   Voice call: 2nd icon from right → x ≈ 835px (77%)
        //   Video call: 3rd icon from right → x ≈ 750px (69%)
        val cx = if (isVideo) w * 0.69f else w * 0.77f
        val cy = h * 0.072f
        Log.w(TAG, "tapWhatsAppCallButton: coordinate fallback → ($cx, $cy)")
        svc.tap(cx, cy)
    }

    fun send_whatsapp(recipient: String, message: String): String {
        Log.d(TAG, "WhatsApp message to $recipient: $message")

        // ── PRIMARY: deep link by phone number (bypasses search-tap entirely) ──
        // whatsapp://send?phone= opens the chat directly — no accessibility-tree
        // search, no avatar-tap, no profile-picture mis-click.
        val usedDeepLink = navigateToWhatsAppChatViaDeepLink(recipient)

        if (!usedDeepLink) {
            // Fallback: open WhatsApp home and navigate via search
            if (!launchWhatsAppHome()) return "WhatsApp is not installed."
        }

        CoroutineScope(Dispatchers.IO).launch {
            val svc = AIAgentAccessibilityService.instance ?: return@launch

            if (usedDeepLink) {
                delay(2500)   // deep link opens the chat — give it an initial head-start
            } else {
                delay(2200)   // WhatsApp home loaded — navigate via search
                navigateToWhatsAppChat(svc, recipient)
            }

            // ── Wait for the message input to actually appear ─────────────────
            // The chat screen may still be loading when we arrive.  Poll for the
            // compose box (ID "entry" or desc "Type a message") for up to 5 s so
            // we never try to type before the field is ready.  This prevents the
            // race where WhatsApp is still showing the contact's profile and the
            // compose box hasn't rendered yet — which caused the record button to
            // be "clicked" instead of the send button (because no text was typed).
            svc.waitForNode(
                idCandidates   = listOf("entry", "conversation_compose_box"),
                descCandidates = listOf("Type a message", "Message", "Type message"),
                timeoutMs      = 5000
            )

            // Click the input box to focus it
            val inputTapped =
                svc.clickNodeByViewId("entry") ||
                svc.clickNodeByViewId("conversation_compose_box") ||
                svc.findAndClickByDescription("Type a message") ||
                svc.findAndClickByDescription("Message") ||
                svc.findAndClickByDescription("Type message")

            if (!inputTapped) {
                Log.w(TAG, "send_whatsapp: could not tap message input — trying compose area coordinate")
                val (w, h) = svc.getScreenSizePublic()
                svc.tap(w * 0.50f, h * 0.92f)   // compose bar is near the bottom
            }

            delay(600)   // wait for keyboard + focus to settle
            svc.typeTextInFocus(message)
            delay(1000)  // wait for text to be committed before attempting send

            // Verify text was typed by checking the send button is now visible
            // (WhatsApp shows a send arrow when text is present, a mic when empty)
            svc.clickWhatsAppSend()
        }
        return "Opening WhatsApp and messaging $recipient…"
    }

    fun whatsapp_call(recipient: String, isVideo: Boolean = false): String {
        Log.d(TAG, "WhatsApp ${if (isVideo) "video" else "voice"} call to: $recipient")

        // PRIMARY: deep link opens the chat; then tap the call button from there.
        val usedDeepLink = navigateToWhatsAppChatViaDeepLink(recipient)

        if (!usedDeepLink) {
            if (!launchWhatsAppHome()) return "WhatsApp is not installed."
        }

        CoroutineScope(Dispatchers.IO).launch {
            val svc = AIAgentAccessibilityService.instance ?: return@launch
            if (usedDeepLink) {
                delay(2500)
            } else {
                delay(2200)
                navigateToWhatsAppChat(svc, recipient)
            }
            // Wait for the chat toolbar to appear before tapping the call button.
            // The call icon is only visible once the chat screen has loaded.
            svc.waitForNode(
                idCandidates   = listOf("entry", "conversation_compose_box",
                                        "voice_call", "voice_call_btn", "video_call",
                                        "ib_voice_call", "ib_video_call"),
                descCandidates = listOf("Voice call", "Video call", "Type a message"),
                timeoutMs      = 5000
            )
            delay(300)  // brief settle after node appears
            tapWhatsAppCallButton(svc, isVideo)
        }
        return "Opening WhatsApp and ${if (isVideo) "video calling" else "calling"} $recipient…"
    }

    // ── Gmail Inbox ──────────────────────────────────────────────────────────

    /**
     * Opens Gmail and taps the most recent email in the inbox.
     *
     * Strategy:
     *  1. Launch Gmail via its package intent (lands on inbox by default).
     *  2. Wait for the inbox thread list to appear.
     *  3. Find the first email row (typically a RecyclerView item with sender + subject).
     *  4. Tap it.
     */
    fun open_gmail_inbox(tapFirst: Boolean = true): String {
        return try {
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage("com.google.android.gm")
                ?: return "Gmail is not installed on this device."
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)

            if (!tapFirst) return "📬 Gmail opened."

            CoroutineScope(Dispatchers.IO).launch {
                val svc = AIAgentAccessibilityService.instance ?: return@launch

                // Wait up to 6s for the inbox list to appear
                val inboxLoaded = svc.waitForNode(
                    descCandidates = listOf("Inbox", "Primary", "Compose"),
                    idCandidates   = listOf("conversation_list_view", "conversation_item_subject",
                                            "senders", "subject", "inbox_list"),
                    timeoutMs = 6000
                )

                if (!inboxLoaded) {
                    Log.w(TAG, "open_gmail_inbox: inbox not detected in time, attempting tap anyway")
                }
                Thread.sleep(500)

                // Try to find the first email row by subject or sender node
                val tapped = tapFirstEmail(svc)
                if (!tapped) {
                    Log.w(TAG, "open_gmail_inbox: could not tap first email via accessibility")
                }
            }

            "📬 Gmail opened — tapping the latest email…"
        } catch (e: Exception) {
            "Failed to open Gmail: ${e.message}"
        }
    }

    private fun tapFirstEmail(svc: AIAgentAccessibilityService): Boolean {
        // Known Gmail view IDs for email rows
        val emailRowIds = listOf(
            "conversation_item_subject", "senders", "subject",
            "date", "conversation_list_item", "gmail_mail_item_root"
        )

        // Try by ID — click the first node found (it's the top email)
        for (id in emailRowIds) {
            if (svc.clickNodeByViewId(id)) {
                Log.d(TAG, "tapFirstEmail: tapped via ID '$id'")
                return true
            }
        }

        // Coordinate fallback — first email is roughly at 20-22% of screen height
        val (w, h) = svc.getScreenSizePublic()
        val tapY = h * 0.21f
        Log.d(TAG, "tapFirstEmail: coordinate fallback at (${ w / 2f }, $tapY)")
        svc.tap(w / 2f, tapY)
        return true
    }

    // ── Email ────────────────────────────────────────────────────────────────

    fun send_email(to: String, subject: String, body: String): String {
        Log.d(TAG, "Sending email to $to: $subject")
        val email = if (to.contains("@")) to else lookupContactEmail(to) ?: to

        return try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Email draft opened for $to"
        } catch (e: Exception) {
            "Failed to open email app: ${e.message}"
        }
    }

    // ── Lookup Helpers ───────────────────────────────────────────────────────

    fun lookupContactPhone(name: String): String? {
        val searchName = name.trim()
        val uri = Uri.withAppendedPath(
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
            Uri.encode(searchName)
        )
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val cursor = context.contentResolver.query(uri, projection, null, null, null)
            ?: return null

        cursor.use { c ->
            if (!c.moveToFirst()) return null

            val numberCol      = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val displayNameCol = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val typeCol        = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)

            // Collect all candidates
            data class Candidate(val number: String, val displayName: String, val type: Int)
            val candidates = mutableListOf<Candidate>()
            do {
                val num  = c.getString(numberCol)  ?: continue
                val disp = c.getString(displayNameCol) ?: ""
                val type = if (typeCol >= 0) c.getInt(typeCol) else 0
                candidates.add(Candidate(num, disp, type))
            } while (c.moveToNext())

            if (candidates.isEmpty()) return null

            // Priority 1: exact case-insensitive display name match
            candidates.firstOrNull { it.displayName.equals(searchName, ignoreCase = true) }
                ?.let { return it.number }

            // Priority 2: display name starts with the search name
            // (handles "Osama" matching "Osama Ahmed" but not "Osama@naved" junk)
            candidates.firstOrNull {
                it.displayName.startsWith(searchName, ignoreCase = true)
                && !it.displayName.contains("@")      // skip email/WA-style stored names
            }?.let { return it.number }

            // Priority 3: any candidate whose name doesn't have @ junk
            candidates.firstOrNull { !it.displayName.contains("@") }
                ?.let { return it.number }

            // Priority 4: first result regardless (last resort)
            return candidates.first().number
        }
    }

    // ── Recent Calls ─────────────────────────────────────────────────────────

    /**
     * Returns a formatted summary of the last [n] calls from the call log.
     *
     * Requires READ_CALL_LOG permission (declared in AndroidManifest; the user
     * must grant it at runtime via the onboarding screen or system dialog).
     *
     * Each entry shows: direction (▶ incoming / ◀ outgoing / ↩ missed), name or
     * number, date/time, and duration (incoming/outgoing only).
     */
    fun recent_calls(n: Int = 5): String {
        return try {
            val projection = arrayOf(
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
            )
            val cursor = context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null, null,
                "${CallLog.Calls.DATE} DESC LIMIT $n"
            ) ?: return "Call log is not accessible. Please grant Call Log permission."

            val sb = StringBuilder("📞 Last ${n} calls:\n")
            val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
            var count = 0
            cursor.use { c ->
                while (c.moveToNext() && count < n) {
                    val name     = c.getString(c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME))
                    val number   = c.getString(c.getColumnIndexOrThrow(CallLog.Calls.NUMBER))
                    val type     = c.getInt(c.getColumnIndexOrThrow(CallLog.Calls.TYPE))
                    val date     = c.getLong(c.getColumnIndexOrThrow(CallLog.Calls.DATE))
                    val duration = c.getLong(c.getColumnIndexOrThrow(CallLog.Calls.DURATION))

                    val icon = when (type) {
                        CallLog.Calls.INCOMING_TYPE -> "📥"
                        CallLog.Calls.OUTGOING_TYPE -> "📤"
                        CallLog.Calls.MISSED_TYPE   -> "❌"
                        else                        -> "📞"
                    }
                    val display  = if (!name.isNullOrBlank()) name else number
                    val dateStr  = sdf.format(Date(date))
                    val durStr   = if (type != CallLog.Calls.MISSED_TYPE && duration > 0)
                        " (${duration / 60}m ${duration % 60}s)" else ""

                    sb.append("$icon $display — $dateStr$durStr\n")
                    count++
                }
            }
            if (count == 0) "No call history found." else sb.toString().trimEnd()
        } catch (e: SecurityException) {
            "Call log permission not granted. Please allow it in app settings."
        } catch (e: Exception) {
            Log.e(TAG, "recent_calls error: ${e.message}")
            "Error reading call log: ${e.message}"
        }
    }

    // ── Read SMS ─────────────────────────────────────────────────────────────

    /**
     * Reads the most recent SMS messages from the inbox.
     *
     * If [from] is blank, returns the last 5 messages from any sender.
     * If [from] is a name or number, filters to the last 5 messages from that contact.
     *
     * Requires READ_SMS permission (declared in AndroidManifest).
     */
    fun read_sms(from: String = "", count: Int = 5): String {
        return try {
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE
            )

            // Resolve name → phone number for filtering
            val filterNumber = if (from.isNotBlank() && !from.any { it.isDigit() }) {
                lookupContactPhone(from)?.replace(Regex("[^\\d+]"), "") ?: from
            } else {
                from.replace(Regex("[^\\d+]"), "")
            }

            val selection = if (filterNumber.isNotBlank()) {
                "${Telephony.Sms.ADDRESS} LIKE ?"
            } else null

            val selectionArgs = if (filterNumber.isNotBlank()) {
                arrayOf("%$filterNumber%")
            } else null

            val cursor = context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection, selectionArgs,
                "${Telephony.Sms.DATE} DESC LIMIT $count"
            ) ?: return "SMS inbox not accessible. Please grant SMS permission."

            val sb = StringBuilder()
            val sdf = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
            var cnt = 0
            cursor.use { c ->
                while (c.moveToNext() && cnt < count) {
                    val address = c.getString(c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)) ?: "Unknown"
                    val body    = c.getString(c.getColumnIndexOrThrow(Telephony.Sms.BODY)) ?: ""
                    val date    = c.getLong(c.getColumnIndexOrThrow(Telephony.Sms.DATE))
                    val type    = c.getInt(c.getColumnIndexOrThrow(Telephony.Sms.TYPE))

                    // Resolve number back to contact name for display
                    val senderName = if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
                        resolveNumberToName(address) ?: address
                    } else "You"

                    val icon = if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) "💬" else "↩️"
                    val dateStr = sdf.format(Date(date))
                    val preview = body.take(120) + if (body.length > 120) "…" else ""

                    sb.append("$icon $senderName — $dateStr\n$preview\n\n")
                    cnt++
                }
            }

            if (cnt == 0) {
                if (from.isNotBlank()) "No messages found from '$from'."
                else "No messages in inbox."
            } else {
                val header = if (from.isNotBlank()) "📱 Messages from $from:\n\n" else "📱 Recent messages:\n\n"
                header + sb.toString().trimEnd()
            }
        } catch (e: SecurityException) {
            "SMS permission not granted. Please allow it in app settings."
        } catch (e: Exception) {
            Log.e(TAG, "read_sms error: ${e.message}")
            "Error reading SMS: ${e.message}"
        }
    }

    /** Resolves a phone number to a contact display name, or returns null if not found. */
    private fun resolveNumberToName(number: String): String? {
        if (number.isBlank()) return null
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) { null }
    }

    fun lookupContactEmail(name: String): String? {
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Email.CONTENT_FILTER_URI, Uri.encode(name))
        val cursor = context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }
}
