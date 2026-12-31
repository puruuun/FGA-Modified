package io.github.fate_grand_automata.scripts.capture

enum class FriendCheck { None, UniqueDecks, ClassGaps, GrandGaps }

data class FriendDecks(val mainCount: Int, val eventCount: Int, val overlap: Int) {
    val uniqueCount get() = mainCount + eventCount - overlap
}

data class FormationGap(val friend: Friend, val missing: List<Int> = emptyList())
data class FormationResults(val matches: List<FormationGap>, val unknown: Int)

fun grandSeatCount(jp: Boolean) = if (jp) 11 else 9

fun Friend.decks(): FriendDecks {
    val main = mainDeckIds.take(3).filter { it > 0 }.toSet()
    val event = eventDeckIds.take(3).filter { it > 0 }.toSet()
    return FriendDecks(main.size, event.size, main.count { it in event })
}

fun Friend.deckAt(formation: FriendFormation, index: Int): Long? {
    val decks = when (formation) {
        FriendFormation.Main -> mainDeckIds
        FriendFormation.Event -> eventDeckIds
        FriendFormation.Grand -> return null
    }
    return decks.getOrNull(index)?.takeIf { it > 0 && decks.indexOf(it) == index }
}

fun Friend.supportAt(formation: FriendFormation, index: Int, position: Int): FriendSlot? {
    val deck = deckAt(formation, index) ?: return null
    return slots.firstOrNull { it.deckId == deck && it.classId == position && it.svtId > 0 }
}

fun Friend.grandAt(position: Int) = grandSlots.firstOrNull { it.seatNumber == position && it.svtId > 0 }

fun boardMaximum(grand: Boolean) = if (grand) 16 else 62

fun Friend.boardScore(board: Int, grand: Boolean): Int? {
    if (board !in 1..9 || boardScores.size != 18) return null
    val offset = if (grand) 9 else 0
    return boardScores[offset + board - 1]?.takeIf { it in 0..boardMaximum(grand) }
}

fun FriendRoster.inspectFormations(filter: FriendFilter, jp: Boolean): FormationResults {
    val grand = filter.formation == FriendFormation.Grand
    val position = filter.position
    val name = filter.friendName.trim()
    val seats = 1..grandSeatCount(jp)
    var unknown = 0
    val matches = friends.values.mapNotNull { friend ->
        if (name.isNotEmpty() && !PlayerName.plain(
                friend.name,
            ).contains(name, ignoreCase = true)
        ) {
            return@mapNotNull null
        }
        when (filter.check) {
            FriendCheck.None -> null

            FriendCheck.UniqueDecks -> if (!grand && friend.decks().uniqueCount < 6) FormationGap(friend) else null

            FriendCheck.ClassGaps -> {
                if (grand || position !in 0..8) return@mapNotNull null
                val missing = (1..3).filter { friend.supportAt(filter.formation, it - 1, position) == null }
                if (missing.isNotEmpty()) FormationGap(friend, missing) else null
            }

            FriendCheck.GrandGaps -> {
                if (!grand || position !in 0..seats.last) return@mapNotNull null
                if (!friend.grandKnown) {
                    unknown++
                    return@mapNotNull null
                }
                val missing = seats.filter { friend.grandAt(it) == null }
                if (missing.isNotEmpty() &&
                    (position == 0 || position in missing)
                ) {
                    FormationGap(friend, missing)
                } else {
                    null
                }
            }
        }
    }.sortedWith(
        compareByDescending<FormationGap> { it.friend.lastLogin }
            .thenBy { it.friend.userId.toLongOrNull() ?: Long.MAX_VALUE }
            .thenBy { it.friend.userId },
    )
    return FormationResults(matches, unknown)
}
