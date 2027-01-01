package com.alad.app.core.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UpdateRelease(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val sha256Hex: String?
)

object AppUpdateChecker {
    const val REPO_LATEST_RELEASE_URL =
        "https://api.github.com/repos/hiais/ALAD-Mobile/releases/latest"
    const val REPO_LATEST_REDIRECT_URL =
        "https://github.com/hiais/ALAD-Mobile/releases/latest"
    private const val REPO_RELEASE_DOWNLOAD_BASE =
        "https://github.com/hiais/ALAD-Mobile/releases/download"
    private const val REPO_RELEASE_TAG_BASE =
        "https://github.com/hiais/ALAD-Mobile/releases/tag"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L // 24 hours

    private val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val noRedirectClient: OkHttpClient by lazy {
        sharedClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /**
     * Strips leading 'v'/'V' and any prerelease/build suffix (e.g. "v1.3.2-dev" -> "1.3.2").
     */
    internal fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        return trimmed
            .substringBefore('-')
            .substringBefore('+')
            .trim()
    }

    /**
     * Compares numeric dot-separated version cores (e.g. "1.3.2" vs "1.3.10").
     * Returns > 0 if [candidate] > [current], 0 if equal, < 0 if older.
     */
    internal fun compareVersions(candidate: String, current: String): Int {
        val aParts = normalizeVersion(candidate).split('.').map { it.toIntOrNull() ?: 0 }
        val bParts = normalizeVersion(current).split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(aParts.size, bParts.size)
        for (i in 0 until maxLen) {
            val a = aParts.getOrElse(i) { 0 }
            val b = bParts.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    internal fun shouldAutoCheck(
        enabled: Boolean,
        lastCheckMs: Long,
        nowMs: Long,
        intervalMs: Long = AUTO_CHECK_INTERVAL_MS
    ): Boolean {
        if (!enabled) return false
        if (lastCheckMs <= 0L) return true
        return (nowMs - lastCheckMs) >= intervalMs
    }

    internal fun shouldNotifyUpdate(
        candidateTag: String,
        currentVersionName: String,
        skippedTag: String,
        ignoreSkipped: Boolean
    ): Boolean {
        if (compareVersions(candidateTag, currentVersionName) <= 0) return false
        if (!ignoreSkipped && skippedTag.isNotBlank() && skippedTag.equals(candidateTag, ignoreCase = true)) {
            return false
        }
        return true
    }

    /**
     * Converts basic Markdown release notes into clean plain text for mobile dialogs.
     */
    internal fun formatReleaseNotesForDisplay(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.lineSequence()
            .map { it.trimEnd() }
            .filterNot { line ->
                val trimmed = line.trim().removePrefix("**").trimStart()
                trimmed.startsWith("Full Changelog", ignoreCase = true)
            }
            .map { line ->
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("#") -> trimmed.trimStart('#').trim()
                    trimmed.startsWith("- ") -> "• ${trimmed.removePrefix("- ")}"
                    trimmed.startsWith("* ") -> "• ${trimmed.removePrefix("* ")}"
                    else -> trimmed
                }.replace("**", "").replace("`", "")
            }
            .toList()

        return lines.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    internal fun parseLatestRelease(jsonText: String): UpdateRelease? {
        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return null
        }

        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
            return null
        }

        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isEmpty()) return null

        val assets = root.optJSONArray("assets") ?: return null
        var selectedAsset: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (selectedAsset == null || name.startsWith("ALAD-Plus-", ignoreCase = true)) {
                selectedAsset = asset
                if (name.startsWith("ALAD-Plus-", ignoreCase = true)) break
            }
        }
        if (selectedAsset == null) return null

        val apkUrl = selectedAsset.optString("browser_download_url", "").trim()
        val apkName = selectedAsset.optString("name", "ALAD-Plus.apk").trim()
        if (!apkUrl.startsWith("https://", ignoreCase = true)) return null

        val apkSize = selectedAsset.optLong("size", 0L).coerceAtLeast(0L)
        val rawDigest = selectedAsset.optString("digest", "").trim()
        val sha256Hex = if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
            rawDigest.substringAfter(':').trim().lowercase().takeIf { it.length == 64 }
        } else {
            null
        }

        val rawHtmlUrl = root.optString("html_url", "").trim()
        val safeHtmlUrl = rawHtmlUrl.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: "https://github.com/hiais/ALAD-Mobile/releases/latest"

        return UpdateRelease(
            tagName = tagName,
            versionName = normalizeVersion(tagName),
            releaseNotes = root.optString("body", "").trim(),
            htmlUrl = safeHtmlUrl,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            sha256Hex = sha256Hex
        )
    }

    /**
     * Parses the release tag from GitHub's /releases/latest 302 Location header.
     */
    internal fun parseRedirectTag(locationHeader: String?): String? {
        if (locationHeader.isNullOrBlank()) return null
        val clean = locationHeader.trim().substringBefore('?').substringBefore('#')
        if (!clean.contains("/releases/tag/")) return null
        val tag = clean.substringAfterLast("/releases/tag/").trim()
        return tag.takeIf { it.isNotEmpty() && !it.contains('/') }
    }

    internal fun buildFallbackRelease(tagName: String): UpdateRelease {
        val apkName = "ALAD-Plus-$tagName.apk"
        return UpdateRelease(
            tagName = tagName,
            versionName = normalizeVersion(tagName),
            releaseNotes = "",
            htmlUrl = "$REPO_RELEASE_TAG_BASE/$tagName",
            apkUrl = "$REPO_RELEASE_DOWNLOAD_BASE/$tagName/$apkName",
            apkName = apkName,
            apkSizeBytes = 0L,
            sha256Hex = null
        )
    }

    suspend fun fetchLatestRelease(
        url: String = REPO_LATEST_RELEASE_URL,
        client: OkHttpClient = sharedClient
    ): UpdateRelease? = withContext(Dispatchers.IO) {
        val apiRequest = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ALAD-Plus-Android")
            .build()

        val apiRelease = try {
            client.newCall(apiRequest).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string() ?: return@use null
                parseLatestRelease(body)
            }
        } catch (_: Exception) {
            null
        }
        if (apiRelease != null) return@withContext apiRelease

        // Fallback to GitHub web redirect (avoids 60 req/hr unauthenticated API limit on shared VPN IPs)
        val redirectRequest = Request.Builder()
            .url(REPO_LATEST_REDIRECT_URL)
            .head()
            .header("User-Agent", "ALAD-Plus-Android")
            .build()

        try {
            noRedirectClient.newCall(redirectRequest).execute().use { response ->
                val tag = parseRedirectTag(response.header("Location")) ?: return@use null
                buildFallbackRelease(tag)
            }
        } catch (_: Exception) {
            null
        }
    }
}
