package com.alad.app

import com.alad.app.data.repository.UserPreferencesRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleStylePolicyTest {

    @Test
    fun isDefaultSubtitleStyle_matchesExactDefaultsAndFloatJitter() {
        assertTrue(
            UserPreferencesRepository.isDefaultSubtitleStyle(
                fontSize = UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE,
                bgAlpha = UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA,
                widthDp = UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP
            )
        )
        assertTrue(
            UserPreferencesRepository.isDefaultSubtitleStyle(
                fontSize = 15.01f,
                bgAlpha = 0.681f,
                widthDp = 330
            )
        )
    }

    @Test
    fun isDefaultSubtitleStyle_detectsDeviationOnAnyDimension() {
        assertFalse(
            UserPreferencesRepository.isDefaultSubtitleStyle(
                fontSize = 16f,
                bgAlpha = UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA,
                widthDp = UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP
            )
        )
        assertFalse(
            UserPreferencesRepository.isDefaultSubtitleStyle(
                fontSize = UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE,
                bgAlpha = 0f,
                widthDp = UserPreferencesRepository.DEFAULT_SUBTITLE_WIDTH_DP
            )
        )
        assertFalse(
            UserPreferencesRepository.isDefaultSubtitleStyle(
                fontSize = UserPreferencesRepository.DEFAULT_SUBTITLE_FONT_SIZE,
                bgAlpha = UserPreferencesRepository.DEFAULT_SUBTITLE_BG_ALPHA,
                widthDp = 340
            )
        )
    }
}
