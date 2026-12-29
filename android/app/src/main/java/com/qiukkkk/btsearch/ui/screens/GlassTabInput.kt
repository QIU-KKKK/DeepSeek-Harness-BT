package com.qiukkkk.btsearch.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.channels.Channel

/** 一条手势只用一个指针和一个运动模型。页面状态不订阅逐帧位置。 */
internal class GlassTabController(
    private val count: Int,
    private val density: Float,
    private val rtl: Boolean,
    private val slop: Float,
    private val animate: Boolean,
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    var pose by mutableStateOf<GlassTabPose?>(null)
        private set
    var motion: GlassTabMotion? = null
        private set

    fun measure(size: IntSize, selected: Int) {
        if (size.width < 1 || size.height < 1) return
        val rail = motion?.rail
        if (rail?.width == size.width.toFloat() && rail.height == size.height.toFloat()) return
        motion = GlassTabMotion(
            GlassTabRail(size.width.toFloat(), size.height.toFloat(), density, count, rtl),
            selected,
            animate,
            slop,
        )
        pose = motion?.pose()
    }

    fun syncSelection(index: Int) {
        val current = motion ?: return
        if (current.selection != index) {
            current.selectExternally(index)
            refresh()
        }
    }

    fun refresh() {
        pose = motion?.pose()
        if (animate) wake.trySend(Unit)
    }

    suspend fun runClock() {
        for (request in wake) {
            var previousNanos = 0L
            do {
                val moving = withFrameNanos { nanos ->
                    val dt = if (previousNanos == 0L) 1f / 120f else (nanos - previousNanos) / 1_000_000_000f
                    previousNanos = nanos
                    val active = motion?.advance(dt, nanos / 1_000_000L) == true
                    pose = motion?.pose()
                    active
                }
            } while (moving)
        }
    }
}

@Composable
internal fun rememberGlassTabController(
    count: Int,
    selected: Int,
    animationsEnabled: Boolean,
): GlassTabController {
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val slop = LocalViewConfiguration.current.touchSlop
    val controller = remember(count, density, rtl, slop, animationsEnabled) {
        GlassTabController(count, density, rtl, slop, animationsEnabled)
    }
    SideEffect { controller.syncSelection(selected) }
    LaunchedEffect(controller) { controller.runClock() }
    return controller
}

/**
 * 在父层 Initial 阶段单独处理指针，防止滑过其它 tab 后子级再触发一次 click。
 * 子级 selectable 继续提供键盘、辅助功能和焦点。坐标取自未缩放父层。
 */
@Composable
internal fun Modifier.glassTabInput(
    controller: GlassTabController,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
): Modifier {
    val onCommit by rememberUpdatedState(onSelect)
    val haptics = LocalHapticFeedback.current
    return pointerInput(controller, enabled, haptics) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val model = controller.motion ?: return@awaitEachGesture
            down.consume()
            model.down(down.position.x, down.position.y, down.uptimeMillis)
            controller.refresh()
            try {
                while (model.tracking && controller.motion === model) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val active = event.changes.firstOrNull { it.id == down.id } ?: break
                    // 被系统取消、父级拦截或旋转后重测都不能提交旧手势。
                    if (active.isConsumed || controller.motion !== model) break
                    event.changes.forEach { it.consume() }
                    val p = active.position
                    if (!active.pressed) {
                        val dragged = model.dragging
                        val index = model.up(p.x, p.y, active.uptimeMillis)
                        controller.refresh()
                        if (index != null) {
                            if (!dragged) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCommit(index)
                        }
                        break
                    }
                    if (model.move(p.x, p.y) != GlassTabMotion.Feedback.NONE) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    controller.refresh()
                }
            } finally {
                if (model.tracking) {
                    model.cancel()
                    controller.refresh()
                }
            }
        }
    }
}
