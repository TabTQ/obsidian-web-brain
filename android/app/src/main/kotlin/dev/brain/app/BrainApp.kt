package dev.brain.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.brain.core.data.CaptureRepository
import dev.brain.core.data.LiveUpdates
import javax.inject.Inject

@HiltAndroidApp
class BrainApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var live: LiveUpdates
    @Inject lateinit var captures: CaptureRepository

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        live.install()
        // Anything captured while offline goes out as soon as the network allows.
        captures.scheduleFlush()
    }
}
