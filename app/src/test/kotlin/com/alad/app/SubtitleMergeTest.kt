package com.alad.app

import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.ui.theme.cinemaSourceFontSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleMergeTest {

    @Test
    fun cjkChunksConcatenateWithoutExtraSpaces() {
        var text = ""
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "你好", isNewTurn = true)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "，欢迎", isNewTurn = false)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "使用", isNewTurn = false)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "实时同传。", isNewTurn = false)
        assertEquals("你好，欢迎使用实时同传。", text)
    }

    @Test
    fun englishTokensPreserveLeadingSpacesAndSubwords() {
        var text = ""
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "Hello", isNewTurn = true)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, " trans", isNewTurn = false)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "lation", isNewTurn = false)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, " world!", isNewTurn = false)
        assertEquals("Hello translation world!", text)
    }

    @Test
    fun cumulativeServerUpdatesAreDeduplicated() {
        var text = ""
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "Good morning", isNewTurn = true)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "Good morning everyone", isNewTurn = false)
        assertEquals("Good morning everyone", text)
    }

    @Test
    fun longCjkSubtitleStaysCompactUnderVisualWidthBudget() {
        val stream = listOf(
            "也就是三代前，对吧？",
            "这让那个大模型现在很困惑，然后你还有所有这些评论，它们都在不断增加上下文和困惑。",
            "所以唯一的评论我们现在保留的是，我们基本上删除了所有细微差别，只说你只允许在评论中说它链接一个URL。",
            "因为这样我们就假设它是一个上游依赖。对吧？就像外部的，你知道的，我不知道。"
        )
        var merged = ""
        stream.forEachIndexed { idx, chunk ->
            merged = DubbingSessionRepository.mergeSubtitleDelta(merged, chunk, isNewTurn = idx == 0)
        }

        val width = DubbingSessionRepository.visualWidth(merged)
        assertTrue("Expected compact visual width <= 150, got $width ($merged)", width <= 150f)
        assertTrue("Expected <= 70 CJK chars (compact ~3-4 lines), got ${merged.length}", merged.length <= 70)
        assertFalse("Oldest sentence should have scrolled out", merged.contains("也就是三代前"))
        assertTrue("Latest tail should be preserved", merged.endsWith("我不知道。"))
    }

    @Test
    fun bilingualEnglishAndChineseStayAlignedInTime() {
        val enChunks = listOf(
            "So like three generations ago, right? ",
            "That makes the LLM really confused, and then you have all these comments adding context and confusion. ",
            "So the only comment we keep now is basically we removed all nuance and only allow linking a URL. ",
            "Because then we assume that it's like an upstream dependency, right? I don't know."
        )
        val zhChunks = listOf(
            "也就是三代前，对吧？",
            "这让那个大模型现在很困惑，然后你还有所有这些评论在不断增加上下文和困惑。",
            "所以我们现在唯一保留的评论就是删掉所有细节，只允许链接一个URL。",
            "因为这样我们就假设它是一个上游依赖，对吧？我不知道。"
        )

        var en = ""
        var zh = ""
        for (i in enChunks.indices) {
            en = DubbingSessionRepository.mergeSubtitleDelta(en, enChunks[i], isNewTurn = i == 0)
            zh = DubbingSessionRepository.mergeSubtitleDelta(zh, zhChunks[i], isNewTurn = i == 0)
        }

        // Both streams must drop the oldest sentence and keep the latest aligned sentence
        assertFalse("English oldest sentence should be trimmed", en.contains("three generations ago"))
        assertFalse("Chinese oldest sentence should also be trimmed", zh.contains("也就是三代前"))
        assertTrue("English latest tail preserved", en.contains("upstream dependency"))
        assertTrue("Chinese latest tail preserved", zh.contains("上游依赖"))
    }

    @Test
    fun mixedCjkAndTechTermsDoNotSplitOrAddFakeSpaces() {
        var text = ""
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "一个有趣的问题也是", isNewTurn = true)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "CI成本，", isNewTurn = false)
        text = DubbingSessionRepository.mergeSubtitleDelta(text, "因为所有pull requests都在运行。", isNewTurn = false)
        assertEquals("一个有趣的问题也是CI成本，因为所有pull requests都在运行。", text)
    }

    @Test
    fun foregroundFlagTogglesCleanly() {
        DubbingSessionRepository.setAppInForeground(true)
        assertTrue(DubbingSessionRepository.isAppInForeground.value)
        DubbingSessionRepository.setAppInForeground(false)
        assertFalse(DubbingSessionRepository.isAppInForeground.value)
    }

    @Test
    fun subtitleDefaultsToClickThroughLockedAndSourceFontIsBounded() {
        assertTrue(DubbingSessionRepository.isSubtitleLocked.value)
        assertEquals(12.5f, cinemaSourceFontSp(15f), 0.01f)
        assertEquals(10f, cinemaSourceFontSp(11f), 0.01f)
    }
}
