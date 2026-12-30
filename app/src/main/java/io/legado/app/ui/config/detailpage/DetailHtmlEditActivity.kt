package io.legado.app.ui.config.detailpage

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * HTML 详情页模板编辑容器。
 *
 * 三种进入方式（按 intent extra 区分）：
 * - 携带 [EXTRA_TEMPLATE_ID]：编辑既有用户 HTML 模板；
 * - 携带 [EXTRA_SOURCE_ID]：以某个 HTML 模板（内置/用户）为底稿新建（名称预填「xx 副本」）；
 * - 都不带：空白模板（内置基础 HTML 骨架）。
 *
 * 保存时统一校验（名称非空且不重名、HTML 非空）后写盘并结束页面；
 * 模板列表与详情页刷新由列表页 onResume 重载与配置事件驱动。
 */
class DetailHtmlEditActivity : BaseComposeActivity() {

    private var loading by mutableStateOf(true)
    private var initialName by mutableStateOf("")
    private var initialHtml by mutableStateOf("")
    private var editingId: String? = null
    private var editBase: DetailPageTemplate? = null

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        editingId = intent.getStringExtra(EXTRA_TEMPLATE_ID)?.takeIf { it.isNotBlank() }
        val sourceId = intent.getStringExtra(EXTRA_SOURCE_ID)?.takeIf { it.isNotBlank() }
        lifecycleScope.launch {
            try {
                val (name, html, base) = loadInitial(editingId, sourceId)
                initialName = name
                initialHtml = html
                editBase = base
            } finally {
                // 任何异常都要结束加载态，避免页面永久停在转圈
                loading = false
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        DetailHtmlEditScreen(
            loading = loading,
            initialName = initialName,
            initialHtml = initialHtml,
            onSave = ::save,
            onBack = { finish() },
        )
    }

    /** 解析初始名称/HTML/编辑底稿（IO 线程调用） */
    private suspend fun loadInitial(
        editId: String?,
        sourceId: String?,
    ): Triple<String, String, DetailPageTemplate?> = withContext(Dispatchers.IO) {
        if (editId != null) {
            val template = DetailPageTemplateConfig.getTemplateById(editId)
            if (template != null && template.type == DetailTemplateType.HTML && !template.builtin) {
                val html = DetailPageTemplateConfig.loadTemplateHtml(template).orEmpty()
                return@withContext Triple(template.name, html, template)
            }
        }
        if (sourceId != null) {
            val source = DetailPageTemplateConfig.getTemplateById(sourceId)
            if (source != null && source.type == DetailTemplateType.HTML) {
                val html = DetailPageTemplateConfig.loadTemplateHtml(source).orEmpty()
                if (html.isNotBlank()) {
                    val name = getString(R.string.detail_template_copy_name, source.name)
                    return@withContext Triple(name, html, null)
                }
            }
        }
        Triple("", BLANK_HTML_SKELETON, null)
    }

    private fun save(name: String, html: String) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) {
            toastOnUi(R.string.input_is_empty)
            return
        }
        if (DetailPageTemplateConfig.isNameTaken(trimmedName, editingId)) {
            toastOnUi(R.string.detail_template_name_taken)
            return
        }
        if (html.isBlank()) {
            toastOnUi(R.string.detail_html_empty)
            return
        }
        val base = editBase
        val template = (base ?: DetailPageTemplate()).copy(
            id = base?.id ?: "",
            name = trimmedName,
            builtin = false,
            type = DetailTemplateType.HTML,
            html = html,
            assetPath = "",
        )
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    DetailPageTemplateConfig.saveOrUpdate(template, editingId)
                }
            }.onSuccess {
                toastOnUi(R.string.success)
                finish()
            }.onFailure {
                toastOnUi(it.localizedMessage.orEmpty())
            }
        }
    }

    companion object {
        const val EXTRA_TEMPLATE_ID = "templateId"
        const val EXTRA_SOURCE_ID = "sourceId"

        /** 空白模板的基础 HTML 骨架：演示数据读取、封面、JS 桥按钮与主题 CSS 变量 */
        private val BLANK_HTML_SKELETON = """
            <!DOCTYPE html>
            <html lang="zh">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              body {
                margin: 0; padding: 18px; min-height: 100vh; box-sizing: border-box;
                background: var(--app-background); color: var(--app-text);
                font-family: "PingFang SC", sans-serif;
              }
              h2 { margin: 10px 0 4px; }
              img { width: 110px; height: 154px; object-fit: cover; border-radius: 8px; }
              .btn { height: 46px; border-radius: 23px; border: 0; width: 100%; font-size: 15px;
                     background: var(--app-accent); color: #fff; margin-top: 14px; }
            </style>
            </head>
            <body>
              <img id="cover" alt="封面">
              <h2>{{name}}</h2>
              <p>{{author}}</p>
              <div id="intro" style="white-space: pre-wrap; line-height: 1.8;"></div>
              <button class="btn" onclick="AppBookInfo.startRead()">阅读</button>
              <button class="btn" onclick="AppBookInfo.toggleShelf()">加入 / 移出书架</button>
              <script>
                var b = window.bookData || {};
                if (b.coverPath) document.getElementById('cover').src = 'file://' + b.coverPath;
                document.getElementById('intro').textContent = b.intro || '';
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
