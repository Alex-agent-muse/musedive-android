// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import gg.neighbor.musedive.core.command.TapKind
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Touches through `dispatchGesture`, or a node's own click action when the label's node takes one. */
class GestureDriver(
    private val service: PilotAccessibilityService,
    private val display: DisplayInfo,
    private val cursor: MuseCursor? = service.cursor,
) {
    /** Returns `click_action` or `gesture`, or null when neither went out. */
    suspend fun tap(xDp: Double, yDp: Double, kind: TapKind, node: AccessibilityNodeInfo?): String? {
        val x = display.toPx(xDp)
        val y = display.toPx(yDp)
        fun indicate() {
            val second = if (kind is TapKind.Double) TAP_MS + DOUBLE_GAP_MS else 0L
            cursor?.tap(x, y, (kind as? TapKind.Long)?.ms?.toLong() ?: (second + TAP_MS), second)
        }
        if (node != null && kind !is TapKind.Double) {
            val action = if (kind is TapKind.Long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            clickableAncestor(node, x.toInt(), y.toInt(), action)?.let {
                if (it.performAction(action)) {
                    indicate()
                    return "click_action"
                }
            }
        }
        val gesture = GestureDescription.Builder()
        when (kind) {
            TapKind.Single -> gesture.addStroke(stroke(x, y, x, y, 0, TAP_MS))
            TapKind.Double -> {
                gesture.addStroke(stroke(x, y, x, y, 0, TAP_MS))
                gesture.addStroke(stroke(x, y, x, y, TAP_MS + DOUBLE_GAP_MS, TAP_MS))
            }
            is TapKind.Long -> gesture.addStroke(stroke(x, y, x, y, 0, kind.ms.toLong()))
        }
        return if (dispatch(gesture.build(), ::indicate)) "gesture" else null
    }

    suspend fun swipe(
        fromX: Double, fromY: Double, toX: Double, toY: Double, durationMs: Long,
        holdMs: Long = 0, releaseMs: Long = 0,
    ): Boolean {
        val x = display.toPx(fromX)
        val y = display.toPx(fromY)
        val endX = display.toPx(toX)
        val endY = display.toPx(toY)
        val builder = GestureDescription.Builder()
        if (holdMs <= 0 && releaseMs <= 0) {
            builder.addStroke(stroke(x, y, endX, endY, 0, durationMs))
        } else {
            // One continuous touch: press and hold to grab, ease across, rest, then lift.
            // A single fast stroke reads as a fling and drops the piece short of the target.
            var at = 0L
            if (holdMs > 0) {
                builder.addStroke(GestureDescription.StrokeDescription(pointPath(x, y), at, holdMs, true))
                at += holdMs
            }
            builder.addStroke(
                GestureDescription.StrokeDescription(easedPath(x, y, endX, endY), at, durationMs.coerceAtLeast(1), releaseMs > 0),
            )
            at += durationMs
            if (releaseMs > 0) {
                builder.addStroke(GestureDescription.StrokeDescription(pointPath(endX, endY), at, releaseMs, false))
            }
        }
        return dispatch(builder.build()) {
            cursor?.swipe(x, y, endX, endY, holdMs + durationMs + releaseMs)
        }
    }

    private fun pointPath(x: Float, y: Float): Path = Path().apply {
        moveTo(x, y)
        lineTo(x + 0.1f, y + 0.1f)
    }

    /** Ease-in-out samples so the touch starts and ends slowly, like a finger carrying something. */
    private fun easedPath(x1: Float, y1: Float, x2: Float, y2: Float): Path = Path().apply {
        moveTo(x1, y1)
        val steps = 24
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            val e = t * t * (3 - 2 * t)
            lineTo(x1 + (x2 - x1) * e, y1 + (y2 - y1) * e)
        }
    }

    private fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, start: Long, duration: Long): GestureDescription.StrokeDescription {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return GestureDescription.StrokeDescription(path, start, duration.coerceAtLeast(1))
    }

    /** The node itself or the nearest ancestor that takes [action] and still covers the point. */
    private fun clickableAncestor(node: AccessibilityNodeInfo, x: Int, y: Int, action: Int): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth++ < MAX_DEPTH) {
            val takes = current.actionList.any { it.id == action }
            if (takes) {
                val box = Rect().also(current::getBoundsInScreen)
                return if (box.contains(x, y)) current else null
            }
            current = current.parent
        }
        return null
    }

    private suspend fun dispatch(gesture: GestureDescription, accepted: () -> Unit): Boolean = suspendCancellableCoroutine { cont ->
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }
        if (service.dispatchGesture(gesture, callback, null)) accepted() else if (cont.isActive) cont.resume(false)
    }

    private companion object {
        /** A short press reads as a tap everywhere; under ~30 ms some views miss it. */
        const val TAP_MS = 50L
        const val DOUBLE_GAP_MS = 100L
        const val MAX_DEPTH = 12
    }
}
