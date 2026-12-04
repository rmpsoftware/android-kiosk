package pl.snowdog.kiosk

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.webkit.SslErrorHandler
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.snackbar.Snackbar


class WebviewActivity : AppCompatActivity() {
    private lateinit var swipeRefreshLayout: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var reloadOnConnected: ReloadOnConnected
    private lateinit var settingsStore: KioskSettingsStore
    private lateinit var settings: KioskSettings
    private var applyingPolicy = false
    private val allowedOrigin get() = settings.allowedOrigin.orEmpty()
    private var printBridge: GuestRegistrationBridge? = null
    @Volatile private var bridgePageAllowed: Boolean = false
    private val kioskReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED -> applyPolicyChange()
                RefreshScheduler.ACTION_REFRESH -> refreshIfPending()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = KioskSettingsStore(this)
        settings = settingsStore.read().effective()
        setContentView(R.layout.activity_webview)

        webView = findViewById(R.id.webView)
        swipeRefreshLayout = findViewById(R.id.swipe_refresh_layout)
        onBackPressedDispatcher.addCallback(this) {
            if (!applyingPolicy && webView.canGoBack()) webView.goBack()
        }
        showInFullScreen(findViewById(R.id.root))
        settings.applyVolume(this)
        settingsStore.preferences.edit { remove(RefreshScheduler.PENDING_REFRESH_KEY) }
        if (settings.canOpenUrl) {
            setupWebView(settings.url)
            reloadOnConnected = ReloadOnConnected(webView)
            reloadOnConnected.onActivityCreate(this)
            requestCameraPermission()
            initSwipe()
        } else {
            swipeRefreshLayout.isVisible = false
            findViewById<View>(R.id.configurationError).isVisible = true
        }

