package io.legado.app.ui.config.detailpage.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import java.util.Locale
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailSectionKey
import io.legado.app.help.config.SectionSpec
import io.legado.app.ui.config.widget.ConfigDialogRow
import io.legado.app.ui.config.widget.ConfigEditDialogFrame
import io.legado.app.ui.config.widget.ConfigSliderDialog
import io.legado.app.ui.theme.AppDimens

/** 详情页模板编辑弹窗的对外回调。 */
data class DetailPageEditCallbacks(
    val onDraftChange: ((DetailPageTemplate) -> DetailPageTemplate) -> Unit,
    val onSave: () -> Unit,
    val onDismiss: () -> Unit,
)

/** 字号取值范围（sp），与编辑弹窗滑杆一致 */
internal val DETAIL_FONT_SIZE_RANGE = 11..30

/** section 显隐与调序的单元：在 [list] 中把 [fromIndex] 移动 [offset] 位 */
internal fun moveSection(list: List<SectionSpec>, fromIndex: Int, offset: Int): List<SectionSpec> {
    val toIndex = fromIndex + offset
    if (toIndex < 0 || toIndex >= list.size) return list
    val mutable = list.toMutableList()
    val item = mutable.removeAt(fromIndex)
    mutable.add(toIndex, item)
    return mutable
}

/** 模板 section 的展示名（多语言在 Compose 层解析） */
@StringRes
internal fun sectionLabelRes(key: DetailSectionKey): Int = when (key) {
    DetailSectionKey.COVER -> R.string.detail_section_cover
    DetailSectionKey.NAME -> R.string.detail_section_name
    DetailSectionKey.KINDS -> R.string.detail_section_kinds
    DetailSectionKey.AUTHOR -> R.string.detail_section_author
    DetailSectionKey.SOURCE -> R.string.detail_section_source
    DetailSectionKey.LASTED -> R.string.detail_section_lasted
    DetailSectionKey.GROUP -> R.string.detail_section_group
    DetailSectionKey.TAGS -> R.string.detail_section_tags
    DetailSectionKey.TOC -> R.string.detail_section_toc
    DetailSectionKey.READ_RECORD -> R.string.detail_section_read_record
    DetailSectionKey.INTRO -> R.string.detail_section_intro
    DetailSectionKey.AUTHOR_WORKS -> R.string.detail_section_author_works
}

private enum class FontPicker { NAME, INFO, INTRO }

/**
 * 详情页模板编辑弹窗。
 *
 * 内容：模板名、三档字号（滑杆调节）、各 section 显隐开关 + 上下调序。
 * 保存前的归一化（key 去重、补齐全部 section）由 DetailPageTemplateConfig 侧完成。
 *
 * @param template 当前草稿
 * @param isEdit 是否为编辑既有模板
 * @param callbacks 对外回调集合
 */
@Composable
fun DetailPageEditDialog(
    template: DetailPageTemplate,
    isEdit: Boolean,
    callbacks: DetailPageEditCallbacks,
) {
    var fontPicker by remember { mutableStateOf<FontPicker?>(null) }

    ConfigEditDialogFrame(
        title = stringResource(if (isEdit) R.string.edit else R.string.detail_template_new),
        onDismissRequest = callbacks.onDismiss,
        onConfirm = callbacks.onSave,
        confirmEnabled = template.name.isNotBlank(),
    ) {
        OutlinedTextField(
            value = template.name,
            onValueChange = { value -> callbacks.onDraftChange { it.copy(name = value) } },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.detail_template_name)) },
        )

        ConfigDialogRow(
            title = stringResource(R.string.detail_font_name_size),
            value = stringResource(R.string.detail_font_size_value, template.nameFontSize),
            onClick = { fontPicker = FontPicker.NAME },
        )
        ConfigDialogRow(
            title = stringResource(R.string.detail_font_info_size),
            value = stringResource(R.string.detail_font_size_value, template.infoFontSize),
            onClick = { fontPicker = FontPicker.INFO },
        )
        ConfigDialogRow(
            title = stringResource(R.string.detail_font_intro_size),
            value = stringResource(R.string.detail_font_size_value, template.introFontSize),
            onClick = { fontPicker = FontPicker.INTRO },
        )

        template.sections.forEachIndexed { index, spec ->
            SectionRow(
                spec = spec,
                isFirst = index == 0,
                isLast = index == template.sections.lastIndex,
                onToggleVisible = { visible ->
                    callbacks.onDraftChange { draft ->
                        draft.copy(
                            sections = draft.sections.map {
                                if (it.key == spec.key) it.copy(visible = visible) else it
                            },
                        )
                    }
                },
                onMoveUp = {
                    callbacks.onDraftChange { draft ->
                        draft.copy(sections = moveSection(draft.sections, index, -1))
                    }
                },
                onMoveDown = {
                    callbacks.onDraftChange { draft ->
                        draft.copy(sections = moveSection(draft.sections, index, 1))
                    }
                },
            )
        }
    }

    when (fontPicker) {
        FontPicker.NAME -> FontSliderDialog(
            title = stringResource(R.string.detail_font_name_size),
            value = template.nameFontSize,
            onConfirm = { value ->
                callbacks.onDraftChange { it.copy(nameFontSize = value) }
                fontPicker = null
            },
            onDismissRequest = { fontPicker = null },
        )
        FontPicker.INFO -> FontSliderDialog(
            title = stringResource(R.string.detail_font_info_size),
            value = template.infoFontSize,
            onConfirm = { value ->
                callbacks.onDraftChange { it.copy(infoFontSize = value) }
                fontPicker = null
            },
            onDismissRequest = { fontPicker = null },
        )
        FontPicker.INTRO -> FontSliderDialog(
            title = stringResource(R.string.detail_font_intro_size),
            value = template.introFontSize,
            onConfirm = { value ->
                callbacks.onDraftChange { it.copy(introFontSize = value) }
                fontPicker = null
            },
            onDismissRequest = { fontPicker = null },
        )
        null -> Unit
    }
}

@Composable
private fun FontSliderDialog(
    title: String,
    value: Int,
    onConfirm: (Int) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val valueFormat = stringResource(R.string.detail_font_size_value)
    ConfigSliderDialog(
        title = title,
        value = value,
        range = DETAIL_FONT_SIZE_RANGE,
        valueText = { String.format(Locale.ROOT, valueFormat, it) },
        onConfirm = onConfirm,
        onDismissRequest = onDismissRequest,
    )
}

/**
 * 弹窗内的一行 section 配置：展示名 + 上/下调序 + 显隐开关。
 */
@Composable
private fun SectionRow(
    spec: SectionSpec,
    isFirst: Boolean,
    isLast: Boolean,
    onToggleVisible: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(sectionLabelRes(spec.key)),
            modifier = Modifier
                .weight(1f)
                .clickable { onToggleVisible(!spec.visible) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        IconButton(
            onClick = onMoveUp,
            enabled = !isFirst,
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(R.string.detail_section_move_up),
            )
        }
        IconButton(
            onClick = onMoveDown,
            enabled = !isLast,
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.detail_section_move_down),
            )
        }
        Switch(
            checked = spec.visible,
            onCheckedChange = onToggleVisible,
            modifier = Modifier.padding(start = AppDimens.panelRowTrailingSpacing),
        )
    }
}
