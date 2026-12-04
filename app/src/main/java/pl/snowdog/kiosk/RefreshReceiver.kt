package pl.snowdog.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit

class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RefreshScheduler.scheduleDailyRefresh(context)
        val preferences = context.getSharedPreferences(context.getString(R.string.storage_key), Context.MODE_PRIVATE)
        preferences.edit {
            putBoolean(RefreshScheduler.PENDING_REFRESH_KEY, true)
        }
        context.sendBroadcast(Intent(RefreshScheduler.ACTION_REFRESH).setPackage(context.packageName))
    }
}

