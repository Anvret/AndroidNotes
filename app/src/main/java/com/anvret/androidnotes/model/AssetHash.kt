package com.anvret.androidnotes.model

private const val HEX_DIGITS = "0123456789abcdef"

/**
 * The name of an imported file: its SHA-256, as 64 lower case hexadecimal digits (ADR 0001).
 *
 * The constructor throws [IllegalArgumentException] when [value] is not a valid hash.
 */
@JvmInline
value class AssetHash(val value: String) {
    init {
        require(isValid(value)) { "Invalid asset hash: $value" }
    }

    companion object {
        fun isValid(value: String): Boolean = value.length == 64 && value.all { it in HEX_DIGITS }
    }
}
