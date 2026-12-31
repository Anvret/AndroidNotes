package com.anvret.androidnotes.prototype

import android.os.Debug
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val MB = 1024 * 1024L

/** Median, 95th percentile and longest, in milliseconds. */
class Durations(nanos: List<Long>) {
    private val sorted = nanos.sorted()
    val count = sorted.size
    val medianMs: Double = at(0.5)
    val p95Ms: Double = at(0.95)
    val longestMs: Double = at(1.0)

    private fun at(share: Double): Double =
        if (sorted.isEmpty()) 0.0 else sorted[((sorted.size - 1) * share).toInt()] / 1e6

    override fun toString() =
        "médiane ${ms(medianMs)}, 95 % sous ${ms(p95Ms)}, pire ${ms(longestMs)} ($count)"
}

fun ms(value: Double): String = String.format(Locale.FRENCH, "%.0f ms", value)

fun megabytes(bytes: Long): String = String.format(Locale.FRENCH, "%.1f Mo", bytes / 1e6)

/** The most memory the app took while something was going on. */
class MemoryPeak {
    @Volatile
    var totalMb = 0L
        private set

    @Volatile
    var javaMb = 0L
        private set

    private var job: Job? = null

    fun start(scope: CoroutineScope): MemoryPeak {
        job =
            scope.launch(Dispatchers.IO) {
                while (isActive) {
                    sample()
                    delay(100)
                }
            }
        return this
    }

    private fun sample() {
        val runtime = Runtime.getRuntime()
        javaMb = maxOf(javaMb, (runtime.totalMemory() - runtime.freeMemory()) / MB)
        totalMb = maxOf(totalMb, totalMemoryMb())
    }

    suspend fun stop() {
        job?.cancelAndJoin()
        sample()
    }

    override fun toString() = "pic $totalMb Mio au total, dont Java $javaMb Mio"
}

/** All that the app takes (PSS), native and graphics included. Slow: not on the main thread. */
fun totalMemoryMb(): Long {
    val info = Debug.MemoryInfo()
    Debug.getMemoryInfo(info)
    return info.totalPss / 1024L
}
