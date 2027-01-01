package io.legado.app.ui.book.source.edit

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.ReadConstants
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.databinding.ActivityBookSourceEditBinding
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryColor
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.book.source.debug.BookSourceDebugActivity
import io.legado.app.ui.book.source.usedapi.SourceUsedApiActivity
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.hideSoftInput
import io.legado.app.ui.code.CodeEditLauncher
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.qrcode.QrCodeResult
import io.legado.app.ui.widget.dialog.UrlOptionDialog
import io.legado.app.ui.widget.dialog.SourceInfoDialog
import io.legado.app.ui.widget.dialog.VariableDialog
import io.legado.app.ui.widget.keyboard.KeyboardToolPop
import io.legado.app.ui.widget.recycler.NoChildScrollLinearLayoutManager
import io.legado.app.ui.widget.text.EditEntity
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.imeHeight
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.launch
import io.legado.app.utils.navigationBarHeight
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.share
import io.legado.app.utils.shareWithQr
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.model.debug.ToastContext
import io.legado.app.model.login.isLoginUiV2
import io.legado.app.model.debug.ToastSourceType
import io.legado.app.model.debug.ToastRuleType
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.views.bottomPadding

/**
 * 书源编辑Activity
 * 提供书源的增删改查功能，支持通过Tab页签切换不同规则模块进行编辑
 * 包含基本设置、搜索规则、发现规则、详情规则、目录规则、正文规则等
 */
