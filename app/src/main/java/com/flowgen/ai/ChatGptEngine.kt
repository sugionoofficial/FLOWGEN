package com.flowgen.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.graphics.Bitmap
import java.io.ByteArrayInputStream
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flowgen.ai.account.ChatGptRepository
import com.flowgen.ai.account.ChatGptSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Satu pesan di Chat AI. */
data class ChatMsg(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val streaming: Boolean = false,
    val error: Boolean = false
)

/**
 * Mesin Chat AI: ChatGPT asli dijalankan di WebView tersembunyi (di belakang UI
 * FLOWGEN). Sesi akun dipinjam dari server (akun yang login di Admin Center →
 * Provider → ChatGPT, dirotasi), pesan diketik ke composer ChatGPT, jawaban
 * dibaca dari DOM (diubah ke markdown ringan) lalu ditampilkan dengan desain
 * FLOWGEN. Akun yang kena limit / sesinya berakhir otomatis diganti.
 */
object ChatGptEngine {
    enum class State { Idle, Connecting, Ready, NoAccount, Error }

    val messages = mutableStateListOf<ChatMsg>()
    var state by mutableStateOf(State.Idle)
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var accountEmail by mutableStateOf("")
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wrapper: MutableContextWrapper? = null
    private var webView: WebView? = null
    private var session: ChatGptSession? = null
    private val excluded = linkedSetOf<String>()
    /** true = percakapan di ChatGPT belum memuat riwayat pesan yang tampil. */
    private var conversationFresh = true
    private var connectJob: Job? = null
    private var sendJob: Job? = null
    private var nextId = 1L

    private val CF_COOKIES = setOf("__cf_bm", "cf_clearance", "_cfuvid", "__cflb")

    // ---------------------------------------------------------------- WebView

    @SuppressLint("SetJavaScriptEnabled")
    fun webView(context: Context): WebView {
        webView?.let { existing ->
            wrapper?.baseContext = context
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        val w = MutableContextWrapper(context)
        wrapper = w
        val wv = WebView(w).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                mediaPlaybackRequiresUserGesture = true
                userAgentString = chatGptUserAgent(context)
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    view?.evaluateJavascript(NO_LOGOUT_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.evaluateJavascript(NO_LOGOUT_JS, null)
                }

                // Navigasi ke halaman logout diblokir.
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                    BLOCKED_URL_RE.containsMatchIn(request?.url?.toString().orEmpty())

                // Request logout (next-auth signout, logout semua perangkat, hapus akun) diblokir di jaringan.
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val u = request?.url?.toString().orEmpty()
                    if (!BLOCKED_URL_RE.containsMatchIn(u)) return null
                    return WebResourceResponse(
                        "application/json", "utf-8", 403, "Forbidden",
                        mapOf(
                            "Access-Control-Allow-Origin" to CHATGPT_ORIGIN,
                            "Access-Control-Allow-Credentials" to "true",
                            "Cache-Control" to "no-store"
                        ),
                        ByteArrayInputStream("{\"error\":\"Logout dinonaktifkan oleh FLOWGEN\"}".toByteArray())
                    )
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    val cb = filePathCallback ?: return false
                    val handler = fileChooser
                    if (handler == null) { cb.onReceiveValue(null); return true }
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = cb
                    handler(fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    return true
                }
            }
            isFocusable = true
            isFocusableInTouchMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        webView = wv
        return wv
    }

    /** Pemilih file (lampiran ChatGPT) yang disediakan layar Chat AI; argumen = boleh banyak file. */
    var fileChooser: ((Boolean) -> Unit)? = null
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    /** Hasil pemilih file dari layar Chat AI (null = batal). */
    fun deliverFiles(uris: List<Uri>?) {
        pendingFileCallback?.onReceiveValue(uris?.takeIf { it.isNotEmpty() }?.toTypedArray())
        pendingFileCallback = null
    }

    /** Tombol kembali: mundur di halaman ChatGPT bila bisa. */
    fun goBack(): Boolean {
        val wv = webView ?: return false
        if (state == State.Ready && wv.canGoBack()) { wv.goBack(); return true }
        return false
    }

    fun reloadPage() { webView?.reload() }

