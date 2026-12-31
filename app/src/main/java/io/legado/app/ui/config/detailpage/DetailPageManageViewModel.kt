package io.legado.app.ui.config.detailpage

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.normalized
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 详情页模板管理的数据层。
 *
 * 数据操作全部经 [DetailPageTemplateConfig]（单例文件配置），本类只负责把结果
 * 暴露为 StateFlow、把一次性事件（Toast）经 Channel 抛给界面层；
 * 实时生效由 Config 写盘后的 [io.legado.app.constant.EventBus.DETAIL_PAGE_TEMPLATE_CHANGED]
 * 事件驱动，不经过本类。
 */
class DetailPageManageViewModel(application: Application) : BaseViewModel(application) {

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
    data class Toast(val resId: Int) : DetailPageEvent
    data class ToastMsg(val msg: String) : DetailPageEvent

    /** 请求界面退出多选模式（如所选模板全部为内置模板、无可删项时） */
    data object ExitMultiSelect : DetailPageEvent

    /** 启动详情页预览：templateId + 预览用书籍（null 表示书架为空，界面层用示例书兜底） */
    data class Preview(val templateId: String, val book: Book?) : DetailPageEvent
}