class BookSourceEditActivity :
    VMBaseActivity<ActivityBookSourceEditBinding, BookSourceEditViewModel>(),
    KeyboardToolPop.CallBack,
    VariableDialog.Callback {

    override val binding by viewBinding(ActivityBookSourceEditBinding::inflate)
    override val viewModel by viewModels<BookSourceEditViewModel>()

    // RecyclerView适配器
    private val adapter by lazy { BookSourceEditAdapter() }
    // 各Tab页签对应的编辑实体列表
    private val sourceEntities: ArrayList<EditEntity> = ArrayList()    // 基本信息
    private val searchEntities: ArrayList<EditEntity> = ArrayList()    // 搜索规则
    private val exploreEntities: ArrayList<EditEntity> = ArrayList()   // 发现规则
    private val infoEntities: ArrayList<EditEntity> = ArrayList()      // 详情页规则
    private val tocEntities: ArrayList<EditEntity> = ArrayList()       // 目录页规则
    private val contentEntities: ArrayList<EditEntity> = ArrayList()   // 正文页规则

    // 段评规则（已废弃）
    // private val reviewEntities: ArrayList<EditEntity> = ArrayList()
    
    // 保存全屏编辑前的焦点EditText引用，用于返回时恢复光标位置
    private var lastFocusedEditText: EditText? = null
    private var lastFocusedFieldKey: String = ""
    private var lastFocusedTabKey: String = ""

    // 进行中的保存数量。用计数而不是布尔量：保存入口有「保存/调试/源所用API/登录/搜索」多个，
    // 并发发起时先完成的一次不能把守卫提前解除，否则另一次保存还在写库就允许退出，
    // 协程随 Activity 销毁被取消 → 数据丢失。所有读写都在主线程。
    private var pendingSaveCount = 0

    // 进入编辑页时加载的书源引用。
    // save() 成功后 viewModel.bookSource 会被替换为新对象（引用变化），
    // 以此区分"本次会话确实保存过书源"与"未修改直接返回"，
    // 避免后者误触发调用方（详情页/换源对话框/阅读页）的刷新逻辑。
    private var initialSource: BookSource? = null

    // 全屏编辑回传进行中的标志：从本页打开 CodeEditActivity 起，到回传结果处理完毕为止。
    // 期间发起的保存动作先挂起（saveOrDefer），等回传应用到实体后再执行，
    // 否则保存读到的还是旧实体值——表现为"改了但存的是旧内容"。
    private var pendingFullscreenResult = false
    private var deferredSaveAction: (() -> Unit)? = null

    // 回传后待执行的视觉刷新（数据已写入实体，只差画出来）
    private var pendingVisualRefresh: PendingFieldRefresh? = null

    /**
     * JS 书源兜底重定向。
     *
     * 本页不渲染任何内容，只把代码编辑页的结果（RESULT_OK / 取消）原样转给调用方，
     * 保证详情页、阅读页、换源对话框等依赖 ActivityResult 的入口行为不变。
     */
    private val jsSourceEditRedirect = registerForActivityResult(
        StartActivityContract(CodeEditActivity::class.java),
    ) { result ->
        setResult(result.resultCode, result.data)
        finish()
    }

    // 二维码扫描结果回调：用于从二维码导入书源
    private val qrCodeResult = registerForActivityResult(QrCodeResult()) {
        it ?: return@registerForActivityResult
        viewModel.importSource(it) { source ->
            upSourceView(source)
        }
    }
    // 文件选择回调：用于选择本地书源文件
    private val selectDoc = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (uri.isContentScheme()) {
                sendText(uri.toString())
            } else {
                sendText(uri.path.toString())
            }
        }
    }

    // 软键盘辅助工具栏
    private val softKeyboardTool by lazy {
        KeyboardToolPop(this, lifecycleScope, binding.root, this)
    }

    /**
     * Activity创建时调用
     * 初始化视图、加载数据、绑定书源
     */
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        // JS 单文件书源没有规则字段可填：任何入口进来都直接转到代码编辑页
        if (savedInstanceState == null && redirectToJsEditorIfNeeded(intent)) return
        softKeyboardTool.attachToWindow(window)
        initView()
        viewModel.initData(intent) {
            initialSource = viewModel.bookSource
            upSourceView(viewModel.bookSource)
            // 处理从源内容查询界面/「源所用API」跳转来的字段定位请求
            locateFieldFromIntent(intent)
        }
    }

    /**
     * 处理带 tabKey + fieldKey 的定位请求：切换到对应 tab 并聚焦字段输入框。
     */
    private fun locateFieldFromIntent(intent: Intent) {
        val tabKey = intent.getStringExtra("tabKey")
        val fieldKey = intent.getStringExtra("fieldKey")
        if (!tabKey.isNullOrBlank() && !fieldKey.isNullOrBlank()) {
            scrollToField(tabKey, fieldKey)
        }
    }

    /**
     * singleTask 复用已有实例时也会收到新 Intent，需重新读取定位参数并跳转。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask 复用时同样要拦住 JS 源：直接转代码编辑页
        if (redirectToJsEditorIfNeeded(intent)) return
        if (viewModel.bookSource != null) {
            locateFieldFromIntent(intent)
        }
    }

    /**
     * 长代码截断开关在"其他设置"里切换后，回到本页时刷新列表让超长字段
     * 在"截断预览 ↔ 全文"间切换。仅对比开关值、变化时整体重 bind：
     * bind 的 unchanged 优化会跳过未受影响字段，成本可忽略。
     */
    override fun onResume() {
        super.onResume()
        val truncateEnabled = AppConfig.sourceEditTruncateLongText
        if (truncateOnLastResume != null && truncateOnLastResume != truncateEnabled) {
            adapter.notifyDataSetChanged()
            // 重 bind 会把 tag3 清空但 bind 流程不触发高亮，双层 post 等布局完成后
            // 给可见字段恢复语法高亮（与 scrollToEntity 的双层 post 手法一致）
            binding.recyclerView.post {
                binding.recyclerView.post {
                    adapter.highlightVisibleItems()
                }
            }
        }
        truncateOnLastResume = truncateEnabled
    }

    // 上次可见时的截断开关值；null 表示尚未走过 onResume，不参与比较
    private var truncateOnLastResume: Boolean? = null

    /**
     * 窗口焦点回到本页时，执行全屏编辑回传后挂起的视觉刷新（见 updateEditEntityValue）。
     * 焦点移交意味着编辑器残存窗口已销毁，此时才让大字段重绑定冻结主线程，
     * 用户返回后的点击要么已在本页处理、要么排队等待，不会再被静默丢弃。
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyPendingVisualRefresh()
        }
    }

    /**
     * JS 单文件书源（mainJs 非空）一律转代码编辑页。
     *
     * @return true 表示已重定向，本页不要再做任何初始化
     */
    private fun redirectToJsEditorIfNeeded(sourceIntent: Intent): Boolean {
        val sourceUrl = sourceIntent.getStringExtra(BookSourceEditLauncher.EXTRA_SOURCE_URL)
            ?: return false
        if (sourceUrl.isBlank()) return false
        if (!BookSourceEditLauncher.isJsSource(sourceUrl)) return false
        jsSourceEditRedirect.launch {
            putExtra(CodeEditActivity.EXTRA_JS_SOURCE_URL, sourceUrl)
        }
        return true
    }

    /**
     * 页面创建完成后调用
     * 如果规则帮助不是最新版本，则显示帮助页面
     */
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (!LocalConfig.ruleHelpVersionIsLast) {
            showHelp("ruleHelp")
        }
    }

    /**
     * 创建选项菜单
     */
    // 书源编辑页溢出菜单很长，纳入「管理菜单」试点
    override val overflowMenuManaged = true

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.source_edit, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    /**
     * 菜单打开前动态调整菜单项可见性
     */
    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.findItem(R.id.menu_login)?.isVisible =
            !getSource().loginUrl.isNullOrBlank() || getSource().isLoginUiV2()
        // 只有单文件 JS 书源才有可编辑的 mainJs 脚本
        menu.findItem(R.id.menu_edit_js)?.isVisible = !getSource().mainJs.isNullOrBlank()
        menu.findItem(R.id.menu_auto_complete)?.isChecked = viewModel.autoComplete
        return super.onMenuOpened(featureId, menu)
    }

    /**
     * 全屏文本编辑器回调
     * 用于接收从 CodeEditActivity 返回的编辑后文本和光标位置
     */
    private val textEditLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            // 编辑后的文本内容
            val text = CodeEditLauncher.readText(data)
            // 字段标识，如 "author" 表示作者字段
            val fieldKey = data?.getStringExtra("fieldKey")
            // 板块标识，如 "info" 表示详情板块
            val tabKey = data?.getStringExtra("tabKey")
            val cursorPosition = data?.getIntExtra("cursorPosition", -1) ?: -1
            
            if (text != null && tabKey == "js" && fieldKey == "mainJs") {
                // JS 单文件书源的主脚本没有对应的规则输入框，直接写回当前编辑中的书源
                viewModel.bookSource?.mainJs = text
            } else if (text != null && !fieldKey.isNullOrEmpty() && !tabKey.isNullOrEmpty()) {
                updateEditEntityValue(tabKey, fieldKey, text, cursorPosition)
            } else if (!fieldKey.isNullOrEmpty() && !tabKey.isNullOrEmpty()) {
                scrollToField(tabKey, fieldKey, cursorPosition)
            } else if (text != null) {
                lastFocusedEditText?.let { editText ->
                    editText.setText(text)
                    if (cursorPosition in 0 ..< editText.text.length) {
                        editText.setSelection(cursorPosition)
                    }
                    editText.requestFocus()
                }
            } else if (cursorPosition >= 0) {
                lastFocusedEditText?.let { editText ->
                    if (cursorPosition in 0 ..< editText.text.length) {
                        editText.setSelection(cursorPosition)
                    }
                    editText.requestFocus()
                }
            }
        }
        // 回传处理完毕（无论成功与否，编辑器都已退出）：
        // 解除保存闸门并补执行挂起的保存动作（见 saveOrDefer）
        pendingFullscreenResult = false
        deferredSaveAction?.let { action ->
            deferredSaveAction = null
            action()
        }
    }

    /**
     * 根据tabKey和fieldKey更新对应的EditEntity值
     * 
     * @param tabKey 板块标识，用于确定在哪个列表中查找
     *               - "base": 基本信息（源地址、源名称等）
     *               - "search": 搜索规则
     *               - "explore": 发现规则
     *               - "info": 详情规则
     *               - "toc": 目录规则
     *               - "content": 正文规则
     * @param fieldKey 字段标识，如 "author" 表示作者，"name" 表示书名
     * @param value 要更新的值
     * @param cursorPosition 光标位置，用于返回后恢复光标
     */
    private fun updateEditEntityValue(tabKey: String, fieldKey: String, value: String, cursorPosition: Int = -1) {
        val entities = entitiesForTab(tabKey) ?: return
        val entity = entities.find { it.key == fieldKey } ?: return
        // 数据层立即生效：此后任何时机的保存（哪怕发生在视觉刷新之前）读到的都是回传后的新值
        entity.value = value
        // 视觉刷新推迟到窗口焦点回到本页（onWindowFocusChanged）再执行：
        // 重绑定超大字段会产生数百毫秒到数秒的主线程冻结，若发生在焦点移交前，
        // 编辑器残存窗口会吞掉用户返回后的第一次点击——表现为"立刻点保存没反应/静默不保存"。
        // 推迟后冻结发生在本页已获焦时，期间到达的点击只会排队，不会被丢弃。
        pendingVisualRefresh = PendingFieldRefresh(tabKey, fieldKey, cursorPosition, value)
        if (binding.recyclerView.hasWindowFocus()) {
            // 焦点已在本页（如进程重建后回放结果晚于焦点恢复）：立即刷新
            applyPendingVisualRefresh()
        }
    }

    /**
     * 待执行的回传视觉刷新。数据已写入实体，这里只负责把新值画出来（切 Tab / 重绑定 / 滚动定位 / 获焦）。
     */
    private fun applyPendingVisualRefresh() {
        val refresh = pendingVisualRefresh ?: return
        pendingVisualRefresh = null
        if (isFinishing || isDestroyed) return
        val tabPosition = getTabPosition(refresh.tabKey)
        if (binding.tabLayout.selectedTabPosition != tabPosition) {
            binding.tabLayout.selectTab(binding.tabLayout.getTabAt(tabPosition))
        }
        val entities = entitiesForTab(refresh.tabKey) ?: return
        val entity = entities.find { it.key == refresh.fieldKey } ?: return
        if (adapter.editEntities !== entities) {
            swapEditEntities(entities)
        }
        binding.recyclerView.post {
            // P4: 用增量更新替代 notifyDataSetChanged
            adapter.notifyItemRangeChanged(0, adapter.editEntities.size)
            scrollToEntity(entity, refresh.cursorPosition, refresh.value)
        }
    }

    private class PendingFieldRefresh(
        val tabKey: String,
        val fieldKey: String,
        val cursorPosition: Int,
        val value: String,
    )

    private fun scrollToField(
        tabKey: String,
        fieldKey: String,
        cursorPosition: Int = -1
    ) {
        val tabPosition = getTabPosition(tabKey)
        val entities = entitiesForTab(tabKey) ?: return

        val entity = entities.find { it.key == fieldKey } ?: return

        if (binding.tabLayout.selectedTabPosition != tabPosition) {
            binding.tabLayout.selectTab(binding.tabLayout.getTabAt(tabPosition))
        }
        if (adapter.editEntities !== entities) {
            swapEditEntities(entities)
        }
        binding.recyclerView.post {
            // P4: 用增量更新替代 notifyDataSetChanged
            adapter.notifyItemRangeChanged(0, adapter.editEntities.size)
            scrollToEntity(entity, cursorPosition, null)
        }
    }

    /**
     * 切换 Adapter 当前持有的编辑列表，并按新旧长度差异发出对应通知。
     *
     * 只发 notifyItemRangeChanged 而不处理长度增减，会让 RecyclerView 记录的条目数与 Adapter
     * 不一致（换到更短的列表时尤其明显），触发 Inconsistency detected 一类崩溃，
     * 因此列表替换必须走这里统一收口。
     */
    private fun swapEditEntities(entities: ArrayList<EditEntity>) {
        val oldSize = adapter.editEntities.size
        adapter.editEntities = entities
        val newSize = entities.size
        if (newSize > oldSize) {
            adapter.notifyItemRangeChanged(0, oldSize)
            adapter.notifyItemRangeInserted(oldSize, newSize - oldSize)
        } else if (newSize < oldSize) {
            adapter.notifyItemRangeChanged(0, newSize)
            adapter.notifyItemRangeRemoved(newSize, oldSize - newSize)
        } else {
            adapter.notifyItemRangeChanged(0, newSize)
        }
    }

    private fun entitiesForTab(tabKey: String): ArrayList<EditEntity>? {
        return when (tabKey) {
            "base" -> sourceEntities
            "search" -> searchEntities
            "explore" -> exploreEntities
            "info" -> infoEntities
            "toc" -> tocEntities
            "content" -> contentEntities
            else -> null
        }
    }

    private fun getTabPosition(tabKey: String): Int {
        return when (tabKey) {
            "search" -> 1
            "explore" -> 2
            "info" -> 3
            "toc" -> 4
            "content" -> 5
            else -> 0
        }
    }

    private fun scrollToEntity(entity: EditEntity, cursorPosition: Int, value: String?) {
        val position = adapter.editEntities.indexOf(entity)
        if (position < 0) return
        val layoutManager = binding.recyclerView.layoutManager
        if (layoutManager is LinearLayoutManager) {
            layoutManager.scrollToPositionWithOffset(position, 0)
        } else {
            binding.recyclerView.scrollToPosition(position)
        }
        // 超长字段处于截断预览（只读）态，只滚动定位：
        // 不能把全文灌回预览控件，也不能获焦（预览控件已禁用）
        if (BookSourceEditAdapter.isPreview(entity)) {
            return
        }
        // 双层 post 确保布局完成后再获焦，避免 onBindViewHolder.clearFocus() 冲突
        binding.recyclerView.post {
            binding.recyclerView.post {
                // position 是 post 之前算好的；期间若用户切了 Tab（列表已整体替换），
                // 这个位置对应的已是别的字段，回写会污染别的字段，必须重新校验
                if (adapter.editEntities.getOrNull(position) !== entity) return@post
                val viewHolder = binding.recyclerView.findViewHolderForAdapterPosition(position)
                if (viewHolder is BookSourceEditAdapter.MyViewHolder) {
                    val editText = viewHolder.binding.editText
                    value?.let {
                        if (editText.text.toString() != it) {
                            editText.setText(it)
                        }
                    }
                    editText.requestFocus()
                    val pos = if (cursorPosition >= 0) cursorPosition.coerceAtMost(editText.text.length) else 0
                    if (editText.text.isNotEmpty()) {
                        editText.setSelection(pos)
                    }
                }
            }
        }
    }

    /**
     * 打开指定字段的全屏编辑器（供列表内截断预览字段点击时调用）。
     * 传入 entity.value 全文，保存后通过 textEditLauncher 回传更新。
     */
    private fun openFullEdit(editEntity: EditEntity, tabKey: String = getCurrentTabKey()) {
        val intent = Intent(this, CodeEditActivity::class.java).apply {
            CodeEditLauncher.putText(this, editEntity.value ?: "")
            putExtra("title", editEntity.hint)
            putExtra("cursorPosition", 0)
            putExtra("sourceType", "bookSource")
            putExtra("sourceKey", getSource().bookSourceUrl)
            putExtra("fieldKey", editEntity.key)
            putExtra("tabKey", tabKey)
        }
        pendingFullscreenResult = true
        textEditLauncher.launch(intent)
    }

    /**
     * 编辑单文件 JS 书源的主脚本。
     *
     * 复用全屏代码编辑器，返回后写回 [BookSourceEditViewModel.bookSource]，
     * 由既有保存流程一起落库（保存时会带上 mainJs 列）。
     */
    private fun openJsSourceEdit() {
        val source = getSource()
        val script = source.mainJs ?: return
        val intent = Intent(this, CodeEditActivity::class.java).apply {
            CodeEditLauncher.putText(this, script)
            putExtra("title", "${source.bookSourceName}.js")
            putExtra("cursorPosition", 0)
            putExtra("sourceType", "bookSource")
            putExtra("sourceKey", source.bookSourceUrl)
            putExtra("fieldKey", "mainJs")
            putExtra("tabKey", "js")
        }
        pendingFullscreenResult = true
        textEditLauncher.launch(intent)
    }

    /**
     * 处理全屏编辑按钮点击
     * 将当前光标焦点的文本框内容打开到 CodeEditActivity 进行全屏编辑
     */
    private fun onFullEditClicked() {
        val view = window.decorView.findFocus()
        if (view is EditText && view.isAttachedToWindow) {
            lastFocusedEditText = view
            val hint = findParentTextInputLayout(view)?.hint?.toString()
            val currentText = view.text.toString()
            val fieldKey = view.getTag(R.id.tag) as? String ?: ""
            val tabKey = getCurrentTabKey()
            lastFocusedFieldKey = fieldKey
            lastFocusedTabKey = tabKey
            val intent = Intent(this, CodeEditActivity::class.java).apply {
                CodeEditLauncher.putText(this, currentText)
                putExtra("title", hint)
                putExtra("cursorPosition", view.selectionStart)
                putExtra("sourceType", "bookSource")
                putExtra("sourceKey", getSource().bookSourceUrl)
                putExtra("fieldKey", fieldKey)
                putExtra("tabKey", tabKey)
            }
            pendingFullscreenResult = true
            textEditLauncher.launch(intent)
        }
        else {
            // 焦点已随滚动丢失（字段被回收或滚出视口后清焦）：回退编辑最近聚焦的字段。
            // 按 key 从实体列表取内容，不引用已回收复用的控件，避免读到别的字段的内容
            if (lastFocusedFieldKey.isNotEmpty()) {
                val entity = entitiesForTab(lastFocusedTabKey)?.find { it.key == lastFocusedFieldKey }
                if (entity != null) {
                    openFullEdit(entity, lastFocusedTabKey)
                    return
                }
            }
            toastOnUi(R.string.please_focus_cursor_on_textbox)
        }
    }

    /**
     * 滚动停止后检查焦点字段是否已完全滚出可视区：是则清除焦点并收起键盘。
     * 否则键盘保持弹出，输入要么被写进看不见的字段，要么在字段被回收后无处落地，
     * 表现为"输入无效"；键盘收起后点击字段即可重新编辑。
     */
    private fun releaseFocusIfFieldScrolledAway() {
        val focused = window.decorView.findFocus() as? EditText ?: return
        if (binding.recyclerView.findContainingItemView(focused) == null) return
        val fieldLocation = IntArray(2)
        focused.getLocationOnScreen(fieldLocation)
        val rvLocation = IntArray(2)
        binding.recyclerView.getLocationOnScreen(rvLocation)
        val rvTop = rvLocation[1] + binding.recyclerView.paddingTop
        val rvBottom = rvLocation[1] + binding.recyclerView.height - binding.recyclerView.paddingBottom
        val fullyOut = fieldLocation[1] + focused.height <= rvTop || fieldLocation[1] >= rvBottom
        if (fullyOut) {
            focused.clearFocus()
            focused.hideSoftInput()
        }
    }

    /**
     * 获取当前选中的Tab对应的key
     * @return tabKey: "base", "search", "explore", "info", "toc", "content"
     */
    private fun getCurrentTabKey(): String {
        return when (binding.tabLayout.selectedTabPosition) {
            1 -> "search"
            2 -> "explore"
            3 -> "info"
            4 -> "toc"
            5 -> "content"
            else -> "base"
        }
    }

    /**
     * 处理选项菜单项点击事件
     */
    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_fullscreen_edit -> onFullEditClicked()

            R.id.menu_edit_js -> openJsSourceEdit()

            R.id.menu_edit_json -> showSourceJsonEdit()

            R.id.menu_save -> {
                saveOrDefer {
                    saveSource(getSource()) {
                        setResult(RESULT_OK, Intent().putExtra("origin", it.bookSourceUrl))
                        finish()
                    }
                }
            }

            R.id.menu_debug_source -> saveOrDefer { saveSource(getSource()) { source ->
                startActivity<BookSourceDebugActivity> {
                    putExtra("key", source.bookSourceUrl)
                }
            } }

            R.id.menu_used_api -> saveOrDefer { saveSource(getSource()) { source ->
                startActivity<SourceUsedApiActivity> {
                    putExtra("sourceUrl", source.bookSourceUrl)
                }
            } }

            R.id.menu_clear_cookie -> viewModel.clearCookie(getSource().bookSourceUrl)
            R.id.menu_auto_complete -> viewModel.autoComplete = !viewModel.autoComplete
            R.id.menu_copy_source -> sendToClip(GSON.toJson(getSource()))
            R.id.menu_paste_source -> viewModel.pasteSource { upSourceView(it) }
            R.id.menu_qr_code_camera -> qrCodeResult.launch()
            R.id.menu_share_str -> share(GSON.toJson(getSource()))
            R.id.menu_share_qr -> shareWithQr(
                GSON.toJson(getSource()),
                getString(R.string.share_book_source),
                ErrorCorrectionLevel.L
            )

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_source_info -> showSourceInfo()
            R.id.menu_help -> showHelp("ruleHelp")
            R.id.menu_login -> saveOrDefer { saveSource(getSource()) { source ->
                startActivity<SourceLoginActivity> {
                    putExtra("type", "bookSource")
                    putExtra("key", source.bookSourceUrl)
                }
            } }

            R.id.menu_set_source_variable -> setSourceVariable()
            R.id.menu_search -> saveOrDefer { saveSource(getSource()) { source ->
                SearchActivity.start(this, source)
            } }

        }
        return super.onCompatOptionsItemSelected(item)
    }

    /**
     * 初始化界面视图
     * 创建Tab页签、配置RecyclerView、设置窗口边距适配等
     */
    private fun initView() {
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_base)
        })
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_search)
        })
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_find)
        })
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_info)
        })
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_toc)
        })
        binding.tabLayout.addTab(binding.tabLayout.newTab().apply {
            setText(R.string.source_tab_content)
        })
        binding.recyclerView.setEdgeEffectColor(primaryColor)
        // P3: RecyclerView 高度为 match_parent，不受内容数量影响
        binding.recyclerView.setHasFixedSize(true)
        binding.recyclerView.setItemViewCacheSize(15)
        binding.recyclerView.recycledViewPool.setMaxRecycledViews(0, 15)
        // 关闭条目动画：列表内容按 Tab 整体替换，条目身份（字段）完全变掉，动画没有信息量。
        // 保留默认 DefaultItemAnimator 会有两个代价：
        // 1) notifyItemRangeChanged 触发 change 动画，RecyclerView 会为被更新的位置另建 ViewHolder
        //    并把旧 ViewHolder 挂进动画队列；下一次 notify/scroll 与动画回调交错时，
        //    DefaultItemAnimator 会对仍处于 attached 状态的 View 调 recycle，
        //    抛 IllegalArgumentException: Scrapped or attached views may not be recycled（Tab 切换/保存后闪退）。
        // 2) 另建 ViewHolder 会让 bind() 里的"key/value 未变则跳过 setText"优化失效（新 holder 无历史记录），
        //    长文本又会全文重新排版，Tab 切换反而更慢。
        binding.recyclerView.itemAnimator = null
        // 预览模式（超长文本截断显示）的字段被点击时打开全屏编辑
        adapter.onRequestFullEdit = { entity -> openFullEdit(entity) }
        if (AppConfig.sourceEditMaxLine < 999) {
            binding.recyclerView.layoutManager = NoChildScrollLinearLayoutManager(this)
        }
        binding.recyclerView.adapter = adapter
        // 字段快速定位条：点击跳到对应规则、滚动反向高亮当前字段
        binding.fieldNav.attachToRecyclerView(binding.recyclerView)
        adapter.onFocusedFieldRecycled = {
            // 焦点字段被列表回收：收起键盘，避免输入被静默写进看不见的字段或直接丢弃。
            // 此时窗口焦点可能仍指向已脱离的控件（token 失效），用 RecyclerView 的 token 收键盘
            binding.recyclerView.hideSoftInput()
        }
        binding.recyclerView.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            if (newFocus is EditText) {
                // 记录最近聚焦的字段：字段随滚动被回收后焦点会丢失，
                // 全屏编辑等入口需要按 key 回退到这个字段
                lastFocusedEditText = newFocus
                lastFocusedFieldKey = newFocus.getTag(R.id.tag) as? String ?: ""
                lastFocusedTabKey = getCurrentTabKey()
                newFocus.postDelayed({ sendText("") }, ReadConstants.EDIT_FOCUS_DELAY_MS)
            }
        }
        binding.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    releaseFocusIfFieldScrolledAway()
                }
            }
        })
        binding.tabLayout.setBackgroundColor(backgroundColor)
        binding.tabLayout.setSelectedTabIndicatorColor(accentColor)
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabReselected(tab: TabLayout.Tab?) {

            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {

            }

            override fun onTabSelected(tab: TabLayout.Tab?) {
                setEditEntities(tab?.position)
            }
        })
        binding.recyclerView.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            val navigationBarHeight = windowInsets.navigationBarHeight
            val imeHeight = windowInsets.imeHeight
            view.bottomPadding = if (imeHeight == 0) navigationBarHeight else 0
            softKeyboardTool.initialPadding = imeHeight
            windowInsets
        }
        binding.cbNextPageLazyLoad.setOnCheckedChangeListener { buttonView, isChecked ->
            if (isChecked) {
                val nextContentUrl = contentEntities.find { it.key == "nextContentUrl" }?.value
                if (nextContentUrl.isNullOrBlank()) {
                    toastOnUi(
                        "未填正文下一页规则",
                        ToastContext(
                            activityName = "BookSourceEditActivity",
                            sourceName = viewModel.bookSource?.bookSourceName,
                            sourceType = ToastSourceType.BOOK,
                            ruleType = ToastRuleType.CONTENT
                        )
                    )
                    buttonView.isChecked = false
                }
            }
        }
    }

    /**
     * 返回键退出逻辑
     * 如果有未保存的修改，弹出确认对话框
     */
    override fun finish() {
        if (pendingSaveCount > 0) {
            // 保存正在进行中，阻止退出，避免协程被取消导致数据丢失
            toastOnUi(R.string.save_ing)
            return
        }
        val source = getSource()
        if (!source.equal(viewModel.bookSource ?: BookSource())) {
            alert(R.string.exit) {
                setMessage(R.string.exit_no_save)
                positiveButton(R.string.yes)
                negativeButton(R.string.no) {
                    super.finish()
                }
            }
        } else {
            // 数据与 viewModel.bookSource 一致，说明保存已落库（execute 块已执行 bookSource = source）。
            // 正常路径由保存成功回调负责 setResult + finish；这里是兜底补设，
            // 覆盖"已保存但结果没能送达调用方"的异常路径（如保存完成后界面被系统回收）。
            // 仅当本次会话确实保存过书源（bookSource 引用已更新）才补设，
            // 未修改直接返回时保持默认 RESULT_CANCELED，
            // 避免误触发详情页 refreshBook、换源对话框自动搜索等刷新逻辑。
            if (viewModel.bookSource !== initialSource) {
                viewModel.bookSource?.let {
                    setResult(RESULT_OK, Intent().putExtra("origin", it.bookSourceUrl))
                }
            }
            super.finish()
        }
    }

    /**
     * Activity销毁时释放资源
     */
    override fun onDestroy() {
        super.onDestroy()
        softKeyboardTool.dismiss()
    }

    /**
     * 根据Tab页签位置切换对应的编辑实体列表
     * @param tabPosition Tab索引：0=基本信息, 1=搜索, 2=发现, 3=详情, 4=目录, 5=正文
     */
    private fun setEditEntities(tabPosition: Int?) {
        adapter.cancelAllPendingHighlights()
        // P4: 用增量更新替代 notifyDataSetChanged
        val entities = when (tabPosition) {
            1 -> searchEntities
            2 -> exploreEntities
            3 -> infoEntities
            4 -> tocEntities
            5 -> contentEntities
//            6 -> reviewEntities
            else -> sourceEntities
        }
        swapEditEntities(entities)
        binding.recyclerView.scrollToPosition(0)
        binding.fieldNav.setLabels(
            entities.map { it.hint.replace(Regex("[（(].+?[）)]"), "").trim() }
        )
        binding.recyclerView.post {
            adapter.highlightVisibleItems()
        }
        window.decorView.rootView.clearFocus()
    }

    /**
     * 将书源数据绑定到界面各Tab页签的编辑列表中
     * @param bookSource 要显示的书源对象
     */
    private fun upSourceView(bookSource: BookSource?) {
        val bs = bookSource ?: BookSource()
        bs.let {
            binding.cbIsEnable.isChecked = it.enabled
            binding.cbIsEnableExplore.isChecked = it.enabledExplore
            binding.cbIsEnableCookie.isChecked = it.enabledCookieJar ?: false
            binding.spType.setSelection(
                when (it.bookSourceType) {
                    BookSourceType.video -> 4
                    BookSourceType.file -> 3
                    BookSourceType.image -> 2
                    BookSourceType.audio -> 1
                    else -> 0
                }
            )
            binding.cbIsEventListener.isChecked = it.eventListener
            binding.cbIsCustomButton.isChecked = it.customButton
        }
        // 基本信息
        sourceEntities.clear()
        sourceEntities.apply {
            add(EditEntity("bookSourceUrl", bs.bookSourceUrl, R.string.source_url))
            add(EditEntity("bookSourceName", bs.bookSourceName, R.string.source_name))
            add(EditEntity("bookSourceGroup", bs.bookSourceGroup, R.string.source_group))
            add(EditEntity("bookSourceComment", bs.bookSourceComment, R.string.comment))
            add(EditEntity("loginUrl", bs.loginUrl, R.string.login_url))
            add(EditEntity("loginUi", bs.loginUi, R.string.login_ui))
            add(EditEntity("loginCheckJs", bs.loginCheckJs, R.string.login_check_js))
            add(EditEntity("coverDecodeJs", bs.coverDecodeJs, R.string.cover_decode_js))
            add(EditEntity("bookUrlPattern", bs.bookUrlPattern, R.string.book_url_pattern))
            add(EditEntity("header", bs.header, R.string.source_http_header))
            add(EditEntity("variableComment", bs.variableComment, R.string.variable_comment))
            add(EditEntity("concurrentRate", bs.concurrentRate, R.string.concurrent_rate))
            add(EditEntity("jsLib", bs.jsLib, "jsLib"))
        }
        // 搜索
        val sr = bs.getSearchRule()
        searchEntities.clear()
        searchEntities.apply {
            add(EditEntity("searchUrl", bs.searchUrl, R.string.r_search_url))
            add(EditEntity("checkKeyWord", sr.checkKeyWord, R.string.check_key_word))
            add(EditEntity("bookList", sr.bookList, R.string.r_book_list))
            add(EditEntity("name", sr.name, R.string.r_book_name))
            add(EditEntity("author", sr.author, R.string.r_author))
            add(EditEntity("kind", sr.kind, R.string.rule_book_kind))
            add(EditEntity("wordCount", sr.wordCount, R.string.rule_word_count))
            add(EditEntity("lastChapter", sr.lastChapter, R.string.rule_last_chapter))
            add(EditEntity("intro", sr.intro, R.string.rule_book_intro))
            add(EditEntity("coverUrl", sr.coverUrl, R.string.rule_cover_url))
            add(EditEntity("bookUrl", sr.bookUrl, R.string.r_book_url))
        }
        // 发现
        val er = bs.getExploreRule()
        exploreEntities.clear()
        exploreEntities.apply {
            add(EditEntity("exploreUrl", bs.exploreUrl, R.string.r_find_url))
            add(EditEntity("bookList", er.bookList, R.string.r_book_list))
            add(EditEntity("name", er.name, R.string.r_book_name))
            add(EditEntity("author", er.author, R.string.r_author))
            add(EditEntity("kind", er.kind, R.string.rule_book_kind))
            add(EditEntity("wordCount", er.wordCount, R.string.rule_word_count))
            add(EditEntity("lastChapter", er.lastChapter, R.string.rule_last_chapter))
            add(EditEntity("intro", er.intro, R.string.rule_book_intro))
            add(EditEntity("coverUrl", er.coverUrl, R.string.rule_cover_url))
            add(EditEntity("bookUrl", er.bookUrl, R.string.r_book_url))
        }
        // 详情页
        val ir = bs.getBookInfoRule()
        infoEntities.clear()
        infoEntities.apply {
            add(EditEntity("init", ir.init, R.string.rule_book_info_init))
            add(EditEntity("name", ir.name, R.string.r_book_name))
            add(EditEntity("author", ir.author, R.string.r_author))
            add(EditEntity("kind", ir.kind, R.string.rule_book_kind))
            add(EditEntity("wordCount", ir.wordCount, R.string.rule_word_count))
            add(EditEntity("lastChapter", ir.lastChapter, R.string.rule_last_chapter))
            add(EditEntity("intro", ir.intro, R.string.rule_book_intro))
            add(EditEntity("coverUrl", ir.coverUrl, R.string.rule_cover_url))
            add(EditEntity("tocUrl", ir.tocUrl, R.string.rule_toc_url))
            add(EditEntity("canReName", ir.canReName, R.string.rule_can_re_name))
            add(EditEntity("downloadUrls", ir.downloadUrls, R.string.download_url_rule))
        }
        // 目录页
        val tr = bs.getTocRule()
        tocEntities.clear()
        tocEntities.apply {
            add(EditEntity("preUpdateJs", tr.preUpdateJs, R.string.pre_update_js))
            add(EditEntity("chapterList", tr.chapterList, R.string.rule_chapter_list))
            add(EditEntity("chapterName", tr.chapterName, R.string.rule_chapter_name))
            add(EditEntity("chapterUrl", tr.chapterUrl, R.string.rule_chapter_url))
            add(EditEntity("formatJs", tr.formatJs, R.string.format_js_rule))
            add(EditEntity("isVolume", tr.isVolume, R.string.rule_is_volume))
            add(EditEntity("updateTime", tr.updateTime, R.string.rule_update_time))
            add(EditEntity("isVip", tr.isVip, R.string.rule_is_vip))
            add(EditEntity("isPay", tr.isPay, R.string.rule_is_pay))
            add(EditEntity("nextTocUrl", tr.nextTocUrl, R.string.rule_next_toc_url))
        }
        // 正文页
        val cr = bs.getContentRule()
        contentEntities.clear()
        contentEntities.apply {
            add(EditEntity("content", cr.content, R.string.rule_book_content))
            add(EditEntity("nextContentUrl", cr.nextContentUrl, R.string.rule_next_content))
            add(EditEntity("subContent", cr.subContent, R.string.rule_sub_content))
            add(EditEntity("replaceRegex", cr.replaceRegex, R.string.rule_replace_regex))
            add(EditEntity("title", cr.title, R.string.rule_chapter_name))
            add(EditEntity("sourceRegex", cr.sourceRegex, R.string.rule_source_regex))
            add(EditEntity("imageStyle", cr.imageStyle, R.string.rule_image_style))
            add(EditEntity("imageDecode", cr.imageDecode, R.string.rule_image_decode))
            add(EditEntity("webJs", cr.webJs, R.string.rule_web_js))
            add(EditEntity("payAction", cr.payAction, R.string.rule_pay_action))
            add(EditEntity("callBackJs", cr.callBackJs, R.string.rule_call_back))
        }
        binding.cbNextPageLazyLoad.isChecked = bs.nextPageLazyLoad
        // 段评
//        val rr = bs.getReviewRule()
//        reviewEntities.clear()
//        reviewEntities.apply {
//            add(EditEntity("reviewUrl", rr.reviewUrl, R.string.rule_review_url))
//            add(EditEntity("avatarRule", rr.avatarRule, R.string.rule_avatar))
//            add(EditEntity("contentRule", rr.contentRule, R.string.rule_review_content))
//            add(EditEntity("postTimeRule", rr.postTimeRule, R.string.rule_post_time))
//            add(EditEntity("reviewQuoteUrl", rr.reviewQuoteUrl, R.string.rule_review_quote))
//            add(EditEntity("voteUpUrl", rr.voteUpUrl, R.string.review_vote_up))
//            add(EditEntity("voteDownUrl", rr.voteDownUrl, R.string.review_vote_down))
//            add(EditEntity("postReviewUrl", rr.postReviewUrl, R.string.post_review_url))
//            add(EditEntity("postQuoteUrl", rr.postQuoteUrl, R.string.post_quote_url))
//            add(EditEntity("deleteUrl", rr.deleteUrl, R.string.delete_review_url))
//        }
        binding.tabLayout.selectTab(binding.tabLayout.getTabAt(0))
        setEditEntities(0)
    }

    /**
     * 全屏编辑回传期间的保存闸门。
     *
     * 编辑器保存返回后、回传结果处理完毕前，`getSource()` 读到的还是旧实体值；
     * 此时若执行保存，会把旧内容存进库并关页，用户的改动被静默丢弃。
     * 因此回传未处理完时把保存动作挂起，回传处理完毕（textEditLauncher 回调末尾）
     * 再执行——此时实体已是新值。
     */
    private fun saveOrDefer(action: () -> Unit) {
        if (pendingFullscreenResult) {
            deferredSaveAction = action
            return
        }
        action()
    }

    /**
     * 保存闸门：所有会写库的入口（保存/调试/源所用API/登录/搜索/设置源变量）统一先经过这里。
     *
     * 检测待保存地址是否命中列表中"另一条"已存在的书源——命中则弹覆盖警告，
     * 用户确认后才真正保存，取消则中止（调试/登录/搜索等入口因此不会跳转）。
     * bookSourceUrl 是主键，未改地址时命中的就是本条源自身，无覆盖风险，直接放行不查询。
     */
    private fun saveSource(
        source: BookSource,
        onSuccess: ((BookSource) -> Unit)? = null
    ) {
        val url = source.bookSourceUrl
        val originalUrl = viewModel.bookSource?.bookSourceUrl
        if (url.isBlank() || url == originalUrl) {
            performSave(source, onSuccess)
            return
        }
        // 经 ViewModel 的 execute 链（协程写在 VM 内，UI 不直连 DAO）：block 默认在 IO 上跑、回调回 Main；
        // Coroutine 对 CancellationException 直接重抛、且仅在 scope 活跃时派发回调，取消不会被当作错误
        viewModel.execute { viewModel.findByUrl(url) }
            .onSuccess { existing ->
                // 回调在 Main 且 Coroutine 仅在 scope 活跃时派发；为保险仍防一道销毁守卫
                if (isFinishing || isDestroyed) return@onSuccess
                if (existing != null) {
                    // 回收站停用时覆盖等于永久丢弃，弹窗补不可恢复提醒
                    val binHint = if (AppConfig.sourceRecycleBinEnabled) "" else
                        "\n\n" + getString(R.string.overwrite_irrecoverable_hint)
                    alert(R.string.source_url_duplicate_title) {
                        setMessage(
                            getString(
                                R.string.source_url_duplicate_cover_msg,
                                existing.bookSourceName.ifBlank { url }
                            ) + binHint
                        )
                        positiveButton(R.string.overwrite) { performSave(source, onSuccess) }
                        negativeButton(R.string.cancel)
                    }
                } else {
                    performSave(source, onSuccess)
                }
            }
            .onError {
                // 检测本身绝不能阻断保存：查询异常走此分支照常保存
                if (isFinishing || isDestroyed) return@onError
                performSave(source, onSuccess)
            }
    }

    /**
     * 真正执行保存。URL 变更时的书籍迁移在 ViewModel 的保存协程内完成，
     * 这里只负责保存计数与成功回调：
     * 保存期间保持 pendingSaveCount > 0（阻止退出导致协程被取消），
     * 迁移完成、结果回传与计数复位在同一批执行，成功回调不会再丢。
     */
    private fun performSave(
        source: BookSource,
        onSuccess: ((BookSource) -> Unit)? = null
    ) {
        pendingSaveCount++
        // 每次保存只结算一次：成功回调与 finally 都会走 settle，
        // 先到的一方扣减计数，避免计数被同一次保存重复扣减
        var settled = false
        fun settle(savedSource: BookSource?) {
            if (settled) return
            settled = true
            pendingSaveCount--
            if (savedSource != null) {
                onSuccess?.invoke(savedSource)
            }
        }
        viewModel.save(source, { settle(null) }) { savedSource ->
            // 修复竞态：Coroutine 的 onSuccess 先于 onFinally 执行，
            // 若不在此先扣减计数，onSuccess 内触发的 finish() 会被守卫拦截，
            // 导致保存成功后 Activity 不退出。
            settle(savedSource)
        }
    }

    /**
     * 从界面各Tab页签中收集书源数据并构建BookSource对象
     * @return 构建好的书源对象
     */
    private fun getSource(): BookSource {
        val source = viewModel.bookSource?.copy() ?: BookSource()
        source.enabled = binding.cbIsEnable.isChecked
        source.enabledExplore = binding.cbIsEnableExplore.isChecked
        source.enabledCookieJar = binding.cbIsEnableCookie.isChecked
        source.bookSourceType = when (binding.spType.selectedItemPosition) {
            4 -> BookSourceType.video
            3 -> BookSourceType.file
            2 -> BookSourceType.image
            1 -> BookSourceType.audio
            else -> BookSourceType.default
        }
        source.eventListener = binding.cbIsEventListener.isChecked
        source.customButton = binding.cbIsCustomButton.isChecked
        source.nextPageLazyLoad = binding.cbNextPageLazyLoad.isChecked
        val searchRule = SearchRule()
        val exploreRule = ExploreRule()
        val bookInfoRule = BookInfoRule()
        val tocRule = TocRule()
        val contentRule = ContentRule()
//        val reviewRule = ReviewRule()
        sourceEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "bookSourceUrl" -> source.bookSourceUrl = it.value ?: ""
                "bookSourceName" -> source.bookSourceName = it.value ?: ""
                "bookSourceGroup" -> source.bookSourceGroup = it.value
                "loginUrl" -> source.loginUrl = it.value
                "loginUi" -> source.loginUi = it.value
                "loginCheckJs" -> source.loginCheckJs = it.value
                "coverDecodeJs" -> source.coverDecodeJs = it.value
                "bookUrlPattern" -> source.bookUrlPattern = it.value
                "header" -> source.header = it.value
                "bookSourceComment" -> source.bookSourceComment = it.value
                "concurrentRate" -> source.concurrentRate = it.value
                "variableComment" -> source.variableComment = it.value
                "jsLib" -> source.jsLib = it.value
            }
        }
        searchEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "searchUrl" -> source.searchUrl = it.value
                "checkKeyWord" -> searchRule.checkKeyWord = it.value
                "bookList" -> searchRule.bookList = it.value
                "name" -> searchRule.name =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "author" -> searchRule.author =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "kind" -> searchRule.kind =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "intro" -> searchRule.intro =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

