package io.legado.app.ui.config.detailpage

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.HelpDocManager
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.share
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 详情页模板管理容器 Activity。
 *
 * 只负责宿主职责（返回、Toast、帮助文档、模板 JSON 的 SAF 导入/导出与系统分享）；
 * 数据与状态在 [DetailPageManageViewModel]，界面在 [DetailPageManageScreen]。
 */
class DetailPageManageActivity : BaseComposeActivity() {

    private val viewModel: DetailPageManageViewModel by viewModels()

    /** 导入：选择模板 JSON 文件后复制到私有目录再交给 ViewModel 解析 */
    private val importFile = registerForActivityResult(HandleFileContract()) { result ->
        val uri = result.uri ?: return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val file = runCatching { copyToCache(uri) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (file != null) {
                    viewModel.importTemplates(file)
                } else {
                    toastOnUi(R.string.import_failed)
                }
            }
        }
    }

    /** 导出：SAF 另存模板 JSON 文件 */
    private val exportFile = registerForActivityResult(HandleFileContract()) {
        if (it.uri != null) toastOnUi(R.string.success)
    }

    private fun copyToCache(uri: Uri): File {
        val dir = externalFiles.getFile("detailPageImports").apply { mkdirs() }
        val file = dir.getFile("import_${System.currentTimeMillis()}.json")
        contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output -> input.copyTo(output) }
        } ?: error("open input stream failed: $uri")
        return file
    }

    @Composable
    override fun ComposeContent() {
        DetailPageManageScreen(
            viewModel = viewModel,
            actions = DetailPageManageActions(
                onBackClick = { finish() },
                onToast = { toastOnUi(it) },
                onToastArgs = { resId, args -> toastOnUi(getString(resId, *args.toTypedArray())) },
                onToastMsg = { toastOnUi(it) },
                onHelp = ::showHelp,
                onImportTemplates = {
                    importFile.launch {
                        mode = HandleFileContract.FILE
                        title = getString(R.string.import_str)
                        allowExtensions = arrayOf("json")
                    }
                },
                onExportTemplateLaunch = { file ->
                    exportFile.launch {
                        mode = HandleFileContract.EXPORT
                        title = getString(R.string.export_str)
                        fileData = HandleFileContract.FileData(
                            file.name,
                            file,
                            "application/json",
                        )
                    }
                },
                onShareTemplateText = { json -> share(json, getString(R.string.share)) },
            ),
        )
    }

    private fun showHelp() {
        val content = HelpDocManager.loadDoc(assets, "detailPageHelp")
        showDialogFragment(
            TextDialog(
                title = getString(R.string.detail_page_manage),
                content = content,
                mode = TextDialog.Mode.MD,
                helpDocName = "detailPageHelp",
            ),
        )
    }
}
