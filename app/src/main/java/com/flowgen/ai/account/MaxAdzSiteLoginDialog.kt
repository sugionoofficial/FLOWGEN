package com.flowgen.ai.account

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI

private const val MAXADZ_SITE_URL = "https://maxadz.com/"
private val SlBg = Color(0xFF0B0906)
private val SlPanel = Color(0xFF17130E)
private val SlAccent = Color(0xFFFF8A1F)
private val SlMuted = Color(0xFF9C948A)
private val SlOk = Color(0xFF39FF88)
private val SlRed = Color(0xFFFF5A47)

/**
 * Kait JS: rekam setiap respons fetch/XHR ke /auth/ yang memuat accessToken
 * (respons login/register/refresh situs MaxAdz) ke window.__mxTokens.
 * Dipasang di setiap onPageStarted sehingga ikut berlaku di route mana pun.
 */
private val MX_HOOK_JS = """
(function(){
  if (window.__mxHooked) return; window.__mxHooked = true;
  function authUrl(value){
    try {
      var u = new URL(value, window.location.href);
      return u.protocol === 'https:' && (u.hostname === 'maxadz.com' || u.hostname === 'www.maxadz.com') &&
        (!u.port || u.port === '443') && !u.username && !u.password &&
        (u.pathname.indexOf('/api/auth/') === 0 || u.pathname.indexOf('/auth/') === 0);
    } catch(e){ return false; }
  }
  function hasAccess(t, depth){
    if (depth > 8 || t == null) return false;
    if (typeof t === 'string') {
      try { return hasAccess(JSON.parse(t), depth + 1); } catch(e){ return false; }
    }
    if (typeof t !== 'object') return false;
    if (typeof t.accessToken === 'string' && t.accessToken.trim()) return true;
    return Object.keys(t).some(function(k){ return hasAccess(t[k], depth + 1); });
  }
  function grab(t){ try{ if (hasAccess(t, 0)) window.__mxTokens = t; }catch(e){} }
  var of = window.fetch;
  if (of) {
    window.fetch = function(){
      var res = of.apply(this, arguments);
      try {
        var req = arguments[0];
        var url = typeof req === 'string' ? req : (req && (req.url || req.href)) || '';
        if (authUrl(url)) {
          res.then(function(r){ try{ if (r.ok) r.clone().text().then(grab); }catch(e){} }).catch(function(){});
        }
      } catch(e){}
      return res;
    };
  }
  var oo = XMLHttpRequest.prototype.open;
  var os = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function(m, u){ this.__mxUrl = u; return oo.apply(this, arguments); };
  XMLHttpRequest.prototype.send = function(){
    var self = this;
    this.addEventListener('load', function(){
      try{
        if (authUrl(self.__mxUrl) && self.status >= 200 && self.status < 300) grab(self.responseText);
      }catch(e){}
    });
    return os.apply(this, arguments);
  };
})();
"""

/** Buka kartu login: sekali klik tombol Login/Masuk bila terlihat (modal atau navigasi). */
private val MX_AUTOCLICK_JS = """
(function(){
  if (window.__mxAutoClicked) return 'skip';
  window.__mxAutoClicked = true;
  setTimeout(function(){
    try {
      var els = [].slice.call(document.querySelectorAll('button,a,[role=button]'));
      for (var i = 0; i < els.length; i++) {
        var t = (els[i].innerText || '').trim();
        if (/^(login|log in|masuk|sign in|sign-in|登录|登入)$/i.test(t) && els[i].offsetParent) {
          els[i].click(); return;
        }
      }
    } catch(e){}
  }, 1200);
  return 'ok';
})();
"""

/** Ambil string mentah berisi accessToken: hasil rekaman hook dulu, lalu storage. */
private val MX_EXTRACT_JS = """
(function(){
  try {
    function hasAccess(t, depth){
      if (depth > 8 || t == null) return false;
      if (typeof t === 'string') {
        try { return hasAccess(JSON.parse(t), depth + 1); } catch(e){ return false; }
      }
      if (typeof t !== 'object') return false;
      if (typeof t.accessToken === 'string' && t.accessToken.trim()) return true;
      return Object.keys(t).some(function(k){ return hasAccess(t[k], depth + 1); });
    }
    if (hasAccess(window.__mxTokens, 0)) return window.__mxTokens;
    function plain(value){
      if (typeof value !== 'string' || !value.trim()) return '';
      try {
        var parsed = JSON.parse(value);
        if (typeof parsed === 'string') return parsed.trim();
        return parsed && typeof parsed === 'object' ? '' : value.trim();
      } catch(e){ return value.trim(); }
    }
    function separate(store){
      var access = plain(store.getItem('accessToken')) || plain(store.getItem('access_token'));
      var refresh = plain(store.getItem('refreshToken')) || plain(store.getItem('refresh_token'));
      return access ? JSON.stringify({accessToken:access, refreshToken:refresh}) : '';
    }
    var out = '';
    try { out = separate(localStorage); } catch(e){}
    if (!out) { try { out = separate(sessionStorage); } catch(e){} }
    if (out) return out;
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i); var v = localStorage.getItem(k);
        if (hasAccess(v, 0)) { out = v; break; }
      }
    } catch(e){}
    if (!out) {
      try {
        for (var j = 0; j < sessionStorage.length; j++) {
          var k2 = sessionStorage.key(j); var v2 = sessionStorage.getItem(k2);
          if (hasAccess(v2, 0)) { out = v2; break; }
        }
      } catch(e){}
    }
    return out;
  } catch(e){ return ''; }
})();
"""

