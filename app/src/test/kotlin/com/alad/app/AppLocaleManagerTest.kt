package com.alad.app

import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.service.AudioDubbingForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class AppLocaleManagerTest {

    @Test
    fun normalizeTag_mapsVariantsAndUnsupportedToCanonicalTags() {
        assertEquals("", AppLocaleManager.normalizeTag(null))
        assertEquals("", AppLocaleManager.normalizeTag(""))
        assertEquals("", AppLocaleManager.normalizeTag("   "))

        assertEquals("en", AppLocaleManager.normalizeTag("en"))
        assertEquals("en", AppLocaleManager.normalizeTag("en-US"))
        assertEquals("en", AppLocaleManager.normalizeTag("en_GB"))

        assertEquals("zh-CN", AppLocaleManager.normalizeTag("zh"))
        assertEquals("zh-CN", AppLocaleManager.normalizeTag("zh-CN"))
        assertEquals("zh-CN", AppLocaleManager.normalizeTag("zh-Hans-CN"))
        assertEquals("zh-CN", AppLocaleManager.normalizeTag("zh-SG"))

        assertEquals("zh-TW", AppLocaleManager.normalizeTag("zh-TW"))
        assertEquals("zh-TW", AppLocaleManager.normalizeTag("zh-Hant"))
        assertEquals("zh-TW", AppLocaleManager.normalizeTag("zh-Hant-TW"))
        assertEquals("zh-TW", AppLocaleManager.normalizeTag("zh-HK"))
        assertEquals("zh-TW", AppLocaleManager.normalizeTag("zh-MO"))

        assertEquals("ja", AppLocaleManager.normalizeTag("ja-JP"))
        assertEquals("ko", AppLocaleManager.normalizeTag("ko-KR"))
        assertEquals("es", AppLocaleManager.normalizeTag("es-419"))
        assertEquals("fa", AppLocaleManager.normalizeTag("fa-IR"))
        assertEquals("ar", AppLocaleManager.normalizeTag("ar-SA"))

        // Unsupported UI language falls back to system default tag
        assertEquals("", AppLocaleManager.normalizeTag("fr-FR"))
        assertEquals("", AppLocaleManager.normalizeTag("de"))
    }

    @Test
    fun resolveNotificationLanguageLabel_localizesTargetLanguageWithoutFlags() {
        assertEquals("中文", AudioDubbingForegroundService.resolveNotificationLanguageLabel("zh", Locale.SIMPLIFIED_CHINESE))
        assertEquals("英语", AudioDubbingForegroundService.resolveNotificationLanguageLabel("en", Locale.SIMPLIFIED_CHINESE))
        assertEquals("Chinese", AudioDubbingForegroundService.resolveNotificationLanguageLabel("ZH", Locale.ENGLISH))
        assertEquals("Japanese", AudioDubbingForegroundService.resolveNotificationLanguageLabel("ja", Locale.ENGLISH))
        assertEquals("Hebrew", AudioDubbingForegroundService.resolveNotificationLanguageLabel("iw", Locale.ENGLISH))
        assertEquals("Javanese", AudioDubbingForegroundService.resolveNotificationLanguageLabel("jw", Locale.ENGLISH))
        assertEquals("Chinese", AudioDubbingForegroundService.resolveNotificationLanguageLabel("zh-CN", Locale.ENGLISH))
        assertEquals("", AudioDubbingForegroundService.resolveNotificationLanguageLabel("  ", Locale.ENGLISH))
    }

    @Test
    fun localesConfig_matchesSupportedAppLanguages() {
        val resDir = resolveMainResDir()
        val localesFile = File(resDir, "xml/locales_config.xml")
        assertTrue("Missing xml/locales_config.xml", localesFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(localesFile)
        val nodes = doc.getElementsByTagName("locale")
        val xmlTags = mutableListOf<String>()
        for (i in 0 until nodes.length) {
            val attr = nodes.item(i).attributes.getNamedItem("android:name")?.nodeValue
            if (attr != null) xmlTags.add(attr)
        }

        val expectedTags = AppLocaleManager.supportedAppLanguages.map { it.tag }
        assertEquals(expectedTags, xmlTags)
    }

    @Test
    fun allLocalizedStringsFiles_matchDefaultKeysAndPlaceholders() {
        val resDir = resolveMainResDir()
        val defaultStrings = parseStrings(File(resDir, "values/strings.xml"))
        assertTrue("Default strings.xml should not be empty", defaultStrings.isNotEmpty())

        val placeholderRegex = Regex("%\\d+\\$[dsf]")
        val localeDirs = listOf(
            "values-en",
            "values-zh",
            "values-zh-rTW",
            "values-ja",
            "values-ko",
            "values-es",
            "values-fa",
            "values-ar"
        )

        localeDirs.forEach { dir ->
            val file = File(resDir, "$dir/strings.xml")
            assertTrue("Missing $dir/strings.xml", file.exists())
            val localized = parseStrings(file)

            val missing = defaultStrings.keys - localized.keys
            val extra = localized.keys - defaultStrings.keys
            assertTrue("$dir missing keys: $missing", missing.isEmpty())
            assertTrue("$dir extra keys: $extra", extra.isEmpty())

            if (dir == "values-en") {
                assertEquals("values-en/strings.xml must stay identical to values/strings.xml", defaultStrings, localized)
            }

            defaultStrings.forEach { (key, defaultValue) ->
                val value = localized[key].orEmpty()
                assertTrue("$dir has blank value for $key", value.isNotBlank())
                val expectedPlaceholders = placeholderRegex.findAll(defaultValue).map { it.value }.toList()
                val actualPlaceholders = placeholderRegex.findAll(value).map { it.value }.toList()
                assertEquals(
                    "$dir placeholder mismatch for $key",
                    expectedPlaceholders,
                    actualPlaceholders
                )
            }
        }
    }

    @Test
    fun allDebugLocalizedStringsFiles_matchDefaultKeys() {
        val debugResDir = resolveResDir("debug")
        val defaultStrings = parseStrings(File(debugResDir, "values/strings.xml"))
        assertTrue("Debug default strings.xml should not be empty", defaultStrings.isNotEmpty())

        val localeDirs = listOf(
            "values-en",
            "values-zh",
            "values-zh-rTW",
            "values-ja",
            "values-ko",
            "values-es",
            "values-fa",
            "values-ar"
        )

        localeDirs.forEach { dir ->
            val file = File(debugResDir, "$dir/strings.xml")
            assertTrue("Missing debug $dir/strings.xml", file.exists())
            val localized = parseStrings(file)
            assertEquals("debug/$dir keys mismatch", defaultStrings.keys, localized.keys)
            localized.forEach { (key, value) ->
                assertTrue("debug/$dir has blank value for $key", value.isNotBlank())
            }
        }
    }

    private fun resolveMainResDir(): File = resolveResDir("main")

    private fun resolveResDir(sourceSet: String): File {
        val candidates = listOf(
            File("src/$sourceSet/res"),
            File("app/src/$sourceSet/res")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/$sourceSet/res from ${File(".").absolutePath}")
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val name = node.attributes.getNamedItem("name")?.nodeValue ?: continue
            map[name] = node.textContent
        }
        return map
    }
}
