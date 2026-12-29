package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import java.util.concurrent.atomic.AtomicBoolean

internal object RustEventRoute {
    external fun solve(input: IntArray): IntArray?

    fun forBuild(
        nativeReader: Boolean,
        buildType: String,
        load: () -> String?,
        invoke: (IntArray) -> IntArray? = ::solve,
    ): NativeEventRouteSearch? {
        if (!nativeReader || (buildType != "beta" && buildType != "rust" && buildType != "deviceTest")) return null
        val loaded = AtomicBoolean()
        return NativeEventRouteSearch { input ->
            try {
                if (!loaded.get()) {
                    if (load() != null) return@NativeEventRouteSearch null
                    loaded.set(true)
                }
                invoke(input)
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        }
    }
}
