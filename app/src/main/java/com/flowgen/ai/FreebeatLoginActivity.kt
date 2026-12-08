package com.flowgen.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/**
 * Admin Center → Provider → Freebeat → Login. Halaman OAuth Freebeat asli
 * (login Freebeat / Google seperti biasa) di proses terpisah `:freebeat_login`
 * dengan cookie bersih, jadi tiap akun login dari nol dan cookie Google Flow di
 * proses utama tidak tersentuh. Freebeat mengalihkan ke callback edge function
 * `freebeat-music`, yang menukar kode OAuth (PKCE) dan menyimpan token di server.
 */
class FreebeatLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_AUTHORIZE_URL = "authorize_url"
        const val EXTRA_REDIRECT_URI = "redirect_uri"
        const val EXTRA_STATE = "state"
        const val EXTRA_RESULT = "result"
        const val EXTRA_MESSAGE = "message"

        fun intent(context: Context, accountId: String, authorizeUrl: String, redirectUri: String, state: String): Intent =
            Intent(context, FreebeatLoginActivity::class.java)
                .putExtra(EXTRA_ACCOUNT_ID, accountId)
                .putExtra(EXTRA_AUTHORIZE_URL, authorizeUrl)
                .putExtra(EXTRA_REDIRECT_URI, redirectUri)
                .putExtra(EXTRA_STATE, state)
    }

    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var accountId = ""
    private var redirectUri = ""
    private var state = ""
    private var finished = false
    private var callbackSeen = false
    private var status by mutableStateOf("Membuka halaman login Freebeat…")
    private var loading by mutableStateOf(true)
    private var outcome by mutableStateOf("")
    private var outcomeMessage by mutableStateOf("")

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { WebView.setDataDirectorySuffix("freebeat_login") }
        super.onCreate(savedInstanceState)
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()
        redirectUri = intent.getStringExtra(EXTRA_REDIRECT_URI).orEmpty()
        state = intent.getStringExtra(EXTRA_STATE).orEmpty()
        val authorizeUrl = intent.getStringExtra(EXTRA_AUTHORIZE_URL).orEmpty()

        // Kode verifikasi otomatis dari kotak masuk (cadangan bila banner mail
        // masuk tidak sempat tampil): tinggal ketuk untuk menempel di kolom kode.
        val otp = androidx.compose.runtime.mutableStateOf("")
        val otpStatus = androidx.compose.runtime.mutableStateOf("")
        val otpBusy = androidx.compose.runtime.mutableStateOf(false)

        val wv = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(false)
                loadWithOverviewMode = true
                useWideViewPort = true
                // UA Chrome tanpa penanda WebView agar "Continue with Google" tidak ditolak.
                userAgentString = chatGptUserAgent(this@FreebeatLoginActivity)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    // Skema non-http (intent://, market://) tidak dibuka di WebView login.
                    return !(u.startsWith("https://") || u.startsWith("http://"))
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    loading = true
                    if (isCallback(url)) {
                        callbackSeen = true
                        status = "Menyimpan akun Freebeat…"
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loading = false
                    val u = url.orEmpty()
                    if (isCallback(u)) {
                        callbackSeen = true
                        readCallbackBody()
                        return
                    }
                    status = when {
                        u.contains("accounts.google.com") -> "Pilih / masuk akun Google…"
                        u.contains("/oauth/authorize") || u.contains("consent") -> "Setujui akses FLOWGEN (read + generate)…"
                        else -> "Login ke akun Freebeat…"
                    }
                }
            }
            webChromeClient = WebChromeClient()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        webView = wv

        // Mulai dari nol: hapus cookie & storage sisa login akun sebelumnya.
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            if (authorizeUrl.startsWith("https://")) wv.loadUrl(authorizeUrl)
            else finishWith("failed", "URL login Freebeat tidak valid.")
        }

        setContent {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            BackHandler {
                val w = webView
                if (w != null && w.canGoBack() && outcome.isEmpty() && !callbackSeen) w.goBack() else cancel()
            }
            Column(Modifier.fillMaxSize().background(Color(0xFF09090B)).statusBarsPadding().navigationBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF17171C)).padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { cancel() }) { Icon(Icons.Default.Close, "Tutup", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text("Login Freebeat", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(status, color = Color(0xFF96969F), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // Ambil kode verifikasi langsung dari kotak masuk (cadangan
                    // banner mail masuk): kode disalin otomatis & bisa disisipkan
                    // ke kolom kode pada halaman login.
                    Surface(
                        onClick = {
                            if (!otpBusy.value) {
                                otpBusy.value = true
                                otpStatus.value = "Mencari kode di kotak masuk…"
                                scope.launch {
                                    val found = withContext(Dispatchers.IO) { findVerificationCode() }
                                    otpBusy.value = false
                                    if (found != null) {
                                        otp.value = found
                                        otpStatus.value = "Kode ditemukan & disalin"
                                        copyCode(found)
                                    } else {
                                        otpStatus.value = "Belum ada email kode. Tunggu sebentar lalu coba lagi."
                                    }
                                }
                            }
                        },
                        color = Color(0x22FFFFFF), shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (otpBusy.value) CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(11.dp))
                            else Text("KODE", color = FreebeatPink, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = { webView?.reload() }) { Icon(Icons.Default.Refresh, "Muat ulang", tint = Color.White) }
                }
                // Kode terbaru: ketuk untuk salin lagi.
                if (otp.value.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().background(Color(0xFF141418)).padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kode verifikasi:", color = Color(0xFF96969F), fontSize = 9.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            otp.value, color = Color(0xFF22D3EE), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                copyCode(otp.value)
                            }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("ketuk untuk salin", color = Color(0xFF96969F), fontSize = 8.sp)
                    }
                } else if (otpStatus.value.isNotBlank()) {
                    Text(
                        otpStatus.value, color = Color(0xFF96969F), fontSize = 8.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = FreebeatPink, trackColor = Color.Transparent)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(factory = { wv }, modifier = Modifier.fillMaxSize())
                    if (callbackSeen || outcome.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxSize().background(Color(0xF209090B)).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            when (outcome) {
                                "connected" -> Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF39FF88), modifier = Modifier.size(56.dp))
                                "failed" -> Icon(Icons.Default.ErrorOutline, null, tint = Color(0xFFFF3B47), modifier = Modifier.size(56.dp))
                                else -> CircularProgressIndicator(color = FreebeatPink, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                when (outcome) { "connected" -> "Login Freebeat berhasil"; "failed" -> "Login Freebeat gagal"; else -> "Menyimpan akun…" },
                                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold
                            )
                            if (outcomeMessage.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(outcomeMessage, color = Color(0xFF96969F), fontSize = 11.sp, textAlign = TextAlign.Center)
                            }
                            if (outcome.isEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(4.dp))
                                    Text("Token disimpan aman di server FLOWGEN.", color = Color(0xFF96969F), fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
                Text(
                    "Login seperti biasa lalu setujui akses FLOWGEN. Token Freebeat disimpan di server (tidak di HP) untuk Freebeat Music.",
                    color = Color(0xFF96969F), fontSize = 8.sp, lineHeight = 11.sp,
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF17171C)).padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        // Mail masuk (kode/link verifikasi) tampil di atas layar — tidak perlu keluar dari login.
        com.flowgen.ai.mail.MailBanner.attach(this) { url -> webView?.loadUrl(url) }
    }

    /** Salin kode ke clipboard (tinggal tempel di kolom kode halaman login). */
    private fun copyCode(code: String) {
        runCatching {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("Kode verifikasi", code))
            android.widget.Toast.makeText(this, "Kode $code disalin", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Cari kode verifikasi terbaru untuk email akun di kotak masuk Mail
     * (IMAP Gmail dari fitur Mail). null = belum ada email / Mail belum diatur.
     */
    private fun findVerificationCode(): String? {
        val watch = com.flowgen.ai.mail.MailWatch.target(this) ?: return null
        val config = com.flowgen.ai.mail.MailVault.load(this)
        val acc = config.account(watch) ?: config.inboxAccount ?: return null
        val msgs = runCatching {
            kotlinx.coroutines.runBlocking { com.flowgen.ai.mail.MailEngine.messagesFor(acc, watch, 5) }
        }.getOrNull() ?: return null
        return msgs.sortedByDescending { it.date }.firstNotNullOfOrNull { it.code }
    }

    private fun isCallback(url: String?): Boolean =
        redirectUri.isNotBlank() && url.orEmpty().startsWith(redirectUri)

    /** Callback mengembalikan JSON {freebeat: connected|failed, message}. */
    private fun readCallbackBody() {
        val wv = webView ?: return
        wv.evaluateJavascript("(function(){return document.body ? document.body.innerText : '';})()") { raw ->
            val txt = runCatching { JSONTokener(raw ?: "").nextValue() as? String }.getOrNull().orEmpty()
            val o = runCatching { JSONObject(txt.substring(txt.indexOf('{').coerceAtLeast(0))) }.getOrNull()
            val result = o?.optString("freebeat").orEmpty()
            val message = o?.optString("message").orEmpty()
            if (result == "connected" || result == "failed") {
                finishWith(result, message)
            } else {
                // Isi tidak terbaca — Admin Center memeriksa hasilnya lewat oauth_result.
                finishWith("check", "")
            }
        }
    }

    private fun finishWith(result: String, message: String) {
        if (finished) return
        finished = true
        outcome = if (result == "check") "" else result
        outcomeMessage = message
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_ACCOUNT_ID, accountId).putExtra(EXTRA_STATE, state)
                .putExtra(EXTRA_RESULT, result).putExtra(EXTRA_MESSAGE, message)
        )
        main.postDelayed({ cleanupAndFinish() }, if (result == "failed") 2200L else 1200L)
    }

    private fun cancel() {
        if (finished) return
        finished = true
        setResult(
            if (callbackSeen) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Intent().putExtra(EXTRA_ACCOUNT_ID, accountId).putExtra(EXTRA_STATE, state)
                .putExtra(EXTRA_RESULT, if (callbackSeen) "check" else "cancelled")
        )
        cleanupAndFinish()
    }

    private fun cleanupAndFinish() {
        runCatching { webView?.stopLoading() }
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush(); if (!isFinishing) finish() }
        main.postDelayed({ if (!isFinishing) finish() }, 2000L)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { webView?.destroy() }
        webView = null
        super.onDestroy()
    }
}
