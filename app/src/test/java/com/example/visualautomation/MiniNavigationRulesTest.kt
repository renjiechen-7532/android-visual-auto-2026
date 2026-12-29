package com.example.visualautomation
import org.junit.Assert.*
import org.junit.Test
class MiniNavigationRulesTest {
    @Test fun navigation(){
        assertEquals(MiniPage.IDIOM_START, MiniNavigationRules.identify(listOf("选词闯关","开始游戏","动态广告内容")))
        assertEquals(MiniPage.IDIOM_LEVELS, MiniNavigationRules.identify(listOf("关卡选择","初级成语","12465","登录","签到")))
        assertEquals(MiniPage.QUIZ_HOME, MiniNavigationRules.identify(listOf("参与答题","首页","签到","答题","变化的题目")))
        assertEquals(MiniPage.QUIZ_PROFILE, MiniNavigationRules.identify(listOf("答题卡","每日签到","答题","登录","28")))
        assertEquals(MiniPage.LOGIN, MiniNavigationRules.identify(listOf("您的昵称","您的编号","保存","取消")))
        assertEquals(MiniPage.LOGIN, MiniNavigationRules.identify(listOf("您的昵称","您的编号","确定","取消")))
    }
    @Test fun unrelatedLabelsMayBeMissing(){
        assertEquals(MiniPage.IDIOM_LEVELS, MiniNavigationRules.identify(listOf("关卡选择","登录")))
        assertEquals(MiniPage.QUIZ_PROFILE, MiniNavigationRules.identify(listOf("答题卡","答题","登录")))
        assertEquals(MiniPage.QUIZ_HOME, MiniNavigationRules.identify(listOf("参与答题","首页","答题")))
        assertEquals(MiniPage.LOGIN, MiniNavigationRules.identify(listOf("您的编号","保存","取消")))
    }
    @Test fun refusesOtherPages(){
        assertEquals(MiniPage.BLOCKED, MiniNavigationRules.identify(listOf("确认观看激励视频","确定","取消")))
        assertEquals(MiniPage.BLOCKED, MiniNavigationRules.identify(listOf("验证码","登录","确认")))
        assertEquals(MiniPage.UNKNOWN, MiniNavigationRules.identify(listOf("开始游戏","关闭","广告")))
        assertEquals(MiniPage.UNKNOWN, MiniNavigationRules.identify(listOf("登录","确定","取消")))
    }
}