//                "updateTime" -> searchRule.updateTime =
//                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "wordCount" -> searchRule.wordCount =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "lastChapter" -> searchRule.lastChapter =
                    viewModel.ruleComplete(it.value, searchRule.bookList)

                "coverUrl" -> searchRule.coverUrl =
                    viewModel.ruleComplete(it.value, searchRule.bookList, 3)

                "bookUrl" -> searchRule.bookUrl =
                    viewModel.ruleComplete(it.value, searchRule.bookList, 2)
            }
        }
        exploreEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "exploreUrl" -> source.exploreUrl = it.value
                "bookList" -> exploreRule.bookList = it.value
                "name" -> exploreRule.name =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "author" -> exploreRule.author =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "kind" -> exploreRule.kind =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "intro" -> exploreRule.intro =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

//                "updateTime" -> exploreRule.updateTime =
//                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "wordCount" -> exploreRule.wordCount =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "lastChapter" -> exploreRule.lastChapter =
                    viewModel.ruleComplete(it.value, exploreRule.bookList)

                "coverUrl" -> exploreRule.coverUrl =
                    viewModel.ruleComplete(it.value, exploreRule.bookList, 3)

                "bookUrl" -> exploreRule.bookUrl =
                    viewModel.ruleComplete(it.value, exploreRule.bookList, 2)
            }
        }
        infoEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "init" -> bookInfoRule.init = it.value
                "name" -> bookInfoRule.name = viewModel.ruleComplete(it.value, bookInfoRule.init)
                "author" -> bookInfoRule.author =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)

                "kind" -> bookInfoRule.kind =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)

                "intro" -> bookInfoRule.intro =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)

