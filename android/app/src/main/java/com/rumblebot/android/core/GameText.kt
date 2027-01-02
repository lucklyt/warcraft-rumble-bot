package com.rumblebot.android.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Centralized bilingual (Chinese + English) Warcraft Rumble UI token sets and predicates.
 * Keeps English substring collisions (e.g. "map" vs "World Map", "start" vs "Restart",
 * "claim" vs "Claim Reward") isolated in one place.
 */
object GameText {
    val NEW_REWARD = listOf("新奖励", "newreward", "newrewards")
    val DAILY_REWARD_CLAIM = listOf("领取奖励", "claimreward", "claimrewards")
    val CONTINUE = listOf("继续", "continue")
    val WORLD_MAP = listOf("世界地图", "worldmap")
    val TRY_AGAIN = listOf("再试一次", "tryagain")
    val VICTORY = listOf("胜利", "victory")
    val DEFEAT = listOf("失败", "战败", "defeat")
    val DRAW = listOf("平局", "draw", "tie")
    val BATTLE_REWARDS = listOf("战斗奖励", "战斗奖动", "combatrewards", "combatreward", "battlerewards", "battlereward")
    val RESUME = listOf("继续", "返回战斗", "resume", "resumebattle")
    val RESTART = listOf("重来", "restart")
    val SURRENDER = listOf("投降", "surrender")
    val QUEUE = listOf("队列", "queueup", "queue")
    val RUMBLE = listOf("乱斗", "let'srumble", "letsrumble", "rumble")
    val FRIENDLY_DUEL = listOf("好友决斗", "friendlyduel")
    val VICTORY_ROAD = listOf("胜利之路", "荣耀之路", "victoryroad")
    val SEASON = listOf("赛季", "season")
    val LOADING = listOf("加载", "连接中", "loading", "connecting")
    val MATCHING = listOf(
        "正在寻找伙伴",
        "正在为你匹配",
        "匹配中",
        "正在匹配",
        "正在寻找对手",
        "lookingforpartner",
        "lookingforapartner",
        "lookingforaraidpartner",
        "matchingyounow",
        "searchingforopponent",
        "searchingforpartner",
        "findingopponent",
        "findingmatch",
        "matchmaking"
    )
    val AUTH_SINGLE = listOf(
        "选择通行证",
        "以游客身份继续",
        "登录或创建",
        "continueasguest",
        "loginorcreate",
        "selectaccount",
        "signintobattle.net",
        "battlenetlogin"
    )
    val OTHER_PANELS = listOf(
        "商店", "军队", "公会", "地下城", "收藏",
        "store", "shop", "army", "guild", "dungeon", "dungeons", "collection"
    )
    val ERROR_PHRASES = listOf(
        "连接错误", "会话错误", "发生错误", "网络错误", "服务器错误",
        "领取任务奖励失败", "领取失败", "奖励失败", "获取失败", "请求失败", "操作失败",
        "connectionerror", "sessionerror", "networkerror", "servererror", "armyboarderror",
        "erroroccurred", "failedtoclaimquestreward", "failedtoclaimpendingreward",
        "failedtoclaim", "failedtofindgame", "claimfailed", "requestfailed"
    )
    val ERROR_DISMISS = listOf(
        "重试", "确定", "重新连接", "好的", "知道了",
        "retry", "reconnect", "confirm", "okay", "ok", "gotit"
    )
    val SKIP_CUTSCENE = listOf("点击跳", "taptoskip")
    val MINI_CHOICE = listOf(
        "士兵选择", "主将选择",
        "troopchoice", "leaderchoice", "splitleaderchoice",
        "chooseamini", "choosealeader", "minichoice", "selectamini", "selectaleader"
    )
    val LEVEL_UP = listOf("等级提升", "levelup")
    val XP_CHOICE = listOf("选择经验", "经验选择", "choosexp", "selectxp")
    val SELECT = listOf("选择", "select", "choose")
    val UNCLAIMED_ITEMS = listOf("未领取的物品", "unclaimeditems", "unclaimedrewards")
    val QUIT_GAME = listOf("退出游戏", "quitgame", "exitgame")
    val CANCEL = listOf("取消", "cancel")
    val ARCLIGHT_KEYWORDS = listOf("弧光", "arclight", "arclightsurge", "战队成员会替换", "yourarmyisreplacedwith", "replacedwith")
    val START_OR_PLAY = listOf("开始", "start", "play")
    val REWARD_WORD = listOf("奖励", "reward", "rewards")
    val CHALLENGE_STEPS = listOf("挑战步骤", "challengesteps")
    val CHALLENGES_TAB = listOf("挑战", "challenges")
    val MISSIONS_TAB = listOf("任务", "missions", "quests")
    val REWARDS_TAB = listOf("奖励", "rewards")
    val NORMAL_COOP = listOf("普通难度合作", "normalco-op", "normalcoop")
    val HEROIC_COOP = listOf("英雄难度合作", "heroicco-op", "heroiccoop")

