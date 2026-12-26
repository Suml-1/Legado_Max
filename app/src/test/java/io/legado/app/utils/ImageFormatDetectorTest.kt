package io.legado.app.utils

import org.junit.Assert.assertFalse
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
