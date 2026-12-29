package com.anvret.androidnotes.prototype

/** Frame times of one scroll. Every frame of the scroll must be reported, in order. */
class FrameStats {
    var frames = 0
        private set

    /** Frames that took longer than the deadline the system gave them. */
    var lateFrames = 0
        private set

    var worstNanos = 0L
        private set

    private var firstVsyncNanos = 0L
    private var lastVsyncNanos = 0L

    val framesPerSecond: Double
        get() {
            val elapsed = lastVsyncNanos - firstVsyncNanos
            return if (elapsed > 0) (frames - 1) * NANOS_PER_SECOND / elapsed else 0.0
        }

    fun reset() {
        frames = 0
        lateFrames = 0
        worstNanos = 0L
        firstVsyncNanos = 0L
        lastVsyncNanos = 0L
    }

    fun add(vsyncNanos: Long, durationNanos: Long, deadlineNanos: Long) {
        if (frames == 0) firstVsyncNanos = vsyncNanos
        lastVsyncNanos = vsyncNanos
        frames++
        if (durationNanos > deadlineNanos) lateFrames++
        worstNanos = maxOf(worstNanos, durationNanos)
    }

    private companion object {
        const val NANOS_PER_SECOND = 1e9
    }
}
