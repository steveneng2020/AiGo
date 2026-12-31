package com.aicode.feature.fileguard.selfdev

import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.PendingToolPermission
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import com.aicode.core.util.FileLogger
import com.aicode.core.workspace.FileAccessProvider
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject

/** 删除单个文件；受保护目录中的文件删除前必须先进入废纸篓，可从存储页恢复。 */
class SelfDevDeleteFileTool @Inject constructor(
    private val fileAccess: FileAccessProvider,
    private val trashStore: SelfDevTrashStore
) : AgentTool() {
    private companion object {
        const val TAG = "DeleteFileTool"
    }

    override val name = "deleteFile"
    override val description = "删除单个文件。受保护目录（记忆、技能、子代理、MCP 等）中的文件会先移入废纸篓，可从 设置→存储→废纸篓 恢复；不支持删除目录。"
    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.WRITE_WORKSPACE)
    override val parameters = mapOf(
        "path" to ToolParameter(
            name = "path",
            type = ParameterType.STRING,
            description = "要删除的文件路径（工作区或容器绝对路径）",
            required = true
        )
    )

    override fun buildPermissionRequest(
        callId: String,
        args: Map<String, JsonElement>,
        argsPreview: String
    ): PendingToolPermission {
        val path = args["path"]?.jsonPrimitive?.contentOrNull ?: "未知文件"
        val display = fileAccess.toDisplayPath(path)
        val protectedNotice = SelfDevFileGuardRules.protectedNotice(display, "删除")
        return PendingToolPermission(
            id = callId,
            toolName = name,
            title = if (protectedNotice != null) "确认删除受保护文件" else "确认删除文件",
            summary = "AI 请求删除 $path",
            details = protectedNotice ?: "删除后不可从文件工具恢复。",
            argsPreview = argsPreview
        )
    }

    override suspend fun execute(args: Map<String, JsonElement>): ToolResult {
        val path = args["path"]?.jsonPrimitive?.contentOrNull
            ?: return ToolResult.Error("缺少必需参数：path", "MISSING_PATH")
        if (!fileAccess.exists(path)) {
            return ToolResult.Error("文件不存在：$path", "FILE_NOT_FOUND")
        }
        if (fileAccess.isDirectory(path)) {
            return ToolResult.Error("deleteFile 只删除单个文件；目录请使用其他方式并确认目标范围", "IS_DIRECTORY")
        }
        val display = fileAccess.toDisplayPath(path)
        val protected = SelfDevFileGuardRules.isProtected(display)
        if (protected) {
            val saved = runCatching { trashStore.snapshot(fileAccess, path, "删除前备份") }
                .onFailure { FileLogger.w(TAG, "删除前写入废纸篓失败: $display", it) }
                .getOrDefault(false)
            if (!saved) {
                return ToolResult.Error(
                    "文件已受保护，但无法写入废纸篓（可能超过大小限制或读取失败），已取消删除：$display",
                    "TRASH_SNAPSHOT_FAILED"
                )
            }
        }
        return runCatching {
            fileAccess.delete(path)
            ToolResult.Success(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive(display),
                        "trashed" to JsonPrimitive(protected)
                    )
                )
            )
        }.getOrElse {
            FileLogger.w(TAG, "删除文件失败: $display", it)
            ToolResult.Error("删除失败：${it.message ?: display}", "DELETE_FAILED")
        }
    }
}
