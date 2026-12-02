package io.github.fate_grand_automata.scripts.modules

/**
 * The OCR engine cannot be used and the feature that is running spends something (QP, AP) on what it reads. The run
 * must end before its next tap instead of reading with a lesser reader or skipping the read (issue #811). It is
 * deliberately not caught by the flows' own error handling, which treats a failure as a stop of one slot or one quest.
 */
class EngineUnavailableException(val reason: String) : RuntimeException("OCR engine unavailable: $reason")

/**
 * The weekly route's engine, made to end the run when it is lost. The route spends AP, so a read of its panel with an
 * engine that has become unavailable must not fall back to a lesser reader: [unavailableReason] with a kind and
 * [readWeekly] throw [EngineUnavailableException] then. The property [unavailableReason] stays the plain answer, which
 * the route asks once before it taps. The Korean recogniser's own failure is not the engine's and stays per read.
 */
class RunEndingWeeklyEngine(val engine: WeeklyEngine) : WeeklyEngine by engine {
    override fun unavailableReason(kind: WeeklyCrop): String? {
        engine.unavailableReason?.let { throw EngineUnavailableException(it) }
        return engine.unavailableReason(kind)
    }

    override fun readWeekly(crop: io.github.lib_automata.Pattern, kind: WeeklyCrop): EngineWeekly {
        val read = engine.readWeekly(crop, kind)
        val field = read.field
        if (field is EngineWeeklyField.Unknown &&
            (field.reason == EngineWeeklyUnknownReason.Unavailable || field.reason == EngineWeeklyUnknownReason.EngineError)) {
            engine.unavailableReason?.let { throw EngineUnavailableException(it) }
        }
        return read
    }
}
