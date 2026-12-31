package com.piui.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.app.WallpaperManager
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
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import java.net.HttpURLConnection

/**
 * Edge-to-edge Studio shell with a minimal floating action pill, native bridge
 * and local MP4 management for the π-ui live wallpaper.
 */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var pill: LinearLayout
    private lateinit var errorOverlay: LinearLayout

    private val executor = Executors.newSingleThreadExecutor()
    private var studioUrl: String = BuildConfig.STUDIO_URL
    private var pendingImportTheme: String? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    companion object {
        private const val PREFS_NAME = "piui_settings"
        private const val KEY_STUDIO_URL = "studio_url"
        private const val REQ_IMPORT_VIDEO = 4101
        private const val REQ_FILE_CHOOSER = 4102
        private const val DEFAULT_URL = BuildConfig.STUDIO_URL
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        studioUrl = prefs.getString(KEY_STUDIO_URL, DEFAULT_URL) ?: DEFAULT_URL

        buildUi()
        configureEdgeToEdge()
        loadStudio(studioUrl)
    }

    private fun configureEdgeToEdge() {
        runCatching {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                root.post {
                    runCatching {
                        window.insetsController?.let { controller ->
                            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                            controller.systemBarsBehavior =
                                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }
        }
    }

    private fun buildUi() {
        root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.obsidian_deep))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webView = WebView(this).apply {
            configureSettings()
            setBackgroundColor(Color.TRANSPARENT)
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

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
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

        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        errorOverlay = buildErrorOverlay()
        root.addView(
            errorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        pill = buildPill()
        root.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                setMargins(dp(12), dp(12), dp(12), dp(12))
            }
        )

        root.setOnApplyWindowInsetsListener { view, insets ->
            val topInset: Int
            val rightInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                topInset = bars.top
                rightInset = bars.right
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                rightInset = insets.systemWindowInsetRight
            }
            (pill.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(rightInset + dp(12), topInset + dp(12), rightInset + dp(12), dp(12))
            }
            pill.requestLayout()
            view.onApplyWindowInsets(insets)
        }

        setContentView(root)
    }

    private fun WebView.configureSettings() {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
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

    private fun buildPill(): LinearLayout {
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(Color.argb(228, 10, 10, 14))
            setStroke(dp(1), Color.argb(96, 212, 161, 94))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            elevation = dp(6).toFloat()
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

        val wallpaperBtn = pillButton(getString(R.string.action_wallpaper)) {
            showWallpaperDialog()
        }
        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(16))
            setBackgroundColor(Color.argb(110, 212, 161, 94))
        }
        val settingsBtn = pillButton(getString(R.string.action_settings)) {
            showSettingsDialog()
        }

        container.addView(wallpaperBtn)
        container.addView(divider)
        container.addView(settingsBtn)
        return container
    }

    private fun pillButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(getColor(R.color.ink_white))
            textSize = 13f
            typeface = Typeface.DEFAULT
            background = null
            setPadding(dp(12), dp(8), dp(12), dp(8))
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
            text = "π-ui Studio"
            setTextColor(getColor(R.color.ink_white))
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val detail = TextView(this).apply {
            text = "Studio is unreachable. Configure a different URL using the URL action."
            setTextColor(getColor(R.color.ink_muted))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(20))
        }
        val button = pillButton(getString(R.string.action_settings)) { showSettingsDialog() }
        panel.addView(title)
        panel.addView(detail)
        panel.addView(button)
        return panel
    }

    private fun loadStudio(url: String) {
        errorOverlay.visibility = View.GONE
        webView.loadUrl(url)
    }

    private fun showWallpaperDialog() {
        val dark = videoFile("dark")
        val light = videoFile("light")
        val status = JSONObject().apply {
            put("dark", dark.isFile && dark.length() > 0L)
            put("light", light.isFile && light.length() > 0L)
            put("darkBytes", if (dark.isFile) dark.length() else 0L)
            put("lightBytes", if (light.isFile) light.length() else 0L)
            put("nightMode", if (isNightMode()) "dark" else "light")
        }
        val container = dialogContainer()
        container.addView(statusLine(getString(R.string.status_dark, describeVideo(dark))))
        container.addView(statusLine(getString(R.string.status_light, describeVideo(light))))
        container.addView(dialogButton(getString(R.string.apply_live_wallpaper), accent = true) {
            openLiveWallpaperPicker()
        })
        container.addView(dialogButton(getString(R.string.import_dark_mp4)) {
            importVideo("dark")
        })
        container.addView(dialogButton(getString(R.string.import_light_mp4)) {
            importVideo("light")
        })

        AlertDialog.Builder(this)
            .setTitle(R.string.wallpaper_title)
            .setView(container)
            .setNegativeButton(R.string.close, null)
            .show()
        webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('piui:status', { detail: $status }));",
            null
        )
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
                cornerRadius = dp(10).toFloat()
                setColor(getColor(R.color.obsidian_surface))
                setStroke(dp(1), Color.argb(70, 212, 161, 94))
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        container.addView(input)
        container.addView(dialogButton(getString(R.string.import_dark_mp4)) { importVideo("dark") })
        container.addView(dialogButton(getString(R.string.import_light_mp4)) { importVideo("light") })

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(container)
            .setPositiveButton(R.string.save_and_reload) { _, _ ->
                val value = input.text.toString().trim().trimEnd('/')
                if (isValidHttpUrl(value)) {
                    studioUrl = value
                    prefs.edit().putString(KEY_STUDIO_URL, value).apply()
                    loadStudio(value)
                } else {
                    toast(getString(R.string.invalid_url))
                }
            }
            .setNeutralButton(R.string.reset_default) { _, _ ->
                studioUrl = DEFAULT_URL
                prefs.edit().remove(KEY_STUDIO_URL).apply()
                input.setText(studioUrl)
                loadStudio(studioUrl)
            }
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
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
            textSize = 14f
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun dialogButton(label: String, accent: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(getColor(if (accent) R.color.amber_accent else R.color.ink_white))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(getColor(if (accent) R.color.obsidian_surface else R.color.obsidian_deep))
                setStroke(dp(1), Color.argb(90, 212, 161, 94))
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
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

    private fun importVideo(theme: String) {
        pendingImportTheme = if (theme.equals("light", true)) "light" else "dark"
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/mp4"
        }
        try {
            startActivityForResult(picker, REQ_IMPORT_VIDEO)
        } catch (_: Exception) {
            toast(getString(R.string.import_failed))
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
            return
        }
        if (requestCode == REQ_IMPORT_VIDEO) {
            val theme = pendingImportTheme
            pendingImportTheme = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && theme != null) {
                executor.execute {
                    val ok = copyUriToFile(uri, videoFile(theme))
                    if (ok) notifyWallpaperUpdated()
                    runOnUiThread {
                        toast(getString(if (ok) R.string.import_done else R.string.import_failed, theme))
                    }
                }
            }
        }
    }

    private fun copyUriToFile(uri: Uri, target: File): Boolean = try {
        val dir = target.parentFile ?: return false
        if (!dir.exists()) dir.mkdirs()
        val temp = File(dir, target.name + ".part")
        contentResolver.openInputStream(uri).use { input ->
            FileOutputStream(temp).use { output ->
                input?.copyTo(output) ?: return false
            }
        }
        if (target.exists()) target.delete()
        temp.renameTo(target)
    } catch (_: Exception) {
        false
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
        } catch (_: Exception) {
            toast(getString(R.string.download_failed))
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
                    android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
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
            } catch (_: Exception) {
                toast(getString(R.string.download_failed))
            }
        }
    }

    private fun notifyWallpaperUpdated() {
        sendBroadcast(Intent(PiUiWallpaperService.ACTION_WALLPAPER_UPDATED))
        webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('piui:wallpaper-ready', { detail: " +
                getStatusJson() + " }));",
            null
        )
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
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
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
            val label = if (theme.equals("light", true)) "light" else "dark"
            executor.execute {
                try {
                    require(isValidHttpUrl(url)) { "Invalid URL" }
                    val connection = URL(url).openConnection()
                    if (connection is HttpsURLConnection) {
                        connection.connectTimeout = 15_000
                        connection.readTimeout = 30_000
                    } else if (connection is HttpURLConnection) {
                        connection.connectTimeout = 15_000
                        connection.readTimeout = 30_000
                    }
                    val dir = target.parentFile ?: error("Missing storage directory")
                    if (!dir.exists()) dir.mkdirs()
                    val temp = File(dir, target.name + ".part")
                    connection.getInputStream().use { input ->
                        FileOutputStream(temp).use { output -> input.copyTo(output) }
                    }
                    require(temp.length() > 0L) { "Empty video" }
                    if (target.exists()) target.delete()
                    require(temp.renameTo(target)) { "Could not replace video" }
                    notifyWallpaperUpdated()
                    runOnUiThread {
                        toast(getString(R.string.download_done, label))
                    }
                } catch (_: Exception) {
                    runOnUiThread { toast(getString(R.string.download_failed)) }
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
