package com.anvret.androidnotes.model

private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
private const val FIRST_DIGIT = '0'
private const val LAST_DIGIT = 'z'

/** The lowest integer part. It is never a key by itself: nothing could go before it. */
private val LOWEST_INTEGER = "A" + "0".repeat(26)

/**
 * A sortable key: there is always room for another one before, after or between two of them, so
 * inserting never renumbers the others (ADR 0001).
 *
 * [value] is a base-62 ASCII string whose byte order is the order of the keys. It is an integer
 * part, then an optional fraction. The first letter gives the size of the integer part: `a0` to
 * `az`, then `b00` to `bzz`... going up, `Zz` to `Z0`, then `Yzz` to `Y00`... going down. Adding at
 * either end therefore only counts, and keys stay short.
 *
 * The constructor throws [IllegalArgumentException] when [value] is not a valid key.
 */
@JvmInline
value class FractionalIndex(val value: String) : Comparable<FractionalIndex> {
    init {
        require(isValid(value)) { "Invalid fractional index: $value" }
    }

    override fun compareTo(other: FractionalIndex): Int = value.compareTo(other.value)

    companion object {
        /**
         * Returns a key after [before] and before [after]. Null means there is no neighbor on that
         * side, so `between(null, null)` is the first key of a list.
         *
         * @throws IllegalArgumentException if [before] is not lower than [after]
         */
        fun between(before: FractionalIndex?, after: FractionalIndex?): FractionalIndex {
            require(before == null || after == null || before < after) {
                "$before is not before $after"
            }
            return FractionalIndex(
                when {
                    before != null -> keyAfter(before.value, after?.value)
                    after != null -> keyBefore(after.value)
                    else -> "a0"
                },
            )
        }
    }
}

private fun isValid(key: String): Boolean {
    if (key.isEmpty() || key.any { it !in DIGITS } || key[0].isDigit()) return false
    val integerSize = integerSize(key)
    return key.length >= integerSize &&
        key != LOWEST_INTEGER &&
        // Nothing fits between a fraction and the same one followed by zeros.
        (key.length == integerSize || key.last() != FIRST_DIGIT)
}

private fun integerSize(key: String): Int =
    if (key[0] >= 'a') key[0] - 'a' + 2 else 'Z' - key[0] + 2

private fun keyBefore(after: String): String {
    val integer = after.take(integerSize(after))
    return when {
        integer == LOWEST_INTEGER -> integer + midpoint("", after.drop(integer.length))
        integer < after -> integer
        else -> decrement(integer)
    }
}

private fun keyAfter(before: String, after: String?): String {
    val integer = before.take(integerSize(before))
    val fraction = before.drop(integer.length)
    if (after != null && after.startsWith(integer)) {
        return integer + midpoint(fraction, after.drop(integer.length))
    }
    val next = increment(integer)
    return if (next != null && (after == null || next < after)) next
    else integer + midpoint(fraction, null)
}

/** Returns a fraction between [low] and [high], where a null [high] means 1. */
private fun midpoint(low: String, high: String?): String {
    if (high != null) {
        // A missing digit of low counts as a zero.
        val common = high.indices.first { low.getOrElse(it) { FIRST_DIGIT } != high[it] }
        if (common > 0) {
            return high.take(common) + midpoint(low.drop(common), high.drop(common))
        }
    }
    val lowDigit = if (low.isEmpty()) 0 else DIGITS.indexOf(low[0])
    val highDigit = if (high == null) DIGITS.length else DIGITS.indexOf(high[0])
    return when {
        highDigit - lowDigit > 1 -> DIGITS[(lowDigit + highDigit + 1) / 2].toString()
        high != null && high.length > 1 -> high.take(1)
        else -> DIGITS[lowDigit] + midpoint(low.drop(1), null)
    }
}

/** Returns the next integer part, or null after the highest one. */
private fun increment(integer: String): String? {
    val digits = integer.drop(1)
    val kept = digits.trimEnd(LAST_DIGIT)
    if (kept.isNotEmpty()) {
        val raised = DIGITS[DIGITS.indexOf(kept.last()) + 1]
        return integer[0] + kept.dropLast(1) + raised + zeros(digits.length - kept.length)
    }
    return when (val head = integer[0]) {
        'z' -> null
        'Z' -> "a0"
        else -> (head + 1).let { it + zeros(integerSize(it.toString()) - 1) }
    }
}

/** Returns the previous integer part. [integer] is not the lowest one. */
private fun decrement(integer: String): String {
    val digits = integer.drop(1)
    val kept = digits.trimEnd(FIRST_DIGIT)
    if (kept.isNotEmpty()) {
        val lowered = DIGITS[DIGITS.indexOf(kept.last()) - 1]
        val rest = LAST_DIGIT.toString().repeat(digits.length - kept.length)
        return integer[0] + kept.dropLast(1) + lowered + rest
    }
    val head = if (integer[0] == 'a') 'Z' else integer[0] - 1
    return head + LAST_DIGIT.toString().repeat(integerSize(head.toString()) - 1)
}

private fun zeros(count: Int): String = FIRST_DIGIT.toString().repeat(count)
