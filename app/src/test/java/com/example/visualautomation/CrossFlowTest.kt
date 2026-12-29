package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class CrossFlowTest {
    @Test fun requiresWatermarkAndExactlyOnePage() {
        for (page in CrossPage.entries) {
            assertEquals(page, CrossFlow.identify(listOf(CrossFlow.WATERMARK, page.marker)))
            assertNull(CrossFlow.identify(listOf(page.marker)))
            assertNull(CrossFlow.identify(listOf(CrossFlow.WATERMARK, page.marker + "未知")))
        }
        assertNull(CrossFlow.identify(listOf(CrossFlow.WATERMARK, CrossPage.A_START.marker, CrossPage.B_REGISTER.marker)))
        assertNull(CrossFlow.identify(listOf(CrossFlow.WATERMARK, "其他界面")))
    }

    @Test fun sequenceCrossesTwoPackagesAndFinishesWithHome() {
        val steps = mutableListOf<CrossPage>()
        var page: CrossPage? = CrossPage.A_START
        while (page != null) {
            val current = page
            assertFalse(steps.contains(current))
            steps.add(current)
            page = CrossFlow.next(current)
        }
        assertEquals(CrossPage.entries.toList(), steps)
        assertEquals(listOf(CrossScope.ALPHA, CrossScope.BETA, CrossScope.BETA, CrossScope.BETA,
            CrossScope.BETA, CrossScope.ALPHA, CrossScope.ALPHA), steps.map { it.scope })
        assertEquals(CrossAction.HOME, steps.last().action)
        assertEquals(CrossAction.LONG_PRESS, CrossPage.B_REGISTER.action)
        assertEquals(CrossAction.SWIPE_UP, CrossPage.B_GESTURE.action)
        assertEquals(CrossAction.WAIT, CrossPage.B_WAIT.action)
    }

    @Test fun unrelatedScopesHaveNoTargetPackage() {
        assertNull(CrossFlow.packageFor(CrossScope.OTHER))
        assertNull(CrossFlow.packageFor(CrossScope.UNKNOWN))
        assertNull(CrossFlow.packageFor(CrossScope.HOME))
        assertNull(CrossFlow.packageFor(CrossScope.OWN))
        assertNotEquals(CrossFlow.packageFor(CrossScope.ALPHA), CrossFlow.packageFor(CrossScope.BETA))
    }
}
