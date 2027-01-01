package com.anvret.androidnotes.data.backup

import com.anvret.androidnotes.data.PageStrokes
import com.anvret.androidnotes.data.merge.RandomCopies
import com.anvret.androidnotes.data.merge.lastChangeAt
import com.anvret.androidnotes.data.merge.mergeNotebooks
import com.anvret.androidnotes.data.merge.mergePages
import com.anvret.androidnotes.data.strokes.assetHash
import com.anvret.androidnotes.model.AssetHash
import com.anvret.androidnotes.model.PageSource
import java.util.UUID
import kotlin.random.Random

/**
 * Notebooks as the app can leave them: with deleted pages, imported ones, erased strokes, images,
 * empty pages, and some in the trash.
 *
 * @param assets the two assets that they use
 */
internal class RandomNotebooks(private val random: Random, private val assets: List<AssetHash>) {
    private val copies = RandomCopies(random)

    fun notebooks(count: Int): List<NotebookContent> = List(count) { notebook(it) }

    private fun notebook(number: Int): NotebookContent {
        val id = UUID(0x7000, number.toLong())
        val states =
            (1..random.nextInt(1, 5)).map { pageNumber ->
                val state = copies.pageState(pageNumber)
                // Ink newer than the deletion of its page: the app never leaves that.
                val (page, content) = mergePages(state, state)
                val source = page.source?.let { PageSource(real(it.hash), it.kind, it.pageIndex) }
                val images = content.images.map { it.copy(assetHash = real(it.assetHash)) }
                page.copy(
                    id = UUID(0x6100L + number, pageNumber.toLong()),
                    notebookId = id,
                    source = source,
                ) to content.copy(images = images)
            }
        val row = copies.notebook().copy(id = id)
        val lastInkAt = states.mapNotNull { it.second.lastChangeAt }.maxOrNull()
        return NotebookContent(
            mergeNotebooks(row, row, lastInkAt),
            states.associate { (page, content) ->
                page.id to (page to PageStrokes(content.strokes, images = content.images))
            },
        )
    }

    private fun real(hash: AssetHash) = assets[if (hash == assetHash(0)) 0 else 1]
}
