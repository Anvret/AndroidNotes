package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import com.anvret.androidnotes.model.ToolbarPosition
import kotlinx.coroutines.flow.first

private val POSITION_X = floatPreferencesKey("toolbarX")
private val POSITION_Y = floatPreferencesKey("toolbarY")

/** Keeps the toolbar in [preferences]. A missing or impossible position is read as the default. */
class DataStoreToolbarRepository(private val preferences: DataStore<Preferences>) :
    ToolbarRepository {
    override suspend fun position(): ToolbarPosition {
        val saved = preferences.data.first()
        val x = saved[POSITION_X]
        val y = saved[POSITION_Y]
        // Not a number is in no range.
        val valid =
            x != null && y != null && x in ToolbarPosition.RANGE && y in ToolbarPosition.RANGE
        return if (valid) ToolbarPosition(x, y) else ToolbarPosition.DEFAULT
    }

    override suspend fun savePosition(position: ToolbarPosition) {
        preferences.edit {
            it[POSITION_X] = position.x
            it[POSITION_Y] = position.y
        }
    }
}
