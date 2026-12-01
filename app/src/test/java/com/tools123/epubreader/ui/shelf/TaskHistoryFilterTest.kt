package com.tools123.epubreader.ui.shelf

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskHistoryFilterTest {
    @Test fun pdfStatesFollowTheServerLifecycle() {
        for (state in listOf("upload", "queued", "running")) assertEquals(TaskHistoryFilter.ACTIVE, pdfHistoryFilter(state))
        for (state in listOf("done", "delivered")) assertEquals(TaskHistoryFilter.COMPLETED, pdfHistoryFilter(state))
        for (state in listOf("cancelled", "expired")) assertEquals(TaskHistoryFilter.STOPPED, pdfHistoryFilter(state))
        assertEquals(TaskHistoryFilter.FAILED, pdfHistoryFilter("failed"))
    }

    @Test fun translationFiltersUseStoredValuesInEveryLanguage() {
        assertEquals(TaskHistoryFilter.ACTIVE, translationHistoryFilter("进行中"))
        assertEquals(TaskHistoryFilter.COMPLETED, translationHistoryFilter("已完成"))
        assertEquals(TaskHistoryFilter.FAILED, translationHistoryFilter("失败"))
        for (state in listOf("已停止", "未完成")) assertEquals(TaskHistoryFilter.STOPPED, translationHistoryFilter(state))
    }
}
