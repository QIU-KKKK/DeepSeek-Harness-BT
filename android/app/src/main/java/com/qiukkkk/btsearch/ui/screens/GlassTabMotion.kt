package com.qiukkkk.btsearch.ui.screens

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 以胶囊自身布局坐标（px）命中。缩放和边缘橡皮筋只改变显示，手指不会被上一帧的变换带跑。
 * tab 下标始终按逻辑顺序，只有坐标与下标之间的映射受 RTL 影响。
 */
internal class GlassTabRail(
    val width: Float,
    val height: Float,
    val density: Float,
    val count: Int,
    val rtl: Boolean,
) {
    companion object {
        const val HEIGHT_DP = 62f
        const val INSET_DP = 6f
        fun preferredWidthDp(count: Int, labelWidthDp: Float): Float {
            val text = if (labelWidthDp.isFinite()) labelWidthDp else 0f
            return count.coerceAtLeast(1) * (text + 14f).coerceIn(80f, 90f) + INSET_DP * 2f
        }
    }

    init {
        require(count > 0 && width.isFinite() && width > 0 && height.isFinite() && height > 0)
        require(density.isFinite() && density > 0)
    }

    private val inset = min((density * INSET_DP).roundToInt().toFloat(), width * 0.25f)
    private val pitch = (width - 2f * inset) / count
    val firstX = inset + pitch / 2f
    val lastX = width - firstX
    val middleY = height / 2f
    private val clearance = (height * 0.075f).coerceIn(3.5f * density, 5f * density)
    val idleHeight = max(height - 2f * clearance, min(height, 32f * density))
    val idleWidth = min(
        max(pitch * 1.08f, idleHeight * 1.62f).coerceAtMost(idleHeight * 2.05f),
        max(2f * (firstX - clearance), min(pitch, idleHeight * 1.25f)),
    )
    val raisedHeight = height * 1.135f
    // 端点处水滴圆弧与外栏同心，中间格、窄屏和大字体也共用这一尺寸。
    private val endDiameter = max(firstX * 2f, height) + (raisedHeight - height) * 1.12f
    val raisedWidth = minOf(
        maxOf(idleWidth * 1.18f, raisedHeight * 1.50f, endDiameter),
        max(idleWidth * 1.18f, min(width * 0.45f, idleWidth * 1.34f)),
        max(idleWidth * 1.12f, endDiameter),
    )

    fun center(index: Int): Float {
        val i = index.coerceIn(0, count - 1)
        return firstX + (if (rtl) count - 1 - i else i) * pitch
    }

    fun nearest(x: Float): Int {
        val i = ((x - inset) / pitch).toInt().coerceIn(0, count - 1)
        return if (rtl) count - 1 - i else i
    }
}

