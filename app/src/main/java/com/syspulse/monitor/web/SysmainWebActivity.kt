package com.syspulse.monitor.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import com.syspulse.monitor.BuildConfig
import com.syspulse.monitor.SysPulseApp
import com.syspulse.monitor.core.AppThemeStyle
import com.syspulse.monitor.ui.theme.SysPulseTheme
import java.io.IOException

/**
 * Launcher activity: renders the SYSMAIN v2 web UI from the APK's assets.
 *
 * The bundle is served over `https://appassets.androidplatform.net/assets/sysmain/`
 * so it keeps a secure origin (localStorage, fetch, service workers all work)
 * without enabling file:// access.
 *
 * Nothing here touches telemetry. The JS bridge (`window.SysmainNative`) is added
 * in Phase 3; until then the web UI reports itself as `web-api`.
 */
class SysmainWebActivity : ComponentActivity() {

    private var webView: WebView? = null

    /** Compose-observed load state; WebView callbacks run on the UI thread. */
    private var status: LoadStatus by mutableStateOf(LoadStatus.Loading)

    private val assetLoader: WebViewAssetLoader by lazy {
        WebViewAssetLoader.Builder()
            .setDomain(ASSET_DOMAIN)
            .addPathHandler(ASSET_PREFIX, SysmainAssetsHandler(this))
            .build()
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val view = webView
            if (view == null) {
                finish()
                return
            }
            // Let the SPA consume Back first (settings/permissions/tab roots).
            view.evaluateJavascript(BACK_JS) { result ->
                if (result != "true") finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as SysPulseApp

        setContent {
            val themeStyle by app.preferences.themeStyle
                .collectAsState(initial = AppThemeStyle.MATERIAL_YOU)
            SysPulseTheme(themeStyle = themeStyle) {
                val background = MaterialTheme.colorScheme.background
                val dark = isSystemInDarkTheme()
                SideEffect {
                    // No white flash before the first WebView frame.
                    window.setBackgroundDrawable(ColorDrawable(background.toArgb()))
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                SysmainWebContent(
                    background = background,
                    status = status,
                    onRetry = {
                        status = LoadStatus.Loading
                        webView?.reload()
                    },
                    onWebViewReady = { created ->
                        webView?.destroy()
                        webView = created
                    },
                    onCreateWebView = ::createWebView
                )
            }
        }

        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        // activity 1.10 removed OnBackPressedDispatcher.removeCallback(); the
        // dispatcher and its callbacks are activity-scoped anyway.
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // The bundle is served by WebViewAssetLoader; no local file access needed.
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        // SYSMAIN themes itself via prefers-color-scheme; forced darkening would fight it.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
        }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)

        setBackgroundColor(AndroidColor.TRANSPARENT)
        webViewClient = createClient()
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.d(TAG, "[web] ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                return true
            }
        }
        loadUrl(START_URL)
    }

    private fun createClient() = object : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val url = request.url
            if (url.scheme == "https" && url.host == ASSET_DOMAIN) return false
            // Anything else leaves the app instead of hijacking the shell.
            return openExternally(url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            status = LoadStatus.Loaded
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame) return
            status = LoadStatus.Failed(
                code = error.errorCode,
                description = error.description?.toString().orEmpty().ifEmpty { "Unknown error" },
                url = request.url.toString()
            )
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse
        ) {
            if (!request.isForMainFrame) return
            status = LoadStatus.Failed(
                code = errorResponse.statusCode,
                description = "HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}".trim(),
                url = request.url.toString()
            )
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail
        ): Boolean {
            val reason = if (detail.didCrash()) "renderer crashed" else "renderer was killed"
            status = LoadStatus.Failed(-1, "The web $reason.", view.url ?: START_URL)
            return true
        }
    }

    private fun openExternally(uri: Uri): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No activity for $uri", e)
        true
    }

    companion object {
        private const val TAG = "SysmainWeb"
        const val ASSET_DOMAIN = "appassets.androidplatform.net"
        const val ASSET_PREFIX = "/assets/sysmain/"
        const val START_URL = "https://$ASSET_DOMAIN${ASSET_PREFIX}index.html"

        private const val BACK_JS =
            "(function(){try{return window.__sysmainBack?window.__sysmainBack()===true:false;}catch(e){return false;}})()"
    }
}

