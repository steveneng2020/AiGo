package com.aicode.feature.agent.domain.mcp.selfdev

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class SelfDevMcpImageSupportTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val pngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01, 0x02
    )
    private val pngBase64 = Base64.getEncoder().encodeToString(pngBytes)

    @Test
    fun parserExtractsTextAndImageWithoutPlaceholderOnly() {
        val content = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", "截图如下")
            })
            add(buildJsonObject {
                put("type", "image")
                put("mimeType", "image/png")
                put("data", pngBase64)
            })
        }
        val parsed = SelfDevMcpContentParser.parse(content)
        assertEquals("截图如下\n[图片 1]", parsed.text)
        assertEquals(1, parsed.images.size)
        assertEquals("image/png", parsed.images.single().mimeType)
    }

    @Test
    fun parserIgnoresNonImageOrEmptyImageData() {
        val parsed = SelfDevMcpContentParser.parse(
            buildJsonArray {
                add(buildJsonObject {
                    put("type", "image")
                    put("mimeType", "text/plain")
                    put("data", pngBase64)
                })
                add(buildJsonObject {
                    put("type", "image")
                    put("mimeType", "image/png")
                    put("data", "")
                })
            }
        )
        assertTrue(parsed.images.isEmpty())
        assertEquals("[image content]\n[image content]", parsed.text)
    }

    @Test
    fun codecWritesValidPngAndBuildsAttachment() {
        val dir = temp.newFolder("mcp-images")
        val stored = SelfDevMcpImageCodec.persist(
            listOf(SelfDevMcpImageContent("image/png", pngBase64)),
            dir,
            "my server/1",
            nowMillis = 1234
        )
        val item = stored.single()
        assertEquals("mcp_my_server_1_1234_1.png", item.attachment.fileName)
        assertEquals("image/png", item.attachment.mimeType)
        assertEquals(pngBytes.size.toLong(), item.attachment.sizeBytes)
        assertTrue(item.attachment.isImage)
        assertTrue(File(item.attachment.localPath).isFile)
        assertEquals("~/.aicode/mcp-images/mcp_my_server_1_1234_1.png", item.attachment.containerPath)
        assertEquals("image/png", item.agentImage.mimeType)
    }

    @Test
    fun codecSkipsInvalidBase64AndNonImageBytes() {
        val dir = temp.newFolder("mcp-images")
        val stored = SelfDevMcpImageCodec.persist(
            listOf(
                SelfDevMcpImageContent("image/png", "not-base64!!!"),
                SelfDevMcpImageContent("image/png", Base64.getEncoder().encodeToString("plain text".toByteArray()))
            ),
            dir,
            "server",
            nowMillis = 1
        )
        assertTrue(stored.isEmpty())
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun resultBuilderCarriesFilesAndImages() {
        val dir = temp.newFolder("mcp-images")
        val stored = SelfDevMcpImageCodec.persist(
            listOf(SelfDevMcpImageContent("image/png", pngBase64)),
            dir,
            "s",
            nowMillis = 9
        )
        val result = SelfDevMcpResultBuilder.success("done", stored)
        assertEquals(1, result.images.size)
        val data = result.data as kotlinx.serialization.json.JsonObject
        assertEquals(1, (data["files"] as? JsonArray)?.size)
        assertEquals("done", data["content"]?.toString()?.trim('"'))
    }
}
