package com.anvret.androidnotes.model

/** What an imported page shows under the ink, in place of its background (ADR 0004). */
data class PageSource(
    val hash: AssetHash,
    val kind: PageSourceKind,
    /** From 0. The page of the PDF, or null for an image. */
    val pageIndex: Int? = null,
) {
    init {
        require(
            if (kind == PageSourceKind.PDF) pageIndex != null && pageIndex >= 0
            else pageIndex == null,
        ) {
            "Invalid page $pageIndex of a $kind"
        }
    }
}

/** Stored by [name], so an entry is never renamed. */
enum class PageSourceKind {
    PDF,
    IMAGE,
}
