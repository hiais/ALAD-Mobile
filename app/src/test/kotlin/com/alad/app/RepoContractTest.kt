package com.alad.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Automated repository contract tests enforcing hard invariants from AGENTS.md.
 * Failures include actionable remediation instructions so developers and AI agents
 * can fix violations directly without relying on prose alone.
 */
class RepoContractTest {

    private val repoRoot: File by lazy {
        val cwd = File(".").canonicalFile
        when {
            File(cwd, "AGENTS.md").exists() -> cwd
            File(cwd.parentFile, "AGENTS.md").exists() -> cwd.parentFile
            else -> error("Could not locate repository root from $cwd")
        }
    }

    @Test
    fun filePathsXml_isStrictlyScopedToCacheUpdates() {
        val filePaths = File(repoRoot, "app/src/main/res/xml/file_paths.xml")
        assertTrue(
            "Missing ${filePaths.path}. FileProvider must define res/xml/file_paths.xml.",
            filePaths.exists()
        )
        val content = filePaths.readText(Charsets.UTF_8)
        val forbiddenTags = listOf("root-path", "external-path", "external-files-path", "external-cache-path", "files-path")
        forbiddenTags.forEach { tag ->
            assertFalse(
                "file_paths.xml must not expose <$tag>. Keep FileProvider scoped strictly to <cache-path name=\"updates\" path=\"updates/\" /> (see AGENTS.md).",
                content.contains("<$tag")
            )
        }
        assertTrue(
            "file_paths.xml must contain <cache-path ... path=\"updates/\" /> for ApkInstaller.",
            Regex("""<cache-path[^>]*path\s*=\s*"updates/"[^>]*/>""").containsMatchIn(content)
        )
    }

    @Test
    fun updatePackage_forbidsPlaintextHttpUrls() {
        val updateDir = File(repoRoot, "app/src/main/kotlin/com/alad/app/core/update")
        assertTrue("Missing ${updateDir.path}", updateDir.isDirectory)
        val offenders = updateDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText(Charsets.UTF_8).contains("http://") }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assertTrue(
            "Plaintext http:// URL found in core/update/: $offenders. Use https:// only (see AGENTS.md Hard Invariant #7).",
            offenders.isEmpty()
        )
    }

    @Test
    fun proguardRules_keepShizukuAndAidlTargets() {
        val proguard = File(repoRoot, "app/proguard-rules.pro")
        assertTrue("Missing ${proguard.path}", proguard.exists())
        val content = proguard.readText(Charsets.UTF_8)
        val requiredRules = listOf(
            "com.alad.app.core.audio.shizuku.ShizukuAudioCaptureService",
            "com.alad.app.core.audio.shizuku.IShizukuAudioCapture"
        )
        requiredRules.forEach { symbol ->
            assertTrue(
                "app/proguard-rules.pro is missing keep rule for $symbol. Keep Shizuku/AIDL R8 rules intact (see AGENTS.md Hard Invariant #1).",
                content.contains(symbol)
            )
        }
    }

    @Test
    fun changelogAndIssueTemplates_stayPureEnglishAndMatchVersionName() {
        val cjkRegex = Regex("""[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF\u0600-\u06FF]""")
        val filesToCheck = mutableListOf<File>()
        val changelog = File(repoRoot, "CHANGELOG.md")
        assertTrue("Missing CHANGELOG.md at repo root.", changelog.exists())
        filesToCheck.add(changelog)

        val issueTemplateDir = File(repoRoot, ".github/ISSUE_TEMPLATE")
        if (issueTemplateDir.isDirectory) {
            filesToCheck.addAll(issueTemplateDir.walkTopDown().filter { it.isFile })
        }

        val nonEnglishFiles = filesToCheck
            .filter { cjkRegex.containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.relativeTo(repoRoot).path }
        assertTrue(
            "Non-English text detected in $nonEnglishFiles. Keep CHANGELOG.md and .github/ISSUE_TEMPLATE/ pure English; localized overviews live in README-*.md (see AGENTS.md Hard Invariant #7).",
            nonEnglishFiles.isEmpty()
        )

        val gradleText = File(repoRoot, "app/build.gradle.kts").readText(Charsets.UTF_8)
        val versionMatch = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradleText)
        assertTrue("Could not parse versionName from app/build.gradle.kts", versionMatch != null)
        val versionName = versionMatch!!.groupValues[1]
        val changelogText = changelog.readText(Charsets.UTF_8)
        assertTrue(
            "CHANGELOG.md is missing section '## [$versionName]'. Add the matching entry before releasing (see AGENTS.md Hard Invariant #7).",
            changelogText.contains("## [$versionName]")
        )
    }

    @Test
    fun mainSource_forbidsBlockingRunBlocking() {
        val mainDir = File(repoRoot, "app/src/main/kotlin")
        assertTrue("Missing ${mainDir.path}", mainDir.isDirectory)
        val offenders = mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { Regex("""\brunBlocking\s*[({]""").containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assertTrue(
            "runBlocking found in production code: $offenders. Use suspending coroutines or background executors to avoid blocking the main thread (see AGENTS.md Hard Invariant #2).",
            offenders.isEmpty()
        )
    }
}
