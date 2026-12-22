/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2025 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * An additional term exception under section 7 of the GNU Affero
 * General Public License, version 3, is available at
 * http://www.gnu.org/licenses/.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.catrobat.catroid.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import org.catrobat.catroid.BuildConfig
import org.catrobat.catroid.content.localweb.EmbeddedWebViewManager
import org.catrobat.catroid.content.localweb.LocalDiagnostics
import org.catrobat.catroid.content.localweb.WebViewEvent
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reusable full-screen in-app WebView used by the "Open Web Page" block.
 *
 * Features:
 *  - Navigation controls (back / reload / close) and a loading progress bar.
 *  - Readable error state when a page fails to load.
 *  - Navigation is restricted to approved (loopback) origins; see
 *    [EmbeddedWebViewManager].
 *  - JavaScript and DOM storage are enabled so pages served by the embedded
 *    local HTTP server work normally (including WebAssembly and Web Workers
 *    where the platform WebView supports them). No JavaScript bridge is
 *    exposed to page content.
 *  - After each page load a capability report (JavaScript, WebAssembly,
 *    Web Workers, crossOriginIsolated, SharedArrayBuffer, shared Memory64,
 *    OffscreenCanvas, AudioWorklet, OPFS, and WebGPU adapter availability) is
 *    evaluated and reported through the console log; worker error events are
 *    also recorded with nullable fields made explicit.
 *  - Pressing back navigates the page history first and closes the activity
 *    (returning to NewCatroid) when there is no history.
 */
class EmbeddedWebViewActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorText: TextView
    private lateinit var compatNotice: TextView
    private lateinit var urlText: TextView
    private lateinit var backButton: Button
    private var compatNoticeShownForPage = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EmbeddedWebViewManager.register(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        backButton = Button(this).apply { text = "◀"; setOnClickListener { onBackPressed() } }
        val reloadButton = Button(this).apply { text = "⟳"; setOnClickListener { webView.reload() } }
        val diagnosticsButton = Button(this).apply {
            text = "Diag"
            textSize = 11f
            setOnClickListener { LocalDiagnostics.open(this@EmbeddedWebViewActivity) }
        }
        val browserButton = Button(this).apply {
            text = "Browser"
            textSize = 11f
            setOnClickListener { openInBrowser(webView.url ?: urlText.text?.toString()) }
        }
        val closeButton = Button(this).apply { text = "✕"; setOnClickListener { close() } }
        urlText = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            textSize = 12f
        }
        toolbar.addView(backButton)
        toolbar.addView(reloadButton)
        toolbar.addView(diagnosticsButton)
        toolbar.addView(browserButton)
        toolbar.addView(closeButton)
        toolbar.addView(urlText)

        progressBar = ProgressBar(this).apply {
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        errorText = TextView(this).apply {
            isVisible = false
            textSize = 14f
            setPadding(16, 16, 16, 16)
        }

        compatNotice = TextView(this).apply {
            isVisible = false
            textSize = 12f
            setPadding(16, 8, 16, 8)
            // Tapping the notice hands the page to the full browser.
            setOnClickListener { openInBrowser(webView.url ?: urlText.text?.toString()) }
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = LocalWebViewClient()
            webChromeClient = LocalWebChromeClient()
        }

        root.addView(toolbar)
        root.addView(progressBar)
        root.addView(errorText)
        root.addView(compatNotice)
        root.addView(webView)
        setContentView(root)

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        }

        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            showError("Refusing to open URL: $url")
        } else {
            navigateTo(url)
        }
    }

    /** Navigates the WebView to [url] under the current navigation policy. */
    fun navigateTo(url: String) {
        when {
            EmbeddedWebViewManager.isAllowedOrigin(url) -> loadInWebView(url)
            EmbeddedWebViewManager.isUserApprovedOrigin(url) -> loadInWebView(url)
            EmbeddedWebViewManager.isHttpUrl(url) -> offerExternalNavigation(url)
            else -> showError("Navigation blocked (origin not allowed): $url")
        }
    }

    private fun loadInWebView(url: String) {
        errorText.isVisible = false
        compatNotice.isVisible = false
        compatNoticeShownForPage = false
        urlText.text = url
        webView.loadUrl(url)
    }

    /**
     * Asks the user what to do with a page outside the app's local server:
     * hand it to the full browser (recommended for WebGPU games), try it in
     * the in-app WebView (with COOP/COEP headers injected where possible),
     * or cancel. External pages are never loaded without this confirmation.
     */
    private fun offerExternalNavigation(url: String) {
        AlertDialog.Builder(this)
            .setTitle("External page")
            .setMessage(
                "This page is not served by the app's local server:\n$url\n\n" +
                    "Games that need WebGPU or cross-origin isolation (COOP/COEP) may " +
                    "not run inside the app's WebView. A full browser is more compatible."
            )
            .setPositiveButton("Open in browser") { _, _ -> openInBrowser(url) }
            .setNeutralButton("Load here anyway") { _, _ ->
                EmbeddedWebViewManager.approveOriginForSession(url)
                loadInWebView(url)
            }
            .setNegativeButton("Cancel") { _, _ ->
                showError("Navigation cancelled: $url")
            }
            .show()
    }

    /** Opens [url] in the device's full browser (Chrome/Edge/... with real WebGPU). */
    private fun openInBrowser(url: String?) {
        val target = url?.trim().orEmpty()
        if (target.isEmpty()) {
            showError("No URL to open")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        } catch (e: Exception) {
            showError("No browser available: ${e.message}")
        }
    }

    /** Closes the activity, returning the user to the previous NewCatroid screen. */
    fun close() {
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        // Destroy the WebView properly so repeated open/close cycles do not
        // leak renderers or JavaScript engines.
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        EmbeddedWebViewManager.unregister(this)
        super.onDestroy()
    }

    private fun captureConsole(level: String, message: String, source: String?, line: Int) {
        LocalDiagnostics.webViewLog.add(
            WebViewEvent(
                timestampMs = System.currentTimeMillis(),
                kind = WebViewEvent.Kind.CONSOLE,
                level = level,
                message = message,
                url = source,
                line = line
            )
        )
    }

    private fun captureResourceError(url: String?, errorCode: Int, description: String?, isMainFrame: Boolean) {
        LocalDiagnostics.webViewLog.add(
            WebViewEvent(
                timestampMs = System.currentTimeMillis(),
                kind = WebViewEvent.Kind.RESOURCE_ERROR,
                level = if (isMainFrame) "ERROR" else "WARN",
                message = "resource load failed: $description (code $errorCode)" +
                    if (isMainFrame) " [main frame]" else "",
                url = url
            )
        )
    }

    private fun captureHttpError(url: String?, statusCode: Int) {
        LocalDiagnostics.webViewLog.add(
            WebViewEvent(
                timestampMs = System.currentTimeMillis(),
                kind = WebViewEvent.Kind.HTTP_ERROR,
                level = "ERROR",
                message = "HTTP error response: $statusCode",
                url = url
            )
        )
    }

    private fun showError(message: String) {
        Log.w(TAG, message)
        errorText.text = message
        errorText.isVisible = true
        progressBar.isVisible = false
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /**
     * Registers page-level failure listeners as early as possible (at
     * onPageStarted, before the page's own scripts run) so uncaught errors and
     * rejected promises are captured through the console log.
     */
    private fun injectEarlyDiagnostics() {
        val script = """
            (function () {
                if (window.__newcatroidDiag) return;
                window.__newcatroidDiag = true;
                window.addEventListener('error', function (e) {
                    console.error('Uncaught error: ' + e.message + ' (' + (e.filename || location.href) + ':' + e.lineno + ')');
                });
                window.addEventListener('unhandledrejection', function (e) {
                    var reason = e.reason;
                    console.error('Unhandled promise rejection: ' + (reason && reason.stack ? reason.stack : reason));
                });
                // Observe page-created workers before the page attaches its own
                // onerror handler. Worker error events can omit filename,
                // line, or message (especially across origin boundaries), so
                // serialize missing fields explicitly instead of producing an
                // unhelpful "undefined:undefined" diagnostic.
                try {
                    if (typeof window.Worker === 'function' && typeof Proxy === 'function') {
                        var NativeWorker = window.Worker;
                        window.Worker = new Proxy(NativeWorker, {
                            construct: function (target, args, newTarget) {
                                var worker = Reflect.construct(target, args, newTarget);
                                worker.addEventListener('error', function (event) {
                                    var workerError = event.error;
                                    console.error('NewCatroid worker error: ' + JSON.stringify({
                                        workerUrl: String(args[0] || '(not reported)'),
                                        filename: event.filename || '(not reported)',
                                        line: typeof event.lineno === 'number' ? event.lineno : null,
                                        column: typeof event.colno === 'number' ? event.colno : null,
                                        message: event.message || '(not reported)',
                                        errorName: workerError && workerError.name ? workerError.name : null,
                                        errorMessage: workerError && workerError.message ? workerError.message : null,
                                        stack: workerError && workerError.stack ? workerError.stack : null
                                    }));
                                });
                                worker.addEventListener('messageerror', function (event) {
                                    console.error('NewCatroid worker messageerror: ' + JSON.stringify({
                                        workerUrl: String(args[0] || '(not reported)'),
                                        message: event.message || '(not reported)'
                                    }));
                                });
                                return worker;
                            }
                        });
                    }
                } catch (workerObserverError) {
                    console.warn('NewCatroid worker observer could not be installed: ' + workerObserverError);
                }
                console.log('NewCatroid diagnostics listeners installed at ' + location.href);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun reportCapabilities() {
        // Diagnostic capability report. Evaluated as plain JavaScript and
        // surfaced through the console log - no JavaScript bridge involved.
        // Unsupported features are reported as false/absent by the page
        // itself; features the platform has not been tested with are listed
        // in the project documentation.
        val script = """
            (function () {
                var report = {
                    javascript: true,
                    webAssembly: typeof WebAssembly === 'object',
                    webWorker: typeof Worker === 'function',
                    crossOriginIsolated: typeof crossOriginIsolated === 'boolean' ? crossOriginIsolated : false,
                    sharedArrayBuffer: typeof SharedArrayBuffer === 'function',
                    sharedArrayBufferConstructible: (function () {
                        try { return typeof SharedArrayBuffer === 'function' && new SharedArrayBuffer(8).byteLength === 8; }
                        catch (e) { return false; }
                    })(),
                    sharedMemory64: (function () {
                        try {
                            if (typeof WebAssembly !== 'object' || typeof WebAssembly.Memory !== 'function' || typeof BigInt !== 'function') return false;
                            var memory = new WebAssembly.Memory({ initial: BigInt(1), maximum: BigInt(2), shared: true, address: 'i64' });
                            return memory.buffer instanceof SharedArrayBuffer;
                        } catch (e) { return false; }
                    })(),
                    offscreenCanvas: typeof OffscreenCanvas === 'function',
                    audioWorklet: typeof AudioWorkletNode === 'function' && typeof AudioContext === 'function' && !!AudioContext.prototype.audioWorklet,
                    opfsDirectoryApi: !!navigator.storage && typeof navigator.storage.getDirectory === 'function',
                    syncAccessHandleConstructor: typeof FileSystemSyncAccessHandle === 'function',
                    webgpu: typeof navigator !== 'undefined' && navigator.gpu !== undefined && navigator.gpu !== null,
                    webgl: (function () { try { var c = document.createElement('canvas'); return !!(c.getContext('webgl') || c.getContext('experimental-webgl')); } catch (e) { return false; } })(),
                    webgl2: (function () { try { var c = document.createElement('canvas'); return !!c.getContext('webgl2'); } catch (e) { return false; } })(),
                    readyState: document.readyState,
                    scriptTags: document.scripts.length,
                    isSecureContext: window.isSecureContext,
                    userAgent: navigator.userAgent,
                    resources: (function () {
                        try {
                            var entries = performance.getEntriesByType('resource');
                            var failed = [];
                            for (var i = 0; i < entries.length; i++) {
                                var status = entries[i].responseStatus;
                                if (typeof status === 'number' && status >= 400) {
                                    failed.push(entries[i].name + ' -> ' + status);
                                }
                            }
                            return {
                                count: entries.length,
                                failedCount: failed.length,
                                failed: failed.slice(0, 20),
                                scriptCount: entries.filter(function (e) { return /\.(js|mjs)(\?|#|$)/.test(e.name); }).length
                            };
                        } catch (e) { return { error: String(e) }; }
                    })()
                };
                console.log('NewCatroid WebView capabilities: ' + JSON.stringify(report));
                if (report.webgpu) {
                    try {
                        navigator.gpu.requestAdapter().then(function (adapter) {
                            console.log('NewCatroid WebGPU adapter: ' + JSON.stringify({
                                available: !!adapter,
                                features: adapter ? Array.from(adapter.features || []) : []
                            }));
                        }).catch(function (error) {
                            console.error('NewCatroid WebGPU adapter request failed: ' + error);
                        });
                    } catch (error) {
                        console.error('NewCatroid WebGPU adapter probe failed: ' + error);
                    }
                }
                // The ACTUAL response headers the browser received for this
                // document (answers why crossOriginIsolated is false when the
                // server claims to send COOP/COEP).
                fetch(location.href, { method: 'HEAD' }).then(function (r) {
                    console.log('NewCatroid document headers: COOP=' + r.headers.get('cross-origin-opener-policy') +
                        ' COEP=' + r.headers.get('cross-origin-embedder-policy') +
                        ' CORP=' + r.headers.get('cross-origin-resource-policy') +
                        ' type=' + r.headers.get('content-type') +
                        ' status=' + r.status + ' finalUrl=' + location.href);
                }).catch(function (e) {
                    console.error('NewCatroid header probe failed: ' + e);
                });
                return JSON.stringify(report);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val json = decodeJsString(raw) ?: return@evaluateJavascript
            try {
                val report = JSONObject(json)
                val missing = ArrayList<String>()
                if (report.has("crossOriginIsolated") && !report.getBoolean("crossOriginIsolated")) {
                    missing.add("cross-origin isolation (COOP/COEP)")
                }
                if (report.has("webgpu") && !report.getBoolean("webgpu")) {
                    missing.add("WebGPU")
                }
                if (missing.isNotEmpty() && !compatNoticeShownForPage) {
                    compatNoticeShownForPage = true
                    compatNotice.text = "This WebView is missing " + missing.joinToString(" and ") +
                        " - some games and sites can't run here. Tap to open in your browser."
                    compatNotice.isVisible = true
                }
            } catch (e: Exception) {
                Log.w(TAG, "Capability report parse failed: ${e.message}")
            }
        }
    }

    /** Decodes the JSON string literal evaluateJavascript returns. */
    private fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return try {
            JSONTokener(raw).nextValue() as? String
        } catch (e: Exception) {
            null
        }
    }

    /** Binary resources load on the fast path; code and documents get headers. */
    private fun wantsIsolationHeaders(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
        return ext !in passthroughExtensions
    }

    private inner class LocalWebViewClient : WebViewClient() {

        /**
         * Injects COOP/COEP headers into documents, scripts, workers and wasm
         * responses so pages become crossOriginIsolated (what SharedArrayBuffer,
         * WASM threads and WebGPU-based games require). Large binary resources
         * (images, audio/video, archives, fonts) are left to the normal network
         * path. Any failure falls back to normal loading - never breaks a page.
         */
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val method = request?.method ?: return null
            if (!method.equals("GET", ignoreCase = true)) return null
            val uri = request.url ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (!wantsIsolationHeaders(uri.toString())) return null
            return try {
                val connection = URL(uri.toString()).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 60000
                connection.instanceFollowRedirects = true
                view?.settings?.userAgentString?.let { connection.setRequestProperty("User-Agent", it) }
                CookieManager.getInstance().getCookie(uri.toString())?.let {
                    connection.setRequestProperty("Cookie", it)
                }
                // Forward Range so partial requests (streamed media/wasm) work;
                // Accept-Encoding is left to HttpURLConnection so it decodes.
                request.requestHeaders["Range"]?.let { connection.setRequestProperty("Range", it) }

                val status = connection.responseCode
                val contentType = connection.contentType
                val mime = contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
                val charset = contentType?.substringAfter("charset=", "")?.trim()?.takeIf { it.isNotEmpty() }
                val headers = LinkedHashMap<String, String>()
                for ((key, values) in connection.headerFields) {
                    if (key != null && values != null && values.isNotEmpty()) {
                        headers[key] = values.first()
                    }
                }
                connection.headerFields["Set-Cookie"]?.forEach {
                    CookieManager.getInstance().setCookie(uri.toString(), it)
                }
                if (headers.keys.none { it.equals("Cross-Origin-Opener-Policy", ignoreCase = true) }) {
                    headers["Cross-Origin-Opener-Policy"] = "same-origin"
                }
                if (headers.keys.none { it.equals("Cross-Origin-Embedder-Policy", ignoreCase = true) }) {
                    headers["Cross-Origin-Embedder-Policy"] = "credentialless"
                }
                val stream = if (status >= 400) {
                    connection.errorStream ?: connection.inputStream
                } else {
                    connection.inputStream
                }
                WebResourceResponse(mime, charset, status, connection.responseMessage ?: "", headers, stream)
            } catch (e: Exception) {
                Log.w(TAG, "Isolation header passthrough failed for $uri: ${e.message}")
                null
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url?.toString() ?: return false
            if (EmbeddedWebViewManager.isAllowedOrigin(url) ||
                EmbeddedWebViewManager.isUserApprovedOrigin(url)
            ) {
                return false // load inside this WebView
            }
            if (EmbeddedWebViewManager.isHttpUrl(url)) {
                offerExternalNavigation(url)
                return true
            }
            LocalDiagnostics.webViewLog.add(
                WebViewEvent(
                    timestampMs = System.currentTimeMillis(),
                    kind = WebViewEvent.Kind.NAVIGATION_ERROR,
                    level = "WARN",
                    message = "navigation blocked (origin not allowed)",
                    url = url
                )
            )
            showError("Navigation blocked (origin not allowed): $url")
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progressBar.isVisible = true
            errorText.isVisible = false
            urlText.text = url
            injectEarlyDiagnostics()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            progressBar.isVisible = false
            reportCapabilities()
            // Subresources often finish after the main frame: probe again a few
            // seconds later so the resource-timing summary is complete.
            webView.postDelayed({ reportCapabilities() }, 3000)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?
        ) {
            super.onReceivedError(view, request, error)
            // Capture every failed resource (not only the main frame) - a
            // single failing script or texture is enough to stall a game.
            captureResourceError(
                request?.url?.toString(),
                error?.errorCode ?: -1,
                error?.description?.toString(),
                request?.isForMainFrame == true
            )
            if (request?.isForMainFrame == true) {
                showError("Failed to load ${request.url}: ${error?.description} (${error?.errorCode})")
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            captureHttpError(request?.url?.toString(), errorResponse?.statusCode ?: -1)
        }
    }

    private inner class LocalWebChromeClient : WebChromeClient() {

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            super.onProgressChanged(view, newProgress)
            progressBar.progress = newProgress
            if (newProgress >= 100) progressBar.isVisible = false
        }

        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
            val message = consoleMessage?.message() ?: return false
            val level = consoleMessage.messageLevel()?.name ?: "LOG"
            captureConsole(
                level,
                message,
                consoleMessage.sourceId(),
                consoleMessage.lineNumber()
            )
            val line = "JS console (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}): $message"
            when (consoleMessage.messageLevel()) {
                android.webkit.ConsoleMessage.MessageLevel.ERROR -> Log.e(TAG, line)
                android.webkit.ConsoleMessage.MessageLevel.WARNING -> Log.w(TAG, line)
                else -> if (BuildConfig.DEBUG) Log.d(TAG, line) else Log.i(TAG, line)
            }
            return true
        }
    }

    companion object {
        private const val TAG = "EmbeddedWebView"
        const val EXTRA_URL = "org.catrobat.catroid.extra.EMBEDDED_WEBVIEW_URL"

        /** File extensions left on the normal network path (no header injection). */
        private val passthroughExtensions = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "svg",
            "mp4", "webm", "mkv", "avi", "mov",
            "mp3", "ogg", "wav", "m4a", "flac", "aac",
            "ttf", "otf", "woff", "woff2", "eot",
            "zip", "7z", "rar", "tar", "gz", "br", "bz2", "xz",
            "dat", "bin", "pak", "bundle", "unityweb"
        )
    }
}
