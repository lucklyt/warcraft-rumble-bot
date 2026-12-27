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
    }

    @Test
    fun findYellowMapClaimButton_findsShiftedPillAndRejectsGreen() {
        val w = 1080
        val h = 2400
        val yellowBuf = CanvasBuffer(w, h)
        // Shifted yellow "Claim" pill button in lower-left
        yellowBuf.fillRect(110, 1760, 440, 1860, 240, 195, 40)
        val hit = AutomationEngine.findYellowMapClaimButton(yellowBuf.toFrame())
        assertNotNull(hit)
        assertTrue("Expected X near 275, got ${hit!!.x}", abs(hit.x - 275.0) <= 12.0)
        assertTrue("Expected Y near 1810, got ${hit.y}", abs(hit.y - 1810.0) <= 12.0)

        // Green button should be rejected
        val greenBuf = CanvasBuffer(w, h)
        greenBuf.fillRect(110, 1760, 440, 1860, 40, 200, 60)
        assertNull(AutomationEngine.findYellowMapClaimButton(greenBuf.toFrame()))
    }
}
