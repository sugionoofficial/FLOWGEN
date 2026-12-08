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
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import org.json.JSONTokener

/** Cookie sesi ChatGPT yang menandakan login berhasil. */
internal const val CHATGPT_SESSION_COOKIE = "__Secure-next-auth.session-token"
internal const val CHATGPT_ORIGIN = "https://chatgpt.com"

/**
 * User-Agent Chrome mobile tanpa penanda WebView ("; wv" / "Version/4.0") supaya
 * "Continue with Google" tidak ditolak Google (disallowed_useragent).
 */
internal fun chatGptUserAgent(context: Context): String =
    WebSettings.getDefaultUserAgent(context)
        .replace("; wv)", ")")
        .replace(Regex("Version/\\d+(\\.\\d+)* "), "")

/**
 * Admin Center → Provider → ChatGPT → Login. Halaman login ChatGPT asli (Continue
 * with Google seperti biasa) di proses terpisah `:chatgpt_login` dengan cookie
 * bersih, jadi setiap akun login dari nol. Setelah sesi terbaca, email + cookie
 * chatgpt.com dikembalikan ke Admin Center (disimpan di server oleh proses utama).
 */
class ChatGptLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val EXTRA_EMAIL = "email"
        const val EXTRA_COOKIES = "cookies"

        fun intent(context: Context, accountId: String): Intent =
            Intent(context, ChatGptLoginActivity::class.java).putExtra(EXTRA_ACCOUNT_ID, accountId)
    }

    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var accountId = ""
    private var finished = false
    private var status by mutableStateOf("Menyiapkan halaman login ChatGPT…")
    private var loading by mutableStateOf(true)
    private var successEmail by mutableStateOf("")
    private var pageUrl by mutableStateOf("")

    private val poll = object : Runnable {
        override fun run() {
            if (finished) return
            checkSession()
            main.postDelayed(this, 2500L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        // Proses :chatgpt_login punya direktori data WebView sendiri.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { WebView.setDataDirectorySuffix("chatgpt_login") }
        super.onCreate(savedInstanceState)
        accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID).orEmpty()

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
                mediaPlaybackRequiresUserGesture = true
                userAgentString = chatGptUserAgent(this@ChatGptLoginActivity)
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    loading = true
                    pageUrl = url.orEmpty()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loading = false
                    pageUrl = url.orEmpty()
                    status = when {
                        url.orEmpty().contains("accounts.google.com") -> "Pilih / masuk akun Google…"
                        url.orEmpty().contains("auth.openai.com") || url.orEmpty().contains("/auth/") -> "Pilih \"Continue with Google\" untuk login."
                        else -> "Menunggu login selesai…"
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
            wv.loadUrl("$CHATGPT_ORIGIN/auth/login")
            main.postDelayed(poll, 4000L)
        }

        setContent {
            BackHandler {
                val w = webView
                if (w != null && w.canGoBack() && successEmail.isEmpty()) w.goBack() else cancel()
            }
            Column(Modifier.fillMaxSize().background(Color(0xFF09090B)).statusBarsPadding().navigationBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF17171C)).padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { cancel() }) { Icon(Icons.Default.Close, "Tutup", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text("Login ChatGPT", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(status, color = Color(0xFF96969F), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { webView?.reload() }) { Icon(Icons.Default.Refresh, "Muat ulang", tint = Color.White) }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Color(0xFF10A37F), trackColor = Color.Transparent)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(factory = { wv }, modifier = Modifier.fillMaxSize())
                    if (successEmail.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxSize().background(Color(0xEE09090B)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF39FF88), modifier = Modifier.size(56.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("Login berhasil", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(successEmail, color = Color(0xFF96969F), fontSize = 11.sp)
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(color = Color(0xFF39FF88), strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Menyimpan akun…", color = Color(0xFF96969F), fontSize = 10.sp)
                            }
                        }
                    }
                }
                Text(
                    "Login seperti biasa (Continue with Google). Sesi akun disimpan aman di server FLOWGEN untuk Chat-GPT.",
                    color = Color(0xFF96969F), fontSize = 8.sp, lineHeight = 11.sp,
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF17171C)).padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        // Mail masuk (kode/link verifikasi) tampil di atas layar — tidak perlu keluar dari login.
        com.flowgen.ai.mail.MailBanner.attach(this) { url -> webView?.loadUrl(url) }
    }

    /** Cek /api/auth/session (2 langkah: picu fetch → baca hasil di putaran berikutnya). */
    private fun checkSession() {
        val wv = webView ?: return
        if (!pageUrl.startsWith(CHATGPT_ORIGIN)) return
        val js = """
            (function(){
              var prev = window.__fgSess || '';
              if (!window.__fgSessBusy) {
                window.__fgSessBusy = true;
                fetch('/api/auth/session', {credentials: 'include'}).then(function(r){ return r.json(); }).then(function(j){
                  window.__fgSess = JSON.stringify({email: (j && j.user && j.user.email) || '', name: (j && j.user && j.user.name) || '', ok: !!(j && j.accessToken)});
                }).catch(function(e){ window.__fgSess = JSON.stringify({err: String(e)}); }).finally(function(){ window.__fgSessBusy = false; });
              }
              return prev;
            })();
        """.trimIndent()
        wv.evaluateJavascript(js) { raw ->
            val txt = runCatching { JSONTokener(raw ?: "").nextValue() as? String }.getOrNull().orEmpty()
            if (txt.isBlank()) return@evaluateJavascript
            val o = runCatching { JSONObject(txt) }.getOrNull() ?: return@evaluateJavascript
            if (!o.optBoolean("ok")) return@evaluateJavascript
            val cookies = CookieManager.getInstance().getCookie(CHATGPT_ORIGIN).orEmpty()
            if (!cookies.contains(CHATGPT_SESSION_COOKIE)) {
                status = "Login terbaca, menunggu cookie sesi…"
                return@evaluateJavascript
            }
            val email = o.optString("email").ifBlank { o.optString("name") }.ifBlank { "Akun ChatGPT" }
            succeed(email, cookies)
        }
    }

    private fun succeed(email: String, cookies: String) {
        if (finished) return
        finished = true
        main.removeCallbacks(poll)
        successEmail = email
        status = "Login berhasil: $email"
        setResult(
            Activity.RESULT_OK,
            Intent().putExtra(EXTRA_ACCOUNT_ID, accountId).putExtra(EXTRA_EMAIL, email).putExtra(EXTRA_COOKIES, cookies)
        )
        main.postDelayed({ cleanupAndFinish() }, 1200L)
    }

    private fun cancel() {
        if (finished && successEmail.isNotEmpty()) return
        finished = true
        main.removeCallbacks(poll)
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_ACCOUNT_ID, accountId))
        cleanupAndFinish()
    }

    /** Cookie dihapus lagi agar login akun berikutnya dimulai bersih. */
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
