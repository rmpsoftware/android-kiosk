package pl.snowdog.kiosk

import android.content.Context
import android.content.RestrictionsManager
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.UserManager

internal fun KioskSettings.applyVolume(context: Context) {
    val volume = audioVolume ?: return
    val audio = context.getSystemService(AudioManager::class.java)
    val stream = AudioManager.STREAM_MUSIC
    audio.setStreamVolume(stream, volume.toInt().coerceIn(0, audio.getStreamMaxVolume(stream)), 0)
}

internal class KioskSettingsStore(context: Context) {
    val preferences = context.getSharedPreferences(context.getString(R.string.storage_key), Context.MODE_PRIVATE)
    private val restrictions = context.getSystemService(RestrictionsManager::class.java)

    @Suppress("DEPRECATION")
    fun read(): KioskSettingsSource {
        val local = preferences.all
        val restrictionsBundle = restrictions?.applicationRestrictions
        val rawManaged = restrictionsBundle?.let { bundle ->
            (bundle.keySet() - UserManager.KEY_RESTRICTIONS_PENDING)
                .associateWith { bundle.get(it) }
        }.orEmpty()
        return KioskSettingsSource(
            local = readValues { local[it.name] },
            managed = readValues { rawManaged[it.name] },
            overrides = readValues { local[overrideKey(it)] },
            managedConfigurationPresent = KioskSetting.entries.any { it.name in rawManaged },
            rawManaged = rawManaged,
        )
    }

    fun save(source: KioskSettingsSource): Boolean {
        val editor = preferences.edit()
        for (key in KioskSetting.entries) {
            source.local[key]?.let { editor.putValue(key.name, it) }
            val override = source.overrides[key]
            if (override == null) editor.remove(overrideKey(key)) else editor.putValue(overrideKey(key), override)
        }
        return editor.commit()
    }

    private fun readValues(get: (KioskSetting) -> Any?): Map<KioskSetting, Any> = buildMap {
        for (key in KioskSetting.entries) {
            key.read(get(key))?.let { put(key, it) }
        }
    }

    private fun overrideKey(key: KioskSetting): String = "LOCAL_OVERRIDE_${key.name}"

    private fun SharedPreferences.Editor.putValue(key: String, value: Any) {
        when (value) {
            is String -> putString(key, value)
            is Int -> putInt(key, value)
            is Float -> putFloat(key, value)
            is Boolean -> putBoolean(key, value)
            else -> error("Unsupported kiosk setting type for $key")
        }
    }
}
