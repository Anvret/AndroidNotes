package com.anvret.androidnotes.model

import java.util.UUID

/** The order of the bytes and of the text form of the IDs. UUID.compareTo is signed. */
internal val UUID_BYTE_ORDER: Comparator<UUID> =
    compareBy<UUID> { it.mostSignificantBits.toULong() }
        .thenBy { it.leastSignificantBits.toULong() }
