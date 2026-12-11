package com.flowgen.ai

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.flowgen.ai.reply.*
import com.flowgen.ai.reply.browser.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlin.coroutines.resume

/** Foreground-only, inspect-before-act browser. No TikTok HTTP adapter or bridge.
 * All asynchronous continuations are bound to an epoch, account, post and the
 * main process's CURRENT FLOWGEN session. Every possible send is reserved on disk
 * first, then clicked once; uncertain outcomes are never automatically retried.
 */
class TikTokBrowserActivity : ComponentActivity() {
    companion object {
        private var processOwner: String? = null
        fun intent(context: Context, owner: String) = Intent(context, TikTokBrowserActivity::class.java).putExtra("owner", owner)
        private const val LOGIN = "https://www.tiktok.com/login"
    }
    private val cyan = TikTokBrowserColors.primary
    private val muted = TikTokBrowserColors.onSurfaceVariant
    private var browser: WebView? = null
    private lateinit var script: String
    private lateinit var ledger: TikTokBrowserLedger
    private var owner = ""
    private var foreground = false
    private var epoch = 0L
    private var work: Job? = null
    private var reserved: String? = null
    private var lastOperation = "none"
    private var lastCode = "none"
    private var lastDeliveryIssue: JSONObject? = null
    private var lastInferenceAt: Long? = null
    private var batchRequest by mutableStateOf<BrowserBatchPlan?>(null)
    private var batchProgress by mutableStateOf<BrowserBatchProgress?>(null)
    private var snapshot by mutableStateOf(JSONObject())
    private var status by mutableStateOf("Login sendiri di halaman TikTok. Buka profilmu, lalu tekan Inspeksi.")
    private var pageHost by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var panel by mutableStateOf(true)
    private var busy by mutableStateOf(false)
    private var running by mutableStateOf(false)
    private var pinned by mutableStateOf("")
    private var jobsPost = ""
    private var jobs by mutableStateOf<List<BrowserJob>>(emptyList())
    private var attempts by mutableStateOf<List<BrowserAttempt>>(emptyList())
    private var models by mutableStateOf<List<ReplyModel>>(emptyList())
    private var modelReason by mutableStateOf("")
    private var model by mutableStateOf("")
    private var facts by mutableStateOf("")
    private var context by mutableStateOf("")
    private var tone by mutableStateOf("friendly")
    private var language by mutableStateOf("id")
    private var daily by mutableStateOf("10")
    private var automatic by mutableStateOf(false)
    private var aiConsent by mutableStateOf(false)
    private var sendConsent by mutableStateOf(false)
    private var desktop by mutableStateOf(false)
    private var postInput by mutableStateOf("")
    private var reviewJob by mutableStateOf<BrowserJob?>(null)
    private var pinConfirm by mutableStateOf(false)
    private var clearConfirm by mutableStateOf(false)
    private var chooseModel by mutableStateOf(false)

