package io.github.fate_grand_automata.scripts.capture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerNameTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test fun noTagIsOneUncolouredSegment() = assertEquals(
        listOf(NameSegment("Alice", null)),
        PlayerName.segments("Alice"),
    )

    @Test fun leadingUpperCaseTag() = assertEquals(
        listOf(NameSegment("Alice", red)),
        PlayerName.segments("[FF0000]Alice"),
    )

    @Test fun leadingLowerCaseTag() = assertEquals(
        listOf(NameSegment("Alice", red)),
        PlayerName.segments("[ff0000]Alice"),
    )

    @Test fun tagAfterOnePlainCharacter() =
        assertEquals(listOf(NameSegment("x", null), NameSegment("xx", red)), PlayerName.segments("x[FF0000]xx"))

    @Test fun twoColours() =
        assertEquals(listOf(NameSegment("a", red), NameSegment("b", blue)), PlayerName.segments("[FF0000]a[0000FF]b"))

    @Test fun popReturnsToThePreviousColourThenToNone() = assertEquals(
        listOf(NameSegment("a", red), NameSegment("b", blue), NameSegment("c", red), NameSegment("d", null)),
        PlayerName.segments("[FF0000]a[0000FF]b[-]c[-]d"),
    )

    @Test fun strayPopIsDropped() {
        assertEquals(listOf(NameSegment("ab", null)), PlayerName.segments("a[-]b"))
        assertEquals("ab", PlayerName.plain("a[-]b"))
    }

    @Test fun eightDigitTagCarriesAlpha() =
        assertEquals(listOf(NameSegment("a", 0x80FF0000.toInt())), PlayerName.segments("[FF000080]a"))

    @Test fun otherBracketsStayText() {
        listOf("[KR]x", "[]x", "[12345]x", "[GGGGGG]x").forEach { name ->
            assertEquals(listOf(NameSegment(name, null)), PlayerName.segments(name), name)
            assertEquals(name, PlayerName.plain(name))
        }
    }

    @Test fun unclosedBracketStaysText() = assertEquals(
        listOf(NameSegment("a[FF00", null)),
        PlayerName.segments("a[FF00"),
    )

    @Test fun emptyHasNoSegments() {
        assertEquals(emptyList(), PlayerName.segments(""))
        assertEquals("", PlayerName.plain(""))
    }

    @Test fun plainTextHasNoTags() = assertEquals("abc", PlayerName.plain("[ff69b4]a[-]b[CC0000]c"))

    @Test fun friendFilterMatchesVisibleTextOnly() {
        val friend =
            Friend("1", name = "[FF69B4]Alpha", slots = listOf(FriendSlot(101, 1, 100L)), mainDeckIds = listOf(101))
        val roster = FriendRoster(friends = mapOf("1" to friend))
        fun matches(text: String) = FriendList.select(roster, FriendFilter(friendName = text), 0).isNotEmpty()
        assertTrue(matches("alpha"))
        assertTrue(matches("Alp"))
        assertFalse(matches("FF69B4"))
        assertFalse(matches("[FF"))
    }
}
