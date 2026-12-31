package io.legado.app.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.entities.RssSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RssSourceManualOrderTest {

    @Test
    fun persistsDragOrderWhenImportedSourcesHaveEqualOrder() = runBlocking {
        withDatabase { db ->
            val dao = db.rssSourceDao
            dao.insert(
                RssSource(sourceUrl = "first", customOrder = 0),
                RssSource(sourceUrl = "second", customOrder = 0),
            )

            dao.saveManualOrder(listOf("second", "first"))

            assertEquals(listOf("second", "first"), dao.flowAll().first().map { it.sourceUrl })
        }
    }

    @Test
    fun filteredDragKeepsOtherSourcesInPlaceAndDoesNotOverwriteSourceData() = runBlocking {
        withDatabase { db ->
            val dao = db.rssSourceDao
            dao.insert(
                RssSource(sourceUrl = "last", sourceGroup = "keep", customOrder = 4),
                RssSource(sourceUrl = "first", sourceGroup = "keep", customOrder = 1),
                RssSource(sourceUrl = "hidden", sourceGroup = "other", customOrder = 2),
                RssSource(sourceUrl = "second", sourceGroup = "keep", customOrder = 3, enabled = false),
            )

            dao.saveManualOrder(listOf("last", "first", "second"))

            assertEquals(
                listOf("last", "hidden", "first", "second"),
                dao.flowAll().first().map { it.sourceUrl },
            )
            assertEquals(
                listOf("last", "first", "second"),
                dao.flowGroupSearch("keep").first().map { it.sourceUrl },
            )
            assertFalse(checkNotNull(dao.getByKey("second")).enabled)
        }
    }

    private suspend fun withDatabase(block: suspend (AppDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }
}
