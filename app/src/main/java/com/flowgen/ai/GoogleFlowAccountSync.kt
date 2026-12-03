package com.flowgen.ai

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        // The visible browser of this slot is open → its own loop refreshes
        // email/credit (and must not be disturbed during generate).
        if (FlowSlotProcessState.browserActivities > 0) { stopSelf(); return START_NOT_STICKY }
        running = true
        startedAt = System.currentTimeMillis()
        runCatching { startSync() }.onFailure { finishSync() }
        return START_NOT_STICKY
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
        wv.webViewClient = WebViewClient()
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

    private val stateJs = """
        (function() {
          const host = location.hostname;
          if (/accounts\.google\.com$/.test(host)) return JSON.stringify({s: 'SIGNIN'});
          if (host !== 'flow.google.com') return JSON.stringify({s: 'WAIT', why: host});
          const norm = s => (s || '').replace(/\s+/g, ' ').trim();
          const emailRe = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
          const okEmail = m => m && !/example\.com|support\.google/i.test(m);
          const avatar = document.querySelector(
            'img.user-avatar, img[class*="user-avatar"], [class*="user-avatar"] img, ' +
            '[class*="account-avatar"] img, img[class*="avatar"]');
          const panels = Array.from(document.querySelectorAll(
            '[aria-label="Account settings"], .flow-account-panel, [class*="account-panel"], ' +
            '.cdk-overlay-container, [role="dialog"], [role="menu"]'));
          const panelOpen = panels.some(p => p.querySelector('.credits-count, [class*="credits-count"], .user-email, [class*="user-email"], [aria-label="Credits display"]'));
          let credit = '';
          const cc = document.querySelector('.credits-count, [class*="credits-count"]');
          if (cc && /[0-9]/.test(norm(cc.textContent))) credit = norm(cc.textContent);
          if (!credit) {
            const cr = document.querySelector('[aria-label="Credits display"], .credits-row, [class*="credits-row"]');
            if (cr && /[0-9]/.test(norm(cr.textContent))) credit = norm(cr.textContent);
          }
          if (!credit) {
            for (const p of panels) {
              for (const el of Array.from(p.querySelectorAll('*'))) {
                if (el.children.length) continue;
                const t = norm(el.textContent);
                if (t.length < 60 && /\d[\d,.]*\s*(ai\s*)?(credit|credits|kredit)/i.test(t)) { credit = t; break; }
              }
              if (credit) break;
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
            const holder = avatar.closest('button,[role="button"],[aria-label],a') || avatar;
            const m = norm((holder.getAttribute('aria-label') || '') + ' ' + (holder.getAttribute('title') || '')
              + ' ' + (avatar.getAttribute('alt') || '')).match(emailRe);
            if (m && okEmail(m[0])) email = m[0];
          }
          return JSON.stringify({s: 'OK', avatar: !!avatar, panel: panelOpen, credit: credit, email: email});
        })();
    """.trimIndent()

    private val clickAvatarJs = """
        (function() {
          const avatar = document.querySelector(
            'img.user-avatar, img[class*="user-avatar"], [class*="user-avatar"] img, ' +
            '[class*="account-avatar"] img, img[class*="avatar"]');
          if (!avatar) return '0';
          const el = avatar.closest('button,[role="button"],[aria-label],a') || avatar.parentElement || avatar;
          try { el.click(); return '1'; } catch (e) { return '0'; }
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

    private fun inspect() {
        val wv = webView ?: return
        if (!running) return
        val now = System.currentTimeMillis()
        if (now - startedAt > 75_000L) { saveAndFinish(); return }
        wv.evaluateJavascript(stateJs) { raw ->
            if (!running) return@evaluateJavascript
            val json = runCatching { JSONObject(org.json.JSONTokener(raw ?: "").nextValue() as String) }.getOrNull()
                ?: JSONObject()
            val state = json.optString("s")
            val credit = json.optString("credit")
            val email = json.optString("email")
            if (credit.isNotBlank()) foundCredit = credit
            if (email.isNotBlank()) foundEmail = email
            val t = System.currentTimeMillis()
            when {
                // Session not logged in: nothing to read, never touch the account.
                state == "SIGNIN" -> finishSync()
                foundCredit.isNotBlank() && foundEmail.isNotBlank() -> saveAndFinish()
                state != "OK" -> {
                    if (t - startedAt > 45_000L) finishSync() else handler.postDelayed({ inspect() }, 500L)
                }
                !json.optBoolean("avatar") && firstClickAt == 0L -> {
                    // Front page still loading — keep inspecting until the avatar exists.
                    if (t - startedAt > 45_000L) finishSync() else handler.postDelayed({ inspect() }, 500L)
                }
                // Avatar visible, panel not open yet → tap avatar (re-tap if Flow
                // did not react within 5 s; max 3 taps).
                !json.optBoolean("panel") && avatarClicks < 3 && (lastClickAt == 0L || t - lastClickAt > 5_000L) -> {
                    wv.evaluateJavascript(clickAvatarJs) { clicked ->
                        if (clicked?.trim('"') == "1") {
                            avatarClicks += 1
                            lastClickAt = System.currentTimeMillis()
                            if (firstClickAt == 0L) firstClickAt = lastClickAt
                        }
                        handler.postDelayed({ inspect() }, 400L)
                    }
                }
                // Panel open: inspect again until credit + email are there.
                firstClickAt != 0L && t - firstClickAt > 20_000L -> saveAndFinish()
                else -> handler.postDelayed({ inspect() }, 400L)
            }
        }
    }

    private fun saveAndFinish() {
        if (foundCredit.isNotBlank() || foundEmail.isNotBlank()) {
            runCatching { GoogleFlowAccountStore.updateFromSync(this, accountSlot, foundEmail, foundCredit) }
        }
        val wv = webView
        if (wv != null && firstClickAt != 0L) {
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
