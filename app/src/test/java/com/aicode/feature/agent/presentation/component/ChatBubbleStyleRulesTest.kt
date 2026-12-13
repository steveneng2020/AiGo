package com.aicode.feature.agent.presentation.component

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicode.feature.settings.data.repository.ChatBubbleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBubbleStyleRulesTest {
    private val colors = lightColorScheme(
        primaryContainer = Color(0xFFCCDDEE),
        onPrimaryContainer = Color(0xFF112233),
        surfaceVariant = Color(0xFFFFDDEE),
        onSurfaceVariant = Color(0xFF442233),
        outline = Color(0xFF775566),
        background = Color.White,
        onSurface = Color.Black
    )

    @Test
    fun fixedBrandAndPaperStylesKeepTheirPairedContrast() {
        assertEquals(Color.White, ChatBubbleStyleRules.background(ChatBubbleStyle.CLASSIC, colors))
        assertEquals(Color(0xFF95EC69), ChatBubbleStyleRules.background(ChatBubbleStyle.GREEN, colors))
        assertEquals(Color(0xFFF2F2F4), ChatBubbleStyleRules.text(ChatBubbleStyle.DARK, colors))
        assertEquals(Color(0xFF1A1A1A), ChatBubbleStyleRules.text(ChatBubbleStyle.GREEN, colors))
        assertEquals(Color.Black, ChatBubbleStyleRules.border(ChatBubbleStyle.CLASSIC, colors))
        val dark = darkColorScheme(background = Color.Black, onSurface = Color.White)
        assertEquals(dark.onSurface, ChatBubbleStyleRules.border(ChatBubbleStyle.CLASSIC, dark))
        assertEquals(Color.White, ChatBubbleStyleRules.background(ChatBubbleStyle.CLASSIC, dark))
    }

    @Test
    fun themeDerivedStylesUseTheirSemanticColorPairs() {
        assertEquals(colors.surfaceVariant, ChatBubbleStyleRules.background(ChatBubbleStyle.VALENTINE, colors))
        assertEquals(colors.onSurfaceVariant, ChatBubbleStyleRules.text(ChatBubbleStyle.VALENTINE, colors))
        assertEquals(colors.primaryContainer, ChatBubbleStyleRules.background(ChatBubbleStyle.ORIGINAL, colors))
        assertEquals(colors.onPrimaryContainer, ChatBubbleStyleRules.text(ChatBubbleStyle.ORIGINAL, colors))
        assertEquals(colors.outline, ChatBubbleStyleRules.border(ChatBubbleStyle.VALENTINE, colors))
    }

    @Test
    fun shapeAndShadowAreExclusiveStyleRules() {
        assertEquals(2.dp, ChatBubbleStyleRules.corner(ChatBubbleStyle.SQUARE))
        assertEquals(16.dp, ChatBubbleStyleRules.corner(ChatBubbleStyle.GREEN))
        assertTrue(ChatBubbleStyleRules.usesShadow(ChatBubbleStyle.SHADOW))
        assertFalse(ChatBubbleStyleRules.usesShadow(ChatBubbleStyle.CLASSIC))
        assertEquals(Color.Transparent, ChatBubbleStyleRules.border(ChatBubbleStyle.SHADOW, colors))
    }
}
