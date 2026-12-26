package io.github.fate_grand_automata.shizuku

import android.view.InputDevice
import android.view.MotionEvent
import io.github.lib_automata.Location
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ShizukuMultiTouchTest {
    private class Sent(
        val action: Int,
        val count: Int,
        val ids: List<Int>,
        val xs: List<Float>,
        val ys: List<Float>,
        val downTime: Long,
    )

    private val startA = Location(100, 500)
    private val endA = Location(700, 500)
    private val startB = Location(1900, 500)
    private val endB = Location(1300, 500)
    private val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    private val secondUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun run(
        durationMs: Long,
        sent: MutableList<Sent> = mutableListOf(),
        sleeps: MutableList<Long> = mutableListOf(),
        decide: (Sent, List<Sent>) -> Boolean = { _, _ -> true },
    ): Boolean = performPinch(
        startA,
        endA,
        startB,
        endB,
        durationMs,
        clock = { 5_000L },
        sleep = { sleeps += it },
    ) { action, count, ids, xs, ys, downTime ->
        val event = Sent(action, count, ids.take(count), xs.take(count), ys.take(count), downTime)
        sent += event
        decide(event, sent.toList())
    }

    @Test
    fun pinchInjectsTwoPointerSequenceWithExactEndpoints() {
        val sent = mutableListOf<Sent>()
        val sleeps = mutableListOf<Long>()

        assertTrue(run(80, sent, sleeps))

        assertEquals(MotionEvent.ACTION_DOWN, sent.first().action)
        assertEquals(1, sent.first().count)
        assertEquals(listOf(0), sent.first().ids)
        assertEquals(listOf(100f), sent.first().xs)

        assertEquals(secondDown, sent[1].action)
        assertEquals(listOf(0, 1), sent[1].ids)
        assertEquals(listOf(100f, 1900f), sent[1].xs)

        val moves = sent.filter { it.action == MotionEvent.ACTION_MOVE }
        assertEquals(10, moves.size)
        assertTrue(moves.all { it.count == 2 && it.ids == listOf(0, 1) })
        assertEquals(listOf(160f, 1840f), moves.first().xs)
        assertEquals(listOf(700f, 1300f), moves.last().xs)

        val up = sent[sent.size - 2]
        assertEquals(secondUp, up.action)
        assertEquals(listOf(0, 1), up.ids)
        assertEquals(listOf(700f, 1300f), up.xs)

        assertEquals(MotionEvent.ACTION_UP, sent.last().action)
        assertEquals(listOf(0), sent.last().ids)
        assertEquals(listOf(700f), sent.last().xs)

        assertTrue(sent.all { it.downTime == 5_000L })
        assertEquals(80L, sleeps.sum())
        assertTrue(sent.none { it.action == MotionEvent.ACTION_CANCEL })
    }

    @Test
    fun pinchSleepsExactlyTheDurationEvenWhenItIsNotAMultipleOfTheInterval() {
        val sleeps = mutableListOf<Long>()

        assertTrue(run(701, sleeps = sleeps))

        assertEquals(701L, sleeps.sum())
    }

    @Test
    fun pinchRejectsDurationsOutsideTheSupportedRange() {
        for (duration in listOf(0L, -10L, 60_001L)) {
            val sent = mutableListOf<Sent>()

            assertFalse(run(duration, sent))
            assertTrue(sent.isEmpty(), "duration $duration")
        }
    }

    @Test
    fun pinchAcceptsTheLongestSupportedDuration() {
        val sleeps = mutableListOf<Long>()

        assertTrue(run(60_000, sleeps = sleeps))
        assertEquals(60_000L, sleeps.sum())
    }

    @Test
    fun pinchCancelsBothPointersWhenAMoveIsRejected() {
        val sent = mutableListOf<Sent>()
        var moves = 0

        val completed = run(80, sent) { event, _ ->
            if (event.action == MotionEvent.ACTION_MOVE) moves++
            !(event.action == MotionEvent.ACTION_MOVE && moves == 2)
        }

        assertFalse(completed)
        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
        assertEquals(listOf(0, 1), sent.last().ids)
        assertEquals(sent[sent.size - 2].xs, sent.last().xs)
        assertEquals(2, sent.count { it.action == MotionEvent.ACTION_MOVE })
    }

    @Test
    fun pinchCancelsTheFirstPointerWhenTheSecondPointerIsRejected() {
        val sent = mutableListOf<Sent>()

        val completed = run(80, sent) { event, _ -> event.action != secondDown }

        assertFalse(completed)
        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
        assertEquals(1, sent.last().count)
        assertEquals(listOf(0), sent.last().ids)
    }

    @Test
    fun pinchSendsNothingMoreWhenTheFirstPointerIsRejected() {
        val sent = mutableListOf<Sent>()

        val completed = run(80, sent) { _, _ -> false }

        assertFalse(completed)
        assertEquals(1, sent.size)
    }

    @Test
    fun pinchCancelsTheRemainingPointerWhenTheFinalUpIsRejected() {
        val sent = mutableListOf<Sent>()

        val completed = run(80, sent) { event, _ -> event.action != MotionEvent.ACTION_UP }

        assertFalse(completed)
        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
        assertEquals(1, sent.last().count)
        assertEquals(listOf(0), sent.last().ids)
    }

    @Test
    fun pinchCancelsBothPointersWhenTheSecondPointerUpIsRejected() {
        val sent = mutableListOf<Sent>()

        val completed = run(80, sent) { event, _ -> event.action != secondUp }

        assertFalse(completed)
        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
        assertEquals(listOf(0, 1), sent.last().ids)
    }

    @Test
    fun pinchCancelsAndRethrowsWhenInjectionThrowsMidGesture() {
        val sent = mutableListOf<Sent>()
        var thrown = false

        assertFailsWith<IllegalStateException> {
            run(80, sent) { event, _ ->
                if (event.action == MotionEvent.ACTION_MOVE && !thrown) {
                    thrown = true
                    throw IllegalStateException("Shizuku died")
                }
                true
            }
        }

        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
        assertEquals(listOf(0, 1), sent.last().ids)
    }

    @Test
    fun pinchDoesNotSwallowTheOriginalFailureWhenTheCancelAlsoThrows() {
        val sent = mutableListOf<Sent>()

        val failure = assertFailsWith<IllegalStateException> {
            run(80, sent) { event, _ ->
                if (event.action == MotionEvent.ACTION_MOVE || event.action == MotionEvent.ACTION_CANCEL) {
                    throw IllegalStateException(event.action.toString())
                }
                true
            }
        }

        assertEquals(MotionEvent.ACTION_MOVE.toString(), failure.message)
        assertEquals(MotionEvent.ACTION_CANCEL, sent.last().action)
    }

    private fun build(count: Int, ids: IntArray, xs: FloatArray, ys: FloatArray) =
        buildMultiTouchMotionEvent(MotionEvent.ACTION_DOWN, count, ids, xs, ys, 1)

    @Test
    fun buildMultiTouchMotionEventRejectsInconsistentArguments() {
        val two = floatArrayOf(1f, 2f)
        val one = floatArrayOf(1f)

        assertNull(build(0, intArrayOf(0), one, one))
        assertNull(build(2, intArrayOf(0), two, two))
        assertNull(build(2, intArrayOf(0, 1), one, two))
        assertNull(build(2, intArrayOf(0, 1), two, one))
    }

    @Test
    fun buildMultiTouchMotionEventCarriesBothFingers() {
        val event = assertNotNull(
            buildMultiTouchMotionEvent(
                secondDown,
                2,
                intArrayOf(0, 1),
                floatArrayOf(10f, 20f),
                floatArrayOf(30f, 40f),
                123,
                eventTime = 456,
            ),
        )
        try {
            assertEquals(secondDown, event.action)
            assertEquals(2, event.pointerCount)
            assertEquals(123L, event.downTime)
            assertEquals(456L, event.eventTime)
            assertEquals(InputDevice.SOURCE_TOUCHSCREEN, event.source)
            assertEquals(1, event.actionIndex)
            assertContentEquals(intArrayOf(0, 1), intArrayOf(event.getPointerId(0), event.getPointerId(1)))
            assertEquals(MotionEvent.TOOL_TYPE_FINGER, event.getToolType(1))
            assertEquals(10f, event.getX(0))
            assertEquals(40f, event.getY(1))
        } finally {
            event.recycle()
        }
    }
}
