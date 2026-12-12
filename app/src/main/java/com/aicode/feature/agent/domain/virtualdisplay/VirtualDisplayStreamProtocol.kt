package com.aicode.feature.agent.domain.virtualdisplay

/**
 * 虚拟屏实时流的帧协议。
 *
 * 桥进程（root）与 App 之间走 `LocalSocket` 抽象命名空间，逐帧发送：
 *
 * ```
 * magic(4) | width(4) | height(4) | seq(4) | length(4) | jpeg[length]
 * ```
 *
 * 全部大端。`length` 是 JPEG 字节数；客户端按长度读满一帧再解码，不做启发式切分。
 * `seq` 用于客户端判断丢帧（实时预览允许丢帧，不允许排队）。
 */
object VirtualDisplayStreamProtocol {

    /** "VDFR"。 */
    const val MAGIC: Int = 0x56444652

    const val HEADER_BYTES: Int = 20

    /** 单帧上限，防止坏长度导致客户端分配巨块内存。 */
    const val MAX_FRAME_BYTES: Int = 8 * 1024 * 1024

    fun encodeHeader(width: Int, height: Int, seq: Int, length: Int): ByteArray {
        val out = ByteArray(HEADER_BYTES)
        putInt(out, 0, MAGIC)
        putInt(out, 4, width)
        putInt(out, 8, height)
        putInt(out, 12, seq)
        putInt(out, 16, length)
        return out
    }

    fun readHeader(bytes: ByteArray): FrameHeader? {
        if (bytes.size < HEADER_BYTES) return null
        val magic = getInt(bytes, 0)
        if (magic != MAGIC) return null
        val width = getInt(bytes, 4)
        val height = getInt(bytes, 8)
        val seq = getInt(bytes, 12)
        val length = getInt(bytes, 16)
        if (width <= 0 || height <= 0 || length <= 0 || length > MAX_FRAME_BYTES) return null
        return FrameHeader(width, height, seq, length)
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun getInt(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 24) or
            ((source[offset + 1].toInt() and 0xFF) shl 16) or
            ((source[offset + 2].toInt() and 0xFF) shl 8) or
            (source[offset + 3].toInt() and 0xFF)

    data class FrameHeader(val width: Int, val height: Int, val seq: Int, val length: Int)
}