    /** Layar Chat AI ditutup: jangan tahan Activity. */
    fun detach(context: Context) {
        wrapper?.baseContext = context.applicationContext
    }

    fun setBrowserInteractive(interactive: Boolean) {
        webView?.apply { isFocusable = interactive; isFocusableInTouchMode = interactive }
    }

    // ------------------------------------------------------------- public API

    /** Dipanggil saat layar Chat AI dibuka. */
    fun warmUp() {
        if (state == State.Ready || state == State.Connecting || busy) return
        connectJob?.cancel()
        connectJob = scope.launch { connect() }
    }

    fun reconnect() {
        if (busy) return
        excluded.clear()
        state = State.Idle
        warmUp()
    }

    fun send(text: String) {
        val msg = text.trim()
        if (busy || msg.isEmpty()) return
        val history = messages.filter { !it.error && it.text.isNotBlank() }.toList()
        messages += ChatMsg(nextId++, true, msg)
        val botId = nextId++
        messages += ChatMsg(botId, false, "", streaming = true)
        busy = true
        sendJob = scope.launch {
            try {
                runTurn(msg, history, botId)
            } finally {
                busy = false
                update(botId) { if (it.streaming) it.copy(streaming = false, text = it.text.ifBlank { "Tidak ada jawaban." }, error = it.text.isBlank()) else it }
            }
        }
    }

    /** Kirim ulang pesan pengguna terakhir (setelah error). */
    fun retryLast() {
        if (busy) return
        val lastUser = messages.lastOrNull { it.fromUser } ?: return
        val idx = messages.indexOf(lastUser)
        while (messages.size > idx) messages.removeAt(messages.size - 1)
        conversationFresh = true
        send(lastUser.text)
    }

    fun stop() {
        scope.launch { js(STOP_JS) }
    }

    fun newChat() {
        sendJob?.cancel()
        busy = false
        messages.clear()
        conversationFresh = true
        if (state == State.Ready) {
            connectJob?.cancel()
            connectJob = scope.launch {
                state = State.Connecting
                status = "Membuka percakapan baru…"
                webView?.loadUrl(NEW_CHAT_URL)
                when (waitReady()) {
                    "READY" -> { state = State.Ready; status = "Terhubung" }
                    else -> { state = State.Idle; connect() }
                }
            }
        } else warmUp()
    }

    // --------------------------------------------------------------- internal

    private fun update(id: Long, f: (ChatMsg) -> ChatMsg) {
        val i = messages.indexOfFirst { it.id == id }
        if (i >= 0) messages[i] = f(messages[i])
    }

    private suspend fun connect(): Boolean {
        var waited = 0
        while (webView == null && waited < 3000) { delay(100); waited += 100 }
        if (webView == null) return false
        state = State.Connecting
        repeat(6) {
            status = "Menghubungkan ChatGPT…"
            val s = try {
                ChatGptRepository.acquire(excluded)
            } catch (e: Exception) {
                state = State.Error
                status = e.message ?: "Gagal menghubungi server."
                return false
            }
            if (s == null) {
                state = State.NoAccount
                status = if (excluded.isEmpty()) "Belum ada akun ChatGPT aktif. Hubungi admin."
                else "Semua akun ChatGPT sedang sibuk / limit. Coba lagi nanti."
                excluded.clear()
                return false
            }
            session = s
            applyCookies(s.cookies)
            webView?.loadUrl(NEW_CHAT_URL)
            when (waitReady()) {
                "READY" -> {
                    state = State.Ready
                    accountEmail = s.email
                    status = "Terhubung"
                    conversationFresh = true
                    return true
                }
                "LOGIN" -> {
                    ChatGptRepository.report(s.id, "expired", "Sesi ChatGPT tidak valid / berakhir")
                    excluded += s.id
                }
                else -> excluded += s.id
            }
        }
        state = State.Error
        status = "Gagal terhubung ke ChatGPT. Coba lagi."
        return false
    }

