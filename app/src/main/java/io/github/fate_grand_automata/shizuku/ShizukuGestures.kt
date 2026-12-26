package io.github.fate_grand_automata.shizuku

import android.os.SystemClock
import android.view.MotionEvent
import io.github.fate_grand_automata.scripts.prefs.IGesturesPreferences
import io.github.fate_grand_automata.util.KnownException
import io.github.lib_automata.GestureService
import io.github.lib_automata.Location
import io.github.lib_automata.Waiter
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Performs gestures by injecting touch events through [ShizukuUserService].
 *
 * Uses the same timing preferences as the accessibility implementation.
 */
class ShizukuGestures @Inject constructor(
    private val gesturePrefs: IGesturesPreferences,
    private val wait: Waiter,
    private val connection: PrivilegedServiceConnection,
) : GestureService {
    private companion object {
        val fingerDownHold = 200.milliseconds
        val fingerUpHold = 400.milliseconds

        // Roughly the report rate of a 120 Hz touchscreen
        val moveInterval = 8.milliseconds

        val scrollMinDuration = 600.milliseconds
    }

    override fun click(location: Location, times: Int) {
        Timber.d("click $location x$times")

        if (times > 0) {
            singleTouch { touch ->
                repeat(times) {
                    sleep(gesturePrefs.clickDelay)

                    val downTime = SystemClock.uptimeMillis()
                    touch(MotionEvent.ACTION_DOWN, location, downTime)
                    sleep(gesturePrefs.clickDuration)
                    touch(MotionEvent.ACTION_UP, location, downTime)
                }
            }
        }

        wait(gesturePrefs.clickWaitTime)
    }

    /**
     * Holds the finger still before and after moving, so FGO registers a drag instead of a fling
     * and the list stops exactly where the swipe ends.
     */
    override fun swipe(start: Location, end: Location) = singleTouch { touch ->
        Timber.d("swipe $start, $end")

        val downTime = SystemClock.uptimeMillis()

        touch(MotionEvent.ACTION_DOWN, start, downTime)
        sleep(fingerDownHold)

        val steps = (gesturePrefs.swipeDuration / moveInterval).toInt().coerceAtLeast(1)
        val stepDuration = gesturePrefs.swipeDuration / steps

        for (step in 1..steps) {
            val point = start + (end - start) * (step.toDouble() / steps)

            touch(MotionEvent.ACTION_MOVE, point, downTime)
            sleep(stepDuration)
        }

        sleep(fingerUpHold)
        touch(MotionEvent.ACTION_UP, end, downTime)
    }

    override fun scroll(start: Location, end: Location) = singleTouch { touch ->
        Timber.d("scroll $start, $end")

        val downTime = SystemClock.uptimeMillis()

        touch(MotionEvent.ACTION_DOWN, start, downTime)
        sleep(fingerDownHold)

        val duration = maxOf(scrollMinDuration, gesturePrefs.swipeDuration)
        val steps = (duration / moveInterval).toInt().coerceAtLeast(1)
        val stepDuration = duration / steps

        for (step in 1..steps) {
            val point = start + (end - start) * (step.toDouble() / steps)

            touch(MotionEvent.ACTION_MOVE, point, downTime)
            sleep(stepDuration)
        }

        sleep(fingerUpHold)
        touch(MotionEvent.ACTION_UP, end, downTime)
    }

    override fun pinch(startA: Location, endA: Location, startB: Location, endB: Location, durationMs: Long): Boolean {
        Timber.d("pinch $startA->$endA, $startB->$endB, ${durationMs}ms")

        if (durationMs !in pinchDurationMs) {
            return false
        }
        val completed = connection.call { service ->
            performPinch(startA, endA, startB, endB, durationMs) { action, count, ids, xs, ys, downTime ->
                (action == MotionEvent.ACTION_CANCEL || connection.connectedOrNull() === service) &&
                    service.injectMultiTouch(action, count, ids, xs, ys, downTime)
            }
        }
        wait(gesturePrefs.swipeWaitTime)

        return completed
    }

    private fun singleTouch(gesture: ((Int, Location, Long) -> Unit) -> Unit) = connection.call { service ->
        var held: Location? = null
        var started = 0L
        try {
            gesture { action, location, downTime ->
                if (connection.connectedOrNull() !== service) throw KnownException(connection.unavailableReason())
                if (service.injectTouch(action, location.x.toFloat(), location.y.toFloat(), downTime)) {
                    held = if (action == MotionEvent.ACTION_UP) null else location
                    started = downTime
                } else {
                    Timber.w("Touch event $action at $location was not injected")
                }
            }
        } finally {
            held?.let { point ->
                runCatching {
                    service.injectTouch(MotionEvent.ACTION_CANCEL, point.x.toFloat(), point.y.toFloat(), started)
                }
            }
        }
    }

    // Not [wait]: a stop request in the middle of a gesture would leave the finger pressed
    private fun sleep(duration: Duration) = Thread.sleep(duration.inWholeMilliseconds)

    override fun close() {}
}
