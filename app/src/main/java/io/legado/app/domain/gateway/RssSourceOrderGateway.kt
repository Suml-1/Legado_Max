package io.legado.app.domain.gateway

internal interface RssSourceOrderGateway {
    /** 保存可见订阅源的升序顺序；未显示的源仍留在原有位置。 */
    suspend fun saveManualOrder(orderedSourceUrls: List<String>)
}
