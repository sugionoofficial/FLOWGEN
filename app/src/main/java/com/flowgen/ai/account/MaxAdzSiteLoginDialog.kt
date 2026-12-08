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
import org.json.JSONTokener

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
  function grab(t){ try{ if (t && t.indexOf('accessToken') >= 0) window.__mxTokens = t; }catch(e){} }
  var of = window.fetch;
  if (of) {
    window.fetch = function(){
      var res = of.apply(this, arguments);
      try {
        var req = arguments[0];
        var url = typeof req === 'string' ? req : (req && req.url) || '';
        if (url.indexOf('/auth/') >= 0) {
          res.then(function(r){ try{ r.clone().text().then(grab); }catch(e){} }).catch(function(){});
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
      try{ if (self.__mxUrl && self.__mxUrl.indexOf('/auth/') >= 0) grab(self.responseText); }catch(e){}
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
    if (window.__mxTokens) return window.__mxTokens;
    var out = '';
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i); var v = localStorage.getItem(k);
        if (v && v.indexOf('accessToken') >= 0) { out = v; break; }
      }
    } catch(e){}
    if (!out) {
      try {
        for (var j = 0; j < sessionStorage.length; j++) {
          var k2 = sessionStorage.key(j); var v2 = sessionStorage.getItem(k2);
          if (v2 && v2.indexOf('accessToken') >= 0) { out = v2; break; }
        }
      } catch(e){}
    }
    return out;
  } catch(e){ return ''; }
})();
"""

/** Ambil accessToken/refreshToken dari teks respons mentah. */
internal fun parseMaxAdzTokens(raw: String): Pair<String, String>? {
    if (raw.isBlank()) return null
    val at = Regex("\"accessToken\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1) ?: return null
    val rt = Regex("\"refreshToken\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1) ?: ""
    return at to rt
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
    var pageUrl by remember { mutableStateOf("https://maxadz.com/") }
    var webView by remember { mutableStateOf<WebView?>(null) }

    // Pasang kait + auto-buka kartu login saat halaman mulai dimuat.
    val pageStarted: (WebView?, String?) -> Unit = { view, url ->
        if (url != null) pageUrl = url
        view?.evaluateJavascript(MX_HOOK_JS, null)
        status = "Memuat halaman…"
    }

    // Polling: begitu token terdeteksi → status siap disimpan.
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            val wv = webView ?: continue
            wv.evaluateJavascript(MX_EXTRACT_JS) { raw ->
                val s = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                if (s.contains("accessToken")) {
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
                        color = if (tokenReady) SlOk else SlMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold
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
                        settings.javaScriptCanOpenWindowsAutomatically = true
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
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                pageStarted(view, url)
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                // Auto-klik tombol Login hanya setelah DOM siap.
                                view?.evaluateJavascript(MX_AUTOCLICK_JS, null)
                                if (!tokenReady) status = "Halaman dimuat ✓ — login di situs, lalu tekan SIMPAN SESI"
                            }
                            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                super.onReceivedError(view, request, error)
                                if (request?.isForMainFrame == true) {
                                    val desc = error?.description?.toString() ?: ""
                                    status = "Gagal memuat ($desc). Tekan MUAT ULANG."
                                }
                            }
                            // WebView tidak mengambil rantai sertifikat (AIA) →
                            // halaman tertentu tampil putih; untuk maxadz.com lanjutkan.
                            @SuppressLint("WebViewClientOnReceivedSslError")
                            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                if (error?.url?.contains("maxadz.com") == true) handler?.proceed() else handler?.cancel()
                            }
                        }
                        loadUrl("https://maxadz.com/")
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
                        .clickable { webView?.reload() }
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
                        .background(if (tokenReady && !saving) SlAccent else SlAccent.copy(alpha = 0.4f))
                        .clickable(enabled = tokenReady && !saving) {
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
                            tokenReady -> "SIMPAN SESI"
                            else -> "LOGIN DULU DI HALAMAN INI"
                        },
                        color = if (tokenReady && !saving) Color(0xFF1A1206) else Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp, fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}
