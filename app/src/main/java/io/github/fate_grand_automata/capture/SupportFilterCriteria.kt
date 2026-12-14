package io.github.fate_grand_automata.capture

import android.content.Context
import io.github.fate_grand_automata.prefs.core.SupportPrefsCore
import io.github.fate_grand_automata.scripts.capture.DisplayedAscension
import io.github.fate_grand_automata.scripts.capture.SupportListCriteria
import io.github.fate_grand_automata.scripts.capture.SupportListFilter
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.util.chaldea.BuiltinSupportIds
import io.github.fate_grand_automata.util.portraits.ServantPortraitFolder
import io.github.fate_grand_automata.util.portraits.SupportCatalogKind
import io.github.fate_grand_automata.util.portraits.SupportImageCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import java.io.File

data class SupportListRow(val id: Long, val number: Int, val name: String, val className: String? = null)

// #685
class SupportIdLookup(
    private val builtinServants: Map<String, Long> = emptyMap(),
    private val builtinCes: Map<String, Long> = emptyMap(),
    private val servantRows: Map<String?, List<SupportListRow>> = emptyMap(),
    private val ceRows: Map<String?, List<SupportListRow>> = emptyMap(),
) {
    private val servantNumbers = servantRows.mapValues { (_, rows) -> rows.associate { it.number to it.id } }
    private val ceNumbers = ceRows.mapValues { (_, rows) -> rows.associate { it.number to it.id } }

    val servantClassIds: Map<Long, Int> = servantRows.values.flatten()
        .mapNotNull { row -> row.className?.let(::classIdOf)?.let { row.id to it } }.toMap()

    fun servantId(entry: String): Long? = idOf(entry, builtinServants, servantNumbers)

    fun ceId(entry: String): Long? = idOf(ServantPortraitFolder.displayName(entry), builtinCes, ceNumbers, entry)

    private fun idOf(
        name: String,
        builtins: Map<
            String,
            Long,
            >,
        numbers: Map<
            String?,
            Map<
                Int,
                Long,
                >,
            >,
        original: String = name,
    ): Long? {
        ID_ENTRY.matchEntire(original)?.let { return it.groupValues[1].toLongOrNull() }
        builtins[original]?.let { return it }
        val number = ServantPortraitFolder.number(name) ?: return null
        return numbers[ServantPortraitFolder.region(name)]?.get(number)
    }

    fun servantEntry(id: Long): String = entryOf(id, builtinServants, servantRows)

    fun ceEntry(id: Long): String = entryOf(id, builtinCes, ceRows)

    private fun entryOf(id: Long, builtins: Map<String, Long>, rows: Map<String?, List<SupportListRow>>): String {
        builtins.entries.firstOrNull { it.value == id }?.let { return it.key }
        for (region in listOf(null, "KR")) {
            rows[region]?.firstOrNull { it.id == id }?.let {
                return ServantPortraitFolder.name(it.number, it.name, region)
            }
        }
        return idEntry(id)
    }

    companion object {
        private val ID_ENTRY = Regex("#([1-9][0-9]{0,17})")

        fun idEntry(id: Long) = "#$id"

        private val CLASS_IDS = mapOf(
            "saber" to 1, "archer" to 2, "lancer" to 3, "rider" to 4, "caster" to 5, "assassin" to 6, "berserker" to 7,
            "shielder" to 8, "ruler" to 9, "alterEgo" to 10, "avenger" to 11, "moonCancer" to 23, "foreigner" to 25,
            "pretender" to 28, "beast" to 33, "beastEresh" to 38, "unBeastOlgaMarie" to 40,
        )

        fun classIdOf(className: String): Int? = CLASS_IDS[className]

        private val SERVANT_TYPES = setOf("normal", "heroine")
        private const val CE_TYPE = "servantEquip"

        fun load(context: Context): SupportIdLookup = load(
            builtinJson = runCatching {
                context.assets.open("Support/builtin-ids.json").bufferedReader().use { it.readText() }
            }.getOrNull(),
            names = GameNames(File(context.filesDir, "capture/names")),
            catalogs = File(context.cacheDir, "support-catalogs"),
        )

        internal fun load(builtinJson: String?, names: GameNames, catalogs: File): SupportIdLookup {
            val builtins = builtinJson?.let { runCatching { BuiltinSupportIds.parse(it) }.getOrNull() }.orEmpty()
            fun builtin(kind: String) =
                builtins.filter { it.kind == kind && it.id != null }.associate { it.folder to it.id!!.toLong() }

            fun catalog(region: String, kind: SupportCatalogKind): List<SupportListRow> = runCatching {
                val file = File(catalogs, "$region-${kind.endpoint}.json")
                if (!file.isFile) return@runCatching emptyList()
                SupportImageCatalog.parse(file.readText(), kind).map {
                    SupportListRow(it.id.toLong(), it.number, it.originalName.ifBlank { it.name }, it.className)
                }
            }.getOrDefault(emptyList())

            fun captured(list: String, server: String, types: Set<String>): List<SupportListRow> =
                names.cachedRows(list, server).values.mapNotNull { row ->
                    val number =
                        row.collectionNo?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return@mapNotNull null
                    if (row.type !in types) return@mapNotNull null
                    SupportListRow(row.id, number, row.name.orEmpty().ifBlank { "#${row.id}" }, row.className)
                }

            fun merged(vararg sources: List<SupportListRow>): List<SupportListRow> =
                sources.toList().flatten().distinctBy { it.number }

            return SupportIdLookup(
                builtinServants = builtin("servant"),
                builtinCes = builtin("ce"),
                servantRows = mapOf(
                    null to merged(
                        catalog("JP", SupportCatalogKind.Servant),
                        captured("basic_servant", "JP", SERVANT_TYPES),
                    ),
                    "KR" to merged(
                        catalog("KR", SupportCatalogKind.Servant),
                        captured("basic_servant", "KR", SERVANT_TYPES),
                    ),
                    "NA" to catalog("NA", SupportCatalogKind.Servant),
                ),
                ceRows = mapOf(
                    null to merged(catalog("JP", SupportCatalogKind.CE), captured("basic_equip", "JP", setOf(CE_TYPE))),
                    "KR" to merged(catalog("KR", SupportCatalogKind.CE), captured("basic_equip", "KR", setOf(CE_TYPE))),
                    "NA" to catalog("NA", SupportCatalogKind.CE),
                ),
            )
        }
    }
}