    private fun applyCookies(cookieHeader: String) {
        val cm = CookieManager.getInstance()
        cm.getCookie(CHATGPT_ORIGIN)?.split(';')?.forEach { part ->
            val name = part.substringBefore('=').trim()
            if (name.isNotEmpty() && name !in CF_COOKIES) {
                cm.setCookie(CHATGPT_ORIGIN, "$name=; Max-Age=0; Path=/; Secure")
                if (!name.startsWith("__Host-")) cm.setCookie(CHATGPT_ORIGIN, "$name=; Max-Age=0; Domain=.chatgpt.com; Path=/; Secure")
            }
        }
        cookieHeader.split(';').forEach { part ->
            val p = part.trim()
            val name = p.substringBefore('=').trim()
            if (name.isEmpty() || !p.contains('=') || name in CF_COOKIES) return@forEach
            val value = p.substringAfter('=')
            val attrs = if (name.startsWith("__Host-")) "Path=/; Secure" else "Domain=.chatgpt.com; Path=/; Secure"
            cm.setCookie(CHATGPT_ORIGIN, "$name=$value; $attrs; Max-Age=2592000")
        }
        cm.flush()
    }

    /** READY | LOGIN | TIMEOUT */
    private suspend fun waitReady(): String {
        val start = System.currentTimeMillis()
        delay(1200)
        while (System.currentTimeMillis() - start < 50_000) {
            val o = runCatching { JSONObject(decode(js(READY_JS))) }.getOrNull()
            if (o != null) {
                val s = o.optString("s")
                if (o.optBoolean("cf")) status = "Verifikasi keamanan ChatGPT…"
                if (s == "ok" && o.optBoolean("ed")) return "READY"
                if (s == "none" || (s != "ok" && o.optBoolean("login") && System.currentTimeMillis() - start > 8000)) return "LOGIN"
            }
            delay(700)
        }
        return "TIMEOUT"
    }

    private sealed class Turn {
        object Done : Turn()
        object Login : Turn()
        object Reload : Turn()
        data class Limit(val msg: String) : Turn()
        data class Fail(val msg: String) : Turn()
    }

    private suspend fun runTurn(text: String, history: List<ChatMsg>, botId: Long) {
        var attempt = 0
        while (attempt < 4) {
            attempt++
            connectJob?.takeIf { it.isActive }?.join()
            if (state != State.Ready) {
                if (!connect()) {
                    update(botId) { it.copy(text = status.ifBlank { "Chat AI belum terhubung." }, streaming = false, error = true) }
                    return
                }
            }
            val prompt = if (conversationFresh && history.isNotEmpty()) withHistory(history, text) else text
            when (val r = exchange(prompt, botId)) {
                Turn.Done -> {
                    conversationFresh = false
                    excluded.clear()
                    return
                }
                Turn.Login, Turn.Reload, is Turn.Limit -> {
                    val s = session
                    if (s != null) {
                        when (r) {
                            Turn.Login -> { ChatGptRepository.report(s.id, "expired", "Sesi berakhir saat chat"); excluded += s.id }
                            is Turn.Limit -> { ChatGptRepository.report(s.id, "limited", r.msg); excluded += s.id }
                            else -> {}
                        }
                    }
                    state = State.Idle
                    conversationFresh = true
                    status = "Mengganti akun ChatGPT…"
                    update(botId) { it.copy(text = "", streaming = true, error = false) }
                }
                is Turn.Fail -> {
                    update(botId) { it.copy(text = r.msg, streaming = false, error = true) }
                    return
                }
            }
        }
        update(botId) { it.copy(text = "Semua percobaan gagal. Coba lagi sebentar lagi.", streaming = false, error = true) }
    }

    private fun withHistory(history: List<ChatMsg>, text: String): String {
        val recent = history.takeLast(8).joinToString("\n\n") { m ->
            (if (m.fromUser) "Pengguna: " else "Asisten: ") + m.text.take(1500)
        }
        return "Lanjutkan percakapan berikut secara natural (jangan ulangi riwayat).\n\nRiwayat:\n$recent\n\nPesan baru pengguna:\n$text"
    }

