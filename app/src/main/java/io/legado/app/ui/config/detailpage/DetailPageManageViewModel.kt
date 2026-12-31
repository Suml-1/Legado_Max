package io.legado.app.ui.config.detailpage

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.config.isHtmlContentBlank
import io.legado.app.help.config.normalized
import io.legado.app.utils.GSON
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArrayOrObject
import io.legado.app.utils.getFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import java.io.File
import splitties.init.appCtx

/**
 * 详情页模板管理的数据层。
 *
 * 数据操作全部经 [DetailPageTemplateConfig]（单例文件配置），本类只负责把结果
 * 暴露为 StateFlow、把一次性事件（Toast）经 Channel 抛给界面层；
 * 实时生效由 Config 写盘后的 [io.legado.app.constant.EventBus.DETAIL_PAGE_TEMPLATE_CHANGED]
 * 事件驱动，不经过本类。
 */
class DetailPageManageViewModel(application: Application) : BaseViewModel(application) {

    companion object {
        /** 导出文件名清洗：Windows/Android 文件名非法字符统一替换为下划线 */
        private val INVALID_FILE_NAME_REGEX = Regex("[\\\\/:*?\"<>|]")
    }

    private val _items = MutableStateFlow<List<DetailPageTemplate>>(emptyList())
    val items: StateFlow<List<DetailPageTemplate>> = _items.asStateFlow()

    private val _activeId = MutableStateFlow(DetailPageTemplateConfig.BUILTIN_DEFAULT_ID)
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    private val _draft = MutableStateFlow<DetailPageTemplate?>(null)
    val draft: StateFlow<DetailPageTemplate?> = _draft.asStateFlow()

    private val _events = Channel<DetailPageEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()

    /** 正在编辑的用户模板 id；新建（含从内置模板复制底稿）时为 null */
    private var editingId: String? = null

    var isEditingExisting = false
        private set

    fun load() {
        execute {
            _items.value = DetailPageTemplateConfig.templates()
            _activeId.value = DetailPageTemplateConfig.activeId()
        }
    }

    /**
     * 新建模板。底稿取 [base] 的布局与排版参数；null 表示空白默认（与内置「默认」同参数）。
     */
    fun startCreate(base: DetailPageTemplate?) {
        val source = base
            ?: DetailPageTemplateConfig.getTemplateById(DetailPageTemplateConfig.BUILTIN_DEFAULT_ID)
            ?: DetailPageTemplate()
        _draft.value = source.normalized().copy(id = "", name = "", builtin = false)
        editingId = null
        isEditingExisting = false
    }

    /** 编辑既有用户模板；内置模板不可编辑 */
    fun startEdit(template: DetailPageTemplate) {
        if (template.builtin) return
        _draft.value = template.normalized()
        editingId = template.id
        isEditingExisting = true
    }

    fun clearDraft() {
        _draft.value = null
        editingId = null
    }

    fun updateDraft(transform: (DetailPageTemplate) -> DetailPageTemplate) {
        _draft.value = _draft.value?.let(transform)
    }

