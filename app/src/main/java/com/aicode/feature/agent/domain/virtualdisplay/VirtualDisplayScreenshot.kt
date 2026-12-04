package com.aicode.feature.agent.domain.virtualdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.aicode.core.util.FileLogger
import com.aicode.feature.agent.domain.root.RootManager
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 虚拟屏截图。
 *
 * ## 用 `screencap -d <displayId>`
 *
 * Android 的 `screencap` 支持 `-d` 指定屏幕（usage: `screencap [-hp] [-d display-id] [FILENAME]`），
 * 直接读目标屏的合成结果，不需要 MediaProjection 授权，也不需要无障碍。
 *
 * ## 输出走文件而不是 stdout
 *
 * `screencap` 不带文件名时把 PNG 二进制打到 stdout。虽然可以按字节读，
 * 但有两个问题：
 * 1. 我们复用的 [com.aicode.feature.agent.domain.root.RootSupport.exec] 按字符读流，
 *    PNG 二进制会被 UTF-8 解码破坏
 * 2. 一张 1080x2400 的 PNG 有 1-3 MB，走管道传输容易触发缓冲区问题
 *
 * 所以写成临时文件再读回。临时文件放在 `/data/local/tmp`（adb 可写、root 可写，
 * 且不在受保护的私有数据范围内），读完立即删除。
 */
@Singleton
class VirtualDisplayScreenshot @Inject constructor(
    private val rootManager: RootManager,
    private val controller: VirtualDisplayController
) {
    private companion object {
        const val TAG = "VirtualDisplayScreenshot"

        /** 截图命令超时。大屏 + 低性能设备可能到几秒。 */
        const val CAPTURE_TIMEOUT_MS = 10_000L

        /** 临时文件前缀。放 /data/local/tmp 而不是 App 私有目录：root 读写不受 scoped storage 限制。 */
        const val TEMP_PREFIX = "/data/local/tmp/aigo_vd_"
    }

    /**
     * App 私有缓存目录，由启动时注入。
     *
     * 与 [VirtualDisplayController.appApkPath] 同理：不在本类依赖 Context，
     * 便于单测构造。
     */
    @Volatile
    var appCacheDir: String? = null

    /** 截图结果。失败时 bitmap 为 null，error 说明原因。 */
    data class Result(
        val bitmap: Bitmap?,
        val error: String? = null,
    ) {
        val ok: Boolean get() = bitmap != null
    }

    /**
     * 截取虚拟屏当前画面。
     *
     * @param scale 缩放比例（0.1~1.0）。给模型看时降到 0.5 能显著减少 token 占用，
     *              坐标判断的精度损失通常可接受——模型只需要知道大致布局。
     */
    suspend fun capture(scale: Float = 1.0f): Result = withContext(Dispatchers.IO) {
        val displayId = controller.currentDisplayId()
            ?: return@withContext Result(null, "虚拟屏未就绪，请先创建")

        val path = "$TEMP_PREFIX${System.nanoTime()}.png"
        try {
            val capture = rootManager.execute(
                listOf("screencap", "-d", displayId.toString(), "-p", path),
                CAPTURE_TIMEOUT_MS,
            )
            if (capture.exitCode != 0) {
                val msg = capture.output.trim().ifBlank { "退出码 ${capture.exitCode}" }
                FileLogger.w(TAG, "screencap 失败：$msg")
                return@withContext Result(null, "截图失败：$msg")
            }

            // 把文件搬到 App 能读的地方，而不是把二进制塞回管道。
            //
            // 三个原因：
            // 1. App 进程没有 root，读不了 su 创建的文件（属主 root、权限 600）
            // 2. 走 base64 要先把几 MB 转成文本再解码，内存峰值翻倍，大屏设备容易 OOM
            // 3. RootSupport.exec 按字符读流，二进制会被 UTF-8 解码破坏
            //
            // 方案：su 把文件 cp 到 App 私有缓存目录并 chmod 644，App 进程直接读文件。
            // 用 cacheDir 而不是全局可写目录，避免截图泄露给其他应用。
            val cacheDir = appCacheDir
                ?: return@withContext Result(null, "缓存目录未初始化")
            val localPath = "$cacheDir/vd_capture.png"
            val copy = rootManager.execute(
                listOf("cp", path, localPath),
                CAPTURE_TIMEOUT_MS,
            )
            if (copy.exitCode != 0) {
                val msg = copy.output.trim().ifBlank { "退出码 ${copy.exitCode}" }
                return@withContext Result(null, "复制截图失败：$msg")
            }
            rootManager.execute(listOf("chmod", "644", localPath), 3_000L)

            val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(scale) }
            val bitmap = BitmapFactory.decodeFile(localPath, options)
                ?: return@withContext Result(null, "图片解析失败")
            // 解码完立刻删，缓存目录不该留截图
            runCatching { java.io.File(localPath).delete() }

            FileLogger.d(TAG, "截图成功 displayId=$displayId ${bitmap.width}x${bitmap.height}")
            Result(bitmap)
        } catch (e: Exception) {
            FileLogger.w(TAG, "截图异常：${e.message}")
            Result(null, e.message ?: "截图异常")
        } finally {
            // 无论成败都删临时文件。失败时更要删——否则 /data/local/tmp 会越堆越多，
            // 用户的可用空间被无提示地消耗。
            runCatching {
                rootManager.execute(listOf("rm", "-f", path), 3_000L)
            }
        }
    }

    /** 截图为 PNG 字节，供 `viewImage` 工具或前端展示。 */
    suspend fun captureBytes(scale: Float = 1.0f): ByteArray? {
        val bitmap = capture(scale).bitmap ?: return null
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    /**
     * scale → inSampleSize。
     *
     * inSampleSize 只能是 2 的幂，所以按档位映射：
     * 1.0→1（原图）、<0.6→2（1/2）、<0.3→4（1/4）。
     * 直接把 scale 当 inSampleSize 传会得到非 2 幂的值，BitmapFactory 会向下取整到 2 的幂，
     * 结果和预期不符，不如自己控制。
     */
    private fun sampleSizeFor(scale: Float): Int = when {
        scale >= 0.75f -> 1
        scale >= 0.4f -> 2
        else -> 4
    }
}
