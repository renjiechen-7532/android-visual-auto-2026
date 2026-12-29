package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class NavigationDiagnosticsTest {
    @Test fun distinguishesStartupAdFromInPageBanner() {
        assertEquals(TransientScreen.STARTUP_AD, NavigationTransientRules.identify(listOf("广告", "跳过", "3秒")))
        assertEquals(TransientScreen.STARTUP_AD, NavigationTransientRules.identify(listOf("广告 跳过 3秒")))
        assertNull(NavigationTransientRules.identify(listOf("广告", "推荐项目", "进行中")))
        assertEquals(TransientScreen.LOADING, NavigationTransientRules.identify(listOf("正在加载")))
        assertNull(NavigationTransientRules.identify(listOf("广告", "跳过", "28秒后可获得奖励")))
        assertNull(NavigationTransientRules.identify(listOf("安全验证", "加载中")))
    }
    @Test fun delayedRenderingDoesNotCountAsFailureDuringGrace() {
        assertTrue(NavigationTiming.settling("OPENING", 9999L))
        assertFalse(NavigationTiming.settling("OPENING", 10000L))
        assertTrue(NavigationTiming.settling("DETAIL", 7999L))
        assertFalse(NavigationTiming.settling("DETAIL", 8000L))
        assertTrue(NavigationTiming.settling("SAVE_DIALOG", 2999L))
        assertFalse(NavigationTiming.settling("SAVE_DIALOG", 3000L))
        assertEquals(500L, NavigationTiming.SAVE_OBSERVE_MS)
    }
    @Test fun foregroundRecoveryWaitsButNeverTreatsOtherWindowAsReady() {
        val gate = ForegroundRecovery(12000L)
        assertEquals(ForegroundDecision.READY, gate.evaluate(true, 1000L))
        assertEquals(ForegroundDecision.WAIT_WITHOUT_GESTURE, gate.evaluate(false, 2000L))
        assertEquals(ForegroundDecision.WAIT_WITHOUT_GESTURE, gate.evaluate(false, 13999L))
        assertEquals(ForegroundDecision.TIMED_OUT, gate.evaluate(false, 14000L))
        assertEquals(ForegroundDecision.READY, gate.evaluate(true, 15000L))
        assertEquals(ForegroundDecision.WAIT_WITHOUT_GESTURE, gate.evaluate(false, 16000L))
    }
    @Test fun ringsOnlyOncePerIncident() {
        val alarm = AlarmEpisode()
        assertTrue(alarm.register())
        assertFalse(alarm.register())
        assertFalse(alarm.register())
        alarm.recover()
        assertTrue(alarm.register())
    }
    @Test fun reportExplainsReasonEvenWithoutImage() {
        val report = DiagnosticReport.format("测试时间", true, "确认按钮未唯一定位",
            FailureContext("项目打开", "我已知晓", "两个候选", "OCR 摘要", "第三次失败"))
        listOf("项目打开","我已知晓","两个候选","确认按钮未唯一定位","OCR 摘要","第三次失败")
            .forEach { assertTrue(report.contains(it)) }
    }
}