    val QUEST_COUNTDOWN_REGEX = Regex(
        "(?:[0-9]+\\s*(?:小时|分钟|分|秒)|(?:^|[^a-z])[0-9]+\\s*(?:d|h|hr|hrs|hour|hours|m|min|mins|minute|minutes|s|sec|secs)(?:$|[^a-z]))"
    )

    private fun stripEdgeNoise(cleaned: String): String =
        cleaned.trim('!', '！', '.', ',', ':', ';', '|', '_', '-', '\'', '"', '(', ')', '[', ']', '~')

    private fun confusableKey(s: String): String =
        s.replace('1', 'l')
            .replace('|', 'l')
            .replace('0', 'o')
            .replace("rn", "m")

    internal fun levenshtein(a: String, b: String, maxDist: Int): Int {
        if (a == b) return 0
        if (abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    internal fun fuzzyWordMatch(rawText: String, target: String): Boolean {
        val obs = confusableKey(stripEdgeNoise(TextSnapshot.cleaned(rawText)))
        val tgt = confusableKey(stripEdgeNoise(TextSnapshot.cleaned(target)))
        if (obs.isEmpty() || tgt.isEmpty()) return false
        if (obs == tgt) return true
        if (!tgt.all { it in 'a'..'z' }) return false
        if (tgt.length <= 3) return false

        if (tgt in setOf("quest", "quests") && obs in setOf("guest", "guests")) return false
        if (tgt == "start" && (obs == "star" || obs.contains("restart"))) return false
        if (tgt == "claim" && isDailyRewardText(TextSnapshot.cleaned(rawText))) return false

        return when {
            tgt.length == 4 ->
                obs.length == 4 &&
                    obs[0] == tgt[0] &&
                    levenshtein(obs, tgt, 1) <= 1
            tgt.length in 5..6 -> {
                val firstOk = obs[0] == tgt[0] ||
                    (tgt[0] == 'q' && obs[0] == 'o') ||
                    (obs.length == tgt.length + 1 && obs.substring(1) == tgt)
                obs.length in (tgt.length - 1)..(tgt.length + 1) &&
                    firstOk &&
                    levenshtein(obs, tgt, 1) <= 1
            }
            else -> {
                val maxDist = if (tgt.length >= 9) 2 else 1
                obs.length in (tgt.length - 1)..(tgt.length + 1) &&
                    levenshtein(obs, tgt, maxDist) <= maxDist
            }
        }
    }

    internal fun fuzzyPhraseMatch(rawText: String, target: String): Boolean {
        val obs = confusableKey(stripEdgeNoise(TextSnapshot.cleaned(rawText)))
        val tgt = confusableKey(stripEdgeNoise(TextSnapshot.cleaned(target)))
        if (obs.isEmpty() || tgt.isEmpty()) return false
        if (obs.contains(tgt)) return true
        if (tgt.length < 6 || !tgt.all { it in 'a'..'z' || it in '0'..'9' }) return false
        val maxWholeDist = if (tgt.length >= 9) 2 else 1
        if (obs.length in (tgt.length - 1)..(tgt.length + 4) &&
            levenshtein(obs, tgt, maxWholeDist) <= maxWholeDist
        ) {
            return true
        }
        if (obs.length > tgt.length && obs.length <= 48) {
            for (i in 0..(obs.length - tgt.length)) {
                if (levenshtein(obs.substring(i, i + tgt.length), tgt, 1) <= 1) return true
            }
        }
        return false
    }

    fun findFuzzy(
        t: TextSnapshot,
        targets: List<String>,
        zone: TextZone = TextZone.ANY,
        wordOnly: Boolean = false
    ): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    targets.any { tgt ->
                        if (wordOnly) fuzzyWordMatch(tok.text, tgt)
                        else fuzzyPhraseMatch(tok.text, tgt)
                    }
            }
            .maxByOrNull { it.confidence }

    fun hasFuzzy(
        t: TextSnapshot,
        targets: List<String>,
        zone: TextZone = TextZone.ANY,
        wordOnly: Boolean = false
    ): Boolean = findFuzzy(t, targets, zone, wordOnly) != null

    fun isDailyRewardText(cleaned: String): Boolean =
        cleaned.contains("奖") || cleaned.contains("reward") || fuzzyPhraseMatch(cleaned, "reward")

    fun hasDailyRewardClaim(t: TextSnapshot, zone: TextZone = TextZone.ANY): Boolean =
        hasFuzzy(t, DAILY_REWARD_CLAIM, zone)

    fun isExactClaimLabel(rawText: String): Boolean {
        val rawCleaned = TextSnapshot.cleaned(rawText)
        if (isDailyRewardText(rawCleaned)) return false
        val c = rawCleaned.trim('!', '！')
        return c == "领取" || fuzzyWordMatch(rawText, "claim")
    }

    fun isPopupClaimLabel(rawText: String): Boolean {
        val rawCleaned = TextSnapshot.cleaned(rawText)
        if (isDailyRewardText(rawCleaned)) return false
        val c = rawCleaned.trim('!', '！')
        return isExactClaimLabel(rawText) ||
            c.startsWith("领取") ||
            c.startsWith("claim")
    }

    fun isBattleStartLabel(rawText: String): Boolean {
        val c = TextSnapshot.cleaned(rawText).trim('!', '！')
        return c == "开始" || fuzzyWordMatch(rawText, "start") || fuzzyWordMatch(rawText, "play")
    }

    fun isQuestStartLabel(rawText: String): Boolean {
        val c = TextSnapshot.cleaned(rawText).trim('!', '！')
        return c.contains("开始") || fuzzyWordMatch(rawText, "start") || fuzzyWordMatch(rawText, "play")
    }

    fun findStartOrPlay(t: TextSnapshot, zone: TextZone = TextZone.ANY): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    isQuestStartLabel(tok.text)
            }
            .maxByOrNull { tok -> tok.confidence }

