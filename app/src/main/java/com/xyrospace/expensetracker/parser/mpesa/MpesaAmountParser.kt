package com.xyrospace.expensetracker.parser.mpesa

/**
 * Converts M-Pesa money text into integer cents using exact integer arithmetic only.
 *
 * Nothing here ever touches `Float` or `Double`: the whole part and the fraction are parsed
 * separately and combined with [Math.multiplyExact] / [Math.addExact], so a value that cannot be
 * represented is rejected instead of silently wrapping or rounding.
 */
object MpesaAmountParser {
    /** Accepted shapes: `260`, `260.00`, `3,200.00`, `1,000`. Grouping must be exact. */
    private val STRICT = Regex("""^(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?$""")

    private val KSH_PREFIX = Regex("""Ksh\s*""", RegexOption.IGNORE_CASE)

    private val AMOUNT_TEXT = Regex(MpesaPatterns.AMOUNT)

    /**
     * Parses a bare monetary string into cents, or returns null when the text is not a valid
     * monetary amount: wrong grouping, more than two decimals, a negative value, or a whole part
     * too large for a `Long`.
     */
    fun toCents(numeric: String): Long? {
        val match = STRICT.matchEntire(numeric) ?: return null
        val whole = match.groupValues[1].replace(",", "")
        val fraction = match.groupValues[2]
        val wholePart = whole.toLongOrNull() ?: return null
        val fractionPart = when {
            fraction.isEmpty() -> 0L
            else -> fraction.padEnd(2, '0').toLongOrNull() ?: return null
        }
        return try {
            val hundreds = Math.multiplyExact(wholePart, 100L)
            Math.addExact(hundreds, fractionPart)
        } catch (_: ArithmeticException) {
            // Overflow: reject rather than store a wrapped value.
            null
        }
    }

    /**
     * Every valid `Ksh…` amount in [text], in order of appearance.
     *
     * A candidate is skipped when it is immediately followed by another digit or comma, which is
     * how `Ksh1,23.00` and `Ksh1.500` are rejected instead of being read as `1.00` and `1.50`.
     */
    fun findAllAmounts(text: String): List<Long> {
        val results = ArrayList<Long>()
        for (match in KSH_PREFIX.findAll(text)) {
            val start = match.range.last + 1
            if (start >= text.length || !text[start].isDigit()) continue
            val digits = AMOUNT_TEXT.find(text, start) ?: continue
            if (digits.range.first != start) continue
            val next = digits.range.last + 1
            if (next < text.length && (text[next].isDigit() || text[next] == ',')) continue
            toCents(digits.value)?.let(results::add)
        }
        return results
    }

    /** The first valid amount, or null when none can be read confidently. */
    fun findFirstAmount(text: String): Long? = findAllAmounts(text).firstOrNull()

    /** An amount captured by a pattern group, already validated. */
    fun fromGroup(groupValue: String): Long? = toCents(groupValue)
}
