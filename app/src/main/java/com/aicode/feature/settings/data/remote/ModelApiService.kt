package com.aicode.feature.settings.data.remote

import android.content.Context
import com.aicode.R
import com.aicode.core.util.toUserMessage
import com.aicode.feature.agent.domain.provider.joinUrl
import com.aicode.feature.agent.domain.provider.Modality
import com.aicode.feature.agent.domain.provider.model.ModelTestResult
import com.aicode.feature.agent.domain.provider.model.ProviderType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/** 网络类失败重试前的退避时长：跨过 libcore 解析失败缓存的有效期，否则重试必然复现同一失败。 */
private const val NETWORK_RETRY_BACKOFF_MS = 3_000L

/** 拉取模型列表的结果，包含解析出的模型列表及完整的调试信息。 */
data class FetchModelsResult(
    val models: List<String>,
    val debugInfo: ModelTestResult
)

/** 拉取模型异常，附带调试信息。 */
class FetchModelsException(
    override val message: String,
    val debugInfo: ModelTestResult?
) : RuntimeException(message)

/**
 * 直接通过 OkHttp 调用提供商的 REST 接口来拉取模型列表与测试连通性，
 * 复用全局 OkHttpClient，独立于聊天用的 Retrofit 适配器。
 */
@Singleton
class ModelApiService @Inject constructor(
    private val client: OkHttpClient,
    @param:ApplicationContext private val context: Context,
    private val modelMetadataService: ModelMetadataService
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 拉取提供商可用模型列表（OpenAI 兼容 / Anthropic 均为 GET /v1/models，Gemini 为 GET /v1beta/models）。 */
    suspend fun fetchModels(
        baseUrl: String,
        apiKey: String,
        type: ProviderType,
        useFullUrl: Boolean = false,
        customHeaders: Map<String, String> = emptyMap()
    ): Result<FetchModelsResult> = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        var capturedUrl = ""
        var capturedHeaders: Map<String, String> = emptyMap()
        runCatching {
            if (apiKey.isBlank()) error(context.getString(R.string.provider_api_key_required))

            val modelsPath = if (type == ProviderType.GEMINI) "v1beta/models" else "v1/models"
            val url = if (useFullUrl) baseUrl else joinUrl(baseUrl, modelsPath)
            capturedUrl = url
            val request = Request.Builder()
                .url(url)
                .applyAuth(apiKey, type)
                .applyCustomHeaders(customHeaders)
                .get()
                .build()

            val reqHeadersMap = request.headers.names().associateWith { name ->
                val raw = request.header(name).orEmpty()
                if (name.equals("Authorization", ignoreCase = true) || name.equals("x-api-key", ignoreCase = true)) {
                    if (raw.length > 12) raw.take(7) + "..." + raw.takeLast(4) else "***"
                } else {
                    raw
                }
            }
            capturedHeaders = reqHeadersMap

            client.newCall(request).execute().use { response ->
                val latency = (System.nanoTime() - start) / 1_000_000
                val body = response.body?.string().orEmpty()
                val respHeadersMap = response.headers.names().associateWith { response.header(it).orEmpty() }

                if (!response.isSuccessful) {
                    val debug = ModelTestResult(
                        success = false,
                        latencyMs = latency,
                        message = "HTTP ${response.code}: ${body.take(160)}",
                        requestUrl = url,
                        requestHeaders = reqHeadersMap,
                        requestBody = "",
                        responseCode = response.code,
                        responseHeaders = respHeadersMap,
                        responseBody = body,
                        errorDetail = body
                    )
                    throw FetchModelsException("HTTP ${response.code}: ${body.take(200)}", debug)
                }

                val jsonObj = json.parseToJsonElement(body).jsonObject
                val data = if (type == ProviderType.GEMINI) {
                    jsonObj["models"]?.jsonArray
                } else {
                    jsonObj["data"]?.jsonArray
                } ?: run {
                    val debug = ModelTestResult(
                        success = false,
                        latencyMs = latency,
                        message = context.getString(R.string.provider_fetch_missing_fields),
                        requestUrl = url,
                        requestHeaders = reqHeadersMap,
                        requestBody = "",
                        responseCode = response.code,
                        responseHeaders = respHeadersMap,
                        responseBody = body,
                        errorDetail = context.getString(R.string.provider_fetch_missing_fields_detail, body)
                    )
                    throw FetchModelsException(context.getString(R.string.provider_fetch_missing_fields), debug)
                }

                val declaredEndpoints = mutableMapOf<String, List<String>>()
                val modelList = data.mapNotNull {
                        val obj = it.jsonObject
                        val id = obj[if (type == ProviderType.GEMINI) "name" else "id"]?.jsonPrimitive?.contentOrNull
                            ?: return@mapNotNull null
                        // 声明字段缺失或畸形不应影响拉取列表本身，故单独 runCatching。
                        runCatching {
                            obj["supported_endpoint_types"]?.jsonArray?.mapNotNull { entry -> entry.jsonPrimitive.contentOrNull }
                        }.getOrNull()?.takeIf { types -> types.isNotEmpty() }?.let { types -> declaredEndpoints[id] = types }
                        id
                    }
                    .map { if (type == ProviderType.GEMINI) it.removePrefix("models/") else it }
                    .filter { it.isNotBlank() }
                    .sorted()
                if (declaredEndpoints.isNotEmpty()) modelMetadataService.registerDeclaredEndpoints(declaredEndpoints)

                val debug = ModelTestResult(
                    success = true,
                    latencyMs = latency,
                    message = context.getString(R.string.provider_fetch_success, modelList.size, latency),
                    requestUrl = url,
                    requestHeaders = reqHeadersMap,
                    requestBody = "",
                    responseCode = response.code,
                    responseHeaders = respHeadersMap,
                    responseBody = body
                )
                FetchModelsResult(modelList, debug)
            }
        }.recoverCatching { e ->
            if (e is FetchModelsException) {
                throw e
            }
            val latency = (System.nanoTime() - start) / 1_000_000
            val fallback = context.getString(R.string.settings_models_fetch_failed)
            val debug = ModelTestResult(
                success = false,
                latencyMs = latency,
                message = e.message ?: fallback,
                requestUrl = capturedUrl,
                requestHeaders = capturedHeaders,
                errorDetail = e.stackTraceToString()
            )
            throw FetchModelsException(e.message ?: fallback, debug)
        }
    }

    /** 发送一条极短请求验证 Key + 模型 + 端点是否可用，返回耗时。[modality] 为空时按模型声明/推断自动选择端点。 */
    suspend fun testModel(
        baseUrl: String,
        apiKey: String,
        type: ProviderType,
        useFullUrl: Boolean,
        useResponseApi: Boolean,
        model: String,
        customHeaders: Map<String, String> = emptyMap(),
        modality: Modality? = null
    ): ModelTestResult {
        val first = testModelAttempt(baseUrl, apiKey, type, useFullUrl, useResponseApi, model, customHeaders, modality)
        if (!first.failure.isRetryableNetworkFailure()) return first.result
        // libcore 会缓存解析失败（约 2 秒），立即重试只会命中原样失败，故先退避再试一次
        delay(NETWORK_RETRY_BACKOFF_MS)
        return testModelAttempt(baseUrl, apiKey, type, useFullUrl, useResponseApi, model, customHeaders, modality).result
    }

    private suspend fun testModelAttempt(
        baseUrl: String,
        apiKey: String,
        type: ProviderType,
        useFullUrl: Boolean,
        useResponseApi: Boolean,
        model: String,
        customHeaders: Map<String, String>,
        modality: Modality?
    ): TestAttempt = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        var capturedUrl = ""
        var capturedHeaders: Map<String, String> = emptyMap()
        var capturedBody = ""
        val effectiveModality = modality ?: modelMetadataService.modalityOf(model)
        val endpoint = modelMetadataService.endpointFor(model, effectiveModality)
        val modalityLabel = effectiveModality.name.lowercase()
        var endpointLabel = ""
        // 追加在结果文案末尾：失败行 UI 只提取 HTTP 码，末尾追加不影响既有展示。
        fun String.withEndpointTag(): String =
            if (endpointLabel.isBlank()) this else "$this · $endpointLabel ($modalityLabel)"
        try {
            if (apiKey.isBlank()) error(context.getString(R.string.provider_api_key_required))

            val (url, requestBody, payload) = when (type) {
                ProviderType.ANTHROPIC -> {
                    val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1/messages")
                    endpointLabel = "messages"
                    val body = """{"model":${model.jsonStr()},"max_tokens":1,"stream":true,"messages":[{"role":"user","content":"hi"}]}"""
                    Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                }
                ProviderType.GEMINI -> {
                    // Interactions 的请求体是 `input`（step 序列或纯字符串），必须同时切到
                    // v1beta/interactions 端点；仍打到 generateContent 会被以缺 `contents` 拒绝。
                    // 图像模态（Nano Banana 系）只支持 Interactions，无论开关是否开启都强制切。
                    if (useResponseApi || effectiveModality == Modality.IMAGE) {
                        val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1beta/interactions")
                        endpointLabel = "interactions"
                        val body = """{"model":${model.jsonStr()},"input":"hi","store":false,"stream":true}"""
                        Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                    } else {
                        val u = if (useFullUrl) {
                            baseUrl
                        } else {
                            val path = if (baseUrl.trimEnd('/').endsWith(model)) {
                                baseUrl.trimEnd('/') + ":generateContent"
                            } else {
                                joinUrl(baseUrl, "v1beta/models/$model:generateContent")
                            }
                            path
                        }
                        endpointLabel = "generateContent"
                        val body = """{"contents":[{"role":"user","parts":[{"text":"hi"}]}]}"""
                        Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                    }
                }
                else -> when (effectiveModality) {
                    Modality.IMAGE -> {
                        val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1/images/generations")
                        endpointLabel = endpoint.path
                        val body = """{"model":${model.jsonStr()},"prompt":"hi","n":1}"""
                        Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                    }
                    Modality.VIDEO -> {
                        val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1/videos")
                        endpointLabel = endpoint.path
                        val body = """{"model":${model.jsonStr()},"prompt":"hi"}"""
                        Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                    }
                    Modality.AUDIO -> {
                        if (endpoint == EndpointType.AUDIO_TRANSCRIPTIONS) {
                            // transcriptions 只收 multipart 音频文件，JSON 体必然 400；用 0.1 秒静音 WAV 探活。
                            val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1/audio/transcriptions")
                            endpointLabel = endpoint.path
                            val wav = silentTestWav()
                            val multipart = MultipartBody.Builder()
                                .setType(MultipartBody.FORM)
                                .addFormDataPart("model", model)
                                .addFormDataPart("file", "test.wav", wav.toRequestBody("audio/wav".toMediaType()))
                                .build()
                            Triple(u, multipart, "multipart/form-data: model=$model, file=test.wav (${wav.size} bytes)")
                        } else {
                            val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, "v1/audio/speech")
                            endpointLabel = endpoint.path
                            val body = """{"model":${model.jsonStr()},"input":"hi","voice":"alloy"}"""
                            Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                        }
                    }
                    Modality.CHAT -> {
                        // Responses API 的请求体是 `input` 格式，必须同时切到 v1/responses 端点；
                        // 仍打到 chat/completions 会被服务端以「missing field `messages`」拒绝。
                        // 模型声明只支持 responses 时即使开关关闭也强制切。
                        val useResponses = useResponseApi || endpoint == EndpointType.RESPONSES
                        val path = if (useResponses) "v1/responses" else "v1/chat/completions"
                        val u = if (useFullUrl) baseUrl else joinUrl(baseUrl, path)
                        endpointLabel = if (useResponses) "responses" else "chat/completions"
                        val body = if (useResponses) {
                            """{"model":${model.jsonStr()},"input":[{"role":"user","content":"hi"}],"stream":true}"""
                        } else {
                            """{"model":${model.jsonStr()},"max_completion_tokens":1,"stream":true,"messages":[{"role":"user","content":"hi"}]}"""
                        }
                        Triple(u, body.toRequestBody("application/json".toMediaType()), body)
                    }
                }
            }

            val request = Request.Builder()
                .url(url)
                .applyAuth(apiKey, type)
                .applyCustomHeaders(customHeaders)
                .post(requestBody)
                .build()
            capturedUrl = url
            capturedBody = payload

            val reqHeadersMap = request.headers.names().associateWith { name ->
                val raw = request.header(name).orEmpty()
                if (name.equals("Authorization", ignoreCase = true) || name.equals("x-api-key", ignoreCase = true)) {
                    if (raw.length > 12) raw.take(7) + "..." + raw.takeLast(4) else "***"
                } else {
                    raw
                }
            }
            capturedHeaders = reqHeadersMap

            client.newCall(request).execute().use { response ->
                val latency = (System.nanoTime() - start) / 1_000_000
                val body = response.body?.string().orEmpty()
                val respHeadersMap = response.headers.names().associateWith { response.header(it).orEmpty() }

                if (response.isSuccessful) {
                    TestAttempt(ModelTestResult(
                        success = true,
                        latencyMs = latency,
                        message = context.getString(R.string.provider_test_success, latency).withEndpointTag(),
                        requestUrl = url,
                        requestHeaders = reqHeadersMap,
                        requestBody = payload,
                        responseCode = response.code,
                        responseHeaders = respHeadersMap,
                        responseBody = body
                    ))
                } else {
                    val retryAfter = response.header("Retry-After")?.takeIf { it.isNotBlank() }
                    val rateLimitHint = if (response.code == 429) {
                        if (retryAfter != null) " · 限流，Retry-After: $retryAfter" else " · 限流"
                    } else {
                        ""
                    }
                    TestAttempt(ModelTestResult(
                        success = false,
                        latencyMs = latency,
                        message = ("HTTP ${response.code}: ${body.take(160)}" + rateLimitHint).withEndpointTag(),
                        requestUrl = url,
                        requestHeaders = reqHeadersMap,
                        requestBody = payload,
                        responseCode = response.code,
                        responseHeaders = respHeadersMap,
                        responseBody = body,
                        errorDetail = body
                    ))
                }
            }
        } catch (e: Exception) {
            val latency = (System.nanoTime() - start) / 1_000_000
            TestAttempt(
                result = ModelTestResult(
                    success = false,
                    latencyMs = latency,
                    message = e.toUserMessage(context).withEndpointTag(),
                    requestUrl = capturedUrl,
                    requestHeaders = capturedHeaders,
                    requestBody = capturedBody,
                    errorDetail = e.stackTraceToString()
                ),
                failure = e
            )
        }
    }

    private fun Throwable?.isRetryableNetworkFailure(): Boolean =
        this is java.net.UnknownHostException ||
            this is java.net.ConnectException ||
            this is java.net.SocketTimeoutException

    private data class TestAttempt(val result: ModelTestResult, val failure: Throwable? = null)

    private fun Request.Builder.applyAuth(apiKey: String, type: ProviderType): Request.Builder =
        when (type) {
            ProviderType.ANTHROPIC -> this
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
            ProviderType.GEMINI -> this
                .header("x-goog-api-key", apiKey)
            else -> this.header("Authorization", "Bearer $apiKey")
        }

    private fun Request.Builder.applyCustomHeaders(customHeaders: Map<String, String>): Request.Builder =
        this.apply { customHeaders.forEach { (name, value) -> if (name.isNotBlank()) header(name, value) } }

    /** 0.1 秒静音 WAV（PCM 16-bit 单声道 8kHz）：transcriptions 端点的最小合法音频输入。 */
    private fun silentTestWav(): ByteArray {
        val sampleRate = 8000
        val dataSize = sampleRate / 10 * 2
        val buffer = java.nio.ByteBuffer.allocate(44 + dataSize).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(1)
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 2)
        buffer.putShort(2)
        buffer.putShort(16)
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        return buffer.array()
    }

    /** 转成安全的 JSON 字符串字面量（含引号、正确转义）。 */
    private fun String.jsonStr(): String = JsonPrimitive(this).toString()
}
