package io.legado.app.help.source

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.ExploreKind.Type

/**
 * 发现分类在“生产渲染器”里的角色。
 *
 * 为什么要单独抽一层：分类项的可点性只由 `type`/`url`/`action` 决定，与列表宽度、标题文案、
 * 主题样式无关。把判定写在这里，UI 渲染、MCP 导出（`book_source_explore_kinds_get`、
 * `explore_books`）与调试输出共用同一份规则，避免出现“页面能点、工具说不能点”的分裂。
 *
 * `wireName` 是给 MCP/调试 JSON 用的稳定字符串；枚举名可以重构，对外字段不能跟着变。
 */
internal enum class ExploreKindRenderRole(val wireName: String) {
    CATEGORY("category"),
    BUTTON("button"),
    TEXT_INPUT("text_input"),
    TOGGLE("toggle"),
    SELECT("select"),
    ERROR("error"),
    PASSIVE("passive"),
    UNSUPPORTED("unsupported")
}

/**
 * 判定顺序有意如此：错误项优先于分类（脚本失败时 `url` 里常带着错误信息），
 * 而带 `action` 的 button 才算按钮，没有 action 的 button/url 只是占位（PASSIVE），
 * 不能当作可求值的分类——否则会拿一段没有 URL 的规则去发请求。
 */
internal fun ExploreKind.renderRole(): ExploreKindRenderRole {
    return when {
        type == Type.url && title.startsWith("ERROR:") -> ExploreKindRenderRole.ERROR
        type == Type.url && !url.isNullOrBlank() -> ExploreKindRenderRole.CATEGORY
        type == Type.button && !action.isNullOrBlank() -> ExploreKindRenderRole.BUTTON
        type == Type.text -> ExploreKindRenderRole.TEXT_INPUT
        type == Type.toggle -> ExploreKindRenderRole.TOGGLE
        type == Type.select -> ExploreKindRenderRole.SELECT
        type == Type.url || type == Type.button -> ExploreKindRenderRole.PASSIVE
        else -> ExploreKindRenderRole.UNSUPPORTED
    }
}

internal fun ExploreKind.isSupportedExploreKind(): Boolean {
    return renderRole() != ExploreKindRenderRole.UNSUPPORTED
}

/**
 * 只有 CATEGORY 能直接抓取列表；ERROR/PASSIVE 即使看起来像分类也不能打开，
 * 否则 MCP 会把脚本报错当成一条空分类去请求。
 */
internal fun ExploreKind.isOpenableExploreCategory(): Boolean {
    return renderRole() == ExploreKindRenderRole.CATEGORY
}

internal fun ExploreKind.isInteractiveExploreControl(): Boolean {
    return when (renderRole()) {
        ExploreKindRenderRole.BUTTON,
        ExploreKindRenderRole.TEXT_INPUT,
        ExploreKindRenderRole.TOGGLE,
        ExploreKindRenderRole.SELECT -> true

        else -> false
    }
}
