package io.github.fate_grand_automata.shizuku

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import io.github.lib_automata.Location
import java.lang.reflect.Method

internal fun buildMultiTouchMotionEvent(
    action: Int,
    pointerCount: Int,
    pointerIds: IntArray,
    xs: FloatArray,
    ys: FloatArray,
    downTime: Long,
    eventTime: Long = SystemClock.uptimeMillis(),
): MotionEvent? {
    if (pointerCount <= 0 || pointerIds.size < pointerCount || xs.size < pointerCount || ys.size < pointerCount) {
        return null
    }

    val properties = Array(pointerCount) { index ->
        MotionEvent.PointerProperties().apply {
            id = pointerIds[index]
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }
    val coordinates = Array(pointerCount) { index ->
        MotionEvent.PointerCoords().apply {
            x = xs[index]
            y = ys[index]
            pressure = 1f
            size = 1f
        }
    }

    return MotionEvent.obtain(
        downTime,
        eventTime,
        action,
        pointerCount,
        properties,
        coordinates,
        0,
        0,
        1f,
        1f,
        0,
        0,
        InputDevice.SOURCE_TOUCHSCREEN,
        0,
    )
}

internal fun injectMultiTouchEvent(
    inputManager: Any,
    injectInputEvent: Method,
    mode: Int,
    action: Int,
    pointerCount: Int,
    pointerIds: IntArray,
    xs: FloatArray,
    ys: FloatArray,
    downTime: Long,
): Boolean {
    val event = buildMultiTouchMotionEvent(action, pointerCount, pointerIds, xs, ys, downTime) ?: return false

    return try {
        injectInputEvent.invoke(inputManager, event, mode) as Boolean
    } finally {
        event.recycle()
    }
}

internal typealias MultiTouchInjector = (
    action: Int,
    pointerCount: Int,
    pointerIds: IntArray,
    xs: FloatArray,
    ys: FloatArray,
    downTime: Long,
) -> Boolean

private const val MIN_PINCH_DURATION_MS = 1L
private const val MAX_PINCH_DURATION_MS = 60_000L
private const val PINCH_MOVE_INTERVAL_MS = 8L

internal fun performPinch(
    startA: Location,
    endA: Location,
    startB: Location,
    endB: Location,
    durationMs: Long,
    clock: () -> Long = SystemClock::uptimeMillis,
    sleep: (Long) -> Unit = Thread::sleep,
    inject: MultiTouchInjector,
): Boolean {
    if (durationMs !in MIN_PINCH_DURATION_MS..MAX_PINCH_DURATION_MS) {
        return false
    }

    val secondPointerDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    val secondPointerUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    val downTime = clock()

    var activePointers = 0
    var ax = startA.x.toFloat()
    var ay = startA.y.toFloat()
    var bx = startB.x.toFloat()
    var by = startB.y.toFloat()

    fun send(action: Int, count: Int): Boolean = inject(
        action,
        count,
        intArrayOf(0, 1),
        floatArrayOf(ax, bx),
        floatArrayOf(ay, by),
        downTime,
    )

    try {
        if (!send(MotionEvent.ACTION_DOWN, 1)) {
            return false
        }
        activePointers = 1

        if (!send(secondPointerDown, 2)) {
            return false
        }
        activePointers = 2

        val steps = (durationMs / PINCH_MOVE_INTERVAL_MS).toInt().coerceAtLeast(1)
        val stepMs = durationMs / steps

        for (step in 1..steps) {
            val waitMs = if (step == steps) durationMs - stepMs * (steps - 1) else stepMs
            if (waitMs > 0L) {
                sleep(waitMs)
            }

            if (step == steps) {
                ax = endA.x.toFloat()
                ay = endA.y.toFloat()
                bx = endB.x.toFloat()
                by = endB.y.toFloat()
            } else {
                val t = step.toFloat() / steps
                ax = startA.x + (endA.x - startA.x) * t
                ay = startA.y + (endA.y - startA.y) * t
                bx = startB.x + (endB.x - startB.x) * t
                by = startB.y + (endB.y - startB.y) * t
            }

            if (!send(MotionEvent.ACTION_MOVE, 2)) {
                return false
            }
        }

        if (!send(secondPointerUp, 2)) {
            return false
        }
        activePointers = 1

        if (!send(MotionEvent.ACTION_UP, 1)) {
            return false
        }
        activePointers = 0

        return true
    } finally {
        if (activePointers > 0) {
            runCatching { send(MotionEvent.ACTION_CANCEL, activePointers) }
        }
    }
}
