package com.aicode.feature.agent.domain.virtualdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.aicode.core.util.FileLogger
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 虚拟屏截图。
 *
 * ## 不用 `screencap -d`
 *
 * `screencap` 的 `-d` 走 `getPhysicalDisplayToken`，只认物理显示。虚拟屏 id 一律报
 * `Display Id 'N' is not valid`（真机验证过）。截帧改由持有 ImageReader 的 root 子进程做，
 * 见 [VirtualDisplayBridge]，本类只负责给路径、解码、收尾。
 *
 * ## 文件放 App 私有缓存目录
 *
 * 子进程是 root，可以直接写进 cacheDir 并 chmod 644，因此省掉了「写到
 * /data/local/tmp 再 cp 回来」那一步。放私有目录而不是全局可写目录，截图不会泄露给其他应用。
 */
@Singleton
class VirtualDisplayScreenshot @Inject constructor(
    private val controller: VirtualDisplayController
) {
    private companion object {
        const val TAG = "VirtualDisplayScreenshot"
    }

    /**
     * App 私有缓存目录，由启动时注入。
     *
     * 不在本类依赖 Context，便于单测构造。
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
     * 截取虚拟屏当前画面。调用方持有返回 Bitmap，使用后需 recycle。
     *
     * @param scale 缩放比例（0.1~1.0）。给模型看时降到 0.5 能显著减少 token 占用，
     *              坐标判断的精度损失通常可接受——模型只需要知道大致布局。
     */
    suspend fun capture(scale: Float = 1.0f): Result = withContext(Dispatchers.IO) {
        val cacheDir = appCacheDir
            ?: return@withContext Result(null, "缓存目录未初始化")

        val path = "$cacheDir/vd_capture.png"
        try {
            controller.captureTo(path)

            val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(scale) }
            val bitmap = BitmapFactory.decodeFile(path, options)
                ?: return@withContext Result(null, "图片解析失败")

            FileLogger.d(TAG, "截图成功 ${bitmap.width}x${bitmap.height}")
            Result(bitmap)
        } catch (e: Exception) {
            FileLogger.w(TAG, "截图异常：${e.message}")
            Result(null, e.message ?: "截图异常")
        } finally {
            // 无论成败都删，缓存目录不该留截图
            runCatching { java.io.File(path).delete() }
        }
    }

    /** 截图为 PNG 字节，供 `viewImage` 工具或前端展示。 */
    suspend fun captureBytes(scale: Float = 1.0f): ByteArray? {
        val result = capture(scale)
        val bitmap = result.bitmap ?: return null
        return try {
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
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
        scale < 0.3f -> 4
        scale < 0.6f -> 2
        else -> 1
    }
}
