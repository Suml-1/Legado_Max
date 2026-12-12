package io.legado.app.ui.book.manga

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import io.legado.app.BuildConfig

/**
 * 漫画图片加载耗时探针。
 *
 * 用途：量化「打开章节 → 首图可见」与「单张图片下载/解码耗时」，用于优化前后的对比。
 * 只写 logcat（tag=MangaPerf）且仅 debug 包生效，不进入常规日志与调试悬浮球通道，
 * 避免探针自身的事件分发开销干扰测量。
 */
internal object MangaPerf {

    private const val TAG = "MangaPerf"

    private var startAt = 0L

    /** 以当前时刻作为「打开阅读页」的计时零点 */
    fun reset() {
        startAt = SystemClock.elapsedRealtime()
    }

    fun now(): Long = SystemClock.elapsedRealtime()

    @SuppressLint("LogNotTimber")
    fun mark(event: String, detail: String = "") {
        if (!BuildConfig.DEBUG) return
        val since = if (startAt == 0L) -1L else now() - startAt
        Log.d(TAG, "$event since=${since}ms $detail")
    }

    /** 图片 URL 的短标识，避免日志过长 */
    fun key(url: String): String = Integer.toHexString(url.hashCode())
}
