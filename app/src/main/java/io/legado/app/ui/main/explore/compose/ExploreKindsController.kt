package io.legado.app.ui.main.explore.compose

import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableStateMapOf
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.help.source.clearExploreKindsCache
import io.legado.app.help.source.exploreInfoMapList
import io.legado.app.help.source.exploreKinds
import io.legado.app.help.source.obtainExploreInfoMap
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.InfoMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 发现页书源分类（[ExploreKind]）的控制器。
 *
 * 承担三类不变量：
 * 1. **书源 JS 求值**——分类的展示文案（`viewName`）与交互动作（`action`）都要跑书源脚本，
 *    脚本需要 `InfoMap` 与 `SourceLoginJsExtensions`，这些是有状态对象，不适合放在 Composable 里；
 * 2. **infoMap 生命周期**——用户输入与 toggle/select 的当前项写在 infoMap 上，页面暂停时统一落盘；
 * 3. **内联 WebView 生命周期**——`useweb` 内容用的是池化 WebView，页面暂停/恢复/销毁必须成对处理。
 *
 * 作用域跟着 `viewLifecycleOwner`：视图销毁后，这里发起的 JS 任务与 WebView 都随之结束。
 */
class ExploreKindsController(
    private val activity: AppCompatActivity?,
    private val scope: CoroutineScope,
) {

    private val sources = HashMap<String, BookSource?>()
    private val jsExtensions = HashMap<String, SourceLoginJsExtensions>()

    /** [SourceLoginJsExtensions] 内部只弱引用 callback，这里强持有防止被 GC */
    private val jsExtensionCallbacks = HashMap<String, SourceLoginJsExtensions.Callback>()

    /** 键为"书源 URL + 内容签名"，见 [attachWebView] */
    private val activeWebViews = linkedMapOf<String, PooledWebView>()

    /** 每个书源的"重建分类"信号：长按菜单刷新与登录后的规则回调都会用到 */
    private val refreshTicks = mutableStateMapOf<String, Int>()

    /**
     * 每个书源的 infoMap 版本号。
     *
     * 书源脚本会直接改写 infoMap：典型是「清除筛选」按钮把状态/字数/章节/评分重置为默认，
     * 但 [InfoMap] 只是普通 MutableMap，写入不会触发重组。脚本执行后递增版本号，
     * 分类项读它建立重组依赖，把显示值重新对齐到 infoMap（否则控件会停在旧值）。
     */
    private val infoMapVersions = mutableStateMapOf<String, Int>()

    fun infoMap(sourceUrl: String): InfoMap = obtainExploreInfoMap(sourceUrl)

    /** 当前 infoMap 版本；0 表示本次进程内还没有脚本改写过它 */
    fun infoMapVersion(sourceUrl: String): Int = infoMapVersions[sourceUrl] ?: 0

    /** 写入 infoMap 并通知读取它的分类项重建显示值（infoMap 不是可观察状态，必须显式通知） */
    fun setInfoMapValue(sourceUrl: String, key: String, value: String) {
        infoMap(sourceUrl)[key] = value
        markInfoMapChanged(sourceUrl)
    }

    private fun markInfoMapChanged(sourceUrl: String) {
        infoMapVersions[sourceUrl] = (infoMapVersions[sourceUrl] ?: 0) + 1
    }

    /** 当前生效的重建信号，条目用它做重组键；0 表示从未刷新过 */
    fun refreshTick(sourceUrl: String): Int = refreshTicks[sourceUrl] ?: 0

    /** 要求重建某个书源的分类内容（对齐原实现的"刷新"与 `reUiView` 回调） */
    fun requestRefresh(sourceUrl: String) {
        refreshTicks[sourceUrl] = (refreshTicks[sourceUrl] ?: 0) + 1
    }

    /**
     * 书源表**真的被写入**后作废已缓存的书源对象与 JS 桥，并只让**内容确实变化**的书源重新求值。
     *
     * 分类缓存的 key 含 `exploreUrl`（见 `BookSource.getExploreKindsKey`），本意是"改了配置
     * key 自然变、不用手动刷"；但缓存里存的是 `BookSource` **对象本身**，书源被编辑后旧对象
     * 仍在，重算出的还是旧 key，于是永远命中旧分类——表现为改了发现配置后要重启 App 才生效，
     * 长按菜单的"刷新"也因为读的是旧对象而无效。这里在表失效时把用过的书源对象丢掉，
     * 让下一次求值读到的一定是新对象。
     *
     * **重建信号（[requestRefresh]）只补发给内容确实变化的书源**：失效追踪器只能报"表变了"，
     * 无法告知具体哪一行，之前的实现于是对所有缓存源一视同仁地重刷——结果就是改动任意一个无关
     * 书源 B，也会把当前展开 / 选中的书源 A 的分类脚本重跑一遍，误刷出"🎆起点中文网(按钮筛选)
     * 正在刷新"。这里把缓存对象与库里的新对象按发现配置（`exploreUrl`）比对，只有变化了的才重刷。
     *
     * 调用方必须是"库表失效事件"（见 `ExploreFragment.initBookSourceInvalidation`），
     * 不能是发现列表的数据流：那条流每次回到本页都会重发数据，在这里作废会让已展开的书源
     * 与服务端来回无关地重跑分类脚本（`@js:` 书源会重复弹提示、重复发请求）。
     */
    suspend fun invalidateBookSources() {
        if (sources.isEmpty()) return
        // 先把用过的书源对象摘下来：下一轮求值会重新读库，拿到的是最新对象
        val cached = sources.entries.map { (url, source) -> url to source }
        sources.clear()
        jsExtensions.clear()
        jsExtensionCallbacks.clear()
        cached.forEach { (url, oldSource) ->
            val newSource = withContext(IO) { appDb.bookSourceDao.getBookSource(url) }
            // 只认发现配置变化：无关书源改了其它字段不会误刷当前展示源
            if (oldSource?.exploreUrl != newSource?.exploreUrl) {
                requestRefresh(url)
            }
        }
    }

    /** 读取书源的发现分类；[exploreKinds] 自带进程内缓存，这里不再叠一层缓存。 */
    suspend fun loadKinds(sourceUrl: String): List<ExploreKind> {
        val source = bookSource(sourceUrl) ?: return emptyList()
        return source.exploreKinds()
    }

    /** 清掉分类缓存后重新求值（长按菜单里的"刷新"）。 */
    suspend fun reloadKinds(sourceUrl: String): List<ExploreKind> {
        val source = bookSource(sourceUrl) ?: return emptyList()
        source.clearExploreKindsCache()
        return source.exploreKinds()
    }

    /**
     * 只清掉书源的发现分类缓存（进程内 + ACache），不在这里求值。
     *
     * 新版发现三点菜单的"刷新"用它：ViewModel 与分类区共用同一份 `exploreKinds()` 缓存，
     * 清掉后分类区按重建信号重新求值即可拿到新分类（此处再求值一次纯属浪费）。
     */
    suspend fun clearKindsCache(sourceUrl: String) {
        withContext(IO) { bookSource(sourceUrl)?.clearExploreKindsCache() }
    }

    /**
     * 求值分类的 `viewName` 脚本，得到动态展示文案。
     *
     * 返回 `Result` 而不是可空值：调用方要区分"求值失败（显示 err）"与"求值为空（显示 null）"，
     * 这与原实现 `onSuccess { 空 → null } / onError { err }` 的兜底口径一致。
     */
    suspend fun evalName(sourceUrl: String, jsStr: String): Result<String?> {
        val source = bookSource(sourceUrl)
            ?: return Result.success(null)
        return withContext(IO) {
            runCatching {
                runScriptWithContext {
                    source.evalJS(jsStr) {
                        put("infoMap", infoMap(sourceUrl))
                    }.toString()
                }
            }.onFailure {
                AppLog.put(source.getTag() + " exploreUi err:" + (it.localizedMessage ?: it.toString()), it)
            }
        }
    }

    /**
     * 执行分类的 `action` 脚本（button / toggle / select / 文本输入的点击行为）。
     *
     * 不阻塞调用方：点击后立即返回，脚本在 [scope] 上跑。
     */
    fun evalAction(sourceUrl: String, jsStr: String, name: String) {
        scope.launch(IO) {
            val source = bookSource(sourceUrl) ?: return@launch
            try {
                // JS 桥要在进入脚本环境前就绪：runScriptWithContext 的 lambda 不是挂起上下文
                val java = sourceJsExtensions(sourceUrl)
                val infoMap = infoMap(sourceUrl)
                runScriptWithContext {
                    source.evalJS(jsStr) {
                        put("java", java)
                        put("infoMap", infoMap)
                    }
                }
            } catch (e: Exception) {
                AppLog.put("ExploreUI Button $name JavaScript error", e)
            } finally {
                // 脚本可能改写了 infoMap（典型：书源的「清除筛选」把筛选项重置为默认值），
                // 失败也通知：保留脚本已经写入的部分，让控件显示与真实状态一致
                markInfoMapChanged(sourceUrl)
            }
        }
    }

    /**
     * 解析 html 类分类项的内容（原 `ExploreAdapter.resolveHtmlContent`）。
     *
     * 内容有三个来源，按优先级依次是：`url` 里的 html 载荷、`title` 里的 html 载荷、
     * `viewName`（字面量或 JS 求值）。三者都不是 html 载荷时返回 null，调用方据此不渲染。
     */
    suspend fun resolveHtmlContent(kind: ExploreKind, sourceUrl: String): String? {
        kind.url?.takeIf { it.isHtmlPayload() }?.let { return it }
        kind.title.takeIf { it.isHtmlPayload() }?.let { return it }
        val viewName = kind.viewName ?: return null
        if (viewName.isQuotedLiteral()) {
            return viewName.substring(1, viewName.length - 1)
        }
        return evalName(sourceUrl, viewName).getOrNull()
    }

    /** 供内联 WebView 判断场景用（是否有 `useweb` 载荷、取书源对象给 JS 桥） */
    suspend fun source(sourceUrl: String): BookSource? = bookSource(sourceUrl)

    private suspend fun bookSource(sourceUrl: String): BookSource? {
        sources[sourceUrl]?.let { return it }
        val source = withContext(IO) { appDb.bookSourceDao.getBookSource(sourceUrl) }
        sources[sourceUrl] = source
        return source
    }

    private suspend fun sourceJsExtensions(sourceUrl: String): SourceLoginJsExtensions {
        jsExtensions[sourceUrl]?.let { return it }
        val source = bookSource(sourceUrl)
        // SourceLoginJsExtensions 只弱引用 callback：这里必须自己强持有，
        // 否则 GC 之后书源规则里的 java.refreshExplore() 会静默失效（表现为改了筛选不刷新）
        val callback = object : SourceLoginJsExtensions.Callback {
            override fun upUiData(data: Map<String, Any?>?) = Unit

            override fun reUiView(deltaUp: Boolean) {
                requestRefresh(sourceUrl)
            }
        }
        jsExtensionCallbacks[sourceUrl] = callback
        val extensions = SourceLoginJsExtensions(activity, source, callback = callback)
        jsExtensions[sourceUrl] = extensions
        return extensions
    }

    // ── 内联 WebView 生命周期 ──

    fun attachWebView(key: String, pooledWebView: PooledWebView) {
        activeWebViews[key] = pooledWebView
    }

    fun releaseWebView(key: String) {
        activeWebViews.remove(key)?.let(::releasePooledWebView)
    }

    fun pauseWebViews() {
        activeWebViews.values.forEach { it.realWebView.onPause() }
        saveInfoMaps()
    }

    fun resumeWebViews() {
        activeWebViews.values.forEach { pooledWebView ->
            val webView = pooledWebView.realWebView
            webView.onResume()
            // 回到前台/视图重建可能丢掉 useweb 的稳定图层，底栏玻璃再采样时会频闪，这里补一次
            WebViewPool.applyInlineContentHardwareLayer(webView)
        }
    }

    fun releaseAllWebViews() {
        activeWebViews.keys.toList().forEach(::releaseWebView)
    }

    /**
     * 归还池化 WebView。
     *
     * 必须先摘掉按书源注入的 JS 桥——池化实例会被下一个书源的行复用，
     * 残留桥会让回调打到错误的书源与上下文。
     */
    private fun releasePooledWebView(pooledWebView: PooledWebView) {
        pooledWebView.realWebView.apply {
            removeJavascriptInterface(nameCache)
            removeJavascriptInterface(nameSource)
            removeJavascriptInterface(nameJava)
        }
        WebViewPool.release(pooledWebView)
    }

    /** 把标记为待保存的 infoMap 立即落盘（对齐原 `ExploreAdapter.onPause` 的行为） */
    fun saveInfoMaps() {
        exploreInfoMapList.snapshot()
            .filter { (_, infoMap) -> infoMap.needSave }
            .forEach { (_, infoMap) -> infoMap.saveNow() }
    }
}
