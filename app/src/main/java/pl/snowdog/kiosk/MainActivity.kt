package pl.snowdog.kiosk

import android.app.Activity
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.google.android.material.snackbar.Snackbar
import pl.snowdog.kiosk.databinding.ActivityMainBinding
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsStore: KioskSettingsStore
    private lateinit var formSettings: KioskSettings
    private var formVolume = 0f
    private var settingsOpen = false
    private var settingsAuthorized = false
    private var resetOverrides = false

    private val policyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshManagedConfiguration()
        }
    }

    private val webViewLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            settingsAuthorized = true
            showSettings()
        } else {
            finish()
        }
    }

    private companion object {
        const val STATE_SETTINGS_OPEN = "settings_open"
        const val STATE_SETTINGS_AUTHORIZED = "settings_authorized"
        const val STATE_RESET_OVERRIDES = "reset_overrides"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = KioskSettingsStore(this)
        settingsAuthorized = savedInstanceState?.getBoolean(STATE_SETTINGS_AUTHORIZED) == true
        resetOverrides = savedInstanceState?.getBoolean(STATE_RESET_OVERRIDES) == true
        val settingsWereOpen = savedInstanceState?.getBoolean(STATE_SETTINGS_OPEN) == true
        if (savedInstanceState != null && !settingsWereOpen) return

        val source = settingsStore.read()
        if (!settingsAuthorized && source.requiresSettingsPin) {
            openWebView()
        } else {
            showSettings(source)
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this, policyReceiver, IntentFilter(Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onResume() {
        super.onResume()
        refreshManagedConfiguration()
    }

    override fun onStop() {
        unregisterReceiver(policyReceiver)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SETTINGS_OPEN, settingsOpen)
        outState.putBoolean(STATE_SETTINGS_AUTHORIZED, settingsAuthorized)
        outState.putBoolean(STATE_RESET_OVERRIDES, resetOverrides)
    }

    private fun refreshManagedConfiguration() {
        if (!settingsOpen) return

        val source = settingsStore.read()
        if (!settingsAuthorized && source.requiresSettingsPin) {
            openWebView()
        } else {
            showManagedValues(source)
        }
    }

    private fun showSettings(source: KioskSettingsSource = settingsStore.read()) {
        settingsOpen = true
        if (!::binding.isInitialized) {
            binding = ActivityMainBinding.inflate(layoutInflater)
            setContentView(binding.root)
            ViewCompat.setOnApplyWindowInsetsListener(binding.nestedScrollView) { view, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
                insets
            }
            initControls()
        }
        binding.root.visibility = View.VISIBLE
        populateSettings(source)
    }

    private fun initControls() {
        val audioManager = getSystemService(AudioManager::class.java)
        binding.sbAudioVolume.valueTo = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        binding.sbAudioVolume.addOnChangeListener { _, value, fromUser ->
            if (fromUser) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value.toInt(), AudioManager.FLAG_SHOW_UI)
        }
        binding.cbDisableAdvanced.setOnCheckedChangeListener { _, disabled ->
            binding.advancedFields.isVisible = !disabled
            binding.cbDiagnosticMode.isVisible = !disabled
        }
        binding.btOpenUrl.setOnClickListener { saveSettingsAndOpenWebView() }
        binding.btResetOverrides.setOnClickListener {
            resetOverrides = true
            populateSettings()
            Snackbar.make(binding.root, R.string.overrides_reset_preview, Snackbar.LENGTH_LONG).show()
        }
        binding.ttReloadTime.setOnClickListener {
            val now = Calendar.getInstance()
            val (hour, minute) = RefreshScheduler.parseReloadTime(binding.ttReloadTime.text.toString())
                ?: (now.get(Calendar.HOUR_OF_DAY) to now.get(Calendar.MINUTE))
            TimePickerDialog(
                this,
                { _, h, m -> binding.ttReloadTime.setText(String.format(Locale.ROOT, "%02d:%02d", h, m)) },
                hour, minute, true,
            ).show()
        }
    }

    private fun populateSettings(source: KioskSettingsSource = settingsStore.read()) {
        showManagedValues(source)
        formSettings = if (resetOverrides) source.copy(overrides = emptyMap()).effective() else source.effective()
        with(binding) {
            txtUrl.editText?.setText(formSettings.url)
            txtPin.editText?.setText(formSettings.pin)
            txtPinConfirm.editText?.setText(formSettings.pin)
            txtAllowedOrigin.editText?.setText(formSettings[KioskSetting.ALLOWED_ORIGIN] as String)
            txtKioskToken.editText?.setText(formSettings.token)
            txtKioskLocation.editText?.setText(formSettings.location)
            txtKioskDeviceName.editText?.setText(formSettings.deviceName)
            txtPrinterHost.editText?.setText(formSettings.printerHost)
            txtPrinterPort.editText?.setText(formSettings.printerPort.toString())
            cbDiagnosticMode.isChecked = formSettings.diagnosticMode
            cbDisableAdvanced.isChecked = formSettings.advancedFeaturesDisabled
            advancedFields.isVisible = !formSettings.advancedFeaturesDisabled
            cbDiagnosticMode.isVisible = !formSettings.advancedFeaturesDisabled
            ttReloadTime.setText(formSettings.reloadTime)
            btResetOverrides.isVisible = source.overrides.isNotEmpty() && !resetOverrides
            val current = getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)
            formVolume = (formSettings.audioVolume ?: current.toFloat()).coerceIn(0f, sbAudioVolume.valueTo)
            sbAudioVolume.value = formVolume
        }
    }

    private fun showManagedValues(source: KioskSettingsSource) = with(binding) {
        val values = source.rawManaged
        tvManagedConfiguration.isVisible = values.isNotEmpty()
        tvManagedValues.isVisible = values.isNotEmpty()
        tvManagedValues.text = buildList {
            for (key in KioskSetting.entries) {
                if (key.name !in values) continue
                val rawValue = values[key.name]
                val displayValue = when {
                    rawValue == null || rawValue is String && rawValue.isBlank() ->
                        getString(R.string.mdm_value_empty)
                    key == KioskSetting.PIN || key == KioskSetting.KIOSK_TOKEN ->
                        getString(R.string.mdm_value_masked)
                    rawValue is String || rawValue is Number || rawValue is Boolean -> rawValue.toString()
                    else -> rawValue.javaClass.simpleName
                }
                val value = if (key in source.managed) displayValue
                else getString(R.string.mdm_value_invalid, displayValue)
                add(getString(R.string.mdm_value, key.name, value))
            }
            val unknownKeys = values.keys - KioskSetting.entries.map { it.name }.toSet()
            for (key in unknownKeys.sorted()) {
                add(getString(R.string.mdm_unknown_key, key))
            }
        }.joinToString("\n")
    }

    private fun saveSettingsAndOpenWebView() {
        val pin = binding.txtPin.editText?.text.toString()
        if (pin != binding.txtPinConfirm.editText?.text.toString()) {
            showValidationError(R.string.pin_mismatch, R.id.txtPinConfirm)
            return
        }
        if (pin != formSettings.pin && KioskSetting.PIN.read(pin) == null) {
            showValidationError(R.string.pin_wrong, R.id.txtPin)
            return
        }
        val draft = buildMap {
            put(KioskSetting.URL, binding.txtUrl.editText?.text.toString())
            put(KioskSetting.PIN, pin)
            put(KioskSetting.ALLOWED_ORIGIN, binding.txtAllowedOrigin.editText?.text.toString())
            put(KioskSetting.KIOSK_TOKEN, binding.txtKioskToken.editText?.text.toString())
            put(KioskSetting.KIOSK_LOCATION, binding.txtKioskLocation.editText?.text.toString())
            put(KioskSetting.KIOSK_DEVICE_NAME, binding.txtKioskDeviceName.editText?.text.toString())
            put(KioskSetting.PRINTER_HOST, binding.txtPrinterHost.editText?.text.toString())
            put(KioskSetting.PRINTER_PORT, binding.txtPrinterPort.editText?.text.toString().toIntOrNull() ?: 0)
            put(KioskSetting.DIAGNOSTIC_MODE, binding.cbDiagnosticMode.isChecked)
            put(KioskSetting.ADVANCED_FEATURES_DISABLED, binding.cbDisableAdvanced.isChecked)
            put(KioskSetting.RELOAD_TIME, binding.ttReloadTime.text.toString())
            if (binding.sbAudioVolume.value != formVolume) put(KioskSetting.AUDIO_VOLUME, binding.sbAudioVolume.value)
        }
        val changes = buildMap {
            for ((key, rawValue) in draft) {
                val value = key.read(rawValue) ?: continue
                if (value != formSettings[key]) put(key, value)
            }
        }
        val source = settingsStore.read().let { if (resetOverrides) it.copy(overrides = emptyMap()) else it }
        val updated = source.withEdits(changes)
        val settings = updated.effective()
        val validationError = when {
            settings.pin.isEmpty() -> R.string.pin_wrong to R.id.txtPin
            settings.url.isBlank() -> R.string.url_wrong to R.id.txtUrl
            !settings.canOpenUrl -> R.string.url_wrong to R.id.txtAllowedOrigin
            settings.useNativeBridge && !settings.validPrinterConfig ->
                R.string.print_config_invalid to R.id.txtKioskToken
            RefreshScheduler.parseReloadTime(settings.reloadTime) == null ->
                R.string.reload_time_wrong to R.id.ttReloadTimeLayout
            else -> null
        }
        if (validationError != null) {
            showValidationError(validationError.first, validationError.second)
            return
        }
        if (!settingsStore.save(updated)) {
            Snackbar.make(binding.root, R.string.settings_save_error, Snackbar.LENGTH_LONG).show()
            return
        }
        openWebView()
    }

    private fun showValidationError(message: Int, anchorId: Int) {
        val snack = Snackbar.make(binding.content, message, Snackbar.LENGTH_SHORT)
        val layoutParams = snack.view.layoutParams as CoordinatorLayout.LayoutParams
        layoutParams.anchorId = anchorId
        layoutParams.anchorGravity = Gravity.BOTTOM
        layoutParams.gravity = Gravity.BOTTOM
        snack.show()
    }

    private fun openWebView() {
        settingsOpen = false
        settingsAuthorized = false
        resetOverrides = false
        if (::binding.isInitialized) binding.root.visibility = View.INVISIBLE
        webViewLauncher.launch(Intent(this, WebviewActivity::class.java))
    }
}
