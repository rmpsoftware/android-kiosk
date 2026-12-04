package pl.snowdog.kiosk

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.snackbar.Snackbar


class WebviewActivity : AppCompatActivity() {
    private lateinit var swipeRefreshLayout: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var reloadOnConnected: ReloadOnConnected
    private lateinit var sharedPref: SharedPreferences
    private var pin: String? = null
    private var diagnosticMode: Boolean = false
    private var allowedOrigin: String = ""
    private var printBridge: GuestRegistrationBridge? = null
    @Volatile private var bridgePageAllowed: Boolean = false
    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshIfPending()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sharedPref = getSharedPreferences(getString(R.string.storage_key), Context.MODE_PRIVATE)
        val url = sharedPref.getString(getString(R.string.url_key), null)
        pin = sharedPref.getString(getString(R.string.pin_key), null)
        if (url.isNullOrBlank() || pin.isNullOrBlank()) {
            finish()
            return
        }
        setContentView(R.layout.activity_webview)
        diagnosticMode = sharedPref.getBoolean(getString(R.string.diagnostic_mode_key), false)
        allowedOrigin = KioskSecurity.normalizeHttpsOrigin(
            sharedPref.getString(getString(R.string.allowed_origin_key), KioskSecurity.originOf(url))
        ) ?: ""

        webView = findViewById(R.id.webView)
        swipeRefreshLayout = findViewById(R.id.swipe_refresh_layout)
        reloadOnConnected = ReloadOnConnected(webView)
        onBackPressedDispatcher.addCallback(this) {
            if (webView.canGoBack()) webView.goBack()
        }
        showInFullScreen(findViewById(R.id.root))
        sharedPref.edit { remove(RefreshScheduler.PENDING_REFRESH_KEY) }
        setupWebView(url)
        requestCameraPermission()
        listenToConnectionChange()
        initSwipe()

        RefreshScheduler.scheduleDailyRefresh(this)
        findViewById<View>(R.id.fab).setOnClickListener {
            showDialog()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::webView.isInitialized) return
        ContextCompat.registerReceiver(
            this,
            refreshReceiver,
            IntentFilter(RefreshScheduler.ACTION_REFRESH),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshIfPending()
    }

    override fun onStop() {
        if (::webView.isInitialized) unregisterReceiver(refreshReceiver)
        super.onStop()
    }

    private fun refreshIfPending() {
        if (sharedPref.getBoolean(RefreshScheduler.PENDING_REFRESH_KEY, false)) {
            sharedPref.edit { remove(RefreshScheduler.PENDING_REFRESH_KEY) }
            reloadSite()
        }
    }

    private fun reloadSite() {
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
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.dialog_title)
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        builder.setView(input)
        builder.setPositiveButton(android.R.string.ok, null)
        builder.setNegativeButton(android.R.string.cancel, null)
        val dialog = builder.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (input.text.toString() == pin) {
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
        printBridge?.shutdown()
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface(GuestRegistrationBridge.INTERFACE_NAME)
            reloadOnConnected.onActivityDestroy()
        }
        super.onDestroy()
    }

    private fun listenToConnectionChange() = reloadOnConnected.onActivityCreate(this)

    private fun setupWebView(url: String) {
        val bridgeConfig = loadBridgeConfig()
        webView.removeJavascriptInterface(GuestRegistrationBridge.INTERFACE_NAME)
        if (!diagnosticMode && bridgeConfig != null) {
            printBridge = GuestRegistrationBridge(webView, bridgeConfig) { bridgePageAllowed }
            webView.addJavascriptInterface(printBridge!!, GuestRegistrationBridge.INTERFACE_NAME)
        }
        webView.webViewClient = object : WebViewClient() {

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (diagnosticMode) return false
                return !KioskSecurity.isAllowedUrl(url, allowedOrigin)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                if (diagnosticMode) return false
                return !KioskSecurity.isAllowedUrl(request?.url?.toString(), allowedOrigin)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                bridgePageAllowed = !diagnosticMode && KioskSecurity.isAllowedUrl(url, allowedOrigin)
                if (!diagnosticMode && !bridgePageAllowed) {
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
                if (diagnosticMode) handler?.proceed() else handler?.cancel()
                swipeRefreshLayout.isRefreshing = false
            }
        }

        webView.webChromeClient = object : WebChromeClient(){
            override fun onPermissionRequest(request: PermissionRequest?) {
                val cameraAllowed = request != null &&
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

    private fun loadBridgeConfig(): GuestRegistrationKioskConfig? {
        if (allowedOrigin.isBlank()) return null
        val token = sharedPref.getString(getString(R.string.kiosk_token_key), "")?.trim().orEmpty()
        val locationId = sharedPref.getString(
            getString(R.string.kiosk_location_key), ""
        )?.trim().orEmpty()
        val printerHost = sharedPref.getString(
            getString(R.string.printer_host_key), ""
        )?.trim().orEmpty()
        val printerPort = sharedPref.getInt(getString(R.string.printer_port_key), 9100)
        if (
            token.length < 20 ||
            locationId.isBlank() ||
            !KioskSecurity.isValidPrinterHost(printerHost) ||
            !KioskSecurity.isValidPrinterPort(printerPort)
        ) return null
        return GuestRegistrationKioskConfig(
            allowedOrigin = allowedOrigin,
            kioskToken = token,
            locationId = locationId,
            deviceName = Build.MODEL,
            printerHost = printerHost,
            printerPort = printerPort,
        )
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
