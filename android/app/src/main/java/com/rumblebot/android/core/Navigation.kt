package com.rumblebot.android.core

enum class SeasonalEvent(val title: String, val keywords: List<String>) {
    HALLOWEEN("万圣节", listOf("万圣节", "hallow'send", "hallowsend", "halloween")),
    WINTER("冬幕节", listOf("冬幕节", "winterveil")),
    ARTHAS("阿尔萨斯", listOf("阿尔萨斯", "arthas", "lichking"));

    fun title(lang: AppLanguage): String = if (!lang.isEnglish) title else when (this) {
        HALLOWEEN -> "Hallow's End"
        WINTER -> "Winter Veil"
        ARTHAS -> "Arthas"
    }
}

sealed class NavigationOwner {
    data object Arena : NavigationOwner()
    data object Quests : NavigationOwner()
    data object Arclight : NavigationOwner()
    data class Seasonal(val event: SeasonalEvent) : NavigationOwner()

    val title: String
        get() = title(AppLanguage.ZH)

    fun title(lang: AppLanguage): String = when (this) {
        Arena -> if (lang.isEnglish) "PvP" else "竞技"
        Quests -> if (lang.isEnglish) "Quests" else "普通任务"
        Arclight -> if (lang.isEnglish) "Arclight" else "弧光任务"
        is Seasonal -> event.title(lang)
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
        get() = title(AppLanguage.ZH)

    fun title(lang: AppLanguage): String = if (!lang.isEnglish) {
        when (this) {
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
    } else {
        when (this) {
            Map -> "Map"
            Arena -> "PvP"
            Quests -> "Quests"
            Arclight -> "Arclight Surge"
            is Seasonal -> (event?.title(lang) ?: "Event")
            UnownedDetail -> "Event Detail"
            Other -> "Other Page"
            Unknown -> "Unknown"
            Loading -> "Loading"
            Authentication -> "Login / Account"
            Protected -> "Queue / Battle / Settlement"
        }
    }

    companion object {
        fun isMatching(t: TextSnapshot): Boolean = GameText.hasMatching(t)

        fun isAuthentication(t: TextSnapshot): Boolean = GameText.hasAuthentication(t)

        fun recognize(t: TextSnapshot, frame: Frame? = null): NavigationPage {
            if (isAuthentication(t)) return Authentication
            val hasTimer = t.hasTimer
            val isLoadingText = GameText.hasLoading(t)
            if (isMatching(t) || hasTimer || (!isLoadingText && GameText.hasPause(t)) ||
                (t.hasAny(GameText.RESTART) && t.hasAny(GameText.SURRENDER)) ||
                GameText.hasContinue(t, TextZone.LOWER) ||
                GameText.findVictory(t, TextZone.CONTENT) != null ||
                GameText.findDefeat(t, TextZone.CONTENT) != null ||
                GameText.findDraw(t, TextZone.CONTENT) != null
            ) {
                return Protected
            }

            val event = SeasonalEvent.entries.firstOrNull { ev ->
                t.hasAny(ev.keywords, zone = TextZone.HEADER)
            }
            val detail = GameText.hasStartOrPlay(t, TextZone.LOWER) && GameText.hasBack(t, TextZone.FOOTER)
            val queue = GameText.hasQueue(t, TextZone.LOWER)
            val cooperative = t.hasAny(GameText.NORMAL_COOP) || t.hasAny(GameText.HEROIC_COOP)
            if (AutomationEngine.eventList(t) || cooperative ||
                (event != null && (detail || queue || t.hasAny(GameText.CHALLENGES_TAB, zone = TextZone.TABS) || t.hasAny(GameText.REWARDS_TAB, zone = TextZone.TABS)))
            ) {
                return Seasonal(event)
            }

            if (GameText.isArenaScreen(t)) {
                return Arena
            }

            if (ArclightPage.matches(t, frame)) return Arclight

            if (GameText.isQuestsScreen(t)) {
                return Quests
            }

            if (GameText.OTHER_PANELS.any { t.find(it, exact = true, zone = TextZone.CONTENT) != null }) {
                return Other
            }

            if (GameText.hasMapTab(t, TextZone.FOOTER) ||
                t.hasAny(GameText.NEW_REWARD, zone = TextZone.FOOTER) ||
                (GameText.hasQuestFooter(t, TextZone.FOOTER) &&
                    (GameText.hasArenaFooter(t, TextZone.FOOTER) || t.hasAny(GameText.REWARD_WORD, zone = TextZone.FOOTER))) ||
                (GameText.hasArenaFooter(t, TextZone.FOOTER) &&
                    !GameText.hasBack(t, TextZone.FOOTER) &&
                    !GameText.hasRumble(t, TextZone.LOWER) &&
                    !GameText.hasStartOrPlay(t, TextZone.LOWER)) ||
                (frame != null &&
                    !isLoadingText &&
                    !GameText.hasBack(t, TextZone.FOOTER) &&
                    !detail &&
                    !queue &&
                    AutomationEngine.hasMapButtonRowVisual(frame))
            ) {
                return Map
            }

            if (detail || queue) return UnownedDetail
            if (GameText.hasBack(t, TextZone.FOOTER) || GameText.findClose(t, TextZone.ANY) != null) return Other

            val words = t.tokens.filter { it.confidence >= 0.25f }.map { it.text.uppercase() }
            val splash = words.any { it.contains("BLIZZARD") || it.contains("ENTERTAINMENT") } ||
                (words.any { it.contains("WARCRAFT") } && words.any { it.contains("RUMBLE") })
            if (isLoadingText || words.size < 3 || (words.size < 8 && splash)) {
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
