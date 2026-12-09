package io.legado.app.ui.config

import android.os.Bundle
import android.view.View
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.lib.theme.primaryColor
import io.legado.app.service.McpService
import io.legado.app.ui.autoTask.AutoTaskActivity
import io.legado.app.ui.book.storage.StorageManageActivity
import io.legado.app.ui.download.DownloadManageActivity
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.ui.mcp.McpManageActivity
import io.legado.app.ui.module.ModuleStatusActivity
import io.legado.app.ui.permission.PermissionManageActivity
import io.legado.app.ui.source.recycle.SourceRecycleBinActivity
import io.legado.app.ui.urlRecord.UrlRecordActivity
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.startActivity

class PreciseManageFragment : PreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_precise_manage)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.precise_manage)
        listView.setEdgeEffectColor(primaryColor)
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            "urlRecord" -> startActivity<UrlRecordActivity>()
            "storageManage" -> startActivity<StorageManageActivity>()
            "downloadManage" -> startActivity<DownloadManageActivity>()
            "moduleStatus" -> startActivity<ModuleStatusActivity>()
            "autoTaskManage" -> startActivity<AutoTaskActivity>()
            "fileManage" -> startActivity<FileManageActivity>()
            "sourceRecycleBin" -> startActivity<SourceRecycleBinActivity>()
            "permissionManage" -> startActivity<PermissionManageActivity>()
            KEY_MCP_MANAGE -> startActivity<McpManageActivity>()
        }
        return super.onPreferenceTreeClick(preference)
    }

    override fun onResume() {
        super.onResume()
        // 服务可能在页面之外被通知栏或系统停掉，summary 每次回到页面都按真实状态刷新
        updateMcpManageSummary()
    }

    private fun updateMcpManageSummary() {
        val preference = findPreference<Preference>(KEY_MCP_MANAGE) ?: return
        val address = McpService.hostAddress
        preference.summary = if (McpService.isRun && address.isNotBlank()) {
            "${getString(R.string.mcp_status_running)} · $address"
        } else {
            getString(R.string.mcp_manage_desc)
        }
    }

    companion object {
        private const val KEY_MCP_MANAGE = "mcpManage"
    }
}