/** Hanya halaman HTTPS MaxAdz yang boleh memuat form login di WebView ini. */
internal fun isMaxAdzOfficialUrl(value: String?): Boolean {
    if (value.isNullOrBlank()) return false
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    val host = uri.host?.lowercase() ?: return false
    return uri.scheme?.equals("https", ignoreCase = true) == true &&
        (host == "maxadz.com" || host == "www.maxadz.com") &&
        (uri.port == -1 || uri.port == 443) && uri.rawUserInfo == null
}

/** Ambil token dari objek respons atau storage (termasuk JSON bersarang/string). */
internal fun parseMaxAdzTokens(raw: String): Pair<String, String>? {
    fun find(value: Any?, depth: Int): Pair<String, String>? {
        if (depth > 8) return null
        when (value) {
            is String -> {
                val text = value.trim()
                if (text.isEmpty() || text.first() !in "{[\"") return null
                return find(runCatching { JSONTokener(text).nextValue() }.getOrNull(), depth + 1)
            }
            is JSONObject -> {
                val access = (value.opt("accessToken") as? String)?.trim().orEmpty()
                if (access.isNotEmpty() && access.length <= 8192) {
                    val refresh = (value.opt("refreshToken") as? String)?.trim().orEmpty()
                    return access to refresh.take(4096)
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    val found = find(value.opt(keys.next()), depth + 1)
                    if (found != null) return found
                }
            }
            is JSONArray -> for (i in 0 until value.length()) {
                val found = find(value.opt(i), depth + 1)
                if (found != null) return found
            }
        }
        return null
    }
    return find(raw, 0)
}

