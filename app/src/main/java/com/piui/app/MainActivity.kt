package com.piui.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Sovereign π-ui Studio Android shell (v1.3.0):
 * - Unobstructed Studio WebView with automatic cache bust on app upgrade
 * - Exact 4dp bottom button pair matching kpihx-labs.com: Amber "Apply" + bordered "Open Site"
 * - Verified HTTP download (with real-time progress dialog, public Downloads copy + Live Wallpaper cache)
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var webContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var actionBar: LinearLayout
    private lateinit var errorOverlay: LinearLayout

    private val executor = Executors.newSingleThreadExecutor()
    private var studioUrl: String = BuildConfig.STUDIO_URL
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    companion object {
        private const val TAG = "PiUiApp"
        private const val PREFS_NAME = "piui_settings"
        private const val KEY_STUDIO_URL = "studio_url"
        private const val KEY_CACHE_VERSION = "cache_version"
        private const val REQ_FILE_CHOOSER = 4102
        private const val DEFAULT_URL = BuildConfig.STUDIO_URL
        const val EXTRA_SYNC_TEST = "sync_test"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        studioUrl = prefs.getString(KEY_STUDIO_URL, DEFAULT_URL) ?: DEFAULT_URL

        buildUi()
        configureSystemBars()

        // Clear stale WebView cache automatically whenever the app upgrades
        if (prefs.getInt(KEY_CACHE_VERSION, 0) < BuildConfig.VERSION_CODE) {
            webView.clearCache(true)
            prefs.edit().putInt(KEY_CACHE_VERSION, BuildConfig.VERSION_CODE).apply()
        }

        loadStudio(studioUrl)

        if (intent?.getBooleanExtra(EXTRA_SYNC_TEST, false) == true) {
            syncBothWallpapers(openPickerAfter = false)
        }
    }

    private fun configureSystemBars() {
        runCatching {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.parseColor("#040405")
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.parseColor("#040405")
        }
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.obsidian_deep))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        webView = WebView(this).apply {
            configureSettings()
            setBackgroundColor(Color.parseColor("#040405"))
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val uri = request.url
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https" || scheme == "about") {
                        return false
                    }
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                override fun onPageStarted(
                    view: WebView?,
                    url: String?,
                    favicon: android.graphics.Bitmap?
                ) {
                    errorOverlay.visibility = View.GONE
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        errorOverlay.visibility = View.VISIBLE
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = params?.acceptTypes?.firstOrNull() ?: "*/*"
                    }
                    return try {
                        startActivityForResult(picker, REQ_FILE_CHOOSER)
                        true
                    } catch (_: Exception) {
                        filePathCallback = null
                        false
                    }
                }
            }
            setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                handleDownload(url, contentDisposition, mimeType)
            }
            addJavascriptInterface(PiUiNative(), "PiUiNative")
        }

        webContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        errorOverlay = buildErrorOverlay()
        webContainer.addView(
            errorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        root.addView(webContainer)

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1)
            )
            setBackgroundColor(Color.argb(31, 255, 255, 255))
        }
        root.addView(divider)

        actionBar = buildActionBar()
        root.addView(
            actionBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        root.setOnApplyWindowInsetsListener { view, insets ->
            val topInset: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                topInset = bars.top
                bottomInset = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottomInset = insets.systemWindowInsetBottom
            }
            webContainer.setPadding(0, topInset, 0, 0)
            actionBar.setPadding(dp(12), dp(10), dp(12), dp(10) + bottomInset)
            view.onApplyWindowInsets(insets)
        }

        setContentView(root)
    }

    private fun WebView.configureSettings() {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }
    }

    /**
     * Exact π-ui 4dp button pair matching Open /kpihx + Ecosystem on kpihx-labs.com:
     * - Primary "Apply" in Obsidienne amber (#d4a15e) with dark ink (#040405)
     * - Secondary "Open Site" in surface obsidian (#0e0e10) with 1dp border (opens in external browser)
     */
    private fun buildActionBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#040405"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val applyBtn = piButton(
            label = getString(R.string.action_apply),
            primaryAmber = true
        ) {
            showApplyDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(40),
                1f
            ).apply {
                marginEnd = dp(8)
            }
        }

        val openSiteBtn = piButton(
            label = getString(R.string.action_open_site),
            primaryAmber = false
        ) {
            openExternalBrowser()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            )
            minimumWidth = dp(112)
        }

        bar.addView(applyBtn)
        bar.addView(openSiteBtn)
        return bar
    }

    private fun openExternalBrowser() {
        runCatching {
            val target = webView.url?.takeIf { isValidHttpUrl(it) } ?: studioUrl
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        }.onFailure {
            toast("Could not open browser")
        }
    }

    private fun piButton(
        label: String,
        primaryAmber: Boolean,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setTextColor(
            if (primaryAmber) Color.parseColor("#040405") else getColor(R.color.ink_white)
        )
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(4).toFloat()
            if (primaryAmber) {
                setColor(Color.parseColor("#d4a15e"))
                setStroke(dp(1), Color.parseColor("#d4a15e"))
            } else {
                setColor(Color.parseColor("#0e0e10"))
                setStroke(dp(1), Color.argb(72, 255, 255, 255))
            }
        }
        stateListAnimator = null
        elevation = 0f
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { onClick() }
    }

    private fun buildErrorOverlay(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(getColor(R.color.obsidian_deep))
            visibility = View.GONE
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        val title = TextView(this).apply {
            text = "Studio"
            setTextColor(getColor(R.color.ink_white))
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val detail = TextView(this).apply {
            text = "Studio is unreachable. Check your connection or open in browser."
            setTextColor(getColor(R.color.ink_muted))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(20))
        }
        val retryBtn = piButton(getString(R.string.action_open_site), primaryAmber = true) {
            openExternalBrowser()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(40)
            )
        }
        panel.addView(title)
        panel.addView(detail)
        panel.addView(retryBtn)
        return panel
    }

    private fun loadStudio(url: String) {
        errorOverlay.visibility = View.GONE
        webView.loadUrl(url)
    }

    private fun showApplyDialog() {
        val dark = videoFile("dark")
        val light = videoFile("light")
        val container = dialogContainer()
        container.addView(statusLine(getString(R.string.status_dark, describeVideo(dark))))
        container.addView(statusLine(getString(R.string.status_light, describeVideo(light))))

        var dialog: AlertDialog? = null

        container.addView(
            piButton(getString(R.string.apply_live_wallpaper), primaryAmber = true) {
                dialog?.dismiss()
                if (!dark.isFile || dark.length() == 0L || !light.isFile || light.length() == 0L) {
                    syncBothWallpapers(openPickerAfter = true)
                } else {
                    openLiveWallpaperPicker()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { topMargin = dp(10) }
            }
        )

        container.addView(
            piButton(getString(R.string.sync_wallpapers), primaryAmber = false) {
                dialog?.dismiss()
                syncBothWallpapers(openPickerAfter = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { topMargin = dp(8) }
            }
        )

        container.addView(
            piButton(getString(R.string.system_display_settings), primaryAmber = false) {
                dialog?.dismiss()
                runCatching { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { topMargin = dp(8) }
            }
        )

        container.addView(
            piButton(getString(R.string.settings_title), primaryAmber = false) {
                dialog?.dismiss()
                showSettingsDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(42)
                ).apply { topMargin = dp(8) }
            }
        )

        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.wallpaper_title)
            .setView(container)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
    }

    private fun syncBothWallpapers(openPickerAfter: Boolean) {
        val base = studioUrl.trimEnd('/')
        val darkUrl = "$base/exports/wallpapers/pi-ui-mobile-dark.mp4"
        val lightUrl = "$base/exports/wallpapers/pi-ui-mobile-light.mp4"

        val statusText = TextView(this).apply {
            text = "Downloading Obsidienne (1/2)…"
            setTextColor(getColor(R.color.ink_white))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            addView(ProgressBar(this@MainActivity).apply { isIndeterminate = true })
            addView(statusText)
        }
        val progressDialog = AlertDialog.Builder(this)
            .setTitle(R.string.wallpaper_title)
            .setView(box)
            .setCancelable(false)
            .create()
        if (!isFinishing && !isDestroyed) {
            progressDialog.show()
        }

        executor.execute {
            val darkTarget = videoFile("dark")
            val lightTarget = videoFile("light")
            val darkErr = downloadToFile(darkUrl, darkTarget)
            if (darkErr == null) {
                copyFileToPublicDownloads(darkTarget, "pi-ui-mobile-dark.mp4", "video/mp4")
            }
            runOnUiThread { statusText.text = "Downloading Brume (2/2)…" }
            val lightErr = downloadToFile(lightUrl, lightTarget)
            if (lightErr == null) {
                copyFileToPublicDownloads(lightTarget, "pi-ui-mobile-light.mp4", "video/mp4")
            }
            if (darkErr == null || lightErr == null) {
                notifyWallpaperUpdated()
            }
            runOnUiThread {
                runCatching { if (progressDialog.isShowing) progressDialog.dismiss() }
                if (darkErr == null && lightErr == null) {
                    val msg = getString(
                        R.string.sync_done,
                        formatBytes(darkTarget.length()),
                        formatBytes(lightTarget.length())
                    )
                    Log.i(TAG, "SYNC_OK: $msg")
                    toast(msg)
                    if (openPickerAfter) openLiveWallpaperPicker()
                } else {
                    val err = darkErr ?: lightErr ?: "unknown"
                    Log.e(TAG, "SYNC_FAIL: $err")
                    toast(getString(R.string.download_failed, err))
                    if (openPickerAfter && (darkErr == null || lightErr == null)) {
                        openLiveWallpaperPicker()
                    }
                }
            }
        }
    }

    /**
     * Downloads URL to target file cleanly. Returns null on success or a diagnostic error string.
     */
    private fun downloadToFile(url: String, target: File): String? {
        Log.i(TAG, "Downloading $url -> ${target.absolutePath}")
        return try {
            require(isValidHttpUrl(url)) { "Invalid URL: $url" }
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android; pi-ui/${BuildConfig.VERSION_NAME})")
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    return "HTTP $code"
                }
                val dir = target.parentFile ?: return "No storage dir"
                if (!dir.exists()) dir.mkdirs()
                val temp = File(dir, target.name + ".part")
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                }
                val len = temp.length()
                if (len <= 0L) {
                    temp.delete()
                    return "Empty file"
                }
                if (target.exists() && !target.delete()) {
                    // Fallback overwrite directly if existing file was owned by shell/adb
                    FileInputStream(temp).use { inp ->
                        FileOutputStream(target, false).use { out -> inp.copyTo(out) }
                    }
                    temp.delete()
                } else if (!temp.renameTo(target)) {
                    FileInputStream(temp).use { inp ->
                        FileOutputStream(target, false).use { out -> inp.copyTo(out) }
                    }
                    temp.delete()
                }
                Log.i(TAG, "Downloaded ${target.name} ($len bytes)")
                null
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Download error for $url", e)
            e.javaClass.simpleName + ": " + (e.message ?: "error")
        }
    }

    private fun copyFileToPublicDownloads(source: File, displayName: String, mime: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(
                    MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    values
                ) ?: return
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { inp -> inp.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                Log.i(TAG, "Copied $displayName to MediaStore.Downloads")
            }
        }.onFailure {
            Log.w(TAG, "Could not copy $displayName to public Downloads", it)
        }
    }

    private fun showSettingsDialog() {
        val container = dialogContainer()
        val input = EditText(this).apply {
            setText(studioUrl)
            setTextColor(getColor(R.color.ink_white))
            setHintTextColor(getColor(R.color.ink_muted))
            hint = getString(R.string.studio_url_hint)
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(getColor(R.color.obsidian_surface))
                setStroke(dp(1), Color.argb(72, 255, 255, 255))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(input)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(container)
            .setPositiveButton(R.string.save_and_reload) { _, _ ->
                val value = input.text.toString().trim().trimEnd('/')
                if (isValidHttpUrl(value)) {
                    studioUrl = value
                    prefs.edit().putString(KEY_STUDIO_URL, value).apply()
                    webView.clearCache(true)
                    loadStudio(value)
                } else {
                    toast(getString(R.string.invalid_url))
                }
            }
            .setNeutralButton(R.string.reset_default) { _, _ ->
                studioUrl = DEFAULT_URL
                prefs.edit().remove(KEY_STUDIO_URL).apply()
                webView.clearCache(true)
                loadStudio(studioUrl)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun dialogContainer(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

    private fun statusLine(text: String): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(getColor(R.color.ink_muted))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun openLiveWallpaperPicker() {
        val picker = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
            putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this@MainActivity, PiUiWallpaperService::class.java)
            )
        }
        val target = listOf(picker, Intent(Intent.ACTION_SET_WALLPAPER))
            .firstOrNull { packageManager.resolveActivity(it, 0) != null }
        if (target == null) {
            toast(getString(R.string.no_wallpaper_picker))
            return
        }
        try {
            startActivity(target)
            toast(getString(R.string.wallpaper_applied))
        } catch (_: Exception) {
            toast(getString(R.string.no_wallpaper_picker))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE_CHOOSER) {
            val results = if (resultCode == RESULT_OK && data != null) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else null
            filePathCallback?.onReceiveValue(results)
            filePathCallback = null
        }
    }

    private fun handleDownload(url: String, contentDisposition: String, mimeType: String) {
        if (url.startsWith("data:")) {
            saveDataUrlToDownloads(url, URLUtil.guessFileName(url, contentDisposition, mimeType))
            return
        }
        if (url.startsWith("blob:")) {
            toast(getString(R.string.download_started, "file"))
            return
        }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(name)
                setDescription(getString(R.string.app_name))
                setMimeType(mimeType.ifBlank { "application/octet-stream" })
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setAllowedNetworkTypes(
                    DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            getSystemService(DownloadManager::class.java).enqueue(request)
            toast(getString(R.string.download_started, name))
        } catch (e: Exception) {
            toast(getString(R.string.download_failed, e.message ?: "error"))
        }
    }

    private fun saveDataUrlToDownloads(dataUrl: String, fallbackName: String) {
        executor.execute {
            try {
                val comma = dataUrl.indexOf(',')
                require(comma > 0) { "Malformed data URL" }
                val header = dataUrl.substring(5, comma)
                val mime = header.substringBefore(';').ifBlank { "application/octet-stream" }
                val isBase64 = header.contains(";base64", ignoreCase = true)
                val payload = dataUrl.substring(comma + 1)
                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    Uri.decode(payload).toByteArray(Charsets.UTF_8)
                }
                val fileName = fallbackName.ifBlank { "pi-ui-export.png" }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        values
                    ) ?: error("MediaStore insert failed")
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("OutputStream null")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    if (!dir.exists()) dir.mkdirs()
                    File(dir, fileName).writeBytes(bytes)
                }
                toast(getString(R.string.download_done, fileName))
            } catch (e: Exception) {
                toast(getString(R.string.download_failed, e.message ?: "error"))
            }
        }
    }

    private fun notifyWallpaperUpdated() {
        sendBroadcast(Intent(PiUiWallpaperService.ACTION_WALLPAPER_UPDATED))
        runOnUiThread {
            webView.evaluateJavascript(
                "window.dispatchEvent(new CustomEvent('piui:wallpaper-ready', { detail: " +
                    getStatusJson() + " }));",
                null
            )
        }
    }

    private fun videoFile(theme: String): File {
        val name = if (theme.equals("light", true)) "wallpaper-light.mp4" else "wallpaper-dark.mp4"
        return File(getExternalFilesDir(null), name)
    }

    private fun describeVideo(file: File): String =
        if (file.isFile && file.length() > 0L) {
            getString(R.string.video_ready, formatBytes(file.length()))
        } else {
            getString(R.string.video_missing)
        }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_048_576L -> String.format("%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun getStatusJson(): String {
        val dark = videoFile("dark")
        val light = videoFile("light")
        val night = isNightMode()
        return JSONObject().apply {
            put("dark", dark.isFile && dark.length() > 0L)
            put("light", light.isFile && light.length() > 0L)
            put("darkBytes", if (dark.isFile) dark.length() else 0L)
            put("lightBytes", if (light.isFile) light.length() else 0L)
            put("nightMode", if (night) "dark" else "light")
            put("activeTheme", if (night) "dark" else "light")
            put("studioUrl", studioUrl)
        }.toString()
    }

    private fun isValidHttpUrl(value: String): Boolean =
        (value.startsWith("http://") || value.startsWith("https://")) &&
            runCatching { URL(value).host.isNotBlank() }.getOrDefault(false)

    private fun toast(message: String) {
        runOnUiThread {
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    @SuppressLint("SingletonLeak")
    inner class PiUiNative {

        @JavascriptInterface
        fun applyLiveWallpaper() {
            runOnUiThread { openLiveWallpaperPicker() }
        }

        @JavascriptInterface
        fun downloadAndSetWallpaper(url: String, theme: String) {
            val target = videoFile(theme)
            val label = if (theme.equals("light", true)) "Brume" else "Obsidienne"
            executor.execute {
                val err = downloadToFile(url, target)
                if (err == null) notifyWallpaperUpdated()
                runOnUiThread {
                    toast(
                        if (err == null) getString(R.string.download_done, label)
                        else getString(R.string.download_failed, err)
                    )
                }
            }
        }

        @JavascriptInterface
        fun saveBase64File(dataUrl: String, filename: String) {
            saveDataUrlToDownloads(dataUrl, filename)
        }

        @JavascriptInterface
        fun getStatus(): String = getStatusJson()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        webView.destroy()
        executor.shutdownNow()
        super.onDestroy()
    }
}
