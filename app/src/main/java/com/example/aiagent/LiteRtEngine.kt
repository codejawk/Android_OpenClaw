package com.example.aiagent

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * LiteRtEngine — manages the LiteRT-LM Engine lifecycle.
 *
 * Initialization may take 10–15 seconds on first load (model warm-up + GPU shader compilation).
 * Always call [initialize] on a background thread (IO dispatcher).
 *
 * Memory note: the model stays resident in GPU VRAM after [initialize].
 * Call [close] in Activity.onDestroy() to release resources.
 *
 * ── KV-Cache prefix strategy ────────────────────────────────────────────────
 * We pass [ToolSchema.SYSTEM_INSTRUCTION] as the ConversationConfig.systemInstruction.
 * LiteRT-LM processes those tokens once when the Conversation is created and stores
 * the KV state at that boundary.  Every subsequent user message is then incremental
 * — the model never re-prefills the ~110 system instruction tokens.
 *
 * Old approach: ~350 tokens injected at the HEAD of every sendMessage() call.
 * New approach: ~110 tokens prefilled once per conversation reset; user turn ≈ 5-15 tokens.
 * Effective saving: ~240 tokens per inference → ~50-70 ms less prefill latency on device.
 */
class LiteRtEngine(private val context: Context) {

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    companion object {
        private const val TAG = "LiteRtEngine"

        // Fallback used only if ToolSchema is somehow unavailable (should never happen).
        private const val DEFAULT_SYSTEM_PROMPT =
            "Android phone controller. Output ONLY JSON tool calls. No prose."

        init {
            try {
                System.loadLibrary("litertlm_jni")
                Log.i(TAG, "Successfully loaded litertlm_jni")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load litertlm_jni: ${e.message}")
            }
        }
    }

    /**
     * Loads the model from [modelPath] and creates a ready-to-use [Conversation].
     * Must be called on a background thread.
     *
     * @param modelPath Absolute path to the .litertlm model file on device storage.
     *                  Typical location: context.getExternalFilesDir("models")/model.litertlm
     * @throws IllegalStateException if the model file does not exist or GPU/CPU init fails.
     */
    suspend fun initialize(modelPath: String) = withContext(Dispatchers.IO) {
        Log.i(TAG, "Initializing LiteRT-LM engine with model: $modelPath")

        var initialized = false
        
        // Adreno 650 (Snapdragon 865) often fails shader compilation with "Unknown floating point rounding mode".
        // Skip GPU attempt on this hardware to avoid 5-10s timeout/instability.
        val shouldSkipGpu = android.os.Build.BOARD == "kona" || android.os.Build.HARDWARE == "qcom" && isAdreno650()
        
        if (!shouldSkipGpu) {
            try {
                Log.i(TAG, "Attempting GPU initialization...")
                val gpuConfig = EngineConfig(
                    modelPath = modelPath,
                    backend = Backend.GPU(),
                    maxNumTokens = 4096
                )
                val e = Engine(gpuConfig)
                e.initialize()
                engine = e
                initialized = true
                Log.i(TAG, "Engine initialized successfully with GPU")
            } catch (e: Exception) {
                Log.w(TAG, "GPU initialization failed, falling back to CPU: ${e.message}")
            }
        } else {
            Log.i(TAG, "Skipping GPU initialization due to known hardware instability (Adreno 650).")
        }

        if (!initialized) {
            try {
                Log.i(TAG, "Attempting CPU initialization...")
                val cpuConfig = EngineConfig(
                    modelPath = modelPath,
                    backend = Backend.CPU(),
                    maxNumTokens = 4096
                )
                val e = Engine(cpuConfig)
                e.initialize()
                engine = e
                Log.i(TAG, "Engine initialized successfully with CPU")
            } catch (e: Exception) {
                Log.e(TAG, "CPU initialization failed: ${e.message}", e)
                throw e
            }
        }

        engine?.let { e ->
            Log.i(TAG, "Engine initialized successfully (GPU: $initialized)")
        } ?: throw IllegalStateException("Failed to initialize engine")
    }

    /** Returns the active [Conversation], or null if [initialize] hasn't been called yet. */
    fun getConversation(): Conversation? = conversation

    /** Whether the engine has been successfully initialized and is ready for inference. */
    fun isReady(): Boolean = conversation != null

    /**
     * Closes the active conversation session if it exists.
     * Must be called before starting a new session (e.g. switching from tool-calling to vision).
     */
    suspend fun closeCurrentConversation() = withContext(Dispatchers.IO) {
        synchronized(this@LiteRtEngine) {
            conversation?.let {
                try {
                    it.close()
                    Log.d(TAG, "Closed active conversation session")
                } catch (e: Exception) {
                    Log.w(TAG, "Error closing conversation: ${e.message}")
                } finally {
                    conversation = null
                }
            }
        }
        // LiteRT-LM needs a moment to release native session resources
        kotlinx.coroutines.delay(600)
    }

