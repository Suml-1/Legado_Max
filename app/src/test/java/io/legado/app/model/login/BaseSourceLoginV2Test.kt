package io.legado.app.model.login

import io.legado.app.data.entities.BookSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v2 登录脚本来源判定：loginUrl 里的 JS 必须先剥掉 `@js:` / `<js>` 外壳，
 * 否则原文拼进待执行表达式会直接语法错误，界面只会显示「登录界面加载失败」。
 */
class BaseSourceLoginV2Test {

    private fun source(loginUrl: String?) = BookSource(
        bookSourceUrl = "https://example.com",
        bookSourceName = "测试源",
    ).apply {
        this.loginUrl = loginUrl
    }

    @Test
    fun hostJs_unwrapsJsBlock() {
        val source = source("<js>\nfunction loginUi(state) { return '{}' }\n</js>")
        assertEquals(
            "\nfunction loginUi(state) { return '{}' }\n",
            source.loginUiV2HostJs(),
        )
    }

    @Test
    fun hostJs_unwrapsAtJsPrefix() {
        val source = source("@js:function loginUi(state) { return '{}' }")
        assertEquals("function loginUi(state) { return '{}' }", source.loginUiV2HostJs())
    }

    @Test
    fun hostJs_ignoresWebUrlAndBlank() {
        assertNull(source("https://example.com/login").loginUiV2HostJs())
        assertNull(source("").loginUiV2HostJs())
        assertNull(source(null).loginUiV2HostJs())
    }
}
