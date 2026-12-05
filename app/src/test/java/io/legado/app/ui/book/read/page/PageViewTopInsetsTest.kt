package io.legado.app.ui.book.read.page

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 阅读页顶部系统栏占位与刘海屏顶边距计算的单元测试。
 *
 * 覆盖全屏显示/隐藏状态栏、悬浮小窗 captionBar、分屏上下窗，以及小窗切回全屏时
 * statusBars 过渡为 0 的兜底口径，防止正文首行与小窗顶栏或系统状态栏重叠。
 */
class PageViewTopInsetsTest {

    @Test
    fun `全屏显示状态栏时使用可见状态栏高度`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = false,
            isInMultiWindow = false,
            statusBarTop = 108,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(108, height)
    }

    @Test
    fun `全屏隐藏状态栏时忽略状态栏高度避免呼出菜单跳动`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = true,
            isInMultiWindow = false,
            statusBarTop = 108,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(0, height)
    }

    @Test
    fun `悬浮小窗下按 captionBar 避让小窗顶栏且不受忽略可见状态栏污染`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = false,
            isInMultiWindow = true,
            statusBarTop = 0,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 72,
        )
        assertEquals(72, height)
    }

    @Test
    fun `悬浮小窗即便开启隐藏状态栏也保留 captionBar 避让`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = true,
            isInMultiWindow = true,
            statusBarTop = 0,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 72,
        )
        assertEquals(72, height)
    }

    @Test
    fun `多窗口开启隐藏状态栏时仍避让可见的 statusBars 顶栏`() {
        val splitTopHeight = resolveTopSystemBarHeight(
            hideStatusBar = true,
            isInMultiWindow = true,
            statusBarTop = 108,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        val oemFreeformHeight = resolveTopSystemBarHeight(
            hideStatusBar = true,
            isInMultiWindow = true,
            statusBarTop = 72,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(108, splitTopHeight)
        assertEquals(72, oemFreeformHeight)
    }

    @Test
    fun `分屏上方窗口紧贴状态栏时保留状态栏占位`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = false,
            isInMultiWindow = true,
            statusBarTop = 108,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(108, height)
    }

    @Test
    fun `分屏下方窗口或系统外置标题栏小窗无顶部占位`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = false,
            isInMultiWindow = true,
            statusBarTop = 0,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(0, height)
    }

    @Test
    fun `从小窗恢复全屏过渡期 statusBars 暂为 0 时回退到稳定状态栏高度`() {
        val height = resolveTopSystemBarHeight(
            hideStatusBar = false,
            isInMultiWindow = false,
            statusBarTop = 0,
            statusBarTopIgnoringVisibility = 108,
            captionBarTop = 0,
        )
        assertEquals(108, height)
    }

    @Test
    fun `刘海屏顶边距扣除已占用的顶部系统栏高度且不为负`() {
        assertEquals(96, resolveCutoutTopPadding(cutoutTop = 96, topSystemBarHeight = 0))
        assertEquals(0, resolveCutoutTopPadding(cutoutTop = 96, topSystemBarHeight = 108))
        assertEquals(24, resolveCutoutTopPadding(cutoutTop = 96, topSystemBarHeight = 72))
        assertEquals(0, resolveCutoutTopPadding(cutoutTop = -10, topSystemBarHeight = 0))
    }
}
