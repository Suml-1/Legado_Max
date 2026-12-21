package io.legado.app.ui.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.core.view.MenuProvider
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupConfig
import io.legado.app.help.storage.BackupSelectorConfig
import io.legado.app.help.storage.BookCacheSelectorConfig
import io.legado.app.help.storage.ImportOldData
import io.legado.app.help.storage.Restore
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.lib.theme.primaryColor
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.help.storage.RestorePolicy
import io.legado.app.ui.config.backup.RestoreFileSelectorDialogFragment
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.BackupInfoDialog
import io.legado.app.ui.widget.dialog.BackupSelectorDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.applyTint
import io.legado.app.utils.applyTopBarTint
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.checkWrite
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.launch
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.toEditable
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx


class BackupConfigFragment : PreferenceFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    MenuProvider {

    private val viewModel by activityViewModels<ConfigViewModel>()
    private val waitDialog by lazy { WaitDialog(requireContext()) }
    private var backupJob: Job? = null
    private var restoreJob: Job? = null
    private var backupLocalOnly = false

    private fun updateWaitDialog(prefix: String, itemName: String) {
        listView.post {
            waitDialog.setText("$prefix：$itemName")
        }
    }

    private val selectBackupPath = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (uri.isContentScheme()) {
                AppConfig.backupPath = uri.toString()
            } else {
                AppConfig.backupPath = uri.path
            }
        }
    }
    private val backupDir = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            if (uri.isContentScheme()) {
                AppConfig.backupPath = uri.toString()
                backup(uri.toString())
            } else {
                uri.path?.let { path ->
                    AppConfig.backupPath = path
                    backup(path)
                }
            }
        }
    }
    private val restoreDoc = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (AppConfig.restoreShowSelector) {
                showRestoreFileSelector(uri)
            } else {
                waitDialog.setText(getString(R.string.fvd_restoring))
                waitDialog.show()
                val task = Coroutine.async {
                    Restore.restore(appCtx, uri, currentRestorePolicy()) { itemName ->
                        updateWaitDialog(getString(R.string.restore), itemName)
                    }
                }.onFinally {
                    waitDialog.dismiss()
                }
                waitDialog.setOnCancelListener {
                    task.cancel()
                }
            }
        }
    }
    private val restoreOld = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ImportOldData.importUri(appCtx, uri)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_config_backup)
        findPreference<EditTextPreference>(PreferKey.webDavPassword)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.inputType =
                    InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_CLASS_TEXT
                editText.setSelection(editText.text.length)
            }
        }
        findPreference<EditTextPreference>(PreferKey.backupPassword)?.let { pref ->
            // 值存在 LocalConfig（隔离在 local_plus），不进默认 prefs、也不进 config.xml 备份
            pref.summary = backupPasswordSummary(LocalConfig.password)
            pref.setOnBindEditTextListener { editText ->
                editText.inputType =
                    InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_CLASS_TEXT
                editText.setText(LocalConfig.password ?: "")
            }
            pref.setOnPreferenceChangeListener { preference, value ->
                val password = value?.toString()?.takeIf { it.isNotBlank() }
                LocalConfig.password = password
                (preference as EditTextPreference).summary = backupPasswordSummary(password)
                false
            }
        }
        findPreference<EditTextPreference>(PreferKey.webDavDir)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.text = AppConfig.webDavDir?.toEditable()
                editText.setSelection(editText.text.length)
            }
        }
        findPreference<EditTextPreference>(PreferKey.webDavDeviceName)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.text = AppConfig.webDavDeviceName?.toEditable()
                editText.setSelection(editText.text.length)
            }
        }
        upPreferenceSummary(PreferKey.webDavUrl, getPrefString(PreferKey.webDavUrl))
        upPreferenceSummary(PreferKey.webDavAccount, getPrefString(PreferKey.webDavAccount))
        upPreferenceSummary(PreferKey.webDavPassword, getPrefString(PreferKey.webDavPassword))
        upPreferenceSummary(PreferKey.webDavDir, AppConfig.webDavDir)
        upPreferenceSummary(PreferKey.webDavDeviceName, AppConfig.webDavDeviceName)
        upPreferenceSummary(PreferKey.backupPath, getPrefString(PreferKey.backupPath))
        upAutoBackupTargetsSummary()
        findPreference<io.legado.app.lib.prefs.Preference>("web_dav_backup")
            ?.onLongClick {
                appCtx.toastOnUi(R.string.backup_local_only)
                backup(true)
                true
            }
        findPreference<io.legado.app.lib.prefs.Preference>("web_dav_restore")
            ?.onLongClick {
                restoreFromLocal()
                true
            }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.backup_restore)
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
        listView.setEdgeEffectColor(primaryColor)
        activity?.addMenuProvider(this, viewLifecycleOwner)
        if (!LocalConfig.backupHelpVersionIsLast) {
            showHelp("webDavHelp")
        }
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.backup_restore, menu)
        menu.applyTopBarTint(requireContext())
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        when (menuItem.itemId) {
            R.id.menu_help -> {
                showHelp("webDavHelp")
                return true
            }

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            PreferKey.backupPath -> upPreferenceSummary(key, getPrefString(key))
            PreferKey.webDavUrl,
            PreferKey.webDavAccount,
            PreferKey.webDavPassword,
            PreferKey.webDavDir -> listView.post {
                upPreferenceSummary(key, appCtx.getPrefString(key))
                viewModel.upWebDavConfig()
            }

            PreferKey.webDavDeviceName -> upPreferenceSummary(key, getPrefString(key))
            PreferKey.autoBackup,
            PreferKey.autoBackupLocal,
            PreferKey.autoBackupCloud -> upAutoBackupTargetsSummary()
        }
    }

    private fun backupPasswordSummary(password: String?): String =
        if (password.isNullOrBlank()) {
            getString(R.string.backup_password_unset)
        } else {
            "*".repeat(password.length.coerceIn(1, 12))
        }

    private fun upPreferenceSummary(preferenceKey: String, value: String?) {
        val preference = findPreference<Preference>(preferenceKey) ?: return
        when (preferenceKey) {
            PreferKey.webDavUrl ->
                if (value.isNullOrBlank()) {
                    preference.summary = getString(R.string.web_dav_url_s)
                } else {
                    preference.summary = value
                }

            PreferKey.webDavAccount ->
                if (value.isNullOrBlank()) {
                    preference.summary = getString(R.string.web_dav_account_s)
                } else {
                    preference.summary = value
                }

            PreferKey.webDavPassword ->
                if (value.isNullOrEmpty()) {
                    preference.summary = getString(R.string.web_dav_pw_s)
                } else {
                    preference.summary = "*".repeat(value.length)
                }

            PreferKey.webDavDir -> preference.summary = when (value) {
                null -> "legado"
                else -> value
            }

            else -> {
                if (preference is ListPreference) {
                    val index = preference.findIndexOfValue(value)
                    // Set the summary to reflect the new value.
                    preference.summary = if (index >= 0) preference.entries[index] else null
                } else {
                    preference.summary = value
                }
            }
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            PreferKey.backupPath -> selectBackupPath.launch()
            PreferKey.restoreIgnore -> backupIgnore()
            PreferKey.autoBackupTargets -> showAutoBackupTargetsDialog()
            "backup_selector" -> showBackupSelector()
            "book_cache_selector" -> showBookCacheSelector()
            "web_dav_backup" -> backup()
            "web_dav_restore" -> restore()
            "import_old" -> restoreOld.launch()
            "viewBackupInfo" -> showBackupInfo()
            "viewRestoreInfo" -> showRestoreInfo()
        }
        return super.onPreferenceTreeClick(preference)
    }

    /**
     * 备份忽略设置
     */
    private fun backupIgnore() {
        val checkedItems = BooleanArray(BackupConfig.ignoreKeys.size) {
            BackupConfig.ignoreConfig[BackupConfig.ignoreKeys[it]] ?: false
        }
        alert(R.string.restore_ignore) {
            multiChoiceItems(BackupConfig.ignoreTitle, checkedItems) { _, which, isChecked ->
                BackupConfig.ignoreConfig[BackupConfig.ignoreKeys[which]] = isChecked
            }
            onDismiss {
                BackupConfig.saveIgnoreConfig()
            }
        }
    }

    /**
     * 自动备份目标设置。
     *
     * 总开关 [PreferKey.autoBackup] 之上再分「本地 / 云」两个子开关：
     * 只有总开关开启时这里选中的目标才会在退出时自动备份。
     * 用传统多选弹窗一次勾选两个目标，勾选即时生效。
     */
    private fun showAutoBackupTargetsDialog() {
        val titles = arrayOf(
            getString(R.string.backup_scope_local),
            getString(R.string.backup_scope_webdav)
        )
        val checked = booleanArrayOf(AppConfig.autoBackupLocal, AppConfig.autoBackupCloud)
        alert(R.string.auto_backup_targets_title) {
            multiChoiceItems(titles, checked) { _, which, isChecked ->
                when (which) {
                    0 -> AppConfig.autoBackupLocal = isChecked
                    1 -> AppConfig.autoBackupCloud = isChecked
                }
            }
            okButton()
        }
    }

    /**
     * 刷新「自动备份目标」入口的摘要，显示当前已开启的目标。
     * 两个都未开启时给出提示，避免用户误以为仍在自动备份。
     */
    private fun upAutoBackupTargetsSummary() {
        val preference = findPreference<Preference>(PreferKey.autoBackupTargets) ?: return
        val local = getString(R.string.backup_scope_local)
        val cloud = getString(R.string.backup_scope_webdav)
        preference.summary = when {
            !AppConfig.autoBackup -> getString(R.string.auto_backup_targets_master_off)
            AppConfig.autoBackupLocal && AppConfig.autoBackupCloud -> "$local、$cloud"
            AppConfig.autoBackupLocal -> local
            AppConfig.autoBackupCloud -> cloud
            else -> getString(R.string.auto_backup_targets_none)
        }
    }

    /**
     * 显示备份选择器 - Compose版本
     *
     * 选择器内按「本地备份 / WebDAV 云备份」两个选项卡分别选择各自的备份内容，
     * 备份目标（本地备份路径、WebDAV 设置）仍由本页上方的设置项统一配置。
     */
    private fun showBackupSelector() {
        showDialogFragment(BackupSelectorDialog())
    }

    /**
     * 显示书籍缓存选择器
     */
    private fun showBookCacheSelector() {
        if (!BookCacheSelectorConfig.hasBooksWithCache()) {
            appCtx.toastOnUi(R.string.no_book_cache)
            return
        }
        io.legado.app.ui.book.cacheSelector.BookCacheSelectorActivity.start(requireContext())
    }

    /**
     * 显示备份信息
     */
    private fun showBackupInfo() {
        BackupInfoDialog.newInstance(BackupInfoDialog.Mode.Backup)
            .show(childFragmentManager, "backupInfo")
    }

    /**
     * 显示恢复信息
     */
    private fun showRestoreInfo() {
        BackupInfoDialog.newInstance(BackupInfoDialog.Mode.Restore)
            .show(childFragmentManager, "restoreInfo")
    }

    fun backup(localOnly: Boolean = false) {
        backupLocalOnly = localOnly
        val backupPath = AppConfig.backupPath
        if (backupPath.isNullOrEmpty()) {
            backupDir.launch()
        } else {
            if (backupPath.isContentScheme()) {
                lifecycleScope.launch {
                    val canWrite = withContext(IO) {
                        FileDoc.fromDir(backupPath).checkWrite()
                    }
                    if (canWrite) {
                        backup(backupPath)
                    } else {
                        backupDir.launch()
                    }
                }
            } else {
                backupUsePermission(backupPath)
            }
        }
    }

    private fun backup(backupPath: String) {
        waitDialog.setText(getString(R.string.fvd_restoring))
        waitDialog.setOnCancelListener {
            backupJob?.cancel()
        }
        waitDialog.show()
        backupJob?.cancel()
        val localOnly = backupLocalOnly
        backupJob = lifecycleScope.launch {
            try {
                Backup.backupLocked(requireContext(), backupPath, localOnly = localOnly) { itemName ->
                    updateWaitDialog(getString(R.string.backup), itemName)
                }
                appCtx.toastOnUi(R.string.backup_success)
            } catch (e: Throwable) {
                ensureActive()
                AppLog.put("备份出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(
                    appCtx.getString(
                        R.string.backup_fail,
                        e.localizedMessage
                    )
                )
            } finally {
                ensureActive()
                waitDialog.dismiss()
            }
        }
    }

    private fun backupUsePermission(path: String) {
        PermissionsCompat.Builder()
            .addPermissions(*Permissions.Group.STORAGE)
            .rationale(R.string.tip_perm_request_storage)
            .onGranted {
                backup(path)
            }
            .request()
    }

    fun restore() {
        waitDialog.setText(R.string.loading)
        waitDialog.setOnCancelListener {
            restoreJob?.cancel()
        }
        waitDialog.show()
        Coroutine.async {
            restoreJob = coroutineContext[Job]
            showRestoreDialog(requireContext())
        }.onError {
            AppLog.put("恢复备份出错WebDavError\n${it.localizedMessage}", it)
            if (context == null) {
                return@onError
            }
            alert {
                setTitle(R.string.restore)
                setMessage(getString(R.string.fvd_webdav_error, it.localizedMessage))
                okButton {
                    restoreFromLocal()
                }
                cancelButton()
            }
        }.onFinally {
            waitDialog.dismiss()
        }
    }

    private suspend fun showRestoreDialog(context: Context) {
        val names = withContext(IO) { AppWebDav.getBackupNames() }
        if (AppWebDav.isJianGuoYun && names.size > 700) {
            context.toastOnUi(getString(R.string.fvd_jianguoyun_limit))
        }
        if (names.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            withContext(Main) {
                context.selector(
                    title = context.getString(R.string.select_restore_file),
                    items = names
                ) { _, index ->
                    if (index in 0 until names.size) {
                        listView.post {
                            restoreWebDav(names[index])
                        }
                    }
                }
            }
        } else {
            throw NoStackTraceException("Web dav no back up file")
        }
    }

    private fun restoreWebDav(name: String) {
        waitDialog.setText(getString(R.string.fvd_downloading))
        waitDialog.show()
        val task = Coroutine.async {
            AppWebDav.downloadAndUnzipBackup(name)
        }.onSuccess {
            if (AppConfig.restoreShowSelector) {
                showRestoreSelectorFromPath(Backup.backupPath, currentRestorePolicy())
            } else {
                waitDialog.setText(getString(R.string.fvd_restoring))
                val restoreTask = Coroutine.async {
                    Restore.restoreLocked(Backup.backupPath, currentRestorePolicy()) { itemName ->
                        updateWaitDialog(getString(R.string.restore), itemName)
                    }
                }.onFinally {
                    waitDialog.dismiss()
                }
                waitDialog.setOnCancelListener {
                    restoreTask.cancel()
                }
            }
        }.onError {
            AppLog.put("WebDav恢复出错\n${it.localizedMessage}", it)
            appCtx.toastOnUi(getString(R.string.fvd_webdav_restore_error, it.localizedMessage))
            waitDialog.dismiss()
        }
        waitDialog.setOnCancelListener {
            task.cancel()
        }
    }

    private fun restoreFromLocal() {
        restoreDoc.launch {
            title = getString(R.string.select_restore_file)
            mode = HandleFileContract.FILE
            allowExtensions = arrayOf("zip")
        }
    }

    private fun currentRestorePolicy(): RestorePolicy =
        RestorePolicy.fromKey(AppConfig.restorePolicyKey)

    /**
     * 显示恢复文件选择对话框
     * 解压ZIP并列出文件供用户选择
     */
    private fun showRestoreFileSelector(uri: android.net.Uri) {
        waitDialog.setText(getString(R.string.fvd_reading_backup))
        waitDialog.show()

        lifecycleScope.launch {
            try {
                // 解压到临时目录
                val tempPath = Backup.backupPath
                FileUtils.delete(tempPath)

                withContext(IO) {
                    val contentResolver = requireContext().contentResolver
                    val inputStream = contentResolver.openInputStream(uri)
                    inputStream?.use {
                        ZipUtils.unZipToPath(it, tempPath)
                    }
                }

                showRestoreSelectorFromPath(tempPath, currentRestorePolicy())
            } catch (e: Exception) {
                waitDialog.dismiss()
                AppLog.put("读取备份文件出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(getString(R.string.fvd_read_backup_error, e.localizedMessage))
            }
        }
    }

    /**
     * 从已解压的目录显示恢复文件选择器
     */
    private fun showRestoreSelectorFromPath(
        tempPath: String,
        policy: RestorePolicy = currentRestorePolicy(),
    ) {
        // 选择器自身有独立的进度弹窗，这里必须收起等待框，
        // 否则用户取消选择器后「读取备份文件…」会一直留在屏幕上
        waitDialog.dismiss()
        showDialogFragment(
            RestoreFileSelectorDialogFragment.newInstance(tempPath, policy)
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        waitDialog.dismiss()
    }

}
