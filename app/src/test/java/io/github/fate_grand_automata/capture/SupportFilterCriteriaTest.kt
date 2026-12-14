package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.SupportListCriteria
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportFilterCriteriaTest {
    @get:Rule val temp = TemporaryFolder()

    private val builtin = """[
        {"kind":"servant","folder":"Arcueid","id":2300500,"number":351,"name":"a","region":null},
        {"kind":"ce","folder":"Black Grail.png","id":9400480,"number":48,"name":"b","region":null}
    ]"""

    private fun catalog(vararg rows: Triple<Long, Int, String>) = rows.joinToString(",", "[", "]") { (id, no, cls) ->
        """{"id":$id,"collectionNo":$no,"name":"Servant $no","type":"normal","className":"$cls","rarity":5}"""
    }

    private fun lookup(
        jpCatalog: String? = null,
        krCaptured: String? = null,
        jpEquips: String? = null,
    ): SupportIdLookup {
        val names = temp.newFolder()
        val catalogs = temp.newFolder()
        jpCatalog?.let { File(catalogs, "JP-servant.json").writeText(it) }
        jpEquips?.let { File(catalogs, "JP-equip.json").writeText(it) }
        krCaptured?.let { File(names, "basic_servant_details.json").writeText(it) }
        return SupportIdLookup.load(builtin, GameNames(names), catalogs)
    }

    private val full by lazy {
        lookup(
            jpCatalog = catalog(
                Triple(100100, 2, "saber"), Triple(900100, 900, "beastII"), Triple(110100, 110, "avenger"),
                Triple(230100, 230, "moonCancer"), Triple(100200, 102, "alterEgo"), Triple(250100, 250, "foreigner"),
                Triple(280100, 280, "pretender"), Triple(800100, 1, "shielder"), Triple(910100, 91, "ruler"),
                Triple(
                    330100,
                    330,
                    "beast",
                ),
                Triple(380100, 380, "beastEresh"), Triple(400100, 400, "unBeastOlgaMarie"),
            ),
            krCaptured = """[{"id":200200,"type":"normal","className":"archer","collectionNo":7,"name":"k"}]""",
            jpEquips =
            """[{"id":9300100,"collectionNo":300,"name":"CE","type":"servantEquip","className":"","rarity":5}]""",
        )
    }

    @Test fun builtInFolderNumberedFolderAndIdEntryMapToIds() {
        assertEquals(2300500, full.servantId("Arcueid"))
        assertEquals(100100, full.servantId("No.2 Somebody"))
        assertEquals(200200, full.servantId("KR.No.7 x"))
        assertNull(full.servantId("No.7 x"))
        assertEquals(555, full.servantId("#555"))
        assertNull(full.servantId("My own image"))
        assertNull(full.servantId("NA.No.2 x"))
        assertEquals(9400480, full.ceId("Black Grail.png"))
        assertEquals(9300100, full.ceId("No.300 CE"))
        assertNull(full.ceId("Unknown.png"))
    }

    @Test fun classesComeFromTheServantListsForTheObservedClassesOnly() {
        assertEquals(
            mapOf(
                100100L to 1, 200200L to 2, 110100L to 11, 230100L to 23, 100200L to 10, 250100L to 25, 280100L to 28,
                800100L to 8, 910100L to 9, 330100L to 33, 380100L to 38, 400100L to 40,
            ),
            full.servantClassIds,
        )
        assertTrue(lookup().servantClassIds.isEmpty())
    }

    @Test fun migrationEntriesMapBackToTheSameId() {
        for (id in listOf(2300500L, 100100L, 200200L, 424242L)) assertEquals(id, full.servantId(full.servantEntry(id)))
        assertEquals("Arcueid", full.servantEntry(2300500))
        assertEquals("#424242", full.servantEntry(424242))
        assertEquals(9300100, full.ceId(full.ceEntry(9300100)))
    }

    private val on = SupportFilterSettings()

    @Test fun anUnmappableEntryStopsTheFilterAndNamesIt() {
        val build =
            buildSupportFilter(on.copy(servants = setOf("Arcueid", "My own image"), ces = setOf("Unknown.png")), full)
        assertEquals(SupportFilterBuild.Unmapped(listOf("My own image"), listOf("Unknown.png")), build)
        assertNull(build.applied)
    }

    @Test fun classScoreWithoutAServantListStopsTheFilter() {
        assertEquals(SupportFilterBuild.NoClassList, buildSupportFilter(on.copy(score62 = true), lookup()))
        val ready = buildSupportFilter(on.copy(score62 = true), full).applied!!
        assertTrue(ready.classScore62)
        assertEquals(full.servantClassIds, ready.servantClassIds)
    }

    @Test fun classScoreWithAChosenServantOfUnknownClassStopsTheFilterAndNamesIt() {
        val build = buildSupportFilter(on.copy(servants = setOf("No.2 a", "No.900 beast"), score62 = true), full)
        assertEquals(SupportFilterBuild.UnknownClass(listOf("No.900 beast")), build)
        assertNull(build.applied)
        assertEquals(
            setOf(100100L, 900100L),
            buildSupportFilter(on.copy(servants = setOf("No.2 a", "No.900 beast")), full).applied!!.servantIds,
        )
        val none = buildSupportFilter(on.copy(score62 = true), full).applied!!
        assertTrue(none.classScore62)
        assertTrue(none.servantIds.isEmpty())
        assertEquals(full.servantClassIds, none.servantClassIds)
    }

    @Test fun aLoneLegacyFinalBecomesStageThree() {
        val build =
            buildSupportFilter(on.copy(servants = setOf("No.2 a"), displayedAscensions = setOf("s4|No.2 a")), full)
        assertEquals(mapOf(100100L to setOf(3)), build.applied!!.displayedAscensions)
    }

    @Test fun everyConditionIsCarriedOver() {
        val build = buildSupportFilter(
            on.copy(
                servants = setOf("Arcueid", "No.2 a"), ces = setOf("Black Grail.png"), mlb = true, maxAscended = true,
                displayedAscensions =
                setOf("s1|Arcueid", "c2|Arcueid", "s4|No.2 a", "s3|No.2 a", "s2|Not chosen", "zz|Arcueid"),
                skills =
                listOf(true, false, true),
                appendCheck = true, appends = listOf(false, true, false, false, true),
                npCheck = true, minimumNp = 3, friendsOnly = true,
            ),
            full,
        )
        assertEquals(
            SupportListCriteria(
                servantIds = setOf(2300500, 100100), ceIds = setOf(9400480), ceMlb = true, maxAscended = true,
                displayedAscensions = mapOf(2300500L to setOf(1, 12), 100100L to setOf(3)),
                skillsMax = listOf(true, false, true), appendsMax = listOf(false, true, false, false, true),
                minimumNpLevel = 3, friendsOnly = true,
            ),
            build.applied,
        )
    }

    @Test fun conditionsTheScriptTiesToAPreferredServantNeedOne() {
        val build = buildSupportFilter(
            on.copy(
                maxAscended = true,
                skills = listOf(true, true, true),
                appendCheck = true,
                appends = List(5) { true },
                mlb = true,
            ),
            full,
        )
        assertNull(build.applied)
        assertEquals(SupportListCriteria(), (build as SupportFilterBuild.Ready).criteria)
    }

    @Test fun appendsNeedTheirSwitchAndNpNeedsALevelAboveOne() {
        val c = buildSupportFilter(
            on.copy(servants = setOf("Arcueid"), appends = List(5) { true }, npCheck = true, minimumNp = 1),
            full,
        ).applied!!
        assertEquals(List(5) { false }, c.appendsMax)
        assertEquals(0, c.minimumNpLevel)
    }

    private val grandAll = on.copy(
        servants = setOf("No.2 a"),
        ces = setOf("Black Grail.png"),
        grandServant = true,
        grandScore16 = true,
        bondCeEffect = BondCEEffectEnum.NP,
        bothCeSlots = true,
    )

    @Test fun theGrandConditionsAreCarriedOverWithAPreferredServantAndCe() {
        val c = buildSupportFilter(grandAll, full).applied!!
        assertTrue(c.grandServant)
        assertTrue(c.grandScore16)
        assertEquals(BondCEEffectEnum.NP, c.bondCeEffect)
        assertTrue(c.bothCeSlots)
        assertEquals(full.servantClassIds, c.servantClassIds)
        assertFalse(c.classScore62)
    }

    @Test fun theGrandConditionsApplyOnTheScriptsTerms() {
        val noServant = buildSupportFilter(grandAll.copy(servants = emptySet()), full).applied!!
        assertEquals(
            SupportListCriteria(
                ceIds =
                setOf(9400480),
                grandServant = true,
                grandScore16 = true,
                servantClassIds = full.servantClassIds,
                bondCeEffect = BondCEEffectEnum.NP,
                bothCeSlots = true,
            ),
            noServant,
        )
        val noCe = buildSupportFilter(grandAll.copy(ces = emptySet()), full).applied!!
        assertTrue(noCe.grandServant)
        assertTrue(noCe.grandScore16)
        assertEquals(BondCEEffectEnum.Ignore, noCe.bondCeEffect)
        assertFalse(noCe.bothCeSlots)
        val off = buildSupportFilter(grandAll.copy(grandServant = false), full).applied!!
        assertEquals(SupportListCriteria(servantIds = setOf(100100), ceIds = setOf(9400480)), off)
    }

    private val grandRequired = grandAll.copy(
        ces = setOf("Black Grail.png", "No.300 CE"),
        requiredCe = "Black Grail.png",
        bondCeEffect = BondCEEffectEnum.Ignore,
    )

    @Test fun aRequiredCeIsCarriedOverOnlyWhenTheConditionHolds() {
        assertEquals(9400480L, buildSupportFilter(grandRequired, full).applied!!.requiredCeId)
        assertNull(buildSupportFilter(grandRequired.copy(requiredCe = ""), full).applied!!.requiredCeId)
        assertNull(buildSupportFilter(grandRequired.copy(bothCeSlots = false), full).applied!!.requiredCeId)
        assertNull(buildSupportFilter(grandRequired.copy(grandServant = false), full).applied!!.requiredCeId)
        assertNull(buildSupportFilter(grandRequired.copy(ces = setOf("Black Grail.png")), full).applied!!.requiredCeId)
    }

    @Test fun aRequiredCeOutsideThePreferredCesCanNeverBeMet() {
        val c = buildSupportFilter(grandRequired.copy(requiredCe = "Unknown.png"), full).applied!!
        assertTrue(c.requiredCeId != null && c.requiredCeId !in c.ceIds)
    }

    @Test fun grandScoreStopsTheFilterOnAnUnknownClassLikeTheClassScore() {
        assertEquals(
            SupportFilterBuild.NoClassList,
            buildSupportFilter(grandAll.copy(servants = setOf("Arcueid")), lookup()),
        )
        val build = buildSupportFilter(grandAll.copy(servants = setOf("No.2 a", "No.900 beast")), full)
        assertEquals(SupportFilterBuild.UnknownClass(listOf("No.900 beast")), build)
        assertTrue(
            buildSupportFilter(
                grandAll.copy(servants = setOf("No.900 beast"), grandScore16 = false),
                full,
            ).applied!!.grandServant,
        )
    }

    @Test fun grandScoreWithoutAServantIsReadyOnTheFullClassMapAndStopsWithoutAClassList() {
        val onlyGrand = on.copy(grandServant = true, grandScore16 = true)
        val c = buildSupportFilter(onlyGrand, full).applied!!
        assertTrue(c.grandServant)
        assertTrue(c.grandScore16)
        assertTrue(c.servantIds.isEmpty())
        assertEquals(full.servantClassIds, c.servantClassIds)
        assertEquals(SupportFilterBuild.NoClassList, buildSupportFilter(onlyGrand, lookup()))
        val off = buildSupportFilter(onlyGrand.copy(grandServant = false), lookup())
        assertEquals(SupportListCriteria(), (off as SupportFilterBuild.Ready).criteria)
    }

    @Test fun theGrandBondTotalIsCarriedOverOnlyWithGrandServant() {
        val bond = on.copy(grandServant = true, grandBondTotalMin = 180)
        val c = buildSupportFilter(bond, full).applied!!
        assertEquals(180, c.grandBondTotalMin)
        assertTrue(c.grandServant)
        assertFalse(c.grandScore16)
        assertEquals(full.servantClassIds, c.servantClassIds)
        assertEquals(200, buildSupportFilter(bond.copy(grandBondTotalMin = 200), full).applied!!.grandBondTotalMin)
        val off = buildSupportFilter(bond.copy(grandServant = false), lookup())
        assertEquals(SupportListCriteria(), (off as SupportFilterBuild.Ready).criteria)
        val zero = buildSupportFilter(bond.copy(grandBondTotalMin = 0), lookup()) as SupportFilterBuild.Ready
        assertEquals(SupportListCriteria(grandServant = true), zero.criteria)
    }

    @Test fun theGrandBondTotalNeedsTheClassListAndAKnownClassForEachServant() {
        val bond = on.copy(grandServant = true, grandBondTotalMin = 180)
        assertEquals(SupportFilterBuild.NoClassList, buildSupportFilter(bond, lookup()))
        assertEquals(
            SupportFilterBuild.UnknownClass(listOf("No.900 beast")),
            buildSupportFilter(bond.copy(servants = setOf("No.2 a", "No.900 beast")), full),
        )
        val known = buildSupportFilter(bond.copy(servants = setOf("No.2 a", "No.91 ruler")), full).applied!!
        assertEquals(setOf(100100L, 910100L), known.servantIds)
        assertEquals(180, known.grandBondTotalMin)
    }
}
