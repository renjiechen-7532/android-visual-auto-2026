package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class DemoFlowTest {
    @Test fun requiresWatermarkAndUniqueExactMarker() {
        for (page in DemoPage.entries) {
            assertEquals(page, DemoFlow.identify(listOf(DemoFlow.WATERMARK, page.marker)))
            assertNull(DemoFlow.identify(listOf(page.marker)))
            assertNull(DemoFlow.identify(listOf(DemoFlow.WATERMARK, page.marker + "其他")))
        }
        assertNull(DemoFlow.identify(listOf(DemoFlow.WATERMARK, DemoPage.DESK.marker, DemoPage.LIST.marker)))
        assertNull(DemoFlow.identify(listOf(DemoFlow.WATERMARK, "未知窗口")))
    }

    @Test fun acceptsWhitespaceAndPunctuationInOcrLines() {
        assertEquals(DemoPage.DESK, DemoFlow.identify(listOf("纯 本地 演练", "模拟 桌面入口：")))
    }

    @Test fun branchesAndWaitStatesAreExplicit() {
        assertEquals(setOf(DemoPage.A_START, DemoPage.B_START), DemoFlow.next(DemoPage.GALLERY))
        assertEquals(setOf(DemoPage.A_CHECK, DemoPage.B_CHECK), DemoFlow.next(DemoPage.FILLED))
        assertEquals(setOf(DemoPage.QUALIFY_READY), DemoFlow.next(DemoPage.QUALIFY_WAIT))
        assertEquals(setOf(DemoPage.TIMER_END), DemoFlow.next(DemoPage.TIMER_WAIT))
        assertEquals(setOf(DemoPage.B_SECOND, DemoPage.FINISH), DemoFlow.next(DemoPage.TIMER_END))
        assertEquals(setOf(DemoPage.LIST, DemoPage.DONE), DemoFlow.next(DemoPage.REVIEW))
        assertTrue(DemoFlow.next(DemoPage.DONE).isEmpty())
        assertEquals(DemoGesture.LONG_PRESS, DemoPage.DETAIL.gesture)
        assertEquals(DemoGesture.SWIPE, DemoPage.SAVED.gesture)
        assertEquals(DemoGesture.WAIT, DemoPage.TIMER_WAIT.gesture)
    }

    @Test fun allFixturePagesReachableAndMarkersUnique() {
        val visited = mutableSetOf<DemoPage>()
        val pending = mutableListOf(DemoPage.DESK)
        while (pending.isNotEmpty()) {
            val page = pending.removeAt(0)
            if (visited.add(page)) pending.addAll(DemoFlow.next(page))
        }
        assertEquals(DemoPage.entries.toSet(), visited)
        assertEquals(DemoPage.entries.size, DemoPage.entries.map { DemoFlow.normalize(it.marker) }.toSet().size)
        for (page in DemoPage.entries) {
            val needsAction = page.gesture in setOf(DemoGesture.TAP, DemoGesture.LONG_PRESS, DemoGesture.SWIPE)
            assertEquals(needsAction, page.action.isNotEmpty())
        }
    }
}