    fun hasStartOrPlay(t: TextSnapshot, zone: TextZone = TextZone.ANY): Boolean =
        findStartOrPlay(t, zone) != null

    fun findVictory(t: TextSnapshot, zone: TextZone = TextZone.ANY): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).trim('!', '！') == "胜利" ||
                        fuzzyWordMatch(tok.text, "victory"))
            }
            .maxByOrNull { it.confidence }

    fun findDefeat(t: TextSnapshot, zone: TextZone = TextZone.ANY): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).trim('!', '！').let { it == "失败" || it == "战败" } ||
                        fuzzyWordMatch(tok.text, "defeat"))
            }
            .maxByOrNull { it.confidence }

    fun findDraw(t: TextSnapshot, zone: TextZone = TextZone.ANY): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).trim('!', '！') == "平局" ||
                        fuzzyWordMatch(tok.text, "draw") ||
                        fuzzyWordMatch(tok.text, "tie"))
            }
            .maxByOrNull { it.confidence }

    fun findContinue(t: TextSnapshot, zone: TextZone = TextZone.LOWER): TextToken? =
        findFuzzy(t, CONTINUE, zone)

    fun hasContinue(t: TextSnapshot, zone: TextZone = TextZone.LOWER): Boolean =
        findContinue(t, zone) != null

    fun findWorldMap(t: TextSnapshot, zone: TextZone = TextZone.LOWER): TextToken? =
        findFuzzy(t, WORLD_MAP, zone)

    fun hasWorldMap(t: TextSnapshot, zone: TextZone = TextZone.LOWER): Boolean =
        findWorldMap(t, zone) != null

    fun hasTryAgain(t: TextSnapshot, zone: TextZone = TextZone.LOWER): Boolean =
        hasFuzzy(t, TRY_AGAIN, zone)

    fun hasLoading(t: TextSnapshot): Boolean =
        hasFuzzy(t, LOADING)

    fun hasMatching(t: TextSnapshot): Boolean =
        hasFuzzy(t, MATCHING)

    fun findRumble(t: TextSnapshot, zone: TextZone = TextZone.LOWER): TextToken? =
        findFuzzy(t, RUMBLE, zone, wordOnly = true)

    fun hasRumble(t: TextSnapshot, zone: TextZone = TextZone.LOWER): Boolean =
        findRumble(t, zone) != null

    fun findQueue(t: TextSnapshot, zone: TextZone = TextZone.LOWER): TextToken? =
        findFuzzy(t, QUEUE, zone, wordOnly = true)

    fun hasQueue(t: TextSnapshot, zone: TextZone = TextZone.LOWER): Boolean =
        findQueue(t, zone) != null

    fun findMapTab(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    TextSnapshot.cleaned(tok.text).trim('!', '！').let { it == "地图" || it == "map" }
            }
            .maxByOrNull { it.confidence }

    fun hasMapTab(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): Boolean =
        findMapTab(t, zone) != null

    fun findArenaFooter(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    TextSnapshot.cleaned(tok.text).trim('!', '！').let {
                        it.contains("竞技") || it == "pvp"
                    }
            }
            .maxByOrNull { it.confidence }

    fun hasArenaFooter(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): Boolean =
        findArenaFooter(t, zone) != null

    fun findQuestFooter(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).contains("任务") ||
                        fuzzyWordMatch(tok.text, "quest") ||
                        fuzzyWordMatch(tok.text, "quests"))
            }
            .maxByOrNull { it.confidence }

    fun hasQuestFooter(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): Boolean =
        findQuestFooter(t, zone) != null

    fun findBack(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).contains("返回") ||
                        fuzzyWordMatch(tok.text, "back") ||
                        fuzzyWordMatch(tok.text, "return"))
            }
            .maxByOrNull { it.confidence }

    fun hasBack(t: TextSnapshot, zone: TextZone = TextZone.FOOTER): Boolean =
        findBack(t, zone) != null

    fun findClose(t: TextSnapshot, zone: TextZone = TextZone.ANY): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    zone.contains(tok.rect.midY, t.viewport) &&
                    (TextSnapshot.cleaned(tok.text).contains("关闭") ||
                        fuzzyWordMatch(tok.text, "close"))
            }
            .maxByOrNull { it.confidence }

    fun hasPause(t: TextSnapshot): Boolean =
        t.tokens.any { tok ->
            tok.confidence >= 0.25f &&
                (TextSnapshot.cleaned(tok.text).trim('!', '！') == "暂停" ||
                    fuzzyWordMatch(tok.text, "pause") ||
                    fuzzyWordMatch(tok.text, "paused") ||
                    fuzzyPhraseMatch(tok.text, "gamepaused"))
        }

    fun findMax(t: TextSnapshot): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    TextSnapshot.cleaned(tok.text).let { it.contains("最大") || it == "max" }
            }
            .maxByOrNull { it.confidence }

    fun hasMax(t: TextSnapshot): Boolean = findMax(t) != null

    fun hasHorizontalPlayRow(t: TextSnapshot): Boolean {
        val raw = t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    TextZone.LOWER.contains(tok.rect.midY, t.viewport) &&
                    isQuestStartLabel(tok.text)
            }
            .sortedBy { it.center.x }
        if (raw.size < 2) return false
        val deduped = ArrayList<TextToken>()
        for (tok in raw) {
            val dup = deduped.any { existing ->
                hypot(existing.center.x - tok.center.x, existing.center.y - tok.center.y) <
                    maxOf(existing.rect.height, tok.rect.height) * 0.8
            }
            if (!dup) deduped.add(tok)
        }
        if (deduped.size < 2) return false
        val minDx = t.viewport.width * 0.18
        for (i in deduped.indices) {
            for (j in i + 1 until deduped.size) {
                val a = deduped[i]
                val b = deduped[j]
                val yTol = maxOf(a.rect.height, b.rect.height) * 1.4
                if (abs(a.center.y - b.center.y) <= yTol && abs(a.center.x - b.center.x) >= minDx) {
                    return true
                }
            }
        }
        return false
    }

    internal fun containsQuestWord(rawText: String): Boolean {
        if (TextSnapshot.cleaned(rawText).contains("任务")) return true
        return rawText.split(Regex("\\s+")).any { word ->
            word.isNotBlank() && (fuzzyWordMatch(word, "quest") || fuzzyWordMatch(word, "quests"))
        }
    }

    fun isQuestSelectionHint(t: TextSnapshot): Boolean =
        hasFuzzy(
            t,
            listOf(
                "选择任务",
                "奖励任务",
                "selectaquest",
                "selectquest",
                "choosequest",
                "bonusquest",
                "时间剩余",
                "timeremaining"
            )
        )

    fun isQuestsScreen(t: TextSnapshot): Boolean {
        if (hasMapTab(t, TextZone.FOOTER) || hasArenaFooter(t, TextZone.FOOTER)) {
            return false
        }
        if (isQuestSelectionHint(t) ||
            hasFuzzy(t, listOf("每日任务", "dailyquest", "dailyquests")) ||
            (!hasBack(t, TextZone.FOOTER) && hasHorizontalPlayRow(t))
        ) {
            return true
        }
        val footerTop = t.viewport.minY + t.viewport.height * 0.70
        val hasQuestContent = t.tokens.any { tok ->
            tok.confidence >= 0.05f &&
                TextZone.CONTENT.contains(tok.rect.midY, t.viewport) &&
                tok.rect.midY < footerTop &&
                containsQuestWord(tok.text)
        }
        if (!hasQuestContent) return false
        return hasFuzzy(t, listOf("经验", "xp", "exp", "时间剩余", "timeremaining", "reward:")) ||
            hasStartOrPlay(t, zone = TextZone.LOWER) ||
            hasQueue(t, zone = TextZone.LOWER)
    }

    fun isArenaScreen(t: TextSnapshot): Boolean {
        if (hasRumble(t, zone = TextZone.LOWER) ||
            hasFuzzy(t, FRIENDLY_DUEL) ||
            hasFuzzy(t, VICTORY_ROAD, zone = TextZone.CONTENT)
        ) {
            return true
        }
        val hasArenaContent = t.tokens.any { tok ->
            tok.confidence >= 0.05f &&
                TextZone.CONTENT.contains(tok.rect.midY, t.viewport) &&
                (TextSnapshot.cleaned(tok.text).trim('!', '！').let {
                    it.contains("竞技") || it == "pvp" || it.startsWith("pvp")
                } || fuzzyPhraseMatch(tok.text, "pvpseason"))
        }
        if (!hasArenaContent) return false
        val detail = hasStartOrPlay(t, zone = TextZone.LOWER) && hasBack(t, TextZone.FOOTER)
        return hasFuzzy(t, SEASON) || detail || hasQueue(t, zone = TextZone.LOWER)
    }

    fun hasAuthentication(t: TextSnapshot): Boolean {
        if (t.hasAny(AUTH_SINGLE)) return true
        return t.hasAny(listOf("战网通行证", "battle.net")) &&
            t.hasAny(listOf("登录", "login", "signin"))
    }

    fun hasErrorDismissButton(t: TextSnapshot): TextToken? =
        t.tokens
            .filter { tok ->
                tok.confidence >= 0.05f &&
                    (TextZone.CONTENT.contains(tok.rect.midY, t.viewport) ||
                        TextZone.LOWER.contains(tok.rect.midY, t.viewport)) &&
                    TextSnapshot.cleaned(tok.text).trim('!', '！').let { c ->
                        c in setOf("重试", "确定", "重新连接", "好的", "知道了", "retry", "reconnect", "confirm", "okay", "ok", "gotit")
                    }
            }
            .maxByOrNull { it.confidence }
}
