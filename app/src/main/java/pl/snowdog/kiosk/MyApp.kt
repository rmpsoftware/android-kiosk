package pl.snowdog.kiosk

import VolumeResetWorker
import android.app.Application
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager

class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val request = PeriodicWorkRequestBuilder<VolumeResetWorker>(
            15, java.util.concurrent.TimeUnit.MINUTES
        ).build()

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "reset_volume",
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
