package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.GainedItem
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.RunGains

internal abstract class CanonicalBytes(protected val reply: ByteArray, protected var at: Int, private val end: Int) {
    private var any = false

    protected class Off : RuntimeException(null, null, false, false)

    protected fun off(): Nothing = throw OFF

    protected fun done() {
        if (at != end) off()
    }

    private fun matches(from: Int, text: ByteArray): Boolean {
        if (from + text.size > end) return false
        for (k in text.indices) if (reply[from + k] != text[k]) return false
        return true
    }

    protected fun take(text: ByteArray) {
        if (!matches(at, text)) off()
        at += text.size
    }

    protected fun take(byte: Byte) {
        if (peek() != byte) off()
        at++
    }

    protected fun peek(): Byte = if (at < end) reply[at] else off()

    protected fun skipIf(text: ByteArray): Boolean {
        if (!matches(at, text)) return false
        at += text.size
        return true
    }

    protected fun skipIf(byte: Byte): Boolean {
        if (at >= end || reply[at] != byte) return false
        at++
        return true
    }

    protected fun text(): String {
        take(QUOTE)
        val start = at
        while (true) {
            val b = peek()
            if (b == QUOTE) break
            if (b == BACKSLASH || b < 0x20) off()
            at++
        }
        val out = String(reply, start, at - start, Charsets.US_ASCII)
        at++
        return out
    }

    protected fun textOrNull(): String? = if (skipIf(NULL)) null else text()

    protected fun bool(): Boolean = when {
        skipIf(TRUE) -> true
        skipIf(FALSE) -> false
        else -> off()
    }

    protected fun long(): Long {
        val negative = skipIf(MINUS)
        val digits = at
        var value = 0L
        while (at < end) {
            val digit = reply[at] - ZERO
            if (digit !in 0..9) break
            if (value < (Long.MIN_VALUE + digit) / 10) off()
            value = value * 10 - digit
            at++
        }
        val count = at - digits
        if (count == 0 || (count > 1 && reply[digits] == ZERO)) off()
        if (negative) return value
        if (value == Long.MIN_VALUE) off()
        return -value
    }

    protected fun int(): Int {
        val value = long()
        if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) off()
        return value.toInt()
    }

    protected fun longKey(): Long {
        take(QUOTE)
        val key = long()
        take(QUOTE)
        take(COLON)
        return key
    }

    protected inline fun <T> obj(read: () -> T): T {
        val outer = enter()
        val value = read()
        leave(outer)
        return value
    }

    protected fun enter(): Boolean {
        take(OPEN)
        return any.also { any = false }
    }

    protected fun leave(outer: Boolean) {
        take(CLOSE)
        any = outer
    }

    protected fun first(name: ByteArray) {
        take(name)
        any = true
    }

    protected fun has(name: ByteArray): Boolean {
        if (any) {
            if (at >= end || reply[at] != COMMA || !matches(at + 1, name)) return false
            at += 1 + name.size
        } else if (!skipIf(name)) {
            return false
        }
        any = true
        return true
    }

    protected inline fun <T> list(item: () -> T): List<T> {
        take(OPEN_ARRAY)
        val out = ArrayList<T>()
        if (skipIf(CLOSE_ARRAY)) return out
        while (true) {
            out += item()
            if (skipIf(CLOSE_ARRAY)) return out
            take(COMMA)
        }
    }

    protected inline fun <V> map(value: () -> V): Map<Long, V> {
        take(OPEN)
        val out = LinkedHashMap<Long, V>()
        if (skipIf(CLOSE)) return out
        while (true) {
            val key = longKey()
            out[key] = value()
            if (skipIf(CLOSE)) return out
            take(COMMA)
        }
    }

    protected companion object {
        val OFF = Off()
        val NULL = "null".toByteArray()
        val TRUE = "true".toByteArray()
        val FALSE = "false".toByteArray()
        const val QUOTE = '"'.code.toByte()
        const val COLON = ':'.code.toByte()
        const val COMMA = ','.code.toByte()
        const val BACKSLASH = '\\'.code.toByte()
        const val MINUS = '-'.code.toByte()
        const val ZERO = '0'.code.toByte()
        const val OPEN = '{'.code.toByte()
        const val CLOSE = '}'.code.toByte()
        const val OPEN_ARRAY = '['.code.toByte()
        const val CLOSE_ARRAY = ']'.code.toByte()

        fun name(name: String) = "\"$name\":".toByteArray(Charsets.US_ASCII)
    }
}