data class SupportFilterSettings(
    val servants: Set<String> = emptySet(),
    val ces: Set<String> = emptySet(),
    val mlb: Boolean = false,
    val maxAscended: Boolean = false,
    val displayedAscensions: Set<String> = emptySet(),
    val skills: List<Boolean> = List(3) { false },
    val appendCheck: Boolean = false,
    val appends: List<Boolean> = List(5) { false },
    val npCheck: Boolean = false,
    val minimumNp: Int = 0,
    val score62: Boolean = false,
    val friendsOnly: Boolean = false,
    val grandServant: Boolean = false,
    val grandScore16: Boolean = false,
    val bondCeEffect: BondCEEffectEnum = BondCEEffectEnum.Ignore,
    val bothCeSlots: Boolean = false,
    val requiredCe: String = "",
    val grandBondTotalMin: Int = 0,
) {
    companion object {
        // #695
        fun of(core: SupportPrefsCore) = SupportFilterSettings(
            servants = core.preferredServants.get(),
            ces = core.preferredCEs.get(),
            mlb = core.mlb.get(),
            maxAscended = core.maxAscended.get(),
            displayedAscensions = core.displayedAscensions.get(),
            skills = listOf(core.skill1Max.get(), core.skill2Max.get(), core.skill3Max.get()),
            appendCheck = core.appendSkillCheck.get(),
            appends = core.appendSkillsMax.map { it.get() },
            npCheck = core.npLevelCheck.get(),
            minimumNp = core.minimumNpLevel.get(),
            score62 = core.score62Check.get(),
            friendsOnly = core.friendsOnly.get(),
            grandServant = core.grandServant.get(),
            grandScore16 = core.grandScore16Check.get(),
            bondCeEffect = core.bondCEEffect.get(),
            bothCeSlots = core.requireBothNormalAndRewardMatch.get(),
            requiredCe = core.requiredCE.get(),
            grandBondTotalMin = core.grandBondTotalMin.get(),
        )

        fun changes(core: SupportPrefsCore): Flow<Unit> = merge(
            core.preferredServants.asFlow(), core.preferredCEs.asFlow(), core.mlb.asFlow(),
            core.maxAscended.asFlow(),
            core.displayedAscensions.asFlow(),
            core.skill1Max.asFlow(),
            core.skill2Max.asFlow(),
            core.skill3Max.asFlow(),
            core.appendSkillCheck.asFlow(),
            *core.appendSkillsMax.map { it.asFlow() }.toTypedArray(),
            core.npLevelCheck.asFlow(),
            core.minimumNpLevel.asFlow(),
            core.score62Check.asFlow(),
            core.friendsOnly.asFlow(),
            core.grandServant.asFlow(), core.grandScore16Check.asFlow(), core.bondCEEffect.asFlow(),
            core.requireBothNormalAndRewardMatch.asFlow(), core.requiredCE.asFlow(),
            core.grandBondTotalMin.asFlow(),
        ).map { }.onStart { emit(Unit) }
    }
}