    private suspend fun exchange(prompt: String, botId: Long): Turn {
        val base = probe() ?: return Turn.Reload
        if (base.login) return Turn.Login
        val ins = decode(js("(" + INSERT_JS + ")(" + JSONObject.quote(prompt) + ")"))
        if (ins != "OK") return Turn.Reload
        delay(350)
        var sent = false
        for (i in 0 until 16) {
            js(SEND_JS)
            delay(500)
            val p = probe() ?: continue
            if (p.users > base.users) { sent = true; break }
            if (p.login) return Turn.Login
        }
        if (!sent) return Turn.Fail("Pesan tidak terkirim ke ChatGPT. Coba lagi.")

        val start = System.currentTimeMillis()
        var last = ""
        var stable = 0
        while (System.currentTimeMillis() - start < 300_000) {
            delay(450)
            val p = probe() ?: continue
            if (p.login) return Turn.Login
            if (p.error.isNotBlank() && LIMIT_RE.containsMatchIn(p.error)) return Turn.Limit(p.error)
            if (p.assistants > base.assistants) {
                if (p.text.isNotBlank() && LIMIT_RE.containsMatchIn(p.text) && p.text.length < 400 && !p.streaming) return Turn.Limit(p.text)
                if (p.text != last) {
                    last = p.text
                    stable = 0
                    update(botId) { it.copy(text = p.text, streaming = true, error = false) }
                } else stable++
                if (!p.streaming && last.isNotBlank() && stable >= 2) {
                    update(botId) { it.copy(text = last, streaming = false) }
                    return Turn.Done
                }
            } else if (p.error.isNotBlank() && System.currentTimeMillis() - start > 6000) {
                return Turn.Fail(p.error.take(240))
            }
        }
        return if (last.isNotBlank()) {
            update(botId) { it.copy(text = last, streaming = false) }
            Turn.Done
        } else Turn.Fail("ChatGPT tidak merespons. Coba lagi.")
    }

    private data class Probe(
        val users: Int, val assistants: Int, val streaming: Boolean,
        val text: String, val error: String, val login: Boolean
    )

    private suspend fun probe(): Probe? {
        val o = runCatching { JSONObject(decode(js(PROBE_JS))) }.getOrNull() ?: return null
        return Probe(
            users = o.optInt("u"), assistants = o.optInt("a"), streaming = o.optBoolean("st"),
            text = o.optString("t"), error = o.optString("err"), login = o.optBoolean("login")
        )
    }

    private suspend fun js(code: String): String? = suspendCancellableCoroutine { c ->
        val wv = webView
        if (wv == null) {
            c.resume(null)
        } else {
            wv.evaluateJavascript(code) { r -> if (c.isActive) c.resume(r) }
        }
    }

    private fun decode(raw: String?): String =
        runCatching { JSONTokener(raw ?: "").nextValue() as? String }.getOrNull().orEmpty()

    private const val NEW_CHAT_URL = "$CHATGPT_ORIGIN/?temporary-chat=true"

    private val LIMIT_RE = Regex(
        "(reached (our|the|your) (limit|usage)|usage (cap|limit)|too many requests|rate limit|hit (the|your) limit|" +
            "limit (for|of) |message cap|you've hit|try again (later|after|in)|batas)",
        RegexOption.IGNORE_CASE
    )