/** 每帧仅向绘制层发布一次。cx / width / height 都是外层缩放前的局部像素。 */
internal data class GlassTabPose(
    val cx: Float,
    val width: Float,
    val height: Float,
    val lift: Float,
    val velocityStretch: Float,
    val scaleX: Float,
    val scaleY: Float,
    val shiftX: Float,
    val shiftY: Float,
) {
    val raised: Boolean get() = lift > 0.002f
    val glass: Float get() = blend(0.05f, 0.72f)
    val zoom: Float get() = 1f + 0.14f * glass
    val restingWeight: Float get() = 1f - blend(0f, 0.48f)

    private fun blend(lo: Float, hi: Float): Float {
        val t = ((lift - lo) / (hi - lo)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/**
 * 用独立的弹簧积分位置、抬升、速度形变和边缘拉力。按下和回程的阻尼不同。
 * 动作完成与视觉收缩解耦：松手当帧就返回目标，不把切页排在动画之后。
 */
internal class GlassTabMotion(
    val rail: GlassTabRail,
    selected: Int,
    private val animate: Boolean,
    private val touchSlopPx: Float,
) {
    enum class Feedback { NONE, CROSSING, EDGE }

    private class Spring(initial: Float = 0f) {
        var position = initial
            private set
        var speed = 0f
            private set

        fun place(value: Float) {
            position = value
            speed = 0f
        }

        // 二阶中点法，对长帧分片，避免低帧率下出现振荡越来越大的情况。
        fun integrate(target: Float, k: Float, ratio: Float, dt: Float) {
            val drag = 2f * ratio * sqrt(k)
            val midVelocity = speed + (k * (target - position) - drag * speed) * (dt / 2f)
            val midDistance = target - (position + speed * (dt / 2f))
            speed += (k * midDistance - drag * midVelocity) * dt
            position += midVelocity * dt
        }

        fun near(target: Float, tolerance: Float = 0.003f) =
            abs(position - target) <= tolerance && abs(speed) <= tolerance * 18f
    }

    var selection = selected.coerceIn(0, rail.count - 1)
        private set
    var tracking = false
        private set
    var dragging = false
        private set
    var preview = selection
        private set
    private val center = Spring(rail.center(selection))
    private val swell = Spring()
    private val lift = Spring()
    private val stretch = Spring()
    private val wall = Spring()
    private val pull = Spring()
    private val vertical = Spring()
    private var startX = 0f
    private var startY = 0f
    private var grab = 0f
    private var goal = center.position
    private var tug = 0f
    private var tugY = 0f
    private var beyondEdge = false
    private var startedMs = 0L
    private var releaseMs = 0L
    private val d get() = rail.density

    fun selectExternally(index: Int) {
        selection = index.coerceIn(0, rail.count - 1)
        preview = selection
        tracking = false
        dragging = false
        releaseMs = 0L
        goal = rail.center(selection)
        tug = 0f
        tugY = 0f
        if (!animate) settle()
    }

    fun down(x: Float, y: Float, timeMs: Long) {
        startedMs = timeMs
        startX = x
        startY = y
        releaseMs = 0L
        // 新按压仅消掉上次回程中向内的速度，保留当前位置及正常弹簧过冲。
        if (swell.speed < 0f && swell.position < 1f) swell.place(swell.position)
        if (lift.speed < 0f && lift.position < 1f) lift.place(lift.position)
        tracking = true
        dragging = false
        beyondEdge = false
        tug = 0f
        tugY = 0f
        preview = rail.nearest(x)
        goal = rail.center(preview)
        grab = (if (preview == selection) center.position else goal) - x
        if (animate) advance(1f / 120f, timeMs) else settle()
    }

    fun move(x: Float, y: Float): Feedback {
        if (!tracking) return Feedback.NONE
        val horizontal = abs(x - startX)
        val dy = y - startY
        tugY = rubber(dy - dy.coerceIn(-6f * d, 6f * d), 48f * d)
        if (horizontal > touchSlopPx * 0.55f) dragging = true
        if (!dragging) return Feedback.NONE
        val grip = (1f - horizontal / (44f * d)).coerceIn(0f, 1f)
        val finger = x + grip * grab
        val inside = finger.coerceIn(rail.firstX, rail.lastX)
        tug = rubber(finger - inside, 36f * d)
        goal = inside + 14f * d * tug
        val old = preview
        preview = rail.nearest(goal)
        val touchedWall = !beyondEdge && abs(tug) >= 0.35f
        if (touchedWall) beyondEdge = true else if (abs(tug) < 0.18f) beyondEdge = false
        if (!animate) settle()
        return when {
            preview != old -> Feedback.CROSSING
            touchedWall -> Feedback.EDGE
            else -> Feedback.NONE
        }
    }

    /** null 表示取消，或拖走再回到原格。这两种情况都不能触发「再次点搜索回首页」。 */
    fun up(x: Float, y: Float, timeMs: Long): Int? {
        if (!tracking) return null
        move(x, y) // 快速划过时最后一段可能只有 UP，没有 MOVE。
        if (!dragging && abs(y - rail.middleY) > 2.4f * rail.height) {
            cancel()
            return null
        }
        val next = if (dragging) preview else rail.nearest(x)
        val steps = abs(next - selection)
        val commit = steps > 0 || !dragging
        val bloomMs = if (dragging) 120L else min(195L, 120L + steps * 26L)
        val stillTravelling = !dragging && steps > 0 && abs(center.position - rail.center(next)) > 0.24f * rail.idleWidth
        selectExternally(next)
        if (animate && timeMs - startedMs < bloomMs && (lift.position < 0.65f || stillTravelling)) {
            releaseMs = startedMs + bloomMs
        }
        return next.takeIf { commit }
    }

    fun cancel() = selectExternally(selection)

    private fun rubber(distance: Float, unit: Float): Float = distance / (unit + abs(distance))

    /** @return 是否仍需要下一帧。静止按住时不跑空帧。 */
    fun advance(seconds: Float, nowMs: Long): Boolean {
        if (!animate) return false
        if (nowMs >= releaseMs) releaseMs = 0L
        val held = tracking || releaseMs > 0L
        val pressing = if (held) 1f else 0f
        val stepTime = if (seconds.isFinite()) seconds.coerceIn(0f, 0.05f) else 0f
        val count = max(1, ceil(stepTime * 240f).toInt())
        val dt = stepTime / count
        repeat(count) {
            when {
                dragging -> center.integrate(goal, 620f, 0.86f, dt)
                held -> center.integrate(goal, 340f, 0.84f, dt)
                else -> center.integrate(goal, 164f, 0.89f, dt)
            }
            if (held) {
                swell.integrate(pressing, 310f, 0.65f, dt)
                lift.integrate(pressing, 280f, 0.72f, dt)
            } else {
                swell.integrate(pressing, 269f, 0.61f, dt)
                lift.integrate(pressing, 310f, 0.79f, dt)
            }
            val pullK = if (held) 420f else 269f
            val pullDamping = if (held) 0.80f else 0.61f
            pull.integrate(tug, pullK, pullDamping, dt)
            vertical.integrate(tugY, pullK, pullDamping, dt)
            wall.integrate(abs(tug), 340f, 0.74f, dt)
            val speed = if (lift.position < 0.08f) 0f else abs(center.speed) / (640f * d)
            stretch.integrate(min(1f, speed), 285f, 0.60f, dt)
        }
        val done = center.near(goal, 0.08f * d) && stretch.near(0f) && lift.near(pressing) &&
            swell.near(pressing) && pull.near(tug) && vertical.near(tugY) && wall.near(abs(tug))
        if (done) settle()
        return !done || releaseMs > 0L
    }

    private fun settle() {
        center.place(if (animate) goal else rail.center(preview))
        val held = if (animate && (tracking || releaseMs > 0L)) 1f else 0f
        lift.place(held)
        swell.place(held)
        stretch.place(0f)
        pull.place(if (animate) tug else 0f)
        vertical.place(if (animate) tugY else 0f)
        wall.place(if (animate) abs(tug) else 0f)
    }

    fun pose(): GlassTabPose {
        val raised = lift.position.coerceIn(0f, 1.15f)
        val strength = min(raised, 1f)
        val speed = stretch.position.coerceIn(-0.24f, 1.18f)
        val edge = wall.position.coerceIn(-0.20f, 1.15f)
        val baseW = rail.idleWidth + raised * (rail.raisedWidth - rail.idleWidth)
        val baseH = rail.idleHeight + raised * (rail.raisedHeight - rail.idleHeight)
        val w = baseW * (1f + strength * ((1f + 0.165f * speed) * (1f - 0.045f * edge) - 1f))
        val h = baseH * (1f + strength * ((1f - 0.18f * speed) * (1f + 0.055f * edge) - 1f))
        val scale = 1f + 0.04f * swell.position
        return GlassTabPose(
            cx = center.position,
            width = max(w, min(1.10f * h, rail.width)),
            height = h,
            lift = raised,
            velocityStretch = speed,
            scaleX = scale + 0.008f * edge,
            scaleY = scale,
            shiftX = pull.position * 2.5f * d,
            shiftY = vertical.position * 2f * d,
        )
    }
}
