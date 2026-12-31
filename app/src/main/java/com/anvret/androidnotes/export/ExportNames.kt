package com.anvret.androidnotes.export

/** File systems allow 255 bytes. This leaves room for the page number and the extension. */
private const val MAX_TITLE_BYTES = 200

private const val UNSAFE_CHARACTERS = "\\/:*?\"<>|"

/** The texts of the file names, in the language of the user. */
class ExportNames(
    /** Used when nothing is left of the title of a notebook. */
    private val untitled: String,
    /** The name of the file of one page, from the title of the notebook and the page number. */
    private val ofPage: (title: String, pageNumber: Int) -> String,
) {
    /** The name of the PDF of a notebook, or of its page [pageNumber]. Any system accepts it. */
    fun fileName(title: String, pageNumber: Int?): String {
        val safeTitle = safe(title).ifEmpty { untitled }
        val name = if (pageNumber == null) safeTitle else ofPage(safeTitle, pageNumber)
        return "$name.pdf"
    }

    private fun safe(title: String): String {
        val result = StringBuilder()
        var bytes = 0
        for (codePoint in title.codePoints()) {
            val isUnsafe =
                Character.isISOControl(codePoint) ||
                    Character.getType(codePoint) == Character.SURROGATE.toInt() ||
                    codePoint.toChar().code == codePoint && codePoint.toChar() in UNSAFE_CHARACTERS
            val character = if (isUnsafe) " " else String(Character.toChars(codePoint))
            bytes += character.toByteArray().size
            if (bytes > MAX_TITLE_BYTES) break
            result.append(character)
        }
        // A name that starts with a dot is hidden, one that ends with a dot is refused by Windows.
        return result.replace(Regex("\\s+"), " ").trim { it == ' ' || it == '.' }
    }
}