//                "updateTime" -> bookInfoRule.updateTime =
//                    viewModel.ruleComplete(it.value, bookInfoRule.init)

                "wordCount" -> bookInfoRule.wordCount =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)

                "lastChapter" -> bookInfoRule.lastChapter =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)

                "coverUrl" -> bookInfoRule.coverUrl =
                    viewModel.ruleComplete(it.value, bookInfoRule.init, 3)

                "tocUrl" -> bookInfoRule.tocUrl =
                    viewModel.ruleComplete(it.value, bookInfoRule.init, 2)

                "canReName" -> bookInfoRule.canReName = it.value
                "downloadUrls" -> bookInfoRule.downloadUrls =
                    viewModel.ruleComplete(it.value, bookInfoRule.init)
            }
        }
        tocEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "preUpdateJs" -> tocRule.preUpdateJs = it.value
                "chapterList" -> tocRule.chapterList = it.value
                "chapterName" -> tocRule.chapterName =
                    viewModel.ruleComplete(it.value, tocRule.chapterList)

                "chapterUrl" -> tocRule.chapterUrl =
                    viewModel.ruleComplete(it.value, tocRule.chapterList, 2)

                "formatJs" -> tocRule.formatJs = it.value
                "isVolume" -> tocRule.isVolume = it.value
                "updateTime" -> tocRule.updateTime = it.value
                "isVip" -> tocRule.isVip = it.value
                "isPay" -> tocRule.isPay = it.value
                "nextTocUrl" -> tocRule.nextTocUrl =
                    viewModel.ruleComplete(it.value, tocRule.chapterList, 2)
            }
        }
        contentEntities.forEach {
            it.value = it.value?.takeIf { s -> s.isNotBlank() }
            when (it.key) {
                "content" -> contentRule.content = viewModel.ruleComplete(it.value)
                "nextContentUrl" -> contentRule.nextContentUrl =
                    viewModel.ruleComplete(it.value, type = 2)
                "subContent" -> contentRule.subContent = viewModel.ruleComplete(it.value)
                "title" -> contentRule.title = viewModel.ruleComplete(it.value)

                "webJs" -> contentRule.webJs = it.value
                "sourceRegex" -> contentRule.sourceRegex = it.value
                "replaceRegex" -> contentRule.replaceRegex = it.value
                "imageStyle" -> contentRule.imageStyle = it.value
                "imageDecode" -> contentRule.imageDecode = it.value
                "payAction" -> contentRule.payAction = it.value
                "callBackJs" -> contentRule.callBackJs = it.value
            }
        }
