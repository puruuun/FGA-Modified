package io.github.fate_grand_automata.scripts.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendFormationChecksTest {
    private val shared = Friend(
        "1",
        "Alpha",
        mainDeckIds = listOf(1, 2, 3),
        eventDeckIds = listOf(1, 4, 5),
        slots = listOf(FriendSlot(1, 8, 120), FriendSlot(2, 8, 121), FriendSlot(3, 8, 122), FriendSlot(4, 1, 123)),
        grandSlots = listOf(FriendGrandSlot(10001, 44)),
        grandKnown = true,
    )

    private fun inspect(
        vararg friends: Friend,
        check: FriendCheck = FriendCheck.UniqueDecks,
        formation: FriendFormation = FriendFormation.Main,
        position: Int = 0,
        jp: Boolean = false,
        name: String = "",
    ) = FriendRoster(friends = friends.associateBy { it.userId }).inspectFormations(
        FriendFilter(formation = formation, check = check, position = position, friendName = name),
        jp,
    )

    @Test
    fun uniqueDecksExcludeGrandAndCountSharedDeckOnce() {
        val full = shared.copy(userId = "2", eventDeckIds = listOf(4, 5, 6))
        val results = inspect(shared, full)
        assertEquals(listOf("1"), results.matches.map { it.friend.userId })
        assertEquals(5, shared.decks().uniqueCount)
        assertEquals(1, shared.decks().overlap)
        assertEquals(120L, shared.supportAt(FriendFormation.Main, 0, 8)?.svtId)
        assertEquals(120L, shared.supportAt(FriendFormation.Event, 0, 8)?.svtId)
        assertTrue(inspect(shared, formation = FriendFormation.Grand).matches.isEmpty())
    }

    @Test
    fun classCheckFollowsDeckOrderAndIncludesUnassignedDecks() {
        assertTrue(inspect(shared, check = FriendCheck.ClassGaps, position = 8).matches.isEmpty())
        val event = inspect(shared, check = FriendCheck.ClassGaps, formation = FriendFormation.Event, position = 8)
        assertEquals(listOf(2, 3), event.matches.single().missing)
        val holes = shared.copy(mainDeckIds = listOf(0, 2, 2), slots = shared.slots + FriendSlot(0, 8, 40))
        assertEquals(1, holes.decks().mainCount)
        assertEquals(listOf(1, 3), inspect(holes, check = FriendCheck.ClassGaps, position = 8).matches.single().missing)
        assertNull(holes.supportAt(FriendFormation.Main, 0, 8))
        val short = shared.copy(mainDeckIds = listOf(1), slots = listOf(FriendSlot(1, 0, 22), FriendSlot(4, 0, 42)))
        assertEquals(listOf(2, 3), inspect(short, check = FriendCheck.ClassGaps).matches.single().missing)
        assertEquals(
            listOf(1, 2, 3),
            inspect(short.copy(slots = emptyList()), check = FriendCheck.ClassGaps).matches.single().missing,
        )
    }

    @Test
    fun grandSeparatesSeatAliasesServersAndUnverifiedFriends() {
        val kr = shared.copy(grandSlots = (1..9).map { FriendGrandSlot(if (it == 1) 1 else 10000 + it, it.toLong()) })
        val legacy = shared.copy(userId = "2", grandKnown = false)
        val empty = shared.copy(userId = "3", grandSlots = emptyList())
        fun scan(jp: Boolean, position: Int = 0) = inspect(
            kr,
            legacy,
            empty,
            check = FriendCheck.GrandGaps,
            formation = FriendFormation.Grand,
            position = position,
            jp = jp,
        )
        assertEquals(listOf("3"), scan(false).matches.map { it.friend.userId })
        assertEquals(1, scan(false).unknown)
        assertEquals((1..9).toList(), scan(false).matches.single().missing)
        assertEquals(listOf(10, 11), scan(true).matches.first().missing)
        assertEquals(listOf("3"), scan(true, 1).matches.map { it.friend.userId })
        assertEquals(2, scan(true, 11).matches.size)
        assertTrue(scan(false, 11).matches.isEmpty())
        assertEquals(1L, kr.grandAt(1)?.svtId)
        assertTrue(
            inspect(
                legacy,
                check = FriendCheck.GrandGaps,
                formation = FriendFormation.Grand,
                name = "Beta",
            ).unknown == 0,
        )
    }

    @Test
    fun rosterResultsArePerFriendAndRespectPlainNameAndLoginOrder() {
        val first = shared.copy(userId = "8", name = "[ff0000]Alpha[-]", lastLogin = 12)
        val second = shared.copy(userId = "9", name = "Beta", lastLogin = 14)
        assertEquals(listOf("8", "1"), inspect(first, shared, second, name = "alP").matches.map { it.friend.userId })
        assertEquals(listOf("9", "8", "1"), inspect(first, shared, second).matches.map { it.friend.userId })
        assertTrue(inspect(first, name = "ff0000").matches.isEmpty())
    }

    @Test
    fun scoreLimitsAndMissingBoardsRemainIndependentOfGrandSeats() {
        val f = shared.copy(boardScores = listOf(62, 63, null, 0, 1, 2, 3, 4, 5, 16, 17, null, 0, 1, 2, 3, 4, 5))
        assertEquals(62, f.boardScore(1, false))
        assertEquals(16, f.boardScore(1, true))
        assertEquals(0, f.boardScore(4, true))
        assertNull(f.boardScore(2, false))
        assertNull(f.boardScore(2, true))
        assertNull(f.boardScore(10, false))
        assertNull(f.boardScore(0, true))
        assertNull(shared.boardScore(1, true))
    }
}
