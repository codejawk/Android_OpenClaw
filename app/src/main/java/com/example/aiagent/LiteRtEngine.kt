package com.example.aiagent

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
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
 */
class LiteRtEngine(private val context: Context) {

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    companion object {
        private const val TAG = "LiteRtEngine"
        private const val DEFAULT_SYSTEM_PROMPT = """
            You are an Android device control assistant.
            Always call a tool. Never reply with plain text unless no tool matches the request.
            Extract all parameters precisely from the user's message.
        """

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
     * Resets the conversation history while keeping the engine and model loaded.
     * Useful for "Clear chat" functionality without the 10–15 second reload cost.
     */
    suspend fun resetConversation() = withContext(Dispatchers.IO) {
        Log.d(TAG, "Resetting conversation...")
        
        synchronized(this@LiteRtEngine) {
            conversation?.let {
                try {
                    it.close()
                    Log.d(TAG, "Successfully closed existing conversation session")
                } catch (e: Exception) {
                    Log.w(TAG, "Warning during conversation close: ${e.message}")
                } finally {
                    conversation = null
                }
            }
        }

        // Give the native layer extra time to clean up the session.
        // Some LiteRT-LM versions have a slight race condition in session release.
        kotlinx.coroutines.delay(500)

        val config = ConversationConfig(
            systemInstruction = null,
            tools = emptyList(),
            automaticToolCalling = false,
            samplerConfig = SamplerConfig(
                topK = 40,
                topP = 0.95,
                temperature = 0.0
            )
        )

        try {
            conversation = engine?.createConversation(config)
            Log.i(TAG, "New conversation session created")
        } catch (e: Exception) {
            if (e.message?.contains("session already exist", ignoreCase = true) == true) {
                Log.w(TAG, "Session conflict detected, retrying after longer delay...")
                kotlinx.coroutines.delay(1500)
                conversation = engine?.createConversation(config)
                Log.i(TAG, "Conversation session created on retry")
            } else {
                Log.e(TAG, "Failed to create conversation: ${e.message}")
                throw e
            }
        }
    }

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

    fun loadSystemPrompt(): String {
        return try {
            context.assets.open("system_prompt.txt").bufferedReader().readText()
        } catch (e: Exception) {
            Log.w(TAG, "Could not load system_prompt.txt from assets: ${e.message}")
            DEFAULT_SYSTEM_PROMPT
        }
    }
}
