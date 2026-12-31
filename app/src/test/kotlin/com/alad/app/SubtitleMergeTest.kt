package com.alad.app

import com.alad.app.data.repository.DubbingSessionRepository
import org.junit.Assert.assertEquals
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
    fun longCjkSubtitleTruncatesCleanly() {
        val longChunk = "这是一段很长的中文同传字幕测试内容，用于验证超过最大字符数限制后是否能够按照标点或长度平滑截断，不会越界或插入多余空格。" +
            "继续追加第二句测试文本，确保总长度超过一百八十个字符后仍然只保留最新的一段可读字幕，并且没有任何异常空格出现。" +
            "第三句继续测试截断边界，确保字幕窗口始终保持整洁美观。"
        val merged = DubbingSessionRepository.mergeSubtitleDelta("", longChunk, isNewTurn = true)
        assertTrue("Expected length <= 180, got ${merged.length}", merged.length <= 180)
        assertTrue("Expected tail preserved", merged.endsWith("整洁美观。"))
    }
}
