package io.legado.app.ui.book.readRecord

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadRecordDeleteStateTest {
    @Test
    fun `勾选后关闭不删除也不跳过下次确认`() = runTest {
        val state = ReadRecordDeleteState()
        val deleted = mutableListOf<String>()
        state.dialog.test {
            assertNull(awaitItem())
            state.request { deleted.add("取消的记录") }
            assertEquals(false, awaitItem()?.skipNextTime)
            state.setSkipNextTime(true)
            assertEquals(true, awaitItem()?.skipNextTime)
            state.dismiss()
            assertNull(awaitItem())
            state.confirm()
            state.request { deleted.add("下一条") }
            assertEquals(false, awaitItem()?.skipNextTime)
            assertEquals(emptyList<String>(), deleted)
            state.confirm()
            assertNull(awaitItem())
            assertEquals(listOf("下一条"), deleted)
        }
    }

    @Test
    fun `确认后仅单删免提示且取消批删不会改变已确认的选择`() = runTest {
        val state = ReadRecordDeleteState()
        var count = 0
        state.request { count++ }
        state.setSkipNextTime(true)
        state.confirm()
        state.confirm()
        state.request { count++ }
        assertEquals(2, count)
        state.request(batch = true) { count++ }
        state.dialog.test {
            assertEquals(true, awaitItem()?.skipNextTime)
            state.setSkipNextTime(false)
            assertEquals(false, awaitItem()?.skipNextTime)
            state.dismiss()
            assertNull(awaitItem())
        }
        state.request { count++ }
        assertEquals(3, count)
    }
}
