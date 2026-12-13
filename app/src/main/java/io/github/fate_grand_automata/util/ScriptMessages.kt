package io.github.fate_grand_automata.util

import android.app.Service
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dagger.hilt.android.scopes.ServiceScoped
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.runner.ScriptRunnerNotification
import io.github.fate_grand_automata.scripts.IScriptMessages
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.ScriptNotify
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.DurationUnit

/** Fixed logcat tag of the FP auto-sell run: `adb logcat -s FpSell`. */
const val FP_SELL_TAG = "FpSell"

/** Fixed logcat tag of the weekly mission route: `adb logcat -s WeeklyRoute`. */
const val WEEKLY_ROUTE_TAG = "WeeklyRoute"

/** Fixed logcat tag of the skill / append level run: `adb logcat -s SkillLevel`. */
const val SKILL_LEVEL_TAG = "SkillLevel"

const val BOND_TAG = "Bond"

/** Fixed logcat tag of the gift box run: `adb logcat -s GiftBox`. */
const val GIFT_BOX_TAG = "GiftBox"

/** Logcat tag of the command card to servant grouping, INFO in beta only and WARN in every build: `adb logcat -s FaceCards`. */
const val FACE_CARDS_TAG = "FaceCards"
const val SUPPORT_CE_TAG = "FGA.SupportCe"

/** The support score and NP level condition lines, INFO in every build ([isFgaLoggable]); unknown rows carry their reason (issue #811). */
const val SUPPORT_SCORE_TAG = "FGA.SupportScore"

/** The NP level condition line; shares [SUPPORT_SCORE_TAG] so its reason reaches beta and release logs. */
internal fun logSupportNpLevel(item: ScriptLog.SupportNpLevel) = Timber.tag(SUPPORT_SCORE_TAG).i(
    "Support NP: %s, minimum: %d, matched: %s%s",
    item.detected ?: "unreadable", item.required, item.matched,
    item.unknownReason?.let { ", unknown: $it" } ?: ""
)

