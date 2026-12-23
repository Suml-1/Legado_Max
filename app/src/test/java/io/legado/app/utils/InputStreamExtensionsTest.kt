package io.legado.app.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputStreamExtensionsTest {

    @Test
    fun `isJson detects small and large json files`() {
        assertTrue("{\"a\":1}".byteInputStream().isJson())
        assertTrue("[{\"bookSourceUrl\":\"https://x\"}]".byteInputStream().isJson())
        val large = "[" + "{\"a\":\"${"x".repeat(300)}\"},".repeat(20).dropLast(1) + "]"
        assertTrue(large.byteInputStream().isJson())
        assertFalse("hello".byteInputStream().isJson())
        assertFalse("".byteInputStream().isJson())
    }
}
