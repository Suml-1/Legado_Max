package io.legado.app.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFormatDetectorTest {

    /** 构造 RIFF/WEBP 头，chunk 为四字节块类型（如 VP8X/VP8 /VP8L），flags 为 VP8X 首字节 */
    private fun webpHeader(chunk: String, flags: Int = 0): ByteArray {
        val bytes = ByteArray(ImageFormatDetector.HEADER_SIZE)
        putAscii(bytes, 0, "RIFF")
        putAscii(bytes, 8, "WEBP")
        putAscii(bytes, 12, chunk)
        bytes[20] = flags.toByte()
        return bytes
    }

    private fun putAscii(bytes: ByteArray, offset: Int, text: String) {
        text.forEachIndexed { i, c -> bytes[offset + i] = c.code.toByte() }
    }

    private fun gifHeader(version: String): ByteArray {
        val bytes = ByteArray(ImageFormatDetector.HEADER_SIZE)
        putAscii(bytes, 0, "GIF$version")
        return bytes
    }

    @Test
    fun gifVersions() {
        assertTrue(ImageFormatDetector.isGif(gifHeader("87a")))
        assertTrue(ImageFormatDetector.isGif(gifHeader("89a")))
        assertFalse(ImageFormatDetector.isGif(gifHeader("99a")))
        assertFalse(ImageFormatDetector.isGif(ByteArray(4)))
    }

    @Test
    fun webpBaseDetection() {
        assertTrue(ImageFormatDetector.isWebp(webpHeader("VP8 ")))
        assertTrue(ImageFormatDetector.isWebp(webpHeader("VP8L")))
        assertTrue(ImageFormatDetector.isWebp(webpHeader("VP8X")))
        assertFalse(ImageFormatDetector.isWebp(ByteArray(12)))
        assertFalse(ImageFormatDetector.isWebp(webpHeader("VP8X").copyOf(8)))
    }

    @Test
    fun animatedWebpFlag() {
        // ANIM 标志位是 VP8X 首字节 bit1（0x02）
        assertTrue(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8X", 0x02)))
        assertTrue(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8X", 0x03 or 0x10)))
        assertFalse(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8X", 0x00)))
        assertFalse(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8X", 0x01)))
        // 无扩展头的普通 WebP 不是动画
        assertFalse(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8 ")))
        assertFalse(ImageFormatDetector.isAnimatedWebp(webpHeader("VP8L")))
    }

    @Test
    fun truncatedHeaderIsNotAnimatedWebp() {
        // 12~20 字节的半截响应（有 RIFF/WEBP/VP8X 但缺 flags 字节）不能被误判为动画 WebP
        val full = webpHeader("VP8X", 0x02)
        assertFalse(ImageFormatDetector.isAnimatedWebp(full.copyOf(12)))
        assertFalse(ImageFormatDetector.isAnimatedWebp(full.copyOf(16)))
        assertFalse(ImageFormatDetector.isAnimatedWebp(full.copyOf(20)))
    }

    @Test
    fun webpCanvasSize() {
        val header = webpHeader("VP8X", 0x02)
        // 画布 800x1200 -> 存 799/1199，24 位小端
        putCanvasSize(header, 800, 1200)
        val size = ImageFormatDetector.getWebpCanvasSize(header)
        assertEquals(800 to 1200, size)
        // 非 VP8X 没有画布字段
        assertNull(ImageFormatDetector.getWebpCanvasSize(webpHeader("VP8L")))
        // 头部不足 30 字节不解析
        assertNull(ImageFormatDetector.getWebpCanvasSize(header.copyOf(29)))
    }

    private fun putCanvasSize(header: ByteArray, width: Int, height: Int) {
        val w = width - 1
        val h = height - 1
        header[24] = (w and 0xFF).toByte()
        header[25] = ((w shr 8) and 0xFF).toByte()
        header[26] = ((w shr 16) and 0xFF).toByte()
        header[27] = (h and 0xFF).toByte()
        header[28] = ((h shr 8) and 0xFF).toByte()
        header[29] = ((h shr 16) and 0xFF).toByte()
    }

    @Test
    fun nonWebpFormatsAreNotAnimatedWebp() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertFalse(ImageFormatDetector.isAnimatedWebp(jpeg))
        assertFalse(ImageFormatDetector.isAnimatedWebp(ByteArray(0)))
    }

    @Test
    fun animatedAggregatesGifAndAnimatedWebp() {
        assertTrue(ImageFormatDetector.isAnimated(gifHeader("89a")))
        assertTrue(ImageFormatDetector.isAnimated(webpHeader("VP8X", 0x02)))
        assertFalse(ImageFormatDetector.isAnimated(webpHeader("VP8L")))
        assertFalse(ImageFormatDetector.isAnimated(jpegBytes()))
    }

    private fun jpegBytes(): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte())
}