@ServiceScoped
class ScriptMessages @Inject constructor(
    service: Service,
    private val notification: ScriptRunnerNotification,
    private val prefs: IPreferences
) : IScriptMessages {
    override val supportCeDiagnosticsEnabled = BuildConfig.BUILD_TYPE in setOf("beta", "deviceTest")
    private val context: Context = service

    private val handler by lazy {
        Handler(Looper.getMainLooper())
    }

    fun toast(message: String) {
        if (message.isNotBlank()) {
            handler.post {
                Toast
                    .makeText(context, message, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    fun notify(message: String) = notification.message(message)

    override fun log(item: ScriptLog) =
        when (item) {
            is ScriptLog.CaptureMode -> Timber.i("capture-mode enabled=%s", item.enabled)
            is ScriptLog.FaceCardCheck -> Timber.i(item.message)
            is ScriptLog.ShuffleUntil -> Timber.tag("HakunoShuffle").i(item.message)
            is ScriptLog.SupportCe -> {
                if (supportCeDiagnosticsEnabled) Timber.tag(SUPPORT_CE_TAG).i(item.message)
                Unit
            }
            is ScriptLog.FriendRequest -> Timber.i(
                "friend-request sent=%s fallbackReject=%s", item.sent, item.fallbackReject
            )
            is ScriptLog.Bond -> {
                if (BuildConfig.BUILD_TYPE in setOf("beta", "deviceTest")) Timber.tag(BOND_TAG).i(item.message)
                Unit
            }
            is ScriptLog.FpSell -> Timber.tag(FP_SELL_TAG).i(item.message)
            is ScriptLog.GiftBox -> Timber.tag(GIFT_BOX_TAG).i(item.message)
            is ScriptLog.SkillLevel -> Timber.tag(SKILL_LEVEL_TAG).i(item.message)
            is ScriptLog.WeeklyRoute -> Timber.tag(WEEKLY_ROUTE_TAG).i(item.message)
            is ScriptLog.FpSellSelection -> Timber.i(fpSellSummary(context, item.summary))
            ScriptLog.DefaultSupportBounds -> {
                Timber.d("Default Region being returned")
            }

            is ScriptLog.CurrentParty -> {
                Timber.d("Current Party: ${item.party}")
            }

            is ScriptLog.MaxSkills -> {
                Timber.d(
                    // Detected skill levels as string for debugging
                    item.isSkillMaxed
                        .zip(item.needMaxedSkills)
                        .joinToString("/") { (success, shouldBeMaxed) ->
                            when {
                                !shouldBeMaxed -> "x"
                                success -> "10"
                                else -> "f"
                            }
                        }
                )
            }
            is ScriptLog.MaxAppendSkills -> Timber.d("Append skills: %s", item.required.zip(item.detected)
                .joinToString("/") { (required, detected) -> if (!required) "x" else if (detected) "10" else "f" })
            is ScriptLog.SupportScoreConditions -> Timber.tag(SUPPORT_SCORE_TAG).i(
                "Support Class/Grand: %s/%s, required: %s/%s, display: %s, matched: %s%s",
                item.classScore ?: "unknown", item.grandScore ?: "unknown",
                item.checkClass, item.checkGrand, item.display, item.matched,
                item.unknownReason?.let { ", unknown: $it" } ?: ""
            )
            is ScriptLog.SupportNpLevel -> logSupportNpLevel(item)
            is ScriptLog.SupportNoblePhantasm -> Timber.tag("FGA.SupportNp").i(
                "NP name best score: %s, matched: %s", item.bestScore ?: "none", item.matched
            )
            is ScriptLog.GrandScoreIgnored -> Timber.tag(SUPPORT_SCORE_TAG).i(
                "Grand score is not shown on %s servers, so the +16 condition is ignored", item.server
            )

            ScriptLog.DefaultMasterOffset -> {
                Timber.d("Defaulting master offset")
            }

            is ScriptLog.ClickingNPs -> {
                Timber.d("Clicking NP(s): ${item.nps}")
            }

            is ScriptLog.DirectCardsFallback -> Timber.tag("FGA.DirectCards").i(
                "Fallback %s -> %s", item.requested, item.cards
            )

            is ScriptLog.ClickingCards -> {
                Timber.d("Clicking cards: ${item.cards}")
            }

            is ScriptLog.NPsGroupedByFaceCards -> {
                Timber.d("NPs grouped with Face-cards: ${item.groups}")
            }

            is ScriptLog.SupportFaceCardGroup -> {
                Timber.d("Support group: ${item.group}")
            }

            is ScriptLog.FaceCardGroups -> {
                Timber.d("Face-card groups: ${item.groups}")
            }

            is ScriptLog.ServantEnteredSlot -> {
                Timber.d("Servant: ${item.servant} in Slot: ${item.slot}")
            }

            is ScriptLog.SupportFaceDecision -> {
                val score = item.bestOwnedScore?.let { "%.2f".format(it) } ?: "n/a"
                val all = item.ownedScores.joinToString { (servant, s) -> "$servant=%.2f".format(s) }
                if (item.usable) {
                    Timber.tag(FACE_CARDS_TAG).i(
                        "Support face of ${item.support} differs from every owned servant (best $score; $all): used for cards without the SUPPORT tag"
                    )
                } else {
                    Timber.tag(FACE_CARDS_TAG).i(
                        "Support face of ${item.support} matches owned ${item.sameFaceServant} ($score; $all): SUPPORT tag only"
                    )
                }
            }

            is ScriptLog.CardDecision -> {
                val read = item.cards.joinToString(" ") { c ->
                    val affinity = if (c.affinity.name == "Normal") "" else "/${c.affinity}"
                    val stun = if (c.isStunned) "/stun" else ""
                    "${c.card}=${c.servant}:${c.type}$affinity$stun"
                }
                val mode = item.style + if (item.servantPriority) "+servantPriority" else ""
                val direct = item.direct?.let { " direct=$it" } ?: ""
                // Only entries with Chain Priority on get this field; the line stays as before otherwise (#654).
                val chain = item.chain?.let { c ->
                    val nps = c.npTypes.entries.joinToString(",") { (slot, type) -> "${slot.position}:$type" }
                    " chain=${c.formed ?: "none"} order=${c.order.joinToString(">")} npTypes=[$nps]"
                } ?: ""
                Timber.tag(FACE_CARDS_TAG).i(
                    "wave ${item.stage + 1} turn ${item.turn} (command ${item.commandStage + 1}/${item.commandTurn}) " +
                        "profile ${item.profile + 1} entry ${item.entry + 1} $mode | cards $read | sorted ${item.sorted.joinToString(",")} | picked ${item.picked.joinToString(",")}$direct$chain"
                )
            }

            is ScriptLog.NpCardTypeReading -> {
                val scores = item.scores.entries.joinToString(" ") { (type, score) -> "$type=%.2f".format(score) }
                val turns = if (item.turnsText != null) {
                    " turnsText='${item.turnsText}' turns=${item.turns ?: "none"}" +
                        (item.turnsUnknownReason?.let { " unknown: $it" } ?: "")
                } else ""
                // Warning level when nothing matched, so it also shows up in release builds, as upstream.
                val needs = "%.2f".format(item.minSimilarity)
                val line =
                    "NP type ${item.servant} (${item.reason}): ${item.type ?: "none"} | $scores | needs $needs$turns"
                if (item.type == null) Timber.tag(FACE_CARDS_TAG).w(line) else Timber.tag(FACE_CARDS_TAG).i(line)
            }

            is ScriptLog.FaceCardReadings -> {
                fun fmt(s: Double?) = s?.let { "%.2f".format(it) } ?: "<0.30"
                val lines = item.readings.joinToString(" | ") { r ->
                    val tag = if (item.support != null) " tag=${fmt(r.tagScore)}" else ""
                    val faces = r.faceScores.entries.joinToString(",") { (servant, s) ->
                        "$servant=${fmt(s.takeIf { it > 0.0 })}"
                    }
                    "${r.card}:$tag face[$faces] -> ${r.servant ?: "none"}"
                }
                Timber.tag(FACE_CARDS_TAG).i("support=${item.support ?: "none"} $lines")
            }

            is ScriptLog.CardsBelongToServant -> {
                val supportText = if (item.isSupport) "Support " else ""
                Timber.d("${item.cards} belong to ${supportText}${item.servant}")
            }
        }

    override fun notify(action: ScriptNotify) =
        when (action) {
            ScriptNotify.CEDropped -> notify(context.getString(R.string.ce_dropped))
            ScriptNotify.CEGet -> notify(context.getString(R.string.ce_get))
            is ScriptNotify.FailedToDetermineCards -> {
                var msg = context.getString(R.string.failed_to_determine_card, action.cards)
                if (action.unknownCardTypes) {
                    msg += "\n" + context.getString(R.string.unknown_card_type)
                }
                if (action.unknownServants) {
                    msg += "\n" + context.getString(R.string.unknown_servant_card)
                }

                toast(msg)

                Timber.d(msg)
            }

            is ScriptNotify.SupportListUpdatingIn -> {
                toast(
                    context.getString(R.string.support_list_updated_in, action.time.toString(DurationUnit.SECONDS, 0))
                )
            }

            ScriptNotify.GrandScoreNotSupported -> {
                toast(context.getString(R.string.grand_score_not_supported))
            }

            is ScriptNotify.WaitForAPRegen -> {
                toast(
                    context.getString(R.string.wait_ap_regen_toast_message, action.minutes)
                )
            }

            is ScriptNotify.BetweenRuns -> {
                val msg = makeRefillAndRunsMessage(
                    timesRefilled = action.refills,
                    timesRan = action.runs,
                    ceDropCount = action.ceDrops
                )

                toast(msg)
            }
            is ScriptNotify.BondLevelUp -> {
                notify(
                    context.getString(R.string.bond_level_up)
                )
            }
            is ScriptNotify.CommandStartWaiting -> notification.status(
                context.getString(
                    R.string.command_start_waiting_colours,
                    action.servant,
                    action.count,
                    requiredText(action.required),
                    action.colours.toString()
                )
                    .also { Timber.i(it) }
            )
            is ScriptNotify.CommandStartWaitingBoth -> notification.status(
                context.getString(
                    R.string.command_start_waiting_both_colours,
                    action.firstServant, action.firstCount, requiredText(action.firstRequired),
                    action.secondServant, action.secondCount, requiredText(action.secondRequired),
                    action.firstColours.toString(), action.secondColours.toString()
                ).also { Timber.i(it) }
            )
            is ScriptNotify.CommandStartWaitingMany -> notification.status(
                context.getString(
                    R.string.command_start_waiting_many,
                    action.targets.joinToString(" · ") {
                        context.getString(
                            R.string.command_start_waiting_many_item,
                            it.servant, it.count, requiredText(it.required), it.colours.toString()
                        )
                    }
                ).also { Timber.i(it) }
            )
            is ScriptNotify.CommandStarted -> notification.status(
                context.getString(
                    R.string.command_started_profile_colours,
                    action.profileIndex + 1,
                    action.stage,
                    action.turn,
                    action.colours.toString()
                )
                    .also { Timber.i(it) }
            )
            is ScriptNotify.CommandStartSkipped -> {
                val msg = context.getString(R.string.command_start_skipped, action.waitingTurns)
                Timber.i(msg)
                notification.status(msg)
            }
        }

    private fun makeRefillAndRunsMessage(
        timesRan: Int,
        timesRefilled: Int,
        ceDropCount: Int
    ) = buildString {
        val perServerConfigPref = prefs.selectedServerConfigPref

        if (perServerConfigPref.shouldLimitRuns && perServerConfigPref.limitRuns > 0) {
            appendLine(
                context.getString(R.string.times_ran_out_of, timesRan, perServerConfigPref.limitRuns)
            )
        }

        if (ceDropCount > 0) {
            appendLine(
                context.getString(R.string.ces_dropped, ceDropCount)
            )
        }

        if (perServerConfigPref.resources.isNotEmpty()) {
            val refillRepetitions = perServerConfigPref.currentAppleCount
            if (refillRepetitions > 0) {
                appendLine(
                    context.getString(R.string.refills_used_out_of, timesRefilled, refillRepetitions)
                )
            }
        }
    }.trimEnd()

    private fun requiredText(required: Int) = if (required > 0) required.toString() else "-"
}
