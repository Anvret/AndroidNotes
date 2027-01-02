package com.anvret.androidnotes.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What can be checked of the migration without Android. `MigrationTest` runs it, on a device. */
class MigrationSqlTest {
    @Test
    fun `the migration creates the tables and indices that Room expects`() {
        val schema = File("schemas/${NotesDatabase::class.java.name}/2.json").readText()
        val created = MIGRATION_1_2_SQL.filter { it.startsWith("CREATE") }

        assertEquals(3, created.size)
        for (sql in created) {
            val expected =
                sql.replace(Regex("(TABLE IF NOT EXISTS|ON) `(page_asset|purged_notebook)`")) {
                    "${it.groupValues[1]} `\${TABLE_NAME}`"
                }
            assertTrue(sql, "\"createSql\": \"$expected\"" in schema)
        }
    }
}
