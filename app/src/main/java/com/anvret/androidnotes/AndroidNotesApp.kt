package com.anvret.androidnotes

import android.app.Application
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AndroidNotesApp : Application() {
    lateinit var container: AppContainer
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        scope.launch {
            try {
                container.deviceIdStore.get()
            } catch (e: IOException) {
                // Not fatal: the first entity to need the ID tries again.
                Log.w("AndroidNotesApp", "Could not create the device ID", e)
            }
        }
        scope.launch {
            try {
                container.trashPurge.purgeExpired()
            } catch (e: IOException) {
                // Not fatal: the next start tries again.
                Log.w("AndroidNotesApp", "Could not purge the trash", e)
            }
        }
    }
}
