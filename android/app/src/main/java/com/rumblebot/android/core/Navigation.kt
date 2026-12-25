package com.rumblebot.android.core

enum class SeasonalEvent(val title: String) {
    HALLOWEEN("万圣节"),
    WINTER("冬幕节"),
    ARTHAS("阿尔萨斯")
}

sealed class NavigationOwner {
    data object Arena : NavigationOwner()
    data object Quests : NavigationOwner()
    data object Arclight : NavigationOwner()
    data class Seasonal(val event: SeasonalEvent) : NavigationOwner()

    val title: String
        get() = when (this) {
            Arena -> "竞技"
            Quests -> "普通任务"
            Arclight -> "弧光任务"
            is Seasonal -> event.title
        }

    companion object {
        fun target(mode: String, questsExhausted: Boolean = false): NavigationOwner = when (mode) {
            "arclight" -> Arclight
            "pvp" -> Arena
            "halloween" -> Seasonal(SeasonalEvent.HALLOWEEN)
            "winter" -> Seasonal(SeasonalEvent.WINTER)
            "arthas" -> Seasonal(SeasonalEvent.ARTHAS)
            "" -> if (questsExhausted) Arena else Quests
            else -> Quests
        }
    }
}

sealed class NavigationPage {
    data object Map : NavigationPage()
    data object Arena : NavigationPage()
    data object Quests : NavigationPage()
    data object Arclight : NavigationPage()
    data class Seasonal(val event: SeasonalEvent?) : NavigationPage()
    data object UnownedDetail : NavigationPage()
    data object Other : NavigationPage()
    data object Unknown : NavigationPage()
    data object Loading : NavigationPage()
    data object Authentication : NavigationPage()
    data object Protected : NavigationPage()

    val title: String
        get() = when (this) {
            Map -> "地图"
            Arena -> "竞技页面"
            Quests -> "普通任务页面"
            Arclight -> "弧光任务页面"
            is Seasonal -> (event?.title ?: "季节活动") + "页面"
            UnownedDetail -> "归属待确认的详情页面"
            Other -> "其他页面"
            Unknown -> "未识别页面"
            Loading -> "加载页面"
            Authentication -> "账号选择或登录页面"
            Protected -> "匹配、战斗或结算页面"
        }

    companion object {
        private val MATCHING_KEYWORDS = listOf("正在寻找伙伴", "正在为你匹配", "匹配中", "正在匹配", "正在寻找对手")
        private val OTHER_PANELS = listOf("商店", "军队", "公会", "地下城", "收藏")

        fun isMatching(t: TextSnapshot): Boolean = MATCHING_KEYWORDS.any { t.has(it) }

        fun isAuthentication(t: TextSnapshot): Boolean =
            t.has("选择通行证") || t.has("以游客身份继续") || t.has("登录或创建") ||
                (t.has("战网通行证") && t.has("登录"))

        fun recognize(t: TextSnapshot, frame: Frame? = null): NavigationPage {
            if (isAuthentication(t)) return Authentication
            val hasTimer = t.hasTimer
            if (isMatching(t) || hasTimer || t.has("暂停") ||
                (t.has("重来") && t.has("投降")) ||
                t.has("继续", zone = TextZone.LOWER) ||
                t.find("胜利", exact = true, zone = TextZone.CONTENT) != null ||
                t.find("失败", exact = true, zone = TextZone.CONTENT) != null ||
                t.find("平局", exact = true, zone = TextZone.CONTENT) != null
            ) {
                return Protected
            }

            val event = SeasonalEvent.entries.firstOrNull { t.has(it.title, zone = TextZone.HEADER) }
            val detail = t.has("开始", zone = TextZone.LOWER) && t.has("返回", zone = TextZone.FOOTER)
            val queue = t.has("队列", zone = TextZone.LOWER)
            val cooperative = t.has("普通难度合作") || t.has("英雄难度合作")
            if (AutomationEngine.eventList(t) || cooperative ||
                (event != null && (detail || queue || t.has("挑战", zone = TextZone.TABS) || t.has("奖励", zone = TextZone.TABS)))
            ) {
                return Seasonal(event)
            }

            if (t.has("乱斗", zone = TextZone.LOWER) || t.has("好友决斗") ||
                (t.has("竞技", zone = TextZone.CONTENT) && (t.has("赛季") || detail || queue))
            ) {
                return Arena
            }

            if (ArclightPage.matches(t, frame)) return Arclight

            if (t.has("选择任务") || t.has("每日任务") ||
                (t.has("任务", zone = TextZone.CONTENT) &&
                    (t.has("经验") || t.has("开始", zone = TextZone.LOWER) || detail || queue))
            ) {
                return Quests
            }

            if (OTHER_PANELS.any { t.find(it, exact = true, zone = TextZone.CONTENT) != null }) {
                return Other
            }

            if (t.has("地图", zone = TextZone.FOOTER) ||
                t.has("新奖励", zone = TextZone.FOOTER) ||
                (t.find("任务", exact = false, zone = TextZone.FOOTER) != null &&
                    (t.has("竞技", zone = TextZone.FOOTER) || t.has("奖励", zone = TextZone.FOOTER)))
            ) {
                return Map
            }

            if (detail || queue) return UnownedDetail
            if (t.has("返回", zone = TextZone.FOOTER) || t.has("关闭", zone = TextZone.ANY)) return Other

            val words = t.tokens.filter { it.confidence >= 0.25f }.map { it.text.uppercase() }
            val splash = words.any { it.contains("BLIZZARD") || it.contains("ENTERTAINMENT") } ||
                (words.any { it.contains("WARCRAFT") } && words.any { it.contains("RUMBLE") })
            if (t.has("加载") || t.has("连接中") || words.size < 3 || (words.size < 8 && splash)) {
                return Loading
            }
            return Unknown
        }
    }
}

