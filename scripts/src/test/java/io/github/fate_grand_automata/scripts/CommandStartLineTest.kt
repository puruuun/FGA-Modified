package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLine
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import io.github.fate_grand_automata.scripts.models.StartCardKind
import io.github.fate_grand_automata.scripts.models.StartDirection
import io.github.fate_grand_automata.scripts.models.matches
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandStartLineTest {
    private fun condition(text: String, combine: CommandStartCombineMode = CommandStartCombineMode.And) =
        CommandStartCondition(1, CommandStartLines.parse(text), combine)

    @Test
    fun `lines round trip through the stored text`() {
        val text = "Any>=2;B>=1;Q<=0"
        assertThat(CommandStartLines.serialize(CommandStartLines.parse(text))).isEqualTo(text)
    }

    @Test
    fun `malformed or out of range entries are dropped`() {
        assertThat(CommandStartLines.parse("Any>=2;X>=1;B=1;Q>=0;A<=9;;B<=0")).isEqualTo(
            listOf(
                CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 2),
                CommandStartLine(StartCardKind.Buster, StartDirection.AtMost, 0),
            ),
        )
    }

    @Test
    fun `legacy fields become at least lines`() {
        assertThat(CommandStartLines.fromLegacy(2, 1, 0, 0)).isEqualTo(CommandStartLines.parse("Any>=2;B>=1"))
        assertThat(CommandStartLines.fromLegacy(0, 0, 0, 0)).isEqualTo(emptyList())
    }

    @Test
    fun `a range of one colour matches inside the range only`() {
        val range = condition("B>=1;B<=2")
        assertTrue(range.matches(CardColourCounts(buster = 1), 1))
        assertTrue(range.matches(CardColourCounts(buster = 2), 2))
        assertFalse(range.matches(CardColourCounts(buster = 3), 3))
        assertFalse(range.matches(CardColourCounts(buster = 0), 0))
    }

    @Test
    fun `at most is met by the counted cards alone`() {
        val none = condition("Q<=0")
        assertTrue(none.matches(CardColourCounts(), 0))
        assertFalse(none.matches(CardColourCounts(quick = 1), 1))
        assertTrue(condition("Q<=1").matches(CardColourCounts(quick = 1), 1))
        assertFalse(condition("Q<=1").matches(CardColourCounts(quick = 2), 2))
    }

    @Test
    fun `empty lines mean any one card`() {
        val empty = condition("")
        assertTrue(empty.matches(CardColourCounts(buster = 1), 1))
        assertFalse(empty.matches(CardColourCounts(), 0))
    }

    @Test
    fun `or accepts one satisfied line and and needs all`() {
        val or = condition("B>=2;Q>=2", CommandStartCombineMode.Or)
        assertTrue(or.matches(CardColourCounts(quick = 2), 2))
        assertFalse(or.matches(CardColourCounts(buster = 1, quick = 1), 2))
        val and = condition("B>=2;Q>=2")
        assertFalse(and.matches(CardColourCounts(quick = 2), 2))
        assertTrue(and.matches(CardColourCounts(buster = 2, quick = 2), 4))
    }

    @Test
    fun `overlapping lines of the same kind and direction evaluate each line on its own`() {
        val lines = "Any>=2;Any>=1"
        val and = condition(lines, CommandStartCombineMode.And)
        val or = condition(lines, CommandStartCombineMode.Or)
        assertFalse(and.matches(CardColourCounts(buster = 1), 1))
        assertTrue(or.matches(CardColourCounts(buster = 1), 1))
        assertTrue(and.matches(CardColourCounts(buster = 2), 2))
        assertTrue(or.matches(CardColourCounts(buster = 2), 2))
        assertFalse(or.matches(CardColourCounts(), 0))
    }

    @Test
    fun `duplicate lines survive parse and serialize in order`() {
        val lines = listOf(
            CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 2),
            CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 1),
            CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 2),
        )
        assertThat(CommandStartLines.parse(CommandStartLines.serialize(lines))).isEqualTo(lines)
    }
}
