package com.aicode.feature.agent.presentation.component

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfDevVoiceInputTest {

    @Test
    fun joinKeepsChineseAdjacentWithoutInsertingSpaces() {
        assertEquals("你好世界", SelfDevVoiceTextPolicy.join("你好", "世界"))
        assertEquals("版本2", SelfDevVoiceTextPolicy.join("版本", "2"))
    }

    @Test
    fun joinAddsOneSpaceOnlyBetweenAsciiWordCharacters() {
        assertEquals("hello world", SelfDevVoiceTextPolicy.join("hello", "world"))
        assertEquals("hello world", SelfDevVoiceTextPolicy.join("hello ", "world"))
        assertEquals("123 456", SelfDevVoiceTextPolicy.join("123", "456"))
        assertEquals("hello，world", SelfDevVoiceTextPolicy.join("hello", "，world"))
    }

    @Test
    fun joinHandlesEmptyInputsAndTrimsRecognizedText() {
        assertEquals("你好", SelfDevVoiceTextPolicy.join("", "你好"))
        assertEquals("abc def", SelfDevVoiceTextPolicy.join("abc", "  def  "))
        assertEquals("原有文本  ", SelfDevVoiceTextPolicy.join("原有文本  ", ""))
        assertEquals("原有文本  ", SelfDevVoiceTextPolicy.join("原有文本  ", "   "))
    }

    @Test
    fun mapErrorGroupsNoSpeechAndNetworkFailures() {
        assertEquals(SelfDevVoiceError.NO_SPEECH, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(SelfDevVoiceError.NO_SPEECH, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SelfDevVoiceError.NETWORK, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(SelfDevVoiceError.NETWORK, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT))
        assertEquals(SelfDevVoiceError.NETWORK, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_SERVER))
    }

    @Test
    fun mapErrorHandlesPermissionAudioAndUnknownCodes() {
        assertEquals(SelfDevVoiceError.ENGINE_PERMISSION, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(SelfDevVoiceError.AUDIO, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(SelfDevVoiceError.GENERIC, SelfDevVoiceInputManager.mapError(SpeechRecognizer.ERROR_CLIENT))
        assertEquals(SelfDevVoiceError.GENERIC, SelfDevVoiceInputManager.mapError(999))
    }
}