enum class NavigationAction { PROCEED, BACK, WAIT, RESTART }

class NavigationReconciler {
    private var context: NavigationOwner? = null
    private var returns: Int = 0
    private var unknownFingerprint: String? = null
    private var unknownFrames: Int = 0

    fun reset() {
        context = null
        returns = 0
        unknownFingerprint = null
        unknownFrames = 0
    }

    fun didOpen(owner: NavigationOwner) {
        context = owner
    }

    fun decide(page: NavigationPage, target: NavigationOwner, fingerprint: String): NavigationAction {
        return when (page) {
            NavigationPage.Protected, NavigationPage.Authentication -> {
                reset()
                NavigationAction.WAIT
            }
            NavigationPage.Loading -> {
                unknownFrames = 0
                unknownFingerprint = null
                NavigationAction.WAIT
            }
            NavigationPage.Map -> {
                context = null
                unknownFrames = 0
                unknownFingerprint = null
                NavigationAction.PROCEED
            }
            NavigationPage.Arena -> owned(NavigationOwner.Arena, target)
            NavigationPage.Quests -> owned(NavigationOwner.Quests, target)
            NavigationPage.Arclight -> owned(NavigationOwner.Arclight, target)
            is NavigationPage.Seasonal -> {
                if (page.event != null) {
                    owned(NavigationOwner.Seasonal(page.event), target)
                } else if (context is NavigationOwner.Seasonal && context == target) {
                    owned(target, target)
                } else {
                    returnOneLevel()
                }
            }
            NavigationPage.UnownedDetail -> {
                if (context == target) owned(target, target) else returnOneLevel()
            }
            NavigationPage.Other -> returnOneLevel()
            NavigationPage.Unknown -> {
                if (unknownFingerprint == fingerprint) {
                    unknownFrames++
                } else {
                    unknownFingerprint = fingerprint
                    unknownFrames = 1
                }
                if (unknownFrames < 3) {
                    NavigationAction.WAIT
                } else {
                    unknownFrames = 0
                    returnOneLevel()
                }
            }
        }
    }

    private fun owned(owner: NavigationOwner, target: NavigationOwner): NavigationAction {
        if (owner != target) {
            context = null
            return returnOneLevel()
        }
        returns = 0
        unknownFrames = 0
        unknownFingerprint = null
        context = owner
        return NavigationAction.PROCEED
    }

    private fun returnOneLevel(): NavigationAction {
        if (returns >= 5) {
            reset()
            return NavigationAction.RESTART
        }
        returns++
        context = null
        return NavigationAction.BACK
    }
}