private sealed interface LoadStatus {
    data object Loading : LoadStatus
    data object Loaded : LoadStatus
    data class Failed(val code: Int, val description: String, val url: String) : LoadStatus
}

@Composable
private fun SysmainWebContent(
    background: androidx.compose.ui.graphics.Color,
    status: LoadStatus,
    onRetry: () -> Unit,
    onWebViewReady: (WebView) -> Unit,
    onCreateWebView: (Context) -> WebView
) {
    // Keep the content clear of the status/navigation bars and the keyboard while
    // the window itself stays edge-to-edge (bars show the themed background).
    val safeArea = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .union(WindowInsets.ime)

    Box(modifier = Modifier.fillMaxSize().background(background)) {
        AndroidView(
            factory = { context ->
                onCreateWebView(context).also(onWebViewReady)
            },
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(safeArea)
        )

        when (status) {
            LoadStatus.Loading -> CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary
            )

            is LoadStatus.Failed -> LoadFailure(
                status = status,
                onRetry = onRetry
            )

            LoadStatus.Loaded -> Unit
        }
    }
}

@Composable
private fun LoadFailure(status: LoadStatus.Failed, onRetry: () -> Unit) {
    val missingBundle = status.description.contains("ERR_FILE_NOT_FOUND", true) ||
        status.description.contains("ERR_NAME_NOT_RESOLVED", true) ||
        status.description.contains("ERR_HOST_LOOKUP", true)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 28.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "SYSMAIN couldn't load",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (missingBundle) {
                "The web UI bundle is missing from this build. Rebuild with the SYSMAIN assets staged, then reinstall."
            } else {
                status.description
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Error ${status.code} · ${status.url}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text("Retry")
        }
    }
}

/**
 * Serves the `assets/sysmain` directory with correct MIME types. A plain
 * [WebViewAssetLoader.AssetsPathHandler] cannot be used because the bundle lives
 * under `assets/sysmain`, not the assets root.
 */
private class SysmainAssetsHandler(private val context: Context) :
    WebViewAssetLoader.PathHandler {

    override fun handle(path: String): WebResourceResponse? {
        val relative = if (path.startsWith(SysmainWebActivity.ASSET_PREFIX)) {
            path.removePrefix(SysmainWebActivity.ASSET_PREFIX)
        } else {
            path.trimStart('/')
        }.ifEmpty { "index.html" }

        // Never allow escaping the bundle directory.
        if (relative.contains("..")) return null

        val extension = relative.substringAfterLast('.', "").lowercase()
        val mime = MIME_TYPES[extension] ?: "application/octet-stream"
        val encoding = if (mime.startsWith("text/") || mime.contains("javascript") || mime == "application/json") {
            "utf-8"
        } else {
            null
        }
        return try {
            WebResourceResponse(mime, encoding, context.assets.open("sysmain/$relative"))
        } catch (e: IOException) {
            Log.w("SysmainWeb", "Missing asset: sysmain/$relative", e)
            null
        }
    }

    companion object {
        private val MIME_TYPES = mapOf(
            "html" to "text/html",
            "js" to "application/javascript",
            "mjs" to "application/javascript",
            "css" to "text/css",
            "json" to "application/json",
            "map" to "application/json",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "ico" to "image/x-icon",
            "woff" to "font/woff",
            "woff2" to "font/woff2",
            "ttf" to "font/ttf",
            "otf" to "font/otf",
            "txt" to "text/plain",
            "wasm" to "application/wasm"
        )
    }
}
