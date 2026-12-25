package de.fgna.androidllmservice

/**
 * Notices a model that writes the same text over and over, or simply never stops. The server would go on
 * until its context is full, or forever if it has no limit.
 */
internal class RepetitionGuard(private val text: StringBuilder = StringBuilder(), private val maxChars: Int = MAX_CHARS) {
    private var nextCheck = MIN_REPEATED

    /** Adds [piece]. Returns where the text should end once it is out of control, otherwise null. */
    fun add(piece: String): Int? {
        text.append(piece)
        if (text.length >= maxChars) return maxChars
        if (text.length < nextCheck) return null
        nextCheck = text.length + CHECK_EVERY
        val period = (1..minOf(MAX_PERIOD, text.length / REPEATS)).firstOrNull(::repeats) ?: return null
        var start = text.length - period
        while (start > 0 && text[start - 1] == text[start - 1 + period]) start--
        // Keeps the first occurrence, up to the end of its sentence or line.
        val end = start + period
        return (end..minOf(end + period, text.length)).firstOrNull { text[it - 1] in ".!?\n" } ?: end
    }

    private fun repeats(period: Int): Boolean {
        val end = text.length - period
        return (end - 1 downTo text.length - maxOf(MIN_REPEATED, REPEATS * period)).all { text[it] == text[it + period] }
    }

    companion object {
        const val MAX_CHARS = 100_000

        /** A model that ponders in circles rarely repeats itself word for word. */
        const val MAX_REASONING_CHARS = 40_000
        private const val MIN_REPEATED = 2_400
        private const val REPEATS = 4
        private const val MAX_PERIOD = 2_000
        private const val CHECK_EVERY = 200
    }
}
