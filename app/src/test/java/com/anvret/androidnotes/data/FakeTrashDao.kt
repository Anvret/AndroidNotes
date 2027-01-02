package com.anvret.androidnotes.data

import java.util.UUID

/**
 * The purge on the rows of [dao]. Like the real one, each transaction is done entirely or not at
 * all.
 *
 * @param beforeWrite called before each write: if it throws, the app is killed there
 */
internal class FakeTrashDao(
    private val dao: FakeNotebookDao,
    private val beforeWrite: () -> Unit = {},
) : TrashDao {
    override suspend fun startPurge(deletedBefore: Long, now: Long) = transaction {
        super.startPurge(deletedBefore, now)
    }

    override suspend fun startPurgeOf(id: UUID, now: Long) = transaction {
        super.startPurgeOf(id, now)
    }

    private suspend fun transaction(block: suspend () -> Unit) {
        val notebooks = dao.notebooks.toMap()
        val marks = dao.purged.toMap()
        var isDone = false
        try {
            block()
            isDone = true
        } finally {
            if (!isDone) {
                dao.notebooks.clear()
                dao.notebooks += notebooks
                dao.purged.clear()
                dao.purged += marks
            }
        }
    }

    override suspend fun setPurgeStarted(deletedBefore: Long, now: Long) {
        beforeWrite()
        for ((id, row) in dao.notebooks.toMap()) {
            if ((row.deletedAt ?: continue) in 1..<deletedBefore) start(id, now)
        }
    }

    override suspend fun setPurgeStartedOf(id: UUID, now: Long) {
        beforeWrite()
        if (dao.notebooks[id]?.deletedAt != PURGE_STARTED) start(id, now)
    }

    private fun start(id: UUID, now: Long) {
        dao.notebooks.computeIfPresent(id) { _, row ->
            row.copy(deletedAt = PURGE_STARTED, updatedAt = maxOf(now, row.updatedAt + 1))
        }
    }

    override suspend fun markStartedPurges(now: Long) {
        beforeWrite()
        for (id in notebooksToPurge()) dao.purged.putIfAbsent(id, now)
    }

    override suspend fun insertMark(mark: PurgedNotebookEntity) {
        beforeWrite()
        dao.purged.putIfAbsent(mark.notebookId, mark.purgedAt)
    }

    override suspend fun notebooksToPurge() =
        dao.notebooks.values.filter { it.deletedAt == PURGE_STARTED }.map { it.id }

    override suspend fun pageIds(notebookId: UUID) = dao.allPages(notebookId).map { it.id }

    override suspend fun deleteNotebook(id: UUID) {
        beforeWrite()
        if (dao.notebooks[id]?.deletedAt != PURGE_STARTED || id !in dao.purged) return
        dao.notebooks -= id
        val pages = dao.allPages(id).map { it.id }.toSet()
        dao.pages.value -= pages
        dao.assets.removeAll { it.pageId in pages }
    }
}