/**
 * Kartu login ASLI MaxAdz: WebView membuka situs resmi, admin login seperti
 * biasa, sesi (token) ditangkap dari respons /auth/ lalu disimpan ke
 * Supabase lewat [onSave].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MaxAdzSiteLoginDialog(
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (accessToken: String, refreshToken: String) -> Unit
) {
    var status by remember { mutableStateOf("Memuat situs MaxAdz…") }
    var tokenReady by remember { mutableStateOf(false) }
    var tokenRaw by remember { mutableStateOf("") }
    var pageUrl by remember { mutableStateOf(MAXADZ_SITE_URL) }
    var pageError by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun clearSession() {
        tokenRaw = ""
        tokenReady = false
    }

    fun blockPage(message: String) {
        clearSession()
        pageError = message
        status = message
    }

    fun handleNavigation(url: String?): Boolean {
        if (isMaxAdzOfficialUrl(url)) return false
        blockPage("Navigasi diblokir: login hanya di https://maxadz.com. Jangan masukkan sandi di situs lain.")
        return true
    }

    // Pasang kait pada halaman resmi; jangan pernah menyimpan sesi dari navigasi lain.
    val pageStarted: (WebView?, String?) -> Unit = { view, url ->
        if (url != null && isMaxAdzOfficialUrl(url)) {
            val previousHost = runCatching { URI(pageUrl).host }.getOrNull()?.lowercase()?.removePrefix("www.")
            val nextHost = runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")
            if (previousHost != null && previousHost != nextHost) clearSession()
            pageUrl = url
            pageError = ""
            status = "Memuat halaman…"
            view?.evaluateJavascript(MX_HOOK_JS, null)
        } else if (url != null && url != "about:blank") {
            handleNavigation(url)
            view?.stopLoading()
            view?.loadUrl("about:blank")
        }
    }

    // Polling: hanya token terurai dari halaman resmi dan tanpa kesalahan TLS.
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            val wv = webView ?: continue
            if (pageError.isNotBlank() || !isMaxAdzOfficialUrl(wv.url ?: pageUrl)) continue
            wv.evaluateJavascript(MX_EXTRACT_JS) { raw ->
                if (pageError.isNotBlank() || !isMaxAdzOfficialUrl(wv.url ?: pageUrl)) return@evaluateJavascript
                val s = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                if (parseMaxAdzTokens(s) != null) {
                    if (!tokenReady) status = "Login terdeteksi — token siap disimpan ✓"
                    tokenRaw = s
                    tokenReady = true
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(Modifier.fillMaxSize().background(SlBg)) {
            // ---- Top bar ----
            Row(
                Modifier.fillMaxWidth().background(SlPanel).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Close, "Tutup",
                    tint = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !saving) { onDismiss() }
                        .padding(4.dp)
                        .size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("LOGIN SITUS RESMI MAXADZ", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                    Text(
                        pageUrl.removePrefix("https://").take(48),
                        color = SlMuted, fontSize = 9.sp, maxLines = 1
                    )
                }
                Icon(Icons.Default.OpenInNew, null, tint = SlMuted, modifier = Modifier.size(15.dp))
            }
            // ---- Instruksi ----
            Row(
                Modifier.fillMaxWidth().background(SlAccent.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "1. Login dengan akun MaxAdz di halaman ini  ·  2. Tekan SIMPAN SESI",
                        color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp
                    )
                    Text(
                        status,
                        color = when {
                            pageError.isNotBlank() -> SlRed
                            tokenReady -> SlOk
                            else -> SlMuted
                        }, fontSize = 10.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
            // ---- Situs resmi ----
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // Area gagal-muat tampil gelap menyatu dengan kartu, bukan putih.
                        setBackgroundColor(0xFF0B0906.toInt())
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        // Buang penanda "wv" agar situs memperlakukan sebagai Chrome biasa.
                        settings.userAgentString = settings.userAgentString?.replace("; wv", "")
                        // Cookie pihak ketiga (sesi login) harus diizinkan.
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        // Tanpa WebChromeClient, alert/prompt JS ditelan diam-diam.
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                return request?.let { it.isForMainFrame && handleNavigation(it.url?.toString()) } ?: false
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                pageStarted(view, url)
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!isMaxAdzOfficialUrl(url)) {
                                    if (url != null && url != "about:blank") {
                                        handleNavigation(url)
                                        view?.stopLoading()
                                        view?.loadUrl("about:blank")
                                    }
                                    return
                                }
                                if (pageError.isNotBlank()) return
                                // Pasang ulang kait setelah DOM siap (bila pageStarted masih di dokumen lama).
                                view?.evaluateJavascript(MX_HOOK_JS, null)
                                view?.evaluateJavascript(MX_AUTOCLICK_JS, null)
                                if (!tokenReady) status = "Halaman dimuat ✓ — login di situs, lalu tekan SIMPAN SESI"
                            }
                            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                super.onReceivedError(view, request, error)
                                if (request?.isForMainFrame == true && pageError.isBlank()) {
                                    val desc = error?.description?.toString().orEmpty()
                                    blockPage("Gagal memuat${if (desc.isBlank()) "" else " ($desc)"}. Tekan MUAT ULANG.")
                                }
                            }
                            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                handler?.cancel()
                                if (error?.url == view?.url || error?.url == pageUrl || isMaxAdzOfficialUrl(error?.url)) {
                                    view?.stopLoading()
                                    blockPage("Sertifikat HTTPS tidak valid. Login diblokir; periksa koneksi lalu tekan MUAT ULANG.")
                                }
                            }
                        }
                        loadUrl(MAXADZ_SITE_URL)
                        webView = this
                    }
                },
                update = { wv -> webView = wv },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            // ---- Aksi bawah ----
            Row(
                Modifier.fillMaxWidth().background(SlPanel).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.clip(RoundedCornerShape(9.dp))
                        .border(1.dp, SlMuted, RoundedCornerShape(9.dp))
                        .clickable(enabled = !saving) {
                            if (pageError.isNotBlank()) {
                                clearSession()
                                pageError = ""
                                pageUrl = MAXADZ_SITE_URL
                                status = "Memuat situs MaxAdz…"
                                webView?.loadUrl(MAXADZ_SITE_URL)
                            } else {
                                webView?.reload()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("MUAT ULANG", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Row(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (tokenReady && !saving && pageError.isBlank()) SlAccent else SlAccent.copy(alpha = 0.4f))
                        .clickable(enabled = tokenReady && !saving && pageError.isBlank()) {
                            if (!isMaxAdzOfficialUrl(webView?.url ?: pageUrl)) return@clickable
                            val parsed = parseMaxAdzTokens(tokenRaw) ?: return@clickable
                            onSave(parsed.first, parsed.second)
                        }
                        .padding(vertical = 9.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when {
                            saving -> "MENYIMPAN…"
                            pageError.isNotBlank() -> "LOGIN DIBLOKIR"
                            tokenReady -> "SIMPAN SESI"
                            else -> "LOGIN DULU DI HALAMAN INI"
                        },
                        color = if (tokenReady && !saving && pageError.isBlank()) Color(0xFF1A1206) else Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp, fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}