//        reviewEntities.forEach {
//            when (it.key) {
//                "reviewUrl" -> reviewRule.reviewUrl = it.value
//                "avatarRule" -> reviewRule.avatarRule =
//                    viewModel.ruleComplete(it.value, reviewRule.reviewUrl, 3)
//
//                "contentRule" -> reviewRule.contentRule =
//                    viewModel.ruleComplete(it.value, reviewRule.reviewUrl)
//
//                "postTimeRule" -> reviewRule.postTimeRule =
//                    viewModel.ruleComplete(it.value, reviewRule.reviewUrl)
//
//                "reviewQuoteUrl" -> reviewRule.reviewQuoteUrl =
//                    viewModel.ruleComplete(it.value, reviewRule.reviewUrl, 2)
//
//                "voteUpUrl" -> reviewRule.voteUpUrl = it.value
//                "voteDownUrl" -> reviewRule.voteDownUrl = it.value
//                "postReviewUrl" -> reviewRule.postReviewUrl = it.value
//                "postQuoteUrl" -> reviewRule.postQuoteUrl = it.value
//                "deleteUrl" -> reviewRule.deleteUrl = it.value
//            }
//        }
        source.ruleSearch = searchRule
        source.ruleExplore = exploreRule
        source.ruleBookInfo = bookInfoRule
        source.ruleToc = tocRule
        source.ruleContent = contentRule
