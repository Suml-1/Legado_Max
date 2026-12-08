package io.legado.app.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 分组字段展示文案 [toGroupText] 的单元测试。
 *
 * 覆盖：空分组返回空串（列表据此隐藏分组行）、单一分组原样返回、
 * 逗号/分号/中文分隔符混排统一成「, 」。
 */
class GroupTextTest {

    @Test
    fun `blank group has no text`() {
        assertEquals("", (null as String?).toGroupText())
        assertEquals("", "".toGroupText())
        assertEquals("", "   ".toGroupText())
        assertEquals("", ", ;".toGroupText())
    }

    @Test
    fun `single group stays unchanged`() {
        assertEquals("常用", "常用".toGroupText())
    }

    @Test
    fun `groups are joined with comma and space`() {
        assertEquals("起点, 常用", "起点,常用".toGroupText())
        assertEquals("起点, 常用, 仙侠", "起点;常用，仙侠".toGroupText())
        assertEquals("起点, 常用", " 起点 , 常用 ".toGroupText())
    }
}
