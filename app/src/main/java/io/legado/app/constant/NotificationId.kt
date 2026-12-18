package io.legado.app.constant

/**
 * 通知ID不能重复,统一规划通知ID
 */
@Suppress("ConstPropertyName")
object NotificationId {

    const val ReadAloudService = 101
    const val AudioPlayService = 102
    const val CacheBookService = 103
    const val ExportBookService = 104
    const val WebService = 105
    const val DownloadService = 106
    const val CheckSourceService = 107
    const val VideoPlayService = 108
    const val AutoTaskService = 109
    const val McpService = 110 // 避开 WebService(105) 与 AutoTaskService(109)
    const val Download = 10000
    const val ExportBook = 201
    const val AutoTaskBookUpdateBase = 12000
    const val AutoTaskNotifyBase = 13000

}