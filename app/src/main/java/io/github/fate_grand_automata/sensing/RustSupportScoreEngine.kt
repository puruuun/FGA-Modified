package io.github.fate_grand_automata.sensing

import android.content.Context
import android.os.Looper
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineGiftCount
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.EngineGiftUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineNpTurns
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.supportSelection.EngineField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.lib_automata.Pattern
import timber.log.Timber
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The Rust support-score engine behind [SupportScoreEngine] (issue #568), for the variants that
 * carry the engine (BuildConfig.NATIVE_READER, see SupportScoreEngineBinding). Building it does
 * nothing: the library, the model copy and the load run on the first [unavailableReason],
 * [available] or [read] of a run, on the calling (script) thread, and [close] unloads at the end
 * of the run. Every failure on the way makes the engine unavailable for the
 * rest of the run; nothing is retried.
 *
 * An engine error in a read (an error reply, a malformed reply, a throw from the library) also
 * ends the engine for the run (issue #665): it is logged once, the model is unloaded at once and
 * the engine is unavailable with that reason, so later reads cut no crop and call no library: the
 * readers that need the engine (the support selection, the skill level-up, the weekly route; issue
 * #811) end the run, and the log reads (bond, NP change turns, the gift box count) answer unknown. No such error is specific to one crop: a crop
 * of a size its reader does not take is answered as unknown (`crop_size`) before Rust fetches its
 * pixels, and for an accepted size every step of a read (the pixel count, the preprocessing, the
 * model run, the decoding) either works for every crop or for none, so an error says the engine is
 * broken (a panic that dropped the model, a backend failure). A crop whose pattern has no gray
 * pixels is that crop's own problem and stays an engine error for that read only. The next run
 * builds a new engine and loads again.
 *
 * The same object is the run's [SupportNpLevelEngine]: [readNpLevel] reads the NP level digit on
 * the model this engine loaded (one Rust slot, one load, one close). It follows every rule above:
 * the first use of either read loads, an engine error in either ends the engine for both, and a
 * suffix whose pattern has no gray pixels is an engine error for that suffix only. It is the run's
 * [SkillLevelEngine] the same way: [readSkillLevel] reads the skill level crops on the same model,
 * under the same rules, its [NpTurnsEngine]: [readNpTurns] reads the NP type change banner's
 * remaining-turns digit, and its [BondEngine]: [readBond] reads the bond screen's gain columns and
 * level-up level, and its [WeeklyEngine]: [readWeekly] reads the weekly route's AP and the JP and
 * KR name and spot crops, and its [GiftCountEngine]: [readGiftCount] reads a gold ember stack's count in
 * the gift box, again under the same rules. The gift box count is always read by the engine's own model,
 * never by the Korean recogniser, and never loads or unloads it.
 *
 * State machine. [work] guards `state`; only a thread that holds it loads, reads or unloads.
 *
 *     NotLoaded --load ok--> Loaded --close--> Closed
 *     Loaded --engine error in a read (unload)--> Failed(why) --close--> Closed
 *     NotLoaded --load failed--> Failed(why) --close--> Closed
 *     NotLoaded --close--> Closed
 *     NotLoaded or Loaded --a load or read past its deadline (no unload)--> Failed(timed out) --close (no unload)--> Closed
 *
 * Deadlines (issue #673; owner, 2026-12-04). Each single read ([READ_LIMIT], 10 s) and each load of a model
 * ([LOAD_LIMIT], 30 s: `load` and `loadKorean`) has its own deadline; nothing counts time across calls, so a run that
 * reads all the time is never cut while each read answers. The slowest measured calls were 398 ms for a read and about
 * 1 s for a load (docs/qa/engine-call-deadline.md). A native call cannot be cancelled from Kotlin, and Rust holds its
 * engine lock while the call runs, so every later call of the engine (`unload` included) would wait on a call that
 * never returns. Therefore:
 * - **The thread.** Those nine calls run on one worker thread of this instance ([worker]: daemon, named
 *   `fga-engine-<n>`, created at the first load, ended at [close], after a deadline, or after a minute with no call),
 *   and the calling (script) thread waits for the answer up to the deadline. One thread is enough because [work]
 *   already lets one call run at a time, and a thread of the instance's own means a stuck call of an earlier run never
 *   holds up this run's calls in a queue. Everything else stays on the calling thread and under the same rules: [work],
 *   [closeRequested], [stopRequested], the main-thread check of a load (made on the calling thread; the worker is never
 *   the main thread), the model copy, `loadLibrary`, `isLoaded` (Rust answers busy without waiting) and both unloads.
 *   An unload gets no deadline: it runs only with this instance's own model loaded and none of its calls stuck, and a
 *   call of an earlier run that is stuck keeps the slot filled, so this instance never loaded and never unloads.
 * - **A deadline passes.** The instance is abandoned ([abandon]): the state becomes Failed with [timedOut]'s reason
 *   (the Korean recogniser too), and it never makes another native call, no `unload` in [close] or after an engine
 *   error included ([endAfterEngineError] returns at once), so [close] on the main thread returns at once. The read
 *   that timed out answers an engine error with that reason, which ends the run of a spending reader like any engine
 *   error (#665); a load that timed out ends like a failed load.
 * - **A late return.** If the stuck call returns later, its answer is dropped (the cancelled task keeps no result) and
 *   only a warning is logged; nothing is unloaded. A late read or load that worked leaves the slot loaded, so no other
 *   run can load into it meanwhile. But a late call can also leave the slot empty: a panic (Rust recovers its poisoned
 *   lock and drops the model) or a load that failed. Then a later run may already have loaded its own model into the
 *   slot, and an unload made on the late return would drop that run's model; Kotlin cannot tell the two cases apart
 *   without racing the next run. So the slot is left as the late call left it until the process ends, and the reason
 *   tells the user to restart FGA.
 * - **The next run in the same process.** While the call is stuck `isLoaded` answers busy, and after a late return
 *   that kept its model it answers loaded; either way the bounded slot wait below ends and that run is unavailable
 *   with [SLOT_BUSY_AFTER_TIMEOUT], which also asks for a restart because [abandonedCalls] says this process abandoned
 *   a call. Without such a call the wait still ends with plain [SLOT_BUSY]. A late return that emptied the slot lets
 *   the next run load as usual.
 * - **A stop during a call.** A stop takes effect after the call returns, as before: the caller keeps waiting for the
 *   call's own answer up to its deadline, since a healthy read can be slow (the slowest measured on a device took
 *   398 ms, on MuMu, and six of its reads took more than 200 ms) and cutting it would abandon a healthy engine. So a
 *   stop during a call that hangs takes effect at the deadline at the latest, and the run then ends as for an engine
 *   error (#665), with the engine's message and the restart hint, not as a silent stop. An interrupt of the waiting
 *   thread does not end the wait either; the flag is set again when the call has answered or timed out.
 *
 * [close] runs on the main thread (`startScript` releases the previous run's engines there, and
 * the service's `onDestroy`) or on `Dispatchers.Default` (`onScriptExit` after the script ends,
 * by a stop too, and the early exits inside the launched start), while a load copies 21 MB and a
 * read takes tens of milliseconds, so close must not wait for the lock. It sets
 * [closeRequested] and finishes the close only if the lock is free. Otherwise the thread holding
 * the lock finishes it: every holder checks the flag before it starts (and then never loads or
 * reads), the load checks it again just before `native.load`, and every holder tries the lock
 * again after it has released it. The flag is set before close tries the lock, so whichever of the
 * two gets the lock after the flag is set sees it, and the close is never lost. That one
 * after-release attempt is enough: finishing the close while still holding the lock would only
 * duplicate it. `finishClose` unloads only from Loaded and always ends in Closed, so the library's
 * unload runs at most once per instance.
 *
 * Two runs in a row. Rust keeps one engine slot per process, and because close does not wait, the
 * previous run's engine can still be loaded (its worker finishing a read before it unloads) when
 * the next run's first use loads. Rule: a load that finds the slot filled treats it as an earlier
 * run that is still unloading and waits on the script thread, polling `isLoaded` every
 * [SLOT_POLL_MS] ms, for at most [slotWait]; then it loads, or, if the slot is still filled, the
 * run is unavailable with [SLOT_BUSY]. Filled means `isLoaded` answers loaded or busy (another
 * call holds the Rust lock; Rust answers that without waiting, so one poll stays short), or `load`
 * answers [ScoreWire.ALREADY_LOADED_REPLY] because another run loaded in between. It never unloads
 * a model it did not load, because the filled slot may belong to a run that is still reading, and
 * one live run holds one loaded engine. Waiting is bounded because an engine whose close never
 * finishes must cost the next run its engine, not its script thread. A close, a stop
 * ([stopRequested]) or an interrupt during the wait ends it without a load, and a run already
 * stopped before its first use loads neither the library nor the model. The model copy and
 * `native.load` themselves cannot be cut short; they take up to about a second, and a stop that
 * arrives during them takes effect after them (for `native.load`, at its deadline at the latest).
 *
 * Errors: every Throwable from the library or the model copy (an `UnsatisfiedLinkError` from a
 * library that does not match this class included) becomes "unavailable" or "engine error" with
 * its text in the detail. A [VirtualMachineError] (out of memory, stack overflow, an internal VM
 * error) and [ThreadDeath] propagate, because the process cannot be trusted to go on after them.
 *
 * The Korean recogniser (issue #795). The KR weekly route's name and spot crops
 * ([WeeklyCrop.isKorean]) are read by a second model, packaged beside the first. It is loaded into
 * the loaded engine (`native.loadKorean`) at the first [unavailableReason] (with a kind) or
 * [readWeekly] of such a kind, from [prepareKoreanModel]'s checked copy, and unloaded
 * (`native.unloadKorean`) by [endRoute] when the route ends; `native.unload` (a close, an engine
 * error) drops it with the engine. Nothing else ever loads it, so a JP run, a run without a weekly
 * route and every other script never hold it. A Korean load that fails makes only the Korean kinds
 * unavailable, for the rest of the run, with the reason; every other read goes on. An engine error
 * in a Korean read ends the whole engine for the run like any other read's.
 *
 *     korean: NotLoaded --first Korean ask, load ok--> Loaded --endRoute--> NotLoaded
 *     korean: NotLoaded --load failed, a stop or a close--> Failed(why)
 *     korean: Loaded --unload of the engine (close, engine error)--> NotLoaded
 *     korean: Loaded --endRoute, unload error or throw--> NotLoaded, and the engine Failed for the run
 *     korean: any --a load or read past its deadline (the Korean load included)--> Failed(timed out), the engine too
 *
 * A Korean load past its deadline fails the whole engine, not only the Korean kinds: its call still holds Rust's
 * engine lock, so no other read could be made.
 *
 * A panic inside Rust's Korean load answers `ERR: panic: ...` (Failed here) and drops the whole
 * engine at the next call; the next read of any kind then gets "not loaded", an engine error that
 * ends the engine for the run, with the outcome above for every later read.
 *
 * [prepareModel] returns the model file to load, [prepareKoreanModel] the Korean one. [stopRequested]
 * tells whether the run was stopped
 * (the script component's `ExitManager.isExitRequested`, wired in ScriptsModule); it must answer at
 * once and never wait, so a paused run's stop still ends the wait. [isMainThread] exists for the
 * unit tests, which have no Android looper, [slotWait] for the test of an expiring wait, [readLimit] and [loadLimit]
 * for the tests of a deadline (the app keeps [READ_LIMIT] and [LOAD_LIMIT]), [abandonedCalls] so that a test does
 * not share the process's record, [workerKeepAlive] for the test of the worker's idle end (the app keeps
 * [WORKER_KEEP_ALIVE]), and [atDeadline] for the test of a call that answers between the timed-out wait and the cancel
 * (it gets the call's future; the app passes nothing).
 */
class RustSupportScoreEngine(
    private val native: ScoreNative,
    private val prepareModel: () -> File,
    private val isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
    private val slotWait: Duration = 3.seconds,
    private val stopRequested: () -> Boolean = { false },
    private val prepareKoreanModel: () -> File =
        { throw java.io.FileNotFoundException("no Korean model in this engine") },
    private val readLimit: Duration = READ_LIMIT,
    private val loadLimit: Duration = LOAD_LIMIT,
    private val abandonedCalls: AbandonedCalls = AbandonedCalls.process,
    private val workerKeepAlive: Duration = WORKER_KEEP_ALIVE,
    private val atDeadline: (java.util.concurrent.Future<*>) -> Unit = {},
) : SupportScoreEngine,
    SupportNpLevelEngine,
    SkillLevelEngine,
    NpTurnsEngine,
    BondEngine,
    WeeklyEngine,
    GiftCountEngine {
    private sealed interface State {
        data object NotLoaded : State
        data object Loaded : State
        data class Failed(val why: String) : State
        data object Closed : State
    }

    private sealed interface KoreanState {
        data object NotLoaded : KoreanState
        data object Loaded : KoreanState
        data class Failed(val why: String) : KoreanState
    }

    private val work = ReentrantLock()
    private var state: State = State.NotLoaded
    private var korean: KoreanState = KoreanState.NotLoaded

    @Volatile private var koreanLoadNanos: Long = -1

    /** The Korean recogniser's last successful load in this run, copy and check included; null before one. For reports. */
    val koreanLoadMillis: Long? get() = koreanLoadNanos.takeIf { it >= 0 }?.nanoseconds?.inWholeMilliseconds

    /** Whether the Korean recogniser is loaded now. For reports and tests; takes the lock unless a close was requested. */
    val koreanLoaded: Boolean get() = withWork(closed = { false }) { korean == KoreanState.Loaded }

    /** What went wrong in the last unload of the Korean recogniser ([endRoute]), null when nothing did. For reports. */
    @Volatile var koreanUnloadProblem: String? = null
        private set

    /** Why the Korean recogniser failed to load in this run, null when it did not fail; never loads it. For reports. */
    val koreanFailure: String? get() = withWork(closed = { null }) { (korean as? KoreanState.Failed)?.why }

    @Volatile private var closeRequested = false

    /** Set once a call passed its deadline; from then on this instance makes no native call. Guarded by [work]. */
    private var abandoned = false

    /** The worker of the native calls; created by the first one. Guarded by [work]. */
    private var worker: ThreadPoolExecutor? = null

    private val id = ids.incrementAndGet()

    @Volatile private var loadNanos: Long = -1

    override val loadTime: Duration?
        get() = loadNanos.takeIf { it >= 0 }?.nanoseconds

    /** The same as [loadTime], in milliseconds, for reports. */
    val loadMillis: Long? get() = loadTime?.inWholeMilliseconds

    override val unavailableReason: String?
        get() = withWork(closed = { CLOSED }) { ensureLoaded() }

    override fun unavailableReason(kind: WeeklyCrop): String? = withWork(closed = { CLOSED }) {
        ensureLoaded() ?: if (kind.isKorean) ensureKorean() else null
    }

    /**
     * Unloads a loaded Korean recogniser. An answer other than "dropped" is recorded in [koreanUnloadProblem]: "nothing
     * was loaded" means Rust had already dropped it, so the Kotlin side only follows; an error code or a throw leaves
     * the Rust side unknown, so the whole engine ends for the run, as after an engine error in a read, and nothing of
     * either model is kept or used again.
     */
    override fun endRoute() {
        withWork(closed = { }) {
            if (korean == KoreanState.Loaded) {
                val code = try {
                    native.unloadKorean()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    koreanUnloadProblem = "the Korean recogniser's unload threw ${describe(t)}"
                    null
                }
                korean = KoreanState.NotLoaded
                when (code) {
                    ScoreWire.CODE_YES -> Unit

                    ScoreWire.CODE_NO -> {
                        koreanUnloadProblem = "the Korean recogniser's unload found none loaded"
                        Timber.w("Rust Korean recogniser unload answered %d", code)
                    }

                    else -> {
                        if (code != null) koreanUnloadProblem = "the Korean recogniser's unload answered $code"
                        endAfterEngineError(koreanUnloadProblem)
                    }
                }
            }
        }
    }

    override fun read(field: Pattern): EngineScore {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineScore.unknown(EngineUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded()
            if (why != null) {
                EngineScore.unknown(EngineUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                // A close arrived during the load this call made; nothing is read after it.
                EngineScore.unknown(EngineUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    field.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineScore.unknown(EngineUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineScore.unknown(
                        EngineUnknownReason.EngineError,
                        "the score field is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val score = try {
                        ScoreWire.decode(
                            onWorker("readScore", readLimit) { native.readScore(pixels, field.width, field.height) },
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineScore.unknown(EngineUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (score.classScore == ENGINE_ERROR) endAfterEngineError(score.detail)
                    score
                }
            }
        }
    }

    override fun readNpLevel(suffix: Pattern): EngineNpLevel {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded()
            if (why != null) {
                EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    suffix.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineNpLevel.unknown(
                        EngineNpUnknownReason.EngineError,
                        "the NP level suffix is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        NpLevelWire.decode(
                            onWorker("readNpLevel", readLimit) {
                                native.readNpLevel(pixels, suffix.width, suffix.height)
                            },
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == NP_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop): EngineSkillLevel {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(
            closed = { EngineSkillLevel.unknown(EngineSkillUnknownReason.Unavailable, CLOSED, elapsed()) },
        ) {
            val why = ensureLoaded()
            if (why != null) {
                EngineSkillLevel.unknown(EngineSkillUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineSkillLevel.unknown(EngineSkillUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    crop.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineSkillLevel.unknown(
                        EngineSkillUnknownReason.EngineError,
                        describe(t),
                        elapsed(),
                    )
                }
                if (pixels == null) {
                    EngineSkillLevel.unknown(
                        EngineSkillUnknownReason.EngineError,
                        "the skill level crop is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        SkillLevelWire.decode(
                            onWorker("readSkillLevel", readLimit) {
                                native.readSkillLevel(pixels, kind.code, crop.width, crop.height)
                            },
                            kind,
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineSkillLevel.unknown(EngineSkillUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == SKILL_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun readNpTurns(crop: Pattern): EngineNpTurns {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineNpTurns.unknown(EngineTurnsUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded()
            if (why != null) {
                EngineNpTurns.unknown(EngineTurnsUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineNpTurns.unknown(EngineTurnsUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    crop.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineNpTurns.unknown(
                        EngineTurnsUnknownReason.EngineError,
                        "the NP change turns crop is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        NpTurnsWire.decode(
                            onWorker("readNpTurns", readLimit) { native.readNpTurns(pixels, crop.width, crop.height) },
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == TURNS_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun readGiftCount(crop: Pattern): EngineGiftCount {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineGiftCount.unknown(EngineGiftUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded()
            if (why != null) {
                EngineGiftCount.unknown(EngineGiftUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineGiftCount.unknown(EngineGiftUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    crop.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineGiftCount.unknown(EngineGiftUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineGiftCount.unknown(
                        EngineGiftUnknownReason.EngineError,
                        "the gift box count crop is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        GiftCountWire.decode(
                            onWorker("readGiftCount", readLimit) {
                                native.readGiftCount(pixels, crop.width, crop.height)
                            },
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineGiftCount.unknown(EngineGiftUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == GIFT_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun readBond(crop: Pattern, kind: BondCrop): EngineBond {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineBond.unknown(EngineBondUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded()
            if (why != null) {
                EngineBond.unknown(EngineBondUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineBond.unknown(EngineBondUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    crop.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineBond.unknown(EngineBondUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineBond.unknown(
                        EngineBondUnknownReason.EngineError,
                        "the bond crop is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        BondWire.decode(
                            onWorker("readBond", readLimit) {
                                native.readBond(pixels, kind.code, crop.width, crop.height)
                            },
                            kind,
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineBond.unknown(EngineBondUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == BOND_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started).nanoseconds
        return withWork(closed = { EngineWeekly.unknown(EngineWeeklyUnknownReason.Unavailable, CLOSED, elapsed()) }) {
            val why = ensureLoaded() ?: if (kind.isKorean) ensureKorean() else null
            if (why != null) {
                EngineWeekly.unknown(EngineWeeklyUnknownReason.Unavailable, why, elapsed())
            } else if (closeRequested) {
                EngineWeekly.unknown(EngineWeeklyUnknownReason.Unavailable, CLOSED, elapsed())
            } else {
                val pixels = try {
                    crop.grayPixels()
                } catch (t: Throwable) {
                    rethrowIfFatal(t)
                    return@withWork EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, describe(t), elapsed())
                }
                if (pixels == null) {
                    EngineWeekly.unknown(
                        EngineWeeklyUnknownReason.EngineError,
                        "the weekly crop is not a grayscale image",
                        elapsed(),
                    )
                } else {
                    val read = try {
                        WeeklyWire.decode(
                            onWorker("readWeekly", readLimit) {
                                native.readWeekly(pixels, kind.code, crop.width, crop.height)
                            },
                            kind,
                            elapsed(),
                        )
                    } catch (t: Throwable) {
                        rethrowIfFatal(t)
                        EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, describe(t), elapsed())
                    }
                    if (read.field == WEEKLY_ENGINE_ERROR) endAfterEngineError(read.detail)
                    read
                }
            }
        }
    }

    override fun close() {
        closeRequested = true
        if (work.tryLock()) {
            try {
                finishClose()
            } finally {
                work.unlock()
            }
        }
    }

    /**
     * Runs [block] under the lock unless a close was requested, in which case the answer is
     * [closed], and finishes a close requested while [block] ran. A call that was already running
     * when close was requested still returns its own answer. The unlock is unconditional and the
     * close is finished after it, so a throw while closing never leaves the lock held.
     */
    private inline fun <T> withWork(closed: () -> T, block: () -> T): T {
        try {
            if (!closeRequested) {
                work.lock()
                try {
                    if (!closeRequested) return block()
                } finally {
                    work.unlock()
                }
            }
            return closed()
        } finally {
            closeIfFree()
        }
    }

    /** Finishes a requested close if no other thread holds the lock; that thread finishes it otherwise. */
    private fun closeIfFree() {
        if (closeRequested && work.tryLock()) {
            try {
                finishClose()
            } finally {
                work.unlock()
            }
        }
    }

    private fun finishClose() {
        // An abandoned instance is Failed, never Loaded, so a close never waits on its stuck call.
        if (state == State.Loaded) {
            try {
                unload()
            } finally {
                state = State.Closed
                if (korean == KoreanState.Loaded) korean = KoreanState.NotLoaded
            }
        }
        state = State.Closed
        worker?.shutdown()
    }

    /** Never throws except for [rethrowIfFatal]'s errors. Called with the lock held. */
    private fun unload() {
        try {
            val code = native.unload()
            if (code != ScoreWire.CODE_YES) Timber.w("Rust support-score engine unload answered %d", code)
        } catch (t: Throwable) {
            rethrowIfFatal(t)
            Timber.w(t, "Rust support-score engine unload failed")
        }
    }

    /**
     * Ends the engine for the run after an engine error in a read. Called with the lock held, in
     * Loaded, so it runs once per instance. After a panic in Rust the model is already gone and
     * unload answers 0; after any other error it is still loaded and unload frees it now, so the
     * rest of the run does not keep it in memory and [close] has nothing left to unload.
     */
    private fun endAfterEngineError(detail: String?) {
        // A read past its deadline answers an engine error too; [abandon] has already ended the engine, and an unload
        // would wait on the stuck call's Rust lock.
        if (abandoned) return
        Timber.w("Rust support-score engine error in a read; the engine is not used again in this run: %s", detail)
        try {
            unload()
        } finally {
            state = State.Failed("$READ_FAILED$detail")
            // Rust's unload dropped the Korean recogniser with the engine.
            if (korean == KoreanState.Loaded) korean = KoreanState.NotLoaded
        }
    }

    /**
     * Runs one native load or read on [worker] and waits for its answer for at most [limit]. A throw of the call is
     * thrown here; past the deadline the instance is abandoned and [CallTimedOut] is thrown. Called with the lock held.
     */
    private fun <T> onWorker(call: String, limit: Duration, body: () -> T): T {
        val task = NativeCall(call, id, body)
        worker().execute(task)
        val deadline = System.nanoTime() + limit.inWholeNanoseconds
        var interrupted = false
        try {
            while (true) {
                try {
                    // nanoTime may wrap, so only the difference is used.
                    return task.get(maxOf(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                } catch (e: InterruptedException) {
                    // Nothing in a run interrupts this thread, and giving up on a healthy call would abandon the engine:
                    // the wait goes on, and the flag is set again at the end.
                    interrupted = true
                } catch (e: TimeoutException) {
                    atDeadline(task)
                    // The cancel decides atomically: it fails only if the call answered in the meantime, and then the
                    // next get returns that answer as a normal one.
                    if (task.cancel(false)) throw abandon(call, limit)
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun worker(): ThreadPoolExecutor = worker ?: ThreadPoolExecutor(
        1,
        1,
        workerKeepAlive.inWholeMilliseconds,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
    ) { runnable -> Thread(runnable, "fga-engine-$id").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
        .also { worker = it }

    /**
     * Ends the instance after [call] passed its deadline: no native call is made again, the engine and the Korean
     * recogniser are Failed with the timeout reason, and the process remembers it for the next run's slot wait. The
     * worker is shut down, so its thread ends when the stuck call returns. Called with the lock held.
     */
    private fun abandon(call: String, limit: Duration): CallTimedOut {
        val why = timedOut(call, limit)
        abandoned = true
        abandonedCalls.any = true
        state = State.Failed(why)
        korean = KoreanState.Failed(why)
        worker?.shutdown()
        Timber.w(
            "Rust support-score engine: %s did not answer within %s; the engine makes no further call",
            call,
            limit,
        )
        return CallTimedOut(why)
    }

    /**
     * Null when the Korean recogniser is loaded, otherwise why the Korean kinds cannot be read. Loads it the first
     * time; called with the lock held, and only after [ensureLoaded] answered null, so the engine is loaded. A failed
     * load is final for the run: nothing is retried, as for the engine.
     */
    private fun ensureKorean(): String? {
        when (val current = korean) {
            KoreanState.Loaded -> return null
            is KoreanState.Failed -> return current.why
            KoreanState.NotLoaded -> Unit
        }
        // A 13 MB copy and a model load would freeze the UI, so the main thread never starts one.
        if (isMainThread()) return "the Korean recogniser cannot load on the main thread"
        val started = System.nanoTime()
        val failure = try {
            loadKorean()
        } catch (t: Throwable) {
            rethrowIfFatal(t)
            describe(t)
        }
        // Only a load that worked has a load time: a report reads it as "the Korean recogniser was loaded".
        if (failure == null) koreanLoadNanos = System.nanoTime() - started
        korean = if (failure == null) KoreanState.Loaded else KoreanState.Failed(failure)
        if (failure != null) Timber.w("Rust Korean recogniser unavailable: %s", failure)
        return failure
    }

    private fun loadKorean(): String? {
        if (stopRequested()) return KOREAN_STOPPED
        val model = try {
            prepareKoreanModel()
        } catch (t: Throwable) {
            rethrowIfFatal(t)
            return "$KOREAN_NOT_PREPARED${describe(t)}"
        }
        // The copy takes long enough for the run to end or stop meanwhile; then nothing is loaded.
        if (closeRequested) return CLOSED
        if (stopRequested()) return KOREAN_STOPPED
        val answer = onWorker("loadKorean", loadLimit) { native.loadKorean(model.path) }
        return if (answer.startsWith("OK: ")) null else "Korean model load failed: $answer"
    }

    /** Null when loaded, otherwise why the engine cannot read. Called with the lock held. */
    private fun ensureLoaded(): String? {
        when (val current = state) {
            State.Loaded -> return null
            is State.Failed -> return current.why
            State.Closed -> return CLOSED
            State.NotLoaded -> Unit
        }
        // A 21 MB copy and a model load would freeze the UI, so the main thread never starts one.
        if (isMainThread()) return "the engine cannot load on the main thread"
        val started = System.nanoTime()
        val failure = try {
            load()
        } catch (t: Throwable) {
            rethrowIfFatal(t)
            describe(t)
        }
        loadNanos = System.nanoTime() - started
        state = if (failure == null) State.Loaded else State.Failed(failure)
        if (failure != null) Timber.w("Rust support-score engine unavailable: %s", failure)
        return failure
    }

    private fun load(): String? {
        // A run stopped before its first use would otherwise still copy the 21 MB model.
        if (stopRequested()) return STOPPED
        native.loadLibrary()?.let { return "libfga_ffi.so did not load: $it" }
        val model = try {
            prepareModel()
        } catch (t: Throwable) {
            rethrowIfFatal(t)
            // The asset, the installed copy and its folder all fail with an IOException (a missing
            // asset and an unwritable folder alike with FileNotFoundException), so its own text says which.
            return "$MODEL_NOT_PREPARED${describe(t)}"
        }
        val deadline = System.nanoTime() + slotWait.inWholeNanoseconds
        while (true) {
            // The copy takes long enough for the run to end meanwhile; a closed run loads nothing.
            if (closeRequested) return CLOSED
            if (stopRequested()) return STOPPED
            val slot = native.isLoaded()
            if (slot != ScoreWire.CODE_YES && slot != ScoreWire.CODE_BUSY) {
                val answer = onWorker("load", loadLimit) { native.load(model.path) }
                if (answer.startsWith("OK: ")) return null
                if (answer != ScoreWire.ALREADY_LOADED_REPLY) return "model load failed: $answer"
            }
            // nanoTime may wrap, so only the difference is compared.
            if (System.nanoTime() - deadline >= 0) return if (abandonedCalls.any) SLOT_BUSY_AFTER_TIMEOUT else SLOT_BUSY
            try {
                Thread.sleep(SLOT_POLL_MS)
            } catch (e: InterruptedException) {
                // A cancelled run's coroutine machinery relies on the flag, so it is kept.
                Thread.currentThread().interrupt()
                return "the wait for an earlier run's engine was interrupted"
            }
        }
    }

    /** A native call that passed its deadline; its message is the reason the engine gives from then on. */
    private class CallTimedOut(val reason: String) : Exception(reason)

    /**
     * One native call on the worker. Its answer is dropped when the caller gave up on it (the cancel), and then the
     * late return is logged; nothing else happens on it (see the class KDoc, "A late return").
     */
    private class NativeCall<T>(private val call: String, private val engine: Int, body: () -> T) :
        FutureTask<T>(
            Callable(body),
        ) {
        private val started = System.nanoTime()

        override fun set(v: T) {
            super.set(v)
            logIfLate()
        }

        override fun setException(t: Throwable) {
            super.setException(t)
            logIfLate()
        }

        private fun logIfLate() {
            if (isCancelled) {
                Timber.w(
                    "Rust support-score engine %d: %s returned after %d ms, past its deadline; its answer is dropped",
                    engine,
                    call,
                    (System.nanoTime() - started).nanoseconds.inWholeMilliseconds,
                )
            }
        }
    }

    companion object {
        const val ASSET_DIR = "ocr"
        const val PIN_ASSET = "$ASSET_DIR/ocr-model.properties"
        const val CLOSED = "the engine was closed at the end of the run"
        const val SLOT_BUSY =
            "an earlier run's engine was still loaded when the wait for it ended; this run has no engine"
        const val RESTART = "FGA must be restarted before the engine can be used again"

        /** [SLOT_BUSY] when this process abandoned a native call at its deadline (issue #673): the slot stays filled until a restart. */
        const val SLOT_BUSY_AFTER_TIMEOUT =
            "$SLOT_BUSY; an engine of this process did not answer within its time limit, so $RESTART"

        /** The deadline of each single read (owner, 2026-12-04): 25 times the slowest read measured on a device (398 ms). */
        val READ_LIMIT: Duration = 10.seconds

        /** The deadline of each model load, `load` and `loadKorean` (owner, 2026-12-04). */
        val LOAD_LIMIT: Duration = 30.seconds

        /** How long the worker thread stays without a call before it ends; the next call starts a new one. */
        val WORKER_KEEP_ALIVE: Duration = 60.seconds
        private val ids = AtomicInteger()

        /** Why the engine ends when [call] passed its deadline [limit]; every later answer of the engine carries it. */
        fun timedOut(call: String, limit: Duration) =
            "the engine did not answer $call within $limit and is not used again; $RESTART"
        const val STOPPED = "the run was stopped before the engine loaded; nothing was loaded"
        const val SLOT_POLL_MS = 20L
        const val READ_FAILED = "the engine failed in a read and is not used again in this run: "
        const val MODEL_NOT_PREPARED = "the OCR model could not be prepared: "
        const val KOREAN_PIN_ASSET = "$ASSET_DIR/korean-ocr-model.properties"
        const val KOREAN_NOT_PREPARED = "the Korean OCR model could not be prepared: "
        const val KOREAN_STOPPED = "the run was stopped before the Korean recogniser loaded; nothing was loaded"

        private val ENGINE_ERROR = EngineField.Unknown(EngineUnknownReason.EngineError)
        private val NP_ENGINE_ERROR = EngineNpField.Unknown(EngineNpUnknownReason.EngineError)
        private val SKILL_ENGINE_ERROR = EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError)
        private val TURNS_ENGINE_ERROR = EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError)
        private val BOND_ENGINE_ERROR = EngineBondField.Unknown(EngineBondUnknownReason.EngineError)
        private val GIFT_ENGINE_ERROR = EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError)
        private val WEEKLY_ENGINE_ERROR = EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError)

        private fun describe(t: Throwable) =
            if (t is CallTimedOut) t.reason else "${t.javaClass.simpleName}: ${t.message}"

        @Suppress("DEPRECATION")
        private fun rethrowIfFatal(t: Throwable) {
            if (t is VirtualMachineError || t is ThreadDeath) throw t
        }

        /** The engine on the models packaged in the app's assets, copied by [OcrModelInstaller]. */
        fun forApp(
            context: Context,
            native: ScoreNative = RustScoreNative,
            stopRequested: () -> Boolean = { false },
        ): RustSupportScoreEngine {
            val appContext = context.applicationContext ?: context
            return RustSupportScoreEngine(
                native,
                prepareModel = { installedModel(appContext) },
                stopRequested = stopRequested,
                prepareKoreanModel = { installedKoreanModel(appContext) },
            )
        }

        fun modelDir(context: Context) = File(context.noBackupFilesDir, "ocr-model")

        /**
         * The Korean model's copy has a folder of its own: [OcrModelInstaller] deletes every other file in the folder
         * it installs into, so the two models in one folder would delete each other's copies at every load.
         */
        fun koreanModelDir(context: Context) = File(context.noBackupFilesDir, "ocr-model-kr")

        fun installedModel(context: Context): File {
            val pin = context.assets.open(PIN_ASSET).use { OcrModelPin.parse(it) }
            return OcrModelInstaller.install(pin, modelDir(context)) { context.assets.open("$ASSET_DIR/${pin.file}") }
        }

        /** The checked copy of the Korean model (native/ocr-model/korean-model.properties), as [installedModel]. */
        fun installedKoreanModel(context: Context): File {
            val pin = context.assets.open(KOREAN_PIN_ASSET).use { OcrModelPin.parse(it) }
            return OcrModelInstaller.install(pin, koreanModelDir(context)) {
                context.assets.open("$ASSET_DIR/${pin.file}")
            }
        }
    }
}

/**
 * Whether an engine of this process abandoned a native call at its deadline (issue #673). The call may still hold
 * Rust's engine lock or its model, so a later run's slot wait that ends tells the user to restart FGA
 * ([RustSupportScoreEngine.SLOT_BUSY_AFTER_TIMEOUT]). The app uses [process]; a test makes its own.
 */
class AbandonedCalls {
    @Volatile var any: Boolean = false
        internal set

    companion object {
        val process = AbandonedCalls()
    }
}
