package com.aicode.feature.agent.domain.tool.root

import android.content.Context
import com.aicode.core.permission.Capability
import com.aicode.core.permission.CapabilityGate
import com.aicode.core.util.FileLogger
import com.aicode.feature.execution.domain.BoundedOutput
import com.aicode.feature.agent.domain.root.RootCommandRejectedException
import com.aicode.feature.agent.domain.root.RootDisabledException
import com.aicode.feature.agent.domain.root.RootManager
import com.aicode.feature.agent.domain.root.RootSafetyGuard
import com.aicode.feature.agent.domain.root.RootSettingsRepository
import com.aicode.feature.agent.domain.root.RootTokenizer
import com.aicode.feature.agent.domain.root.RootUnavailableException
import com.aicode.feature.agent.domain.tool.AgentTool
import com.aicode.feature.agent.domain.tool.ParameterType
import com.aicode.feature.agent.domain.tool.PendingToolPermission
import com.aicode.feature.agent.domain.tool.ToolCapability
import com.aicode.feature.agent.domain.tool.ToolParameter
import com.aicode.feature.agent.domain.tool.ToolPermissionPolicy
import com.aicode.feature.agent.domain.tool.ToolResult
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * 以真正的 root（uid 0）身份在宿主执行命令。
 *
 * 与 [com.aicode.feature.agent.domain.tool.shizuku.ShizukuTool] 的区别：
 * Shizuku 走 ADB shell（uid 2000），而这里直接 `su -c`，能做 adb 做不到的事——
 * 读写任意应用私有目录、挂载目录、改系统设置、操作 Magisk 模块等。
 *
 * ## 三道闸门（按顺序生效）
 *
 * 1. **总开关关闭** → 工具不注册，AI 看不到它（在 ToolRegistry 层生效）
 * 2. **私有数据开关关闭** → 命令含受保护路径直接拒绝（本文件）
 * 3. **跳过确认关闭** → 每次调用都弹确认框（在权限引擎层生效）
 *
 * ## 安全守卫（[RootSafetyGuard]）
 *
 * 路径策略之后、执行之前还有一层：rm 改写为隔离区移动（`undo <batch>` 可恢复），
 * rm/setprop/pm uninstall 默认 dry-run（confirm=1 才真正执行），
 * 作用于关键系统进程的 kill/stop/force-stop 直接拒绝。
 * 执行前另经 [CapabilityGate.require] 校验能力授权总线的 ROOT 开关。
 *
 * ## 与工作模式的联动
 *
 * 本工具声明 [ToolCapability.EXECUTE_COMMANDS]，因此：
 * - **PLAN 模式**：被 `ToolPermissionPolicyEngine.isDangerousTool` 直接 DENY，
 *   不需要本文件额外判断。
 * - **BUILD / AUTO 模式**：由用户的 skipConfirm 开关决定是否逐次确认。
 *   注意 AUTO **不**无条件放行 root——权限引擎里有单独分支处理。
 */
