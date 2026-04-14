package com.example.aiagent.utils

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * ModelDownloader — downloads the FunctionGemma model file on first launch.
 *
 * The model (~1.1 GB) is stored in the app's external files directory:
 *   /sdcard/Android/data/com.example.aiagent/files/models/mobile-actions_q8_ekv1024.litertlm
 *
 * This directory does NOT require WRITE_EXTERNAL_STORAGE on Android 10+.
 *
 * Usage:
 *   val downloader = ModelDownloader(context)
 *   downloader.downloadIfNeeded(
 *       url = "https://...",
 *       fileName = "mobile-actions_q8_ekv1024.litertlm",
 *       onProgress = { percent -> updateProgressBar(percent) }
 *   )
 *
 * IMPORTANT: The HuggingFace download URL requires authentication for gated models.
 * Generate a token at https://huggingface.co/settings/tokens and either:
 *   a) Pass it as an Authorization header (see [downloadFile])
 *   b) Use the HuggingFace Hub Android library instead
 */
class ModelDownloader(private val context: Context) {

    companion object {
        private const val TAG = "ModelDownloader"
        private const val MODEL_DIR = "models"
        private const val BUFFER_SIZE = 8 * 1024   // 8 KB read buffer
    }

    /** Returns the [File] where the model is (or will be) stored. */
    fun getModelFile(fileName: String): File {
        val dir = context.getExternalFilesDir(MODEL_DIR) ?: context.filesDir
        dir.mkdirs()
        return File(dir, fileName)
    }

    /**
     * Returns true if the model file already exists and is non-empty.
     * Non-zero size guard avoids treating a partial/corrupted download as complete.
     */
    fun isModelDownloaded(fileName: String): Boolean {
        val file = getModelFile(fileName)
        return file.exists() && file.length() > 0
    }

    /**
     * Downloads the model from [url] to local storage if it isn't already present.
     *
     * @param url            Direct download URL to the .litertlm file
     * @param fileName       Filename to save (e.g. "mobile-actions_q8_ekv1024.litertlm")
     * @param hfToken        Optional HuggingFace access token for gated model repos
     * @param onProgress     Callback with download percentage (0–100). Called on IO thread.
     * @return               Result: Success with File, or Failure with error message
     */
    suspend fun downloadIfNeeded(
        url: String,
        fileName: String,
        hfToken: String? = null,
        onProgress: ((Int) -> Unit)? = null
    ): DownloadResult = withContext(Dispatchers.IO) {
        val targetFile = getModelFile(fileName)

        if (isModelDownloaded(fileName)) {
            Log.i(TAG, "Model already exists at ${targetFile.absolutePath} (${targetFile.length()} bytes)")
            return@withContext DownloadResult.AlreadyExists(targetFile)
        }

        Log.i(TAG, "Starting model download from $url")
        return@withContext downloadFile(url, targetFile, hfToken, onProgress)
    }

    /**
     * Core download logic with streaming write and progress reporting.
     * Uses a .tmp file during download to avoid leaving corrupted partial files.
     */
    private fun downloadFile(
        url: String,
        targetFile: File,
        hfToken: String?,
        onProgress: ((Int) -> Unit)?
    ): DownloadResult {
        val tempFile = File(targetFile.parent, "${targetFile.name}.tmp")

        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout    = 60_000
                requestMethod  = "GET"
                hfToken?.let { setRequestProperty("Authorization", "Bearer $it") }
                setRequestProperty("User-Agent", "AIAgent-Android/1.0")
            }

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                return DownloadResult.Failure("HTTP $responseCode: ${connection.responseMessage}")
            }

            val totalBytes = connection.contentLengthLong
            Log.i(TAG, "Downloading ${totalBytes / (1024 * 1024)} MB to ${tempFile.absolutePath}")

            var downloadedBytes = 0L
            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead
                        if (totalBytes > 0) {
                            val percent = (downloadedBytes * 100 / totalBytes).toInt()
                            onProgress?.invoke(percent)
                        }
                    }
                }
            }

            // Rename temp file to final name only after successful download
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            Log.i(TAG, "Download complete: ${targetFile.absolutePath} (${targetFile.length()} bytes)")
            DownloadResult.Success(targetFile)

        } catch (e: Exception) {
            Log.e(TAG, "Download failed: ${e.message}")
            tempFile.delete() // Clean up partial file
            DownloadResult.Failure(e.message ?: "Unknown download error")
        }
    }

    /**
     * Deletes the downloaded model file. Used for re-download or cleanup.
     */
    fun deleteModel(fileName: String): Boolean {
        return getModelFile(fileName).delete().also { deleted ->
            Log.i(TAG, if (deleted) "Deleted model: $fileName" else "Failed to delete model: $fileName")
        }
    }
}

/** Result type for [ModelDownloader.downloadIfNeeded]. */
sealed class DownloadResult {
    data class Success(val file: File) : DownloadResult()
    data class AlreadyExists(val file: File) : DownloadResult()
    data class Failure(val error: String) : DownloadResult()
}
