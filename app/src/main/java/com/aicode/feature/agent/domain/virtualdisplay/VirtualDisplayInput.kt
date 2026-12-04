package com.aicode.feature.agent.domain.virtualdisplay

import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 在虚拟屏上执行输入操作。
 *
 * ## 走 root 的 `input -d <displayId>`
 *
 * `input` 命令支持 `-d` 参数指定目标屏幕。这是 Eta 在 root 路径下的同一做法
 * （`VirtualDisplayController.kt:459` 的 fallback 分支）——它优先用无障碍，
 * 无障碍不可用时退到 `input -d`。本项目没有无障碍栈，所以直接用这条。
 *
 * 好处是**完全不碰无障碍**：不需要用户开无障碍服务，不需要 LSPosed，
 * 只依赖已有 root 通道。
 *
 * ## 为什么每个动作后要等
 *
 * 点击后界面要过几帧才稳定，紧接着截图会拍到过渡动画的中间态。
 * 延迟值取自 Eta 的 `waitForUiSettle`：点击 350ms、滑动 650ms、输入 500ms。
 */
@Singleton
class VirtualDisplayInput @Inject constructor(
    private val rootManager: RootManager,
    private val controller: VirtualDisplayController
) {
    private companion object {
        const val TAG = "VirtualDisplayInput"

        /** 各动作后的稳定等待，与 Eta 的 waitForUiSettle 一致。 */
        const val SETTLE_TAP_MS = 350L
        const val SETTLE_SWIPE_MS = 650L
        const val SETTLE_TEXT_MS = 500L

        /** 单条 input 命令的超时。系统级命令，正常几十毫秒。 */
        const val INPUT_TIMEOUT_MS = 5_000L
    }

    /** 一次操作的结果。 */
    data class Result(val ok: Boolean, val message: String)

    /**
     * 点击。
     *
     * @throws VirtualDisplayUnavailableException 虚拟屏未就绪
     * @throws IllegalArgumentException 坐标越界
     */
    suspend fun tap(x: Int, y: Int, longPress: Boolean = false): Result =
        withSettle("tap") {
            val displayId = requireDisplay()
            validatePoint(x, y, displayId)
            val duration = if (longPress) 650L else 55L
            // 长按用 swipe 原地画一道：input 没有独立的 longpress 子命令。
            // 起点终点相同 + 时长 > 500ms 就会被系统识别为长按。
            val cmd = if (longPress) {
                "input -d $displayId swipe $x $y $x $y $duration"
            } else {
                "input -d $displayId tap $x $y"
            }
            exec(cmd)
        }

    /** 滑动。durationMs 会被限制在 140~1000，太快会被识别成 fling，太慢像拖拽。 */
    suspend fun swipe(
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        durationMs: Int = 320,
    ): Result = withSettle("swipe") {
        val displayId = requireDisplay()
        validatePoint(startX, startY, displayId)
        validatePoint(endX, endY, displayId)
        val safeDuration = durationMs.coerceIn(140, 1_000)
        exec("input -d $displayId swipe $startX $startY $endX $endY $safeDuration")
    }

    /**
     * 输入文字。
     *
     * `input text` 把空格当分隔符，所以空格要转成 `%s`。
     * 这里已经在 tokenizer 层拒绝过 shell 元字符，但仍然过一遍——
     * `%s` 之外的可疑字符（如引号）也一并处理，避免 `input` 自己解析出错。
     */
    suspend fun inputText(text: String): Result = withSettle("input_text") {
        val displayId = requireDisplay()
        if (text.isEmpty()) return@withSettle Result(false, "文本为空")
        val escaped = text
            .replace(" ", "%s")
            .replace("'", "\\'")
            .replace("\"", "\\\"")
        exec("input -d $displayId text $escaped")
    }

    /**
     * 发送按键。
     *
     * @param keyEvent 如 `KEYCODE_BACK`、`KEYCODE_HOME`、`KEYCODE_ENTER`
     */
    suspend fun pressKey(keyEvent: String): Result = withSettle("press_key") {
        val displayId = requireDisplay()
        if (!keyEvent.matches(Regex("KEYCODE_[A-Z0-9_]+"))) {
            return@withSettle Result(false, "非法的 keyEvent：$keyEvent")
        }
        exec("input -d $displayId keyevent $keyEvent")
    }

    // ── 内部 ────────────────────────────────────────────────

    private fun requireDisplay(): Int = controller.currentDisplayId()
        ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪，请先创建")

    /**
     * 坐标边界校验。
     *
     * 不校验的话，越界坐标 `input` 会静默什么都不做，AI 会以为点到了，
     * 然后基于错误状态继续往下操作——比直接报错难查得多。
     */
    private fun validatePoint(x: Int, y: Int, displayId: Int) {
        val snapshot = controller.snapshot.value as? VirtualDisplayController.Snapshot.Active
            ?: throw VirtualDisplayUnavailableException("虚拟屏未就绪")
        require(x in 0 until snapshot.width && y in 0 until snapshot.height) {
            "坐标越界：($x,$y) 不在 ${snapshot.width}x${snapshot.height} 内"
        }
    }

    /** 执行一条 input 命令并等待界面稳定。 */
    private suspend fun exec(command: String): Result = withContext(Dispatchers.IO) {
        try {
            val argv = command.split(' ')
            val result = rootManager.execute(argv, INPUT_TIMEOUT_MS)
            // input 成功时不输出内容；有输出通常意味着参数错误
            val out = result.output.trim()
            if (result.exitCode != 0 || out.contains("Error", ignoreCase = true)) {
                FileLogger.w(TAG, "input 失败（exit=${result.exitCode}）：$out")
                Result(false, out.ifBlank { "input 退出码 ${result.exitCode}" })
            } else {
                Result(true, "")
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "input 异常：${e.message}")
            Result(false, e.message ?: "执行失败")
        }
    }

    /** 统一的「执行 → 等稳定」包装。 */
    private suspend fun withSettle(name: String, block: suspend () -> Result): Result {
        val result = block()
        if (result.ok) {
            val settle = when (name) {
                "tap" -> SETTLE_TAP_MS
                "swipe" -> SETTLE_SWIPE_MS
                "input_text" -> SETTLE_TEXT_MS
                else -> 250L
            }
            kotlinx.coroutines.delay(settle)
        }
        return result
    }
}
