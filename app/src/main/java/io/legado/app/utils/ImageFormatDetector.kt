package io.legado.app.utils

/**
 * 图片格式头检测（纯字节判断，无 Android 依赖，可在 JVM 单元测试中直接运行）。
 *
 * 背景：Android 平台 BitmapFactory 对动画 WebP 读不出尺寸，[io.legado.app.help.book.BookHelp.checkImage]
 * 会把它误判为坏图而拒绝落盘，阅读页永远显示加载失败。阅读页图片链路需要自行识别
 * 动画 WebP，改走 ImageDecoder（API 28+）播放；本工具只看文件头，不解码像素。
 */
object ImageFormatDetector {

    /** 动画 WebP 判定只需文件头前 32 字节（RIFF/WEBP/VP8X + flags） */
    const val HEADER_SIZE = 32

    private fun at(bytes: ByteArray, index: Int): Int =
        bytes.getOrNull(index)?.toInt()?.and(0xFF) ?: -1

    /** GIF87a / GIF89a 文件签名 */
    fun isGif(header: ByteArray): Boolean {
        if (header.size < 6) return false
        val signature = String(header, 0, 6, Charsets.US_ASCII)
        return signature == "GIF87a" || signature == "GIF89a"
    }

    /** RIFF....WEBP 容器头 */
    fun isWebp(header: ByteArray): Boolean {
        return header.size >= 12 &&
            at(header, 0) == 'R'.code && at(header, 1) == 'I'.code &&
            at(header, 2) == 'F'.code && at(header, 3) == 'F'.code &&
            at(header, 8) == 'W'.code && at(header, 9) == 'E'.code &&
            at(header, 10) == 'B'.code && at(header, 11) == 'P'.code
    }

    /**
     * 动画 WebP：扩展格式（VP8X 块）首字节的 ANIM 标志位（bit1, 0x02）。
     * 头部布局：RIFF(4) + size(4) + WEBP(4) + VP8X(4) + chunkSize(4) + flags(1)。
     * 动画 WebP 按 WebP 规范必须使用 VP8X 扩展格式，标志位判定即为充分条件。
     */
    fun isAnimatedWebp(header: ByteArray): Boolean {
        if (!isWebp(header)) return false
        if (header.size < 21) return false
        if (at(header, 12) != 'V'.code || at(header, 13) != 'P'.code ||
            at(header, 14) != '8'.code || at(header, 15) != 'X'.code
        ) {
            return false
        }
        return at(header, 20).and(0x02) != 0
    }

    /**
     * 解析 WebP VP8X 扩展块里的画布宽高（各 24 位小端，存的是真实值 - 1）。
     * 动画 WebP 平台 BitmapFactory 读不出尺寸，排版期靠它拿宽高比。
     * 头部布局：flags(1) + reserved(3) + canvasWidth-1(3) + canvasHeight-1(3)，自 offset 20 起。
     */
    fun getWebpCanvasSize(header: ByteArray): Pair<Int, Int>? {
        if (header.size < 30 || !isWebp(header)) return null
        if (at(header, 12) != 'V'.code || at(header, 13) != 'P'.code ||
            at(header, 14) != '8'.code || at(header, 15) != 'X'.code
        ) {
            return null
        }
        val width = (at(header, 24) or (at(header, 25) shl 8) or (at(header, 26) shl 16)) + 1
        val height = (at(header, 27) or (at(header, 28) shl 8) or (at(header, 29) shl 16)) + 1
        if (width <= 0 || height <= 0) return null
        return width to height
    }

    /** 动图（GIF 或动画 WebP），供排版期决定是否走动画播放链路 */
    fun isAnimated(header: ByteArray): Boolean = isGif(header) || isAnimatedWebp(header)
}
