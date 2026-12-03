package io.github.lib_automata

/** A recognised text with its confidence in percent; the weekly panel readings keep it for their logs. */
data class OcrText(val text: String, val confidence: Int)