internal class OutcomeBytes(reply: ByteArray, private val period: (String) -> OutsidePeriod) :
    CanonicalBytes(reply, 0, reply.size) {
    private fun objectEnd(): Int {
        if (peek() != OPEN) off()
        var depth = 0
        var k = at
        while (k < reply.size) {
            when (reply[k]) {
                QUOTE -> {
                    k++
                    while (k < reply.size && reply[k] != QUOTE) k += if (reply[k] == BACKSLASH) 2 else 1
                }

                OPEN, OPEN_ARRAY -> depth++

                CLOSE, CLOSE_ARRAY -> {
                    depth--
                    if (depth == 0) return k + 1
                }
            }
            k++
        }
        off()
    }

    private fun entry(): EngineEntry {
        take(ENTRY_ID)
        val id = text()
        take(ENTRY_ACCOUNT)
        val account = text()
        take(ENTRY_STARTED)
        val started = long()
        take(ENTRY_ENDED)
        val ended = long()
        take(ENTRY_PERIOD)
        val end = objectEnd()
        val decoded = period(String(reply, at, end - at, Charsets.UTF_8))
        at = end
        take(CLOSE)
        return EngineEntry(id, account, started, ended, decoded)
    }

    private fun effect(): EngineEffect = when {
        skipIf(SAVE) -> {
            val account = text()
            take(UNLESS)
            EngineEffect.Save(account, bool()).also { take(CLOSE) }
        }

        skipIf(WRITE) -> EngineEffect.Write(text()).also { take(CLOSE) }

        skipIf(DELETE) -> EngineEffect.Delete(text()).also { take(CLOSE) }

        skipIf(HAND_OVER) -> EngineEffect.HandOver(entry()).also { take(CLOSE) }

        skipIf(PUBLISH) -> EngineEffect.Publish(list(::entry)).also { take(CLOSE) }

        else -> off()
    }

    fun read(): EngineOutcome? = try {
        take(HEAD)
        val failure = textOrNull()
        take(USED)
        val used = bool()
        take(EFFECTS)
        val effects = list(::effect)
        take(CLOSE)
        done()
        EngineOutcome(failure, used, effects)
    } catch (_: Exception) {
        null
    }

    private companion object {
        val HEAD = "{\"schema\":1,\"failure\":".toByteArray()
        val USED = ",\"periodIdUsed\":".toByteArray()
        val EFFECTS = ",\"effects\":".toByteArray()
        val SAVE = "{\"save\":".toByteArray()
        val UNLESS = ",\"unlessStateFile\":".toByteArray()
        val WRITE = "{\"write\":".toByteArray()
        val DELETE = "{\"delete\":".toByteArray()
        val HAND_OVER = "{\"handOver\":".toByteArray()
        val PUBLISH = "{\"publish\":".toByteArray()
        val ENTRY_ID = "{\"id\":".toByteArray()
        val ENTRY_ACCOUNT = ",\"accountId\":".toByteArray()
        val ENTRY_STARTED = ",\"startedAt\":".toByteArray()
        val ENTRY_ENDED = ",\"endedAt\":".toByteArray()
        val ENTRY_PERIOD = ",\"period\":".toByteArray()
    }
}

internal abstract class GainsReader(reply: ByteArray, from: Int, to: Int) : CanonicalBytes(reply, from, to) {
    private fun item(): GainedItem = obj {
        take(TYPE)
        val type = int()
        take(OBJECT_ID)
        val objectId = long()
        take(GAINED)
        val gained = long()
        val holdings = if (skipIf(HOLDINGS)) long() else null
        GainedItem(type, objectId, gained, holdings)
    }

