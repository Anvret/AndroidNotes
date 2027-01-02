package com.anvret.androidnotes.data

import com.anvret.androidnotes.model.PageBackground
import com.anvret.androidnotes.model.PageFormat
import com.anvret.androidnotes.model.PageOrientation
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

private val PAGE_ORDER = compareBy<PageEntity>({ it.orderKey }, { it.id.toString() })

/** Only what the page actions need: the other flows are empty and the other functions fail. */
internal class FakeNotebookDao : NotebookDao by emptyDao() {
    val notebooks = mutableMapOf<UUID, NotebookEntity>()
    val pages = MutableStateFlow(emptyMap<UUID, PageEntity>())

    var beforeInsertPage: suspend (PageEntity) -> Unit = {}
    var beforeUpdatePage: () -> Unit = {}

    override fun pages(notebookId: UUID): Flow<List<PageEntity>> = pages.map { all ->
        all.values.inOrder(notebookId).filter { it.deletedAt == null }
    }

    override suspend fun insert(notebook: NotebookEntity, firstPage: PageEntity) {
        notebooks[notebook.id] = notebook
        pages.value += firstPage.id to firstPage
    }

    override suspend fun delete(id: UUID, now: Long) {
        notebooks[id] = notebooks.getValue(id).copy(deletedAt = now)
    }

    override suspend fun notebook(id: UUID): NotebookEntity? = notebooks[id]

    override suspend fun page(id: UUID): PageEntity? = pages.value[id]

    override suspend fun allPages(notebookId: UUID): List<PageEntity> =
        pages.value.values.inOrder(notebookId)

    /** The rows of `page_asset`. */
    val assets = mutableSetOf<PageAssetEntity>()

    override suspend fun hasAssets(pageId: UUID) = assets.any { it.pageId == pageId }

    override suspend fun assetsOf(pageId: UUID) =
        assets.filter { it.pageId == pageId }.map { it.hash }

    /** The dates of `purged_notebook`, by ID. */
    val purged = mutableMapOf<UUID, Long>()

    override suspend fun purgedNotebooks() = purged.keys.toList()

    override suspend fun isPurged(id: UUID) = id in purged

    override suspend fun allNotebooks() = notebooks.values.toList()

    override suspend fun insertPage(page: PageEntity, assets: List<PageAssetEntity>) {
        beforeInsertPage(page)
        this.assets += assets
        pages.value += page.id to page
    }

    override suspend fun updatePage(page: PageEntity): Int {
        beforeUpdatePage()
        if (page.id !in pages.value) return 0
        pages.value += page.id to page
        return 1
    }

    /** Called before each write of the merge, except those of the pages. */
    var beforeWriteNotebook: () -> Unit = {}

    override suspend fun insertNotebook(notebook: NotebookEntity) {
        beforeWriteNotebook()
        check(notebook.id !in notebooks)
        notebooks[notebook.id] = notebook
    }

    override suspend fun replaceNotebook(
        id: UUID,
        seenUpdatedAt: Long,
        title: String,
        defaultFormat: PageFormat,
        defaultOrientation: PageOrientation,
        defaultBackground: PageBackground,
        createdAt: Long,
        updatedAt: Long,
        deletedAt: Long?,
        deviceId: UUID,
    ): Int {
        beforeWriteNotebook()
        if (notebooks[id]?.updatedAt != seenUpdatedAt) return 0
        notebooks[id] =
            NotebookEntity(
                id,
                title,
                defaultFormat,
                defaultOrientation,
                defaultBackground,
                createdAt,
                updatedAt,
                deletedAt,
                deviceId,
            )
        return 1
    }

    private fun Collection<PageEntity>.inOrder(notebookId: UUID): List<PageEntity> = filter {
        it.notebookId == notebookId
    }
        .sortedWith(PAGE_ORDER)
}

private fun emptyDao(): NotebookDao =
    Proxy.newProxyInstance(
        NotebookDao::class.java.classLoader,
        arrayOf(NotebookDao::class.java),
    ) { _, method, _ ->
        if (method.returnType != Flow::class.java) throw UnsupportedOperationException(method.name)
        emptyFlow<Any>()
    } as NotebookDao
