package com.flowgen.ai.metadata

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Menjalankan `assets/metadata/mediaMetadata.js` (disalin apa adanya dari
 * BLEA-AI) di WebView tersembunyi, sehingga proses scan & pembersihan
 * metadata sama persis dengan BLEA. File yang dipilih disajikan ke WebView
 * lewat URL virtual `https://appassets.androidplatform.net/metadata-input/<id>`
 * (dibaca langsung dari ContentResolver), hasil bersih dikirim balik per
 * potongan base64 dan ditulis ke file cache.
 */
class MetadataEngine(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val outputs = ConcurrentHashMap<String, File>()
    private val outputStreams = ConcurrentHashMap<String, FileOutputStream>()
    private val seq = AtomicLong(0)
    private val readyDeferred = CompletableDeferred<Unit>()

    @Volatile private var inputId: String = ""
    @Volatile private var inputUri: Uri? = null

    val webView: WebView = createWebView(context)

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.blockNetworkLoads = false
        addJavascriptInterface(Bridge(), "FlowGenMeta")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                intercept(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
        }
        loadUrl("https://$HOST/metadata/engine.html")
    }

    private fun intercept(url: Uri): WebResourceResponse? {
        if (url.host != HOST) return notFound()
        val path = url.path.orEmpty()
        return try {
            when {
                path.startsWith("/metadata-input/") -> {
                    val id = path.removePrefix("/metadata-input/")
                    val uri = inputUri
                    if (id != inputId || uri == null) return notFound()
                    val stream = appContext.contentResolver.openInputStream(uri) ?: return notFound()
                    WebResourceResponse("application/octet-stream", null, stream).apply {
                        responseHeaders = mapOf("Cache-Control" to "no-store")
                    }
                }
                path.startsWith("/metadata/") -> {
                    val name = path.removePrefix("/metadata/")
                    if (name.isBlank() || name.contains("..")) return notFound()
                    val mime = when {
                        name.endsWith(".js") -> "text/javascript"
                        name.endsWith(".html") -> "text/html"
                        else -> "text/plain"
                    }
                    WebResourceResponse(mime, "utf-8", appContext.assets.open("metadata/$name"))
                }
                else -> notFound()
            }
        } catch (_: Exception) {
            notFound()
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private inner class Bridge {
        @JavascriptInterface
        fun ready() {
            readyDeferred.complete(Unit)
        }

        @JavascriptInterface
        fun onResult(reqId: String, json: String) {
            outputStreams.remove(reqId)?.runCatching { close() }
            pending.remove(reqId)?.complete(json)
        }

        @JavascriptInterface
        fun beginOutput(reqId: String): Boolean {
            val file = outputs[reqId] ?: return false
            return runCatching {
                file.parentFile?.mkdirs()
                outputStreams.remove(reqId)?.close()
                outputStreams[reqId] = FileOutputStream(file, false)
                true
            }.getOrDefault(false)
        }

        @JavascriptInterface
        fun writeOutput(reqId: String, base64: String): Boolean {
            val stream = outputStreams[reqId] ?: return false
            return runCatching {
                stream.write(Base64.decode(base64, Base64.DEFAULT))
                true
            }.getOrDefault(false)
        }
    }

    private suspend fun call(script: (String) -> String, timeoutMs: Long, output: File? = null): JSONObject {
        withTimeout(20_000) { readyDeferred.await() }
        val reqId = "r" + seq.incrementAndGet()
        val deferred = CompletableDeferred<String>()
        pending[reqId] = deferred
        if (output != null) outputs[reqId] = output
        try {
            withContext(Dispatchers.Main) { webView.evaluateJavascript(script(reqId), null) }
            val text = withTimeout(timeoutMs) { deferred.await() }
            return JSONObject(text)
        } finally {
            pending.remove(reqId)
            outputs.remove(reqId)
            outputStreams.remove(reqId)?.runCatching { close() }
        }
    }

    /** Pilih file baru untuk dipindai / dibersihkan. */
    fun setInput(uri: Uri) {
        inputUri = uri
        inputId = UUID.randomUUID().toString()
        main.post { webView.evaluateJavascript("window.__fgMetaReset && window.__fgMetaReset()", null) }
    }

    fun clearInput() {
        inputUri = null
        inputId = ""
        main.post { webView.evaluateJavascript("window.__fgMetaReset && window.__fgMetaReset()", null) }
    }

    /** scanMediaMetadata + compactScanSummary + extractVisualFrames (BLEA). */
    suspend fun scan(fileName: String, mimeType: String): JSONObject {
        val id = inputId
        return call({ req ->
            "window.__fgMetaScan(${q(req)}, ${q(id)}, ${q(fileName)}, ${q(mimeType)})"
        }, timeoutMs = 120_000)
    }

    /** mergeAiScanFindings / buildBinaryOnlyScan (BLEA) dari respons edge function. */
    suspend fun finalize(aiResponse: JSONObject?, transportError: String?): JSONObject =
        call({ req ->
            "window.__fgMetaFinalize(${q(req)}, ${aiResponse?.toString() ?: "null"}, ${q(transportError.orEmpty())})"
        }, timeoutMs = 30_000)

    /** stripMediaMetadata (BLEA). Hasil bersih ditulis ke [output]. */
    suspend fun clean(fileName: String, mimeType: String, output: File): JSONObject {
        val id = inputId
        return call({ req ->
            "window.__fgMetaClean(${q(req)}, ${q(id)}, ${q(fileName)}, ${q(mimeType)})"
        }, timeoutMs = 600_000, output = output)
    }

    fun destroy() {
        pending.values.forEach { it.cancel() }
        pending.clear()
        outputStreams.values.forEach { runCatching { it.close() } }
        outputStreams.clear()
        main.post {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("FlowGenMeta")
                webView.destroy()
            }
        }
    }

    private fun q(value: String): String = JSONObject.quote(value)

    companion object {
        const val HOST = "appassets.androidplatform.net"
    }
}
