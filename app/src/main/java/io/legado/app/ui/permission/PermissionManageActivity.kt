package io.legado.app.ui.permission

import android.os.Bundle
import androidx.compose.runtime.Composable
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.utils.toastOnUi

/**
 * 权限管理入口页。每次进入时提示"此页面未开放"（功能尚未放出）。
 */
class PermissionManageActivity : BaseComposeActivity() {

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        toastOnUi(R.string.permission_manage_not_open)
    }

    @Composable
    override fun ComposeContent() {
        PermissionManageScreen(onBackClick = { finish() })
    }
}
