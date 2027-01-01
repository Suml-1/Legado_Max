package io.legado.app.data.repository

import io.legado.app.data.dao.RssSourceDao
import io.legado.app.domain.gateway.RssSourceOrderGateway

internal class RssSourceOrderRepository(
    private val rssSourceDao: RssSourceDao,
) : RssSourceOrderGateway {
    override suspend fun saveManualOrder(orderedSourceUrls: List<String>) =
        rssSourceDao.saveManualOrder(orderedSourceUrls)
}
