package io.legado.app.ui.main.explore.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.explore.LocalExploreKindChipPadding

/**
 * 发现页分类胶囊（url / button / toggle 三类共用的外观）。
 *
 * 文字左右内边距由 [LocalExploreKindChipPadding] 提供（默认 8dp）：分类区按格子可用宽度
 * 自适应收窄，保证内容定宽的行有舒服的 8dp 留白、5/6 列窄槽又不会因 padding 挤占文字而截断。
 * 字号维持 bodyMedium(14sp) 不随 MD3 降档（MD3 是 labelMedium 12sp）。
 * 圆角走 [composeActionShape]（与 XML 侧 `ui_action_radius` 同源）。
 */
@Composable
internal fun ExploreKindChip(
    modifier: Modifier = Modifier,
    text: String,
    horizontalAlignment: Alignment.Horizontal,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(composeActionShape())
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(
                horizontal = LocalExploreKindChipPadding.current,
                vertical = AppDimens.exploreKindVerticalPadding,
            ),
        contentAlignment = horizontalAlignment.toBoxAlignment(),
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = horizontalAlignment.toTextAlign(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * url / button 分类项：展示文案可能是静态标题，也可能要跑 `viewName` 脚本求值。
 *
 * @param onClick 点击行为（url 打开发现页、button 执行 `action` 脚本）由调用方决定
 */
@Composable
internal fun ExploreKindActionChip(
    modifier: Modifier = Modifier,
    kind: ExploreKind,
    sourceUrl: String,
    controller: ExploreKindsController,
    onClick: () -> Unit,
) {
    val name by rememberKindName(sourceUrl, kind, controller)
    ExploreKindChip(
        modifier = modifier,
        text = name,
        horizontalAlignment = kind.style().horizontalAlignment(Alignment.CenterHorizontally),
        onClick = onClick,
    )
}

/**
 * toggle 分类项：点击在 `chars` 里循环切换，当前项存在 infoMap 上（`title` 为键），
 * 切换后执行 `action` 脚本。`layout_justifySelf` 为 "right" 时标记符放在文案后面。
 */
@Composable
internal fun ExploreKindToggleChip(
    modifier: Modifier = Modifier,
    kind: ExploreKind,
    sourceUrl: String,
    controller: ExploreKindsController,
    onFormChanged: (() -> Unit)? = null,
) {
    val style = kind.style()
    val name by rememberKindName(sourceUrl, kind, controller)
    // 同 [ExploreKindSelectField]：候选项按 chars 记忆
    val chars = remember(kind.chars) { kind.charsOrDefault() }
    val infoMap = remember(sourceUrl, controller) { controller.infoMap(sourceUrl) }
    // 当前标记符以 infoMap 为准：页面切走再回来要停在用户上次的选择上；
    // 书源脚本（如「清除筛选」）改写 infoMap 后版本号递增，这里重新取值，不能只读一次
    val infoMapVersion = controller.infoMapVersion(sourceUrl)
    val char = remember(kind, infoMap, chars, infoMapVersion) {
        infoMap[kind.title].takeUnless { it.isNullOrEmpty() } ?: (kind.default ?: chars[0])
    }
    // 同 [ExploreKindSelectField]：只在 infoMap 没值时落默认值，已有值保持不动
    LaunchedEffect(kind.title, chars) {
        if (infoMap[kind.title].isNullOrEmpty()) {
            infoMap[kind.title] = kind.default ?: chars[0]
        }
    }
    val prefix = style.layout_justifySelf != "right"
    ExploreKindChip(
        modifier = modifier,
        text = if (prefix) char + name else name + char,
        horizontalAlignment = style.horizontalAlignment(Alignment.CenterHorizontally),
        onClick = {
            val nextIndex = (chars.indexOf(char) + 1).mod(chars.size)
            val next = chars.getOrNull(nextIndex).orEmpty()
            controller.setInfoMapValue(sourceUrl, kind.title, next)
            onFormChanged?.invoke()
            kind.action?.takeIf { it.isNotBlank() }?.let {
                controller.evalAction(sourceUrl, it, kind.title)
            }
        },
    )
}
