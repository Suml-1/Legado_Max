/**
 * 文件：ExploreKindSelectSheet.kt
 *
 * 作用：发现分类选择底部弹窗组件。
 *
 * 视觉规范对标 MD3-main 分支：
 * - 布局：二维占格网格（见 ExploreKindLayout，浮点权重 = 声明行宽占比），读取 ExploreKind.style
 *   的 layout_flexBasisPercent / cols（一行几项）/ rows（纵跨行数），wrapBefore 时换行；
 *   两者都未声明时按分类标题内容宽度自动排版（flexGrow 只吸收行内余量）
 * - 选中反馈：背景色从 surfaceVariant 过渡到 primaryContainer（无 Checkbox）
 * - 动效：animateColorAsState 200ms FastOutSlowInEasing
 * - 主题：通过 MaterialTheme.colorScheme 自动适配深色/浅色
 * - 搜索：内置搜索栏支持分类过滤
 * - 交互：单选点击后自动关闭弹窗，多选需要确认按钮提交
 *
 * 与 MD3-main 分支的关键对齐点：
 * - GlassCard RoundedCornerShape(12.dp)
 * - labelMedium 居中显示，padding(vertical = 8.dp)
 * - ModalBottomSheet 搭配 skipPartiallyExpanded = true
 * - 多选确认按钮置于标题栏右侧
 * - 行布局与发现页分类区共用 packExploreKindCells（对齐 huajideshutiao/legado 的占格思路，
 *   浮点列宽表达任意每行个数，补上 MD3 6 列整数网格表达不了 5 个每行的问题）
 */
package io.legado.app.ui.widget.components.explore

import io.legado.app.lib.theme.eInkGrayscale

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.widget.components.card.GlassCard
import kotlin.math.roundToInt

// ---- 公共 API ----

