package com.anvret.androidnotes.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID

private val DEVICE_ID = stringPreferencesKey("deviceId")

/** The identity of this device, written on every entity it creates (ADR 0001). */
class DeviceIdStore(private val preferences: DataStore<Preferences>) {
    /**
     * Returns the ID, creating it the first time.
     *
     * @throws java.io.IOException if it cannot be read or saved
     */
    suspend fun get(): UUID {
        // Edits run one at a time, so two first calls cannot create two IDs.
        val saved = preferences.edit {
            if (DEVICE_ID !in it) it[DEVICE_ID] = UUID.randomUUID().toString()
        }
        return UUID.fromString(saved[DEVICE_ID])
    }
}
