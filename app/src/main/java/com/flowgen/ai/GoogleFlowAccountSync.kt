package com.flowgen.ai

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * WebView data directory suffix per account slot. Android allows setting it only
 * once per process and only before the first WebView of that process; both the
 * browser activity and the background sync service of a slot live in the same
 * `:flow_account_N` process and share this guard.
 */
object FlowWebViewDataDir {
    private val lock = Any()
    @Volatile private var configured = false

    fun ensure(slot: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        synchronized(lock) {
            if (!configured) {
                runCatching { WebView.setDataDirectorySuffix("flow_account_$slot") }
                configured = true
            }
        }
    }
}

/** Per-process state shared by the slot browser activity and the sync service. */
object FlowSlotProcessState {
    /** Number of live GoogleFlowBrowserActivity instances in THIS process. */
    @Volatile var browserActivities = 0
}

/**
 * Background (invisible) refresh of email + credit for every Google Flow account.
 *
 * Runs from the main process; each account is synced by a [Service] that lives in
 * the account's own `:flow_account_N` process (same WebView cookies/session as its
 * browser slot). Nothing is shown on screen: the service uses an off-screen WebView.
 */
object GoogleFlowAccountSync {
    /** Periodic refresh while FLOWGEN is open. */
    const val PERIODIC_MS = 3 * 60 * 1000L
    private const val MIN_GAP_MS = 45_000L
    private const val STAGGER_MS = 4_000L

    private val main = Handler(Looper.getMainLooper())
    private val lastStart = HashMap<Int, Long>()

    fun serviceClass(slot: Int): Class<out GoogleFlowAccountSyncService> = when (slot) {
        0 -> GoogleFlowAccountSyncSlot0Service::class.java
        1 -> GoogleFlowAccountSyncSlot1Service::class.java
        2 -> GoogleFlowAccountSyncSlot2Service::class.java
        3 -> GoogleFlowAccountSyncSlot3Service::class.java
        4 -> GoogleFlowAccountSyncSlot4Service::class.java
        5 -> GoogleFlowAccountSyncSlot5Service::class.java
        6 -> GoogleFlowAccountSyncSlot6Service::class.java
        else -> GoogleFlowAccountSyncSlot7Service::class.java
    }

    const val STATUS_FILE = "google_flow_account_sync.json"
    private val statusJvmLock = Any()

    /**
     * Last sync status per slot (written by the slot processes, read by the AKUN
     * screen). Cross-process file lock so concurrent slots don't clobber it.
     */
    fun writeStatus(context: Context, slot: Int, entry: JSONObject, keepDiag: Boolean) {
        synchronized(statusJvmLock) {
            runCatching {
                val dir = context.filesDir
                java.io.RandomAccessFile(java.io.File(dir, "$STATUS_FILE.lock"), "rw").use { raf ->
                    val lock = runCatching { raf.channel.lock() }.getOrNull()
                    try {
                        val file = java.io.File(dir, STATUS_FILE)
                        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
                        val prev = root.optJSONObject(slot.toString())
                        if (keepDiag && prev?.has("diag") == true && !entry.has("diag")) entry.put("diag", prev.get("diag"))
                        val history = org.json.JSONArray()
                        val oldHistory = prev?.optJSONArray("history")
                        val from = ((oldHistory?.length() ?: 0) - 11).coerceAtLeast(0)
                        if (oldHistory != null) for (i in from until oldHistory.length()) history.put(oldHistory.get(i))
                        history.put(
                            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(entry.optLong("t"))) +
                                " " + entry.optString("phase") + " — " + entry.optString("msg")
                        )
                        entry.put("history", history)
                        root.put(slot.toString(), entry)
                        java.io.FileOutputStream(file).use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
                    } finally { runCatching { lock?.release() } }
                }
            }
        }
    }

    fun readStatus(context: Context): JSONObject =
        runCatching { JSONObject(java.io.File(context.filesDir, STATUS_FILE).readText()) }.getOrNull() ?: JSONObject()

    /** Sync every saved account, staggered so not all WebViews start at once. */
    fun syncAll(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        GoogleFlowAccountStore.load(app).sortedBy { it.slot }.forEachIndexed { index, account ->
            syncSlot(app, account.slot, delayMs = index * STAGGER_MS, force = force)
        }
    }

    /** Sync one account slot (e.g. right after it was added/logged in). */
    fun syncSlot(context: Context, slot: Int, delayMs: Long = 0L, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val app = context.applicationContext
        main.postDelayed({
            val now = System.currentTimeMillis()
            if (!force && now - (lastStart[slot] ?: 0L) < MIN_GAP_MS) return@postDelayed
            if (GoogleFlowAccountStore.load(app).none { it.slot == slot }) return@postDelayed
            lastStart[slot] = now
            // startService is allowed while FLOWGEN is in the foreground; ignore
            // background-start restrictions instead of crashing.
            runCatching { app.startService(Intent(app, serviceClass(slot))) }
        }, delayMs)
    }
}

