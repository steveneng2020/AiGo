package com.aicode.feature.settings.data.remote

import android.content.Context
import com.aicode.core.net.GitHubMirrorLookup
import com.aicode.feature.settings.data.local.CustomModelMetadataStore
import com.aicode.feature.agent.domain.provider.Modality
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelModalityEndpointTest {

    // ---- supported_endpoint_types 解析 ----

    @Test
    fun fromRaw_knownPaths() {
        assertEquals(EndpointType.CHAT_COMPLETIONS, EndpointType.fromRaw("chat/completions"))
        assertEquals(EndpointType.RESPONSES, EndpointType.fromRaw("responses"))
        assertEquals(EndpointType.IMAGES_GENERATIONS, EndpointType.fromRaw("images/generations"))
        assertEquals(EndpointType.VIDEOS, EndpointType.fromRaw("videos"))
        assertEquals(EndpointType.AUDIO_SPEECH, EndpointType.fromRaw("audio/speech"))
        assertEquals(EndpointType.AUDIO_TRANSCRIPTIONS, EndpointType.fromRaw("audio/transcriptions"))
    }

    @Test
    fun fromRaw_normalizesPrefixCaseAndAliases() {
        assertEquals(EndpointType.CHAT_COMPLETIONS, EndpointType.fromRaw("/v1/Chat/Completions"))
        assertEquals(EndpointType.RESPONSES, EndpointType.fromRaw("v1/responses"))
        assertEquals(EndpointType.IMAGES_GENERATIONS, EndpointType.fromRaw("image"))
        assertEquals(EndpointType.VIDEOS, EndpointType.fromRaw("video/generations"))
        assertEquals(EndpointType.AUDIO_SPEECH, EndpointType.fromRaw("tts"))
        assertEquals(EndpointType.AUDIO_TRANSCRIPTIONS, EndpointType.fromRaw("stt"))
    }

    @Test
    fun fromRaw_unknownReturnsNull() {
        assertNull(EndpointType.fromRaw("embeddings"))
        assertNull(EndpointType.fromRaw(""))
    }

    @Test
    fun parseDeclared_dropsUnknownAndDedupes() {
        assertEquals(
            listOf(EndpointType.CHAT_COMPLETIONS, EndpointType.RESPONSES),
            parseDeclaredEndpoints(listOf("chat/completions", "unknown-endpoint", "responses", "chat/completions"))
        )
        assertEquals(emptyList<EndpointType>(), parseDeclaredEndpoints(listOf("bogus")))
    }

    // ---- 声明优先 ----

    @Test
    fun declaredOverridesInferredModality() {
        // gpt-4o 按名字推断为 chat，声明了其它模态端点时以声明为准
        assertEquals(Modality.IMAGE, resolveModality("gpt-4o", listOf(EndpointType.IMAGES_GENERATIONS)))
        assertEquals(Modality.VIDEO, resolveModality("gpt-4o", listOf(EndpointType.VIDEOS)))
        assertEquals(Modality.AUDIO, resolveModality("gpt-4o", listOf(EndpointType.AUDIO_SPEECH)))
    }

    @Test
    fun declaredChatWinsOverOtherModalities() {
        assertEquals(
            Modality.CHAT,
            resolveModality("some-model", listOf(EndpointType.IMAGES_GENERATIONS, EndpointType.CHAT_COMPLETIONS))
        )
    }

    @Test
    fun declaredEndpointWinsOverModalityDefault() {
        assertEquals(
            EndpointType.RESPONSES,
            resolveEndpoint("gpt-4o", Modality.CHAT, listOf(EndpointType.RESPONSES))
        )
        assertEquals(
            EndpointType.AUDIO_TRANSCRIPTIONS,
            resolveEndpoint("tts-1", Modality.AUDIO, listOf(EndpointType.AUDIO_TRANSCRIPTIONS))
        )
    }

    @Test
    fun declaredMismatchModality_fallsBackToDefault() {
        // 声明只有 images，但调用方指定 CHAT 模态：回退 chat/completions
        assertEquals(
            EndpointType.CHAT_COMPLETIONS,
            resolveEndpoint("gpt-4o", Modality.CHAT, listOf(EndpointType.IMAGES_GENERATIONS))
        )
    }

    // ---- 缺失声明：按模型 id 推断 ----

    @Test
    fun inferModality_chatByDefault() {
        assertEquals(Modality.CHAT, inferModality("gpt-4o"))
        assertEquals(Modality.CHAT, inferModality("claude-sonnet-4-5"))
        assertEquals(Modality.CHAT, inferModality("deepseek-chat"))
        assertEquals(Modality.CHAT, resolveModality("glm-4.6", null))
        assertEquals(Modality.CHAT, resolveModality("glm-4.6", emptyList()))
    }

    @Test
    fun inferModality_image() {
        assertEquals(Modality.IMAGE, inferModality("gpt-image-1"))
        assertEquals(Modality.IMAGE, inferModality("dall-e-3"))
        assertEquals(Modality.IMAGE, inferModality("gemini-2.5-flash-image"))
        assertEquals(Modality.IMAGE, inferModality("nano-banana"))
        assertEquals(Modality.IMAGE, inferModality("flux-1.1-pro"))
        assertEquals(Modality.IMAGE, inferModality("imagen-4.0-generate"))
        assertEquals(Modality.IMAGE, inferModality("black-forest-labs/flux-1.1-pro"))
    }

    @Test
    fun inferModality_video() {
        assertEquals(Modality.VIDEO, inferModality("sora-2"))
        assertEquals(Modality.VIDEO, inferModality("sora-2-pro"))
        assertEquals(Modality.VIDEO, inferModality("veo-3.1-fast"))
        assertEquals(Modality.VIDEO, inferModality("kling-v2-master"))
        assertEquals(Modality.VIDEO, inferModality("cogvideox-5b"))
        assertEquals(Modality.VIDEO, inferModality("wan2.2-t2v-plus"))
        assertEquals(Modality.VIDEO, inferModality("openai/sora-2"))
    }

    @Test
    fun inferModality_audio() {
        assertEquals(Modality.AUDIO, inferModality("whisper-1"))
        assertEquals(Modality.AUDIO, inferModality("gpt-4o-transcribe"))
        assertEquals(Modality.AUDIO, inferModality("tts-1-hd"))
        assertEquals(Modality.AUDIO, inferModality("gpt-4o-mini-tts"))
        assertEquals(Modality.AUDIO, inferModality("gpt-4o-audio-preview"))
        assertEquals(Modality.AUDIO, inferModality("cosyvoice-v2"))
    }

    @Test
    fun inferModality_modelsPrefixAndCase() {
        assertEquals(Modality.IMAGE, inferModality("models/gemini-2.5-flash-image"))
        assertEquals(Modality.VIDEO, inferModality("SORA-2"))
    }

    // ---- 各模态默认端点映射 ----

    @Test
    fun endpointDefaults_perModality() {
        assertEquals(EndpointType.CHAT_COMPLETIONS, resolveEndpoint("gpt-4o", Modality.CHAT, null))
        assertEquals(EndpointType.IMAGES_GENERATIONS, resolveEndpoint("gpt-image-1", Modality.IMAGE, null))
        assertEquals(EndpointType.VIDEOS, resolveEndpoint("sora-2", Modality.VIDEO, null))
        assertEquals(EndpointType.AUDIO_SPEECH, resolveEndpoint("tts-1", Modality.AUDIO, null))
        assertEquals(EndpointType.AUDIO_TRANSCRIPTIONS, resolveEndpoint("whisper-1", Modality.AUDIO, null))
    }

    // ---- 实例注册链路：fetchModels 注册声明 → modalityOf/endpointFor 查询 ----

    private fun newService(): ModelMetadataService {
        val context = mockk<Context>(relaxed = true)
        return ModelMetadataService(
            context,
            CustomModelMetadataStore(context),
            object : GitHubMirrorLookup { override val mirror = flowOf("") }
        )
    }

    @Test
    fun registeredDeclaration_overridesInference() {
        val service = newService()
        service.registerDeclaredEndpoints(mapOf("my-relay-model" to listOf("images/generations")))
        assertEquals(Modality.IMAGE, service.modalityOf("my-relay-model"))
        assertEquals(EndpointType.IMAGES_GENERATIONS, service.endpointFor("my-relay-model", Modality.IMAGE))
    }

    @Test
    fun registeredDeclaration_normalizesCaseAndModelsPrefix() {
        val service = newService()
        service.registerDeclaredEndpoints(mapOf("models/My-Model" to listOf("responses")))
        assertEquals(Modality.CHAT, service.modalityOf("my-model"))
        assertEquals(EndpointType.RESPONSES, service.endpointFor("MY-MODEL", Modality.CHAT))
    }

    @Test
    fun unknownDeclaration_fallsBackToInference() {
        val service = newService()
        service.registerDeclaredEndpoints(mapOf("sora-2" to listOf("not-a-real-endpoint")))
        assertEquals(Modality.VIDEO, service.modalityOf("sora-2"))
        assertEquals(EndpointType.VIDEOS, service.endpointFor("sora-2", Modality.VIDEO))
    }

    @Test
    fun noDeclaration_infersFromId() {
        val service = newService()
        assertEquals(Modality.IMAGE, service.modalityOf("gpt-image-1"))
        assertEquals(EndpointType.IMAGES_GENERATIONS, service.endpointFor("gpt-image-1", Modality.IMAGE))
        assertEquals(Modality.CHAT, service.modalityOf("gpt-4o"))
        assertEquals(EndpointType.CHAT_COMPLETIONS, service.endpointFor("gpt-4o", Modality.CHAT))
    }
}