package io.github.fate_grand_automata.scripts
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.AtlasWeekly
import io.github.fate_grand_automata.scripts.weekly.CappedWave
import io.github.fate_grand_automata.scripts.weekly.FieldAi
import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScriptedBattleTest {
    private fun base(id: Int, warId: Int) = RouteQuest(id, warId, 0, "", "", "q$id", 0, "event", "close")

    private fun phase(id: Int, warId: Int, n: Int, fieldAi: ((Int) -> FieldEnd)?) = AtlasWeekly.phase(
        base(id, warId),
        WalkFixtures.text("quest-jp-$id-$n.json"),
        checkConsume = false,
        fieldAi = fieldAi,
    )

    private fun anyTrait(q: RouteQuest) = EventFixtures.mission(
        1,
        1,
        MissionKind.EnemyTraitAny,
        q.enemies.flatMap { it.traits }.toSet() + q.cappedWaves.flatMap { w -> w.enemies.flatMap { it.traits } },
    ).route

    @Test fun `endurance battle counts no kills`() {
        val without = phase(94097602, 9169, 3, null)
        assertEquals(100, without.enemies.size)
        assertFalse(without.scriptedBattle)
        val with = phase(94097602, 9169, 3, WalkFixtures::fieldAi)
        assertEquals(0, with.enemies.size)
        assertTrue(with.scriptedBattle)
        assertTrue(with.cappedWaves.isEmpty())
        assertEquals(0, anyTrait(without).contribution(with))
        val section = WalkFixtures.input80476.story.first { it.quest.id == 94097602 }.enemies!!
        val shadow = WalkFixtures.input80476.missions.missions.first { it.detailId == 80476001 }
        assertEquals(14, shadow.route.contribution(section))
        assertTrue(section.scriptedBattle)
    }

    @Test fun `rest-count battle counts the kills to the end`() {
        val q = phase(94143705, 9192, 2, WalkFixtures::fieldAi)
        val wave = q.cappedWaves.single()
        assertEquals(30, wave.enemies.size)
        assertEquals(11, wave.kills)
        assertTrue(q.scriptedBattle)
        val route = anyTrait(q)
        assertEquals(11 + q.enemies.count { e -> e.traits.any { it in route.ids } }, route.contribution(q))
    }

    @Test fun `rest-count battle counts only the guaranteed trait kills`() {
        val enemies = List(30) { RouteEnemy(it, 1, setOf(if (it < 10) 7 else 8)) }
        val q = base(1, 1).copy(cappedWaves = listOf(CappedWave(enemies, 11)))
        assertEquals(0, EventFixtures.mission(1, 1, MissionKind.EnemyTraitAny, setOf(7)).route.contribution(q))
        assertEquals(1, EventFixtures.mission(1, 1, MissionKind.EnemyTraitAny, setOf(8)).route.contribution(q))
        val many = List(30) { RouteEnemy(it, 1, setOf(if (it < 25) 7 else 8)) }
        val positive = base(1, 1).copy(cappedWaves = listOf(CappedWave(many, 11)))
        assertEquals(6, EventFixtures.mission(1, 1, MissionKind.EnemyTraitAny, setOf(7)).route.contribution(positive))
        assertEquals(
            0,
            EventFixtures.mission(
                1,
                1,
                MissionKind.EnemyTraitAny,
                setOf(7),
            ).route.contribution(positive.copy(cappedWaves = listOf(CappedWave(many, 0)))),
        )
        assertEquals(
            25,
            EventFixtures.mission(
                1,
                1,
                MissionKind.EnemyTraitAny,
                setOf(7),
            ).route.contribution(positive.copy(cappedWaves = listOf(CappedWave(many, 30)))),
        )
    }

    @Test fun `unknown battle end counts no kills and notes it`() {
        val q = phase(94143708, 9192, 1, WalkFixtures::fieldAi)
        assertEquals(emptyList(), q.enemies)
        assertTrue(q.cappedWaves.isEmpty())
        assertTrue(q.scriptedBattle)
        assertEquals(setOf("checkPtIndividuality"), q.unknownBattleEnds)
        for (mode in WalkthroughMode.values()) {
            val steps = Walkthrough.chart(WalkFixtures.input80534, mode, WalkFixtures.fresh(WalkFixtures.input80534))
            val step = steps.filterIsInstance<WalkthroughStep.StoryClear>().first { s ->
                s.quests.any {
                    it.id ==
                        94143708
                }
            }
            assertTrue(StepNote.ScriptedBattle in step.notes)
            assertTrue(StepNote.CheckCondition("battleEnd:checkPtIndividuality") in step.notes)
        }
    }

    @Test fun `missing field AI counts no kills`() {
        val q = phase(94097602, 9169, 3, { FieldEnd.Missing })
        assertEquals(0, q.enemies.size)
        assertTrue(q.cappedWaves.isEmpty())
        assertFalse(q.scriptedBattle)
        assertTrue(q.enemyDataAvailable)
    }

    @Test fun `a story step with an endurance battle carries the note`() {
        for (mode in WalkthroughMode.values()) {
            val steps = Walkthrough.chart(WalkFixtures.input80476, mode, WalkFixtures.fresh(WalkFixtures.input80476))
            val step = steps.filterIsInstance<WalkthroughStep.StoryClear>().first { s ->
                s.quests.any {
                    it.id ==
                        94097602
                }
            }
            assertTrue(StepNote.ScriptedBattle in step.notes)
        }
    }

    @Test fun `field AI parsing follows the battle end entries`() {
        assertEquals(FieldEnd.Turns, FieldAi.parse(WalkFixtures.text("ai/field-94082736.json")))
        assertEquals(FieldEnd.RestLower(20), FieldAi.parse(WalkFixtures.text("ai/field-94063820.json")))
        assertEquals(
            FieldEnd.Unknown("checkPtIndividuality"),
            FieldAi.parse(WalkFixtures.text("ai/field-94063830.json")),
        )
        assertEquals(
            FieldEnd.Unknown("checkPtAllIndividuality"),
            FieldAi.parse(WalkFixtures.text("ai/field-94082996.json")),
        )
        assertEquals(FieldEnd.None, FieldAi.parse(WalkFixtures.text("ai/field-94082741.json")))
        assertEquals(FieldEnd.Missing, FieldAi.parse("not json"))
        assertEquals(listOf(94082736, 94082741), FieldAi.stageIds(WalkFixtures.text("quest-jp-94097602-3.json")))
    }
}
