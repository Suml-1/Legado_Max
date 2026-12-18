package io.legado.app.ui.book.manga

import java.util.concurrent.ConcurrentHashMap

/**
 * 漫画页面宽高比（高 / 宽）。
 *
 * 图片解码前就按它把条目高度占好，避免「图一出来列表就跳」；
 * 未读过的页面用本书已读页的平均值兜底，比一律按一屏高更接近真实。
 */
object MangaRatios {

    /** 兜底比例：约等于常见漫画单页的长宽比 */
    private const val DEFAULT_RATIO = 1.45f

    /** 图片地址 → 高宽比 */
    private val ratios = ConcurrentHashMap<String, Float>()

    /** 书 → [比例之和, 数量]，用于算本书的平均页面比例 */
    private val bookStats = ConcurrentHashMap<String, FloatArray>()

    fun get(url: String): Float? = ratios[url]

    /** 本书已读页面的平均比例；没有数据时用默认值 */
    fun bookRatio(bookUrl: String?): Float {
        val stats = bookUrl?.let { bookStats[it] } ?: return DEFAULT_RATIO
        if (stats[1] <= 0f) return DEFAULT_RATIO
        return (stats[0] / stats[1]).coerceIn(0.3f, 6f)
    }

    /** 记录一张页面的比例（同一 url 只累加一次到书的平均值） */
    fun put(url: String, bookUrl: String?, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val ratio = height.toFloat() / width
        if (ratio !in 0.1f..20f) return
        if (ratios.put(url, ratio) == null && bookUrl != null) {
            bookStats.compute(bookUrl) { _, old ->
                if (old == null) floatArrayOf(ratio, 1f) else floatArrayOf(old[0] + ratio, old[1] + 1f)
            }
        }
    }

    fun clear() {
        ratios.clear()
        bookStats.clear()
    }
}