class RootTool @Inject constructor(
    private val rootManager: RootManager,
    private val settings: RootSettingsRepository,
    @param:ApplicationContext private val context: Context
) : AgentTool() {
    private companion object {
        const val TAG = "RootTool"

        const val DEFAULT_TIMEOUT_SECONDS = 120L
        const val MAX_TIMEOUT_SECONDS = 600L

        /**
         * 命中即视为「访问其他应用私有数据」的路径前缀。
         *
         * 只挡真正的私有目录：`/storage/emulated/0`（公共存储）、
         * `/data/local/tmp`（adb 可写）、`/data/media` 都不在这里，那些本来就该自由访问。
         *
         * ## 这一层的防护边界（够用级，不是严格级）
         *
         * 在 [RootTokenizer] 之后，命令已经是 argv 数组，所以这里是**逐参数前缀匹配**，
         * 比在整条命令上做 `contains` 强：`ls /data/data` 会被拦，
         * `cd /data/data && ls` 在 tokenize 阶段就因 `&` 被拒。
         *
         * 挡不住的是「把路径拆在两个参数里」的写法，例如
         * `tar -C /data -cf - data/com.foo`。要堵住这类需要 realpath 校验
         * （在 su 命名空间里解析真实路径），代价是多一次进程开销。
         *
         * 取舍：私有数据开关本身就是用户主动打开的高风险项，默认关闭时这层已经够；
         * 真需要严格隔离的用户应当保持它关闭。
         */
        val PRIVATE_DATA_PATTERNS = listOf(
            "/data/data/",
            "/data/user/",
            "/data/user_de/",
            "/data/system/",
            "/data/misc/",
            "/data/adb/",
            "/data/app/"
        )

        /** 同样按前缀判断的精确路径（无尾斜杠）。 */
        val PRIVATE_DATA_EXACT = listOf("/data/data", "/data/system", "/data/adb", "/data/app")
    }

    override val name = "Root"

    override val description =
        "以 root 身份在 Android 宿主上执行命令，可读写任意目录（包括其他应用的私有数据）、" +
            "挂载目录、修改系统设置、操作 Magisk 模块。需设备已 root 且用户在设置中开启 root 权限。" +
            "只接受单条命令，不支持管道、重定向、命令替换或串联，需要多步操作请拆成多次调用。" +
            "rm/setprop/pm uninstall 等破坏性操作默认 dry-run 预览（见 confirm 参数）；" +
            "rm 实际执行时移入隔离区而非真删，可用 `undo <批次>` 恢复。" +
            "普通容器内操作请用 Bash，ADB 权限级别的操作请用 Shizuku。"

    override val permissionPolicy = ToolPermissionPolicy.ASK
    override val capabilities = setOf(ToolCapability.EXECUTE_COMMANDS)

    override val parameters: Map<String, ToolParameter> = mapOf(
        "command" to ToolParameter(
            name = "command",
            type = ParameterType.STRING,
            description = "要以 root 执行的单条 Shell 命令",
            required = true
        ),
        "timeout" to ToolParameter(
            name = "timeout",
            type = ParameterType.INTEGER,
            description = "命令最长执行时间（秒），默认 $DEFAULT_TIMEOUT_SECONDS 秒，" +
                "上限 $MAX_TIMEOUT_SECONDS 秒。",
            required = false
        ),
        "confirm" to ToolParameter(
            name = "confirm",
            type = ParameterType.INTEGER,
            description = "置 1 才真正执行破坏性操作（rm/setprop/pm uninstall），默认 0 只返回 dry-run 预览。" +
                "rm 在 confirm=1 时把目标移入隔离区而非真删，之后可用 `undo <批次>` 恢复。",
            required = false
        )
    )

    private fun resolveTimeoutMs(args: Map<String, JsonElement>): Long {
        val seconds = args["timeout"]?.jsonPrimitive?.longOrNull ?: DEFAULT_TIMEOUT_SECONDS
        return seconds.coerceIn(1L, MAX_TIMEOUT_SECONDS) * 1000L
    }

    /** 判断单个参数是否触碰受保护的私有路径。 */
    private fun hitsPrivateData(arg: String): String? {
        val normalized = arg.trim()
        if (normalized.isEmpty()) return null
        PRIVATE_DATA_PATTERNS.firstOrNull { normalized.contains(it) }?.let { return it }
        // 精确等于目录本身（无尾斜杠）也算：`ls /data/data` 会被前缀表漏掉
        // （表里是 "/data/data/"），这里补齐。
        if (normalized in PRIVATE_DATA_EXACT) return normalized
        return null
    }

    private suspend fun blockIfPrivateDataForbidden(argv: List<String>): ToolResult.Error? {
        if (settings.isPrivateDataAllowed()) return null
        val hit = argv.firstNotNullOfOrNull { hitsPrivateData(it) } ?: return null
        return ToolResult.Error(
            "命令触碰其他应用私有数据（$hit），需在 设置 → 权限与后台 → Root 权限 中开启" +
                "「允许访问其他应用数据」后才能执行。",
            code = "ROOT_PRIVATE_DATA_BLOCKED"
        )
    }

    override fun buildPermissionRequest(
        callId: String,
        args: Map<String, JsonElement>,
        argsPreview: String
    ): PendingToolPermission {
        val command = args["command"]?.jsonPrimitive?.contentOrNull ?: "未知命令"
        val timeoutSeconds = resolveTimeoutMs(args) / 1000L
        return PendingToolPermission(
            id = callId,
            toolName = name,
            title = "确认执行 Root 命令",
            summary = command,
            details = "将以 root（uid 0）身份在 Android 系统上执行，权限高于 Shizuku。" +
                "\n超时：${timeoutSeconds} 秒",
            argsPreview = argsPreview
        )
    }

    override suspend fun execute(args: Map<String, JsonElement>): ToolResult {
        val command = args["command"]?.jsonPrimitive?.contentOrNull
            ?: return ToolResult.Error("缺少必需参数：command")

        if (command.isBlank()) {
            return ToolResult.Error("command 不能为空")
        }

        // 先过 tokenizer：含 shell 元字符立即拒绝，不进入后续任何判断。
        // 顺序很关键——路径检查必须建立在「已确认是单条命令」之上，
        // 否则在整条字符串上找路径子串会被串联命令绕过。
        val argv = when (val parsed = RootTokenizer.tokenize(command)) {
            is RootTokenizer.Result.Rejected ->
                return ToolResult.Error(parsed.reason, code = "ROOT_COMMAND_REJECTED")
            is RootTokenizer.Result.Ok -> parsed.argv
        }

        when (val decision = com.aicode.feature.agent.domain.root.RootPolicyEngine.evaluate(
            argv,
            privateDataAllowed = settings.isPrivateDataAllowed()
        )) {
            is com.aicode.feature.agent.domain.root.RootPolicyEngine.Decision.Deny ->
                return ToolResult.Error(decision.reason, code = decision.code)
            com.aicode.feature.agent.domain.root.RootPolicyEngine.Decision.Allow -> Unit
        }

        return try {
            val timeoutMs = resolveTimeoutMs(args)
            // Root 同意复用既有「启用 Root 权限」总开关，不再另设 cap.root 重复开关。
            if (!settings.isEnabled()) {
                return ToolResult.Error(
                    "Root 权限未启用。请前往「设置 → 权限与后台 → 权限与能力 → 基础」开启「启用 Root 权限」后重试。",
                    code = "ROOT_DISABLED"
                )
            }
            val confirm = args["confirm"]?.jsonPrimitive?.longOrNull == 1L
            when (val decision = RootSafetyGuard.guard(
                argv,
                confirm,
                shell = { step -> rootManager.execute(step, timeoutMs) },
                stagingDir = context.cacheDir
            )) {
                is RootSafetyGuard.GuardDecision.DryRun ->
                    return ToolResult.Success(JsonPrimitive(decision.preview))
                is RootSafetyGuard.GuardDecision.Deny ->
                    return ToolResult.Error(decision.reason, code = decision.code)
                is RootSafetyGuard.GuardDecision.Quarantine ->
                    return executeQuarantine(decision, timeoutMs)
                RootSafetyGuard.GuardDecision.Allow -> Unit
            }
            val result = rootManager.execute(argv, timeoutMs)
            val output = BoundedOutput().apply { append(result.output) }.build()
            FileLogger.v(
                TAG,
                "root exec 完成，退出码 ${result.exitCode}，${result.elapsedMs}ms"
            )
            ToolResult.Success(JsonPrimitive(output))
        } catch (e: CancellationException) {
            throw e
        } catch (e: RootDisabledException) {
            ToolResult.Error(e.message ?: "root 未开启", code = "ROOT_DISABLED")
        } catch (e: RootUnavailableException) {
            ToolResult.Error(e.message ?: "root 不可用", code = "ROOT_UNAVAILABLE")
        } catch (e: RootCommandRejectedException) {
            ToolResult.Error(e.message ?: "命令被拒绝", code = "ROOT_COMMAND_REJECTED")
        } catch (e: Exception) {
            FileLogger.e(TAG, "root exec 失败: $command", e)
            ToolResult.Error("执行 root 命令失败：${e.message}")
        }
    }

    /** 隔离/恢复步骤逐条执行、失败即停，避免 mv 未成功就继续清理 manifest。 */
    private suspend fun executeQuarantine(
        decision: RootSafetyGuard.GuardDecision.Quarantine,
        timeoutMs: Long
    ): ToolResult {
        val output = StringBuilder()
        for (step in decision.steps) {
            val result = rootManager.execute(step, timeoutMs)
            output.append(result.output)
            if (result.exitCode != 0) {
                return ToolResult.Error(
                    "隔离/恢复步骤失败（退出码 ${result.exitCode}）：${RootTokenizer.join(step)}\n$output",
                    code = "ROOT_TRASH_STEP_FAILED"
                )
            }
        }
        val text = BoundedOutput().apply {
            append(output.toString())
            append("\n")
            append(decision.hint)
        }.build()
        FileLogger.v(TAG, "root 隔离批次 ${decision.batchId} 完成，共 ${decision.steps.size} 步")
        return ToolResult.Success(JsonPrimitive(text))
    }
}