        RefreshScheduler.scheduleDailyRefresh(this)
        findViewById<View>(R.id.fab).setOnClickListener {
            showDialog()
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            kioskReceiver,
            IntentFilter(RefreshScheduler.ACTION_REFRESH).apply {
                addAction(Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (!applyPolicyChange()) refreshIfPending()
    }

    override fun onStop() {
        unregisterReceiver(kioskReceiver)
        super.onStop()
    }

    private fun applyPolicyChange(): Boolean {
        if (applyingPolicy) return true
        if (settingsStore.read().effective() == settings) return false
        applyingPolicy = true
        closePrintBridge()
        webView.stopLoading()
        recreate()
        return true
    }

    private fun refreshIfPending() {
        val preferences = settingsStore.preferences
        if (preferences.getBoolean(RefreshScheduler.PENDING_REFRESH_KEY, false)) {
            preferences.edit { remove(RefreshScheduler.PENDING_REFRESH_KEY) }
            reloadSite()
        }
    }

    private fun reloadSite() {
        if (applyingPolicy || !::reloadOnConnected.isInitialized) return
        if (reloadOnConnected.isNetworkAvailable()){
            webView.stopLoading()
            webView.reload()
            webView.evaluateJavascript("location.reload(true);", null)
            endRefreshWithTimeout()
        }else{
            swipeRefreshLayout.isRefreshing = false
            Snackbar.make(swipeRefreshLayout, "No internet connection", Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun initSwipe() {
        swipeRefreshLayout.setOnRefreshListener {
            reloadSite()
        }
    }

    private fun endRefreshWithTimeout() {
        swipeRefreshLayout.postDelayed({
            if (swipeRefreshLayout.isRefreshing) swipeRefreshLayout.isRefreshing = false
        }, 8_000) // 8s safety net
    }

    private fun showDialog() {
        if (applyingPolicy) return
        if (settings.pin.isEmpty()) {
            Snackbar.make(findViewById(R.id.root), R.string.settings_pin_unavailable, Snackbar.LENGTH_LONG).show()
            return
        }
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.dialog_title)
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        builder.setView(input)
        builder.setPositiveButton(android.R.string.ok, null)
        builder.setNegativeButton(android.R.string.cancel, null)
        val dialog = builder.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val currentPin = settingsStore.read().effective().pin
            if (!applyingPolicy && currentPin.isNotEmpty() && input.text.toString() == currentPin) {
                RefreshScheduler.cancel(this)
                setResult(RESULT_OK)
                dialog.dismiss()
                finish()
            } else {
                input.error = getString(R.string.dialog_wrong)
            }
        }
    }

    override fun onDestroy() {
        closePrintBridge()
        if (::reloadOnConnected.isInitialized) reloadOnConnected.onActivityDestroy()
        super.onDestroy()
    }

    private fun closePrintBridge() {
        bridgePageAllowed = false
        printBridge?.shutdown()
        printBridge = null
        webView.removeJavascriptInterface(GuestRegistrationBridge.INTERFACE_NAME)
    }

    private fun setupWebView(url: String) {
        if (settings.useNativeBridge && settings.validPrinterConfig) {
            val bridgeConfig = GuestRegistrationKioskConfig(
                allowedOrigin = allowedOrigin,
                kioskToken = settings.token,
                locationId = settings.location,
                deviceName = settings.deviceName.ifBlank { Build.MODEL },
                printerHost = settings.printerHost,
                printerPort = settings.printerPort,
            )
            val bridge = GuestRegistrationBridge(webView, bridgeConfig) { bridgePageAllowed }
            printBridge = bridge
            webView.addJavascriptInterface(bridge, GuestRegistrationBridge.INTERFACE_NAME)
        }
        webView.webViewClient = object : WebViewClient() {

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (applyingPolicy) return true
                if (settings.unsafeMode) return false
                return !KioskSecurity.isAllowedUrl(url, allowedOrigin)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                if (applyingPolicy) return true
                if (settings.unsafeMode) return false
                return !KioskSecurity.isAllowedUrl(request?.url?.toString(), allowedOrigin)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val originAllowed = KioskSecurity.isAllowedUrl(url, allowedOrigin)
                bridgePageAllowed = !applyingPolicy && settings.useNativeBridge && originAllowed
                if (applyingPolicy || (!settings.unsafeMode && !originAllowed)) {
                    view?.stopLoading()
                    return
                }
                if (!swipeRefreshLayout.isRefreshing) swipeRefreshLayout.isRefreshing = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefreshLayout.isRefreshing = false
            }

            // Network/SSL/HTTP errors should also end the refresh animation
            override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                super.onReceivedError(view, request, error)
                swipeRefreshLayout.isRefreshing = false
            }

            override fun onReceivedHttpError(view: WebView?, request: android.webkit.WebResourceRequest?, errorResponse: android.webkit.WebResourceResponse?) {
                super.onReceivedHttpError(view, request, errorResponse)
                swipeRefreshLayout.isRefreshing = false
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                if (!applyingPolicy && settings.unsafeMode) handler?.proceed() else handler?.cancel()
                swipeRefreshLayout.isRefreshing = false
            }
        }

        webView.webChromeClient = object : WebChromeClient(){
            override fun onPermissionRequest(request: PermissionRequest?) {
                val cameraAllowed = !applyingPolicy && request != null &&
                    KioskSecurity.isAllowedUrl(request.origin?.toString(), allowedOrigin) &&
                    ContextCompat.checkSelfPermission(
                        this@WebviewActivity,
                        android.Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                val videoRequested = request?.resources?.contains(
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE
                ) == true
                if (cameraAllowed && videoRequested) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                } else {
                    request?.deny()
                }
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress == 100)
                    swipeRefreshLayout.isRefreshing = false
            }
        }



        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            userAgentString = "${userAgentString} OPR-Guest-Kiosk/${BuildConfig.VERSION_NAME}"
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
        }
        webView.scrollBarStyle = WebView.SCROLLBARS_OUTSIDE_OVERLAY
        webView.isScrollbarFadingEnabled = false
        webView.loadUrl(url)
    }

    private fun requestCameraPermission() {
        if (
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(android.Manifest.permission.CAMERA),
                4101,
            )
        }
    }

    private fun showInFullScreen(rootView: View) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, rootView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }


}
