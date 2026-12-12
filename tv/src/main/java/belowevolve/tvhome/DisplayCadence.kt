package belowevolve.tvhome

/** Classify the UI clock on a display reporting 60 Hz. Dropped 60 Hz frames take 33 or 50 ms. */
internal enum class DisplayCadence {
    NORMAL, RECHECK, RETAINED;

    companion object {
        const val SAMPLE_SIZE = 32

        fun classify(intervals: LongArray): DisplayCadence {
            require(intervals.size == SAMPLE_SIZE)
            // 48/50 Hz and 23.976/24/25 Hz. Ignore a slow transition that has already settled.
            fun matches(start: Int) = (start until start + SAMPLE_SIZE / 2).count { i ->
                intervals[i] in 18_000_000L..22_000_000L || intervals[i] in 38_000_000L..43_000_000L
            }
            val recent = matches(SAMPLE_SIZE / 2)
            return when {
                recent >= 12 && matches(0) >= 12 -> RETAINED
                recent >= 8 -> RECHECK
                else -> NORMAL
            }
        }
    }
}
