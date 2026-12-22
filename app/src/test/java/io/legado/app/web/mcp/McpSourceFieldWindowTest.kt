package io.legado.app.web.mcp

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [McpSourceFieldWindow] 契约测试：jsLib 等大字段超过内联上限后，
 * AI 只能靠 `field + offset/max_chars` 分片把全文拉回来，所以这里钉死
 * 分片语义（偏移连续、next_offset 终止、sha256 一致、代理对不被切开）。
 *
 * 纯 JVM：不触碰 Android 运行时。
 */
class McpSourceFieldWindowTest {

    private fun source(json: String) = JsonParser.parseString(json).asJsonObject

    // ---- largeStringFields ----

    @Test
    fun largeStringFieldsOnlyListsStringFieldsOverLimit() {
        val src = source(
            """
            {
              "jsLib": "${"a".repeat(100)}",
              "bookSourceName": "short",
              "ruleSearch": {"bookList": "${"b".repeat(100)}"},
              "enabled": true
            }
            """.trimIndent()
        )
        val large = McpSourceFieldWindow.largeStringFields(src, minChars = 50)
        assertEquals(mapOf("jsLib" to 100), large)
    }

    @Test
    fun largeStringFieldsReturnsEmptyWhenNothingExceedsLimit() {
        val src = source("""{"jsLib": "abc"}""")
        assertTrue(McpSourceFieldWindow.largeStringFields(src).isEmpty())
    }

    // ---- readField ----

    @Test
    fun readFieldPagesUntilExhaustedAndContentConcatenatesToOriginal() {
        val text = "x".repeat(45_000)
        val src = source("""{"jsLib": "$text"}""")
        var offset = 0
        val parts = mutableListOf<String>()
        var totalChars = -1
        var sha = ""
        while (true) {
            val window = McpSourceFieldWindow.readField(src, "jsLib", offset, 20_000)
                ?: error("field should exist")
            parts.add(window["content"] as String)
            totalChars = window["total_chars"] as Int
            sha = window["sha256"] as String
            offset = (window["next_offset"] as Int?) ?: break
        }
        assertEquals(text, parts.joinToString(""))
        assertEquals(45_000, totalChars)
        assertEquals(McpSourceFieldWindow.mcpSha256Hex(text), sha)
        assertNull((McpSourceFieldWindow.readField(src, "jsLib", offset, 20_000))?.get("next_offset"))
    }

    @Test
    fun readFieldReturnsNullForMissingField() {
        val src = source("""{"jsLib": "abc"}""")
        assertNull(McpSourceFieldWindow.readField(src, "mainJs", 0, 20_000))
    }

    @Test
    fun readFieldOffsetBeyondTotalReturnsEmptyContent() {
        val src = source("""{"jsLib": "abc"}""")
        val window = McpSourceFieldWindow.readField(src, "jsLib", 10, 20_000)!!
        assertEquals("", window["content"])
        assertEquals(3, window["total_chars"])
        assertNull(window["next_offset"])
    }

    @Test
    fun readFieldSerializesNonStringFieldAsJsonText() {
        val src = source("""{"ruleSearch": {"bookList": "css"}}""")
        val window = McpSourceFieldWindow.readField(src, "ruleSearch", 0, 20_000)!!
        assertEquals("""{"bookList":"css"}""", window["content"])
    }

    @Test
    fun readFieldNeverSplitsSurrogatePair() {
        // 3 个 BMP 字符 + 1 个 emoji（两个 UTF-16 单元），窗口边界正好落在高位代理上
        val text = "abc\ud83d\ude00"
        val src = source("""{"jsLib": "$text"}""")
        val window = McpSourceFieldWindow.readField(src, "jsLib", 0, 4)!!
        val content = window["content"] as String
        assertFalse("窗口末尾不能是孤立高位代理", content.last().isHighSurrogate())
        // 下一段从低位代理处回退，拼接后仍是完整原文
        val rest = McpSourceFieldWindow.readField(src, "jsLib", window["next_offset"] as Int, 20_000)!!
        assertEquals(text, content + rest["content"])
    }

    @Test
    fun sha256MatchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            McpSourceFieldWindow.mcpSha256Hex("abc")
        )
    }
}
