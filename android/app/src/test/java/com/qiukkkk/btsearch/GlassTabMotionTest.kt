package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.ui.screens.GlassTabMotion
import com.qiukkkk.btsearch.ui.screens.GlassTabRail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GlassTabMotionTest {
    private val rail = GlassTabRail(252f, 62f, 1f, 3, false)
    private fun newMotion(selected: Int = 0, animate: Boolean = true) =
        GlassTabMotion(rail, selected, animate, 8f)

    private fun settle(model: GlassTabMotion, firstMs: Long) {
        repeat(180) { i -> if (!model.advance(1f / 60f, firstMs + i * 17L)) return }
        error("玻璃停止后仍请求新帧")
    }

    @Test
    fun repressDuringReturnCancelsOldReleaseAndInwardVelocity() {
        for (secondDown in listOf(80, 160, 200, 248)) {
            val m = newMotion()
            m.down(46f, 31f, 0L)
            m.up(46f, 31f, 20L)
            for (time in 8 until secondDown step 8) m.advance(0.008f, time.toLong())
            val previous = m.pose()
            m.down(46f, 31f, secondDown.toLong())
            assertTrue(m.pose().scaleX >= previous.scaleX)
            assertTrue(m.pose().lift >= previous.lift)
            for (time in secondDown + 8..secondDown + 800 step 8) m.advance(0.008f, time.toLong())
            assertTrue(m.tracking)
            assertEquals(1.04f, m.pose().scaleX, 0.0002f)
            assertEquals(1f, m.pose().lift, 0.001f)
        }
    }

    @Test
    fun geometryUsesEqualSlotsAndAdaptsToLargeText() {
        assertEquals(252f, GlassTabRail.preferredWidthDp(3, 28f), 0.001f)
        assertEquals(270f, GlassTabRail.preferredWidthDp(3, 72f), 0.001f)
        assertEquals(282f, GlassTabRail.preferredWidthDp(3, 150f), 0.001f)
        assertEquals(252f, GlassTabRail.preferredWidthDp(3, Float.NaN), 0.001f)
        assertEquals(46f, rail.center(0), 0.01f)
        assertEquals(126f, rail.center(1), 0.01f)
        assertEquals(206f, rail.center(2), 0.01f)
        assertEquals(52.7f, rail.idleHeight, 0.01f)
        assertEquals(82.7f, rail.idleWidth, 0.01f)
        assertEquals(1.135f, rail.raisedHeight / rail.height, 0.001f)
        assertTrue(rail.raisedWidth > 2f * rail.firstX)
        assertTrue(rail.idleWidth < 2f * rail.firstX)
    }

    @Test
    fun slotMappingIsStableAtFractionalDensitiesAndInRtl() {
        for (d in listOf(1f, 1.5f, 2.625f, 3f, 4f)) {
            for (rtl in listOf(true, false)) {
                val track = GlassTabRail(252f * d, 62f * d, d, 3, rtl)
                for (i in 0..2) assertEquals(i, track.nearest(track.center(i)))
                assertEquals(if (rtl) 2 else 0, track.nearest(-999f))
                assertEquals(if (rtl) 0 else 2, track.nearest(9999f))
                val m = GlassTabMotion(track, 0, true, 8f * d)
                m.down(track.center(0), track.middleY, 10)
                assertEquals(2, m.up(track.center(2), track.middleY, 14))
                settle(m, 15)
                assertEquals(track.center(2), m.pose().cx, 0.001f)
            }
        }
    }

    @Test
    fun quickTapCommitsAtOnceButBloomOutlivesTheFinger() {
        val m = newMotion()
        m.down(206f, 31f, 0)
        assertEquals(0, m.selection)
        assertTrue(m.pose().lift > 0f)
        assertEquals(2, m.up(206f, 31f, 17))
        assertEquals(2, m.selection)
        repeat(9) { m.advance(1f / 60f, 17L + 16L * it) }
        assertTrue(m.pose().cx > 126f)
        assertTrue(m.pose().lift > 0.60f)
        settle(m, 170)
        assertEquals(206f, m.pose().cx, 0.001f)
        assertEquals(1f, m.pose().scaleX, 0.001f)
        assertFalse(m.pose().raised)
    }

    @Test
    fun holdSwellsAndLiftsThenSleepsUntilRelease() {
        val m = newMotion()
        m.down(71f, 31f, 0)
        settle(m, 1)
        val pose = m.pose()
        assertEquals(46f, pose.cx, 0.01f)
        assertEquals(1.04f, pose.scaleX, 0.001f)
        assertEquals(1.04f, pose.scaleY, 0.001f)
        assertEquals(1.14f, pose.zoom, 0.001f)
        assertEquals(0f, pose.restingWeight, 0.001f)
        assertTrue(pose.height > rail.height)
        assertTrue(pose.width > rail.idleWidth)
        assertEquals(0, m.up(71f, 31f, 3100))
        settle(m, 3110)
        assertEquals(1f, m.pose().restingWeight, 0.001f)
        assertNull(m.up(71f, 31f, 3120))
    }

    @Test
    fun fastDragStretchesAlongVelocityAndReturnsOnlyOneTarget() {
        val m = newMotion()
        m.down(46f, 31f, 0)
        settle(m, 1)
        assertEquals(GlassTabMotion.Feedback.CROSSING, m.move(206f, 31f))
        repeat(6) { m.advance(1f / 60f, 3100 + 16L * it) }
        assertTrue(m.pose().width > rail.raisedWidth)
        assertTrue(m.pose().height < rail.raisedHeight)
        assertEquals(0, m.selection)
        assertEquals(2, m.preview)
        assertEquals(2, m.up(206f, 31f, 3200))
        assertNull(m.up(46f, 31f, 3300))
        settle(m, 3300)
        assertEquals(rail.center(2), m.pose().cx, 0.001f)
    }

    @Test
    fun overscrollIsElasticBoundedAndDoesNotSpamFeedback() {
        val m = newMotion()
        m.down(46f, 31f, 100)
        assertEquals(GlassTabMotion.Feedback.EDGE, m.move(-1800f, -300f))
        assertEquals(GlassTabMotion.Feedback.NONE, m.move(-1900f, -310f))
        settle(m, 200)
        val p = m.pose()
        assertTrue(p.cx < rail.firstX && p.cx >= rail.firstX - 14f)
        assertTrue(p.shiftX in -2.5f..0f)
        assertTrue(p.shiftY in -2f..0f)
        assertTrue(p.height > rail.raisedHeight)
        m.move(46f, 31f)
        assertEquals(GlassTabMotion.Feedback.EDGE, m.move(-180f, 31f))
        m.cancel()
        settle(m, 3100)
        assertEquals(0f, m.pose().shiftX, 0.001f)
        assertEquals(0f, m.pose().shiftY, 0.001f)
    }

    @Test
    fun cancellationAndScrubbingBackNeverReselectOrGoHome() {
        val m = newMotion()
        m.down(126f, 31f, 0)
        m.cancel()
        assertNull(m.up(126f, 31f, 100))
        assertEquals(0, m.selection)
        m.down(126f, 31f, 200)
        assertNull(m.up(128f, -150f, 400))
        m.down(46f, 31f, 500)
        m.move(126f, 31f)
        assertNull(m.up(46f, 31f, 700))
        assertEquals(0, m.selection)
        m.down(46f, 31f, 710)
        m.move(49f, 12f)
        assertFalse(m.dragging)
        assertEquals(0, m.up(49f, 10f, 770))
    }

    @Test
    fun disabledMotionKeepsTapDragAndCancelButNeverStartsAClock() {
        val m = newMotion(animate = false)
        m.down(46f, 31f, 0)
        m.move(176f, 28f)
        assertEquals(206f, m.pose().cx, 0.001f)
        assertFalse(m.advance(0.02f, 100))
        assertFalse(m.pose().raised)
        assertEquals(1f, m.pose().scaleX, 0f)
        m.cancel()
        assertEquals(46f, m.pose().cx, 0.001f)
        m.down(126f, 31f, 120)
        assertEquals(1, m.up(126f, 31f, 140))
        m.down(126f, 31f, 200)
        assertEquals(2, m.up(206f, 31f, 220))
        assertFalse(m.advance(0.05f, 280))
    }

    @Test
    fun rapidRetargetAndLongFramesSettleAtLatestSelection() {
        val m = newMotion()
        for (i in 0..12) {
            val pos = rail.center(i % 3)
            m.down(pos, 31f, i * 50L)
            m.advance(if (i % 3 == 1) 10f else 1f / 120f, i * 50L + 10)
            m.up(pos, 31f, i * 50L + 20)
            assertTrue(m.pose().cx.isFinite())
            assertTrue(m.pose().scaleX in 0.95f..1.10f)
        }
        m.selectExternally(1)
        settle(m, 660)
        assertEquals(1, m.selection)
        assertTrue(abs(126f - m.pose().cx) < 0.001f)
        assertFalse(m.pose().raised)
    }
}
