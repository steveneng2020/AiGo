package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
import com.aicode.feature.agent.domain.model.AgentAttachment
import com.aicode.feature.agent.domain.model.AgentImage
import com.aicode.feature.agent.domain.tool.ToolResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** MCP 工具结果里的一张图片；保留 MCP 协议返回的 MIME 与 base64 原文。 */
data class SelfDevMcpImageContent(
    val mimeType: String,
    val base64Data: String
)

data class SelfDevMcpContentParseResult(
    val text: String,
    val images: List<SelfDevMcpImageContent>
)

/**
 * 解析 MCP tools/call 的 content 块：
 * - text 拼接为模型可读文本；
 * - image 提取为图片列表，不再只留 `[image content]` 占位；
 * - 其它未知块沿用原有的文字占位行为。
 */
object SelfDevMcpContentParser {
    fun parse(content: JsonElement?): SelfDevMcpContentParseResult {
        val array = content as? JsonArray ?: return SelfDevMcpContentParseResult("", emptyList())
        val text = StringBuilder()
        val images = mutableListOf<SelfDevMcpImageContent>()
        for (block in array) {
            val obj = block as? JsonObject ?: continue
            when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
                "text" -> text.append((obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                "image" -> {
                    val mimeType = (obj["mimeType"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["mime_type"] as? JsonPrimitive)?.contentOrNull
                        ?: "image/png"
                    val data = (obj["data"] as? JsonPrimitive)?.contentOrNull
                    if (!data.isNullOrBlank() && mimeType.startsWith("image/", ignoreCase = true)) {
                        images += SelfDevMcpImageContent(mimeType, data)
                        text.append("[图片 ${images.size}]")
                    } else {
                        text.append("[image content]")
                    }
                }
                "resource" -> text.append("[resource content]")
                else -> (obj["text"] as? JsonPrimitive)?.contentOrNull?.let(text::append)
            }
            text.append('\n')
        }
        return SelfDevMcpContentParseResult(text.toString().trimEnd(), images)
    }
}

data class SelfDevStoredMcpImage(
    val attachment: AgentAttachment,
    val agentImage: AgentImage
)

/**
 * 受控解码并落盘 MCP 图片，限制单张与总大小，且只接受真实图片格式（按 magic 校验）。
 * 落盘目录固定在 App 私有 aicode 目录下，文件名只由清理后的服务名、时间与序号组成。
 */
object SelfDevMcpImageCodec {
    const val MAX_IMAGES = 4
    const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 24 * 1024 * 1024

    private data class ImageFormat(val mimeType: String, val extension: String)

    fun persist(
        images: List<SelfDevMcpImageContent>,
        outputDir: File,
        serverName: String,
        nowMillis: Long = System.currentTimeMillis()
    ): List<SelfDevStoredMcpImage> {
        if (images.isEmpty()) return emptyList()
        val safeServer = serverName.map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
        }.joinToString("").trim('_').ifEmpty { "mcp" }
        val result = mutableListOf<SelfDevStoredMcpImage>()
        var totalBytes = 0L
        for ((index, image) in images.take(MAX_IMAGES).withIndex()) {
            val decoded = decode(image.base64Data) ?: continue
            if (decoded.isEmpty() || decoded.size > MAX_IMAGE_BYTES) continue
            if (totalBytes + decoded.size > MAX_TOTAL_BYTES) break
            val format = detectFormat(decoded) ?: continue
            val fileName = "mcp_${safeServer}_${nowMillis}_${index + 1}.${format.extension}"
            val target = File(outputDir, fileName)
            val written = runCatching {
                outputDir.mkdirs()
                target.writeBytes(decoded)
            }.isSuccess
            if (!written) {
                target.delete()
                continue
            }
            totalBytes += decoded.size
            val containerPath = "~/.aicode/mcp-images/$fileName"
            result += SelfDevStoredMcpImage(
                attachment = AgentAttachment(
                    fileName = fileName,
                    containerPath = containerPath,
                    localPath = target.absolutePath,
                    mimeType = format.mimeType,
                    sizeBytes = decoded.size.toLong(),
                    isImage = true
                ),
                agentImage = AgentImage(
                    mimeType = format.mimeType,
                    base64Data = Base64.getEncoder().encodeToString(decoded),
                    path = containerPath
                )
            )
        }
        return result
    }

    private fun decode(raw: String): ByteArray? {
        val payload = if (raw.startsWith("data:", ignoreCase = true) && raw.contains(',')) {
            raw.substringAfter(',')
        } else {
            raw
        }
        return runCatching { Base64.getMimeDecoder().decode(payload) }.getOrNull()
    }

    private fun detectFormat(bytes: ByteArray): ImageFormat? = when {
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() ->
            ImageFormat("image/png", "png")
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
            ImageFormat("image/jpeg", "jpg")
        bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() ->
            ImageFormat("image/gif", "gif")
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() ->
            ImageFormat("image/webp", "webp")
        else -> null
    }
}

/** 把 MCP 图片结果组装成既有工具消息附件结构，复用工具卡片渲染与持久化。 */
object SelfDevMcpResultBuilder {
    fun success(text: String, stored: List<SelfDevStoredMcpImage>): ToolResult.Success {
        val files = stored.map { item ->
            JsonObject(
                mapOf(
                    "path" to JsonPrimitive(item.attachment.containerPath),
                    "local_path" to JsonPrimitive(item.attachment.localPath),
                    "name" to JsonPrimitive(item.attachment.fileName),
                    "mime_type" to JsonPrimitive(item.attachment.mimeType),
                    "size_bytes" to JsonPrimitive(item.attachment.sizeBytes),
                    "is_image" to JsonPrimitive(true)
                )
            )
        }
        val data = mapOf(
            "content" to JsonPrimitive(text),
            "image_count" to JsonPrimitive(stored.size),
            "files" to JsonArray(files),
            "usage" to JsonNull
        )
        return ToolResult.Success(JsonObject(data), images = stored.map { it.agentImage })
    }
}

@Singleton
class SelfDevMcpImageStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val outputDir: File
        get() = File(File(context.filesDir, "aicode"), "mcp-images")

    fun persist(serverName: String, images: List<SelfDevMcpImageContent>): List<SelfDevStoredMcpImage> =
        SelfDevMcpImageCodec.persist(images, outputDir, serverName)
}
