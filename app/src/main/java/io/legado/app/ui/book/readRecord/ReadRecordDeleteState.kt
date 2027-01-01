package io.legado.app.ui.book.readRecord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 删除弹窗的勾选只是一份草稿，确认时才更新本次页面内的单删偏好。 */
internal class ReadRecordDeleteState {
    data class Dialog(
        val skipNextTime: Boolean,
        val batch: Boolean,
        val date: String?,
        internal val delete: () -> Unit,
    )

    private var skipSingleConfirmation = false
    private val pending = MutableStateFlow<Dialog?>(null)
    val dialog = pending.asStateFlow()

    /** 仅接收 ViewModel 创建的操作，不持有界面引用；批删始终要求确认。 */
    fun request(batch: Boolean = false, date: String? = null, delete: () -> Unit) {
        if (pending.value != null) return
        if (!batch && skipSingleConfirmation) {
            delete()
        } else {
            pending.value = Dialog(skipSingleConfirmation, batch, date, delete)
        }
    }

    fun setSkipNextTime(checked: Boolean) {
        pending.value = pending.value?.copy(skipNextTime = checked)
    }

    fun dismiss() {
        pending.value = null
    }

    fun confirm() {
        val request = pending.value ?: return
        pending.value = null
        skipSingleConfirmation = request.skipNextTime
        request.delete()
    }
}
