package io.legado.app.utils

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * ImageUtils.decode 对 data URL 的处理。
 * 书源规则把图片内联成 data URL 时字节已是成品图片，不能再套一次解密规则。
 */
class ImageUtilsTest {

    private val source = BookSource(
        bookSourceUrl = "https://example.com",
        bookSourceName = "test",
        ruleContent = ContentRule(imageDecode = "throw new Error('不应执行解密规则')"),
    )

    @Test
    fun `data URL 字节原样返回不二次解密`() {
        val bytes = byteArrayOf(1, 2, 3)
        assertSame(bytes, ImageUtils.decode("data:image/webp;base64,AAAA", bytes, false, source))
    }

    @Test
    fun `大写 DATA 前缀同样跳过解密`() {
        val bytes = byteArrayOf(4, 5, 6)
        assertSame(bytes, ImageUtils.decode("DATA:image/png;base64,AAAA", bytes, false, source))
    }

    @Test
    fun `data URL 流原样返回不二次解密`() {
        val stream = byteArrayOf(7, 8, 9).inputStream()
        assertSame(stream, ImageUtils.decode("data:image/jpeg;base64,AAAA", stream, false, source))
    }
}
