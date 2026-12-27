package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch

internal object RustEventRoute {
    external fun solve(input: IntArray): IntArray?

    fun forBuild(
        nativeReader: Boolean,
        buildType: String,
        load: () -> String?,
        invoke: (IntArray) -> IntArray? = ::solve,
    ): NativeEventRouteSearch? {
        if (!nativeReader || (buildType != "rust" && buildType != "deviceTest")) return null
        return NativeEventRouteSearch { input ->
            try {
                if (load() == null) invoke(input) else null
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        }
    }
}