    private fun sessionToken(): String {
        val s = contentResolver.call(Uri.parse("content://${BuildConfig.APPLICATION_ID}.tiktok-browser-session"), "session", null, null)
        check(s?.getString("owner") == owner && owner.isNotBlank()) { "Sesi FLOWGEN berubah. Tutup browser dan login ulang di FLOWGEN." }
        return s?.getString("token")?.takeIf { it.isNotBlank() } ?: error("Login FLOWGEN diperlukan.")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        owner = intent.getStringExtra("owner").orEmpty()
        try {
            check(Build.VERSION.SDK_INT >= 28) { "Browser terpisah memerlukan Android 9 atau lebih baru." }
            check(Regex("[a-fA-F0-9-]{36}").matches(owner)) { "Buka browser dari Tools FLOWGEN." }
            sessionToken()
            check(processOwner == null || processOwner == owner) { "Sesi browser berubah. Tutup dan buka lagi." }
            if (processOwner == null) {
                WebView.setDataDirectorySuffix("tiktok_${TikTokReplyPolicy.ownerKey(owner).take(24)}")
                processOwner = owner
            }
            ledger = TikTokBrowserLedger(this, owner)
            attempts = ledger.load()
            script = assets.open("tiktok/inspector.js").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            setContent { TikTokBrowserUnavailable(e.message ?: "Browser belum tersedia.") { finish() } }
            return
        }
        WebView.setWebContentsDebuggingEnabled(false)
        browser = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isSaveEnabled = false
            settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true
                allowFileAccess = false; allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                mediaPlaybackRequiresUserGesture = true
                useWideViewPort = true; loadWithOverviewMode = true
                setSupportZoom(true); builtInZoomControls = true; displayZoomControls = false
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    if (request != null && !request.isForMainFrame) return request.url.scheme != "https"
                    val allowed = request != null && TikTokBrowserPolicy.navigationAllowed(request.url.toString())
                    if (!allowed && request?.isForMainFrame == true) pause("Navigasi ditolak. Gunakan halaman HTTPS TikTok atau penyedia login yang didukung.")
                    return !allowed
                }
                @Deprecated("Legacy WebView navigation")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = !TikTokBrowserPolicy.navigationAllowed(url.orEmpty())
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    pause("Halaman berubah. Inspeksi ulang sebelum menjalankan balasan.")
                    snapshot = JSONObject(); jobs = emptyList(); jobsPost = ""; batchProgress = null; loading = true
                    pageHost = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    loading = false
                    CookieManager.getInstance().flush()
                    status = if (TikTokBrowserPolicy.inspectable(url.orEmpty())) "Buka profil milikmu atau postingan sendiri, lalu tekan Inspeksi." else "Login/verifikasi dilakukan sendiri. Tidak ada inspeksi pada halaman penyedia login."
                }
                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    handler?.cancel(); pause("Sertifikat halaman bermasalah. Koneksi dibatalkan, jangan lanjutkan login.")
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) { loading = false; pause("Halaman tidak dapat dimuat. Periksa jaringan/DNS; tidak ada pengiriman ulang.") }
                }
                override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                    pause("Browser berhenti. Tutup dan buka kembali; kiriman tidak dicoba ulang.")
                    (view?.parent as? ViewGroup)?.removeView(view); view?.destroy(); browser = null
                    return true
                }
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN && busy) pause("Dijeda karena interaksi manual. Periksa halaman sebelum melanjutkan.")
                false
            }
        }
        setContent { BrowserUi() }
        browser?.loadUrl(LOGIN)
        loadModels()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pause("Browser dibuka kembali. Periksa akun lalu Mulai secara manual.")
        if (intent.getStringExtra("owner") != owner || runCatching { sessionToken() }.isFailure) {
            browser?.loadUrl("about:blank"); finish()
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && busy) pause("Dijeda karena browser kehilangan fokus.")
    }
    override fun onResume() {
        super.onResume(); foreground = true
        if (browser != null) {
            runCatching { sessionToken() }.onFailure { pause(it.message ?: "Sesi berubah."); browser?.loadUrl("about:blank"); finish() }
            browser?.onResume()
        }
    }
    override fun onPause() {
        foreground = false; pause("Dijeda: browser tidak aktif. Tekan Mulai lagi setelah memeriksa halaman.")
        browser?.onPause(); super.onPause()
    }
    override fun onDestroy() {
        pause("Browser ditutup.")
        browser?.apply { stopLoading(); webChromeClient = null; webViewClient = WebViewClient(); (parent as? ViewGroup)?.removeView(this); destroy() }
        browser = null; super.onDestroy()
        // Only :tiktok_browser, NEVER the main application process. Guarantees a
        // new user's WebView suffix cannot reuse an old process/profile.
        if (Build.VERSION.SDK_INT >= 28 && android.app.Application.getProcessName().endsWith(":tiktok_browser")) android.os.Process.killProcess(android.os.Process.myPid())
    }
    private fun pause(message: String) {
        epoch++; work?.cancel(); work = null; busy = false; running = false
        batchRequest = null
        batchProgress?.takeIf { it.phase !in setOf("complete", "limited", "paused") }?.let { batchProgress = it.copy(phase = "paused") }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        reserved?.let { key -> updateJob(key) { it.copy(state = "uncertain", note = "Hasil belum pasti. Periksa di TikTok; jangan kirim ulang.") } }
        reserved = null; status = message
    }
    private fun guard(e: Long) {
        check(foreground && epoch == e && !isFinishing && browser != null) { "Proses sudah dijeda." }
        sessionToken()
    }
    private fun operate(label: String, action: suspend (Long) -> Unit) {
        pause(label)
        val e = epoch; busy = true
        work = lifecycleScope.launch {
            try { guard(e); action(e) }
            catch (_: TimeoutCancellationException) { if (epoch == e) pause("Halaman tidak merespons. Antrean dijeda; periksa TikTok dan Salin inspeksi sebelum mencoba tindakan lain.") }
            catch (_: CancellationException) { /* Pause invalidates every continuation. */ }
            catch (t: Exception) { if (epoch == e) pause(t.message?.take(250) ?: "Proses berhenti. Inspeksi ulang halaman.") }
            finally { if (epoch == e) { busy = false; running = false; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
        }
    }
    private suspend fun evaluate(op: String, args: JSONObject, e: Long): JSONObject {
        guard(e)
        val view = browser ?: error("Browser tertutup.")
        check(TikTokBrowserPolicy.inspectable(view.url.orEmpty())) { "Login dulu, kemudian buka halaman TikTok untuk inspeksi." }
        val safeArgs = args.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        val js = """(function(){
          if(location.protocol!=='https:'||!['www.tiktok.com','tiktok.com'].includes(location.hostname)||location.port||/^\/(login|signup|passport)(\/|$)/i.test(location.pathname))return JSON.stringify({ok:false,code:'origin'});
          try { $script
            return JSON.stringify(window.__fgTikTok.run(${JSONObject.quote(op)},$safeArgs));
          } catch(e) { return JSON.stringify({ok:false,code:'adapter_error'}); }
        })();"""
        lastOperation = op; lastCode = "pending"
        val raw = withTimeout(8_000) { suspendCancellableCoroutine<String> { continuation ->
            view.evaluateJavascript(js) { if (continuation.isActive) continuation.resume(it ?: "null") }
        } }
        guard(e)
        check(raw.length <= 200_000) { "Respons inspeksi terlalu besar." }
        val value = JSONTokener(raw).nextValue() as? String ?: error("Halaman belum siap diinspeksi.")
        return JSONObject(value).also {
            lastOperation = op
            lastCode = it.optString("code").takeIf { c -> Regex("[a-z_]{1,40}").matches(c) } ?: "invalid_response"
        }
    }
    private fun problem(code: String): String = when (code) {
        "account_missing" -> "Akun login belum terdeteksi. Buka profil sendiri/menu profil dan inspeksi ulang."
        "context_changed", "foreign_post" -> "Akun atau postingan berubah/bukan milik akun terpilih. Proses dihentikan."
        "challenge", "site_warning", "login" -> "TikTok meminta login/verifikasi atau membatasi aktivitas. Selesaikan sendiri; otomatisasi dijeda."
        "comment_changed", "already_replied" -> "Komentar berubah, ambigu, atau sudah dibalas. Tidak dikirim."
        "editor_not_empty", "editor_changed" -> "Kotak balasan berisi teks lain/berubah. Periksa dan kosongkan sendiri sebelum mencoba lagi."
        "recipient_missing" -> "Penanda penerima balasan belum dikenali. Tidak menebak target; Salin inspeksi untuk penyesuaian."
        "filled" -> "Halaman menolak teks balasan. Tidak menekan Kirim; Salin inspeksi untuk penyesuaian."
        "covered", "not_visible", "disabled", "wait" -> "Target tidak terlihat/stabil/aktif atau tertutup. Periksa halaman lalu inspeksi ulang."
        else -> "Struktur halaman belum didukung ($code). Tidak menebak tombol; gunakan Salin inspeksi."
    }
    private fun acceptSnapshot(result: JSONObject) {
        snapshot = result
        check(result.optBoolean("ok")) { problem(result.optString("code")) }
        val account = result.optString("account")
        check(account.isEmpty() || TikTokBrowserPolicy.handle(account) == account) { "Identitas halaman tidak valid." }
        val current = result.optString("post")
        if (current.isNotEmpty()) check(TikTokBrowserPolicy.post(current)?.url == current) { "Postingan tidak valid." }
        if (jobsPost.isNotEmpty() && jobsPost != current) { jobs = emptyList(); jobsPost = "" }
        status = when (result.optString("code")) {
            "post_ready" -> "Postingan terdeteksi. ${result.optJSONArray("comments")?.length() ?: 0} komentar dimuat; bukan seluruh komentar TikTok."
            "account_ready" -> "Akun @$account terdeteksi. Konfirmasikan akun, lalu buka postingan miliknya."
            else -> problem(result.optString("code"))
        }
    }
    private fun inspect() = operate("Memeriksa struktur halaman…") { e -> acceptSnapshot(evaluate("inspect", JSONObject(), e)) }
    private fun commentRows(result: JSONObject): List<BrowserComment> {
        val rows = result.optJSONArray("comments") ?: return emptyList()
        return (0 until minOf(rows.length(), 30)).mapNotNull { i ->
            val o = rows.optJSONObject(i) ?: return@mapNotNull null
            val author = o.optString("author"); val text = o.optString("text")
            if (TikTokBrowserPolicy.handle(author) != author || text.isBlank() || text.length > TikTokReplyPolicy.COMMENT_LIMIT) null
            else BrowserComment(author, text, o.optBoolean("replied", true), o.optBoolean("replyControl", false))
        }
    }
    private fun updateJob(key: String, f: (BrowserJob) -> BrowserJob) { jobs = jobs.map { if (it.key == key) f(it) else it } }
    private fun input(comment: String) = ReplyInput(comment, context, facts, tone, language, model)
    private fun requireCommonRules() {
        check(pinned.isNotBlank() && aiConsent) { "Konfirmasi akun dan persetujuan AI terlebih dahulu." }
        check(models.any { it.code == model }) { "Pilih model AI yang aktif." }
        check((daily.toIntOrNull() ?: 0) in 1..30) { "Batas kirim harian harus 1–30." }
    }
    private fun requireRules() {
        requireCommonRules()
        if (automatic) check(sendConsent && facts.isNotBlank()) { "Mode otomatis perlu fakta/FAQ dan persetujuan kirim publik terpisah." }
    }
    private fun currentContext(result: JSONObject, expected: String) {
        check(TikTokBrowserPolicy.contextMatches(pinned, expected, result.optString("account"), result.optString("post"))) { problem("context_changed") }
    }
    private fun loadModels() {
        lifecycleScope.launch {
            try {
                val list = TikTokReplyRepository.browserModels(::sessionToken)
                models = list.models; modelReason = list.reason
                if (model.isBlank()) model = models.firstOrNull()?.code.orEmpty()
            } catch (_: CancellationException) { } catch (e: Exception) { modelReason = e.message?.take(200) ?: "Model belum tersedia." }
        }
    }
    private fun start() = operate("Memeriksa akun, postingan, dan aturan…") { e ->
        requireRules()
        val first = evaluate("inspect", JSONObject(), e); acceptSnapshot(first)
        val selected = first.optString("post"); currentContext(first, selected)
        jobsPost = selected; running = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        while (true) {
            guard(e); requireRules()
            val result = evaluate("inspect", JSONObject(), e); acceptSnapshot(result); currentContext(result, selected)
            attempts = ledger.load()
            for (c in commentRows(result).filter { it.author != pinned }) {
                val key = TikTokBrowserPolicy.commentKey(pinned, selected, c.author, c.text)
                if (jobs.none { it.key == key } && jobs.size < TikTokBrowserPolicy.MAX_QUEUE) {
                    val previous = attempts.firstOrNull { it.key == key }
                    jobs = jobs + BrowserJob(key, c, state = when { previous != null -> previous.state; c.replied || !c.replyControl -> "skipped"; else -> "queued" },
                        note = if (previous != null) "Pernah dicoba pada perangkat ini; tidak dikirim ulang." else if (c.replied || !c.replyControl) "Sudah dibalas atau kontrol Balas belum dikenali." else "")
                }
            }
            val next = jobs.firstOrNull { it.state == "queued" }
            if (next != null) {
                if (automatic) {
                    check(attempts.count { it.at / 86_400_000 == System.currentTimeMillis() / 86_400_000 } < daily.toInt()) { "Batas harian tercapai. Proses dijeda." }
                    val remaining = TikTokBrowserPolicy.MIN_GAP_MS - (System.currentTimeMillis() - (attempts.maxOfOrNull { it.at } ?: 0))
                    if (remaining > 0) { status = "Menunggu jeda antar kiriman (${remaining / 1000} dtk)."; delay(5000); continue }
                }
                status = "AI menyusun balasan untuk satu komentar…"
                val rules = input(next.comment.text)
                val draft = draftWithPacing(rules, e)
                guard(e)
                val reply = draft.replies.first()
                val safe = TikTokBrowserPolicy.automaticAllowed(rules, reply, draft.autoSafe)
                val updated = next.copy(reply = reply, state = "review", note = draft.reviewNote, autoSafe = safe, rulesKey = TikTokBrowserBatchPolicy.rulesKey(rules))
                updateJob(next.key) { updated }
                if (automatic && safe) {
                    val error = TikTokBrowserPolicy.budgetError(ledger.load(), next.key, reply, daily.toInt(), System.currentTimeMillis())
                    if (error == null) send(updated, reply, selected, e) else updateJob(next.key) { it.copy(note = error, autoSafe = false) }
                }
            }
            status = if (automatic) "Memantau komentar yang dimuat. Kasus sensitif/ambigu tetap perlu tinjauan." else "Tinjau dulu aktif. Jeda untuk memeriksa dan mengirim balasan."
            delay(20_000)
        }
    }
    private fun settingsForBatch() = BrowserBatchSettings(model, tone, language, context, facts)

    private suspend fun draftWithPacing(rules: ReplyInput, e: Long, beforeRequest: suspend () -> Unit = {}): ReplyResult {
        val remaining = lastInferenceAt?.let { 20_000L - (SystemClock.elapsedRealtime() - it) } ?: 0L
        if (remaining > 0) {
            status = "Menunggu jeda AI (${(remaining + 999) / 1000} dtk)…"
            delay(remaining)
        }
        guard(e); beforeRequest(); guard(e)
        lastInferenceAt = SystemClock.elapsedRealtime()
        val result = TikTokReplyRepository.browserDraft(rules, aiConsent, ::sessionToken)
        guard(e)
        return result
    }

    private fun prepareBatch() = operate("Membaca komentar untuk satu antrean Kirim semua…") { e ->
        requireCommonRules()
        val result = evaluate("inspect", JSONObject(), e); acceptSnapshot(result)
        val selected = result.optString("post"); currentContext(result, selected)
        attempts = ledger.load()
        val plan = TikTokBrowserBatchPolicy.prepare(pinned, selected, settingsForBatch(), commentRows(result), jobs,
            attempts, daily.toInt(), System.currentTimeMillis())
        jobsPost = selected
        jobs = jobs + plan.items.filter { item -> jobs.none { it.key == item.key } }
        batchProgress = null
        batchRequest = plan
        status = "${plan.items.size} komentar masuk antrean. Konfirmasikan sekali agar AI menyusun dan mengirim balasan yang aman."
    }

    private fun guardBatch(plan: BrowserBatchPlan, e: Long) {
        guard(e)
        check(aiConsent && pinned == plan.account && jobsPost == plan.post && settingsForBatch() == plan.settings && daily.toIntOrNull() == plan.daily) {
            "Akun, postingan atau aturan berubah. Konfirmasi ulang antrean."
        }
        check(models.any { it.code == plan.settings.model }) { "Model AI tidak aktif. Antrean dihentikan." }
    }

    private suspend fun inspectBatchContext(plan: BrowserBatchPlan, e: Long) {
        guardBatch(plan, e)
        val result = evaluate("inspect", JSONObject(), e)
        snapshot = result
        check(result.optBoolean("ok")) { problem(result.optString("code")) }
        currentContext(result, plan.post)
    }

    private fun startBatch(plan: BrowserBatchPlan, approved: Boolean) = operate("Memulai satu antrean AI…") { e ->
        // The consent dialog must close before any page action. This does not
        // disable the existing focus-loss pause or allow a hidden WebView send.
        withTimeout(3_000) { while (!hasWindowFocus()) { guard(e); delay(100) } }
        guardBatch(plan, e)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        TikTokBrowserBatchRunner.run(plan, approved, object : BrowserBatchPort {
            override fun now() = System.currentTimeMillis()
            override fun attempts() = ledger.load().also { this@TikTokBrowserActivity.attempts = it }
            override suspend fun checkContext(plan: BrowserBatchPlan) = inspectBatchContext(plan, e)
            override suspend fun draft(input: ReplyInput) = draftWithPacing(input, e) { inspectBatchContext(plan, e) }
            override suspend fun waitForGap(millis: Long) {
                val until = SystemClock.elapsedRealtime() + millis
                while (SystemClock.elapsedRealtime() < until) {
                    guardBatch(plan, e)
                    val left = (until - SystemClock.elapsedRealtime()).coerceAtLeast(0)
                    batchProgress = batchProgress?.copy(waitMillis = left)
                    status = "Menunggu jeda antar kiriman (${(left + 999) / 1000} dtk). AI melanjutkan sendiri; biarkan browser aktif."
                    delay(minOf(left, 1_000L))
                }
            }
            override suspend fun send(job: BrowserJob) {
                guardBatch(plan, e)
                this@TikTokBrowserActivity.send(job, job.reply, plan.post, e)
            }
            override fun update(job: BrowserJob) { updateJob(job.key) { job } }
            override fun progress(value: BrowserBatchProgress, message: String) { batchProgress = value; status = message }
        })
    }

    private fun operationName(op: String) = when (op) {
        "open" -> "Membuka Balas"
        "fill" -> "Mengisi balasan"
        "ready" -> "Memeriksa tombol Kirim"
        "submit" -> "Menekan Kirim"
        "confirm" -> "Memeriksa hasil kirim"
        else -> "Memeriksa pengiriman"
    }

    private suspend fun waitFor(op: String, args: JSONObject, e: Long): JSONObject {
        var code = "wait"
        repeat(16) {
            val r = evaluate(op, args, e)
            if (r.optBoolean("ok")) return r
            code = r.optString("code")
            if (code !in setOf("wait", "recipient_missing")) error("${operationName(op)}: ${problem(code)}")
            delay(350)
        }
        error("${operationName(op)}: ${problem(code)}")
    }
    private suspend fun send(job: BrowserJob, reply: String, post: String, e: Long) {
        var didReserve = false
        lastDeliveryIssue = null
        lastOperation = "send_precheck"; lastCode = "local_guard"
        try {
            guard(e)
            check(TikTokReplyPolicy.canCopy(reply, true)) { "Balasan tidak valid." }
            check(job.key == TikTokBrowserPolicy.commentKey(pinned, post, job.comment.author, job.comment.text)) { "Target balasan berubah." }
            TikTokBrowserPolicy.budgetError(ledger.load(), job.key, reply, daily.toInt(), System.currentTimeMillis())?.let { error(it) }
            val args = JSONObject().put("post", post).put("account", pinned).put("author", job.comment.author).put("comment", job.comment.text)
                .put("reply", reply.trim()).put("nonce", UUID.randomUUID().toString())
            evaluate("cancel", JSONObject(), e)
            waitFor("open", args, e); waitFor("fill", args, e); waitFor("ready", args, e)
            guard(e)
            ledger.reserve(job.key, reply, daily.toInt())
            didReserve = true
            attempts = ledger.load(); reserved = job.key
            updateJob(job.key) { it.copy(reply = reply, state = "sending", note = "Satu percobaan kirim. Jangan ulangi.") }
            status = "Mengirim satu kali melalui halaman TikTok…"
            // Never retry this evaluate, not even on timeout/cancellation/renderer loss.
            val result = evaluate("submit", args, e)
            check(result.optBoolean("ok") && result.optString("code") == "attempted") { "Hasil belum pasti. Periksa TikTok; komentar ini tidak akan dicoba ulang." }
            repeat(12) {
                delay(1000)
                val check = evaluate("confirm", args, e)
                if (check.optBoolean("ok") && check.optString("code") == "observed") {
                    ledger.observed(job.key); attempts = ledger.load(); reserved = null
                    updateJob(job.key) { it.copy(state = "observed", note = "Balasan akun sendiri terlihat di bawah komentar yang sama. Bukan jaminan moderasi/visibilitas permanen.") }
                    return
                }
                if (!check.optBoolean("ok")) error("Halaman berubah sesudah percobaan kirim. Hasil belum pasti; tidak dikirim ulang.")
            }
            error("Balasan belum terkonfirmasi di halaman. Otomatisasi dijeda; periksa TikTok tanpa mengirim ulang.")
        } catch (t: Throwable) {
            val code = when (t) {
                is TimeoutCancellationException -> "timeout"
                is CancellationException -> "native_pause"
                else -> lastCode
            }
            lastDeliveryIssue = JSONObject().put("operation", lastOperation).put("code", code)
                .put("outcome", if (didReserve) "uncertain" else "not_submitted")
            if (!didReserve && t !is CancellationException) updateJob(job.key) {
                it.copy(state = "review", note = "Belum dikirim: ${t.message.orEmpty().take(250)}")
            }
            throw t
        }
    }
    private fun manualSend(job: BrowserJob, reply: String, reviewed: Boolean) = operate("Memeriksa balasan yang disetujui…") { e ->
        check(reviewed && aiConsent && job.state == "review") { "Periksa dan setujui balasan terlebih dahulu." }
        check((daily.toIntOrNull() ?: 0) in 1..30) { "Batas harian tidak valid." }
        val result = evaluate("inspect", JSONObject(), e); acceptSnapshot(result); currentContext(result, jobsPost)
        send(job, reply, jobsPost, e)
        status = "Balasan terlihat di halaman TikTok."
    }
    private fun copyDiagnostics() {
        val d = snapshot.optJSONObject("diagnostics")
        val report = JSONObject().put("flowgen", BuildConfig.VERSION_NAME).put("adapter", 1)
            .put("last_operation", lastOperation).put("last_code", lastCode).put("structure", d ?: JSONObject())
            .put("last_delivery_issue", lastDeliveryIssue ?: JSONObject.NULL)
        batchProgress?.let { report.put("batch", JSONObject().put("total", it.total).put("processed", it.processed)
            .put("observed", it.observed).put("held", it.held).put("phase", it.phase)) }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Inspeksi TikTok tanpa isi komentar", report.toString(2)))
        status = "Struktur inspeksi disalin. Tidak memuat cookie, token, nama akun, isi komentar atau HTML."
    }
    private fun clearLogin() {
        pause("Menghapus sesi browser TikTok lokal…")
        pinned = ""; snapshot = JSONObject(); jobs = emptyList(); jobsPost = ""; aiConsent = false; sendConsent = false
        batchProgress = null; lastDeliveryIssue = null
        browser?.stopLoading(); browser?.loadUrl("about:blank")
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            browser?.clearCache(true); browser?.clearHistory(); browser?.loadUrl(LOGIN)
            status = "Sesi browser dihapus. Penanda kuota/duplikasi tetap berlaku; balasan publik tidak dihapus."
        }
    }

    @Composable private fun BrowserUi() {
        TikTokBrowserTheme {
            BackHandler { pause("Dijeda."); if (browser?.canGoBack() == true) browser?.goBack() else finish() }
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { finish() }) { Text("Tutup") }
                    Column(Modifier.weight(1f)) { Text("TikTok · Browser", fontWeight = FontWeight.Bold, fontSize = 15.sp); Text(pageHost, color = muted, fontSize = 10.sp) }
                    TextButton(onClick = { panel = !panel }) { Text(if (panel) "Layar penuh" else "Panel") }
                    if (busy) Button(onClick = { pause("Dijeda oleh pengguna. Periksa hasil sebelum melanjutkan.") }) { Text("Jeda") }
                    else TextButton(onClick = ::inspect, enabled = !loading) { Text("Inspeksi") }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = cyan)
                Text(status, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 11.sp, lineHeight = 15.sp, color = cyan)
                Box(Modifier.fillMaxWidth().weight(1f)) { browser?.let { w -> AndroidView(factory = { w }, modifier = Modifier.fillMaxSize()) } }
                if (panel) Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("INSPEKSI DOM · TANPA API TIKTOK", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("Login di TikTok → buka profil sendiri → Inspeksi → konfirmasi akun → buka postingan sendiri. Browser harus tetap terbuka; menyentuh halaman, berpindah aplikasi atau navigasi akan menjeda proses.", fontSize = 11.sp, color = muted)
                    Text("Adapter eksperimental: perubahan tampilan/login WebView bisa tidak didukung. Tidak melewati CAPTCHA atau pembatasan TikTok; penggunaan tetap mengikuti aturan TikTok.", fontSize = 10.sp, color = muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pause("Login manual."); browser?.loadUrl(LOGIN) }, enabled = !busy) { Text("Login TikTok", fontSize = 11.sp) }
                        TextButton(onClick = ::copyDiagnostics, enabled = !busy && snapshot.has("code")) { Text("Salin inspeksi", fontSize = 11.sp) }
                    }
                    Check(desktop, "Tampilan desktop (muat ulang halaman)", !busy) { value ->
                        pause("Tampilan diubah; inspeksi ulang diperlukan."); desktop = value
                        val w = browser ?: return@Check
                        val ua = WebSettings.getDefaultUserAgent(this@TikTokBrowserActivity)
                        val version = Regex("Chrome/([0-9.]+)").find(ua)?.groupValues?.get(1) ?: "120.0.0.0"
                        w.settings.userAgentString = if (value) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36 FLOWGENBrowser/${BuildConfig.VERSION_NAME}" else ua
                        w.reload()
                    }
                    Text(if (pinned.isBlank()) "Akun belum dikonfirmasi" else "Akun dipilih: @$pinned", fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { pinConfirm = true }, enabled = !busy && snapshot.optString("account").isNotBlank()) { Text("Gunakan @${snapshot.optString("account")}", fontSize = 11.sp) }
                    OutlinedTextField(postInput, { postInput = it.take(2048) }, label = { Text("Link postingan milik akun (opsional)") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = {
                        val p = TikTokBrowserPolicy.post(postInput)
                        if (p == null || p.owner != pinned) status = "Gunakan link lengkap postingan milik akun yang dikonfirmasi, bukan link pendek."
                        else { pause("Membuka postingan pilihan…"); browser?.loadUrl(p.url) }
                    }, enabled = !busy && pinned.isNotBlank()) { Text("Buka postingan", fontSize = 11.sp) }
                    HorizontalDivider()
                    OutlinedButton(onClick = { chooseModel = true }, enabled = !busy && models.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(models.firstOrNull { it.code == model }?.name ?: "Pilih model AI aktif", fontSize = 11.sp) }
                    if (modelReason.isNotBlank()) Text(modelReason, color = muted, fontSize = 11.sp)
                    TextButton(onClick = ::loadModels, enabled = !busy) { Text("Muat ulang model AI", fontSize = 11.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TikTokReplyPolicy.tones.forEach { (key, label) -> FilterChip(tone == key, { tone = key }, label = { Text(label, fontSize = 10.sp) }, enabled = !busy) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TikTokReplyPolicy.languages.forEach { (key, label) -> FilterChip(language == key, { language = key }, label = { Text(label, fontSize = 10.sp) }, enabled = !busy) } }
                    OutlinedTextField(context, { context = it.take(2000) }, label = { Text("Konteks postingan (opsional)") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(facts, { facts = it.take(3000) }, label = { Text("Fakta konten / produk / FAQ · wajib untuk kirim AI") }, enabled = !busy, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(daily, { daily = it.filter(Char::isDigit).take(2) }, label = { Text("Batas upaya kirim per hari · 1–30") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    Check(aiConsent, "Saya berhak memproses komentar akun ini dan setuju teks komentar/konteks/fakta dikirim ke provider AI Cloudflare.", !busy) { aiConsent = it }
                    val batchHint = when {
                        busy -> "Proses sedang berjalan. Tunggu selesai atau gunakan Jeda; kiriman yang belum pasti tidak diulang."
                        loading -> "Tunggu halaman selesai dimuat."
                        pinned.isBlank() -> "Konfirmasikan akun TikTok dan buka postingan sendiri terlebih dahulu."
                        models.none { it.code == model } -> "Pilih model AI yang aktif."
                        !aiConsent -> "Centang persetujuan pemrosesan teks oleh AI terlebih dahulu."
                        facts.isBlank() -> "Isi fakta konten / produk / FAQ sekali sebagai dasar jawaban AI."
                        (daily.toIntOrNull() ?: 0) !in 1..30 -> "Isi batas kirim harian 1–30."
                        else -> "AI membuat dan mengirim balasan aman berurutan setelah satu konfirmasi. Tidak perlu Tinjau & kirim satu per satu."
                    }
                    TikTokBrowserBatchAction(!busy && !loading && pinned.isNotBlank() && aiConsent && facts.isNotBlank() &&
                        models.any { it.code == model } && (daily.toIntOrNull() ?: 0) in 1..30, batchHint, ::prepareBatch)
                    batchProgress?.let { TikTokBrowserBatchStatus(it) }
                    HorizontalDivider()
                    Text("Pilihan lain: tinjau draf atau pantau halaman", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Check(automatic, "Pantau & balas otomatis terus selama halaman aktif", !busy) { automatic = it; sendConsent = false }
                    if (automatic) Check(sendConsent, "Saya mengizinkan balasan publik otomatis pada postingan yang sedang dibuka, termasuk komentar lama yang dimuat. Kasus sensitif/ambigu tetap ditinjau. Maksimal sesuai batas harian di atas.", !busy) { sendConsent = it }
                    OutlinedButton(onClick = ::start, enabled = !busy && !loading && pinned.isNotBlank() && aiConsent && models.any { it.code == model } && (!automatic || (sendConsent && facts.isNotBlank())), modifier = Modifier.fillMaxWidth()) {
                        Text(if (automatic) "Mulai balas otomatis di halaman" else "Mulai baca komentar & siapkan tinjauan", fontSize = 12.sp)
                    }
                    Text("Satu postingan aktif. Hanya komentar yang dimuat, bukan arsip lengkap. 1 AI/20 dtk, kuota bersama 4/menit dan 60/hari; kirim minimal 2 menit sekali. Batas kirim lokal perangkat, reset UTC. Tidak berjalan saat browser ditutup. Jeda tidak membatalkan klik kirim yang sudah terjadi.", fontSize = 10.sp, lineHeight = 14.sp, color = muted)
                    Text("Komentar/draf hanya di memori sesi ini, bukan disimpan ke database. Cookie login tetap di penyimpanan browser terpisah perangkat; tidak diekspor. Penanda hash upaya kirim disimpan lokal 30 hari untuk mencegah duplikasi, termasuk hasil belum pasti.", fontSize = 10.sp, lineHeight = 14.sp, color = muted)
                    Text("Antrean / riwayat sesi (${jobs.size}/${TikTokBrowserPolicy.MAX_QUEUE})", fontWeight = FontWeight.Bold)
                    if (running) Text("Tekan Jeda untuk meninjau atau mengedit balasan.", fontSize = 11.sp, color = cyan)
                    jobs.forEach { job ->
                        TikTokBrowserReplyCard {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(stateLabel(job.state), color = cyan, fontSize = 11.sp)
                                Text(job.comment.text, fontSize = 12.sp)
                                if (job.reply.isNotBlank()) Text("↳ ${job.reply}", fontSize = 12.sp)
                                if (job.note.isNotBlank()) Text(job.note, color = muted, fontSize = 10.sp)
                                if (job.state == "review") Row {
                                    TextButton(onClick = { reviewJob = job }, enabled = !busy) { Text("Tinjau & kirim", fontSize = 11.sp) }
                                    TextButton(onClick = { updateJob(job.key) { it.copy(state = "skipped") } }, enabled = !busy) { Text("Lewati", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                    if (attempts.isNotEmpty()) {
                        Text("Penanda upaya perangkat (5 terbaru)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        attempts.takeLast(5).reversed().forEach { a -> Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(a.at))} · ${a.key.take(8)} · ${stateLabel(a.state)}", fontSize = 10.sp, color = muted) }
                    }
                    TextButton(onClick = { clearConfirm = true }, enabled = !busy) { Text("Keluar TikTok & hapus sesi browser lokal", color = Color(0xFFFF778F), fontSize = 11.sp) }
                }
            }
            batchRequest?.let { plan ->
                TikTokBrowserBatchConfirmation(plan, onCancel = { batchRequest = null; status = "Antrean dibatalkan. Tidak ada kiriman dari konfirmasi ini." }) { approved ->
                    if (batchRequest === plan) {
                        batchRequest = null
                        startBatch(plan, approved)
                    }
                }
            }
            if (chooseModel) AlertDialog(onDismissRequest = { chooseModel = false }, title = { Text("Model AI aktif") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { models.forEach { m -> TextButton(onClick = { model = m.code; chooseModel = false }) { Text(m.name) } } }
            }, confirmButton = { TextButton(onClick = { chooseModel = false }) { Text("Tutup") } })
            if (pinConfirm) AlertDialog(onDismissRequest = { pinConfirm = false }, title = { Text("Gunakan akun ini?") }, text = {
                Text("Saya pemilik/pengelola sah @${snapshot.optString("account")}. FLOWGEN membaca penanda akun pada halaman, bukan memverifikasi kepemilikan melalui API. Jangan gunakan akun atau postingan orang lain.")
            }, confirmButton = { TextButton(onClick = {
                val detected = snapshot.optString("account")
                pause("Akun dikonfirmasi. Buka postingan miliknya, lalu inspeksi ulang.")
                pinned = TikTokBrowserPolicy.handle(detected).orEmpty(); jobs = emptyList(); jobsPost = ""; sendConsent = false; pinConfirm = false
            }) { Text("Saya mengelola akun ini") } }, dismissButton = { TextButton(onClick = { pinConfirm = false }) { Text("Batal") } })
            if (clearConfirm) AlertDialog(onDismissRequest = { clearConfirm = false }, title = { Text("Hapus sesi lokal?") }, text = {
                Text("Login TikTok dan penyedia login pada browser terpisah ini dihapus. Tidak menghapus akun TikTok, balasan yang terbit, sesi Google Flow atau penanda kuota/duplikasi.")
            }, confirmButton = { TextButton(onClick = { clearConfirm = false; clearLogin() }) { Text("Hapus sesi") } }, dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("Batal") } })
            reviewJob?.let { job ->
                var edited by remember(job.key) { mutableStateOf(job.reply) }
                var reviewed by remember(job.key) { mutableStateOf(false) }
                AlertDialog(onDismissRequest = { reviewJob = null }, title = { Text("Setujui satu balasan publik") }, text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(job.comment.text, fontSize = 12.sp)
                        OutlinedTextField(edited, { edited = TikTokReplyPolicy.takeCharacters(it, 300); reviewed = false }, minLines = 2, label = { Text("Balasan · maks. 300 karakter") })
                        Check(reviewed, "Saya sudah memeriksa fakta/nada dan menyetujui pengiriman ke komentar ini.", true) { reviewed = it }
                    }
                }, confirmButton = { TextButton(onClick = { reviewJob = null; manualSend(job, edited, reviewed) }, enabled = TikTokReplyPolicy.canCopy(edited, reviewed)) { Text("Kirim melalui halaman TikTok") } },
                    dismissButton = { TextButton(onClick = { reviewJob = null }) { Text("Batal") } })
            }
        }
    }
    @Composable private fun Check(checked: Boolean, label: String, enabled: Boolean, change: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.Top) { Checkbox(checked, change, enabled = enabled); Text(label, Modifier.weight(1f).padding(top = 11.dp), fontSize = 11.sp, lineHeight = 15.sp, color = muted) }
    }
    private fun stateLabel(value: String) = when (value) {
        "queued" -> "Menunggu AI"; "review" -> "Perlu tinjauan"; "sending" -> "Percobaan kirim · jangan ulangi"; "observed" -> "Balasan terlihat di halaman"
        "uncertain" -> "Hasil belum pasti · tidak dicoba ulang"; "skipped" -> "Dilewati"; else -> "Perlu inspeksi"
    }
}