    /** URL logout / hapus akun ChatGPT yang tidak boleh diakses pengguna Chat AI. */
    private val BLOCKED_URL_RE = Regex(
        "(/api/auth/signout|/auth/logout|/backend-api/accounts/logout|logout_all|/backend-api/accounts/deactivate|" +
            "auth\\.openai\\.com/(logout|oidc/logout)|/accounts/delete)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Sembunyikan & matikan menu "Log out" (menu profil, Settings → "Log out of
     * all devices", dll). Diinjeksi tiap halaman; aman dipanggil berulang.
     */
    private val NO_LOGOUT_JS = """
        (function(){
          if (window.__fgNoLogout) return 'ON';
          window.__fgNoLogout = true;
          var RE = /^(log ?out|sign ?out|logout|keluar|log out of all devices|log out on this device|keluar dari semua perangkat)(\s|$)/i;
          function addCss(){
            if (document.getElementById('fg-no-logout')) return;
            var st = document.createElement('style');
            st.id = 'fg-no-logout';
            st.textContent = '[data-testid*="log-out"],[data-testid*="logout"],[data-fg-blocked]{display:none !important;pointer-events:none !important}';
            (document.head || document.documentElement).appendChild(st);
          }
          function isLogout(el){
            if (!el || !el.getAttribute) return false;
            if (el.getAttribute('data-fg-blocked')) return true;
            if (/log-?out/i.test(el.getAttribute('data-testid') || '')) return true;
            var tag = el.tagName, role = el.getAttribute('role') || '';
            if (tag !== 'BUTTON' && tag !== 'A' && role.indexOf('menuitem') !== 0 && role !== 'option') return false;
            var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
            return t.length > 0 && t.length < 45 && RE.test(t);
          }
          function scan(){
            addCss();
            var list = document.querySelectorAll('button, a, [role^="menuitem"], [role="option"], [data-testid*="log"]');
            for (var i = 0; i < list.length; i++) if (isLogout(list[i])) list[i].setAttribute('data-fg-blocked', '1');
          }
          var timer = null;
          new MutationObserver(function(){
            if (timer) return;
            timer = setTimeout(function(){ timer = null; scan(); }, 120);
          }).observe(document.documentElement, {childList: true, subtree: true});
          ['click', 'pointerdown', 'mousedown', 'touchstart', 'keydown'].forEach(function(type){
            document.addEventListener(type, function(e){
              if (type === 'keydown' && e.key !== 'Enter' && e.key !== ' ') return;
              for (var el = e.target; el && el !== document; el = el.parentNode) {
                if (isLogout(el)) { e.preventDefault(); e.stopImmediatePropagation(); el.setAttribute('data-fg-blocked', '1'); return; }
              }
            }, true);
          });
          scan();
          return 'ON';
        })();
    """.trimIndent()

    private val READY_JS = """
        (function(){
          if (!window.__fgS || window.__fgS === 'err') {
            window.__fgS = 'pending';
            fetch('/api/auth/session', {credentials: 'include'}).then(function(r){ return r.json(); })
              .then(function(j){ window.__fgS = (j && j.accessToken) ? 'ok' : 'none'; })
              .catch(function(){ window.__fgS = 'err'; });
          }
          var ed = !!document.querySelector('#prompt-textarea, div.ProseMirror[contenteditable="true"]');
          var head = (document.title || '') + ' ' + (document.body ? (document.body.innerText || '').slice(0, 300) : '');
          return JSON.stringify({
            s: window.__fgS, ed: ed,
            login: !!document.querySelector('[data-testid="login-button"]'),
            cf: /just a moment|verify you are human|checking your browser/i.test(head)
          });
        })();
    """.trimIndent()

    private val INSERT_JS = """
        function(txt){
          var ed = document.querySelector('#prompt-textarea') || document.querySelector('div.ProseMirror[contenteditable="true"]') || document.querySelector('form textarea');
          if (!ed) return 'NO_EDITOR';
          ed.focus();
          if (ed.tagName === 'TEXTAREA') {
            var setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set;
            setter.call(ed, txt);
            ed.dispatchEvent(new Event('input', {bubbles: true}));
            return 'OK';
          }
          var sel = window.getSelection();
          var r = document.createRange();
          r.selectNodeContents(ed);
          sel.removeAllRanges();
          sel.addRange(r);
          document.execCommand('delete');
          var lines = txt.split('\n');
          for (var i = 0; i < lines.length; i++) {
            if (i > 0) document.execCommand('insertParagraph');
            if (lines[i]) document.execCommand('insertText', false, lines[i]);
          }
          var got = (ed.innerText || '').replace(/\s+/g, '');
          if (!got && txt.replace(/\s+/g, '')) {
            ed.innerHTML = lines.map(function(l){ var p = document.createElement('p'); p.textContent = l; return p.outerHTML; }).join('');
            ed.dispatchEvent(new InputEvent('input', {bubbles: true}));
          }
          return 'OK';
        }
    """.trimIndent()

    private val SEND_JS = """
        (function(){
          var b = document.querySelector('[data-testid="send-button"]') || document.querySelector('#composer-submit-button:not([data-testid="stop-button"])');
          if (b && !b.disabled && b.getAttribute('aria-disabled') !== 'true') { b.click(); return 'CLICK'; }
          var ed = document.querySelector('#prompt-textarea') || document.querySelector('div.ProseMirror[contenteditable="true"]');
          if (ed) {
            ed.focus();
            ed.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true}));
            return 'ENTER';
          }
          return 'NONE';
        })();
    """.trimIndent()

    private val STOP_JS = """
        (function(){
          var b = document.querySelector('[data-testid="stop-button"]') || document.querySelector('button[aria-label*="Stop"]');
          if (b) { b.click(); return 'STOP'; }
          return 'NONE';
        })();
    """.trimIndent()

    private val PROBE_JS = """
        (function(){
          function md(root){
            var out = [];
            function kids(n, ctx){ for (var c = n.firstChild; c; c = c.nextSibling) walk(c, ctx); }
            function walk(n, ctx){
              if (n.nodeType === 3) { out.push(n.nodeValue); return; }
              if (n.nodeType !== 1) return;
              var t = n.tagName.toLowerCase();
              if (t === 'button' || t === 'svg' || t === 'style' || t === 'script' || t === 'nav' || t === 'img') return;
              if (t === 'pre') {
                var code = n.querySelector('code'), lang = '';
                if (code) { var m = (code.className || '').match(/language-([\w+#.-]+)/); if (m) lang = m[1]; }
                var txt = (code ? (code.innerText || code.textContent) : (n.innerText || n.textContent)) || '';
                out.push('\n```' + lang + '\n' + txt.replace(/\s+${'$'}/, '') + '\n```\n');
                return;
              }
              if (t === 'br') { out.push('\n'); return; }
              if (/^h[1-6]${'$'}/.test(t)) { out.push('\n\n' + '#'.repeat(Math.min(3, +t.charAt(1))) + ' '); kids(n, ctx); out.push('\n'); return; }
              if (t === 'li') {
                var p = n.parentElement, prefix = '- ';
                if (p && p.tagName === 'OL') {
                  var st = parseInt(p.getAttribute('start') || '1', 10), idx = 0;
                  for (var s = p.firstElementChild; s && s !== n; s = s.nextElementSibling) if (s.tagName === 'LI') idx++;
                  prefix = (st + idx) + '. ';
                }
                out.push('\n' + '  '.repeat(ctx.depth) + prefix);
                kids(n, {depth: ctx.depth + 1, li: true});
                return;
              }
              if (t === 'ul' || t === 'ol') { kids(n, {depth: ctx.depth, li: false}); out.push('\n'); return; }
              if (t === 'p') { if (ctx.li) { kids(n, ctx); out.push(' '); } else { out.push('\n\n'); kids(n, ctx); out.push('\n'); } return; }
              if (t === 'strong' || t === 'b') { out.push('**'); kids(n, ctx); out.push('**'); return; }
              if (t === 'code') { out.push('`' + (n.textContent || '') + '`'); return; }
              if (t === 'hr') { out.push('\n\n---\n\n'); return; }
              if (t === 'tr') {
                var cells = [];
                for (var c = n.firstElementChild; c; c = c.nextElementSibling) cells.push((c.innerText || c.textContent || '').trim().replace(/\|/g, '/'));
                out.push('\n| ' + cells.join(' | ') + ' |');
                return;
              }
              if (t === 'table') { out.push('\n'); kids(n, ctx); out.push('\n\n'); return; }
              kids(n, ctx);
            }
            walk(root, {depth: 0, li: false});
            return out.join('').replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
          }
          var users = document.querySelectorAll('[data-message-author-role="user"]').length;
          var as = document.querySelectorAll('[data-message-author-role="assistant"]');
          var last = as.length ? as[as.length - 1] : null;
          var text = '';
          var streaming = !!document.querySelector('[data-testid="stop-button"], button[aria-label="Stop streaming"]');
          if (last) {
            var blocks = last.querySelectorAll('.markdown');
            if (blocks.length) { var parts = []; for (var i = 0; i < blocks.length; i++) parts.push(md(blocks[i])); text = parts.join('\n\n'); }
            else text = md(last);
            if (last.querySelector('.result-streaming, .streaming-animation')) streaming = true;
          }
          var errs = [];
          document.querySelectorAll('[role="alert"], .text-token-text-error, [data-testid*="error"]').forEach(function(e){
            var x = (e.innerText || '').trim(); if (x && x.length < 400) errs.push(x);
          });
          return JSON.stringify({
            u: users, a: as.length, st: streaming, t: text, err: errs.join(' • ').slice(0, 400),
            login: !!document.querySelector('[data-testid="login-button"]') && !document.querySelector('#prompt-textarea') || window.__fgS === 'none'
          });
        })();
    """.trimIndent()
}