/**
 * Invisible per-slot sync: load flow.google.com in an off-screen WebView →
 * inspect until the avatar (top-right) exists → tap avatar → inspect again until
 * the account panel shows credit + email → store → close panel → stop.
 * Every phase is written to the sync status file (shown on the AKUN screen and
 * copyable as a log) so a failing step can be seen without opening the browser.
 */
abstract class GoogleFlowAccountSyncService : Service() {
    abstract val accountSlot: Int

    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var running = false
    private var startedAt = 0L
    private var firstClickAt = 0L
    private var lastClickAt = 0L
    private var avatarClicks = 0
    private var foundCredit = ""
    private var foundEmail = ""
    private var lastPhase = ""
    private var lastDiagAt = 0L
    private var listAccountsTried = false
    private val pageErrors = org.json.JSONArray()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        // The visible browser of this slot is open → its own loop refreshes
        // email/credit (and must not be disturbed during generate).
        if (FlowSlotProcessState.browserActivities > 0) {
            status("SKIP", "Browser akun ini sedang terbuka — sinkron dilewati")
            stopSelf(); return START_NOT_STICKY
        }
        running = true
        startedAt = System.currentTimeMillis()
        status("START", "Membuka Google Flow di balik layar…")
        runCatching { startSync() }.onFailure {
            status("ERROR", "WebView gagal dibuat: " + (it.message ?: it.javaClass.simpleName))
            finishSync()
        }
        return START_NOT_STICKY
    }

    private fun status(phase: String, message: String, diag: JSONObject? = null) {
        lastPhase = phase
        val entry = JSONObject()
            .put("t", System.currentTimeMillis())
            .put("phase", phase)
            .put("msg", message)
            .put("credit", foundCredit)
            .put("email", foundEmail)
            .put("clicks", avatarClicks)
            .put("elapsed", if (startedAt > 0) (System.currentTimeMillis() - startedAt) / 1000 else 0)
        if (pageErrors.length() > 0) entry.put("errors", pageErrors)
        if (diag != null) entry.put("diag", diag)
        GoogleFlowAccountSync.writeStatus(this, accountSlot, entry, keepDiag = diag == null)
    }

    private fun startSync() {
        FlowWebViewDataDir.ensure(accountSlot)
        val wv = WebView(this)
        webView = wv
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = WebSettings.getDefaultUserAgent(this@GoogleFlowAccountSyncService)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true && pageErrors.length() < 6) {
                    pageErrors.put("main-frame: " + (error?.description ?: "error") + " " + request.url)
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                if (message?.messageLevel() == ConsoleMessage.MessageLevel.ERROR && pageErrors.length() < 6) {
                    pageErrors.put("console: " + message.message().take(160))
                }
                return true
            }
        }
        // Off-screen: give the page a phone-sized viewport so layout/hit boxes
        // exist, and mark it visible so the page runs normally. It is never
        // attached to any window, so nothing appears on screen.
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(720)
        val h = dm.heightPixels.coerceAtLeast(1280)
        wv.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        wv.layout(0, 0, w, h)
        runCatching { wv.dispatchWindowVisibilityChanged(View.VISIBLE) }
        wv.onResume()
        wv.resumeTimers()
        wv.loadUrl(GoogleFlowBrowserActivity.FLOW_URL)
        handler.postDelayed({ inspect() }, 1500L)
    }

    private val avatarFinderJs = """
          const fgFindAvatar = () => {
            const sel = 'img.user-avatar, img[class*="user-avatar"], [class*="user-avatar"] img, ' +
              '[class*="account-avatar"] img, img[class*="avatar"], img[src*="googleusercontent.com"], ' +
              'img[alt*="profile" i], img[alt*="profil" i], img[alt*="account" i], img[alt*="akun" i]';
            let img = document.querySelector(sel);
            if (img) return img.closest('button,[role="button"],a,[aria-label]') || img.parentElement || img;
            const W = window.innerWidth || 400;
            const cands = Array.from(document.querySelectorAll('button,[role="button"],a')).filter(el => {
              const r = el.getBoundingClientRect();
              return r.width > 0 && r.top < 160 && r.right > W * 0.6;
            });
            return cands.find(el => /google account|akun google|account|profile|profil|avatar/i.test(
                (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || ''))) || null;
          };
    """.trimIndent()

    private val stateJs get() = """
        (function() {
          const host = location.hostname;
          if (/accounts\.google\.com$/.test(host)) return JSON.stringify({s: 'SIGNIN', url: location.href.slice(0, 120)});
          if (host !== 'flow.google.com') return JSON.stringify({s: 'WAIT', why: host, url: location.href.slice(0, 120)});
          $avatarFinderJs
          const norm = s => (s || '').replace(/\s+/g, ' ').trim();
          const emailRe = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
          const okEmail = m => m && !/example\.com|support\.google|noreply|no-reply/i.test(m);
          const avatar = fgFindAvatar();
          const panels = Array.from(document.querySelectorAll(
            '[aria-label="Account settings"], .flow-account-panel, [class*="account-panel"], ' +
            '.cdk-overlay-container, [role="dialog"], [role="menu"]'));
          const panelOpen = panels.some(p => p.querySelector('.credits-count, [class*="credits-count"], .user-email, [class*="user-email"], [aria-label="Credits display"]'))
            || panels.some(p => /credit/i.test(p.textContent || ''));
          let credit = '';
          const cc = document.querySelector('.credits-count, [class*="credits-count"]');
          if (cc && /[0-9]/.test(norm(cc.textContent))) credit = norm(cc.textContent);
          if (!credit) {
            const cr = document.querySelector('[aria-label="Credits display"], .credits-row, [class*="credits-row"]');
            if (cr && /[0-9]/.test(norm(cr.textContent))) credit = norm(cr.textContent);
          }
          if (!credit) {
            for (const el of Array.from(document.querySelectorAll('body *'))) {
              if (el.children.length) continue;
              const t = norm(el.textContent);
              if (t.length < 60 && /\d[\d,.]*\s*(ai\s*)?(credit|credits|kredit)\b/i.test(t)) { credit = t; break; }
            }
          }
          let email = '';
          const ue = document.querySelector('.user-email, [class*="user-email"], .user-details');
          if (ue) { const m = norm(ue.textContent).match(emailRe); if (m && okEmail(m[0])) email = m[0]; }
          if (!email) {
            for (const p of panels) {
              const m = norm(p.textContent).match(emailRe);
              if (m && okEmail(m[0])) { email = m[0]; break; }
            }
          }
          if (!email && avatar) {
            const img = avatar.querySelector ? (avatar.querySelector('img') || avatar) : avatar;
            const m = norm((avatar.getAttribute('aria-label') || '') + ' ' + (avatar.getAttribute('title') || '')
              + ' ' + ((img.getAttribute && img.getAttribute('alt')) || '')).match(emailRe);
            if (m && okEmail(m[0])) email = m[0];
          }
          return JSON.stringify({s: 'OK', ready: document.readyState, avatar: !!avatar, panel: panelOpen,
            credit: credit, email: email, path: location.pathname});
        })();
    """.trimIndent()

    private val clickAvatarJs get() = """
        (function() {
          $avatarFinderJs
          const el = fgFindAvatar();
          if (!el) return '0';
          try { el.click(); return '1'; } catch (e) { return '0'; }
        })();
    """.trimIndent()

    /** DOM summary of the hidden page for the copyable sync log. */
    private val diagJs = """
        (function() {
          const norm = s => (s || '').replace(/\s+/g, ' ').trim();
          const d = {url: location.href.slice(0, 160), title: document.title, vis: document.visibilityState,
            ready: document.readyState, vw: window.innerWidth, vh: window.innerHeight};
          d.imgs = Array.from(document.querySelectorAll('img')).map(i => ({
            c: String(i.className || '').slice(0, 50), a: (i.alt || '').slice(0, 50), s: (i.src || '').slice(0, 70)
          })).filter(i => /avatar|googleusercontent|profile|profil|account|akun/i.test(i.c + ' ' + i.a + ' ' + i.s)).slice(0, 6);
          const W = window.innerWidth || 400;
          d.top = Array.from(document.querySelectorAll('button,[role="button"],a')).map(e => ({e: e, r: e.getBoundingClientRect()}))
            .filter(o => o.r.width > 0 && o.r.top < 160).slice(0, 14)
            .map(o => (o.e.tagName.toLowerCase() + '.' + String(o.e.className || '').split(' ').slice(0, 2).join('.') + ' "'
              + norm(o.e.getAttribute('aria-label') || o.e.innerText).slice(0, 30) + '" @' + Math.round(o.r.left) + ',' + Math.round(o.r.top)));
          d.creditTexts = Array.from(document.querySelectorAll('body *')).filter(e => !e.children.length)
            .map(e => norm(e.textContent)).filter(t => t && t.length < 80 && /credit|kredit/i.test(t)).slice(0, 6);
          const emails = (norm(document.body ? document.body.innerText : '').match(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g) || []);
          d.emails = Array.from(new Set(emails)).slice(0, 4);
          const ov = document.querySelector('.cdk-overlay-container');
          d.overlay = ov ? norm(ov.innerText).slice(0, 400) : '';
          d.body = norm(document.body ? document.body.innerText : '').slice(0, 500);
          return JSON.stringify(d);
        })();
    """.trimIndent()

    private val closePanelJs = """
        (function() {
          for (const el of Array.from(document.querySelectorAll('button,[role="button"],[aria-label]'))) {
            const al = (el.getAttribute('aria-label') || '').toLowerCase();
            if (/close account panel|tutup panel akun|close panel|close account/.test(al)) { try { el.click(); return '1'; } catch (e) {} }
          }
          try { document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true})); } catch (e) {}
          return '0';
        })();
    """.trimIndent()

    private fun parseJs(raw: String?): JSONObject =
        runCatching { JSONObject(org.json.JSONTokener(raw ?: "").nextValue() as String) }.getOrNull() ?: JSONObject()

    /** Record a DOM snapshot at most every 6 s (and always on the final status). */
    private fun statusWithDiag(phase: String, message: String, force: Boolean = false, then: (() -> Unit)? = null) {
        val wv = webView
        val now = System.currentTimeMillis()
        if (wv == null || (!force && phase == lastPhase && now - lastDiagAt < 6_000L)) {
            if (phase != lastPhase) status(phase, message)
            then?.invoke()
            return
        }
        lastDiagAt = now
        wv.evaluateJavascript(diagJs) { raw ->
            status(phase, message, parseJs(raw))
            then?.invoke()
        }
    }

    private fun inspect() {
        val wv = webView ?: return
        if (!running) return
        val now = System.currentTimeMillis()
        if (now - startedAt > 80_000L) {
            statusWithDiag("TIMEOUT", "Batas 80 dtk tercapai", force = true) { saveAndFinish() }
            return
        }
        wv.evaluateJavascript(stateJs) { raw ->
            if (!running) return@evaluateJavascript
            val json = parseJs(raw)
            val state = json.optString("s")
            val credit = json.optString("credit")
            val email = json.optString("email")
            if (credit.isNotBlank()) foundCredit = credit
            if (email.isNotBlank()) foundEmail = email
            val t = System.currentTimeMillis()
            when {
                // Session not logged in: nothing to read, never touch the account.
                state == "SIGNIN" -> statusWithDiag("NOT_LOGGED_IN", "Google meminta login — akun ini belum login di sesi FLOWGEN", force = true) { finishSync() }
                foundCredit.isNotBlank() && foundEmail.isNotBlank() -> saveAndFinish()
                state != "OK" -> {
                    if (t - startedAt > 45_000L) statusWithDiag("LOAD_FAIL", "Halaman tidak sampai ke flow.google.com (" + json.optString("url") + ")", force = true) { saveAndFinish() }
                    else { if (lastPhase != "LOADING") status("LOADING", "Memuat " + json.optString("url").ifBlank { "Google Flow" }); handler.postDelayed({ inspect() }, 500L) }
                }
                !json.optBoolean("avatar") && firstClickAt == 0L -> {
                    // Front page still loading — keep inspecting until the avatar exists.
                    if (t - startedAt > 45_000L) statusWithDiag("NO_AVATAR", "Avatar pojok kanan atas tidak ditemukan", force = true) { saveAndFinish() }
                    else statusWithDiag("WAIT_AVATAR", "Inspeksi: menunggu avatar pojok kanan atas…") { handler.postDelayed({ inspect() }, 500L) }
                }
                // Avatar visible, panel not open yet → tap avatar (re-tap if Flow
                // did not react within 5 s; max 3 taps).
                !json.optBoolean("panel") && avatarClicks < 3 && (lastClickAt == 0L || t - lastClickAt > 5_000L) -> {
                    wv.evaluateJavascript(clickAvatarJs) { clicked ->
                        if (clicked?.trim('"') == "1") {
                            avatarClicks += 1
                            lastClickAt = System.currentTimeMillis()
                            if (firstClickAt == 0L) firstClickAt = lastClickAt
                            status("AVATAR_TAPPED", "Avatar ditekan (" + avatarClicks + "x) — inspeksi panel akun…")
                        }
                        handler.postDelayed({ inspect() }, 400L)
                    }
                }
                // Panel open: inspect again until credit + email are there.
                firstClickAt != 0L && t - firstClickAt > 20_000L ->
                    statusWithDiag("PANEL_INCOMPLETE", "Panel akun tidak menampilkan credit/email lengkap", force = true) { saveAndFinish() }
                else -> statusWithDiag("READ_PANEL", "Inspeksi panel akun: membaca credit + email…") { handler.postDelayed({ inspect() }, 400L) }
            }
        }
    }

    /**
     * Email fallback: the signed-in Google account of this slot's session, read
     * from Google's account list endpoint loaded in the same hidden WebView.
     */
    private fun readEmailFromAccountList(then: () -> Unit) {
        val wv = webView
        if (wv == null || listAccountsTried) { then(); return }
        listAccountsTried = true
        status("EMAIL_FALLBACK", "Email tidak terlihat di panel — membaca akun Google yang login…")
        wv.loadUrl("https://accounts.google.com/ListAccounts?gpsia=1&source=ogb&json=standard")
        var tries = 0
        fun poll() {
            val view = webView
            if (view == null || !running) { then(); return }
            view.evaluateJavascript(
                "(function(){var t=(document.body&&document.body.innerText)||'';" +
                    "var m=t.match(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}/);return m?m[0]:'';})()"
            ) { raw ->
                val email = raw?.trim('"')?.trim().orEmpty()
                tries += 1
                if (email.isNotBlank()) { foundEmail = email; then() }
                else if (tries < 16) handler.postDelayed({ poll() }, 500L)
                else then()
            }
        }
        handler.postDelayed({ poll() }, 800L)
    }

    private fun saveAndFinish() {
        if (!running) return
        if (foundEmail.isBlank() && !listAccountsTried) {
            // Close the panel first, then try the account-list fallback.
            val wv = webView
            if (wv != null && firstClickAt != 0L) wv.evaluateJavascript(closePanelJs) { readEmailFromAccountList { saveAndFinish() } }
            else readEmailFromAccountList { saveAndFinish() }
            return
        }
        if (foundCredit.isNotBlank() || foundEmail.isNotBlank()) {
            runCatching { GoogleFlowAccountStore.updateFromSync(this, accountSlot, foundEmail, foundCredit) }
        }
        val done = when {
            foundCredit.isNotBlank() && foundEmail.isNotBlank() -> "OK" to "Email + credit tersimpan"
            foundEmail.isNotBlank() -> "PARTIAL" to "Email tersimpan, credit belum terbaca"
            foundCredit.isNotBlank() -> "PARTIAL" to "Credit tersimpan, email belum terbaca"
            else -> "FAILED" to "Email dan credit tidak terbaca"
        }
        status(done.first, done.second)
        val wv = webView
        if (wv != null && firstClickAt != 0L && !listAccountsTried) {
            wv.evaluateJavascript(closePanelJs) { finishSync() }
        } else finishSync()
    }

    private fun finishSync() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        runCatching { CookieManager.getInstance().flush() }
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.webViewClient = WebViewClient()
                wv.destroy()
            }
        }
        webView = null
        stopSelf()
    }

    override fun onDestroy() {
        if (running) finishSync()
        super.onDestroy()
    }
}

class GoogleFlowAccountSyncSlot0Service : GoogleFlowAccountSyncService() { override val accountSlot = 0 }
class GoogleFlowAccountSyncSlot1Service : GoogleFlowAccountSyncService() { override val accountSlot = 1 }
class GoogleFlowAccountSyncSlot2Service : GoogleFlowAccountSyncService() { override val accountSlot = 2 }
class GoogleFlowAccountSyncSlot3Service : GoogleFlowAccountSyncService() { override val accountSlot = 3 }
class GoogleFlowAccountSyncSlot4Service : GoogleFlowAccountSyncService() { override val accountSlot = 4 }
class GoogleFlowAccountSyncSlot5Service : GoogleFlowAccountSyncService() { override val accountSlot = 5 }
class GoogleFlowAccountSyncSlot6Service : GoogleFlowAccountSyncService() { override val accountSlot = 6 }
class GoogleFlowAccountSyncSlot7Service : GoogleFlowAccountSyncService() { override val accountSlot = 7 }
