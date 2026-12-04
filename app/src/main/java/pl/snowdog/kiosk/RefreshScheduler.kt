package pl.snowdog.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.Calendar

object RefreshScheduler {
    const val ACTION_REFRESH = "pl.snowdog.kiosk.ACTION_REFRESH"
    const val DEFAULT_RELOAD_TIME = "02:00"
    const val PENDING_REFRESH_KEY = "PENDING_REFRESH"
    private const val REQ_CODE = 1001

    fun parseReloadTime(value: String): Pair<Int, Int>? {
        val parts = value.split(':', limit = 3)
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        return if (hour in 0..23 && minute in 0..59) hour to minute else null
    }

    fun scheduleDailyRefresh(context: Context) {
        val preferences = context.getSharedPreferences(context.getString(R.string.storage_key), Context.MODE_PRIVATE)
        val time = preferences.getString(context.getString(R.string.reload_time), DEFAULT_RELOAD_TIME)
        val (hour, minute) = parseReloadTime(time.orEmpty()) ?: (2 to 0)
        val cal = Calendar.getInstance().apply {
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = refreshIntent(context)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
                return
            } catch (e: SecurityException) {
                Log.w("RefreshScheduler", "Exact alarm unavailable", e)
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(refreshIntent(context))
    }

    private fun refreshIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQ_CODE,
        Intent(context, RefreshReceiver::class.java).setAction(ACTION_REFRESH),
        PendingIntent.FLAG_IMMUTABLE
    )
}
