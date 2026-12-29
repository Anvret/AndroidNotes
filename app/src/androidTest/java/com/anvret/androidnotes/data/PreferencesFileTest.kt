package com.anvret.androidnotes.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** On the device because DataStore cannot replace an existing file on a Windows JVM. */
@RunWith(AndroidJUnit4::class)
class PreferencesFileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "${UUID.randomUUID()}.preferences_pb")

    @After
    fun tearDown() {
        file.delete()
    }

    @Test
    fun aCorruptedFileIsReplacedForGood() {
        file.writeBytes(byteArrayOf(-1, -1, -1))

        val first = readDeviceId()
        val second = readDeviceId()

        assertEquals(first, second)
    }

    /** Opens the file, as a new launch of the app does. */
    private fun readDeviceId(): UUID = runBlocking {
        val job = Job()
        try {
            DeviceIdStore(openPreferences(CoroutineScope(Dispatchers.IO + job)) { file }).get()
        } finally {
            job.cancelAndJoin()
        }
    }
}
