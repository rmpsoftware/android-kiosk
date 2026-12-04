import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import pl.snowdog.kiosk.KioskSettingsStore
import pl.snowdog.kiosk.applyVolume

class VolumeResetWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        KioskSettingsStore(applicationContext).read().effective().applyVolume(applicationContext)
        return Result.success()
    }
}
