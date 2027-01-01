package io.legado.app.ui.book.info.html

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * HTML 详情页模板可调用的宿主能力契约，由 [io.legado.app.ui.book.info.BookInfoActivity]
 * 实现（内部路由到既有 BookInfoActions / viewModel 逻辑）。
 *
 * 全部方法保证在**主线程**回调：模板 JS 都运行在 WebView 的 JS 桥线程，
 * [BookInfoHtmlBridge] 已统一 post 到主线程。
 */
interface BookInfoHtmlPageHandler {

    /** 开始阅读（行为与底部操作栏「阅读」一致，未加书架的 WebFile 书籍会先弹下载确认） */
    fun startRead()

    /** 加入/移出书架（行为与底部操作栏书架按钮一致） */
    fun toggleShelf()

    /** 打开换源弹窗 */
    fun changeSource()

    /** 点击来源信息行跳转书源编辑页（本地书忽略、书源缺失时提示，与组件模板一致） */
    fun openSourceEdit()

    /** 打开目录页（未加入书架时先保存书籍与目录） */
    fun openToc()

    /** 打开分组选择弹窗 */
    fun changeGroup()

    /** 打开标签编辑弹窗 */
    fun setTag()

    /** 打开阅读记录页 */
    fun openReadRecord()

    /** 按书名跳转搜索页（先走书源 CLICK_BOOK_NAME 回调） */
    fun searchName()

    /** 按作者跳转搜索页（先走书源 CLICK_AUTHOR 回调） */
    fun searchAuthor()

    /** 打开更换封面弹窗 */
    fun changeCover()

    /** 大图查看当前封面 */
    fun showCover()

    /** 刷新书籍信息（重新拉取书源详情与目录） */
    fun refresh()

    /** 搜索作者其他作品（结果经 window.onBookDataChanged 回传 authorWorks 等字段） */
    fun searchAuthorWorks()

    /** 打开作者其他作品中的第 [index] 本详情页（index 对应 window.bookData.authorWorks 下标） */
    fun openAuthorWork(index: Int)

    /**
     * 长按作者其他作品中的第 [index] 本（index 对应 window.bookData.authorWorks 下标），
     * 弹出与组件模板长按一致的书籍详细信息底部弹窗。
     */
    fun longPressAuthorWork(index: Int)

    /**
     * 通用按钮转发：路由到 viewModel.onButtonClick 与 SourceCallBack，
     * 供模板实现书源自定义按钮等扩展交互。
     */
    fun onButtonClick(name: String, click: String)

    /** 显示 Toast（空消息为 no-op） */
    fun toast(msg: String)

    /** 弹出 Activity 顶部溢出菜单（分享/编辑/缓存/刷新等原生菜单项） */
    fun openMenu()
}

/**
 * 注入 WebView 的 JS 桥对象（对象名固定 `AppBookInfo`，见 [BookInfoHtmlRenderer]）。
 *
 * 所有方法均标注 [JavascriptInterface]（minSdk 23 安全），并把调用 post 到主线程后
 * 转发给 [handler]——addJavascriptInterface 的方法运行在 WebView 的 "JavaBridge"
 * 线程，直接在其中操作 View/Dialog 会崩。
 *
 * @param handler 宿主能力实现（Activity 侧），保证持有 Activity 生命周期内的稳定引用
 */
class BookInfoHtmlBridge(
    private val handler: BookInfoHtmlPageHandler,
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun post(action: () -> Unit) {
        mainHandler.post(action)
    }

    /** 释放 WebView 时清理尚未执行的桥回调，避免操作已销毁的 Activity */
    fun clearPending() {
        mainHandler.removeCallbacksAndMessages(null)
    }

    @JavascriptInterface
    fun startRead() = post { handler.startRead() }

    @JavascriptInterface
    fun toggleShelf() = post { handler.toggleShelf() }

    @JavascriptInterface
    fun changeSource() = post { handler.changeSource() }

    @JavascriptInterface
    fun openSourceEdit() = post { handler.openSourceEdit() }

    @JavascriptInterface
    fun openToc() = post { handler.openToc() }

    @JavascriptInterface
    fun changeGroup() = post { handler.changeGroup() }

    @JavascriptInterface
    fun setTag() = post { handler.setTag() }

    @JavascriptInterface
    fun openReadRecord() = post { handler.openReadRecord() }

    @JavascriptInterface
    fun searchName() = post { handler.searchName() }

    @JavascriptInterface
    fun searchAuthor() = post { handler.searchAuthor() }

    @JavascriptInterface
    fun changeCover() = post { handler.changeCover() }

    @JavascriptInterface
    fun showCover() = post { handler.showCover() }

    @JavascriptInterface
    fun refresh() = post { handler.refresh() }

    @JavascriptInterface
    fun searchAuthorWorks() = post { handler.searchAuthorWorks() }

    @JavascriptInterface
    fun openAuthorWork(index: Int) = post { handler.openAuthorWork(index) }

    @JavascriptInterface
    fun longPressAuthorWork(index: Int) = post { handler.longPressAuthorWork(index) }

    @JavascriptInterface
    fun onButtonClick(name: String?, click: String?) = post {
        handler.onButtonClick(name.orEmpty(), click.orEmpty())
    }

    @JavascriptInterface
    fun toast(msg: String?) = post {
        val message = msg.orEmpty()
        if (message.isNotBlank()) handler.toast(message)
    }

    @JavascriptInterface
    fun openMenu() = post { handler.openMenu() }
}