sealed interface SupportFilterBuild {
    data object Off : SupportFilterBuild

    data class Ready(val criteria: SupportListCriteria) : SupportFilterBuild

    // #685
    data class Unmapped(val servants: List<String>, val ces: List<String>) : SupportFilterBuild

    data object NoClassList : SupportFilterBuild

    // #685
    data class UnknownClass(val servants: List<String>) : SupportFilterBuild

    val applied: SupportListCriteria? get() = (this as? Ready)?.criteria?.takeIf { it.hasConditions }
}

private const val NO_CE_ID = -1L

// #704
fun buildSupportFilter(settings: SupportFilterSettings, lookup: SupportIdLookup): SupportFilterBuild {
    val servantIds = settings.servants.associateWith(lookup::servantId)
    val ceIds = settings.ces.associateWith(lookup::ceId)
    val unmappedServants = servantIds.filterValues { it == null }.keys.sorted()
    val unmappedCes = ceIds.filterValues { it == null }.keys.sorted()
    if (unmappedServants.isNotEmpty() || unmappedCes.isNotEmpty()) {
        return SupportFilterBuild.Unmapped(unmappedServants, unmappedCes)
    }
    val hasServants = servantIds.isNotEmpty()
    val grand = settings.grandServant
    val grandScore16 = grand && settings.grandScore16
    val grandBondTotalMin = if (grand) settings.grandBondTotalMin else 0
    val grandCes = grand && ceIds.isNotEmpty()
    val needsClass = settings.score62 || grandScore16 || grandBondTotalMin > 0
    if (needsClass && lookup.servantClassIds.isEmpty()) return SupportFilterBuild.NoClassList
    if (needsClass) {
        val unknown = servantIds.filterValues { id ->
            val classId = lookup.servantClassIds[id]
            classId == null || (grandScore16 && SupportListFilter.grandBoardOf(classId) == null)
        }.keys.sorted()
        if (unknown.isNotEmpty()) return SupportFilterBuild.UnknownClass(unknown)
    }
    val ascensions = HashMap<Long, MutableSet<Int>>()
    for (stored in settings.displayedAscensions) {
        val (token, servant) = DisplayedAscension.parse(stored) ?: continue
        val id = servantIds[servant] ?: continue
        val shown = DisplayedAscension.battleLook(token) ?: continue
        ascensions.getOrPut(id) { mutableSetOf() } += shown
    }
    val ces = ceIds.values.filterNotNull().toSet()
    val requiredCeId = if (
        grandCes && settings.bothCeSlots && settings.requiredCe.isNotBlank() && settings.ces.size >= 2
    ) {
        if (settings.requiredCe in settings.ces) {
            ceIds.getValue(settings.requiredCe)
        } else {
            NO_CE_ID
        }
    } else {
        null
    }
    return SupportFilterBuild.Ready(
        SupportListCriteria(
            servantIds = servantIds.values.filterNotNull().toSet(),
            ceIds = ces,
            ceMlb = settings.mlb && ces.isNotEmpty(),
            maxAscended = settings.maxAscended && hasServants,
            displayedAscensions = ascensions,
            skillsMax = if (hasServants) settings.skills else List(3) { false },
            appendsMax = if (hasServants && settings.appendCheck) settings.appends else List(5) { false },
            minimumNpLevel = if (settings.npCheck && settings.minimumNp > 1) settings.minimumNp else 0,
            classScore62 = settings.score62,
            servantClassIds = if (needsClass) lookup.servantClassIds else emptyMap(),
            friendsOnly = settings.friendsOnly,
            grandServant = grand,
            grandScore16 = grandScore16,
            bondCeEffect = if (grandCes) settings.bondCeEffect else BondCEEffectEnum.Ignore,
            bothCeSlots = grandCes && settings.bothCeSlots,
            requiredCeId = requiredCeId,
            grandBondTotalMin = grandBondTotalMin,
        ),
    )
}
