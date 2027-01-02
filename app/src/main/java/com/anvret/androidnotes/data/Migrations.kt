package com.anvret.androidnotes.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * From version 1 to version 2 of the database: the size and the source of a page, the assets it
 * uses (ADR 0004), and the purge marks (ADR 0006). No row is moved or deleted.
 *
 * The sizes are those that version 1 computed from the format. They are written here again so that
 * this migration never changes, even if `PageFormat` does. A page with another format, which
 * version 1 could not read, has no size: `NOT NULL` then stops the migration, and the database
 * stays as it was.
 */
internal val MIGRATION_1_2_SQL =
    listOf(
        "ALTER TABLE `page` ADD COLUMN `widthMm` REAL NOT NULL DEFAULT 0",
        "ALTER TABLE `page` ADD COLUMN `heightMm` REAL NOT NULL DEFAULT 0",
        "ALTER TABLE `page` ADD COLUMN `sourceHash` TEXT",
        "ALTER TABLE `page` ADD COLUMN `sourceKind` TEXT",
        "ALTER TABLE `page` ADD COLUMN `sourcePageIndex` INTEGER",
        """
        UPDATE `page` SET
            `widthMm` = CASE `format` || ' ' || `orientation`
                WHEN 'A4 PORTRAIT' THEN 210.0
                WHEN 'A4 LANDSCAPE' THEN 297.0
                WHEN 'A5 PORTRAIT' THEN 148.0
                WHEN 'A5 LANDSCAPE' THEN 210.0
                WHEN 'LETTER PORTRAIT' THEN 215.9
                WHEN 'LETTER LANDSCAPE' THEN 279.4
            END,
            `heightMm` = CASE `format` || ' ' || `orientation`
                WHEN 'A4 PORTRAIT' THEN 297.0
                WHEN 'A4 LANDSCAPE' THEN 210.0
                WHEN 'A5 PORTRAIT' THEN 210.0
                WHEN 'A5 LANDSCAPE' THEN 148.0
                WHEN 'LETTER PORTRAIT' THEN 279.4
                WHEN 'LETTER LANDSCAPE' THEN 215.9
            END
        """
            .trimIndent(),
        "CREATE TABLE IF NOT EXISTS `page_asset` (`pageId` TEXT NOT NULL, `hash` TEXT NOT NULL, " +
            "PRIMARY KEY(`pageId`, `hash`), FOREIGN KEY(`pageId`) REFERENCES `page`(`id`) " +
            "ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_page_asset_hash` ON `page_asset` (`hash`)",
        "CREATE TABLE IF NOT EXISTS `purged_notebook` (`notebookId` TEXT NOT NULL, " +
            "`purgedAt` INTEGER NOT NULL, PRIMARY KEY(`notebookId`))",
    )

/** Android runs it in one transaction: it is done completely or not at all. */
internal object Migration1To2 : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = MIGRATION_1_2_SQL.forEach(db::execSQL)
}
