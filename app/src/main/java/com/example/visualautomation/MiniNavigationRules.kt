package com.example.visualautomation

internal enum class MiniPage { IDIOM_START, IDIOM_LEVELS, QUIZ_HOME, QUIZ_PROFILE, LOGIN, BLOCKED, UNKNOWN }
internal object MiniNavigationRules {
    fun identify(lines: List<String>): MiniPage {
        val norm=lines.map(DesktopNameRules::normalized)
        val joined=norm.joinToString("")
        fun exact(s:String)=DesktopNameRules.normalized(s) in norm
        fun has(s:String)=joined.contains(DesktopNameRules.normalized(s))
        if(ProjectNavigationRules.identify(lines)==ProjectPage.BLOCKED ||
            listOf("观看激励视频","点击领取奖励","确认观看奖励","输入密码","允许访问通讯录","登录失败","编号错误").any(::has))return MiniPage.BLOCKED
        if((has("您的编号")||has("你的编号"))&&(has("您的昵称")||has("你的昵称"))&&exact("取消")&&
            (exact("确定")||exact("保存")))return MiniPage.LOGIN
        if(exact("开始游戏")&&(has("选词闯关")||has("成语专家")||has("趣玩猜成语")))return MiniPage.IDIOM_START
        if(has("关卡选择")&&(has("初级成语")||has("中级成语")||has("高级成语"))&&exact("登录"))return MiniPage.IDIOM_LEVELS
        if(has("答题卡")&&has("每日签到")&&exact("登录")&&exact("答题"))return MiniPage.QUIZ_PROFILE
        if(exact("答题")&&exact("首页")&&exact("签到")&&(has("参与答题")||has("快乐答题")||has("互动答题")))return MiniPage.QUIZ_HOME
        return MiniPage.UNKNOWN
    }
}
