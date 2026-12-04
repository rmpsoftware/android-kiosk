package pl.snowdog.kiosk

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.snackbar.Snackbar
import pl.snowdog.kiosk.databinding.ActivityMainBinding
import java.util.Calendar
import java.util.Locale


class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var sharedPref: SharedPreferences
    private var settingsOpen = false
    private val webViewLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            showSettings()
        } else {
            finish()
        }
    }

    private companion object {
        const val STATE_SETTINGS_OPEN = "settings_open"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sharedPref = getSharedPreferences(getString(R.string.storage_key), MODE_PRIVATE)
        val url = sharedPref.getString(getString(R.string.url_key), "")
        val pin = sharedPref.getString(getString(R.string.pin_key), "")

        if (url.isNullOrBlank() || pin.isNullOrBlank() || savedInstanceState?.getBoolean(STATE_SETTINGS_OPEN) == true) {
            showSettings()
        } else if (savedInstanceState == null) {
            applySavedVolume()
            openWebView()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SETTINGS_OPEN, settingsOpen)
    }

    private fun showSettings() {
        settingsOpen = true
        if (::binding.isInitialized) {
            binding.root.visibility = View.VISIBLE
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // targetSdk 35 enforces edge-to-edge: keep the form clear of system bars and the keyboard
        ViewCompat.setOnApplyWindowInsetsListener(binding.nestedScrollView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }

        val url = sharedPref.getString(getString(R.string.url_key), "")
        val pin = sharedPref.getString(getString(R.string.pin_key), "")
        initSettings(url, pin)
    }

    private fun initSettings(url: String?, pin: String?) {
        binding.txtUrl.editText?.setText(url)
        binding.txtPin.editText?.setText(pin)
        binding.txtPinConfirm.editText?.setText(pin)
        val allowedOrigin = sharedPref.getString(
            getString(R.string.allowed_origin_key),
            KioskSecurity.originOf(url) ?: "https://app.example.com"
        )
        binding.txtAllowedOrigin.editText?.setText(allowedOrigin)
        binding.txtKioskToken.editText?.setText(
            sharedPref.getString(getString(R.string.kiosk_token_key), "")
        )
        binding.txtKioskLocation.editText?.setText(
            sharedPref.getString(getString(R.string.kiosk_location_key), "")
        )
        binding.txtPrinterHost.editText?.setText(
            sharedPref.getString(getString(R.string.printer_host_key), "")
        )
        binding.txtPrinterPort.editText?.setText(
            sharedPref.getInt(getString(R.string.printer_port_key), 9100).toString()
        )
        binding.cbDiagnosticMode.isChecked = sharedPref.getBoolean(
            getString(R.string.diagnostic_mode_key), false
        )
        val time = sharedPref.getString(getString(R.string.reload_time), RefreshScheduler.DEFAULT_RELOAD_TIME)
        binding.ttReloadTime.setText(time)

        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        binding.sbAudioVolume.valueTo = maxVolume
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        val audio = sharedPref.getFloat(getString(R.string.audio_volume), current).coerceIn(0f, maxVolume)
        binding.sbAudioVolume.value = audio
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, audio.toInt(), 0)

        binding.btOpenUrl.setOnClickListener { saveSettingsAndOpenWebView() }

        binding.ttReloadTime.setOnClickListener {
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val minute = cal.get(Calendar.MINUTE)

            val picker = TimePickerDialog(
                this,
                { _, h, m -> binding.ttReloadTime.setText(String.format(Locale.ROOT, "%02d:%02d", h, m)) },
                hour, minute, true
            )
            picker.show()
        }

        binding.sbAudioVolume.addOnChangeListener { _, value, _ ->
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                value.toInt(),
                AudioManager.FLAG_SHOW_UI
            )
            sharedPref.edit(commit = true) {
                putFloat(getString(R.string.audio_volume), value)
            }
        }

    }

    private fun showValidationError(message: Int, anchorId: Int) {
        val snack = Snackbar.make(binding.content, message, Snackbar.LENGTH_SHORT)
        val layoutParams = snack.view.layoutParams as CoordinatorLayout.LayoutParams
        layoutParams.anchorId = anchorId //Id for your bottomNavBar or TabLayout
        layoutParams.anchorGravity = Gravity.BOTTOM
        layoutParams.gravity = Gravity.BOTTOM
        layoutParams.topMargin = 10
        snack.view.layoutParams = layoutParams
        snack.show()
    }

    private fun saveSettingsAndOpenWebView() {
        var url = binding.txtUrl.editText?.text.toString().trim()
        val pin = binding.txtPin.editText?.text.toString()
        val pinConfirm = binding.txtPinConfirm.editText?.text.toString()
        val allowedOrigin = KioskSecurity.normalizeHttpsOrigin(binding.txtAllowedOrigin.editText?.text.toString())
        val kioskToken = binding.txtKioskToken.editText?.text.toString().trim()
        val kioskLocation = binding.txtKioskLocation.editText?.text.toString().trim()
        val printerHost = binding.txtPrinterHost.editText?.text.toString().trim()
        val printerPort = binding.txtPrinterPort.editText?.text.toString().toIntOrNull()
        val diagnosticMode = binding.cbDiagnosticMode.isChecked
        val reloadTime = binding.ttReloadTime.text.toString().trim().ifEmpty { RefreshScheduler.DEFAULT_RELOAD_TIME }

        if (url.isBlank()) {
            showValidationError(R.string.url_wrong, R.id.txtUrl)
            return
        }
        if (pin.isBlank()) {
            showValidationError(R.string.pin_wrong, R.id.txtPin)
            return
        }
        if (pin != pinConfirm) {
            showValidationError(R.string.pin_mismatch, R.id.txtPinConfirm)
            return
        }

        if (!url.startsWith("http")) {
            url = "https://$url"
        } else if (url.startsWith("http://")) {
            url = "https://${url.removePrefix("http://")}"
        }
        if (allowedOrigin == null || (!diagnosticMode && !KioskSecurity.isAllowedUrl(url, allowedOrigin))) {
            showValidationError(R.string.url_wrong, R.id.txtAllowedOrigin)
            return
        }
        if (!diagnosticMode && (
                kioskToken.length < 20 ||
                    kioskLocation.isBlank() ||
                    !KioskSecurity.isValidPrinterHost(printerHost) ||
                    printerPort == null ||
                    !KioskSecurity.isValidPrinterPort(printerPort)
                )
        ) {
            showValidationError(R.string.print_config_invalid, R.id.txtKioskToken)
            return
        }
        if (RefreshScheduler.parseReloadTime(reloadTime) == null) {
            showValidationError(R.string.reload_time_wrong, R.id.ttReloadTimeLayout)
            return
        }

        sharedPref.edit(commit = true) {
            putString(getString(R.string.url_key), url)
            putString(getString(R.string.pin_key), pin)
            putString(getString(R.string.allowed_origin_key), allowedOrigin)
            putString(getString(R.string.kiosk_token_key), kioskToken)
            putString(getString(R.string.kiosk_location_key), kioskLocation)
            putString(getString(R.string.printer_host_key), printerHost)
            putInt(getString(R.string.printer_port_key), printerPort ?: 9100)
            putBoolean(getString(R.string.diagnostic_mode_key), diagnosticMode)
            putString(getString(R.string.reload_time), reloadTime)
        }
        openWebView()
    }

    private fun openWebView() {
        settingsOpen = false
        if (::binding.isInitialized) {
            binding.root.visibility = View.INVISIBLE
        }
        webViewLauncher.launch(Intent(this, WebviewActivity::class.java))
    }

    private fun applySavedVolume() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        val volume = sharedPref.getFloat(getString(R.string.audio_volume), current)
        val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume.toInt().coerceIn(0, maximum), 0)
    }
}
