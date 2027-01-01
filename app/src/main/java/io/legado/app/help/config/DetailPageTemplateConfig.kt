package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArrayOrObject
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/**
 * 详情页模板的渲染引擎类型。
 *
 * - [COMPOSE]：现有 section 显隐/排序/字号系统，渲染走 BookInfoScreen 分组路径；
 * - [HTML]：模板携带完整 HTML 文档（[DetailPageTemplate.html]，或经
 *   [DetailPageTemplate.assetPath] 引用 assets 内置模板），由 WebView 整页渲染，
 *   书籍数据经 window.bookData 注入、交互经 AppBookInfo JS 桥回调。
 */
@Keep
enum class DetailTemplateType {
    COMPOSE,
    HTML,
}

/**
 * 书籍详情页的 section（信息块）枚举。
 *
 * COVER/NAME/KINDS/INTRO/AUTHOR_WORKS 是布局中的独立块（弧形头部、书名与标签条、
 * 简介、作者其他作品）；AUTHOR/SOURCE/LASTED/GROUP/TAGS/TOC/READ_RECORD 是
 * 信息行组中的七条信息行，仅供排序与显隐。
 * AUTHOR_WORKS 仅竖屏存在（横屏布局无该区域，模板对其置灰不渲染）。
 * 底部操作栏（BottomBar）不属于可定制范围，固定渲染。
 */
@Keep
enum class DetailSectionKey {
    COVER,
    NAME,
    KINDS,
    AUTHOR,
    SOURCE,
    LASTED,
    GROUP,
    TAGS,
    TOC,
    READ_RECORD,
    INTRO,
    AUTHOR_WORKS,
}

/**
 * 详情页模板中的一个 section 声明：显隐 + 排序位置。
 *
 * 模板的 [DetailPageTemplate.sections] 必须覆盖全部 [DetailSectionKey]（缺失由
 * [DetailPageTemplate.normalized] 补齐、重复去重），列表顺序即渲染顺序。
 */
@Keep
data class SectionSpec(
    val key: DetailSectionKey,
    val visible: Boolean = true,
)

/**
 * 书籍详情页模板：布局（section 显隐与顺序）+ 排版（三档字号）。
 *
 * 字号为模板级 sp 值，渲染侧按基准（竖屏 18/13/14，横屏按原布局比例换算）缩放
 * 行高与间距保持观感协调；默认模板参数与重构后 UI 一致，保证外观不变。
 *
 * @property id 唯一标识，内置模板为 [DetailPageTemplateConfig.BUILTIN_DEFAULT_ID] 等固定值
 * @property name 模板名；内置模板名随语言资源解析，不可修改
 * @property builtin 是否内置；内置模板不可删除、不可改名，仅可复制为用户模板
 * @property type 渲染引擎类型；旧 JSON 无该字段时反序列化兜底为 [DetailTemplateType.COMPOSE]
 * @property sections section 声明列表，必须覆盖全部 [DetailSectionKey]（仅 COMPOSE 类型使用）
 * @property nameFontSize 书名字号（sp），仅 COMPOSE 类型使用
 * @property infoFontSize 信息行字号（sp），信息行图标随之等比缩放（标签条字号未接模板，仅其底距随该字号缩放），仅 COMPOSE 类型使用
 * @property introFontSize 简介字号（sp），仅 COMPOSE 类型使用
 * @property html 完整 HTML 文档（含内联 CSS/JS）；仅 [DetailTemplateType.HTML] 类型使用，
 *   内置 HTML 模板不携带 html 而是经 [assetPath] 引用 assets
 * @property assetPath assets 内置 HTML 模板的相对路径；仅内置 [DetailTemplateType.HTML] 模板使用
 */
@Keep
data class DetailPageTemplate(
    val id: String = "",
    val name: String = "",
    val builtin: Boolean = false,
    val type: DetailTemplateType = DetailTemplateType.COMPOSE,
    val sections: List<SectionSpec> = DetailSectionKey.values().map { SectionSpec(it) },
    val nameFontSize: Int = 18,
    val infoFontSize: Int = 13,
    val introFontSize: Int = 14,
    val html: String = "",
    val assetPath: String = "",
)

