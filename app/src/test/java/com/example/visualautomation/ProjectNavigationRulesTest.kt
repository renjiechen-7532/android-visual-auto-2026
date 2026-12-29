package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class ProjectNavigationRulesTest {
    @Test fun sixProjectsUnlockInReadingOrder() {
        for (active in 0..5) {
            val labels = (0..5).map {
                when {
                    it < active -> "已完成"
                    it == active -> if (active == 5) "(进行亞" else "进行中"
                    else -> "锁定"
                }
            }
            assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(listOf("推荐项目") + labels))
            val ids = labels.indices.reversed().filter { ProjectNavigationRules.actionLabelMatches("进行中", labels[it]) }
            val boxes = ids.map {
                val y = 1100 + 250 * (it / 2)
                ProjectNavigationRules.Badge(400 + 440 * (it % 2), y, y + 40)
            }
            assertEquals(active, ids[ProjectNavigationRules.lastBadge(1050, boxes)!!])
        }
        assertEquals(ProjectPage.UNKNOWN, ProjectNavigationRules.identify(listOf("推荐项目") + List(6) { "已完成" }))
    }

    @Test fun deviceReportAndLastVisibleBadge() {
        val page = listOf("畅游时代", "推荐项目", "(进行亞", "(锁定合", "锁定凸")
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(page))
        for (other in listOf("锁定", "已完成", "进行", "未进行亞"))
            assertFalse(ProjectNavigationRules.actionLabelMatches("进行中", other))
        val boxes = listOf(ProjectNavigationRules.Badge(800,300,340),
            ProjectNavigationRules.Badge(300,303,343), ProjectNavigationRules.Badge(810,150,190))
        assertEquals(0, ProjectNavigationRules.lastBadge(100, boxes))
        assertEquals(2, ProjectNavigationRules.lastBadge(100, boxes.reversed()))
        assertNull(ProjectNavigationRules.lastBadge(350, boxes))
    }

    @Test fun ignoresChangingNumbersAndUnrelatedContent() {
        val required = listOf("推荐项目", "进行中")
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(required))
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(required +
            listOf("项目甲", "推广人数:12345", "最新数据：昨天", "锁定", "已完成")))
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(required +
            listOf("新标题", "3219", "其他轮播图")))
        assertEquals(ProjectPage.UNKNOWN, ProjectNavigationRules.identify(listOf("推荐项目", "锁定")))
    }

    @Test fun incidentalBracketOnStatusBadgeIsToleratedWithoutSubstringMatching() {
        val header = listOf("推荐项目", "畅游时代", "屏幕共享中")
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(header + "(进行中"))
        assertEquals(ProjectPage.LIST, ProjectNavigationRules.identify(header + "（进行中）"))
        assertEquals(ProjectPage.UNKNOWN, ProjectNavigationRules.identify(header + "不在进行中"))
        assertTrue(ProjectNavigationRules.actionLabelMatches("进行中", "(进行中"))
        assertFalse(ProjectNavigationRules.actionLabelMatches("进行中", "进行中的项目"))
        assertFalse(ProjectNavigationRules.actionLabelMatches("确认", "(确认"))
        assertNull(ProjectNavigationRules.exactIndex("进行中", listOf("(进行中", "进行中")))
    }
    @Test fun actionContextIsNecessary() {
        assertEquals(ProjectPage.UNKNOWN, ProjectNavigationRules.identify(listOf("确认", "取消")))
        assertEquals(ProjectPage.SAVE_DIALOG, ProjectNavigationRules.identify(listOf("是否保存图片", "确认")))
        assertEquals(ProjectPage.DETAIL, ProjectNavigationRules.identify(listOf("二维码", "点击二维码保存图片或截图保存")))
        assertEquals(ProjectPage.UNKNOWN, ProjectNavigationRules.identify(listOf("二维码")))
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(
            listOf("我已知晓", "免责声明", "第三方服务", "隐私与财产安全")))
        assertEquals(ProjectPage.SAVED, ProjectNavigationRules.identify(listOf("保存成功")))
    }

    @Test fun duplicateTargetAndRewardPromptDoNotLeadToClicks() {
        assertNull(ProjectNavigationRules.exactIndex("进行中", listOf("进行中", "项目", "进行中")))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(
            listOf("推荐项目", "进行中", "确认观看广告并完成签到", "确定")))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(listOf("支付密码", "确认")))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(listOf("保存失败")))
    }
    @Test fun disclaimerRecognizesObservedJiYiOcrSubstitution() {
        // Sanitized excerpts from the device's failed OCR report, including mixed background.
        val report = listOf("畅游时代", "科技创想", "温馨提示",
            "您即将进入第三方提供的广告服务,请勿轻易相信抽奖/",
            "付费等信息,谨慎判断。注意保护您的隐私与财产安全,广",
            "告一律不构成畅游时代消费投资与建议。",
            "浏览视频前靖仔细阅读以下免责声明",
            "广告內容由广告商提供,相关产品、服务将由第三方广告 商家",
            "承担。用户在游览广告时消费的产品或服务,请务必 保存商家",
            "屏幕共享中", "我己知晓", "(锁定", "消息 慈善")
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(report))
        assertTrue(ProjectNavigationRules.notice(report).button)
        assertTrue(ProjectNavigationRules.notice(report).summary().contains("OCR：我己知晓"))
        assertTrue(ProjectNavigationRules.actionLabelMatches("我已知晓", "我己知晓"))
        assertTrue(ProjectNavigationRules.actionLabelMatches("我已知晓", "我 己 知 晓"))
        assertEquals(report.indexOf("我己知晓"), ProjectNavigationRules.exactIndex("我已知晓", report))
        assertNull(ProjectNavigationRules.exactIndex("我已知晓", listOf("我已知晓", "我己知晓")))
        assertFalse(ProjectNavigationRules.actionLabelMatches("我已知晓", "我己知晓并同意支付"))
        assertFalse(ProjectNavigationRules.actionLabelMatches("我已知晓", "我不知道"))
        assertEquals(ProjectPage.NOTICE_INCOMPLETE, ProjectNavigationRules.identify(listOf("我己知晓")))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(report + "确认支付"))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(report + "观看激励视频完成"))
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(report - "我己知晓", listOf("我己知晓")))
    }
    @Test fun disclaimerOnlyRequiresRelevantEvidence() {
        val list = listOf("推荐项目", "进行中", "最新数据：2026-12-29")
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(list +
            listOf("温馨提示", "浏览视频前请仔细阅读以下免责声明", "我已知晓")))
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(list +
            listOf("温馨提示", "您即将进入第三方提供的", "广告服务", "我已知晓")))
        assertEquals(ProjectPage.NOTICE, ProjectNavigationRules.identify(list +
            listOf("浏览视频前请仔细阅读以下免责", "声明"), listOf("温馨提示", "我已知晓")))
        assertEquals(ProjectPage.NOTICE_INCOMPLETE, ProjectNavigationRules.identify(list +
            listOf("温馨提示", "免责声明")))
        assertEquals(ProjectPage.NOTICE_INCOMPLETE, ProjectNavigationRules.identify(list +
            listOf("我已知晓")))
        assertEquals(ProjectPage.BLOCKED, ProjectNavigationRules.identify(list +
            listOf("温馨提示", "免责声明", "我已知晓", "确认支付")))
    }
}
