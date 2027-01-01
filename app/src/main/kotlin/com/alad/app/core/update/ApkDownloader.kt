package com.alad.app.core.update

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

object ApkDownloader {
    private const val UPDATES_DIR_NAME = "updates"

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    sealed class Result {
        data class Success(val apkFile: File) : Result()
        data class Failure(val reason: String) : Result()
    }

    fun getUpdatesDir(context: Context): File {
        return File(context.cacheDir, UPDATES_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    fun clearCachedApks(context: Context) {
        val dir = File(context.cacheDir, UPDATES_DIR_NAME)
        if (dir.exists()) {
            dir.listFiles()?.forEach { file ->
                try { file.delete() } catch (_: Exception) {}
            }
        }
    }

    suspend fun download(
        context: Context,
        release: UpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        val dir = getUpdatesDir(context)
        val safeName = release.apkName
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "ALAD-Plus-update.apk" }
        val targetFile = File(dir, safeName)
        val tempFile = File(dir, "$safeName.part")

        clearCachedApks(context)

        val request = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "ALAD-Plus-Android")
            .build()

        try {
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.Failure("HTTP ${response.code}")
                }
                val body = response.body ?: return@withContext Result.Failure("Empty response")
                val expectedTotal = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)
                var downloaded = 0L
                var lastReportMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 80L || (expectedTotal > 0L && downloaded >= expectedTotal)) {
                                lastReportMs = now
                                onProgress(downloaded, expectedTotal)
                            }
                        }
                        output.flush()
                    }
                }

                if (release.apkSizeBytes > 0L && downloaded != release.apkSizeBytes) {
                    tempFile.delete()
                    return@withContext Result.Failure("Size mismatch ($downloaded/${release.apkSizeBytes})")
                }

                val expectedSha256 = release.sha256Hex
                if (!expectedSha256.isNullOrBlank()) {
                    val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                        tempFile.delete()
                        return@withContext Result.Failure("SHA-256 mismatch")
                    }
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(downloaded, expectedTotal)
                Result.Success(targetFile)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            Result.Failure(e.message ?: "Download failed")
        }
    }
}