/** 按模板声明过滤出可见 section 的 key 列表（渲染顺序 = 列表顺序） */
fun DetailPageTemplate.visibleKeys(): List<DetailSectionKey> = sections.filter { it.visible }.map { it.key }

/** 判断单个 section 是否可见 */
fun DetailPageTemplate.isSectionVisible(key: DetailSectionKey): Boolean = sections.firstOrNull { it.key == key }?.visible ?: false

/**
 * 归一化：key 去重、补齐缺失的 section（补在末尾、默认可见）。
 * 保存模板前必须调用，保证渲染侧"按列表顺序遍历 + 按显隐过滤"不会漏块。
 */
fun DetailPageTemplate.normalized(): DetailPageTemplate {
    val declared = sections
        .filter { DetailSectionKey.values().any { key -> key == it.key } }
        .distinctBy { it.key }
    val declaredKeys = declared.map { it.key }.toSet()
    val fixed = declared + DetailSectionKey.values()
        .filterNot { it in declaredKeys }
        .map { SectionSpec(it) }
    return copy(sections = fixed)
}

/**
 * HTML 模板的文档内容是否为空。
 *
 * 空文档的 HTML 模板在保存/激活时被拦截（渲染侧无法整页渲染，只能回退默认模板）；
 * COMPOSE 类型恒为 false。HTML 模板的 sections/字号字段为空是合法状态（不使用）。
 */
fun DetailPageTemplate.isHtmlContentBlank(): Boolean = type == DetailTemplateType.HTML && html.isBlank() && assetPath.isBlank()

/**
 * 详情页模板配置管理类。
 *
 * 管理书籍详情页布局与排版模板的增删改查与激活切换，参照 [CoverHtmlTemplateConfig]
 * 的单文件存储模式：全部用户模板 + 当前激活 id 存于 `filesDir/detailPageTemplates.json`
 * （原子写：先写临时文件再 rename，损坏时回退默认）。
 *
 * 内置模板（默认 Compose 界面 + 动漫/报纸/杂志/霓虹 HTML 风格模板）**不入盘**，始终由代码按当前语言资源生成后与用户模板合并，
 * 因此不存在"内置模板被外部文件删除"的状态，改名/删除约束天然成立；
 * JSON 中只持久化用户模板。启动惰性加载 + 内存缓存，写盘后发
 * [EventBus.DETAIL_PAGE_TEMPLATE_CHANGED] 事件，已打开的详情页实时重组。
 *
 * TODO 主题包导入导出：ApplicationThemeManager 的主题包暂不携带详情页模板，
 *  后续扩展主题包 schema 时把激活模板 id（及用户模板）并入导出/导入。
 */
object DetailPageTemplateConfig {

    const val configFileName = "detailPageTemplates.json"
    val configFilePath = FileUtils.getPath(appCtx.filesDir, configFileName)

    const val BUILTIN_DEFAULT_ID = "builtin_default"
    const val BUILTIN_HTML_ANIME_ID = "builtin_html_anime"
    const val BUILTIN_HTML_NEWSPAPER_ID = "builtin_html_newspaper"
    const val BUILTIN_HTML_MAGAZINE_ID = "builtin_html_magazine"
    const val BUILTIN_HTML_NEON_ID = "builtin_html_neon"

    /** 内置 HTML 风格模板的 assets 目录（相对 assets 根） */
    private const val HTML_ASSET_DIR = "html/detailPage"

    private val lock = Any()

    /** 内存缓存；null 表示尚未从磁盘加载 */
    @Volatile
    private var cache: Loaded? = null

    /** 磁盘加载结果：全部模板（内置在前）+ 当前激活 id（保证命中 templates） */
    private data class Loaded(val templates: List<DetailPageTemplate>, val activeId: String)

