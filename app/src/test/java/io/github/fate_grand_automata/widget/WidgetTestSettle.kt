package io.github.fate_grand_automata.widget

import android.os.AsyncTask
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.ThreadPoolExecutor

@Suppress("DEPRECATION")
internal fun settleMainLooperAndAsyncTasks() {
    val pool = AsyncTask.THREAD_POOL_EXECUTOR as ThreadPoolExecutor
    val deadline = System.nanoTime() + 120_000_000_000L
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        var busy = false
        while (pool.activeCount > 0 || pool.queue.isNotEmpty()) {
            busy = true
            check(System.nanoTime() < deadline) { "AsyncTask pool did not drain" }
            Thread.sleep(1)
        }
        if (!busy) {
            shadowOf(Looper.getMainLooper()).idle()
            if (pool.activeCount == 0 && pool.queue.isEmpty()) return
        }
    }
}
