package com.rumblebot.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PerceptionCoreTest {

    private class CanvasBuffer(val width: Int, val height: Int, bgR: Int = 52, bgG: Int = 56, bgB: Int = 66) {
        private val bytes = ByteArray(width * height * 4)

        init {
            for (i in 0 until width * height) {
                val p = i * 4
                bytes[p] = bgR.toByte()
                bytes[p + 1] = bgG.toByte()
                bytes[p + 2] = bgB.toByte()
                bytes[p + 3] = 0xFF.toByte()
            }
        }

        fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int, r: Int, g: Int, b: Int) {
            val sx = x0.coerceIn(0, width)
            val ex = x1.coerceIn(0, width)
            val sy = y0.coerceIn(0, height)
            val ey = y1.coerceIn(0, height)
            for (y in sy until ey) {
                var p = (y * width + sx) * 4
                for (x in sx until ex) {
                    bytes[p] = r.toByte()
                    bytes[p + 1] = g.toByte()
                    bytes[p + 2] = b.toByte()
                    p += 4
                }
            }
        }

        fun toFrame(): Frame = Frame(width, height, bytes.copyOf())
    }

    private fun testHud(width: Int, height: Int): CombatHUD {
        val glyph = 72.0
        val hudTop = height * 0.80
        val costRect = RectD(width * 0.35, hudTop + 120.0, 48.0, glyph)
        val artRect = RectD(width * 0.30, hudTop, 160.0, 180.0)
        val baseRect = RectD(width * 0.30, hudTop + 180.0, 160.0, 40.0)
        return CombatHUD(
            energyBounds = RectD(width * 0.25, height * 0.90, 80.0, 72.0),
            slots = listOf(HandSlot(costRect, artRect, baseRect))
        )
    }

    private fun drawPlayerHpBar(
        buf: CanvasBuffer,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int,
        fillRatio: Double,
        redFlashTrack: Boolean = false,
        yellowDrainPx: Int = 0
    ) {
        // Dark metallic frame directly above and below
        buf.fillRect(x0, y0 - 5, x1, y0, 28, 30, 38)
        buf.fillRect(x0, y1, x1, y1 + 5, 28, 30, 38)
        // Metallic silver end caps
        buf.fillRect(x0 - 8, y0 - 4, x0, y1 + 4, 150, 155, 175)
        buf.fillRect(x1, y0 - 4, x1 + 8, y1 + 4, 150, 155, 175)

        val splitX = x0 + ((x1 - x0) * fillRatio).toInt()
        if (redFlashTrack) {
            buf.fillRect(x0, y0, x1, y1, 95, 38, 42)
        } else {
            buf.fillRect(x0, y0, x1, y1, 43, 43, 53)
        }
        buf.fillRect(x0, y0, splitX, y1, 56, 96, 245)
        if (yellowDrainPx > 0) {
            buf.fillRect(splitX, y0, (splitX + yellowDrainPx).coerceAtMost(x1), y1, 235, 195, 65)
        }
    }

    @Test
    fun locateAndMeasurePlayerBaseHpBar_handlesFullDamagedNotchedAndRejectsSky() {
        // 1. Full bar on 1680x2520
        val fullBuf = CanvasBuffer(1680, 2520)
        drawPlayerHpBar(fullBuf, 352, 608, 214, 248, 1.0)
        val fullFrame = fullBuf.toFrame()
        val fullBar = AutomationEngine.locatePlayerBaseHpBar(fullFrame, fullFrame.contentBounds)
        assertNotNull(fullBar)
        val fullRatio = AutomationEngine.measurePlayerBaseHpRatio(fullFrame, fullBar!!)
        assertTrue("Expected full HP >= 0.95, got $fullRatio", fullRatio >= 0.95)

        // 2. ~60% bar with neutral dark track
        val midBuf = CanvasBuffer(1680, 2520)
        drawPlayerHpBar(midBuf, 352, 608, 214, 248, 0.60)
        val midFrame = midBuf.toFrame()
        val midBar = AutomationEngine.locatePlayerBaseHpBar(midFrame, midFrame.contentBounds)
        assertNotNull(midBar)
        val midRatio = AutomationEngine.measurePlayerBaseHpRatio(midFrame, midBar!!)
        assertTrue("Expected ~0.60 HP, got $midRatio", abs(midRatio - 0.60) <= 0.04)

        // 3. ~60% bar with red-flash empty track + yellow drain chunk
        val flashBuf = CanvasBuffer(1680, 2520)
        drawPlayerHpBar(flashBuf, 352, 608, 214, 248, 0.60, redFlashTrack = true, yellowDrainPx = 22)
        val flashFrame = flashBuf.toFrame()
        val flashBar = AutomationEngine.locatePlayerBaseHpBar(flashFrame, flashFrame.contentBounds)
        assertNotNull(flashBar)
        val flashRatio = AutomationEngine.measurePlayerBaseHpRatio(flashFrame, flashBar!!)
        assertTrue("Expected ~0.60 HP under red flash, got $flashRatio", abs(flashRatio - 0.60) <= 0.04)

        // 4. Tall notched 1080x2400 layout (bar shifted down by +140px notch inset)
        val tallBuf = CanvasBuffer(1080, 2400)
        drawPlayerHpBar(tallBuf, 226, 390, 280, 306, 0.60)
        val tallFrame = tallBuf.toFrame()
        val tallBar = AutomationEngine.locatePlayerBaseHpBar(tallFrame, tallFrame.contentBounds)
        assertNotNull("Notched tall frame should still locate HP bar", tallBar)
        val tallRatio = AutomationEngine.measurePlayerBaseHpRatio(tallFrame, tallBar!!)
        assertTrue("Expected ~0.60 HP on tall notched frame, got $tallRatio", abs(tallRatio - 0.60) <= 0.05)

        // 5. Reject solid blue sky background
        val skyBuf = CanvasBuffer(1080, 2400, bgR = 60, bgG = 110, bgB = 235)
        val skyFrame = skyBuf.toFrame()
        assertNull(AutomationEngine.locatePlayerBaseHpBar(skyFrame, skyFrame.contentBounds))
    }

    @Test
    fun enemyTargetPlanner_detectsMaroonTrackAndStretchedBar_rejectsFriendlyCostume_prioritizesBase() {
        val w = 1680
        val h = 2520
        val hud = testHud(w, h)
        val planner = EnemyTargetPlanner()

        // 1. Damaged bar at base with dark-maroon empty track rgb(104,25,21)
        val maroonBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        maroonBuf.fillRect(555, 1046, 655, 1051, 20, 15, 15) // top dark border
        maroonBuf.fillRect(555, 1073, 655, 1078, 20, 15, 15) // bottom dark border
        maroonBuf.fillRect(560, 1051, 598, 1073, 254, 70, 52) // red fill
        maroonBuf.fillRect(598, 1051, 655, 1073, 104, 25, 21) // dark maroon empty track
        // Friendly red costume blob with bright background (no dark borders)
        maroonBuf.fillRect(1050, 1400, 1110, 1460, 235, 55, 45)
        val maroonTarget = planner.target(maroonBuf.toFrame(), hud)
        assertNotNull(maroonTarget)
        assertEquals("base_defense", maroonTarget!!.source)
        assertTrue("Expected X near 579, got ${maroonTarget.point.x}", abs(maroonTarget.point.x - 579.0) < 35.0)

        // 2. Stretched damaged bar (thin top red fringe pulling bbox across empty track) + upper enemy
        val stretchedBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        // Upper full bar (should lose priority to base_defense)
        stretchedBuf.fillRect(760, 544, 845, 549, 20, 20, 25)
        stretchedBuf.fillRect(760, 571, 845, 576, 20, 20, 25)
        stretchedBuf.fillRect(760, 549, 845, 571, 245, 65, 55)
        // Base stretched damaged bar
        stretchedBuf.fillRect(550, 1040, 655, 1045, 20, 15, 15)
        stretchedBuf.fillRect(550, 1071, 655, 1076, 20, 15, 15)
        stretchedBuf.fillRect(554, 1045, 594, 1071, 252, 65, 50) // solid left half
        stretchedBuf.fillRect(594, 1045, 654, 1048, 240, 65, 50) // thin top red fringe
        stretchedBuf.fillRect(594, 1048, 654, 1071, 104, 25, 21) // dark maroon empty track
        val stretchedTarget = planner.target(stretchedBuf.toFrame(), hud)
        assertNotNull(stretchedTarget)
        assertEquals("base_defense", stretchedTarget!!.source)
        assertTrue("Expected target near base bar x=604, got ${stretchedTarget.point.x}", abs(stretchedTarget.point.x - 604.0) < 40.0)

        // 3. Friendly red costume alone -> null
        val friendlyBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        friendlyBuf.fillRect(700, 1300, 748, 1326, 235, 55, 45)
        assertNull(planner.target(friendlyBuf.toFrame(), hud))

        // 4. Yellow-shield armored enemy HP bar (red left + yellow shield right inside dark frame)
        val armorBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        armorBuf.fillRect(845, 1760, 955, 1765, 20, 15, 15)
        armorBuf.fillRect(845, 1786, 955, 1791, 20, 15, 15)
        armorBuf.fillRect(850, 1765, 886, 1786, 235, 65, 55) // red HP left
        armorBuf.fillRect(886, 1765, 950, 1786, 254, 219, 99) // yellow armor right
        val armorTarget = planner.target(armorBuf.toFrame(), hud)
        assertNotNull(armorTarget)
        assertEquals("base_defense", armorTarget!!.source)
        assertTrue("Expected X near 868, got ${armorTarget.point.x}", abs(armorTarget.point.x - 868.0) < 35.0)

        // 5. Full-HP white-digit + crimson/dark halo enemy badge vs blue-halo friendly & torch flame
        val badgeBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        // Enemy crimson-halo badge [29] at (420, 1350)
        badgeBuf.fillRect(394, 1334, 446, 1366, 25, 20, 20)
        badgeBuf.fillRect(398, 1338, 442, 1362, 165, 48, 45)
        badgeBuf.fillRect(404, 1341, 418, 1359, 245, 245, 245) // digit '2'
        badgeBuf.fillRect(422, 1341, 436, 1359, 245, 245, 245) // digit '9'
        // Friendly blue-halo badge (must be rejected)
        badgeBuf.fillRect(900, 1334, 952, 1366, 20, 30, 55)
        badgeBuf.fillRect(904, 1338, 948, 1362, 45, 115, 235)
        badgeBuf.fillRect(912, 1341, 940, 1359, 245, 245, 245)
        // Bright orange/white torch flame lacking dark shadow (must be rejected)
        badgeBuf.fillRect(1196, 896, 1236, 926, 235, 105, 35)
        badgeBuf.fillRect(1206, 902, 1226, 920, 250, 245, 235)
        val badgeTarget = planner.target(badgeBuf.toFrame(), hud)
        assertNotNull(badgeTarget)
        assertEquals("base_defense", badgeTarget!!.source)
        assertTrue("Expected enemy badge near 420, got ${badgeTarget.point.x}", abs(badgeTarget.point.x - 420.0) < 35.0)
    }

    @Test
    fun deploymentOverlay_ignoresUnchangedPaleBlueSnowPatch() {
        val w = 1680
        val h = 2520
        val hud = testHud(w, h)

        val beforeBuf = CanvasBuffer(w, h)
        // Static pale-blue snow patch on left (present in both before and held)
        beforeBuf.fillRect(140, 1180, 420, 1460, 125, 175, 225)
        val before = beforeBuf.toFrame()

        val heldBuf = CanvasBuffer(w, h)
        // Same unchanged snow patch
        heldBuf.fillRect(140, 1180, 420, 1460, 125, 175, 225)
        // Real changed blue deployment zone around right tower
        heldBuf.fillRect(1100, 1250, 1520, 1680, 98, 143, 204)
        val held = heldBuf.toFrame()

        val overlay = DeploymentOverlay.detect(before, held, hud)
        assertNotNull(overlay)
        val pick = overlay!!.chooseTarget(PointD(680.0, 1350.0))
        assertEquals(1, pick.zoneCount)
        assertTrue("Target should land inside changed right zone (>=1100), got ${pick.point.x}", pick.point.x >= 1100.0)

        // Warm brown-dirt blue overlay rgb(112, 137, 203) where g - r = 25 (< 32) must also be detected
        val dirtBefore = CanvasBuffer(w, h, bgR = 170, bgG = 101, bgB = 42).toFrame()
        val dirtHeldBuf = CanvasBuffer(w, h, bgR = 170, bgG = 101, bgB = 42)
        dirtHeldBuf.fillRect(340, 1260, 1340, 1880, 112, 137, 203)
        val dirtOverlay = DeploymentOverlay.detect(dirtBefore, dirtHeldBuf.toFrame(), hud)
        assertNotNull("Warm brown-dirt blue overlay should be detected", dirtOverlay)

        // Yellow-sand beach blue overlay rgb(165, 172, 209) where b - r = 44 must form 1 solid zone (not shatter)
        // while dark teal river rgb(14, 83, 79) must be ignored.
        val sandBeforeBuf = CanvasBuffer(w, h, bgR = 225, bgG = 190, bgB = 110)
        sandBeforeBuf.fillRect(600, 900, 980, 1220, 14, 83, 79)
        val sandHeldBuf = CanvasBuffer(w, h, bgR = 225, bgG = 190, bgB = 110)
        sandHeldBuf.fillRect(600, 900, 980, 1220, 14, 83, 79)
        sandHeldBuf.fillRect(300, 1280, 1380, 1880, 165, 172, 209)
        val sandOverlay = DeploymentOverlay.detect(sandBeforeBuf.toFrame(), sandHeldBuf.toFrame(), hud)
        assertNotNull("Yellow-sand beach blue overlay should be detected", sandOverlay)
        assertEquals(1, sandOverlay!!.chooseTarget(null).zoneCount)
    }

    @Test
    fun findYellowMapClaimButton_findsShiftedPillAndRejectsGreen() {
        val w = 1080
        val h = 2400
        val yellowBuf = CanvasBuffer(w, h)
        // Shifted yellow "Claim" pill button in lower-left
        yellowBuf.fillRect(110, 1760, 440, 1860, 240, 195, 40)
        // Without a right-side "竞技" row anchor, an unanchored yellow pill must be rejected
        assertNull("Unanchored yellow pill without 竞技 row must be rejected", AutomationEngine.findYellowMapClaimButton(yellowBuf.toFrame()))
        val hit = AutomationEngine.findYellowMapClaimButton(yellowBuf.toFrame(), arenaCenterY = 1810.0)
        assertNotNull(hit)
        assertTrue("Expected X near 275, got ${hit!!.x}", abs(hit.x - 275.0) <= 12.0)
        assertTrue("Expected Y near 1810, got ${hit.y}", abs(hit.y - 1810.0) <= 12.0)

        // Green button should be rejected
        val greenBuf = CanvasBuffer(w, h)
        greenBuf.fillRect(110, 1760, 440, 1860, 40, 200, 60)
        assertNull(AutomationEngine.findYellowMapClaimButton(greenBuf.toFrame(), arenaCenterY = 1810.0))

        // Upper daily-reward "领取奖励!" pill (y=1750) + right "竞技" pill (y=1980) with NO lower-left yellow pill -> null
        val dailyOnlyBuf = CanvasBuffer(w, h)
        dailyOnlyBuf.fillRect(60, 1705, 420, 1795, 240, 195, 40) // upper daily reward pill
        dailyOnlyBuf.fillRect(600, 1930, 960, 2030, 240, 195, 40) // right-side "竞技" pill
        assertNull("Upper daily reward pill must be ignored when aligned with 竞技 row", AutomationEngine.findYellowMapClaimButton(dailyOnlyBuf.toFrame()))

        // Both upper daily-reward pill (y=1750) and lower-left quest "领取!" pill (y=1980) -> picks lower-left pill!
        dailyOnlyBuf.fillRect(60, 1930, 460, 2030, 240, 195, 40)
        val questHit = AutomationEngine.findYellowMapClaimButton(dailyOnlyBuf.toFrame())
        assertNotNull("Lower-row quest claim pill aligned with 竞技 must be detected", questHit)
        assertTrue("Expected Y near 1980, got ${questHit!!.y}", abs(questHit.y - 1980.0) <= 20.0)

        // OCR token test: ignore upper "领取奖励!" and pick lower-row "领取!" aligned with "竞技"
        val vp = RectD(0.0, 0.0, 1206.0, 2622.0)
        val arenaTok = TextToken("竞技", 0.98f, RectD(760.0, 2120.0, 160.0, 70.0))
        val dailyTok = TextToken("领取奖励!", 0.98f, RectD(180.0, 1890.0, 200.0, 60.0))
        assertNull(AutomationEngine.findMapQuestClaimToken(TextSnapshot(listOf(arenaTok, dailyTok), vp)))

        val questTok = TextToken("领取!", 0.98f, RectD(220.0, 2120.0, 160.0, 70.0))
        val pickedTok = AutomationEngine.findMapQuestClaimToken(TextSnapshot(listOf(arenaTok, dailyTok, questTok), vp))
        assertNotNull(pickedTok)
        assertEquals(questTok.rect, pickedTok!!.rect)
    }

    @Test
    fun tacticalDeployment_coversMinerDefenseKitingLaneSplitAndPolicyRewind() {
        val w = 1680
        val h = 2520
        val hud = testHud(w, h)
        val before = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115).toFrame()
        val heldBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        // Central blue base deployment zone x=[340..1340], y=[1260..1860]
        heldBuf.fillRect(340, 1260, 1340, 1860, 100, 145, 205)
        val overlay = DeploymentOverlay.detect(before, heldBuf.toFrame(), hud)!!

        // 1. 1-cost Kobold Miner aims toward safe gold vein ("采矿")
        val minePick = overlay.chooseTarget(
            enemyTarget = PointD(400.0, 900.0),
            cardCost = 1,
            goldVeins = listOf(PointD(1280.0, 1180.0)),
            glyph = 72.0
        )
        assertEquals("采矿", minePick.tacticalNote)
        assertTrue("Miner should aim toward right vein >= 1150, got ${minePick.point.x}", minePick.point.x >= 1150.0)

        // 2. 1-cost Kobold Miner dodges to opposite lane when enemy guards the vein ("避战采矿")
        val dodgePick = overlay.chooseTarget(
            enemyTarget = PointD(480.0, 1050.0),
            cardCost = 1,
            goldVeins = emptyList(),
            glyph = 72.0
        )
        assertEquals("避战采矿", dodgePick.tacticalNote)
        assertTrue("Miner should dodge to right side > 950, got ${dodgePick.point.x}", dodgePick.point.x > 950.0)

        // 3. In-zone defense: 2-cost ranged kites at stand-off range >= 2*glyph; 5-cost tank body-blocks closer
        val inZoneEnemy = PointD(840.0, 1420.0)
        val rangedDef = overlay.chooseTarget(
            enemyTarget = inZoneEnemy,
            enemyIsBaseDefense = true,
            cardCost = 2,
            glyph = 72.0
        )
        assertEquals("拉扯回防", rangedDef.tacticalNote)
        val rangedDist = kotlin.math.hypot(rangedDef.point.x - inZoneEnemy.x, rangedDef.point.y - inZoneEnemy.y)
        assertTrue("Ranged defense should kite >= 144px away, got $rangedDist", rangedDist >= 144.0)

        val tankDef = overlay.chooseTarget(
            enemyTarget = inZoneEnemy,
            enemyIsBaseDefense = true,
            cardCost = 5,
            glyph = 72.0
        )
        assertEquals("前顶拦截", tankDef.tacticalNote)
        val tankDist = kotlin.math.hypot(tankDef.point.x - inZoneEnemy.x, tankDef.point.y - inZoneEnemy.y)
        assertTrue("Tank should intercept closer than ranged ($tankDist < $rangedDist)", tankDist < rangedDist)

        // 4. Open field avoids dead-center 50% X ("分路推进")
        val splitPick = overlay.chooseTarget(
            enemyTarget = null,
            cardCost = 3,
            glyph = 72.0,
            deployParity = 0
        )
        assertEquals("分路推进", splitPick.tacticalNote)
        assertTrue("Open field should split off center (840), got ${splitPick.point.x}", abs(splitPick.point.x - 840.0) >= 120.0)

        // 5. Camera-at-top EnemyTargetPlanner + dark-crimson rgb(97,0,0) top border
        val crimsonBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        crimsonBuf.fillRect(1440, 1200, 1560, 1205, 97, 0, 0) // dark crimson top border
        crimsonBuf.fillRect(1440, 1228, 1560, 1233, 57, 0, 0) // dark bottom border
        crimsonBuf.fillRect(1445, 1205, 1495, 1228, 240, 72, 61) // red fill
        crimsonBuf.fillRect(1495, 1205, 1560, 1228, 105, 24, 21) // dark maroon track
        val topTarget = EnemyTargetPlanner().target(crimsonBuf.toFrame(), hud, cameraAtTop = true)
        assertNotNull("Dark-crimson top border HP bar should be detected", topTarget)
        assertEquals("enemy", topTarget!!.source)

        // 5b. Draggable floating overlay bounds must exclude false enemy locks anywhere on screen
        val floatingBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        floatingBuf.fillRect(520, 720, 570, 750, 25, 20, 20)
        floatingBuf.fillRect(524, 724, 566, 746, 165, 48, 45)
        floatingBuf.fillRect(530, 727, 560, 743, 245, 245, 245)
        val draggedOverlayRect = RectD(490.0, 680.0, 120.0, 120.0)
        assertNull(
            "Enemy detection inside draggable floating overlay bounds must be excluded",
            EnemyTargetPlanner().target(floatingBuf.toFrame(), hud, excludeRect = draggedOverlayRect)
        )
        assertNotNull(
            "Same badge outside floating overlay bounds must still be detected",
            EnemyTargetPlanner().target(floatingBuf.toFrame(), hud, excludeRect = RectD(20.0, 300.0, 120.0, 120.0))
        )

        // 5d. Center-base map: imminent enemy biting top of base (y≈580) beats distant enemies at bottom (y≈1850)
        val centerBaseBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        // Enemy chewing top of center base
        centerBaseBuf.fillRect(790, 540, 890, 545, 20, 15, 15)
        centerBaseBuf.fillRect(790, 568, 890, 573, 20, 15, 15)
        centerBaseBuf.fillRect(795, 545, 885, 568, 245, 65, 55)
        // Two distant enemies way below base
        centerBaseBuf.fillRect(700, 1780, 800, 1785, 20, 15, 15)
        centerBaseBuf.fillRect(700, 1808, 800, 1813, 20, 15, 15)
        centerBaseBuf.fillRect(705, 1785, 795, 1808, 245, 65, 55)
        centerBaseBuf.fillRect(820, 1780, 920, 1785, 20, 15, 15)
        centerBaseBuf.fillRect(820, 1808, 920, 1813, 20, 15, 15)
        centerBaseBuf.fillRect(825, 1785, 915, 1808, 245, 65, 55)
        val centerTarget = EnemyTargetPlanner().target(
            centerBaseBuf.toFrame(),
            hud,
            defenseCenter = PointD(840.0, 820.0)
        )
        assertNotNull(centerTarget)
        assertEquals("base_defense", centerTarget!!.source)
        assertTrue(
            "Imminent enemy near center base (y<1000) must beat distant bottom swarm, got y=${centerTarget.point.y}",
            centerTarget.point.y < 1000.0
        )

        // 5c. Ranged base defense kiting against right-flank attacker stays on inner/tower-shielded side
        val flankEnemy = PointD(1080.0, 1470.0)
        val flankDef = overlay.chooseTarget(
            enemyTarget = flankEnemy,
            enemyIsBaseDefense = true,
            cardCost = 2,
            glyph = 72.0,
            cardRole = CardRole.RANGED
        )
        assertEquals("拉扯回防", flankDef.tacticalNote)
        assertTrue(
            "Ranged defender should stay inside flank enemy (<=1080), got ${flankDef.point.x}",
            flankDef.point.x <= flankEnemy.x
        )

        // 6. DeploymentPolicy rewindTo restores bounced slot while keeping 0->1->2->3
        val policy = DeploymentPolicy()
        policy.didSendDrag(0)
        assertEquals(1, policy.currentSlot)
        policy.rewindTo(0)
        assertEquals(0, policy.currentSlot)

        // 7. Visual CardRole: bare grey stone to the right of [1] -> no talent box (MINER);
        //    dark-bordered colored square to the right of [1] -> has talent box (RANGED)
        val cardRecognizer = CardRecognizer(null)
        val costRect = RectD(836.0, 2292.0, 32.0, 72.0)
        val minerBuf = CanvasBuffer(w, h, bgR = 70, bgG = 71, bgB = 87)
        val hasBoxMiner = cardRecognizer.hasRightTalentBox(minerBuf.toFrame(), costRect)
        assertTrue("Kobold Miner [1] should not have right talent box", !hasBoxMiner)

        val spellBuf = CanvasBuffer(w, h, bgR = 70, bgG = 71, bgB = 87)
        spellBuf.fillRect(888, 2292, 956, 2364, 24, 24, 28) // dark frame
        spellBuf.fillRect(896, 2300, 948, 2356, 190, 90, 220) // colored trait icon
        val hasBoxSpell = cardRecognizer.hasRightTalentBox(spellBuf.toFrame(), costRect)
        assertTrue("Non-miner 1-cost card should have right talent box", hasBoxSpell)

        // Non-miner 1-cost card with cardRole = RANGED must NOT trigger mining
        val nonMinerPick = overlay.chooseTarget(
            enemyTarget = PointD(400.0, 900.0),
            cardCost = 1,
            goldVeins = listOf(PointD(1280.0, 1180.0)),
            glyph = 72.0,
            cardRole = CardRole.RANGED
        )
        assertTrue("Non-miner 1-cost card should not enter mining branch", nonMinerPick.tacticalNote != "采矿" && nonMinerPick.tacticalNote != "避战采矿")

        // MELEE defense engages closer than RANGED kiting
        val meleeDef = overlay.chooseTarget(
            enemyTarget = inZoneEnemy,
            enemyIsBaseDefense = true,
            cardCost = 2,
            glyph = 72.0,
            cardRole = CardRole.MELEE
        )
        assertEquals("近战拦截", meleeDef.tacticalNote)
        val meleeDist = kotlin.math.hypot(meleeDef.point.x - inZoneEnemy.x, meleeDef.point.y - inZoneEnemy.y)
        assertTrue("Melee defense ($meleeDist) should engage closer than ranged kiting ($rangedDist)", meleeDist < rangedDist)

        // 8. Yellow-green pumpkin slime rgb(210,204,30) rejected as gold vein; warm amber-gold ore detected;
        //    vein inside solid blue overlay ignored
        val veinBuf = CanvasBuffer(w, h, bgR = 145, bgG = 135, bgB = 115)
        // False yellow-green pumpkin slime on stone
        veinBuf.fillRect(800, 1500, 880, 1580, 95, 95, 95)
        veinBuf.fillRect(820, 1520, 860, 1560, 210, 204, 30)
        // Real amber-gold vein on stone pedestal with warm rim
        veinBuf.fillRect(1380, 680, 1490, 790, 100, 100, 100)
        veinBuf.fillRect(1400, 735, 1470, 770, 185, 130, 45)
        veinBuf.fillRect(1415, 700, 1455, 740, 245, 185, 35)
        val detectedVeins = TacticalPlanner.detectGoldVeins(veinBuf.toFrame(), RectD(0.0, 400.0, 1680.0, 1600.0), 72.0)
        assertEquals(1, detectedVeins.size)
        assertTrue("Real amber vein near x=1435 should be detected, got ${detectedVeins[0].x}", abs(detectedVeins[0].x - 1435.0) <= 45.0)

        // Vein coordinate inside solid blue overlay must be filtered out by cellDistanceAt >= 3
        val insideBluePick = overlay.chooseTarget(
            enemyTarget = null,
            cardCost = 1,
            goldVeins = listOf(PointD(840.0, 1560.0)),
            glyph = 72.0,
            cardRole = CardRole.MINER
        )
        assertEquals("Inside-blue fake vein should be filtered, falling back to dodge/split", "避战采矿", insideBluePick.tacticalNote)
    }

    @Test
    fun talentFingerprintMatcher_loadsBinaryTableAndClassifiesKeyMinis() {
        val assetFile = java.io.File("src/main/assets/combat/talent_fingerprints.bin")
        val koboldFile = java.io.File("src/main/assets/combat/kobold_statue.bin")
        assertTrue("Missing talent_fingerprints.bin at ${assetFile.absolutePath}", assetFile.isFile)
        assertTrue("Missing kobold_statue.bin at ${koboldFile.absolutePath}", koboldFile.isFile)
        val kobold = koboldFile.inputStream().use { TalentFingerprintMatcher.loadKoboldStatue(it) }
        assertEquals(16, kobold.gridSize)
        val matcher = assetFile.inputStream().use { TalentFingerprintMatcher.fromStream(it, kobold) }
        assertEquals(277, matcher.entryCount)
        assertTrue(matcher.hasKoboldStatue)
        assertEquals(CardRole.TANK, matcher.findBySlug("thrall"))
        assertEquals(CardRole.RANGED, matcher.findBySlug("witch-doctor"))
        assertEquals(CardRole.MELEE, matcher.findBySlug("spiderlings"))
        assertEquals(CardRole.FLYING, matcher.findBySlug("dire-batlings"))
        assertEquals(CardRole.SPELL, matcher.findBySlug("blizzard"))
        assertEquals(CardRole.UNBOUND, matcher.findBySlug("quilboar"))

        // Uniform flat background and simple vertical bar must NOT match Kobold Miner statue.
        val flat = CanvasBuffer(1680, 2520, bgR = 92, bgG = 98, bgB = 112).toFrame()
        val costRect = RectD(560.0, 2305.0, 70.0, 87.0)
        assertNull(matcher.matchKoboldStatue(flat, costRect))
        val barBuf = CanvasBuffer(1680, 2520, bgR = 92, bgG = 98, bgB = 112)
        barBuf.fillRect(570, 2120, 620, 2290, 220, 200, 120)
        assertNull(matcher.matchKoboldStatue(barBuf.toFrame(), costRect))
    }

    @Test
    fun pickQuestStartButton_rotatesAcrossMultipleStartButtons() {
        val vp = RectD(0.0, 0.0, 1680.0, 2520.0)
        val b2 = TextToken("开始", 0.95f, RectD(1200.0, 1900.0, 140.0, 60.0))
        val b0 = TextToken("开始", 0.95f, RectD(200.0, 1900.0, 140.0, 60.0))
        val b1 = TextToken("开始", 0.95f, RectD(700.0, 1900.0, 140.0, 60.0))
        val b0Dup = TextToken("开始", 0.80f, RectD(206.0, 1904.0, 136.0, 58.0))
        val snap = TextSnapshot(listOf(b2, b0, b1, b0Dup), vp)

        val p0 = AutomationEngine.pickQuestStartButton(snap, 0)!!
        assertEquals(0, p0.second); assertEquals(3, p0.third); assertEquals(b0.rect, p0.first.rect)

        val p1 = AutomationEngine.pickQuestStartButton(snap, 1)!!
        assertEquals(1, p1.second); assertEquals(b1.rect, p1.first.rect)

        val p2 = AutomationEngine.pickQuestStartButton(snap, 2)!!
        assertEquals(2, p2.second); assertEquals(b2.rect, p2.first.rect)

        val p3 = AutomationEngine.pickQuestStartButton(snap, 3)!!
        assertEquals(0, p3.second); assertEquals(b0.rect, p3.first.rect)
    }

    @Test
    fun runStatistics_formatsPvpAndPveBreakdown() {
        val empty = RunStatistics(total = 10, wins = 7, losses = 3)
        assertTrue(!empty.hasModeSplit)
        assertEquals("7", empty.winsCompact)
        assertEquals("3", empty.lossesCompact)

        val split = RunStatistics(
            total = 20, wins = 16, losses = 4,
            pvpWins = 4, pvpLosses = 2,
            pveWins = 12, pveLosses = 2
        )
        assertTrue(split.hasModeSplit)
        assertEquals("16(P4E12)", split.winsCompact)
        assertEquals("4(P2E2)", split.lossesCompact)
        assertEquals("P 4/2 · E 12/2", split.modeBreakdownShort)
        assertEquals("任务 12胜2负(85%) · 竞技 4胜2负(66%)", split.modeBreakdownFull)
    }
}
