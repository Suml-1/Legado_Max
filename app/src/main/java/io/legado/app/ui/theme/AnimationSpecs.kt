package io.legado.app.ui.theme

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing

/**
 * Compose 动画统一档位（theme-styles.md §7.6）。
 *
 * 搜索框等微交互与展开/收起只引用这里的时长和曲线，避免调用点各自漂移。
 */
object AppAnimationSpecs {
    const val MicroDurationMillis = 150
    const val StandardDurationMillis = 300
    const val PageTransitionDurationMillis = 450

    val StandardEasing: Easing = FastOutSlowInEasing
}