    /**
     * Resets the conversation history while keeping the engine and model loaded.
     */
    suspend fun resetConversation() = withContext(Dispatchers.IO) {
        Log.d(TAG, "Resetting conversation...")
        closeCurrentConversation()

        // ── Build conversation config with KV-cached system instruction ───────
        // systemInstruction is processed ONCE on createConversation() and its KV
        // state is reused for every sendMessage() call, saving ~240 tokens of
        // re-prefill overhead per inference.
        val systemInstruction = try {
            ToolSchema.SYSTEM_INSTRUCTION
        } catch (e: Exception) {
            Log.w(TAG, "ToolSchema unavailable, using default system prompt")
            DEFAULT_SYSTEM_PROMPT
        }

        val config = ConversationConfig(
            systemInstruction   = Contents.of(systemInstruction),
            tools               = emptyList(),
            automaticToolCalling = false,
            samplerConfig       = SamplerConfig(
                topK        = 40,
                topP        = 0.95,
                temperature = 0.0
            )
        )

        try {
            conversation = engine?.createConversation(config)
            Log.i(TAG, "New conversation session created (systemInstruction cached in KV prefix)")
        } catch (e: Exception) {
            if (e.message?.contains("session already exist", ignoreCase = true) == true) {
                Log.w(TAG, "Session conflict — retrying after extended delay…")
                kotlinx.coroutines.delay(1500)
                conversation = engine?.createConversation(config)
                Log.i(TAG, "Conversation session created on retry")
            } else {
                Log.e(TAG, "Failed to create conversation: ${e.message}")
                throw e
            }
        }
    }

    /**
     * Warms up the KV-cache prefix immediately after model initialization.
     *
     * Calling this after [initialize] pre-populates the KV state for the
     * system instruction so the FIRST real user command doesn't pay the
     * cold-start prefill cost.  Non-critical — silently swallowed on failure.
     */
    suspend fun warmupKvPrefix() = withContext(Dispatchers.IO) {
        Log.d(TAG, "Warming up KV prefix cache…")
        try {
            // resetConversation() creates the Conversation with systemInstruction,
            // which triggers the KV prefill.  No sendMessage() needed — the prefill
            // happens on createConversation() itself in LiteRT-LM.
            resetConversation()
            Log.i(TAG, "KV prefix warmup complete — first query will be fast")
        } catch (e: Exception) {
            Log.w(TAG, "KV warmup failed (non-critical): ${e.message}")
        }
    }

    /**
     * Creates a fresh, one-shot [Conversation] optimised for vision/grounding queries.
     *
     * IMPORTANT: This automatically closes any existing conversation (tool-calling session)
     * first to avoid LiteRT-LM session conflicts.
     *
     * Returns null if the engine is not ready.
     */
    suspend fun createVisionConversation(): Conversation? = withContext(Dispatchers.IO) {
        val e = engine ?: return@withContext null

        // Ensure the tool-calling session is closed before starting vision
        closeCurrentConversation()

        try {
            val visionSystemInstruction =
                "You analyze Android app screenshots to find UI elements.\n" +
                "When asked to find an element, respond ONLY with a JSON object containing " +
                "the tap location as fractions of screen width (x) and height (y), both 0.0–1.0.\n" +
                "Format: {\"x\":0.50,\"y\":0.28}\n" +
                "No explanation. No markdown. Just the JSON."

            val config = ConversationConfig(
                systemInstruction    = Contents.of(visionSystemInstruction),
                tools                = emptyList(),
                automaticToolCalling = false,
                samplerConfig        = SamplerConfig(
                    topK        = 1,    // greedy — we want a single deterministic answer
                    topP        = 1.0,
                    temperature = 0.0
                )
            )
            val conv = e.createConversation(config)
            conversation = conv // Track it so it can be closed later
            conv
        } catch (ex: Exception) {
            Log.e(TAG, "createVisionConversation failed: ${ex.message}")
            null
        }
    }

    /**
     * Blocking (non-suspend) wrapper around [createVisionConversation].
     * Safe to call from regular threads (e.g. inside VisionSearchTool which runs on IO).
     */
    fun createVisionConversationBlocking(): Conversation? =
        kotlinx.coroutines.runBlocking { createVisionConversation() }

    /**
     * Blocking (non-suspend) wrapper around [resetConversation].
     * Used by VisionSearchTool to restore the tool-calling session after a vision query.
     */
    fun resetConversationBlocking() =
        kotlinx.coroutines.runBlocking { resetConversation() }

    /** Releases the engine and conversation, freeing GPU memory. */
    fun close() {
        try {
            conversation?.close()
            engine?.close()
            Log.i(TAG, "Engine closed")
        } catch (e: Exception) {
            Log.w(TAG, "Error closing engine: ${e.message}")
        } finally {
            conversation = null
            engine = null
        }
    }

    private fun isAdreno650(): Boolean {
        return try {
            val gl = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            android.opengl.EGL14.eglInitialize(gl, version, 0, version, 1)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val numConfigs = IntArray(1)
            android.opengl.EGL14.eglGetConfigs(gl, configs, 0, configs.size, numConfigs, 0)
            val renderer = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER)
            renderer?.contains("Adreno (TM) 650", ignoreCase = true) == true
        } catch (e: Exception) {
            false
        }
    }

}
