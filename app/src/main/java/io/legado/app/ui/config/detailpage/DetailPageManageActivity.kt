package io.legado.app.ui.config.detailpage

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.HelpDocManager
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi

/**
 * 详情页模板管理容器 Activity。
 *
 * 只负责宿主职责（返回、Toast、帮助文档桥接）；数据与状态在
 * [DetailPageManageViewModel]，界面在 [DetailPageManageScreen]。
 */
class DetailPageManageActivity : BaseComposeActivity() {

    private val viewModel: DetailPageManageViewModel by viewModels()

    @Composable
    override fun ComposeContent() {
        DetailPageManageScreen(
            viewModel = viewModel,
            actions = DetailPageManageActions(
                onBackClick = { finish() },
                onToast = { toastOnUi(it) },
                onToastMsg = { toastOnUi(it) },
                onHelp = ::showHelp,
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
