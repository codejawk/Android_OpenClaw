package com.example.aiagent.tools

import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import android.widget.Toast
import com.example.aiagent.AIAgentAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * CommunicationTool handles phone calls, SMS, WhatsApp, Contacts, and Email.
 * It uses standard Android Intents and falls back to Accessibility for automation.
 */
class CommunicationTool(private val context: Context) {
    private val TAG = "CommunicationTool"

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

    fun send_whatsapp(recipient: String, message: String): String {
        Log.d(TAG, "WhatsApp to $recipient: $message")
        val phone = if (recipient.any { it.isDigit() }) recipient else lookupContactPhone(recipient) ?: recipient
        
        return try {
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phone&text=${Uri.encode(message)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)

            // Optional: Trigger accessibility to click 'send' if message is present
            if (message.isNotEmpty()) {
                CoroutineScope(Dispatchers.Main).launch {
                    delay(2000) // Wait for WA to load
                    AIAgentAccessibilityService.instance?.clickWhatsAppSend()
                }
            }
            "Opening WhatsApp chat with $recipient"
        } catch (e: Exception) {
            "WhatsApp not installed or error: ${e.message}"
        }
    }

    fun whatsapp_call(recipient: String, isVideo: Boolean = false): String {
        Log.d(TAG, "WhatsApp ${if (isVideo) "video" else "voice"} call to $recipient")
        val phone = if (recipient.any { it.isDigit() }) recipient else lookupContactPhone(recipient) ?: recipient

        return try {
            // Step 1: Open chat
            val uri = Uri.parse("https://api.whatsapp.com/send?phone=$phone")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)

            // Step 2: Use accessibility to click the call button
            CoroutineScope(Dispatchers.Main).launch {
                delay(2500) // Wait for chat to open
                AIAgentAccessibilityService.instance?.clickWhatsAppCallButton(isVideo)
            }
            "Starting WhatsApp ${if (isVideo) "video" else "voice"} call to $recipient"
        } catch (e: Exception) {
            "Failed to start WhatsApp call: ${e.message}"
        }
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
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
        val cursor = context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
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