/**
 * 发现分类选择底部弹窗
 *
 * 对标 MD3-main ExploreKindSelectSheet 的视觉风格：
 * - 网格布局 + 搜索栏 + 选中动效 + flexBasisPercent 整行支持
 *
 * @param show 是否显示弹窗
 * @param onDismissRequest 关闭弹窗回调
 * @param kinds 分类列表（含样式信息）
 * @param onSelected 选中确认回调
 * @param multiple 是否多选模式
 * @param initialSelectedUrls 初始已选中的分类 URL 集合（以 URL 区分同名分类）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreKindSelectSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    kinds: List<ExploreKind>,
    onSelected: (List<ExploreKind>) -> Unit,
    multiple: Boolean = false,
    initialSelectedUrls: Set<String> = emptySet(),
) {
    if (!show) return

    var selectedUrls by remember(initialSelectedUrls, show) {
        mutableStateOf(initialSelectedUrls)
    }
    var query by remember { mutableStateOf("") }

    // 搜索过滤
    val filteredKinds = remember(query, kinds) {
        if (query.isBlank()) {
            kinds
        } else {
            kinds.filter { kind ->
                kind.title.contains(query, ignoreCase = true) ||
                    (kind.url?.contains(query, ignoreCase = true) == true)
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalDensity.current
    val maxHeight = with(density) {
        LocalWindowInfo.current.containerSize.height.toDp() * 0.8f
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        // 只保留 Bottom 侧 insets：M3 默认的 safeDrawing(Top+Bottom) 中 Top 部分会因
        // ModalBottomSheet 内部 consumeWindowInsets(top = sheetState.offset) 随 offset 变化，
        // 导致内容顶 padding → sheet 高度 → Expanded 锚点(fullHeight-sheetHeight) 联动。
        // 分类较多时内容高度接近满屏，形成正反馈，滑动列表时整个弹窗持续上下抖动；
        // 去掉 Top 侧即可切断该反馈回路。
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
    ) {
        // 顶部用不受消耗链影响的静态状态栏高度补偿（asPaddingValues 不扣除
        // consumeWindowInsets 传入的 offset），满屏时标题不会顶到状态栏下
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        // 灰阶贴在内容根：sheet 宿主带 offset 平移，贴在 ModalBottomSheet 的 modifier 上会被图层边界裁掉下半截
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .eInkGrayscale()
                .padding(top = statusBarTop)
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp)
                .heightIn(max = maxHeight),
        ) {
            // ---- 标题栏（对标 MD3-main AppModalBottomSheet header） ----
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.homepage_select_category),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                // 多选模式：标题栏右侧显示确认按钮
                if (multiple && selectedUrls.isNotEmpty()) {
                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        IconButton(onClick = {
                            val selectedKinds = kinds.filter { kindUrl(it) in selectedUrls }
                            onSelected(selectedKinds)
                            onDismissRequest()
                        }) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(R.string.confirm),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            // ---- 搜索栏（对标 MD3-main SearchBar） ----
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.homepage_search_or_select_category),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = RoundedCornerShape(32.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )

            // ---- 分类网格（二维占格，见 ExploreKindLayout；未声明样式的项按标题内容定宽） ----
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                item {
                    val textMeasurer = rememberTextMeasurer()
                    val chipStyle = MaterialTheme.typography.labelMedium
                    val densityNow = LocalDensity.current
                    val maxPadPx = with(densityNow) { 8.dp.toPx() }
                    // 胶囊标题文字宽；自然宽度含两侧最大水平内边距（自适应回缩）
                    val textWidths = remember(filteredKinds, densityNow, chipStyle) {
                        filteredKinds.map { kind ->
                            if (kind.title.isEmpty()) 0f else {
                                textMeasurer.measure(kind.title, chipStyle).size.width.toFloat()
                            }
                        }
                    }
                    val naturalWidths = remember(textWidths, maxPadPx) {
                        textWidths.map { it + maxPadPx * 2 }
                    }
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val rowWidthPx = constraints.maxWidth
                        val gapPxFloat = with(densityNow) { 8.dp.toPx() }
                        val gapPx = gapPxFloat.roundToInt()
                        val cells = remember(filteredKinds, naturalWidths, rowWidthPx, gapPxFloat) {
                            packExploreKindCells(
                                kinds = filteredKinds,
                                autoWeightAt = { index, _ ->
                                    if (rowWidthPx <= 0) 1f else (naturalWidths[index] + gapPxFloat) / rowWidthPx
                                },
                            )
                        }
                        val chipPaddings = remember(textWidths, cells, rowWidthPx, gapPx, maxPadPx) {
                            filteredKinds.indices.map { index ->
                                val cell = cells.getOrNull(index)
                                if (cell == null) 8.dp else {
                                    val drawn = exploreCellWidthPx(cell, rowWidthPx, gapPx).toFloat()
                                    val padPx = ((drawn - textWidths[index]) / 2f).coerceIn(0f, maxPadPx)
                                    with(densityNow) { padPx.toDp() }
                                }
                            }
                        }
                        ExploreKindGridLayout(
                            cells = cells,
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = 8.dp,
                            verticalSpacing = 8.dp,
                        ) {
                            filteredKinds.forEachIndexed { index, kind ->
                                val key = kindUrl(kind)
                                val isSelected = key in selectedUrls
                                CompositionLocalProvider(
                                    LocalExploreKindChipPadding provides chipPaddings[index],
                                ) {
                                    KindChip(
                                        text = kind.title,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (multiple) {
                                                selectedUrls = if (isSelected) {
                                                    selectedUrls - key
                                                } else {
                                                    selectedUrls + key
                                                }
                                            } else {
                                                onSelected(listOf(kind))
                                                onDismissRequest()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- 内部组件 ----

/**
 * 分类标签芯片
 *
 * 对标 MD3-main ExploreKindItem 的视觉风格：
 * - 选中：primaryContainer 背景 + onPrimaryContainer 文字
 * - 未选中：surfaceVariant 背景 + onSurfaceVariant 文字
 * - 动效：animateColorAsState 200ms FastOutSlowInEasing
 * - 无 Checkbox，纯背景色变化表示选中状态
 */
@Composable
private fun KindChip(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "KindChipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "KindChipContent",
    )

    GlassCard(
        onClick = onClick,
        cornerRadius = 12.dp,
        containerColor = backgroundColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = LocalExploreKindChipPadding.current),
            )
        }
    }
}

// ---- 辅助函数 ----

/**
 * 获取分类的唯一标识符（URL 优先，回退到标题）
 *
 * URL 是区分同名分类的唯一依据：多个分类可能标题相同但指向不同链接。
 */
private fun kindUrl(kind: ExploreKind): String = kind.url?.takeIf { it.isNotBlank() } ?: kind.title
