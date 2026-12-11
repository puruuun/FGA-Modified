package io.github.fate_grand_automata.capture
import kotlin.test.Test
import kotlin.test.assertTrue

class CaptureGuardTest {
    @Test fun outOfMemoryIsLoggedNotRethrownAndLaterCallsRun() {
        guardedCapture("friend/top", 1000) { throw OutOfMemoryError("synthetic") }
        guardedCapture("friend/top", 1000) { throw IllegalStateException("synthetic") }
        var ran = false
        guardedCapture("friend/top", 1000) { ran = true }
        assertTrue(ran)
    }

    @Test fun trackerSurvivesAMalformedFriendTop() = KotlinParserFixture.use {
        CaptureTracker.delete()
        CaptureTracker.onGameResponse(
            "https://yfgo-game.netmarble.com/friend/top",
            """{"cache":{"updated":""".toByteArray(),
            null,
        )
        CaptureTracker.onGameResponse("https://yfgo-game.netmarble.com/friend/top", ByteArray(10), "gzip")
        assertTrue(CaptureTracker.rosters.value.isEmpty())
        CaptureTracker.delete()
    }
}