    // ── 读 ──────────────────────────────────────────────────

    /**
     * 强制从磁盘重新加载并刷新缓存。
     *
     * 模板列表不存在/损坏时回退为仅内置模板 + 默认激活，并顺手修复持久化文件。
     */
    fun loadTemplates(): List<DetailPageTemplate> = synchronized(lock) {
        readFromDisk().also { cache = it }.templates
    }

    /** 全部模板（内置在前，用户模板按保存顺序在后）；读缓存，未加载时惰性读盘 */
    fun templates(): List<DetailPageTemplate> = cachedOrLoad().templates

    /** 当前激活模板 id */
    fun activeId(): String = cachedOrLoad().activeId

    /**
     * 当前激活模板。
     *
     * 激活 id 失效（模板被外部手段删除/文件损坏）时已在加载期回退为默认模板并修复，
     * 因此本方法总是能命中列表中的模板。
     */
    fun activeTemplate(): DetailPageTemplate {
        val state = cachedOrLoad()
        return state.templates.first { it.id == state.activeId }
    }

    /**
     * 读取模板的 HTML 文档内容。
     *
     * 内置 HTML 模板存 assets（经 [DetailPageTemplate.assetPath] 引用，不入库），
     * 用户模板携带内联 [DetailPageTemplate.html]；两者都命中时优先 assetPath。
     *
     * @return HTML 文档；模板类型非 HTML、内容为空或 assets 读取失败时返回 null
     */
    suspend fun loadTemplateHtml(template: DetailPageTemplate): String? = withContext(Dispatchers.IO) {
        if (template.type != DetailTemplateType.HTML) return@withContext null
        runCatching {
            if (template.assetPath.isNotBlank()) {
                appCtx.assets.open(template.assetPath).use { it.readBytes().toString(Charsets.UTF_8) }
            } else {
                template.html
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 按模板 id 查找，不存在时返回 null */
    fun getTemplateById(id: String): DetailPageTemplate? = cachedOrLoad().templates.firstOrNull { it.id == id }

    /** 用户模板重名判断（排除 [excludeId] 自身），保存前供 UI 层给出本地化提示 */
    fun isNameTaken(name: String, excludeId: String? = null): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return cachedOrLoad().templates.any {
            !it.builtin && it.id != excludeId && it.name == trimmed
        }
    }

    /**
     * 容错解析导入的模板 JSON 文本（导入功能用）。
     *
     * 兼容三种结构：单个模板对象、模板数组、管理页持久化文件 `{templates:[...]}`；
     * 字段缺失/非法的条目走与磁盘加载一致的逐字段兜底（[UserTemplateDto.toTemplate]），
     * 无法定位实体的条目直接丢弃。调用方仍需自行把结果转为用户模板
     * （重置 id/builtin、清空 assetPath、重名处理）后再入库。
     */
    fun parseImportedTemplates(text: String): List<DetailPageTemplate> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        // 持久化文件结构优先：`{templates:[...]}` 包一层 dto 解出列表
        val dtoList = if (trimmed.startsWith("{")) {
            runCatching {
                GSON.fromJsonObject<TemplateFileDto>(text).getOrNull()?.templates
            }.getOrNull()
        } else {
            null
        }
        val list = dtoList
            ?: GSON.fromJsonArrayOrObject<UserTemplateDto>(text).getOrNull().orEmpty()
        return list.mapNotNull { it.toTemplate() }
    }

    // ── 写 ──────────────────────────────────────────────────

    /**
     * 切换激活模板。成功（含从当前模板切到自身时直接返回）后发变更事件，
     * 已打开的详情页会重读激活模板并重组。
     *
     * @return id 是否命中某个模板
     */
    fun applyTemplate(id: String): Boolean {
        var changed = false
        synchronized(lock) {
            val state = cachedOrLoad()
            val target = state.templates.firstOrNull { it.id == id } ?: return false
            // 空文档的 HTML 模板不可激活（保存/加载期已拦截，这里是最后防线）
            if (target.isHtmlContentBlank()) return false
            if (state.activeId == id) return true
            persist(id, state.templates.filterNot { it.builtin })
            cache = Loaded(state.templates, id)
            changed = true
        }
        if (changed) notifyChanged()
        return true
    }

    /**
     * 新建或更新用户模板。
     *
     * @param template 待保存的模板（保存前内部会 [DetailPageTemplate.normalized]）
     * @param oldId 编辑既有模板时的原 id；null 表示新建（此时若 template.id 为空自动生成）
     * @throws IllegalStateException 模板名空白或与其他用户模板重名（UI 层应先用
     * [isNameTaken] 给出本地化提示，这里只是最后防线）
     */
    fun saveOrUpdate(template: DetailPageTemplate, oldId: String? = null) {
        val name = template.name.trim()
        require(name.isNotBlank()) { "detail page template name is blank" }
        val normalized = template.normalized().copy(name = name, builtin = false)
        if (normalized.isHtmlContentBlank()) {
            throw IllegalStateException("detail page html template has empty html: $name")
        }
        var notify = false
        synchronized(lock) {
            val state = cachedOrLoad()
            val targetId = oldId ?: template.id.ifBlank { newId() }
            val duplicated = state.templates.any {
                !it.builtin && it.id != targetId && it.name == name
            }
            if (duplicated) throw IllegalStateException("detail page template name duplicated: $name")
            val userTemplates = state.templates.filterNot { it.builtin }.toMutableList()
            val index = userTemplates.indexOfFirst { it.id == targetId }
            val saved = normalized.copy(id = targetId)
            if (index >= 0) userTemplates[index] = saved else userTemplates.add(saved)
            persist(state.activeId, userTemplates)
            cache = Loaded(builtinTemplates() + userTemplates, state.activeId)
            // 编辑中的是激活模板时才通知详情页，其余写入不影响正在渲染的页面
            notify = state.activeId == targetId
        }
        if (notify) notifyChanged()
    }

    /**
     * 复制模板（内置或用户模板均可）为新的用户模板，不改变激活状态。
     *
     * @throws IllegalStateException 新名称与既有用户模板重名
     */
    fun duplicate(template: DetailPageTemplate, newName: String): DetailPageTemplate {
        // 复制内置 HTML 模板时把 assets 文档物化进 html 字段，副本才可被用户编辑
        val materializedHtml = if (template.type == DetailTemplateType.HTML &&
            template.html.isBlank() && template.assetPath.isNotBlank()
        ) {
            readAssetHtmlSync(template.assetPath)
        } else {
            template.html
        }
        val copy = template.normalized()
            .copy(
                id = newId(),
                name = newName.trim(),
                builtin = false,
                html = materializedHtml,
                assetPath = if (materializedHtml.isNotBlank()) "" else template.assetPath,
            )
        saveOrUpdate(copy)
        return copy
    }

    /**
     * 删除模板，仅用户模板可删。被删的是激活模板时回退为默认模板并修复持久化，
     * 随后发变更事件让详情页立即回退。
     *
     * @return 是否发生了删除（内置模板或 id 不存在时为 false）
     */
    fun deleteTemplate(id: String): Boolean {
        var notify = false
        synchronized(lock) {
            val state = cachedOrLoad()
            val target = state.templates.firstOrNull { it.id == id } ?: return false
            if (target.builtin) return false
            val userTemplates = state.templates.filterNot { it.builtin || it.id == id }
            val nextActiveId = if (state.activeId == id) BUILTIN_DEFAULT_ID else state.activeId
            persist(nextActiveId, userTemplates)
            cache = Loaded(builtinTemplates() + userTemplates, nextActiveId)
            notify = state.activeId != nextActiveId
        }
        if (notify) notifyChanged()
        return true
    }

    /** 清空内存缓存（测试或外部直接改文件后使用），下次访问重新惰性加载 */
    fun clearCache() = synchronized(lock) { cache = null }

    /** 生成新的用户模板 id（内置模板使用固定 id，不会与该格式冲突） */
    fun newId(): String = "u${System.currentTimeMillis()}"

    // ── 内部实现 ─────────────────────────────────────────────

    private fun cachedOrLoad(): Loaded = synchronized(lock) {
        cache ?: readFromDisk().also { cache = it }
    }

    private fun readFromDisk(): Loaded {
        val file = File(configFilePath)
        val (userTemplates, activeId) = if (file.exists()) {
            runCatching {
                val dto = GSON.fromJsonObject<TemplateFileDto>(file.readText()).getOrThrow()
                dto.templates.orEmpty().mapNotNull { it.toTemplate() } to
                    (dto.activeId?.takeIf { it.isNotBlank() } ?: BUILTIN_DEFAULT_ID)
            }.getOrDefault(emptyList<DetailPageTemplate>() to BUILTIN_DEFAULT_ID)
        } else {
            emptyList<DetailPageTemplate>() to BUILTIN_DEFAULT_ID
        }
        val templates = builtinTemplates() + userTemplates
        val fixedActiveId = if (templates.any { it.id == activeId }) activeId else BUILTIN_DEFAULT_ID
        if (fixedActiveId != activeId) {
            // 激活模板缺失（文件损坏/外部改动），回退默认并修复持久化状态
            runCatching { persist(fixedActiveId, userTemplates) }
        }
        return Loaded(templates, fixedActiveId)
    }

    /** 同步读取 assets 内置 HTML 文档（仅复制内置模板时在 IO 线程调用） */
    private fun readAssetHtmlSync(assetPath: String): String = runCatching {
        appCtx.assets.open(assetPath).use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrDefault("")

    /**
     * 内置模板：始终由代码生成（名字随语言资源），不入盘。
     * 「默认」= 重构后的 Compose 原生界面；其余为 HTML 整页风格模板（文档存 assets）。
     */
    private fun builtinTemplates(): List<DetailPageTemplate> = builtinComposeTemplates() + builtinHtmlTemplates()

    private fun builtinComposeTemplates(): List<DetailPageTemplate> = listOf(
        DetailPageTemplate(
            id = BUILTIN_DEFAULT_ID,
            name = appCtx.getString(R.string.detail_template_default),
            builtin = true,
            type = DetailTemplateType.COMPOSE,
            sections = DetailSectionKey.values().map { SectionSpec(it) },
            nameFontSize = 18,
            infoFontSize = 13,
            introFontSize = 14,
        ),
    )

    /**
     * 内置 HTML 风格模板：整页 HTML/CSS/JS 文档存 assets，模板实体仅携带
     * [DetailPageTemplate.assetPath] 引用而非内联 html（大文档不入库），内容经
     * [loadTemplateHtml] 读取。不可删除/改名，可复制为用户模板（复制时物化 html）。
     * 文档内可用的变量与 JS 桥接口见帮助文档 detailPageHelp.md。
     */
    private fun builtinHtmlTemplates(): List<DetailPageTemplate> = listOf(
        htmlBuiltin(BUILTIN_HTML_ANIME_ID, R.string.detail_template_anime, "anime.html"),
        htmlBuiltin(BUILTIN_HTML_NEWSPAPER_ID, R.string.detail_template_newspaper, "newspaper.html"),
        htmlBuiltin(BUILTIN_HTML_MAGAZINE_ID, R.string.detail_template_magazine, "magazine.html"),
        htmlBuiltin(BUILTIN_HTML_NEON_ID, R.string.detail_template_neon, "neon.html"),
    )

    private fun htmlBuiltin(id: String, nameRes: Int, fileName: String) = DetailPageTemplate(
        id = id,
        name = appCtx.getString(nameRes),
        builtin = true,
        type = DetailTemplateType.HTML,
        html = "",
        assetPath = "$HTML_ASSET_DIR/$fileName",
    )

    /**
     * 原子写盘：先写同名 `.tmp` 临时文件再 rename 覆盖目标，
     * 避免写一半崩溃留下截断 JSON；rename 失败退回直接覆盖。
     */
    private fun persist(activeId: String, userTemplates: List<DetailPageTemplate>) {
        val dto = TemplateFileDto(
            templates = userTemplates.map { it.toDto() },
            activeId = activeId,
        )
        val json = GSON.toJson(dto)
        val tmpPath = "$configFilePath.tmp"
        FileUtils.delete(tmpPath)
        val tmp = FileUtils.createFileIfNotExist(tmpPath)
        tmp.writeText(json)
        val target = File(configFilePath)
        if (tmp.renameTo(target)) {
            return
        }
        FileUtils.delete(configFilePath)
        FileUtils.createFileIfNotExist(configFilePath).writeText(json)
        FileUtils.delete(tmpPath)
    }

    private fun notifyChanged() {
        postEvent(EventBus.DETAIL_PAGE_TEMPLATE_CHANGED, activeId())
    }

    // ── 持久化 DTO ───────────────────────────────────────────

    /**
     * JSON 文件结构。字段全部可空：GSON 反射绕过构造器，缺失字段为 null，
     * 解析后逐字段兜底，损坏/旧版文件不会抛出运行时空指针。
     */
    @Keep
    private data class TemplateFileDto(
        val templates: List<UserTemplateDto>? = null,
        val activeId: String? = null,
    )

    @Keep
    private data class UserTemplateDto(
        val id: String? = null,
        val name: String? = null,
        val type: String? = null,
        val sections: List<SectionDto>? = null,
        val nameFontSize: Int? = null,
        val infoFontSize: Int? = null,
        val introFontSize: Int? = null,
        val html: String? = null,
        val assetPath: String? = null,
    )

    @Keep
    private data class SectionDto(
        val key: String? = null,
        val visible: Boolean? = null,
    )

    private fun DetailPageTemplate.toDto() = UserTemplateDto(
        id = id,
        name = name,
        type = type.name,
        sections = sections.map { SectionDto(it.key.name, it.visible) },
        nameFontSize = nameFontSize,
        infoFontSize = infoFontSize,
        introFontSize = introFontSize,
        html = html.takeIf { it.isNotEmpty() },
        assetPath = assetPath.takeIf { it.isNotEmpty() },
    )

    /** 容错反序列化：非法 key/缺失字段逐项兜底，无法定位实体的条目直接丢弃 */
    private fun UserTemplateDto.toTemplate(): DetailPageTemplate? {
        val templateId = id?.takeIf { it.isNotBlank() } ?: return null
        val templateName = name?.takeIf { it.isNotBlank() } ?: return null
        // 旧 JSON 无 type 字段 → COMPOSE（升级安装后现有激活模板行为不变）；
        // 未知 type 值同样兜底为 COMPOSE
        val templateType = when (type?.uppercase()) {
            DetailTemplateType.HTML.name -> DetailTemplateType.HTML
            else -> DetailTemplateType.COMPOSE
        }
        val templateHtml = html.orEmpty()
        // 空文档的 HTML 模板无法渲染，直接丢弃（激活 id 缺失时加载期已回退默认）
        if (templateType == DetailTemplateType.HTML &&
            templateHtml.isBlank() && assetPath.isNullOrBlank()
        ) {
            return null
        }
        val parsedSections = sections.orEmpty().mapNotNull { section ->
            val key = DetailSectionKey.values().firstOrNull { it.name == section.key }
                ?: return@mapNotNull null
            SectionSpec(key, section.visible ?: true)
        }
        return DetailPageTemplate(
            id = templateId,
            name = templateName,
            builtin = false,
            type = templateType,
            sections = parsedSections,
            nameFontSize = nameFontSize ?: 18,
            infoFontSize = infoFontSize ?: 13,
            introFontSize = introFontSize ?: 14,
            html = templateHtml,
            assetPath = assetPath.orEmpty(),
        ).normalized()
    }
}