//        source.ruleReview = reviewRule
        return source
    }

    /**
     * 弹出分组选择对话框
     */
    private fun alertGroups() {
        lifecycleScope.launch {
            val groups = withContext(IO) {
                appDb.bookSourceDao.allGroups()
            }
            selector(groups) { _, s, _ ->
                sendText(s)
            }
        }
    }

    /**
     * 根据当前焦点的文本框类型动态生成帮助操作列表
     * 例如：分组字段显示"插入分组"，其他字段显示"选择文件"
     */
    override fun helpActions(): List<SelectItem<String>> {
        val helpActions = arrayListOf(
            SelectItem("插入URL参数", "urlOption"),
            SelectItem("书源教程", "ruleHelp"),
            SelectItem("js教程", "jsHelp"),
            SelectItem("正则教程", "regexHelp"),
        )
        val view = window.decorView.findFocus()
        if (view is EditText) {
            when (view.getTag(R.id.tag)) {
                "bookSourceGroup" -> {
                    helpActions.add(
                        SelectItem("插入分组", "addGroup")
                    )
                }

                else -> {
                    helpActions.add(
                        SelectItem("选择文件", "selectFile")
                    )
                }
            }
        }
        return helpActions
    }

    /**
     * 处理帮助操作的选择事件
     * @param action 操作标识符
     */
    override fun onHelpActionSelect(action: String) {
        when (action) {
            "addGroup" -> alertGroups()
            "urlOption" -> UrlOptionDialog(this) { sendText(it) }.show()
            "ruleHelp" -> showHelp("ruleHelp")
            "jsHelp" -> showHelp("jsHelp")
            "regexHelp" -> showHelp("regexHelp")
            "selectFile" -> selectDoc.launch {
                mode = HandleFileContract.FILE
            }
        }
    }

    override fun sendText(text: String) {
        val view = window.decorView.findFocus()
        if (view is EditText) {
            var start = view.selectionStart
            var end = view.selectionEnd
            if (start > end) {
                val temp = start
                start = end
                end = temp
            }
            if (text.isNotEmpty()) {
                val edit = view.editableText//获取EditText的文字
                if (start < 0 || start >= edit.length) {
                    edit.append(text)
                } else {
                    edit.replace(start, end, text)//光标所在位置插入文字
                }
            }
            if (AppConfig.sourceEditMaxLine >= 999) {
                view.post {
                    val layout = view.layout ?: return@post
                    val line = layout.getLineForOffset(end)
                    // 超长字段被 maxLines 截断后控件内部可滚动，光标行可能不在控件可见窗口内，
                    // 先把内部滚动归位到光标，否则后续坐标对整页判断毫无意义
                    view.bringPointIntoView(end)
                    val editTextLocation = IntArray(2)
                    view.getLocationOnScreen(editTextLocation)
                    val recyclerViewLocation = IntArray(2)
                    binding.recyclerView.getLocationOnScreen(recyclerViewLocation)
                    // 光标行在控件内的 Y = 行顶部 + 内边距 - 控件内部滚动量。
                    // 漏减 scrollY 会把光标算进全文排版坐标系（数值可达数千像素，
                    // 触发整页跳到底部）；漏加 paddingTop 会对视口边缘行产生 1px 级
                    // 误判（触发整页跳到顶部）。
                    val cursorYInEditText = view.totalPaddingTop + layout.getLineTop(line) - view.scrollY
                    // 光标相对于RecyclerView的位置
                    val cursorYInRecyclerView = editTextLocation[1] + cursorYInEditText - recyclerViewLocation[1]
                    // 可见范围取 RecyclerView 实际内容区（底部随 insets 变化：键盘弹出时
                    // bottomPadding 被置 0，窗口已收缩到键盘上方），不能用固定 -120 经验值，
                    // 否则真实可见的底部区域会被误判为不可见。
                    // 半行高容差吸收视口边缘的取整偏差，避免 1px 级裁剪触发整页跳滚。
                    val tolerance = view.lineHeight / 2
                    val rvVisibleTop = binding.recyclerView.paddingTop - tolerance
                    val rvVisibleBottom = binding.recyclerView.height - binding.recyclerView.paddingBottom + tolerance
                    // 如果光标不在可见范围内，则滚动到光标位置
                    if (cursorYInRecyclerView < rvVisibleTop || cursorYInRecyclerView > rvVisibleBottom) {
                        val scrollDistance = cursorYInRecyclerView - rvVisibleBottom / 3
                        if (scrollDistance > 0 && binding.recyclerView.canScrollVertically(1) || scrollDistance < 0 && binding.recyclerView.canScrollVertically(-1)) {
                            binding.recyclerView.smoothScrollBy(0, scrollDistance)
                        }
                    }
                }
            }
        }
    }

    private fun setSourceVariable() {
        saveOrDefer {
            saveSource(getSource()) { source ->
                lifecycleScope.launch {
                    val comment =
                        source.getDisplayVariableComment("源变量可在js中通过source.getVariable()获取")
                    val variable = withContext(IO) { source.getVariable() }
                    showDialogFragment(
                        VariableDialog(
                            getString(R.string.set_source_variable),
                            source.getKey(),
                            variable,
                            comment
                        )
                    )
                }
            }
        }
    }

    /**
     * 展示源信息：排序编号、最后更新时间、代码行数、整个源所占的文件大小。
     * 代码行数取各规则字段内容的实际行数之和，文件大小取序列化 JSON 的字节数。
     */
    private fun showSourceInfo() {
        val source = getSource()
        val raw = GSON.toJson(source)
        showDialogFragment(
            SourceInfoDialog().apply {
                sourceName = source.bookSourceName
                customOrder = source.customOrder
                lastUpdateTime = source.lastUpdateTime
                codeLines = SourceInfoDialog.countSourceCodeLines(raw)
                fileSize = raw.toByteArray(Charsets.UTF_8).size.toLong()
            }
        )
    }

    private fun showSourceJsonEdit() {
        val source = getSource()
        val json = GSON.toJson(source)
        showDialogFragment(SourceJsonEditDialog(json) { newJson ->
            try {
                val newSource = GSON.fromJsonObject<BookSource>(newJson).getOrThrow()
                upSourceView(newSource)
            } catch (e: Exception) {
                toastOnUi(R.string.json_format)
            }
        })
    }

    override fun setVariable(key: String, variable: String?) {
        viewModel.bookSource?.setVariable(variable)
    }

    @RequiresApi(Build.VERSION_CODES.M)
    override fun onUndoClicked() {
        val editText = window.decorView.findFocus()
        if (editText is EditText) {
            editText.onTextContextMenuItem(android.R.id.undo)
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    override fun onRedoClicked() {
        val editText = window.decorView.findFocus()
        if (editText is EditText) {
            editText.onTextContextMenuItem(android.R.id.redo)
        }
    }

}
