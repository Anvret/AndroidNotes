package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.StrokeTool

/** What the stylus does. [strokeTool] is the ink it leaves, or null if it leaves none. */
enum class Tool(val strokeTool: StrokeTool? = null) {
    PEN(StrokeTool.PEN),
    HIGHLIGHTER(StrokeTool.HIGHLIGHTER),
    ERASER,
    LASSO,
}
