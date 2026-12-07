package pl.snowdog.kiosk

internal enum class KioskSetting(val defaultValue: Any) {
    URL(""),
    PIN(""),
    ALLOWED_ORIGIN(""),
    ADVANCED_FEATURES_DISABLED(false),
    DIAGNOSTIC_MODE(false),
    KIOSK_TOKEN(""),
    KIOSK_LOCATION(""),
    KIOSK_DEVICE_NAME(""),
    PRINTER_HOST(""),
    PRINTER_PORT(9100),
    RELOAD_TIME("02:00"),
    AUDIO_VOLUME(-1f);

    fun read(value: Any?): Any? = when (this) {
        URL -> (value as? String)?.trim()?.let { url ->
            when {
                url.startsWith("http://", ignoreCase = true) -> "https://${url.substring(7)}"
                url.isEmpty() || "://" in url -> url
                else -> "https://$url"
            }
        }
        PIN -> (value as? String)?.takeIf { it.isNotEmpty() && it.all { digit -> digit in '0'..'9' } }
        ALLOWED_ORIGIN -> (value as? String)?.trim()?.let { KioskSecurity.normalizeHttpsOrigin(it) ?: it }
        AUDIO_VOLUME -> (value as? Number)?.toFloat()?.takeIf { it.isFinite() && it >= 0f }
        else -> when (value) {
            is String -> value.trim().takeIf { defaultValue is String }
            else -> value?.takeIf { defaultValue.javaClass.isInstance(it) }
        }
    }
}

internal data class KioskSettings(val values: Map<KioskSetting, Any>) {
    operator fun get(key: KioskSetting): Any = values[key] ?: key.defaultValue

    val url: String get() = this[KioskSetting.URL] as String
    val pin: String get() = this[KioskSetting.PIN] as String
    val allowedOrigin: String?
        get() = KioskSecurity.normalizeHttpsOrigin(
            (this[KioskSetting.ALLOWED_ORIGIN] as String).ifBlank { KioskSecurity.originOf(url).orEmpty() }
        )
    val token: String get() = this[KioskSetting.KIOSK_TOKEN] as String
    val location: String get() = this[KioskSetting.KIOSK_LOCATION] as String
    val deviceName: String get() = this[KioskSetting.KIOSK_DEVICE_NAME] as String
    val printerHost: String get() = this[KioskSetting.PRINTER_HOST] as String
    val printerPort: Int get() = this[KioskSetting.PRINTER_PORT] as Int
    val reloadTime: String get() = this[KioskSetting.RELOAD_TIME] as String
    val audioVolume: Float? get() = (this[KioskSetting.AUDIO_VOLUME] as Float).takeIf { it >= 0f }
    val advancedFeaturesDisabled: Boolean get() = this[KioskSetting.ADVANCED_FEATURES_DISABLED] as Boolean
    val diagnosticMode: Boolean get() = this[KioskSetting.DIAGNOSTIC_MODE] as Boolean
    val unsafeMode: Boolean get() = diagnosticMode && !advancedFeaturesDisabled
    val useNativeBridge: Boolean get() = !diagnosticMode && !advancedFeaturesDisabled
    val validPrinterConfig: Boolean
        get() = token.length >= 20 && location.isNotBlank() &&
            KioskSecurity.isValidPrinterHost(printerHost) && KioskSecurity.isValidPrinterPort(printerPort)
    val canOpenUrl: Boolean
        get() = KioskSecurity.normalizeHttpsOrigin(KioskSecurity.originOf(url)) != null &&
            (unsafeMode || KioskSecurity.isAllowedUrl(url, allowedOrigin.orEmpty()))
}

internal data class KioskSettingsSource(
    val local: Map<KioskSetting, Any>,
    val managed: Map<KioskSetting, Any>,
    val overrides: Map<KioskSetting, Any>,
    val managedConfigurationPresent: Boolean = managed.isNotEmpty(),
    val rawManaged: Map<String, Any?> = emptyMap(),
) {
    val requiresSettingsPin: Boolean
        get() = managedConfigurationPresent || effective().pin.isNotEmpty()

    fun effective(): KioskSettings {
        val values = (local + managed + overrides).toMutableMap()
        if (isManagedOrigin() && KioskSetting.ALLOWED_ORIGIN !in managed && KioskSetting.ALLOWED_ORIGIN !in overrides) {
            values.remove(KioskSetting.ALLOWED_ORIGIN)
        }
        return KioskSettings(values)
    }

    fun withEdits(changes: Map<KioskSetting, Any>): KioskSettingsSource {
        val nextLocal = local.toMutableMap()
        val nextOverrides = overrides.toMutableMap()
        for ((key, value) in changes) {
            if (key in managed || key in overrides || (key == KioskSetting.ALLOWED_ORIGIN && isManagedOrigin())) {
                if (value == managed[key]) nextOverrides.remove(key) else nextOverrides[key] = value
            } else {
                nextLocal[key] = value
            }
        }
        return copy(local = nextLocal, overrides = nextOverrides)
    }

    private fun isManagedOrigin(): Boolean = KioskSetting.URL in managed || KioskSetting.URL in overrides
}
