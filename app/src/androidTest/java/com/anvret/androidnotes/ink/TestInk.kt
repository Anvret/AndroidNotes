package com.anvret.androidnotes.ink

import com.anvret.androidnotes.model.FractionalIndex
import com.anvret.androidnotes.model.Page
import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import com.anvret.androidnotes.model.Stroke
import com.anvret.androidnotes.model.StrokePoints
import com.anvret.androidnotes.model.StrokeTool
import java.util.UUID

/** An A5 portrait page. */
fun testPage(background: PageBackground) =
    Page(
        id = UUID.randomUUID(),
        notebookId = UUID.randomUUID(),
        orderKey = FractionalIndex.between(null, null),
        format = PageFormat.A5,
        orientation = PageOrientation.PORTRAIT,
        background = background,
        createdAt = 0,
        updatedAt = 0,
        deletedAt = null,
        deviceId = UUID.randomUUID(),
    )

/**
 * A stroke through [pointsMm], in millimeters from the top left of the page.
 *
 * @param stepMs the time between two points
 */
fun testStroke(
    vararg pointsMm: Pair<Int, Int>,
    color: Int,
    widthMm: Int = 2,
    tool: StrokeTool = StrokeTool.PEN,
    stepMs: Int = 0,
    opacity: Int? = null,
) =
    Stroke(
        id = UUID.randomUUID(),
        deviceId = UUID.randomUUID(),
        createdAt = 0,
        updatedAt = 0,
        deletedAt = null,
        orderKey = FractionalIndex.between(null, null),
        tool = tool,
        brushVersion = 1,
        color = color,
        width = widthMm * 1000,
        points =
            StrokePoints(
                x = IntArray(pointsMm.size) { pointsMm[it].first * 1000 },
                y = IntArray(pointsMm.size) { pointsMm[it].second * 1000 },
                t = IntArray(pointsMm.size) { it * stepMs },
            ),
        opacity = opacity,
    )
