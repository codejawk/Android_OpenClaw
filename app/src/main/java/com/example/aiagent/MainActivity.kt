package com.example.aiagent

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.aiagent.databinding.ActivityMainBinding
import com.example.aiagent.tools.AndroidToolSet
import com.example.aiagent.ui.ChatAdapter
import com.example.aiagent.ui.ChatMessage
import com.example.aiagent.utils.PermissionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * MainActivity — single-screen chat UI.
 *
 * Lifecycle:
 *  onCreate → check permissions → load model (background) → enable input
 *  onDestroy → release LiteRT engine (frees GPU memory)
 *
 * The model file must be present at:
 *  getExternalFilesDir("models")/mobile-actions_q8_ekv1024.litertlm
 *
 * On first launch, ModelDownloader can be used to fetch the model automatically.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var chatAdapter: ChatAdapter
    private val messages = mutableListOf<ChatMessage>()

    private lateinit var liteRtEngine: LiteRtEngine
    private lateinit var toolSet: AndroidToolSet
    private var engineReady = false

    companion object {
       // private const val MODEL_FILENAME = "mobile-actions_q8_ekv1024.litertlm"
       private const val MODEL_FILENAME = "gemma-4-E2B-it.litertlm"

    }

    // ─────────────────────────────────────────────────────────
    // Lifecycle
    // ─────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRecyclerView()
        setupInputHandlers()

        val permissionManager = PermissionManager(this)
        if (!permissionManager.areRecommendedPermissionsGranted()) {
            startActivity(Intent(this, PermissionOnboardingActivity::class.java))
        }

        initializeEngine()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::liteRtEngine.isInitialized) {
            liteRtEngine.close()
        }
    }

    // ─────────────────────────────────────────────────────────
    // Engine init
    // ─────────────────────────────────────────────────────────

    private fun initializeEngine() {
        val modelFile = File(getExternalFilesDir("models"), MODEL_FILENAME)

        if (!modelFile.exists()) {
            showAssistantMessage(
                "⚠️ Model file not found.\n\n" +
                "Please push the model to your device:\n\n" +
                "adb push gemma-4-E2B-it.litertlm \\\n" +
                "  /sdcard/Android/data/com.example.aiagent/files/models/\n\n" +
                "Then restart the app."
            )
            return
        }

        showAssistantMessage("⏳ Loading AI model… (first launch may take 10–20 seconds)")
        setInputEnabled(false)

        liteRtEngine = LiteRtEngine(this)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    liteRtEngine.initialize(modelFile.absolutePath)
                    true to null
                } catch (e: Exception) {
                    false to (e.message ?: "Unknown error")
                }
            }

            if (result.first) {
                toolSet = AndroidToolSet(this@MainActivity)

                // Warm up the KV-cache prefix in the background so the first
                // real user command doesn't pay the cold-start prefill cost.
                // warmupKvPrefix() calls resetConversation() which creates the
                // Conversation with the system instruction and pre-populates
                // the LiteRT-LM KV state for those tokens.
                withContext(Dispatchers.IO) {
                    liteRtEngine.warmupKvPrefix()
                }

                engineReady = true
                updateLastMessage(
                    "✅ Ready! Ask me anything naturally:\n\n" +
                    "📺  \"find a youtube lecture on Iran US war\"\n" +
                    "📱  \"send whatsapp mom I'm on my way\"\n" +
                    "👤  \"add contacts john 9876543210\"\n" +
                    "📸  \"take a selfie\" / \"record 15 second video\"\n" +
                    "⏰  \"set alarm for 7:30\"\n" +
                    "🔦  \"turn on torch\"\n" +
                    "📞  \"call ahmed\"\n\n" +
                    "Speak naturally — I'll understand!"
                )
                setInputEnabled(true)
            } else {
                updateLastMessage(
                    "❌ Failed to load model.\n\nError: ${result.second}\n\n" +
                    "Check that the model file is not corrupted and that your device has " +
                    "sufficient RAM (2 GB+ recommended)."
                )
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // UI setup
    // ─────────────────────────────────────────────────────────

    private fun setupRecyclerView() {
        chatAdapter = ChatAdapter(messages)
        binding.rvChat.apply {
            adapter = chatAdapter
            layoutManager = LinearLayoutManager(this@MainActivity).apply {
                stackFromEnd = true
            }
            setHasFixedSize(false)
        }
    }

    private fun setupInputHandlers() {
        // Send button click
        binding.btnSend.setOnClickListener { handleSend() }

        // IME "Send" / "Done" action on keyboard
        binding.etInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                handleSend()
                true
            } else {
                false
            }
        }

        // Clear chat button (long press on Send)
        binding.btnSend.setOnLongClickListener {
            clearChat()
            true
        }
    }

    // ─────────────────────────────────────────────────────────
    // Message handling
    // ─────────────────────────────────────────────────────────

    private fun handleSend() {
        if (!engineReady) {
            Toast.makeText(this, "Model is still loading…", Toast.LENGTH_SHORT).show()
            return
        }

        val userText = binding.etInput.text.toString().trim()
        if (userText.isEmpty()) return

        binding.etInput.setText("")
        addUserMessage(userText)
        val thinkingMsg = showAssistantMessage("⏳ Thinking…", isLoading = true)
        setInputEnabled(false)

        lifecycleScope.launch {
            val response = withContext(Dispatchers.IO) {
                try {
                    // ── Fresh conversation per command ──
                    // The mobile-actions model's escape-format causes the SDK to throw
                    // INVALID_ARGUMENT, which leaves the Conversation's KV-cache in a
                    // broken half-completed state. If we reuse it, the next command gets
                    // corrupted context and the model returns empty or repeats old actions.
                    // resetConversation() is fast — it only recreates the session object,
                    // the model weights stay loaded in memory.
                    liteRtEngine.resetConversation()
                    val dispatcher = ToolDispatcher(
                        liteRtEngine.getConversation()!!,
                        toolSet
                    )
                    dispatcher.sendMessage(userText)
                } catch (e: Exception) {
                    "❌ Error: ${e.message}"
                }
            }
            updateMessage(thinkingMsg, "✅ $response")
            setInputEnabled(true)
            scrollToBottom()
        }
    }

    private fun clearChat() {
        messages.clear()
        chatAdapter.notifyDataSetChanged()
        // No dispatcher reset needed — handleSend() always creates a fresh
        // conversation and dispatcher for each command anyway.
        showAssistantMessage("Chat cleared. How can I help?")
    }

    // ─────────────────────────────────────────────────────────
    // Chat message helpers
    // ─────────────────────────────────────────────────────────

    private fun addUserMessage(text: String) {
        val msg = ChatMessage(role = "user", content = text)
        messages.add(msg)
        chatAdapter.notifyItemInserted(messages.lastIndex)
        scrollToBottom()
    }

    private fun showAssistantMessage(text: String, isLoading: Boolean = false): ChatMessage {
        val msg = ChatMessage(role = "assistant", content = text, isLoading = isLoading)
        messages.add(msg)
        chatAdapter.notifyItemInserted(messages.lastIndex)
        scrollToBottom()
        return msg
    }

    private fun updateMessage(msg: ChatMessage, newContent: String) {
        val idx = messages.indexOf(msg)
        if (idx >= 0) {
            msg.content = newContent
            msg.isLoading = false
            chatAdapter.notifyItemChanged(idx)
            scrollToBottom()
        }
    }

    private fun updateLastMessage(newContent: String) {
        if (messages.isNotEmpty()) {
            val last = messages.last()
            last.content = newContent
            last.isLoading = false
            chatAdapter.notifyItemChanged(messages.lastIndex)
        }
    }

    private fun scrollToBottom() {
        if (messages.isNotEmpty()) {
            binding.rvChat.smoothScrollToPosition(messages.lastIndex)
        }
    }

    private fun setInputEnabled(enabled: Boolean) {
        binding.etInput.isEnabled = enabled
        binding.btnSend.isEnabled = enabled
        binding.btnSend.alpha = if (enabled) 1.0f else 0.5f
    }
}