    fun saveDraft() {
        val template = _draft.value ?: return
        val name = template.name.trim()
        if (name.isBlank()) {
            _events.trySend(DetailPageEvent.Toast(R.string.input_is_empty))
            return
        }
        if (DetailPageTemplateConfig.isNameTaken(name, editingId)) {
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_name_taken))
            return
        }
        execute {
            runCatching {
                DetailPageTemplateConfig.saveOrUpdate(template, editingId)
            }.onSuccess {
                _draft.value = null
                editingId = null
                reload()
                _events.trySend(DetailPageEvent.Toast(R.string.success))
            }.onFailure {
                _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty()))
            }
        }
    }

    /** 复制模板（内置或用户模板均可）为新的用户模板，不改变激活状态 */
    fun duplicate(template: DetailPageTemplate, newName: String) {
        // 与 saveDraft 一致先做重名预检，给出本地化提示，不依赖底层英文异常消息
        if (DetailPageTemplateConfig.isNameTaken(newName)) {
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_name_taken))
            return
        }
        execute {
            runCatching {
                DetailPageTemplateConfig.duplicate(template, newName)
            }.onSuccess {
                reload()
                _events.trySend(DetailPageEvent.Toast(R.string.success))
            }.onFailure {
                _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty()))
            }
        }
    }

    /**
     * 预览模板：定位一本示例书籍（书架按最近阅读倒序的第一本，书架为空时为 null，
     * 界面层以内置示例书兜底），结果经 [DetailPageEvent.Preview] 发给界面层启动预览页。
     * 预览不改变激活模板与持久化配置。
     */
    fun requestPreview(template: DetailPageTemplate) {
        execute {
            val book = runCatching {
                appDb.bookDao.flowAll().first().firstOrNull()
            }.getOrNull()
            _events.trySend(DetailPageEvent.Preview(template.id, book))
        }
    }

    /** 应用模板；详情页经事件总线实时刷新 */
    fun applyTemplate(template: DetailPageTemplate) {
        execute {
            DetailPageTemplateConfig.applyTemplate(template.id)
            reload()
            _events.trySend(DetailPageEvent.Toast(R.string.success))
        }
    }

    /**
     * 导出模板：序列化为 JSON 文件（内置 HTML 模板先物化 assets 文档），
     * 文件经 [DetailPageEvent.ExportTemplate] 发给界面层走 SAF 另存。
     */
    fun exportTemplate(template: DetailPageTemplate) {
        execute {
            runCatching {
                val json = GSON.toJson(materializeForExport(template))
                val dir = appCtx.externalFiles.getFile("detailPageExports").apply { mkdirs() }
                val safeName = template.name.replace(INVALID_FILE_NAME_REGEX, "_")
                val file = File(dir, "详情页模板_${safeName}.json")
                file.writeText(json)
                file
            }.onSuccess { _events.trySend(DetailPageEvent.ExportTemplate(it)) }
                .onFailure { _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty())) }
        }
    }

    /** 分享模板：与导出同一份 JSON 文本，经系统分享（无分享目标时落剪贴板） */
    fun shareTemplate(template: DetailPageTemplate) {
        execute {
            runCatching { GSON.toJson(materializeForExport(template)) }
                .onSuccess { _events.trySend(DetailPageEvent.ShareTemplate(it)) }
                .onFailure { _events.trySend(DetailPageEvent.ToastMsg(it.localizedMessage.orEmpty())) }
        }
    }

    /**
     * 导入模板文件：兼容单个模板对象、模板数组与持久化文件结构 `{templates:[...]}`。
     *
     * 导入条目一律转为用户模板：重新生成 id（避免与既有模板冲突）、去掉 assetPath
     * （外部 assets 引用在本机无意义）、重名时追加序号；HTML 文档为空的条目跳过。
     */
    fun importTemplates(file: File) {
        execute {
            runCatching {
                val text = file.readText()
                val parsed = GSON.fromJsonArrayOrObject<DetailPageTemplate>(text).getOrThrow()
                var imported = 0
                parsed.forEach { raw ->
                    val template = raw.copy(
                        id = "",
                        builtin = false,
                        assetPath = "",
                    ).normalized()
                    if (template.isHtmlContentBlank()) return@forEach
                    val name = uniqueImportName(template.name.ifBlank { template.id })
                    if (name.isBlank()) return@forEach
                    DetailPageTemplateConfig.saveOrUpdate(template.copy(name = name))
                    imported++
                }
                imported
            }.onSuccess { count ->
                reload()
                _events.trySend(
                    if (count > 1) {
                        DetailPageEvent.Toast(R.string.detail_template_import_count, listOf(count))
                    } else if (count == 1) {
                        DetailPageEvent.Toast(R.string.import_success)
                    } else {
                        DetailPageEvent.Toast(R.string.import_failed)
                    },
                )
            }.onFailure {
                _events.trySend(DetailPageEvent.Toast(R.string.import_failed))
            }
        }
    }

    /** 内置 HTML 模板（assetPath 引用）导出/分享前物化 assets 文档到 html 字段 */
    private suspend fun materializeForExport(template: DetailPageTemplate): DetailPageTemplate {
        if (template.type != DetailTemplateType.HTML || template.html.isNotBlank()) return template
        val html = DetailPageTemplateConfig.loadTemplateHtml(template).orEmpty()
        if (html.isBlank()) {
            throw IllegalStateException("template html is blank: ${template.name}")
        }
        return template.copy(html = html, assetPath = "")
    }

    /** 导入重名处理：与既有用户模板重名时追加 " (n)" 序号 */
    private fun uniqueImportName(baseName: String): String {
        val name = baseName.trim()
        if (name.isBlank()) return ""
        if (!DetailPageTemplateConfig.isNameTaken(name)) return name
        var index = 2
        while (DetailPageTemplateConfig.isNameTaken("$name ($index)")) index++
        return "$name ($index)"
    }

    /** 批量删除（多选）；内置模板被静默过滤，删除激活模板时详情页自动回退默认 */
    fun deleteTemplates(templates: List<DetailPageTemplate>) {
        val removable = templates.filter { !it.builtin }
        if (removable.isEmpty()) {
            // 所选全部为内置模板时无可删项：提示后退出多选，避免停在无意义的选择状态
            _events.trySend(DetailPageEvent.Toast(R.string.detail_template_delete_builtin_only))
            _events.trySend(DetailPageEvent.ExitMultiSelect)
            return
        }
        execute {
            removable.forEach { DetailPageTemplateConfig.deleteTemplate(it.id) }
            reload()
        }
    }

    private fun reload() {
        _items.value = DetailPageTemplateConfig.templates()
        _activeId.value = DetailPageTemplateConfig.activeId()
    }
}

/** 详情页模板管理的一次性事件。 */
sealed interface DetailPageEvent {
    data class Toast(val resId: Int, val args: List<Any> = emptyList()) : DetailPageEvent
    data class ToastMsg(val msg: String) : DetailPageEvent

    /** 请求界面退出多选模式（如所选模板全部为内置模板、无可删项时） */
    data object ExitMultiSelect : DetailPageEvent

    /** 启动详情页预览：templateId + 预览用书籍（null 表示书架为空，界面层用示例书兜底） */
    data class Preview(val templateId: String, val book: Book?) : DetailPageEvent

    /** 导出完成：界面层拿文件走 SAF 另存 */
    data class ExportTemplate(val file: File) : DetailPageEvent

    /** 分享完成：界面层拿 JSON 文本走系统分享 */
    data class ShareTemplate(val json: String) : DetailPageEvent
}