    private fun longs(): Set<Long> {
        val out = LinkedHashSet<Long>()
        list { out += long() }
        return out
    }

    private fun battle(): BattleGains = obj {
        first(TIME)
        val time = long()
        BattleGains(
            time = time,
            questId = if (has(QUEST_ID)) long() else null,
            items = if (has(ITEMS)) list(::item) else emptyList(),
            qp = if (has(QP)) long() else null,
            masterExp = if (has(MASTER_EXP)) long() else null,
            bond = if (has(BOND)) map(::long) else emptyMap(),
            bondMax = if (has(BOND_MAX)) longs() else emptySet(),
        )
    }

    protected fun gains(): RunGains = obj {
        RunGains(
            battles = if (has(BATTLES)) list(::battle) else emptyList(),
            items = if (has(ITEMS)) list(::item) else emptyList(),
            qp = if (has(QP)) long() else null,
            masterExp = if (has(MASTER_EXP)) long() else null,
            bond = if (has(BOND)) map(::long) else emptyMap(),
            bondMax = if (has(BOND_MAX)) longs() else emptySet(),
            fruitUsed = if (has(FRUIT_USED)) map { if (skipIf(NULL)) null else long() } else emptyMap(),
            itemsUsed = if (has(ITEMS_USED)) map(::long) else emptyMap(),
            missingBattles = if (has(MISSING_BATTLES)) int() else 0,
            storedBattleCount = if (has(STORED_BATTLE_COUNT)) int() else 0,
            lastQuestId = if (has(LAST_QUEST_ID)) long() else null,
            startHoldings = if (has(START_HOLDINGS)) map(::long) else null,
        )
    }

    protected companion object {
        val TYPE = name("type")
        val OBJECT_ID = ",\"objectId\":".toByteArray()
        val GAINED = ",\"gained\":".toByteArray()
        val HOLDINGS = ",\"holdings\":".toByteArray()
        val TIME = name("time")
        val QUEST_ID = name("questId")
        val BATTLES = name("battles")
        val ITEMS = name("items")
        val QP = name("qp")
        val MASTER_EXP = name("masterExp")
        val BOND = name("bond")
        val BOND_MAX = name("bondMax")
        val FRUIT_USED = name("fruitUsed")
        val ITEMS_USED = name("itemsUsed")
        val MISSING_BATTLES = name("missingBattles")
        val STORED_BATTLE_COUNT = name("storedBattleCount")
        val LAST_QUEST_ID = name("lastQuestId")
        val START_HOLDINGS = name("startHoldings")
    }
}

internal class GainsBytes(reply: ByteArray, from: Int, to: Int) : GainsReader(reply, from, to) {
    fun read(): RunGains? = try {
        gains().also { done() }
    } catch (_: Exception) {
        null
    }
}

internal class FinishBytes(reply: ByteArray, private val part: FinishPart) : GainsReader(reply, 0, reply.size) {
    fun read(): EngineFinished? = try {
        take(HEAD)
        val failure = textOrNull()
        take(ACCOUNT)
        val accountId = textOrNull()
        take(HAD_RUN)
        val hadRun = bool()
        take(if (part == FinishPart.Finished) FINISHED else GAINS)
        val gains = if (skipIf(NULL)) null else gains()
        take(UNREADABLE)
        val unreadable = long().toInt()
        take(CLOSE)
        done()
        when (part) {
            FinishPart.Finished -> EngineFinished(failure, accountId, hadRun, gains, null, unreadable)
            FinishPart.Gains -> EngineFinished(failure, accountId, hadRun, null, gains, unreadable)
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        val HEAD = "{\"schema\":1,\"failure\":".toByteArray()
        val ACCOUNT = ",\"accountId\":".toByteArray()
        val HAD_RUN = ",\"hadRun\":".toByteArray()
        val FINISHED = ",\"finished\":".toByteArray()
        val GAINS = ",\"gains\":".toByteArray()
        val UNREADABLE = ",\"unreadable\":".toByteArray()
    }
}
