package com.aicode.feature.agent.domain.virtualdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.aicode.core.util.FileLogger
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 虚拟屏实时帧客户端。
 *
 * 连接桥进程（root）开的 [android.net.LocalServerSocket]，逐帧读协议头 + JPEG，
 * 解码后推到 [frame]。实时预览允许丢帧：读得慢时桥进程只发最新帧（它用
 * `acquireLatestImage`），这里不做缓冲队列。
 *
 * 断开后 [frame] 置 null，UI 显示占位而不是冻结在最后一帧——冻结会让用户
 * 误以为画面还在动。
 */
class VirtualDisplayStreamClient {

    private val _frame = MutableStateFlow<Bitmap?>(null)
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private var socket: LocalSocket? = null
    private var job: Job? = null

    fun start(scope: CoroutineScope, socketName: String) {
        stop()
        job = scope.launch(Dispatchers.IO) {
            val socket = runCatching {
                LocalSocket().apply {
                    connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
                }
            }.getOrElse { e ->
                FileLogger.w(TAG, "连接虚拟屏帧流失败：${e.message}")
                return@launch
            }
            this@VirtualDisplayStreamClient.socket = socket
            _connected.value = true
            try {
                val input = BufferedInputStream(socket.inputStream)
                val header = ByteArray(VirtualDisplayStreamProtocol.HEADER_BYTES)
                while (true) {
                    input.readFully(header)
                    val parsed = VirtualDisplayStreamProtocol.readHeader(header) ?: break
                    val jpeg = ByteArray(parsed.length)
                    input.readFully(jpeg)
                    val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: continue
                    _frame.value?.recycle()
                    _frame.value = bitmap
                }
            } catch (_: EOFException) {
                // 桥进程关闭
            } catch (e: Throwable) {
                FileLogger.w(TAG, "读虚拟屏帧失败：${e.message}")
            } finally {
                _connected.value = false
                _frame.value?.recycle()
                _frame.value = null
                runCatching { socket.close() }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { socket?.close() }
        socket = null
        _connected.value = false
        _frame.value?.recycle()
        _frame.value = null
    }

    private fun InputStream.readFully(target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("帧流提前结束")
            offset += read
        }
    }

    private companion object {
        const val TAG = "VirtualDisplayStream"
    }
}
