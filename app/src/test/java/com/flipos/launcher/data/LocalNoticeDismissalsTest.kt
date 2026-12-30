package com.flipos.launcher.data

import org.junit.Test
import org.junit.Assert.*

class LocalNoticeDismissalsTest {
    @Test fun onlyOngoingCanBeLocallyHidden() {
        val filter = LocalNoticeDismissals()
        val ongoing = LocalNoticeDismissals.Entry("music", "digest1", false)
        val ordinary = LocalNoticeDismissals.Entry("message", "digest2", true)
        assertTrue(filter.hide(ongoing))
        assertFalse(filter.hide(ongoing))
        assertFalse(filter.hide(ordinary))
        assertEquals(listOf(ordinary), filter.visible(listOf(ongoing, ordinary)))
        assertEquals(listOf(ordinary), filter.visible(listOf(ongoing, ordinary)))
    }

    @Test fun materialUpdateOrRemovedAndRepostedKeyReappears() {
        val filter = LocalNoticeDismissals()
        val ongoing = LocalNoticeDismissals.Entry("service", "old", false)
        filter.hide(ongoing)
        assertTrue(filter.visible(listOf(ongoing)).isEmpty())
        val changed = ongoing.copy(signature = "new")
        assertEquals(listOf(changed), filter.visible(listOf(changed)))
        filter.hide(changed)
        assertEquals(emptyList<LocalNoticeDismissals.Entry>(), filter.visible(emptyList()))
        assertEquals(listOf(changed), filter.visible(listOf(changed)))
        filter.hide(changed)
        val clearable = changed.copy(clearable = true)
        assertEquals(listOf(clearable), filter.visible(listOf(clearable)))
    }
}
