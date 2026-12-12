package com.flowgen.ai

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.content.Intent
import android.webkit.ValueCallback
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.URLUtil
import android.webkit.JavascriptInterface
import android.util.Base64
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.graphics.drawable.ColorDrawable
import android.widget.ProgressBar
import android.widget.TextView
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** One Android process and one WebView data directory per account slot. */
abstract class GoogleFlowBrowserActivity : Activity() {
    protected abstract val accountSlot: Int
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private val accent = Color.rgb(255, 48, 56)
    private val browserBgColor = Color.rgb(9, 9, 11)
    private val muted = Color.rgb(170, 170, 180)
    // True only when this navigation sequence actually entered Google's sign-in page.
    private var googleSignInStarted = false
    private var returningAfterSignIn = false
    private var rendererRecoveryAttempted = false
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequestCode = 4101
    private var failureMonitorRunning = false
    private var retryCount = 0
    private var retryLogKey = ""
    private var taskPrompt = ""
    private var taskId = ""
    private var taskOutputCount = 1
    private var taskType = "IMAGE"
    /** ID tugas Bulk Flow induk (kosong untuk generate tunggal). */
    private var taskBulkId = ""
    private var taskSkill = ""
    private var taskModel = ""
    private var taskMotion = false
    private var taskVideoReferenceCount = 0
    private var motionSettingsPrepared = false
    private var referenceApprovalDialog: AlertDialog? = null
    private var referenceFlowModelUsed = false
    private var referenceFlowQuotedCredits = -1
    private var referenceFlowDuration = -1
    // Execution consent is RAM-only; recorded history is not reusable permission.
    private var referenceConsentTask = ""
    private var referenceConsentToken = ""
    private var referenceConsentCredits = -1
    private var referenceConsentDuration = -1
    private var referenceConsentEpoch = 0L
    private var referenceApprovalInFlight = false
    private var referenceConsentInterrupted = false
    private var browserResumed = false
    private var submittedExactModelVerified = false
    private val recordedTaskModel: String
        get() = if (generationSubmitted && !referenceFlowModelUsed && !submittedExactModelVerified)
            FlowReferencePolicy.UNVERIFIED_MODEL else FlowReferencePolicy.historyModel(taskModel, referenceFlowModelUsed)
    private val recordedTaskDuration: String
        get() = FlowReferencePolicy.historyDuration(taskDuration, generationSubmitted && referenceFlowModelUsed, referenceFlowDuration)
    private val isMotionReferenceTask: Boolean
        get() = taskMotion && taskType.equals("VIDEO", true) && taskVideoReferenceCount > 0 && taskVideoMode == "ingredients"
    private val modelPickerJs by lazy {
        assets.open("google-flow/model-picker.js").bufferedReader().use { it.readText() } + "\n" +
            assets.open("google-flow/video-settings.js").bufferedReader().use { it.readText() } + "\n"
    }
    private var taskRatio = ""
    /** Skill (mis. Character Sheet) yang WAJIB memakai rasio pilihan — jangan pakai rasio Flow. */
    private var taskStrictRatio = false
    private var strictRatioRetries = 0
    private var taskDuration = ""
    /** Video: "ingredients" (Material) atau "frames" (Frame awal–akhir). */
    private var taskVideoMode = ""
    /** Video: resolusi yang diminta (mis. "720p"). */
    private var taskResolution = ""
    /** Mode Frames: setelan (Frames/720p/model…) sudah diatur sebelum frame diunggah. */
    private var framesSettingsDone = false
    private val isFramesTask: Boolean
        get() = taskType.equals("VIDEO", true) && taskVideoMode.equals("frames", true) && taskReferenceUris.isNotEmpty()
    private var taskReferenceUris: List<Uri> = emptyList()
    /** Generate MOTION: path audio asli video gerakan yang ditempel ke hasil (kosong = tidak). */
    private var taskMotionAudio = ""
    /** Generate MOTION: prompt gerakan netral untuk 1x coba ulang bila Flow menolak prompt. */
    private var taskMotionSafePrompt = ""
    private var motionSafeRetried = false
    private var taskReferenceNames: List<String> = emptyList()
    private var taskReferencesDelivered = false
    // Duplicate-upload guard: once the references were handed to Flow, further
    // file-chooser calls (double taps, Flow's extra hidden <input type=file>) are
    // cancelled unless a deliberate re-upload was requested.
    private var lastReferenceFeedAt = 0L
    private var allowReferenceRefeed = false
    /** Upload ulang hanya file dengan indeks ini (kosong = semua file referensi). */
    private var refeedOnlyIndices: Set<Int> = emptySet()
    private var historyRowId = ""
    private var appUserId = ""
    private var appAccessToken = ""
    /** Indeks batch bulk (urutan global) untuk mengembalikan hasil ke controller. */
    private var batchIndex = -1
    /**
     * Antrian batch Bulk Flow berikutnya (index, output) untuk akun ini. Browser
     * tetap terbuka dan mengerjakan batch-batch ini berurutan tanpa membuka
     * proses/activity/WebView baru untuk tiap batch.
     */
    private val pendingBatches = mutableListOf<Pair<Int, Int>>()
    /** Naik setiap ganti batch; hasil thread latar milik batch lama diabaikan. */
    @Volatile private var batchGeneration = 0
    /** true → berjalan di balik layar: WebView disembunyikan dari pengguna. */
    private var headless = false
    /** true → mode penambahan akun: paksa kartu login Google, setelah sukses
     *  langsung kembali ke FLOWGEN tanpa menampilkan halaman depan flow.google.com. */
    private var signinOnly = false
    /** true saat navigasi sedang berada di halaman login Google (accounts.google.com). */
    private var onSignInPage = false
    /** true saat mode sign-in-only sudah memulai proses penyelesaian (sekali saja). */
    private var signinFinishing = false
    /** true saat loop periodik update email/credit (setiap 5 detik) sedang berjalan. */
    private var creditEmailUpdateRunning = false
    private var generationSubmitted = false
    private var historyCreationStarted = false
    private var historyCreationReady = false
    private var completionMonitorRunning = false
    private var historyFinalized = false
    private var historyFinalizeInProgress = false
    private val resultDownloadFailures = AtomicInteger(0)
    private val downloadedResultCount = AtomicInteger(0)
    private val activeResultDownloads = AtomicInteger(0)
    private val downloadedFlowUrls = Collections.synchronizedSet(mutableSetOf<String>())
    private val uploadedResultPaths = Collections.synchronizedList(mutableListOf<String>())
    private val uploadedResultUrls = Collections.synchronizedList(mutableListOf<String>())
    /** File hasil yang sudah diterima utuh dari Flow (upload ke server boleh masih berjalan). */
    private val capturedResultCount = AtomicInteger(0)
    /** Transfer file dari Flow ke perangkat yang sedang berjalan. */
    private val transfersInProgress = AtomicInteger(0)
    /** Nomor urut file hasil (nama file di storage) — aman untuk upload paralel. */
    private val resultIndexSeq = AtomicInteger(0)
    private val blobTransferToken = UUID.randomUUID().toString()
    private val blobTransferLock = Any()
    private var blobTransferFile: File? = null
    private var blobTransferStream: FileOutputStream? = null
    private var blobTransferName = ""
    private var blobTransferMime = ""
    private var blobTransferSourceUrl = ""
    private var taskStatusView: TextView? = null
    private var settingsRecheckCount = 0
    private var settingsNote = ""
    // Last automation steps (status changes + JS result codes) for the 🔍 DOM dump.
    private val statusLog = ArrayDeque<String>()
    private var taskDetailView: TextView? = null
    private var taskProgressView: ProgressBar? = null
    private var taskCloseView: TextView? = null
    private var taskCancelView: TextView? = null
    private var taskResumeUploadView: TextView? = null
    // Poll budget for the post-upload insert phase (prompt + → tap photo). Kept
    // separate from `attempt` so the ≥60 s upload wait can't exhaust it.
    private var insertPolls = 0
    /** Berapa kali fase sisip diulang karena chip video tidak ada saat validasi Generate. */
    private var referenceReinserts = 0
    private var taskInspectView: TextView? = null
    private var inspectTickerRunning = false
    /** Teks target inspect-before-act terakhir (juga untuk panel inspeksi Bulk). */
    private var lastInspectText = ""

    // ── Inspeksi Bulk Flow (khusus Owner/Admin, dibuka dari blok loading) ──
    private var browserRoot: FrameLayout? = null
    private var inspectMode = false
    private var inspectPanelTicking = false
    private var inspectCollapsed = false
    private var inspectPanel: LinearLayout? = null
    private var inspectBody: LinearLayout? = null
    private var inspectCollapseView: TextView? = null
    private var inspectTitleView: TextView? = null
    private var inspectDetailView: TextView? = null
    private var inspectStallView: TextView? = null
    private var inspectUrlView: TextView? = null
    private var inspectTargetView: TextView? = null
    private var inspectLogView: TextView? = null
    private var inspectLogScroll: android.widget.ScrollView? = null
    private var inspectReceiverRegistered = false
    private var curStatusTitle = ""
    private var curStatusDetail = ""
    private var curStatusChangedAt = 0L
    private var inspectEmail = ""

    /**
     * Inspect-before-act layer, prepended to every automation script.
     * Every click/tap first runs window.__fgInspect(el, label):
     *  1. element exists & is attached to the page
     *  2. visible (size, display, visibility, opacity)
     *  3. enabled (not disabled / aria-disabled)
     *  4. centre point is on screen
     *  5. NOT covered — document.elementFromPoint(centre) must be the element
     *     (or inside it), otherwise the tap would land on something else
     *  6. position stable for ≥250 ms (no animation / keyboard shift)
     * Only when every check passes is the action performed. Results are kept in
     * window.__flowgenLastInspect (shown live on the FLOWGEN panel) and
     * window.__flowgenInspectLog (included in the INSPEKSI dump).
     */
    private val inspectorJs = """
        (function(){
          if (window.__fgInspectV === 7) return;
          window.__fgInspectV = 7;
          window.__fgRects = new WeakMap();
          window.__fgFails = {};
          window.__fgFailSince = {};
          const describe = (el) => {
            if (!el || !el.tagName) return '-';
            const tag = el.tagName.toLowerCase();
            const cn = (typeof el.className === 'string') ? el.className.trim().split(' ').filter(Boolean).slice(0, 2) : [];
            const label = (el.getAttribute('aria-label') || el.innerText || el.textContent || '')
              .split('\n').join(' ').trim().slice(0, 40);
            return tag + (cn.length ? '.' + cn.join('.') : '') + (label ? ' "' + label + '"' : '');
          };
          const visibleBox = (el) => {
            // Hidden native inputs (radio/checkbox) are operated via their
            // nearest visible wrapper — inspect that wrapper instead.
            let n = el;
            for (let i = 0; n && i < 4; i++, n = n.parentElement) {
              const r = n.getBoundingClientRect();
              const s = getComputedStyle(n);
              if (r.width >= 1 && r.height >= 1 && s.display !== 'none' && s.visibility !== 'hidden'
                && parseFloat(s.opacity || '1') >= 0.05) return n;
            }
            return null;
          };
          window.__fgInspect = function(el, label, opts) {
            opts = opts || {};
            label = label || 'elemen';
            const res = {ok: false, label: label, reason: '', code: '', desc: describe(el), x: 0, y: 0, forceable: false};
            const fin = () => {
              const fails = window.__fgFails;
              const failSince = window.__fgFailSince || (window.__fgFailSince = {});
              if (res.ok) { fails[label] = 0; failSince[label] = 0; }
              else {
                fails[label] = (fails[label] || 0) + 1;
                if (!failSince[label]) failSince[label] = Date.now();
                res.fails = fails[label];
                // Forced (direct element) click only after the overlay/animation
                // problem has persisted for >= 2.5 s — counted in TIME, not polls,
                // so a fast poll rate can never force a click on a control that is
                // still moving (e.g. Generate right after the photo chip lands).
                res.forceable = (res.code === 'cover' || res.code === 'unstable') && fails[label] >= 8
                  && (Date.now() - failSince[label]) >= 2500;
              }
              window.__flowgenLastInspect = {t: Date.now(), label: res.label, ok: res.ok, reason: res.reason,
                desc: res.desc, x: Math.round(res.x), y: Math.round(res.y)};
              const log = window.__flowgenInspectLog = window.__flowgenInspectLog || [];
              const last = log[log.length - 1];
              if (!last || last.label !== res.label || last.reason !== res.reason) {
                log.push(window.__flowgenLastInspect);
                if (log.length > 60) log.shift();
              }
              return res;
            };
            if (!opts.noCookie && window.__fgCookieBar) {
              const ck = window.__fgCookieBar();
              if (ck && !(el && ck.contains(el))) {
                // Inspeksi dulu: bilah cookie menutupi halaman → setujui, lalu step
                // tujuan diinspeksi ulang pada poll berikutnya (tidak dipaksa).
                const a = window.__fgAcceptCookieBar(ck);
                res.code = 'cookie';
                res.reason = (a === 'CLICKED' || a === 'HIDDEN')
                  ? 'bilah cookie Google disetujui — inspeksi ulang'
                  : 'bilah cookie Google terbuka — ' + a.replace('WAIT|', '');
                return fin();
              }
            }
            if (!el || !el.isConnected) { res.code = 'missing'; res.reason = 'elemen tidak ditemukan'; return fin(); }
            const box = visibleBox(el);
            if (!box) { res.code = 'hidden'; res.reason = 'tidak terlihat'; return fin(); }
            const ctl = el.closest('button,[role="button"],[role="option"],[role="menuitem"],[role="radio"],mat-option,a') || el;
            if (ctl.disabled || ctl.getAttribute('aria-disabled') === 'true') {
              res.code = 'disabled'; res.reason = 'nonaktif (disabled)'; return fin();
            }
            const r = box.getBoundingClientRect();
            const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
            res.x = cx; res.y = cy;
            if (cx < 0 || cy < 0 || cx > window.innerWidth || cy > window.innerHeight) {
              // Target di luar layar (mis. hasil ke-4 di bawah layar setelah tata letak
              // 16:9) tidak akan pernah lolos inspeksi bila hanya ditunggu — gulir
              // target ke tengah layar; inspeksi berikutnya memakai posisi barunya.
              res.code = 'offscreen'; res.reason = 'di luar layar → digulir ke tengah layar';
              try { box.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'}); }
              catch (e) { try { box.scrollIntoView(); } catch (e2) {} }
              return fin();
            }
            if (!opts.skipCover) {
              const hit = document.elementFromPoint(cx, cy);
              const inside = !!hit && (hit === el || el.contains(hit) || box.contains(hit) || ctl.contains(hit) || hit.contains(box) && hit === ctl);
              if (!inside) {
                const ckHit = !opts.noCookie && hit && hit.closest && hit.closest(cookieSel + ',[class*="cookie"]');
                if (ckHit) {
                  const a = window.__fgAcceptCookieBar(ckHit);
                  res.code = 'cookie';
                  res.reason = 'tertutup bilah cookie Google — ' + ((a === 'CLICKED' || a === 'HIDDEN') ? 'disetujui, inspeksi ulang' : a.replace('WAIT|', ''));
                  return fin();
                }
                res.code = 'cover';
                res.reason = 'tertutup oleh ' + describe(hit);
                return fin();
              }
            }
            const now = Date.now();
            const prev = window.__fgRects.get(box);
            const same = !!prev && Math.abs(prev.l - r.left) < 1.5 && Math.abs(prev.t - r.top) < 1.5
              && Math.abs(prev.w - r.width) < 1.5 && Math.abs(prev.h - r.height) < 1.5;
            const since = same ? prev.since : now;
            window.__fgRects.set(box, {l: r.left, t: r.top, w: r.width, h: r.height, since: since});
            const stableMs = (typeof opts.stableMs === 'number') ? opts.stableMs : 250;
            if (now - since < stableMs) { res.code = 'unstable'; res.reason = 'menunggu posisi stabil'; return fin(); }
            res.ok = true; res.code = 'ok'; res.reason = 'OK';
            return fin();
          };
          // Inspect, then click only when the inspection passes. After 8 failed
          // inspections caused purely by an overlay/animation, a direct element
          // click (not coordinate based, so it cannot hit the wrong control) is allowed.
          window.__fgClick = function(el, label, opts) {
            const consentDlg = window.__fgConsentDialog && window.__fgConsentDialog();
            if (consentDlg && !(el && consentDlg.contains(el))) {
              // Step tujuan tertutup kartu persetujuan: setujui dulu, inspeksi ulang nanti.
              window.__fgAcceptConsent();
              return false;
            }
            const r = window.__fgInspect(el, label, opts);
            if (!r.ok && !r.forceable) return false;
            if (!r.ok) window.__flowgenLastInspect.reason = r.reason + ' → klik langsung ke elemen';
            // Angular Material binds the click handler on the INNER control of
            // wrappers such as <mat-button-toggle role="presentation">; clicking
            // the wrapper itself does nothing (the "x1" toggle never got selected).
            let target = el;
            try {
              const tag = (el.tagName || '').toLowerCase();
              const interactive = el.matches('button,a,input,[role="button"],[role="radio"],[role="option"],[role^="menuitem"],[role="tab"],mat-option');
              if (!interactive && (/^mat-(button-toggle|chip|radio-button|checkbox)/.test(tag) || tag === 'li'
                  || el.getAttribute('role') === 'presentation')) {
                target = el.querySelector('button,[role="radio"],[role="option"],[role^="menuitem"],[role="button"],input') || el;
              }
            } catch (e) {}
            try { target.click(); } catch (e) { return false; }
            return true;
          };
          // ---- Inspect-until-found, then click ---------------------------------
          // Pola seragam untuk setiap step klip tugas: pemanggil memberikan
          // `finder` yang mengembalikan elemen target atau null. Helper ini
          // hanya menginspeksi (satu kali); jika target belum terlihat/belum
          // stabil, kembalikan 'WAIT|...' agar pemanggil menginspeksi kontinu
          // sampai target step terlihat. Bila target terlihat + lolos inspeksi,
          // baru klik dan kembalikan 'CLICKED'.
          window.__fgClickWhenFound = function(finder, label, opts) {
            let el = null;
            try { el = finder(); } catch (e) { return 'WAIT|pencarian target gagal'; }
            // Kartu persetujuan (hak penggunaan foto/video) menutupi step lain:
            // setujui dulu (dengan inspeksi), lalu step tujuan diinspeksi ulang.
            const consentDlg = window.__fgConsentDialog();
            if (consentDlg && !(el && consentDlg.contains(el))) {
              const c = window.__fgAcceptConsent();
              if (c === 'CLICKED') return 'WAIT|kartu persetujuan disetujui — step diinspeksi ulang';
              return 'WAIT|kartu persetujuan terbuka — ' + c.replace('WAIT|', '');
            }
            if (!el) return 'WAIT|target belum terlihat';
            const r = window.__fgInspect(el, label, opts);
            if (!r.ok && !r.forceable) return 'WAIT|' + r.reason;
            if (!r.ok) window.__flowgenLastInspect.reason = r.reason + ' → klik langsung ke elemen';
            let target = el;
            try {
              const tag = (el.tagName || '').toLowerCase();
              const interactive = el.matches('button,a,input,[role="button"],[role="radio"],[role="option"],[role^="menuitem"],[role="tab"],mat-option');
              if (!interactive && (/^mat-(button-toggle|chip|radio-button|checkbox)/.test(tag) || tag === 'li'
                  || el.getAttribute('role') === 'presentation')) {
                target = el.querySelector('button,[role="radio"],[role="option"],[role^="menuitem"],[role="button"],input') || el;
              }
            } catch (e) {}
            try { target.click(); return 'CLICKED'; } catch (e) { return 'WAIT|klik target gagal'; }
          };
          // ---- Element click: inspect-until-visible-then-click ------------------
          // Bentuk terpusat dari pola "inspeksi kontinu sampai target terlihat/stabil,
          // baru klik" untuk flow generate (setelan, generate, unduh). Jika elemen
          // belum terlihat atau belum stabil, kembalikan false agar pemanggil
          // menginspeksi lagi (poll kontinu) sampai target step terlihat.
          window.__fgClickEl = function(el, label, opts) {
            if (!el) return false;
            return window.__fgClickWhenFound(() => el, label, opts) === 'CLICKED';
          };
          // ---- Kartu persetujuan upload ("Rights to use this video/image") ----
          // Muncul setelah foto/video diunggah: Cancel / "I agree, do not show
          // again" / "I agree". Dikenali dari komponennya (flow-upload-consent-dialog)
          // atau teksnya (EN/ID).
          const cNorm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const cVisible = e => {
            const r = e.getBoundingClientRect(), s = getComputedStyle(e);
            return r.width > 0 && r.height > 0 && s.display !== 'none' && s.visibility !== 'hidden';
          };
          const consentText = /rights? to use|usage rights|permission to use|necessary rights|hak (untuk )?(menggunakan|penggunaan)|hak penggunaan|izin (untuk )?menggunakan|hak yang diperlukan/i;
          window.__fgConsentDialog = function() {
            const host = Array.from(document.querySelectorAll('flow-upload-consent-dialog')).find(cVisible);
            if (host) return host.closest('mat-dialog-container,[role="dialog"],[role="alertdialog"]') || host;
            const byText = Array.from(document.querySelectorAll('mat-dialog-container,[role="alertdialog"],[role="dialog"]'))
              .filter(cVisible)
              .find(d => {
                const t = d.innerText || d.textContent || '';
                if (t.length > 1500 || !consentText.test(t)) return false;
                return Array.from(d.querySelectorAll('button,[role="button"]'))
                  .some(b => /agree|setuju/i.test(b.innerText || b.textContent || ''));
              });
            if (byText) return byText;
            // Cadangan: kartu persetujuan dikenali dari TOMBOLNYA ("I agree" / "Saya setuju",
            // termasuk "…do not show again / jangan tampilkan lagi"), walau kartu berada di
            // dalam overlay lain (mis. dialog aset) atau teksnya berbeda. Wadah = leluhur
            // terkecil yang memuat tombol batal/teks persetujuan.
            const agreeRe = /^(i agree|agree|saya setuju|setuju)\b|agree,? (and )?(do not|don.t) show|setuju,? jangan (tampilkan|tunjukkan)/;
            const btn = Array.from(document.querySelectorAll('button,[role="button"]'))
              .filter(cVisible)
              .filter(b => !b.closest(cookieSel + ',[class*="cookie"]'))
              .find(b => agreeRe.test(cNorm(b.innerText || b.textContent || b.getAttribute('aria-label') || '')));
            if (!btn) return null;
            let box = btn.parentElement;
            for (let i = 0; box && i < 7; i++, box = box.parentElement) {
              if (box === document.body) break;
              if (box.matches('mat-dialog-container,[role="dialog"],[role="alertdialog"],.cdk-overlay-pane')) return box;
              const t = box.innerText || box.textContent || '';
              if (consentText.test(t) || /cancel|batal/i.test(t)) return box;
            }
            return btn.parentElement || btn;
          };
          window.__fgConsentButton = function(dlg) {
            dlg = dlg || window.__fgConsentDialog();
            if (!dlg) return null;
            const btns = Array.from(dlg.querySelectorAll('button,[role="button"]'))
              .filter(cVisible)
              .map(b => ({ el: b, t: cNorm(b.innerText || b.textContent || b.getAttribute('aria-label') || '') }))
              .filter(b => /agree|setuju/.test(b.t) && !/cancel|batal|tolak|decline/.test(b.t));
            const forever = /(do not|don.t|dont|never) show( this)? again|jangan (tampilkan|tunjukkan) lagi/;
            return (btns.find(b => forever.test(b.t)) || btns[0] || {}).el || null;
          };
          // Inspeksi tombol setuju sampai terlihat & stabil, baru klik.
          // 'CLICKED' | 'WAIT|alasan' | 'NO_BUTTON' | 'NONE'
          window.__fgAcceptConsent = function() {
            const dlg = window.__fgConsentDialog();
            if (!dlg) return 'NONE';
            const btn = window.__fgConsentButton(dlg);
            if (!btn) {
              window.__flowgenLastInspect = {t: Date.now(), label: 'kartu persetujuan', ok: false,
                reason: 'tombol setuju belum terlihat', desc: 'flow-upload-consent-dialog', x: 0, y: 0};
              return 'NO_BUTTON';
            }
            const label = 'tombol ' + (cNorm(btn.innerText || btn.textContent || '') || 'I agree');
            const r = window.__fgInspect(btn, label);
            if (!r.ok && !r.forceable) return 'WAIT|' + r.reason;
            if (!r.ok) window.__flowgenLastInspect.reason = r.reason + ' → klik langsung ke elemen';
            try { btn.click(); } catch (e) { return 'WAIT|klik tombol setuju gagal'; }
            window.__flowgenConsentAccepted = (window.__flowgenConsentAccepted || 0) + 1;
            return 'CLICKED';
          };
          // ---- Bilah cookie Google (glue-cookie-notification-bar, tombol "Setuju") ----
          // Bilah ini menempel di bawah layar dan MENUTUPI tombol + prompt. Setiap
          // inspeksi memeriksanya lebih dulu: tombol Setuju diinspeksi lalu diklik,
          // kemudian step tujuan diinspeksi ulang sampai halaman bersih.
          const cookieSel = '.glue-cookie-notification-bar,[class*="cookie-notification-bar"],[class*="cookie-bar"],[class*="cookie-banner"],[class*="cookie-consent"],[id*="cookie-bar"],[id*="cookie-banner"]';
          const cookieAcceptRe = /^(setuju|saya setuju|terima|terima semua|accept|accept all|i agree|agree|ok|oke|okay|got it|mengerti)$/;
          window.__fgCookieBar = function() {
            let bar = Array.from(document.querySelectorAll(cookieSel)).filter(cVisible)
              .find(b => !b.parentElement || !b.parentElement.closest(cookieSel)) || null;
            if (!bar && Date.now() - (window.__fgCookieScanAt || 0) < 1500) {
              const last = window.__fgCookieLast;
              const keep = (last && last.isConnected && cVisible(last)) ? last : null;
              if (!keep) window.__flowgenCookieTries = 0;
              return keep;
            }
            if (!bar) {
              window.__fgCookieScanAt = Date.now();
              // Cadangan berbasis teks (murah: cek jumlah anak & panjang teks dulu).
              const p = Array.from(document.querySelectorAll('p,div,span'))
                .find(e => e.children.length < 4 && (e.textContent || '').length < 600
                  && /(menggunakan cookie|uses cookies|use cookies)/i.test(e.textContent || '') && cVisible(e));
              if (p) {
                for (let n = p; n && n !== document.body; n = n.parentElement) {
                  const pos = getComputedStyle(n).position;
                  if ((pos === 'fixed' || pos === 'sticky') && n.querySelector('button,[role="button"],a')) { bar = n; break; }
                }
              }
              window.__fgCookieLast = bar;
            }
            if (!bar) window.__flowgenCookieTries = 0;
            return bar;
          };
          window.__fgCookieAcceptButton = function(bar) {
            bar = bar || window.__fgCookieBar();
            if (!bar) return null;
            return bar.querySelector('.glue-cookie-notification-bar__accept,[class*="cookie"][class*="accept"]')
              || Array.from(bar.querySelectorAll('button,[role="button"],a')).filter(cVisible)
                .find(b => cookieAcceptRe.test(cNorm(b.innerText || b.textContent || b.getAttribute('aria-label') || '')))
              || null;
          };
          // 'NONE' | 'CLICKED' | 'HIDDEN' | 'WAIT|alasan'
          window.__fgAcceptCookieBar = function(bar) {
            bar = bar || window.__fgCookieBar();
            if (!bar) { window.__flowgenCookieTries = 0; return 'NONE'; }
            const tries = window.__flowgenCookieTries = (window.__flowgenCookieTries || 0) + 1;
            const btn = window.__fgCookieAcceptButton(bar);
            if (btn && tries <= 12) {
              const r = window.__fgInspect(btn, 'tombol Setuju (cookie)', {noCookie: true, stableMs: 150});
              if (r.ok || r.forceable || tries >= 6) {
                try { btn.click(); window.__flowgenCookieAccepted = (window.__flowgenCookieAccepted || 0) + 1; return 'CLICKED'; }
                catch (e) {}
              }
              if (tries < 12) return 'WAIT|' + (r.reason || 'tombol Setuju belum lolos inspeksi');
            }
            if (!btn && tries < 6) return 'WAIT|tombol Setuju belum terlihat';
            // Bilah tetap ada setelah beberapa klik: sembunyikan (hanya pemberitahuan
            // cookie) agar tidak lagi menutupi step berikutnya.
            try { bar.style.setProperty('display', 'none', 'important'); bar.setAttribute('data-flowgen-hidden', 'cookie'); } catch (e) {}
            window.__flowgenCookieTries = 0;
            return 'HIDDEN';
          };
          // ---- Halaman detail aset (/project/<id>/edit/<asset>) ----------------
          // Bukan tujuan step mana pun sebelum Generate: tekan back (diinspeksi).
          // Mengembalikan 'ASSET_PAGE_BACK' (diklik), 'INSPECT_WAIT|ASSET_PAGE|…'
          // (tombol back belum lolos inspeksi) atau null (bukan halaman aset).
          window.__fgAssetPageBack = function() {
            if (!/\/edit\//.test(location.pathname)) return null;
            const btn = Array.from(document.querySelectorAll('button,[role="button"],a'))
              .filter(cVisible)
              .find(b => {
                const icon = cNorm(Array.from(b.querySelectorAll('mat-icon,.mat-icon,.google-symbols')).map(i => i.textContent).join(' '));
                const aria = cNorm(b.getAttribute('aria-label') || '');
                return icon === 'arrow_back' || /^(back|kembali|go back|navigate back)$/.test(aria);
              });
            if (!btn) {
              window.__flowgenAssetPageMisses = (window.__flowgenAssetPageMisses || 0) + 1;
              if (window.__flowgenAssetPageMisses > 6) {
                window.__flowgenAssetPageMisses = 0;
                try { history.back(); return 'ASSET_PAGE_BACK'; } catch (e) {}
              }
              return 'INSPECT_WAIT|ASSET_PAGE|tombol kembali|belum terlihat';
            }
            window.__flowgenAssetPageMisses = 0;
            const r = window.__fgInspect(btn, 'tombol kembali ke project');
            if (!r.ok && !r.forceable) return 'INSPECT_WAIT|ASSET_PAGE|tombol kembali ke project|' + r.reason;
            try { btn.click(); } catch (e) { return 'INSPECT_WAIT|ASSET_PAGE|tombol kembali ke project|klik gagal'; }
            return 'ASSET_PAGE_BACK';
          };
          // Mark the inspected element for a native Android touch; Kotlin
          // re-inspects it right before touching, using fresh coordinates.
          window.__fgMark = function(el, label) {
            document.querySelectorAll('[data-flowgen-tap]').forEach(e => e.removeAttribute('data-flowgen-tap'));
            el.setAttribute('data-flowgen-tap', label || '1');
          };
          // ---- Blocking-overlay close -----------------------------------------
          // Saat generate, blok penghalang (overlay) bisa menutupi tombol target.
          // Jika overlay punya tanda close (×), klik close dan inspeksi lagi.
          window.__fgCloseBlockingOverlays = function() {
            const n = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
            const visible = e => {
              const r = e.getBoundingClientRect();
              if (r.width <= 0 || r.height <= 0) return false;
              const st = getComputedStyle(e);
              return st.display !== 'none' && st.visibility !== 'hidden';
            };
            // Cari overlay yang memenuhi sebagian besar layar (blocking).
            const overlays = Array.from(document.querySelectorAll(
              '[role="dialog"],mat-dialog-container,[role="alertdialog"],.cdk-overlay-container,' +
              '[class*="overlay"],[class*="backdrop"],[class*="modal"],[class*="scrim"]'
            )).filter(e => visible(e));
            for (const ov of overlays) {
              const r = ov.getBoundingClientRect();
              const coversScreen = r.width >= window.innerWidth * 0.8 && r.height >= window.innerHeight * 0.6;
              if (!coversScreen) continue;
              // Cari tanda close (×) pada overlay: button dengan aria-label
              // close/tutup/batal, atau elemen .close-btn, atau simbol ×/✕.
              const candidates = Array.from(ov.querySelectorAll('button,[role="button"],a,.close-btn,[class*="close"],[aria-label]'));
              const closeBtn = candidates.find(b => {
                const al = n(b.getAttribute('aria-label') || '');
                const cl = n(b.className || '');
                const tx = n(b.innerText || b.textContent || '');
                if (/close|tutup|batal|cancel/.test(al) && al.length < 24) return true;
                if (tx === '×' || tx === '✕' || tx === 'x') return true;
                if (/close/.test(cl)) return true;
                return false;
              });
              if (closeBtn) {
                try { closeBtn.click(); return 'CLOSED'; } catch (e) {}
              }
            }
            return 'NO_OVERLAY';
          };

          // ---- Generation inspection ------------------------------------------
          const gNorm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const gVisible = e => {
            const r = e.getBoundingClientRect(), s = getComputedStyle(e);
            return r.width > 0 && r.height > 0 && s.display !== 'none' && s.visibility !== 'hidden';
          };
          const gInComposer = el => !!el.closest(
            '.prompt-box-body,.base-prompt-box,flow-base-prompt-box,[role="textbox"],.cdk-overlay-container,[role="dialog"]'
          );
          const gKey = el => el.currentSrc || el.src || el.getAttribute('src') || el.poster || '';
          // Semua identitas media: video Flow awalnya hanya punya poster, lalu
          // currentSrc/src terisi saat dimuat — tile referensi lama TIDAK boleh
          // terbaca sebagai hasil baru hanya karena kuncinya berubah.
          const gNormKey = k => String(k || '').split('#')[0].replace(/=[swh][0-9]+[^/]*$/, '').split('?')[0];
          const gKeys = el => {
            const raw = [el.currentSrc, el.src, el.getAttribute('src'), el.poster, el.getAttribute('poster')]
              .concat(Array.from(el.querySelectorAll ? el.querySelectorAll('source') : []).map(x => x.src || x.getAttribute('src')))
              .filter(k => k && !String(k).startsWith('data:'));
            const out = [];
            raw.forEach(k => { out.push(String(k)); const n = gNormKey(k); if (n && n !== k) out.push(n); });
            return out;
          };
          // Tile aset unggahan (referensi) menampilkan NAMA FILE (mis. "motion-ab12.mp4",
          // "images (3).jpeg"); tile hasil generate menampilkan prompt. Media di tile
          // bernama file tidak pernah dihitung sebagai hasil.
          const gFileRe = /\.(mp4|m4v|mov|3gp|3g2|avi|webm|mkv|mpe?g|png|jpe?g|webp|gif|heic|heif)$/i;
          const gIsUploadTile = el => {
            if (!window.__flowgenRefNames) {
              try { window.__flowgenRefNames = JSON.parse(localStorage.getItem('flowgen:refNames') || '[]'); } catch (e) { window.__flowgenRefNames = []; }
            }
            const names = (window.__flowgenRefNames || []).map(gNorm).filter(Boolean);
            let n = el.parentElement;
            for (let d = 0; n && d < 7; d++, n = n.parentElement) {
              if (n === document.body) break;
              const big = Array.from(n.querySelectorAll('img,video')).filter(m => {
                const r = m.getBoundingClientRect(); return r.width >= 64 && r.height >= 64;
              });
              if (big.length > 1 && !big.every(m => m === el || el.contains(m) || m.contains(el))) break;
              const isFile = t => !!t && t.length <= 120 && (names.includes(t) || (gFileRe.test(t) && t.split(' ').length <= 6));
              const leaves = Array.from(n.querySelectorAll('*')).filter(x => x.children.length === 0)
                .map(x => gNorm(x.textContent)).filter(Boolean);
              const lbl = gNorm((n.getAttribute && (n.getAttribute('aria-label') || n.getAttribute('title'))) || '');
              const hasFile = leaves.some(isFile) || isFile(lbl);
              // Tile hasil memuat teks prompt panjang — bukan tile unggahan walau
              // mungkin menyebut nama file referensi.
              const hasPromptText = leaves.some(t => t.length > 40 && !isFile(t));
              if (hasFile) return !hasPromptText;
            }
            return false;
          };
          const gMedia = () => Array.from(document.querySelectorAll('img,video')).filter(el => {
            if (!gVisible(el) || gInComposer(el)) return false;
            const r = el.getBoundingClientRect();
            if (r.width < 64 || r.height < 64) return false;
            const k = gKey(el).toLowerCase();
            return !!k && !k.startsWith('data:') && !/logo|avatar|icon|favicon|emoji/.test(k);
          });
          const gProgSel = 'mat-progress-spinner,mat-spinner,mat-progress-bar,[role="progressbar"],[aria-busy="true"]';
          const gProgCount = () => Array.from(document.querySelectorAll(gProgSel))
            .filter(el => gVisible(el) && !gInComposer(el)).length;
          // Penanda kegagalan: tombol "Coba lagi"/"Try again" ATAU kartu hasil
          // gagal (ikon warning + judul "Failed"/"Gagal", mis. kartu video
          // "Our policies prevent editing…" yang hanya punya ikon refresh).
          window.__fgFailureMarkers = function() {
            const out = [];
            document.querySelectorAll('button,[role="button"]').forEach(e => {
              if (!gVisible(e)) return;
              const l = gNorm(e.innerText || e.textContent), a = gNorm(e.getAttribute('aria-label'));
              if (l === 'coba lagi' || l === 'try again' || a === 'coba lagi' || a === 'try again') out.push(e);
            });
            document.querySelectorAll('mat-icon,.mat-icon,.google-symbols').forEach(i => {
              if (!gVisible(i) || gInComposer(i)) return;
              const t = gNorm(i.textContent);
              if (t !== 'warning' && t !== 'error' && t !== 'error_outline') return;
              let card = i.parentElement, hit = null;
              for (let d = 0; card && d < 7; d++, card = card.parentElement) {
                if (card === document.body) break;
                const txt = gNorm(card.innerText || card.textContent);
                if (txt.length > 900) break;
                const failWord = /(^| )(failed|gagal)( |$)/.test(gNorm(card.innerText || ''))
                  || Array.from(card.querySelectorAll('*')).some(e => /^(failed|gagal|generation failed|gagal dibuat)$/.test(gNorm(e.textContent)));
                if (failWord && txt.length > 12) { hit = card; break; }
              }
              if (!hit) return;
              if (out.some(o => hit.contains(o) || o.contains(hit))) return;
              out.push(hit);
            });
            return out;
          };
          // Teks kartu gagal terbaru (untuk alasan yang ditampilkan ke pengguna).
          window.__fgFailureText = function() {
            const m = window.__fgFailureMarkers();
            const last = m[m.length - 1];
            if (!last) return '';
            const card = last.tagName === 'BUTTON' ? (last.closest('[class*="tile"],[class*="card"],article,[role="listitem"]') || last.parentElement) : last;
            return ((card && (card.innerText || card.textContent)) || '').replace(/\s+/g, ' ').trim().slice(0, 300);
          };
          const gRetryCount = () => window.__fgFailureMarkers().length;
          // Pesan penolakan kebijakan Flow (kartu "Failed — Our policies prevent…").
          const gPolicyRe = /(our policies prevent|policies prevent|might violate our policies|kebijakan kami (tidak|melarang)|melanggar kebijakan)/ig;
          const gBodyText = () => ((document.body && (document.body.innerText || document.body.textContent)) || '').replace(/\s+/g, ' ');
          window.__fgPolicyCount = function() { return (gBodyText().match(gPolicyRe) || []).length; };
          window.__fgPolicyText = function() {
            const body = gBodyText(); gPolicyRe.lastIndex = 0;
            let m, last = -1;
            while ((m = gPolicyRe.exec(body))) last = m.index;
            gPolicyRe.lastIndex = 0;
            return last < 0 ? '' : body.slice(last, last + 280).trim();
          };
          window.__fgGenSnapshot = function() {
            window.__flowgenPolicyBaseline = window.__fgPolicyCount();
            const keys = [];
            Array.from(document.querySelectorAll('img,video')).forEach(el => {
              const ks = gKeys(el);
              ks.forEach(k => keys.push(k));
              // Media tanpa sumber saat Generate (video lazy) ditandai: sumbernya nanti
              // terisi tapi tetap media LAMA (mis. tile video referensi).
              if (!ks.length) { try { el.setAttribute('data-fg-base', 'empty'); } catch (e) {} }
            });
            window.__flowgenBaselineMedia = keys;
            window.__flowgenBaselineProgress = gProgCount();
            window.__flowgenRetryBaselineAtSubmit = gRetryCount();
            window.__flowgenGenerateAt = Date.now();
            try {
              localStorage.setItem('flowgen:baselineMedia', JSON.stringify(keys.slice(-1500)));
              localStorage.setItem('flowgen:baselineMeta', JSON.stringify({
                p: window.__flowgenBaselineProgress, r: window.__flowgenRetryBaselineAtSubmit, t: window.__flowgenGenerateAt,
                pc: window.__flowgenPolicyBaseline
              }));
            } catch (e) {}
          };
          // Snapshot "sebelum Generate" ketika Generate ternyata sudah terjadi (mis.
          // ditekan manual oleh pengguna): media di tile hasil baru TIDAK masuk baseline
          // sehingga inspeksi hasil tetap menghitung & mengunduhnya.
          window.__fgGenSnapshotExcept = function(roots) {
            window.__fgGenSnapshot();
            const drop = new Set();
            (roots || []).forEach(r => {
              try {
                Array.from(r.querySelectorAll('img,video')).forEach(el => {
                  gKeys(el).forEach(k => drop.add(k));
                  el.removeAttribute('data-fg-base');
                });
              } catch (e) {}
            });
            const keys = (window.__flowgenBaselineMedia || []).filter(k => !drop.has(k));
            window.__flowgenBaselineMedia = keys;
            window.__flowgenGenerateAt = Date.now() - 60000;
            try {
              localStorage.setItem('flowgen:baselineMedia', JSON.stringify(keys.slice(-1500)));
              localStorage.setItem('flowgen:baselineMeta', JSON.stringify({
                p: window.__flowgenBaselineProgress, r: window.__flowgenRetryBaselineAtSubmit, t: window.__flowgenGenerateAt,
                pc: window.__flowgenPolicyBaseline
              }));
            } catch (e) {}
            return drop.size;
          };
          // What is happening after Generate? running / new results / failures.
          window.__fgGenState = function(expected) {
            if (!window.__flowgenBaselineMedia) {
              try {
                window.__flowgenBaselineMedia = JSON.parse(localStorage.getItem('flowgen:baselineMedia') || '[]');
                const m = JSON.parse(localStorage.getItem('flowgen:baselineMeta') || '{}');
                window.__flowgenBaselineProgress = m.p || 0;
                window.__flowgenRetryBaselineAtSubmit = m.r || 0;
                window.__flowgenGenerateAt = m.t || Date.now();
                window.__flowgenPolicyBaseline = m.pc || 0;
              } catch (e) { window.__flowgenBaselineMedia = []; }
            }
            const base = new Set(window.__flowgenBaselineMedia || []);
            const fresh = gMedia().filter(el =>
              el.getAttribute('data-fg-base') !== 'empty' && !gKeys(el).some(k => base.has(k)) && !gIsUploadTile(el));
            const ready = fresh.filter(el => el.tagName === 'VIDEO'
              ? (el.readyState >= 2 || !!el.poster)
              : (el.complete && (el.naturalWidth > 0 || el.naturalWidth === undefined)));
            const pcts = Array.from(document.querySelectorAll('body *')).filter(el =>
              el.children.length === 0 && !gInComposer(el) && /^[0-9]{1,3} ?%$/.test(gNorm(el.textContent)) && gVisible(el)
            ).map(el => parseInt(gNorm(el.textContent), 10));
            const prog = gProgCount();
            const failNew = Math.max(0, gRetryCount() - (window.__flowgenRetryBaselineAtSubmit || 0));
            const running = prog > (window.__flowgenBaselineProgress || 0) || pcts.length > 0;
            const editor = document.querySelector('[role="textbox"][contenteditable="true"]');
            const gen = document.querySelector('[data-flowgen-tap="tombol Generate"]');
            return {
              running: running, progress: pcts.length ? Math.max.apply(null, pcts) : -1,
              spinners: Math.max(0, prog - (window.__flowgenBaselineProgress || 0)),
              fresh: fresh.length, ready: ready.length, failNew: failNew, expected: expected || 1,
              readyEls: ready,
              promptCleared: !!editor && !gNorm(editor.innerText || editor.textContent),
              genDisabled: !!gen && (gen.disabled || gen.getAttribute('aria-disabled') === 'true'),
              sinceSubmit: Math.round((Date.now() - (window.__flowgenGenerateAt || Date.now())) / 1000),
              failText: failNew > 0 ? window.__fgFailureText() : '',
              policyText: window.__fgPolicyCount() > (window.__flowgenPolicyBaseline || 0) ? window.__fgPolicyText() : ''
            };
          };
        })();
    """.trimIndent() + "\n"
    private var automationStarted = false
    private var flowReadyMonitorRunning = false
    private var taskOverlayFrame: FrameLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FlowSlotProcessState.browserActivities += 1
        // Block screenshots/recording of the embedded Google session.
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            showUnsupportedVersion()
            return
        }
        // Android permits setting the suffix only once per process. Each account slot
        // has its own manifest process, but the Activity can be recreated in that same
        // process after finishing or recovering from a WebView renderer failure.
        ensureDataDirectorySuffix()
        if (intent.getBooleanExtra(EXTRA_CLEAR_SESSION, false)) {
            clearAccountSession()
            return
        }
        val taskJson = intent.getStringExtra(EXTRA_TASK_JSON).orEmpty()
        val task = runCatching { JSONObject(taskJson) }.getOrNull()
        taskPrompt = task?.optString("prompt").orEmpty()
        taskType = task?.optString("type", "IMAGE") ?: "IMAGE"
        taskBulkId = task?.optString("bulkId").orEmpty()
        taskSkill = task?.optString("skill").orEmpty()
        taskModel = task?.optString("model").orEmpty()
        taskMotion = task?.optBoolean("motion", false) ?: false
        if (taskType.equals("VIDEO", true)) {
            // Canonicalise supported spelling only. Old queued tasks must NOT
            // silently change model/cost; History migration happens in the form.
            FlowVideoParams.supportedModel(taskModel, taskMotion)?.let { taskModel = it }
        }
        taskRatio = task?.optString("ratio").orEmpty()
        taskStrictRatio = task?.optBoolean("strictRatio", false) ?: false
        strictRatioRetries = 0
        taskDuration = task?.optString("duration").orEmpty()
        taskVideoMode = task?.optString("videoMode").orEmpty()
        taskResolution = task?.optString("resolution").orEmpty()
        taskMotionAudio = task?.optString("motionAudio").orEmpty()
        taskMotionSafePrompt = task?.optString("motionSafePrompt").orEmpty()
        motionSafeRetried = false
        framesSettingsDone = false
        taskReferenceUris = task?.optJSONArray("references")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotBlank() }?.let(Uri::parse)
            }
        }.orEmpty()
        taskReferenceNames = task?.optJSONArray("referenceNames")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).takeIf { it.isNotBlank() }
            }
        }.orEmpty()
        // Video (mp4/mov/…) dirujuk sebagai @videoN, foto sebagai @imageN —
        // penanda lama "@image2" untuk video ke-2 dipetakan ke "@video1".
        if (taskReferenceNames.isNotEmpty()) {
            val kinds = taskReferenceNames.indices.map { i ->
                FlowReferenceTags.isVideo(this, taskReferenceUris.getOrNull(i), taskReferenceNames[i])
            }
            taskVideoReferenceCount = kinds.count { it }
            taskPrompt = FlowReferenceTags.normalizePrompt(taskPrompt, kinds)
        }
        appUserId = intent.getStringExtra(EXTRA_APP_USER_ID).orEmpty()
        appAccessToken = intent.getStringExtra(EXTRA_APP_ACCESS_TOKEN).orEmpty()
        batchIndex = intent.getIntExtra(EXTRA_BATCH_INDEX, -1)
        headless = intent.getBooleanExtra(EXTRA_HEADLESS, false)
        signinOnly = intent.getBooleanExtra(EXTRA_SIGNIN_ONLY, false)
        taskId = task?.optString("taskId").orEmpty().ifBlank { taskJson.hashCode().toString() }
        taskOutputCount = (task?.optInt("output", 1) ?: 1).coerceAtLeast(1)
        pendingBatches.clear()
        if (batchIndex >= 0) {
            task?.optJSONArray("queue")?.let { q ->
                for (i in 0 until q.length()) {
                    val o = q.optJSONObject(i) ?: continue
                    val idx = o.optInt("index", -1)
                    if (idx >= 0) pendingBatches.add(idx to o.optInt("output", 1).coerceAtLeast(1))
                }
            }
        }
        retryLogKey = "retry_${accountSlot}_${taskId}"
        val taskPrefs = getSharedPreferences("flowgen_generation_tasks", Context.MODE_PRIVATE)
        historyRowId = taskPrefs.getString("history_row_${taskId}", "").orEmpty()
        historyCreationReady = historyRowId.isNotBlank()
        historyCreationStarted = historyCreationReady
        generationSubmitted = taskPrefs.getBoolean("submitted_${taskId}", false)
        submittedExactModelVerified = generationSubmitted && taskPrefs.getBoolean("exact_model_${taskId}", false)
        referenceFlowModelUsed = generationSubmitted && taskPrefs.getBoolean("reference_model_${taskId}", false)
        referenceFlowQuotedCredits = if (referenceFlowModelUsed) taskPrefs.getInt("reference_credits_${taskId}", -1) else -1
        // Older reference-approved records could only submit the requested 10s.
        // This is history evidence only, never a restored consent token/duration.
        referenceFlowDuration = if (referenceFlowModelUsed) taskPrefs.getInt("reference_duration_${taskId}", taskDuration.toIntOrNull() ?: -1) else -1
        historyFinalized = taskPrefs.getBoolean("finalized_${taskId}", false)
        runCatching {
            val savedPaths = JSONArray(taskPrefs.getString("storage_paths_${taskId}", "[]"))
            for (index in 0 until savedPaths.length()) uploadedResultPaths.add(savedPaths.optString(index))
            val savedUrls = JSONArray(taskPrefs.getString("result_urls_${taskId}", "[]"))
            for (index in 0 until savedUrls.length()) uploadedResultUrls.add(savedUrls.optString(index))
            downloadedResultCount.set(uploadedResultUrls.size)
        }
        capturedResultCount.set(downloadedResultCount.get())
        resultIndexSeq.set(downloadedResultCount.get())
        val retryPrefs = getSharedPreferences("flowgen_retry_log", Context.MODE_PRIVATE)
        // Keep the attempt count when Android recreates this Activity or the WebView.
        // A fresh task receives a new taskId from the Generate screen.
        retryCount = retryPrefs.getInt(retryLogKey, 0)
        buildBrowserUi(intent.getStringExtra(EXTRA_EMAIL).orEmpty())
        configureWebView()
        registerCancelReceiver()
        // Tambah akun Google: mail masuk (kode/link) tampil di atas layar tanpa keluar dari login.
        if (signinOnly) com.flowgen.ai.mail.MailBanner.attach(this) { url -> webView.loadUrl(url) }
        if (taskPrompt.isNotBlank() && batchIndex < 0 && !historyFinalized) {
            setTaskStatus("Menyiapkan sesi Google Flow", if (headless) "Generate berjalan di balik layar…" else "Membuka Google Flow…")
        }
        if (signinOnly) {
            // Mode penambahan akun: langsung ke kartu login Google (accounts.google.com),
            // bukan halaman depan flow.google.com. Tambah continue=flow.google.com agar
            // setelah login sukses redirect balik tertangkap di shouldOverrideUrlLoading
            // dan activity langsung diselesaikan tanpa menampilkan halaman Flow.
            onSignInPage = false
            signinFinishing = false
            CookieManager.getInstance().removeAllCookies {
                if (!isFinishing && !isDestroyed) {
                    webView.loadUrl(GOOGLE_SIGNIN_URL)
                }
            }
        } else {
            webView.loadUrl(FLOW_URL)
        }
        // Loop periodik update email/credit setiap 5 detik (dijeda saat generate
        // atau sign-in-only). Berjalan latar belakang, tidak mengganggu otomatisasi.
        startCreditEmailUpdateLoop()
    }

    /**
     * Update email/credit Google Flow secara berkala setiap 5 detik. Klik avatar
     * untuk membuka panel akun, baca credit+email, lalu tutup panel agar tidak
     * menghalangi. Dijeda (tidak klik avatar) selama proses generate atau
     * sign-in-only, karena panel akun akan menghalangi download/otomatisasi.
     */
    private fun startCreditEmailUpdateLoop() {
        if (creditEmailUpdateRunning) return
        creditEmailUpdateRunning = true
        fun tick() {
            if (!creditEmailUpdateRunning || isFinishing || isDestroyed || !::webView.isInitialized) {
                creditEmailUpdateRunning = false
                return
            }
            // Jeda saat generate / sign-in-only: jangan klik avatar.
            if (taskPrompt.isNotBlank() || signinOnly || googleSignInStarted) {
                handler.postDelayed({ tick() }, 5000L)
                return
            }
            updateCreditEmailOnce { handler.postDelayed({ tick() }, 5000L) }
        }
        tick()
    }

    /** Satu siklus: buka panel akun -> baca credit+email -> tutup panel. */
    private fun updateCreditEmailOnce(onDone: () -> Unit) {
        val openScript = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '0';
              const panelOpen = Array.from(document.querySelectorAll('[role="dialog"],[aria-label]'))
                .some(el => {
                  const r = el.getBoundingClientRect();
                  const al = (el.getAttribute('aria-label') || '').toLowerCase();
                  return r.width > 0 && r.height > 0 && /account settings|account/.test(al);
                });
              if (panelOpen) return '1';
              const avatar = document.querySelector(
                'img.user-avatar, img[class*="user-avatar"], [class*="user-avatar"] img, ' +
                '[class*="account-avatar"] img, img[class*="avatar"]'
              );
              if (avatar) {
                const clickable = avatar.closest('button,[role="button"],[aria-label],a') || avatar.parentElement;
                if (clickable) { try { clickable.click(); return '1'; } catch (e) {} }
              }
              return '0';
            })();
        """.trimIndent()
        webView.evaluateJavascript(openScript) { raw ->
            val ok = raw?.trim('"')?.trim() == "1"
            if (!ok) { onDone(); return@evaluateJavascript }
            // The panel needs time to render: read repeatedly (credit retries
            // itself), then close it.
            handler.postDelayed({
                scrapeMenuCredit()
                scrapeMenuEmail()
                handler.postDelayed({ scrapeMenuEmail() }, 1200L)
                handler.postDelayed({ closeAccountPanel(); onDone() }, 3200L)
            }, 900L)
        }
    }

    /** Tutup panel akun agar tidak menghalangi tampilan/otomatisasi. */
    private fun closeAccountPanel() {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        val script = """
            (function() {
              const btns = Array.from(document.querySelectorAll('button,[role="button"],[aria-label]'));
              for (const el of btns) {
                const al = (el.getAttribute('aria-label') || '').toLowerCase();
                if (/close account panel|tutup panel akun|close panel|close account/.test(al)) {
                  try { el.click(); return '1'; } catch (e) {}
                }
              }
              const panel = document.querySelector(
                '[aria-label="Account settings"], .flow-account-panel, [class*="account-panel"], [class*="account-panel-overlay"]'
              );
              if (panel) {
                const btn = panel.querySelector('button[aria-label*="close" i], .close-btn, button');
                if (btn) { try { btn.click(); return '1'; } catch (e) {} }
              }
              return '0';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { }
    }

    private fun ensureDataDirectorySuffix() {
        // Shared with the background account-sync service of the same slot process.
        FlowWebViewDataDir.ensure(accountSlot)
    }

    private fun showUnsupportedVersion() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            setBackgroundColor(browserBgColor)
        }
        root.addView(TextView(this).apply {
            text = "Isolasi sesi browser membutuhkan Android 9 atau lebih baru. Perangkat ini belum mendukung pemisahan data WebView per akun."
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "KEMBALI"
            setTextColor(accent)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(24, 28, 24, 16)
            setOnClickListener { finish() }
        })
        setContentView(root)
    }

    private fun buildBrowserUi(email: String) {
        // Account onboarding displays Google Flow. During Generate, keep the
        // WebView attached and running underneath an opaque FLOWGEN task screen.
        // This hides Google's UI without navigating away from the active project.
        val automationMode = taskPrompt.isNotBlank()
        val background = browserBgColor
        if (headless) {
            // Berjalan di balik layar: window transparan, tidak fokus, tidak bisa
            // disentuh, dan tanpa peredupan — layar FLOWGEN di bawahnya tetap
            // terlihat dan dapat dipakai seperti biasa selama generate berjalan.
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            )
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Nothing of the Google session is displayed in this mode.
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.setBackgroundDrawable(ColorDrawable(background))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(if (headless) Color.TRANSPARENT else background)
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            isIndeterminate = true
        }
        // Keep the actual Google Flow page visible and interactive for the
        // entire Generate task, starting from the initial page load.
        webView = WebView(this).apply {
            alpha = 1f
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        root.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(progress, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 4, Gravity.TOP
        ))
        if (automationMode) {
            if (headless) {
                // Bulk flow berjalan di balik layar: WebView tetap menjalankan
                // otomatisasi tetapi disembunyikan dari pengguna (alpha 0, tidak
                // bisa disentuh, tanpa panel). Pengguna hanya melihat layar
                // FLOWGEN Studio yang menunjukkan progress di luar activity ini.
                // Alpha nyaris 0 (bukan 0): view ber-alpha 0 tidak digambar sehingga
                // Chromium dapat menahan frame/animasi halaman Flow.
                webView.alpha = HEADLESS_ALPHA
                webView.isClickable = false
                webView.isFocusable = false
                webView.isFocusableInTouchMode = false
                webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                val overlay = FrameLayout(this).apply {
                    // The overlay hosts only FLOWGEN's monitoring panel. A full-screen
                    // opaque background hid the already-loaded Google Flow WebView,
                    // making the project appear as a blank black page.
                    setBackgroundColor(Color.TRANSPARENT)
                    isClickable = true
                    isFocusable = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                buildTaskPanel(intent.getStringExtra(EXTRA_TASK_JSON), email)?.let { panel ->
                    overlay.addView(panel, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP
                    ).apply {
                        leftMargin = 12
                        rightMargin = 12
                        topMargin = 8
                    })
                }
                taskOverlayFrame = overlay
                root.addView(overlay, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            }
        }
        browserRoot = root
        inspectEmail = email
        setContentView(root)
    }

    private fun buildTaskPanel(taskJson: String?, email: String): View? {
        if (taskJson.isNullOrBlank()) return null
        val task = runCatching { JSONObject(taskJson) }.getOrNull() ?: return null
        val type = task.optString("type", "IMAGE")
        val model = task.optString("model", "Google Flow")
        val ratio = task.optString("ratio", "—")
        val output = task.optInt("output", 1)
        val refs = task.optJSONArray("references")?.length() ?: 0
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 7, 10, 7)
            setBackgroundColor(Color.argb(232, 23, 23, 28))
            elevation = 12f
        }
        panel.addView(TextView(this).apply {
            text = "FLOWGEN • GENERATE OTOMATIS"
            setTextColor(accent)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
        })
        panel.addView(TextView(this).apply {
            text = "$type • $model • $ratio • $output output"
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 5, 0, 4)
        })
        panel.addView(TextView(this).apply {
            text = "Akun: " + email.ifBlank { "Akun " + (accountSlot + 1) } + " • Referensi: $refs file"
            setTextColor(muted)
            textSize = 10f
            setPadding(0, 0, 0, 10)
        })
        panel.addView(TextView(this).apply {
            text = "INSPEKSI UPLOAD / SALIN STRUKTUR HALAMAN"
            setTextColor(Color.WHITE)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.argb(255, 65, 35, 42))
            setOnClickListener { inspectFlowUploadDom() }
        })
        taskResumeUploadView = TextView(this).apply {
            text = "SAYA SUDAH MENYETUJUI — LANJUTKAN UPLOAD"
            setTextColor(Color.WHITE)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.argb(255, 35, 92, 58))
            visibility = View.GONE
            setOnClickListener {
                visibility = View.GONE
                // Unlock the upload-click latch but keep __flowgenRefsFed so files
                // already handed to Chromium are not re-sent mid-upload.
                webView.evaluateJavascript(
                    "window.__flowgenPromptUploadOptionClicked = false;" +
                        "window.__flowgenAddBtnJsTapped = false;" +
                        "window.__flowgenUploadOptionJsTapped = false;" +
                        "window.__flowgenAssetNativeTried = false;" +
                        "window.__flowgenUploadMediaClicked = false;" +
                        "window.__flowgenReferencePickerOpened = false;" +
                        "window.__flowgenMaterialMenuOpened = false;" +
                        "window.__flowgenInsertTaps = 0;window.__flowgenAddTaps = 0;" +
                        "window.__flowgenInsertLastTap = 0;window.__flowgenBlurred = false;'RESET';",
                    null
                )
                insertPolls = 0
                uploadFlowReferences(0)
            }
        }
        panel.addView(taskResumeUploadView)
        taskProgressView = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        panel.addView(taskProgressView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 4
        ))
        taskStatusView = TextView(this).apply {
            text = "Menyiapkan sesi Google Flow…"
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 10, 0, 3)
        }
        panel.addView(taskStatusView)
        taskDetailView = TextView(this).apply {
            text = "FLOWGEN sedang menjalankan tugas di balik layar. Jangan tutup aplikasi."
            setTextColor(muted)
            textSize = 10f
        }
        panel.addView(taskDetailView)
        taskInspectView = TextView(this).apply {
            text = "🔍 Inspeksi: menunggu tindakan pertama…"
            setTextColor(Color.rgb(140, 200, 255))
            textSize = 9f
            setPadding(0, 6, 0, 0)
        }
        panel.addView(taskInspectView)
        taskCloseView = TextView(this).apply {
            text = "KEMBALI KE GENERATE"
            setTextColor(accent)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 2)
            visibility = View.GONE
            setOnClickListener { setResult(RESULT_OK); finish() }
        }
        panel.addView(taskCloseView)
        taskCancelView = TextView(this).apply {
            text = "BATALKAN TUGAS"
            setTextColor(Color.rgb(255, 119, 125))
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 2)
            visibility = View.VISIBLE
            setOnClickListener { cancelActiveTask() }
        }
        panel.addView(taskCancelView)
        return panel
    }

    /**
     * Shows the latest inspect-before-act result live on the panel, e.g.
     * "🔍 ✓ tombol + prompt — button.add-menu-trigger @ (43,751) OK".
     */
    private fun startInspectTicker() {
        if (inspectTickerRunning) return
        inspectTickerRunning = true
        fun tick() {
            if (!inspectTickerRunning || isFinishing || isDestroyed || !::webView.isInitialized) {
                inspectTickerRunning = false
                return
            }
            webView.evaluateJavascript(
                "(function(){var r=window.__flowgenLastInspect;if(!r)return '';" +
                    "return (r.ok?'✓ ':'… ')+r.label+' — '+r.desc+' @ ('+r.x+','+r.y+') '+r.reason;})()"
            ) { raw ->
                val text = runCatching {
                    (org.json.JSONTokener("[" + raw + "]").nextValue() as JSONArray).optString(0)
                }.getOrDefault("")
                if (text.isNotBlank() && text != "null") {
                    lastInspectText = text
                    taskInspectView?.text = "🔍 " + text
                }
            }
            handler.postDelayed({ tick() }, 300L)
        }
        tick()
    }

    private var bulkReported = false

    /**
     * Laporkan hasil batch Bulk Flow langsung ke proses utama lewat broadcast.
     * Activity result saja tidak cukup untuk paralel: Android menahan hasil
     * sampai layar FLOWGEN kembali "resumed", yaitu baru setelah SEMUA browser
     * akun lain selesai — sehingga batch berikutnya di akun yang sudah selesai
     * ikut menunggu. Broadcast diterima seketika sehingga tiap akun langsung
     * lanjut ke batch berikutnya tanpa menunggu akun lain.
     */
    private fun reportBulkResult(success: Boolean) {
        if (batchIndex < 0 || bulkReported) return
        bulkReported = true
        runCatching {
            sendBroadcast(
                Intent(ACTION_BULK_RESULT).setPackage(packageName)
                    .putExtra(EXTRA_BATCH_INDEX, batchIndex)
                    .putExtra(EXTRA_BULK_SLOT, accountSlot)
                    .putExtra(EXTRA_BULK_SUCCESS, success)
                    .putStringArrayListExtra(EXTRA_RESULT_URLS, ArrayList(uploadedResultUrls.toList()))
            )
        }
    }

    /** Bundle hasil batch untuk dikembalikan ke controller BulkFlow. */
    private fun bulkResultIntent(success: Boolean): Intent {
        reportBulkResult(success)
        val data = Intent()
            .putExtra(EXTRA_BATCH_INDEX, batchIndex)
            .putStringArrayListExtra(
                EXTRA_RESULT_URLS,
                ArrayList(uploadedResultUrls.toList())
            )
        return data
    }

    /** Batch antrean yang tidak sempat dikerjakan (browser ditutup) dilaporkan gagal. */
    private fun reportRemainingBatchesFailed() {
        if (pendingBatches.isEmpty()) return
        val rest = pendingBatches.toList()
        pendingBatches.clear()
        rest.forEach { (index, _) ->
            runCatching {
                sendBroadcast(
                    Intent(ACTION_BULK_RESULT).setPackage(packageName)
                        .putExtra(EXTRA_BATCH_INDEX, index)
                        .putExtra(EXTRA_BULK_SLOT, accountSlot)
                        .putExtra(EXTRA_BULK_SUCCESS, false)
                        .putStringArrayListExtra(EXTRA_RESULT_URLS, ArrayList())
                )
            }
        }
    }

    /**
     * Bulk Flow: setelah satu batch selesai (berhasil/gagal), kerjakan batch
     * berikutnya milik akun ini di browser yang SAMA — proses, activity, WebView,
     * dan sesi login tetap hangat. Hanya halaman Flow yang dimuat ulang untuk
     * project baru, sama seperti alur satu batch. false = tidak ada batch lagi.
     */
    private fun advanceToNextBatch(): Boolean {
        if (batchIndex < 0 || pendingBatches.isEmpty() || isFinishing || isDestroyed || !::webView.isInitialized) return false
        val (nextIndex, nextOutput) = pendingBatches.removeAt(0)
        batchGeneration += 1
        // Hentikan semua loop/timer batch lama (monitor, inspeksi, timer akhir).
        handler.removeCallbacksAndMessages(null)
        batchIndex = nextIndex
        taskOutputCount = nextOutput.coerceAtLeast(1)
        taskId = UUID.randomUUID().toString()
        retryLogKey = "retry_${accountSlot}_${taskId}"
        retryCount = 0
        historyRowId = ""
        historyCreationStarted = false
        historyCreationReady = false
        generationSubmitted = false
        submittedExactModelVerified = false
        framesSettingsDone = false
        motionSettingsPrepared = false
        referenceFlowModelUsed = false
        referenceFlowQuotedCredits = -1
        referenceFlowDuration = -1
        referenceConsentInterrupted = false
        clearReferenceConsent()
        historyFinalized = false
        historyFinalizeInProgress = false
        completionMonitorRunning = false
        failureMonitorRunning = false
        flowReadyMonitorRunning = false
        automationStarted = false
        inspectTickerRunning = false
        creditEmailUpdateRunning = false
        taskReferencesDelivered = false
        lastReferenceFeedAt = 0L
        allowReferenceRefeed = false
        refeedOnlyIndices = emptySet()
        uploadProjectAttempts = 1
        settingsRecheckCount = 0
        referenceReinserts = 0
        settingsNote = ""
        insertPolls = 0
        promptReloadAttempted = false
        onboardingManualWaits = 0
        awaitingManualAction = false
        consentManualWaits = 0
        consentPolls = 0
        assetPageBacks = 0
        rendererRecoveryAttempted = false
        bulkReported = false
        terminalHandled = false
        lastStatusTitle = ""
        resultDownloadFailures.set(0)
        downloadedResultCount.set(0)
        activeResultDownloads.set(0)
        capturedResultCount.set(0)
        transfersInProgress.set(0)
        resultIndexSeq.set(0)
        downloadedFlowUrls.clear()
        uploadedResultPaths.clear()
        uploadedResultUrls.clear()
        synchronized(blobTransferLock) {
            runCatching { blobTransferStream?.close() }
            runCatching { blobTransferFile?.delete() }
            blobTransferStream = null
            blobTransferFile = null
            blobTransferName = ""
            blobTransferMime = ""
            blobTransferSourceUrl = ""
        }
        // Simpan batch aktif ke intent agar activity yang dibuat ulang Android
        // melanjutkan batch ini (bukan mengulang dari batch pertama).
        runCatching {
            val json = JSONObject(intent.getStringExtra(EXTRA_TASK_JSON).orEmpty())
                .put("taskId", taskId)
                .put("output", taskOutputCount)
                .put("queue", JSONArray().apply {
                    pendingBatches.forEach { (i, o) -> put(JSONObject().put("index", i).put("output", o)) }
                })
            intent.putExtra(EXTRA_TASK_JSON, json.toString())
            intent.putExtra(EXTRA_BATCH_INDEX, batchIndex)
        }
        setTaskStatus(
            "Lanjut batch #${batchIndex + 1}",
            "Browser akun tetap terbuka — membuka project baru untuk $taskOutputCount hasil berikutnya…"
        )
        webView.loadUrl(FLOW_URL)
        return true
    }

    /** Stop every monitor, mark the history row cancelled, and leave the task screen. */
    private fun cancelActiveTask() {
        if (isFinishing || isDestroyed) return
        completionMonitorRunning = false
        failureMonitorRunning = false
        flowReadyMonitorRunning = false
        automationStarted = false
        Thread({
            runCatching {
                if (historyRowId.isNotBlank() && appAccessToken.isNotBlank()) {
                    patchGenerationHistory(JSONObject().put("status", "cancelled"))
                }
            }
        }, "FlowGen-History-Cancel").start()
        setResult(RESULT_CANCELED, bulkResultIntent(false))
        finish()
    }

    /**
     * Headless (di balik layar): hide = true → WebView tak terlihat, window tidak
     * menerima sentuhan. hide = false → tampilkan halaman Flow sementara untuk
     * tindakan yang wajib dilakukan pengguna (login Google / onboarding /
     * persetujuan yang tidak bisa diklik otomatis).
     */
    private fun setHeadlessHidden(hide: Boolean) {
        if (!headless) return
        // Saat Owner/Admin sedang menginspeksi, halaman Flow tetap terlihat.
        if (hide && inspectMode) return
        runOnUiThread {
            if (isFinishing || isDestroyed || !::webView.isInitialized) return@runOnUiThread
            val lp = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (hide) {
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                window.addFlags(lp)
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                webView.alpha = HEADLESS_ALPHA
                webView.isClickable = false
                webView.isFocusable = false
                webView.isFocusableInTouchMode = false
                webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            } else {
                window.clearFlags(lp)
                // Saat inspeksi, screenshot diizinkan agar posisi stuck bisa dilaporkan.
                if (inspectMode) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                window.setBackgroundDrawable(ColorDrawable(browserBgColor))
                webView.alpha = 1f
                webView.isClickable = true
                webView.isFocusable = true
                webView.isFocusableInTouchMode = true
                webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            }
        }
    }

    private fun revealGoogleFlowPage() {
        if (headless) { setHeadlessHidden(true); return }
        runOnUiThread {
            // Keep the Google Flow WebView alive and focused behind the FLOWGEN
            // task surface. Only expose it for an interactive Google sign-in.
            window.setBackgroundDrawable(ColorDrawable(browserBgColor))
            webView.alpha = 1f
            webView.isClickable = false
            webView.isFocusable = false
            webView.isFocusableInTouchMode = false
            webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            taskOverlayFrame?.visibility = View.VISIBLE
            taskOverlayFrame?.isClickable = true
        }
    }

    /**
     * Make the Flow WebView touchable for a required manual action (onboarding
     * consent, image-usage agreement, Google sign-in). Touches pass through the
     * transparent overlay everywhere except on the FLOWGEN panel itself.
     */
    private fun revealFlowForManualTouch(required: Boolean = false) {
        if (headless) {
            // Di balik layar halaman Flow hanya ditampilkan bila pengguna memang
            // harus menyentuhnya; selain itu tetap tersembunyi.
            setHeadlessHidden(!required)
            return
        }
        runOnUiThread {
            if (isFinishing || isDestroyed || !::webView.isInitialized) return@runOnUiThread
            window.setBackgroundDrawable(ColorDrawable(browserBgColor))
            webView.alpha = 1f
            webView.isClickable = true
            webView.isFocusable = true
            webView.isFocusableInTouchMode = true
            webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            taskOverlayFrame?.visibility = View.VISIBLE
            taskOverlayFrame?.isClickable = false
        }
    }

    private fun logStep(where: String, entry: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " [" + where + "] " + entry.take(260)
        synchronized(statusLog) {
            val last = statusLog.lastOrNull()
            if (last != null && last.substringAfter(' ') == line.substringAfter(' ')) return
            statusLog.addLast(line)
            while (statusLog.size > 60) statusLog.removeFirst()
        }
    }

    private fun setTaskStatus(title: String, detail: String, running: Boolean = true) {
        logStep("status", "$title — $detail")
        if (title != curStatusTitle) curStatusChangedAt = System.currentTimeMillis()
        curStatusTitle = title
        curStatusDetail = detail
        reportTaskStatus(title, detail, running)
        runOnUiThread {
            taskStatusView?.text = title
            taskDetailView?.text = detail
            taskProgressView?.visibility = if (running) View.VISIBLE else View.GONE
            taskCloseView?.visibility = if (running) View.GONE else View.VISIBLE
            taskCancelView?.visibility = if (running) View.VISIBLE else View.GONE
        }
    }

    private var statusSeq = 0
    private var lastStatusWriteAt = 0L
    private var lastStatusTitle = ""
    private var terminalHandled = false

    /**
     * Status tugas untuk layar Generate (proses utama) + penanganan akhir tugas
     * di balik layar: tugas yang berhenti (running = false) tanpa dilanjutkan
     * dalam 8 dtk dianggap gagal final → notifikasi lalu activity ditutup, agar
     * tidak ada browser tersembunyi yang tertinggal.
     */
    private fun reportTaskStatus(title: String, detail: String, running: Boolean) {
        if (taskPrompt.isBlank()) return
        statusSeq += 1
        val now = System.currentTimeMillis()
        val success = title == "GENERATE BERHASIL" || historyFinalized
        if (title != lastStatusTitle || !running || now - lastStatusWriteAt > 2_000L) {
            lastStatusTitle = title
            lastStatusWriteAt = now
            if (batchIndex < 0) {
                FlowGenerateStatusStore.write(
                    this, taskId, accountSlot, title, detail,
                    state = when { success -> "success"; running -> "running"; else -> "stopped" },
                    headless = headless, results = uploadedResultUrls.size
                )
            } else {
                // Bulk Flow: info proses per akun untuk blok loading Bulk Flow.
                FlowGenerateStatusStore.writeBulk(
                    this, taskBulkId, accountSlot, batchIndex, title, detail,
                    running = running && !success, results = uploadedResultUrls.size
                )
            }
        }
        if (running || success || terminalHandled) return
        val seq = statusSeq
        handler.postDelayed({
            if (seq != statusSeq || terminalHandled || historyFinalized || isFinishing || isDestroyed) return@postDelayed
            terminalHandled = true
            if (batchIndex < 0) {
                FlowGenerateStatusStore.write(this, taskId, accountSlot, title, detail, "failed", headless, uploadedResultUrls.size)
                Toast.makeText(applicationContext, "Generate gagal: $title", Toast.LENGTH_LONG).show()
            }
            if (headless) {
                setResult(RESULT_CANCELED, bulkResultIntent(false))
                if (!advanceToNextBatch()) finish()
            }
        }, 8_000L)
    }

    private val cancelReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val wanted = intent?.getStringExtra(FlowGenerateStatusStore.EXTRA_TASK_ID).orEmpty()
            val wantedBulk = intent?.getStringExtra(FlowGenerateStatusStore.EXTRA_BULK_ID).orEmpty()
            if (wantedBulk.isNotBlank()) {
                // Pembatalan Bulk Flow: hanya batch milik tugas bulk tersebut.
                if (wantedBulk != taskBulkId) return
            } else if (wanted.isNotBlank() && wanted != taskId) return
            if (taskPrompt.isBlank() || isFinishing || isDestroyed) return
            terminalHandled = true
            if (batchIndex < 0) {
                FlowGenerateStatusStore.write(this@GoogleFlowBrowserActivity, taskId, accountSlot,
                    "Generate dibatalkan", "Dibatalkan dari halaman Generate.", "cancelled", headless, uploadedResultUrls.size)
            }
            cancelActiveTask()
        }
    }
    private var cancelReceiverRegistered = false

    private fun registerCancelReceiver() {
        if (cancelReceiverRegistered || taskPrompt.isBlank()) return
        val filter = android.content.IntentFilter(FlowGenerateStatusStore.ACTION_CANCEL)
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                this, cancelReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            cancelReceiverRegistered = true
        }
        if (batchIndex >= 0 && headless && !inspectReceiverRegistered) {
            runCatching {
                androidx.core.content.ContextCompat.registerReceiver(
                    this, inspectReceiver, android.content.IntentFilter(ACTION_BULK_INSPECT),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
                )
                inspectReceiverRegistered = true
            }
        }
    }

    /** Perintah buka/tutup inspeksi dari blok loading Bulk Flow (proses utama). */
    private val inspectReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null || batchIndex < 0 || !headless) return
            if (intent.getIntExtra(EXTRA_BULK_SLOT, -1) != accountSlot) return
            if (intent.getBooleanExtra(EXTRA_INSPECT_SHOW, true)) showBulkInspect() else hideBulkInspect()
        }
    }

    private fun dpx(v: Int) = (v * resources.displayMetrics.density).toInt()

    /**
     * Tampilkan browser akun ini (yang biasanya tersembunyi) beserta panel
     * inspeksi: tahap saat ini, lama tahap tidak berubah, URL, target klik
     * terakhir, dan log langkah otomatisasi — untuk melihat di mana proses stuck.
     */
    private fun showBulkInspect() {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        inspectMode = true
        setHeadlessHidden(false)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        ensureInspectPanel()
        inspectPanel?.visibility = View.VISIBLE
        inspectPanel?.bringToFront()
        // Bawa browser akun ini ke paling depan (di atas browser akun lain).
        runCatching {
            startActivity(Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
        logStep("inspect", "Inspeksi dibuka oleh Owner/Admin")
        updateInspectPanel()
        startInspectPanelTicker()
    }

    private fun hideBulkInspect() {
        if (!inspectMode) return
        inspectMode = false
        inspectPanel?.visibility = View.GONE
        logStep("inspect", "Inspeksi ditutup")
        // Login Google yang masih menunggu tetap ditampilkan; selain itu sembunyikan lagi.
        setHeadlessHidden(!onSignInPage)
    }

    private fun inspectButton(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(color)
        textSize = 9f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dpx(7), dpx(4), dpx(7), dpx(4))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpx(6).toFloat()
            setColor(Color.argb(255, 38, 38, 46))
            setStroke(dpx(1), Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
        }
        setOnClickListener { onClick() }
    }

    private fun ensureInspectPanel() {
        if (inspectPanel != null) return
        val root = browserRoot ?: return
        val green = Color.rgb(57, 255, 136)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpx(9), dpx(7), dpx(9), dpx(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dpx(12).toFloat()
                setColor(Color.argb(238, 16, 16, 21))
                setStroke(dpx(1), Color.argb(150, 57, 255, 136))
            }
            elevation = 24f
            isClickable = true
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "🔍 INSPEKSI • Akun ${accountSlot + 1}" + (if (inspectEmail.isNotBlank()) " • $inspectEmail" else "")
            setTextColor(green)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val gap = { v: View -> header.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dpx(5) }) }
        inspectCollapseView = inspectButton("KECILKAN", Color.WHITE) {
            inspectCollapsed = !inspectCollapsed
            inspectBody?.visibility = if (inspectCollapsed) View.GONE else View.VISIBLE
            inspectCollapseView?.text = if (inspectCollapsed) "BESARKAN" else "KECILKAN"
        }
        gap(inspectCollapseView!!)
        gap(inspectButton("SALIN LOG", Color.rgb(140, 200, 255)) { copyInspectReport() })
        gap(inspectButton("TUTUP", Color.rgb(255, 119, 125)) { hideBulkInspect() })
        panel.addView(header)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        inspectTitleView = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; setTypeface(null, Typeface.BOLD)
            setPadding(0, dpx(5), 0, 0)
        }
        inspectDetailView = TextView(this).apply { setTextColor(muted); textSize = 10f }
        inspectStallView = TextView(this).apply {
            textSize = 10f; setTypeface(null, Typeface.BOLD); setPadding(0, dpx(3), 0, 0)
        }
        inspectUrlView = TextView(this).apply {
            setTextColor(muted); textSize = 9f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        inspectTargetView = TextView(this).apply {
            setTextColor(Color.rgb(140, 200, 255)); textSize = 9f; maxLines = 2
        }
        inspectLogView = TextView(this).apply {
            setTextColor(Color.rgb(200, 200, 208)); textSize = 9f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        inspectLogScroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.argb(255, 10, 10, 14))
            setPadding(dpx(5), dpx(4), dpx(5), dpx(4))
            addView(inspectLogView)
        }
        body.addView(inspectTitleView)
        body.addView(inspectDetailView)
        body.addView(inspectStallView)
        body.addView(inspectUrlView)
        body.addView(inspectTargetView)
        body.addView(TextView(this).apply {
            text = "LOG LANGKAH (terbaru di bawah)"
            setTextColor(green); textSize = 8f; setTypeface(null, Typeface.BOLD)
            setPadding(0, dpx(5), 0, dpx(2))
        })
        body.addView(inspectLogScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpx(150)))
        inspectBody = body
        panel.addView(body)
        inspectPanel = panel
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply {
            leftMargin = dpx(8); rightMargin = dpx(8); bottomMargin = dpx(28)
        })
    }

    private fun startInspectPanelTicker() {
        if (inspectPanelTicking) return
        inspectPanelTicking = true
        fun tick() {
            if (!inspectMode || isFinishing || isDestroyed) {
                inspectPanelTicking = false
                return
            }
            updateInspectPanel()
            handler.postDelayed({ tick() }, 700L)
        }
        handler.postDelayed({ tick() }, 700L)
    }

    private fun inspectStallSeconds(): Long =
        if (curStatusChangedAt <= 0L) 0L else (System.currentTimeMillis() - curStatusChangedAt) / 1000L

    private var lastInspectLogText = ""

    private fun updateInspectPanel() {
        if (inspectPanel == null) return
        inspectTitleView?.text = curStatusTitle.ifBlank { "Menyiapkan…" }
        inspectDetailView?.text = curStatusDetail
        val stall = inspectStallSeconds()
        inspectStallView?.text = "⏱ Tahap ini belum berubah ${stall} dtk • Batch #${batchIndex + 1}" +
            " • antrean ${pendingBatches.size} • hasil ${uploadedResultUrls.size}/$taskOutputCount"
        inspectStallView?.setTextColor(
            when {
                stall < 30 -> Color.rgb(57, 255, 136)
                stall < 90 -> Color.rgb(255, 200, 70)
                else -> Color.rgb(255, 80, 90)
            }
        )
        inspectUrlView?.text = "URL: " + (if (::webView.isInitialized) webView.url.orEmpty() else "")
        inspectTargetView?.text = "Target klik terakhir: " + lastInspectText.ifBlank { "—" }
        val logText = synchronized(statusLog) { statusLog.toList().takeLast(30).joinToString("\n") }
        if (logText != lastInspectLogText) {
            lastInspectLogText = logText
            inspectLogView?.text = logText
            inspectLogScroll?.post { inspectLogScroll?.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** Salin laporan inspeksi lengkap ke clipboard agar mudah dikirim. */
    private fun copyInspectReport() {
        val report = buildString {
            append("FLOWGEN ").append(BuildConfig.VERSION_NAME).append(" — Inspeksi Bulk Flow\n")
            append("Akun ").append(accountSlot + 1).append(": ").append(inspectEmail).append('\n')
            append("Bulk ").append(taskBulkId).append(" • Batch #").append(batchIndex + 1)
                .append(" • antrean ").append(pendingBatches.size)
                .append(" • hasil ").append(uploadedResultUrls.size).append('/').append(taskOutputCount).append('\n')
            append("Model ").append(taskModel).append(" • ").append(taskType).append(" • ").append(taskRatio).append('\n')
            append("Tahap: ").append(curStatusTitle).append(" — ").append(curStatusDetail).append('\n')
            append("Tahap belum berubah: ").append(inspectStallSeconds()).append(" dtk\n")
            append("URL: ").append(if (::webView.isInitialized) webView.url.orEmpty() else "").append('\n')
            append("Target klik terakhir: ").append(lastInspectText).append("\n\nLOG:\n")
            synchronized(statusLog) { statusLog.forEach { append(it).append('\n') } }
        }
        runCatching {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("FLOWGEN inspeksi", report))
            Toast.makeText(this, "Log inspeksi disalin", Toast.LENGTH_SHORT).show()
        }
    }

    private fun validateVideoTaskModel(): Boolean {
        if (!taskType.equals("VIDEO", true) || FlowVideoParams.supportedModel(taskModel, taskMotion) != null) return true
        val explanation = if (FlowVideoParams.isRetiredModel(taskModel)) "Omni 1.1 Flash sudah tidak tersedia."
            else "Model video \"$taskModel\" tidak didukung untuk tugas ini."
        setTaskStatus("Model video perlu dipilih ulang", "$explanation Kembali ke Generate, pilih ${FlowVideoParams.DEFAULT_MODEL}, dan periksa parameter/credit. Generate tidak dikirim dan model tidak diganti diam-diam.", false)
        return false
    }

    private fun startTaskAutomation() {
        if (automationStarted || taskPrompt.isBlank() || isFinishing || isDestroyed) return
        if (!generationSubmitted && !validateVideoTaskModel()) return
        if (!historyCreationReady) {
            if (!historyCreationStarted) createGenerationHistory()
            return
        }
        automationStarted = true
        startInspectTicker()
        setTaskStatus("Menghubungkan ke Google Flow", "Memeriksa project, panel Agent, dan mode Toggle…")
        runPromptAutomation(taskPrompt, 0)
    }

    /**
     * A WebView navigation callback does not mean Google's single-page app is ready.
     * Wait for a real Flow UI landmark before starting DOM automation.
     */
    private fun waitForFlowReady(attempt: Int) {
        if (isFinishing || isDestroyed || !::webView.isInitialized || taskPrompt.isBlank()) return
        if (flowReadyMonitorRunning && attempt == 0) return
        flowReadyMonitorRunning = true
        setTaskStatus(
            "Memuat Google Flow",
            "Menunggu aplikasi Flow selesai dirender dan memeriksa elemen halaman…"
        )
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return 'NOT_FLOW';
              if (document.readyState !== 'complete') return 'WAIT';
              const visible = el => {
                if (!el) return false;
                const r = el.getBoundingClientRect(), s = getComputedStyle(el);
                return r.width > 0 && r.height > 0 && s.display !== 'none'
                  && s.visibility !== 'hidden' && Number(s.opacity || 1) > 0;
              };
              const bodyText = (document.body?.innerText || '').trim();
              if (!bodyText || bodyText.length < 20) return 'WAIT';
              const controls = Array.from(document.querySelectorAll(
                'button,[role="button"],a,[role="textbox"],input'
              )).filter(visible);
              if (!controls.length) return 'WAIT';
              const path = location.pathname || '/';
              if (path.startsWith('/project/')) {
                const hasPrompt = !!document.querySelector(
                  '[role="textbox"][aria-label="Apa yang ingin Anda buat?"],'
                  + '[role="textbox"][aria-label="What do you want to create?"],'
                  + '[role="textbox"][aria-label="Apa yang ingin Anda ubah?"],'
                  + '[role="textbox"][contenteditable="true"]'
                );
                const hasOnboarding = controls.some(el =>
                  /lanjutkan|berikutnya|get started|mulai/i.test(
                    (el.innerText || el.textContent || el.getAttribute('aria-label') || '').trim()
                  )
                );
                return hasPrompt || hasOnboarding ? 'READY' : 'WAIT';
              }
              const hasCreateProject = controls.some(el =>
                /buat project|project baru|new project|create project/i.test(
                  (el.innerText || el.textContent || el.getAttribute('aria-label') || '').trim()
                )
              );
              return hasCreateProject || bodyText.length > 100 ? 'READY' : 'WAIT';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            when (raw?.trim('"')) {
                "READY" -> {
                    flowReadyMonitorRunning = false
                    setTaskStatus("Google Flow siap", "Antarmuka Flow terdeteksi. Memulai pemeriksaan project dan konfigurasi tugas…")
                    if (signinOnly) {
                        // Mode penambahan akun: baca credit + email dari panel akun Flow,
                        // lalu selesaikan activity (credit hanya ada di panel akun flow.google.com).
                        updateCreditEmailOnce {
                            handler.postDelayed({
                                if (!isFinishing && !isDestroyed) {
                                    setResult(RESULT_OK)
                                    finish()
                                }
                            }, 600L)
                        }
                        return@evaluateJavascript
                    }
                    // Jangan klik avatar selama proses generate — panel akun yang
                    // menampilkan email/credit akan menghalangi download. Klik
                    // avatar + inspeksi email/credit hanya untuk update berkala
                    // (setiap 5 detik) saat bukan generate, lihat loop periodik.
                    if (taskPrompt.isBlank()) {
                        readAndStoreFlowEmail()
                        readAndStoreFlowCredit()
                    }
                    if (historyFinalized) {
                        setTaskStatus("TUGAS SELESAI", "Status tugas sudah tersimpan di riwayat FLOWGEN.", false)
                    } else if (generationSubmitted) {
                        monitorGenerationCompletion()
                    } else if (!googleSignInStarted) {
                        startTaskAutomation()
                    }
                }
                "NOT_FLOW" -> {
                    flowReadyMonitorRunning = false
                    automationStarted = false
                    if (signinOnly) {
                        setResult(RESULT_OK)
                        finish()
                        return@evaluateJavascript
                    }
                    setTaskStatus("Google Flow tidak terbuka", "WebView sedang berada di luar flow.google.com. Otomatisasi dihentikan agar tidak berjalan pada halaman yang salah.", false)
                }
                else -> {
                    if (attempt < 40) {
                        handler.postDelayed({ waitForFlowReady(attempt + 1) }, 750L)
                    } else {
                        flowReadyMonitorRunning = false
                        automationStarted = false
                        if (signinOnly) {
                            setResult(RESULT_OK)
                            finish()
                            return@evaluateJavascript
                        }
                        setTaskStatus(
                            "Google Flow gagal dimuat",
                            "Dalam 30 detik, elemen utama Google Flow belum terdeteksi. Periksa koneksi atau login akun; FLOWGEN menghentikan otomatisasi dan tidak mengirim Generate.",
                            false
                        )
                    }
                }
            }
        }
    }

    /**
     * Baca credit (kuota) Google Flow dari sesi WebView saat halaman READY
     * (akun sudah login), lalu simpan per slot akun. Credit ini diambil dari
     * tampilan Google Flow itu sendiri — bukan dari credit buatan FLOWGEN.
     *
     * Credit Google Flow ditampilkan di bawah informasi profil, yaitu di menu
     * akun yang dibuka dari avatar/profile pojok kanan atas — bukan di halaman
     * utama. Jadi: coba baca dari halaman saat ini; jika tidak ada, klik
     * avatar pojok kanan atas lalu baca credit dari menu yang terbuka.
     */
    private fun readAndStoreFlowCredit() {
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '';
              const norm = s => (s || '').replace(/\s+/g, ' ').trim();
              const visible = el => {
                if (!el) return false;
                const r = el.getBoundingClientRect(), st = getComputedStyle(el);
                return r.width > 0 && r.height > 0 && st.display !== 'none'
                  && st.visibility !== 'hidden' && Number(st.opacity || 1) > 0;
              };
              const collect = () => {
                const out = [];
                const push = t => { const v = norm(t); if (v && v.length < 200 && !out.includes(v)) out.push(v); };
                Array.from(document.querySelectorAll('body *')).forEach(el => {
                  if (!visible(el)) return;
                  if (el.children.length === 0) push(el.textContent);
                  push(el.getAttribute('aria-label'));
                  push(el.getAttribute('title'));
                });
                return out;
              };
              const candidates = collect();
              const re1 = /\d[\d,]*\s*(credit|credits|google flow credit)/i;
              const re2 = /(remaining|sisa|tersisa)\s*[:.]?\s*\d/i;
              const re3 = /credit|kuota|quota|sisa|terbatas|balance|limit|usage/i;
              for (const t of candidates) { if (re1.test(t)) return t; }
              for (const t of candidates) { if (re2.test(t)) return t; }
              for (const t of candidates) { if (re3.test(t) && /[0-9]/.test(t)) return t; }
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val credit = raw?.trim('"')?.trim().orEmpty()
            if (credit.isNotEmpty()) {
                runCatching { GoogleFlowAccountStore.updateCredit(this@GoogleFlowBrowserActivity, accountSlot, credit) }
                return@evaluateJavascript
            }
            // Credit biasanya di menu akun: klik avatar pojok kanan atas, lalu baca.
            openProfileMenuAndScrapeCredit()
        }
    }

    /** Klik avatar/profile pojok kanan atas untuk membuka menu akun Google Flow. */
    private fun openProfileMenuAndScrapeCredit() {
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '0';
              // Jika panel akun sudah terbuka, tidak perlu klik lagi.
              const panelOpen = Array.from(document.querySelectorAll('[role="dialog"],[aria-label]'))
                .some(el => {
                  const r = el.getBoundingClientRect();
                  const al = (el.getAttribute('aria-label') || '').toLowerCase();
                  return r.width > 0 && r.height > 0 && /account settings|account/.test(al);
                });
              if (panelOpen) return '1';
              // Pemicu menu akun adalah avatar image (class user-avatar). Klik
              // ancestor terdekat yang bisa diklik agar panel akun terbuka.
              const avatar = document.querySelector(
                'img.user-avatar, img[class*="user-avatar"], [class*="user-avatar"] img, ' +
                '[class*="account-avatar"] img, img[class*="avatar"]'
              );
              if (avatar) {
                const clickable = avatar.closest('button,[role="button"],[aria-label],a') || avatar.parentElement;
                if (clickable) { try { clickable.click(); return '1'; } catch (e) {} }
              }
              // Fallback: elemen pojok kanan atas dengan label account/profile.
              const W = window.innerWidth;
              const cands = Array.from(document.querySelectorAll(
                'button,[role="button"],[aria-label],a,div,span,img'
              )).filter(el => {
                const r = el.getBoundingClientRect();
                return r.width > 0 && r.height > 0 && r.top < 150 && r.right > W - 150 && r.bottom > 0;
              });
              let target = null;
              for (const el of cands) {
                const al = (el.getAttribute('aria-label') || '').toLowerCase();
                if (/account|profile|google account|avatar/.test(al)) { target = el; break; }
              }
              if (!target) {
                for (const el of cands) {
                  if (el.querySelector('img') || el.tagName === 'IMG') { target = el; break; }
                }
              }
              if (!target) {
                for (const el of cands) {
                  const t = (el.textContent || '').trim();
                  if (t && t.length <= 3 && /^[A-Za-z0-9]$/.test(t)) { target = el; break; }
                }
              }
              if (!target) return '0';
              try { target.click(); } catch (e) { return '0'; }
              return '1';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val clicked = raw?.trim('"')?.trim() == "1"
            if (clicked) {
                handler.postDelayed({
                    scrapeMenuCredit()
                    scrapeMenuEmail()
                }, 1100L)
            }
        }
    }

    /** Baca email dari menu akun yang sudah terbuka (user-email / user-name area). */
    private fun scrapeMenuEmail() {
        if (isFinishing || isDestroyed) return
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '';
              const norm = s => (s || '').replace(/\s+/g, ' ').trim();
              const re = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
              const cc = document.querySelector('.user-email, [class*="user-email"], .user-details');
              if (cc) { const m = norm(cc.textContent).match(re); if (m) return m[0]; }
              // Fallback: email dari atribut/teks elemen terlihat di panel.
              const attrs = ['aria-label', 'title', 'data-email', 'data-email-address'];
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                const r = el.getBoundingClientRect();
                if (r.width === 0 || r.height === 0) continue;
                for (const a of attrs) {
                  const m = norm(el.getAttribute(a)).match(re);
                  if (m && !/example\.com|support\.google/i.test(m[0])) return m[0];
                }
              }
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                const r = el.getBoundingClientRect();
                if (r.width === 0 || r.height === 0 || el.children.length > 0) continue;
                const m = norm(el.textContent).match(re);
                if (m && !/example\.com|support\.google/i.test(m[0])) return m[0];
              }
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val email = raw?.trim('"')?.trim().orEmpty()
            if (email.isNotEmpty()) {
                runCatching { GoogleFlowAccountStore.updateEmail(this@GoogleFlowBrowserActivity, accountSlot, email) }
            }
        }
    }

    /** Baca credit dari menu akun yang sudah terbuka (dengan retry jika belum muncul). */
    private fun scrapeMenuCredit(attempt: Int = 0) {
        if (isFinishing || isDestroyed) return
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '';
              const norm = s => (s || '').replace(/\s+/g, ' ').trim();
              const visible = el => {
                if (!el) return false;
                const r = el.getBoundingClientRect(), st = getComputedStyle(el);
                return r.width > 0 && r.height > 0 && st.display !== 'none'
                  && st.visibility !== 'hidden' && Number(st.opacity || 1) > 0;
              };
              // 1) Langsung dari span.credits-count di panel akun.
              const cc = document.querySelector('.credits-count, [class*="credits-count"]');
              if (cc) { const v = norm(cc.textContent); if (v && /[0-9]/.test(v)) return v; }
              // 2) credits-row dengan aria-label "Credits display".
              const cr = document.querySelector('[aria-label="Credits display"], .credits-row, [class*="credits-row"]');
              if (cr) { const v = norm(cr.textContent); if (v && /[0-9]/.test(v) && /credit/i.test(v)) return v; }
              // 3) Scrape umum elemen terlihat.
              const out = [];
              const push = t => { const v = norm(t); if (v && v.length < 200 && !out.includes(v)) out.push(v); };
              Array.from(document.querySelectorAll('body *')).forEach(el => {
                if (!visible(el)) return;
                if (el.children.length === 0) push(el.textContent);
                push(el.getAttribute('aria-label'));
                push(el.getAttribute('title'));
              });
              const re1 = /\d[\d,]*\s*(credit|credits|google flow credit)/i;
              const re2 = /(remaining|sisa|tersisa)\s*[:.]?\s*\d/i;
              const re3 = /credit|kuota|quota|sisa|terbatas|balance|limit|usage/i;
              for (const t of out) { if (re1.test(t)) return t; }
              for (const t of out) { if (re2.test(t)) return t; }
              for (const t of out) { if (re3.test(t) && /[0-9]/.test(t)) return t; }
              // Fallback: label credit ada di menu tetapi angka terpisah (leaf "123").
              if (re3.test(out.join(' '))) {
                const numRe = /^[0-9][0-9,]*$/;
                for (const t of out) { if (numRe.test(t)) return t + ' credits'; }
              }
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val credit = raw?.trim('"')?.trim().orEmpty()
            if (credit.isNotEmpty()) {
                runCatching { GoogleFlowAccountStore.updateCredit(this@GoogleFlowBrowserActivity, accountSlot, credit) }
            } else if (attempt < 8) {
                handler.postDelayed({ scrapeMenuCredit(attempt + 1) }, 300L)
            }
        }
    }

    /**
     * Baca email akun Google yang sedang login dari sesi WebView saat halaman
     * READY, lalu simpan per slot akun (jika belum tersimpan). Email diambil dari
     * atribut (aria-label/title/data-*) dan teks elemen flow.google.com yang
     * memuat pola email Google — sumbernya Google Flow itu sendiri.
     */
    private fun readAndStoreFlowEmail() {
        val script = """
            (function() {
              if (location.hostname !== 'flow.google.com') return '';
              const norm = s => (s || '').replace(/\s+/g, ' ').trim();
              const visible = el => {
                if (!el) return false;
                const r = el.getBoundingClientRect(), st = getComputedStyle(el);
                return r.width > 0 && r.height > 0 && st.display !== 'none'
                  && st.visibility !== 'hidden' && Number(st.opacity || 1) > 0;
              };
              const re = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
              // 1) Atribut yang umum menampung email account chip / avatar.
              const attrs = ['aria-label', 'title', 'data-email', 'data-email-address'];
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                if (!visible(el)) continue;
                for (const a of attrs) {
                  const m = norm(el.getAttribute(a)).match(re);
                  if (m) return m[0];
                }
              }
              // 2) Teks elemen leaf yang memuat email (abaikan email statis/placeholder).
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                if (!visible(el) || el.children.length > 0) continue;
                const m = norm(el.textContent).match(re);
                if (m && !/example\.com|support\.google|google\.com\/.*$/i.test(m[0])) return m[0];
              }
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val email = raw?.trim('"')?.trim().orEmpty()
            if (email.isNotEmpty()) {
                runCatching { GoogleFlowAccountStore.updateEmail(this@GoogleFlowBrowserActivity, accountSlot, email) }
            }
        }
    }

    private fun persistTaskState() {
        val prefs = getSharedPreferences("flowgen_generation_tasks", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("history_row_${taskId}", historyRowId)
            .putBoolean("submitted_${taskId}", generationSubmitted)
            .putBoolean("exact_model_${taskId}", submittedExactModelVerified)
            .putBoolean("reference_model_${taskId}", referenceFlowModelUsed)
            .putInt("reference_credits_${taskId}", referenceFlowQuotedCredits)
            .putInt("reference_duration_${taskId}", referenceFlowDuration)
            .putBoolean("finalized_${taskId}", historyFinalized)
            .putString("storage_paths_${taskId}", JSONArray(uploadedResultPaths.toList()).toString())
            .putString("result_urls_${taskId}", JSONArray(uploadedResultUrls.toList()).toString())
            .apply()
    }

    /** Metadata dasar riwayat; batch Bulk Flow ditautkan ke tugas induknya. */
    private fun historyMetadata(): JSONObject = JSONObject().apply {
        put("requested_model", taskModel)
        put("requested_duration", taskDuration)
        if (generationSubmitted && referenceFlowModelUsed &&
            FlowReferencePolicy.referenceDurationAllowed(taskDuration.toIntOrNull() ?: 0, referenceFlowDuration)) {
            put("provider_duration", referenceFlowDuration)
            put("duration_source", "ingredient_user_approved")
        }
        put("model_selection", when {
            referenceFlowModelUsed -> "flow_reference_user_approved"
            generationSubmitted && submittedExactModelVerified -> "exact_verified"
            generationSubmitted -> "manual_unverified"
            else -> "requested_exact"
        })
        put("model_identity_verified", generationSubmitted && submittedExactModelVerified && !referenceFlowModelUsed)
        put("resolution", taskResolution)
        put("video_mode", taskVideoMode)
        put("motion", taskMotion)
        if (referenceFlowModelUsed && referenceFlowQuotedCredits >= 0) put("provider_quoted_credits", referenceFlowQuotedCredits)
        if (taskSkill.isNotBlank()) put("skill", taskSkill)
        if (taskBulkId.isNotBlank()) {
            put("bulk_parent", taskBulkId)
            put("bulk_index", batchIndex)
        }
    }

    private fun createGenerationHistory() {
        if (historyCreationStarted) return
        historyCreationStarted = true
        setTaskStatus("Mencatat tugas generate", "Menyimpan konfigurasi tugas ke riwayat FLOWGEN sebelum menggunakan Google Flow…")
        Thread({
            try {
                check(appUserId.isNotBlank() && appAccessToken.isNotBlank()) {
                    "Sesi FLOWGEN tidak memiliki user ID atau access token."
                }
                val metadata = historyMetadata()
                    .put("task_id", taskId)
                    .put("provider", "google_flow")
                    .put("model", recordedTaskModel)
                    .put("ratio", taskRatio)
                    .put("output_count", taskOutputCount)
                    .put("duration", recordedTaskDuration)
                    .put("account_slot", accountSlot)
                    .put("reference_count", taskReferenceUris.size)
                    .put("reference_names", JSONArray(taskReferenceNames))
                    // Untuk tombol USE di History: parameter lengkap + URI referensi lokal.
                    .put("references", JSONArray(taskReferenceUris.map { it.toString() }))
                    .put("video_mode", taskVideoMode)
                    .put("resolution", taskResolution)
                    .put("created_at", java.time.Instant.now().toString())
                    .put("expires_at", java.time.Instant.now().plusSeconds(86400).toString())
                val body = JSONObject()
                    .put("user_id", appUserId)
                    .put("generation_type", if (taskType.equals("VIDEO", true)) "video" else "image")
                    .put("prompt", taskPrompt)
                    .put("status", "processing")
                    .put("metadata", metadata)
                val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/generation_history"
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    setRequestProperty("Authorization", "Bearer " + appAccessToken)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "return=representation")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                check(code in 200..299) { "Riwayat Supabase gagal dibuat ($code): " + response.take(240) }
                val row = JSONArray(response).optJSONObject(0)
                historyRowId = row?.optString("id").orEmpty()
                check(historyRowId.isNotBlank()) { "Supabase tidak mengembalikan ID riwayat generate." }
                historyCreationReady = true
                persistTaskState()
                handler.post {
                    if (!isFinishing && !isDestroyed) {
                        setTaskStatus("Tugas tercatat", "Menjalankan otomatisasi Google Flow pada akun terpilih…")
                        startTaskAutomation()
                    }
                }
            } catch (error: Exception) {
                val raw = error.message.orEmpty()
                val friendly = when {
                    raw.contains("row-level security", ignoreCase = true) ||
                        raw.contains("42501") ||
                        raw.contains("403") ->
                        "Langganan tidak aktif atau kedaluwarsa. Server menolak pencatatan generate. Perpanjang langganan di Profile, lalu coba lagi."
                    else -> raw.ifBlank { "Tidak dapat menyimpan riwayat di Supabase. Generate dihentikan." }
                }
                handler.post {
                    if (!isFinishing && !isDestroyed) {
                        setTaskStatus("Gagal mencatat tugas", friendly, false)
                    }
                }
            }
        }, "FlowGen-History-Insert").start()
    }

    /**
     * Capture upload-related Google Flow DOM structure for debugging.
     * Excludes cookies, storage, credentials, prompt text and input values.
     */
    private fun inspectFlowUploadDom() {
        if (!::webView.isInitialized || webView.url.isNullOrBlank()) {
            Toast.makeText(this, "Halaman Google Flow belum siap.", Toast.LENGTH_SHORT).show()
            return
        }
        val statusLogJson = synchronized(statusLog) { JSONArray(statusLog.toList()).toString() }
        val appVersionJson = JSONObject.quote(BuildConfig.VERSION_NAME)
        val appVersionCode = BuildConfig.VERSION_CODE
        val script = """
            (function() {
              const visible = (e) => {
                const r = e.getBoundingClientRect(), s = getComputedStyle(e);
                return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
              };
              const attrs = (e) => ({
                tag: e.tagName.toLowerCase(),
                role: e.getAttribute('role') || '',
                aria: e.getAttribute('aria-label') || '',
                title: e.getAttribute('title') || '',
                testid: e.getAttribute('data-testid') || '',
                type: e.getAttribute('type') || '',
                accept: e.getAttribute('accept') || '',
                multiple: !!e.multiple,
                disabled: !!e.disabled || e.getAttribute('aria-disabled') === 'true',
                className: (typeof e.className === 'string' ? e.className : '').slice(0, 240),
                rect: (() => { const r=e.getBoundingClientRect(); return {x:Math.round(r.x),y:Math.round(r.y),w:Math.round(r.width),h:Math.round(r.height)}; })()
              });
              const all = Array.from(document.querySelectorAll('button,[role="button"],input,[role="dialog"],[role="listbox"],[role="option"],[contenteditable="true"],[role="textbox"],[data-testid]'));
              const controls = all.filter(e => {
                const a = [e.innerText,e.getAttribute('aria-label'),e.getAttribute('title'),e.getAttribute('data-testid'),e.getAttribute('accept')].join(' ').toLowerCase();
                return e.type === 'file' || /upload|media|image|video|attach|reference|referensi|add|tambah|asset|file|prompt|material|unggah|lampir|foto|gambar|video/.test(a) ||
                  ['dialog','listbox','option'].includes(e.getAttribute('role')) ||
                  e.isContentEditable || e.getAttribute('role') === 'textbox';
              }).slice(0,120).map(e => {
                const parent = e.parentElement;
                return {
                  ...attrs(e),
                  text: e.type === 'file' ? '' : (e.innerText || '').replace(/\s+/g,' ').trim().slice(0,160),
                  parent: parent ? {...attrs(parent), text:(parent.innerText || '').replace(/\s+/g,' ').trim().slice(0,220)} : null,
                  outer: e.outerHTML.slice(0,1600)
                };
              });
              const composers = Array.from(document.querySelectorAll('[contenteditable="true"],[role="textbox"],textarea'))
                .filter(visible).slice(0,12).map(e => {
                  let p=e; const ancestors=[];
                  for(let n=0;n<5 && p;n++,p=p.parentElement) {
                    const children=Array.from(p.children).slice(0,16).map(ch => ({
                      ...attrs(ch),
                      text: ch.matches('input,textarea,[contenteditable="true"]') ? '' : (ch.innerText || '').replace(/\s+/g,' ').trim().slice(0,100)
                    }));
                    ancestors.push({...attrs(p), children});
                  }
                  return {editor:attrs(e), ancestors};
                });
              const dialogs = Array.from(document.querySelectorAll('[role="dialog"],[role="listbox"],[role="menu"],[role="option"]'))
                .filter(visible).slice(0,40).map(e => ({
                  ...attrs(e), text:(e.innerText || '').replace(/\s+/g,' ').trim().slice(0,500),
                  childCount:e.children.length, outer:e.outerHTML.slice(0,2200)
                }));
              const fileInputs = Array.from(document.querySelectorAll('input[type="file"]')).map(e => ({
                ...attrs(e), connected: e.isConnected,
                parent: e.parentElement ? attrs(e.parentElement) : null,
                grandparent: e.parentElement?.parentElement ? attrs(e.parentElement.parentElement) : null
              }));
              return JSON.stringify({
                url: location.href.split('?')[0].split('#')[0],
                title: document.title,
                captured_at: new Date().toISOString(),
                appVersion: $appVersionJson, appVersionCode: $appVersionCode,
                viewport: {width:innerWidth,height:innerHeight},
                fileInputs, controls, composers, dialogs,
                inspectLog: (window.__flowgenInspectLog || []).slice(-40),
                statusLog: $statusLogJson,
                modelSelection: window.__flowgenModelDiagnostic || null,
                referenceModelProposal: (() => {
                  const p = window.__fgFlowVideo && window.__fgFlowVideo.proposal();
                  return p ? {requestedModel: p.requestedModel, ratio: p.ratio, resolution: p.resolution,
                    requestedDuration: p.requestedDuration, duration: p.duration, durationSource: p.durationSource,
                    output: p.output, credits: p.credits, modelVerified: p.modelVerified} : null;
                })(),
                referenceSettings: window.__fgFlowVideo && typeof window.__fgFlowVideo.diagnostic === 'function' ? window.__fgFlowVideo.diagnostic() : null,
                settingsState: window.__flowgenSettingsState || null,
                settingsVerified: window.__flowgenTaskSettingsVerified || null,
                settingsNote: window.__flowgenSettingsNote || '',
                flags: {referencesVerified: !!window.__flowgenReferencesVerified, insertPhase: !!window.__flowgenInsertPhase,
                  uploadConfirmed: !!window.__flowgenUploadConfirmed, generateClicked: !!window.__flowgenAutoGenerateClicked,
                  failureWatchArmed: !!window.__flowgenArmFailureWatch},
                bottomControls: Array.from(document.querySelectorAll('.bottom-controls button,.bottom-controls [role="button"]')).slice(0, 12).map(e => ({
                  ...attrs(e), text: (e.innerText || '').replace(/\s+/g,' ').trim().slice(0,80), outer: e.outerHTML.slice(0, 900)
                })),
                promptTopRow: (() => { const t = document.querySelector('.prompt-top-row'); return t ? t.outerHTML.slice(0, 2500) : ''; })(),
                overlay: (() => { const o = document.querySelector('.cdk-overlay-container');
                  return o ? {text: (o.innerText || '').replace(/\s+/g,' ').trim().slice(0, 800), outer: o.outerHTML.slice(0, 5000)} : null; })()
              });
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val result = runCatching {
                val decoded = org.json.JSONTokener("[$raw]").nextValue() as JSONArray
                decoded.optString(0)
            }.getOrDefault(raw.orEmpty())
            if (result.isBlank() || result == "null") {
                Toast.makeText(this, "Inspeksi upload gagal membaca DOM.", Toast.LENGTH_LONG).show()
                return@evaluateJavascript
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("FLOWGEN upload DOM inspection", result))
            Toast.makeText(this, "Inspeksi upload disalin. Tempel hasilnya di chat.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Read only visible UI metadata from the currently loaded Flow page.
     * No form values, cookies, tokens, or account credentials are collected.
     */
    private fun inspectFlowDom() {
        if (!::webView.isInitialized || webView.url.isNullOrBlank()) {
            Toast.makeText(this, "Halaman Google Flow belum siap.", Toast.LENGTH_SHORT).show()
            return
        }
        val script = """
            (function() {
              const visible = (e) => {
                const r = e.getBoundingClientRect();
                const s = getComputedStyle(e);
                return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
              };
              const nodes = Array.from(document.querySelectorAll(
                'button,[role="button"],input,textarea,[contenteditable="true"],[role="combobox"],[role="radio"],[role="tab"]'
              )).filter(visible).slice(0, 160).map((e, i) => {
                const r = e.getBoundingClientRect();
                const svg = e.querySelector('svg');
                const paths = svg ? Array.from(svg.querySelectorAll('path')).slice(0, 4).map(p => p.getAttribute('d') || '').join('|') : '';
                return {
                  i: i,
                  tag: e.tagName.toLowerCase(),
                  role: e.getAttribute('role') || '',
                  text: (e.innerText || e.getAttribute('aria-label') || e.getAttribute('placeholder') || '').trim().slice(0, 120),
                  aria: e.getAttribute('aria-label') || '',
                  title: e.getAttribute('title') || '',
                  placeholder: e.getAttribute('placeholder') || '',
                  testid: e.getAttribute('data-testid') || '',
                  type: e.getAttribute('type') || '',
                  className: (typeof e.className === 'string' ? e.className : '').slice(0, 180),
                  rect: {x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height)},
                  svg: svg ? {aria: svg.getAttribute('aria-label') || '', viewBox: svg.getAttribute('viewBox') || '', paths: paths} : null,
                  parentText: (e.parentElement?.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 220),
                  outer: e.outerHTML.slice(0, 900)
                };
              });
              // Inspect the editor's top chrome independently from the generic
              // control list. Flow may render the confirm/check icon as a custom
              // element or icon-only node without an accessible button label.
              const headerCandidates = Array.from(document.querySelectorAll(
                'header, [role="toolbar"], button, [role="button"], [tabindex], mat-icon, svg, [class*="check"], [class*="done"]'
              )).filter(e => {
                const r = e.getBoundingClientRect(), s = getComputedStyle(e);
                if (r.width <= 0 || r.height <= 0 || s.display === 'none' || s.visibility === 'hidden') return false;
                return r.top < 240 && r.bottom > 0 && r.left < innerWidth && r.right > 0;
              }).slice(0, 180).map((e, i) => {
                const r = e.getBoundingClientRect();
                const icon = e.querySelector?.('mat-icon, svg, [data-mat-icon-type]') || (e.tagName === 'MAT-ICON' || e.tagName === 'SVG' ? e : null);
                const iconText = (icon?.innerText || icon?.textContent || '').trim().slice(0, 80);
                return {
                  i, tag: e.tagName.toLowerCase(),
                  role: e.getAttribute('role') || '',
                  aria: e.getAttribute('aria-label') || e.getAttribute('aria-labelledby') || '',
                  title: e.getAttribute('title') || e.getAttribute('mattooltip') || '',
                  text: (e.innerText || e.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 100),
                  icon: iconText,
                  className: (typeof e.className === 'string' ? e.className : '').slice(0, 200),
                  rect: {x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height)},
                  outer: e.outerHTML.slice(0, 1400)
                };
              });
              const failurePattern = /gagal|failed|failure|error|coba lagi|try again|retry|something went wrong|tidak dapat|tidak bisa|quota|limit|policy|safety|blocked|unsupported|unavailable|timeout/i;
              const messages = Array.from(document.querySelectorAll(
                '[role="alert"],[role="status"],[aria-live],[data-testid],div,span,p'
              )).filter(visible).map(e => {
                const text = (e.innerText || e.textContent || '').replace(/\s+/g, ' ').trim();
                if (!text || text.length < 3 || text.length > 500 || !failurePattern.test(text)) return null;
                if (e.closest('input,textarea,[contenteditable="true"],[role="textbox"]')) return null;
                return { tag: e.tagName.toLowerCase(), role: e.getAttribute('role') || '',
                  aria: e.getAttribute('aria-label') || '', testid: e.getAttribute('data-testid') || '',
                  text: text.slice(0, 350) };
              }).filter(Boolean);
              const uniqueMessages = Array.from(new Map(messages.map(m => [m.text, m])).values()).slice(0, 30);
              return JSON.stringify({
                url: location.href.split('?')[0].split('#')[0],
                title: document.title,
                elements: nodes,
                headerCandidates: headerCandidates,
                onboarding: Array.from(document.querySelectorAll('button,[role="button"],body *')).filter(e => {
                  if (!visible(e)) return false;
                  const t = (e.innerText || e.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                  return (t === 'get started' || t === 'view all changelogs' ||
                    t === 'mulai' || t === 'lihat semua log perubahan') && e.children.length < 8;
                }).slice(0, 12).map(e => {
                  let p = e;
                  const ancestors = [];
                  for (let n = 0; n < 5 && p; n++, p = p.parentElement) {
                    const r = p.getBoundingClientRect();
                    ancestors.push({
                      tag: p.tagName.toLowerCase(),
                      className: (typeof p.className === 'string' ? p.className : '').slice(0, 220),
                      text: (p.innerText || p.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 700),
                      rect: {x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height)},
                      outer: p.outerHTML.slice(0, 6500)
                    });
                  }
                  return {
                    tag: e.tagName.toLowerCase(),
                    text: (e.innerText || e.textContent || '').trim().slice(0, 180),
                    className: (typeof e.className === 'string' ? e.className : '').slice(0, 180),
                    disabled: !!e.disabled || e.getAttribute('aria-disabled') === 'true',
                    ancestors: ancestors
                  };
                }),
                messages: uniqueMessages
              });
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val result = runCatching {
                JSONArray().let { wrapper ->
                    val decoded = org.json.JSONTokener("[$raw]").nextValue() as JSONArray
                    decoded.optString(0)
                }
            }.getOrDefault(raw.orEmpty())
            if (result.isBlank() || result == "null") {
                Toast.makeText(this, "Struktur UI belum dapat dibaca. Muat ulang halaman.", Toast.LENGTH_LONG).show()
                return@evaluateJavascript
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("FLOWGEN UI inspection", result))
            Toast.makeText(this, "Struktur UI disalin. Tempel hasilnya di chat untuk pemetaan otomatisasi.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Insert the prepared prompt into the observed Google Flow editor.
     * After insertion, the task pipeline uploads references, applies settings,
     * validates the editor state, and submits Generate automatically.
     */
    private fun fillFlowPrompt(prompt: String) {
        if (!::webView.isInitialized || webView.url.isNullOrBlank()) {
            Toast.makeText(this, "Google Flow belum siap.", Toast.LENGTH_SHORT).show()
            return
        }
        if (prompt.isBlank()) {
            Toast.makeText(this, "Prompt masih kosong.", Toast.LENGTH_SHORT).show()
            return
        }
        promptReloadAttempted = false
        setTaskStatus("Menyiapkan project Google Flow", "Mencari project baru dan editor prompt…")
        runPromptAutomation(prompt, 0)
    }

    private var promptReloadAttempted = false
    private var onboardingManualWaits = 0
    private var awaitingManualAction = false
    private var consentManualWaits = 0
    /** Poll inspeksi kartu persetujuan upload (terpisah dari batas attempt upload). */
    private var consentPolls = 0
    /** Berapa kali FLOWGEN keluar dari halaman detail aset (/edit/) di tugas ini. */
    private var assetPageBacks = 0
    /** Project ke-berapa yang dipakai untuk upload referensi (3x upload gagal → project baru). */
    private var uploadProjectAttempts = 1

    /**
     * Upload referensi gagal 3x di project ini → buka project baru dan ulangi dari
     * awal (prompt + upload semua file). Riwayat generate tetap sama.
     */
    private fun restartInNewProject(why: String) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        uploadProjectAttempts += 1
        framesSettingsDone = false
        motionSettingsPrepared = false
        clearReferenceConsent()
        // Hentikan semua poll project lama agar tidak berjalan di halaman baru.
        handler.removeCallbacksAndMessages(null)
        inspectPanelTicking = false
        taskReferencesDelivered = false
        lastReferenceFeedAt = 0L
        allowReferenceRefeed = false
        refeedOnlyIndices = emptySet()
        settingsRecheckCount = 0
        referenceReinserts = 0
        settingsNote = ""
        insertPolls = 0
        promptReloadAttempted = false
        onboardingManualWaits = 0
        consentPolls = 0
        assetPageBacks = 0
        failureMonitorRunning = false
        flowReadyMonitorRunning = false
        automationStarted = false
        inspectTickerRunning = false
        logStep("upload", "NEW_PROJECT|$uploadProjectAttempts|$why")
        setTaskStatus(
            "Membuka project baru ($uploadProjectAttempts/$MAX_UPLOAD_PROJECTS)",
            "Upload gagal 3x di project sebelumnya ($why). Membuka project baru dan mengunggah ulang referensi dari awal…"
        )
        if (inspectMode) startInspectPanelTicker()
        webView.loadUrl(FLOW_URL)
    }

    /** Poll from Android because Flow navigation may replace the JavaScript context. */
    /**
     * State machine persiapan generate. Setiap step yang perlu **klip** suatu
     * kontrol menggunakan pola seragam: inspeksi kontinu sampai target step
     * terlihat (poll berulang), baru klik. Step-step yang bukan klip (onboarding
     * gulir, memasukkan prompt) juga menginspeksi terus sampai kondisi terpenuhi.
     *
     * Urutan step:
     *   0: pra-check (tutup blok penghalang)
     *   1: home  -> klip "Project baru"           -> step 2
     *   2: /project/ -> onboarding (gulir/manual) -> step 3
     *   3: /project/ -> tutup panel Agent          -> step 4
     *   4: /project/ -> saklar Agent OFF           -> step 5
     *   5: /project/ -> inspeksi editor -> masukkan prompt -> continueTaskAfterPrompt
     */
    private fun runPromptAutomation(prompt: String, attempt: Int, step: Int = 0) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        val safePrompt = JSONObject.quote(prompt)
        val stepJson = step.toString()
        val script = """
            (function() {
              const value = $safePrompt;
              const step = $stepJson;
              const normalize = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
              const path = location.pathname || '/';
              if (location.hostname !== 'flow.google.com') return 'NOT_FLOW';
              // Pra-check: jika ada blok penghalang dengan close (×), klik close dan inspeksi lagi.
              if (window.__fgCloseBlockingOverlays && window.__fgCloseBlockingOverlays() === 'CLOSED')
                return 'OVERLAY_CLOSED';
              const visible = el => {
                const r = el.getBoundingClientRect(), st = getComputedStyle(el);
                return r.width > 0 && r.height > 0 && st.display !== 'none' && st.visibility !== 'hidden';
              };

              // ---- Finder (mencari target step; null jika belum terlihat) ----
              const findProjectNew = () => {
                const nodes = Array.from(document.querySelectorAll('button,[role="button"],a[role="button"],[tabindex="0"]'));
                let target = nodes.find(el => {
                  if (!visible(el)) return false;
                  return [el.innerText, el.textContent, el.getAttribute('aria-label'), el.getAttribute('title')]
                    .some(label => {
                      const n = normalize(label);
                      return n === 'project baru' || n === 'add project baru' || n.includes('project baru')
                        || n === 'new project' || n === 'add new project' || n.includes('new project');
                    });
                });
                if (!target) {
                  const textNodes = Array.from(document.querySelectorAll('body *')).filter(el =>
                    visible(el) && el.children.length <= 3
                    && ['project baru', 'new project', 'add new project'].includes(normalize(el.textContent))
                  );
                  for (const el of textNodes) {
                    target = el.closest('button,[role="button"],a,[tabindex="0"]');
                    if (target && visible(target)) break;
                  }
                }
                return target || null;
              };
              const findAgentPanelClose = () => {
                const buttons = Array.from(document.querySelectorAll('button,[role="button"]')).filter(visible);
                return buttons.find(el => {
                  const closeLabel = normalize(el.getAttribute('aria-label'));
                  if (!['tutup','close','tutup panel','close panel'].includes(closeLabel)) return false;
                  let header = el.parentElement;
                  for (let depth = 0; depth < 5 && header; depth++, header = header.parentElement) {
                    const labels = Array.from(header.querySelectorAll('button,[role="button"]'))
                      .map(btn => normalize(btn.getAttribute('aria-label') || btn.innerText || btn.textContent));
                    const hasHistory = labels.some(l => l.includes('histori sesi') || l.includes('session history') || l === 'history');
                    const hasAgentSettings = labels.some(l => l.includes('setelan agen') || l.includes('agent settings'));
                    if (hasHistory && hasAgentSettings) return true;
                    if (labels.includes('buka histori sesi') && labels.includes('setelan agen')) return true;
                  }
                  return false;
                }) || null;
              };
              const findAgentSwitchOn = () => {
                const buttons = Array.from(document.querySelectorAll('button,[role="button"]')).filter(visible);
                const agentSwitch = buttons.find(el => {
                  const l = normalize(el.getAttribute('aria-label'));
                  return l === 'agen flow' || l === 'flow agent' || l === 'agent flow' || l === 'agent';
                });
                if (!agentSwitch) return { el: null, state: 'absent' };
                const agentIsOn = agentSwitch.getAttribute('aria-pressed') === 'true'
                  || agentSwitch.classList.contains('checked');
                const agentIsOff = agentSwitch.getAttribute('aria-pressed') === 'false'
                  || (!agentSwitch.classList.contains('checked')
                    && agentSwitch.getAttribute('aria-pressed') !== 'true');
                if (agentIsOn) return { el: agentSwitch, state: 'on' };
                if (agentIsOff) return { el: agentSwitch, state: 'off' };
                return { el: agentSwitch, state: 'unknown' };
              };

              if (path.startsWith('/project/')) {
                // ---- step 2: onboarding (gulir / manual) ----
                if (step === 2) {
                  const buttons = Array.from(document.querySelectorAll('button,[role="button"]')).filter(visible);
                  const wizardLabel = el => normalize(el.innerText || el.textContent || el.getAttribute('aria-label'));
                  const continueButton = buttons.find(el => ['lanjutkan','continue','next','berikutnya'].includes(wizardLabel(el)));
                  const previousButton = buttons.find(el => ['sebelumnya','previous','back','kembali'].includes(wizardLabel(el)));
                  if (continueButton && previousButton) {
                    window.__flowgenOnboardingScrollPasses = window.__flowgenOnboardingScrollPasses || 0;
                    const isScrollable = el => {
                      if (!el || !visible(el)) return false;
                      return el.scrollHeight > el.clientHeight + 24;
                    };
                    let dialog = continueButton.parentElement;
                    let scrollAreas = [];
                    for (let depth = 0; depth < 12 && dialog; depth++, dialog = dialog.parentElement) {
                      if (!dialog.contains(previousButton)) continue;
                      const candidates = [dialog, ...Array.from(dialog.querySelectorAll('*'))]
                        .filter(isScrollable)
                        .filter(el => el !== document.documentElement && el !== document.body);
                      if (candidates.length) {
                        scrollAreas = candidates.sort((a, b) =>
                          (b.scrollHeight - b.clientHeight) - (a.scrollHeight - a.clientHeight));
                        break;
                      }
                    }
                    if (!scrollAreas.length) return 'ONBOARDING_SCROLL_WAIT';
                    let moved = false;
                    for (const area of scrollAreas) {
                      const maxTop = Math.max(0, area.scrollHeight - area.clientHeight);
                      if (area.scrollTop < maxTop - 3) {
                        const nextTop = Math.min(maxTop, area.scrollTop + Math.max(120, Math.floor(area.clientHeight * 0.82)));
                        area.scrollTop = nextTop;
                        area.dispatchEvent(new Event('scroll', {bubbles:true}));
                        moved = true;
                        break;
                      }
                    }
                    if (moved) {
                      window.__flowgenOnboardingScrollPasses += 1;
                      return 'ONBOARDING_SCROLL';
                    }
                    const continueEnabled = !continueButton.disabled
                      && continueButton.getAttribute('aria-disabled') !== 'true'
                      && !continueButton.classList.contains('mat-mdc-button-disabled');
                    if (continueEnabled) return 'ONBOARDING_MANUAL';
                    return 'ONBOARDING_SCROLL_WAIT';
                  }
                  // Legacy welcome card.
                  const hasLogout = buttons.some(el => normalize(el.innerText || el.textContent || el.getAttribute('aria-label')) === 'logout');
                  const nextButton = buttons.find(el => {
                    const label = normalize(el.innerText || el.textContent || el.getAttribute('aria-label'));
                    return ['berikutnya','next','continue'].includes(label) && !el.disabled && el.getAttribute('aria-disabled') !== 'true';
                  });
                  const visibleCheckboxes = Array.from(document.querySelectorAll('input[type="checkbox"],[role="checkbox"]')).filter(visible);
                  const onboardingCardDetected = hasLogout && (visibleCheckboxes.length >= 1 || !!nextButton);
                  if (onboardingCardDetected) {
                    if (nextButton) return 'ONBOARDING_MANUAL';
                    return 'ONBOARDING_WAIT';
                  }
                  const onboardingVisible = buttons.some(el => {
                    const label = normalize(el.innerText || el.textContent || el.getAttribute('aria-label'));
                    if (label === 'get started') return true;
                    if (label !== 'mulai') return false;
                    let parent = el.parentElement;
                    for (let depth = 0; depth < 5 && parent; depth++, parent = parent.parentElement) {
                      const cardText = normalize(parent.innerText || parent.textContent);
                      if (cardText.includes('lihat semua log perubahan') || cardText.includes('view all changelogs')) return true;
                    }
                    return false;
                  });
                  if (onboardingVisible) return 'ONBOARDING_WAIT';
                  return 'ONBOARDING_DONE';
                }
                // ---- step 3: tutup panel Agent (inspek sampai target, baru klik) ----
                // Panel Agent hanya perlu ditutup jika memang terbuka. Bila panel
                // tidak terbuka (tidak ada tombol tutup DAN tidak ada konten panel
                // Agent), step ini dilewati ke step 4 — sebelumnya step ini macet:
                // tombol tutup tidak pernah ditemukan sehingga __fgClickWhenFound
                // selalu mengembalikan WAIT|target belum terlihat dan step tidak
                // pernah maju ke verifikasi saklar / masukkan prompt.
                if (step === 3) {
                  const panelClose = findAgentPanelClose();
                  if (panelClose) {
                    const r = window.__fgClickWhenFound(() => panelClose, 'tutup panel Agent');
                    return r === 'CLICKED' ? 'AGENT_PANEL_CLOSE_CLICKED' : r;
                  }
                  // Tidak ada tombol tutup: periksa apakah panel Agent terbuka.
                  // Jika tidak terbuka, tidak perlu ditutup — lanjut ke step 4.
                  const agentOpen = Array.from(document.querySelectorAll('button,[role="button"]'))
                    .filter(visible)
                    .some(el => {
                      const l = normalize(el.getAttribute('aria-label') || el.innerText || el.textContent);
                      return l.includes('histori sesi') || l.includes('session history')
                        || l.includes('setelan agen') || l.includes('agent settings')
                        || l.includes('buka histori sesi');
                    });
                  if (!agentOpen) return 'AGENT_PANEL_ABSENT';
                  return 'WAIT|panel Agent terbuka, menunggu tombol tutup';
                }
                // ---- step 4: saklar Agent OFF ----
                if (step === 4) {
                  const sw = findAgentSwitchOn();
                  if (sw.state === 'off' || sw.state === 'absent') return 'AGENT_OFF';
                  if (sw.state === 'on') {
                    const r = window.__fgClickWhenFound(() => sw.el, 'saklar Agen Flow');
                    return r === 'CLICKED' ? 'AGENT_DISABLED_CLICKED' : r;
                  }
                  return 'AGENT_TOGGLE_WAIT';
                }
                // ---- step >= 5: editor prompt -> masukkan prompt ----
                const el = document.querySelector('[role="textbox"][aria-label="Apa yang ingin Anda buat?"]')
                  || document.querySelector('[role="textbox"][aria-label="What do you want to create?"]')
                  || document.querySelector('[role="textbox"][contenteditable="true"]');
                if (!el) return 'EDITOR_TEXTBOX_WAIT';
                el.focus();
                if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                  document.execCommand('selectAll', false, null);
                  const inserted = document.execCommand('insertText', false, value);
                  if (!inserted || (el.innerText || el.textContent || '').trim() !== value.trim()) {
                    el.textContent = value;
                    el.dispatchEvent(new InputEvent('input', {bubbles:true, inputType:'insertText', data:value}));
                  }
                } else if (el instanceof HTMLTextAreaElement || el instanceof HTMLInputElement) {
                  const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')?.set;
                  if (setter) setter.call(el, value); else el.value = value;
                  el.dispatchEvent(new Event('input', {bubbles:true}));
                  el.dispatchEvent(new Event('change', {bubbles:true}));
                } else return 'UNSUPPORTED';
                const promptOk = ((el.innerText || el.value || el.textContent || '').trim() === value.trim());
                // Prompt sudah masuk: lepas fokus supaya query box (editor tempat
                // mengetik) tidak tetap terbuka/keyboard muncul selama verifikasi
                // setelan sampai Generate diklik.
                if (promptOk) { try { el.blur(); } catch (e) {} }
                return promptOk ? 'INSERTED' : 'VERIFY';
              }
              // ---- home: step 1 klip "Project baru" (inspek sampai target, baru klik) ----
              if (step <= 1) {
                const r = window.__fgClickWhenFound(findProjectNew, 'tombol Project baru');
                return r === 'CLICKED' ? 'PROJECT_CLICKED' : r;
              }
              return 'PROJECT_CLICKED';
            })();
        """.trimIndent()
        webView.evaluateJavascript(inspectorJs + script) { raw ->
            when (raw?.trim('"')) {
                "INSERTED" -> {
                    revealGoogleFlowPage()
                    setTaskStatus("Prompt berhasil dimasukkan", "Menyiapkan file referensi dan parameter generate…")
                    continueTaskAfterPrompt()
                }
                "VERIFY" -> Toast.makeText(this, "Prompt dikirim. Periksa kembali teks di kotak prompt.", Toast.LENGTH_LONG).show()
                "PROJECT_CLICKED" -> {
                    revealGoogleFlowPage()
                    setTaskStatus("Membuka project Google Flow", "Menunggu editor project baru siap…")
                    rescheduleStep(prompt, attempt, 2)
                }
                "EDITOR_TEXTBOX_WAIT" -> {
                    setTaskStatus("Menunggu kotak prompt", "Editor project belum menampilkan kotak prompt…")
                    rescheduleStep(prompt, attempt, step)
                }
                "ONBOARDING_DONE" -> rescheduleStep(prompt, attempt, 3)
                "ONBOARDING_SCROLL" -> {
                    setTaskStatus("Menggulir teks onboarding", "Menggulir teks ketentuan onboarding ke akhir…")
                    rescheduleStep(prompt, attempt, step)
                }
                "ONBOARDING_SCROLL_WAIT" -> {
                    setTaskStatus("Menunggu gulir onboarding", "Teks onboarding belum mencapai akhir…")
                    rescheduleStep(prompt, attempt, step)
                }
                "ONBOARDING_MANUAL" -> {
                    onboardingManualWaits += 1
                    revealFlowForManualTouch(required = true)
                    setTaskStatus(
                        "Selesaikan onboarding Google Flow",
                        "Gulir teks ketentuan lalu ketuk tombol lanjut (Continue/Lanjutkan) langsung pada halaman Flow. FLOWGEN melanjutkan otomatis setelah wizard selesai."
                    )
                    if (onboardingManualWaits < 600) rescheduleStep(prompt, attempt, step, resetAttempt = true)
                    else setTaskStatus(
                        "Onboarding belum selesai",
                        "Batas waktu menunggu onboarding tercapai. Selesaikan wizard Google Flow secara manual lalu jalankan generate kembali.",
                        false
                    )
                }
                "ONBOARDING_WAIT" -> {
                    onboardingManualWaits += 1
                    revealFlowForManualTouch(required = true)
                    setTaskStatus(
                        "Google Flow menunggu tindakan Anda",
                        "Kartu sambutan/onboarding terdeteksi. Ketuk tombol lanjut pada halaman Flow; otomatisasi berlanjut setelahnya."
                    )
                    if (onboardingManualWaits < 600) rescheduleStep(prompt, attempt, step, resetAttempt = true)
                    else setTaskStatus("Onboarding belum selesai", "Selesaikan kartu sambutan Google Flow secara manual lalu jalankan generate kembali.", false)
                }
                "AGENT_PANEL_CLOSE_CLICKED" -> {
                    setTaskStatus("Menutup panel Agent", "Panel chat Agent ditutup. Melanjutkan ke verifikasi saklar Agent…")
                    rescheduleStep(prompt, attempt, 4)
                }
                "AGENT_PANEL_ABSENT" -> {
                    setTaskStatus("Panel Agent tidak terbuka", "Panel Agent Flow tidak terbuka — tidak perlu ditutup. Melanjutkan ke verifikasi saklar Agent…")
                    rescheduleStep(prompt, attempt, 4)
                }
                "AGENT_DISABLED_CLICKED" -> {
                    setTaskStatus("Mengaktifkan mode Toggle", "Agent Flow sudah dimatikan. Memverifikasi status OFF…")
                    rescheduleStep(prompt, attempt, step)
                }
                "AGENT_OFF" -> rescheduleStep(prompt, attempt, 5)
                "AGENT_TOGGLE_WAIT" -> {
                    setTaskStatus("Menunggu konfirmasi saklar Agent", "Status Agent Flow belum pasti. Inspeksi dilanjutkan…")
                    rescheduleStep(prompt, attempt, step)
                }
                "OVERLAY_CLOSED" -> {
                    setTaskStatus("Menutup blok penghalang", "Blok penghalang dengan close (×) ditutup; inspeksi dilanjutkan…")
                    rescheduleStep(prompt, attempt, step)
                }
                null -> rescheduleStep(prompt, attempt, step)
                "NOT_FLOW" -> Toast.makeText(this, "Halaman bukan Google Flow. Buka kembali flow.google.com.", Toast.LENGTH_LONG).show()
                "NOT_HOME" -> Toast.makeText(this, "Buka halaman utama Google Flow atau project editor.", Toast.LENGTH_LONG).show()
                "UNSUPPORTED" -> Toast.makeText(this, "Jenis kotak prompt Google Flow belum didukung.", Toast.LENGTH_LONG).show()
                else -> {
                    val reason = raw?.substringAfter('|')?.trim('"') ?: ""
                    if (reason.isNotBlank()) setTaskStatus("Inspeksi step", "Menunggu target step: $reason…")
                    rescheduleStep(prompt, attempt, step)
                }
            }
        }
    }

    /** Jadwalkan inspeksi kontinu pada step yang sama sampai target step terlihat. */
    private fun rescheduleStep(prompt: String, attempt: Int, step: Int, resetAttempt: Boolean = false) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        val nextAttempt = if (resetAttempt) 0 else attempt + 1
        // Batas umum inspeksi kontinu; step tetap dipertahankan.
        if (nextAttempt < 120) {
            handler.postDelayed({ runPromptAutomation(prompt, nextAttempt, step) }, 200L)
        } else {
            Toast.makeText(this, "Step prepare tidak progress. Tekan ANALISIS UI FLOW dan kirim hasilnya.", Toast.LENGTH_LONG).show()
        }
    }

    private fun continueTaskAfterPrompt() {
        if ((isFramesTask && !framesSettingsDone) || (isMotionReferenceTask && !motionSettingsPrepared)) {
            // Motion: set output/model BEFORE video references can hide the picker.
            // Mode Frame awal–akhir: tombol Frames harus aktif dulu agar slot
            // frame awal/akhir tampil di kotak prompt, baru frame diunggah.
            configureFlowSettings(0)
        } else if (taskReferenceUris.isNotEmpty()) {
            insertPolls = 0
            uploadFlowReferences(0, resetSession = true)
        } else {
            configureFlowSettings(0)
        }
    }

    private fun uploadFlowReferences(attempt: Int, resetSession: Boolean = false) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        // Keep the real Google Flow page visible throughout reference upload so the
        // user can watch the exact UI state and inspect where automation is waiting.
        // While a manual consent action is pending, touches must pass through.
        if (taskReferenceUris.isNotEmpty()) {
            // Pass touches through so the user can tap + / Upload manually if the
            // automated native tap misses. Panel buttons stay clickable.
            revealFlowForManualTouch()
        }
        if (taskReferenceUris.isEmpty()) {
            configureFlowSettings(0)
            return
        }
        if (taskReferenceNames.size != taskReferenceUris.size) {
            setTaskStatus("Referensi tidak dapat diverifikasi", "Nama file referensi tidak lengkap. Generate dihentikan agar file yang salah tidak digunakan.", false)
            return
        }
        val namesJson = JSONArray(taskReferenceNames).toString()
        val promptJson = JSONObject.quote(taskPrompt)
        val framesModeJs = if (isFramesTask) "true" else "false"
        if (resetSession) {
            // Fresh reference session (task start only). The consent / resume
            // paths re-enter with attempt 0 but must NOT wipe the insert phase,
            // otherwise the already-uploaded photo gets uploaded again.
            webView.evaluateJavascript(
                "window.__flowgenDlgCloseDone=false;window.__flowgenDlgCloseTries=0;window.__flowgenAssetPickStart=0;window.__flowgenUploadStart=0;" +
                    "window.__flowgenInsertPhase=false;window.__flowgenPromptBaseline=null;window.__flowgenRestoreCount=0;window.__flowgenPromptTileBase=null;" +
                    "window.__flowgenInsertTaps=0;window.__flowgenAddTaps=0;window.__flowgenInsertLastTap=0;" +
                    "window.__flowgenInsertEverTapped=false;window.__flowgenBlurred=false;window.__flowgenDialogEmptyPolls=0;" +
                    "window.__flowgenRefsFed=false;window.__flowgenPromptUploadOptionClicked=false;" +
                    "window.__flowgenAddBtnJsTapped=false;window.__flowgenUploadOptionJsTapped=false;" +
                    "window.__flowgenReferencesVerified=false;window.__flowgenUploadConfirmed=false;window.__flowgenUploadInspections=0;" +
                    "window.__flowgenInsertedNames=[];window.__flowgenPendingName='';window.__flowgenChipsBeforeTap=0;window.__flowgenNoNamePolls=0;window.__flowgenConsentClicks=0;window.__flowgenReuploads=0;window.__flowgenFailBase={};" +
                    "window.__flowgenUploadFails=0;window.__flowgenFailMarkBase=null;window.__flowgenFailSeenPolls=0;window.__flowgenPendingReupload=null;window.__flowgenUploadDlgClosed=false;'RESET';",
                null
            )
        }
        val script = """
            (function() {
              // Nama ganda ekstensi ("x.mp4.mp4") ditampilkan Flow sebagai "x.mp4".
              const expected = $namesJson.map(n => String(n || '').replace(/(\.[A-Za-z0-9]{2,5})\1$/, '$1'));
              // Mode Frame awal–akhir: foto pertama = frame awal, kedua = frame akhir.
              const framesMode = $framesModeJs;
              const norm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
              if (typeof window.__flowgenDlgCloseDone === 'undefined') window.__flowgenDlgCloseDone = false;
              const visible = e => {
                const r=e.getBoundingClientRect(),s=getComputedStyle(e);
                return r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden';
              };
              // Kartu persetujuan "Rights to use this video/image" (Cancel /
              // I agree, do not show again / I agree) muncul setelah upload.
              // Diinspeksi sampai tombol setuju terlihat & stabil, lalu diklik —
              // utamakan "do not show again" agar tidak muncul lagi.
              // Inspeksi pertama: bilah cookie Google di bawah layar menutupi tombol
              // + prompt → setujui dulu, lalu halaman diinspeksi ulang sampai bersih.
              if (window.__fgCookieBar && window.__fgCookieBar()) {
                const ck = window.__fgAcceptCookieBar();
                if (ck !== 'NONE') return 'INSPECT_WAIT|COOKIE|tombol Setuju (cookie)|' +
                  ((ck === 'CLICKED' || ck === 'HIDDEN') ? 'disetujui — halaman diinspeksi ulang' : ck.replace('WAIT|', ''));
              }
              if (window.__fgConsentDialog()) {
                const consentBtn = window.__fgConsentButton();
                const consent = window.__fgAcceptConsent();
                if (consent === 'CLICKED') {
                  window.__flowgenConsentClicks = 0;
                  // Upload baru benar-benar berjalan setelah persetujuan: mulai
                  // ulang hitungan inspeksi upload dari sekarang.
                  window.__flowgenUploadInspections = 0;
                  window.__flowgenUploadStart = Date.now();
                  return 'UPLOAD_CONSENT_CLICKED';
                }
                window.__flowgenConsentClicks = (window.__flowgenConsentClicks || 0) + 1;
                if (consent === 'NO_BUTTON' || !consentBtn) {
                  if (window.__flowgenConsentClicks >= 25) return 'UPLOAD_CONSENT_REQUIRED';
                  return 'INSPECT_WAIT|CONSENT|kartu persetujuan|tombol setuju belum terlihat';
                }
                const btnLabel = 'tombol ' + norm(consentBtn.innerText || consentBtn.textContent || 'I agree');
                return 'INSPECT_WAIT|CONSENT|' + btnLabel + '|' + consent.replace('WAIT|', '');
              }
              const labelOf = e => norm([
                e.getAttribute('aria-label'), e.getAttribute('title'),
                e.getAttribute('alt'), e.getAttribute('data-tooltip'),
                e.innerText, e.textContent
              ].filter(Boolean).join(' '));
              const editor = document.querySelector('[role="textbox"][aria-label="Apa yang ingin Anda buat?"]')
                || document.querySelector('[role="textbox"][aria-label="What do you want to create?"]')
                || document.querySelector('[role="textbox"][contenteditable="true"]')
                || document.querySelector('[contenteditable="true"]');
              const controls = Array.from(document.querySelectorAll('button,[role="button"],[role="option"],mat-option'))
                .filter(visible);
              // Halaman detail aset (/edit/…) terbuka — mis. ketukan jatuh ke tile
              // project. Kembali ke project (tombol back diinspeksi) lalu lanjut.
              if (!editor || /\/edit\//.test(location.pathname)) {
                const back = window.__fgAssetPageBack();
                if (back) return back;
              }
              if (!editor) return 'PROMPT_EDITOR_WAIT';
              const expectedPrompt = $promptJson;
              const editorText = norm(editor.innerText || editor.textContent || '');
              // An inserted photo may render as an inline chip inside the editor,
              // so the prompt only has to be CONTAINED, not equal.
              const promptReady = editorText === norm(expectedPrompt)
                || (!!norm(expectedPrompt) && editorText.includes(norm(expectedPrompt)));
              // Mobile Flow prompt lives in .prompt-box-body / flow-rich-text-editor —
              // not only .base-prompt-box. Attachment chips sit beside the editor.
              const rich = editor.closest('flow-rich-text-editor');
              const composer = editor.closest('.base-prompt-box')
                || editor.closest('flow-base-prompt-box')
                || document.querySelector('.prompt-box-body')
                || (rich && rich.parentElement)
                || editor.parentElement;
              if (!composer) return 'PROMPT_COMPOSER_NOT_FOUND';

              // The prompt "+" (Tambahkan bahan ke kotak perintah) — NOT the top
              // "Menu tambahkan media" button.
              const promptAddBtn = document.querySelector('button.add-menu-trigger[aria-label="Tambahkan bahan ke kotak perintah"]')
                || document.querySelector('button.add-menu-trigger')
                || controls.find(e => {
                  const l = norm(e.getAttribute('aria-label'));
                  return l === 'tambahkan bahan ke kotak perintah'
                    || l.includes('add material')
                    || l.includes('add to prompt');
                });

              // Prompt box root = smallest ancestor holding both the editor and the
              // prompt +, grown while still compact. Attachment chips render here —
              // never in the project grid (whose tiles also show "images.jpeg" and
              // previously caused false "attached" results).
              let promptRoot = composer;
              if (promptAddBtn) {
                let n = promptAddBtn.parentElement;
                while (n && !n.contains(editor)) n = n.parentElement;
                if (n && n !== document.body && n !== document.documentElement) promptRoot = n;
              }
              for (let up = promptRoot.parentElement, i = 0; up && i < 4; up = up.parentElement, i++) {
                if (up === document.body || up === document.documentElement) break;
                const ur = up.getBoundingClientRect();
                if (ur.height > 320 || up.querySelector('.footer-title,flow-tile-hover-footer')) break;
                promptRoot = up;
              }
              const isInsideComposer = candidate => !!candidate && promptRoot.contains(candidate);
              const outsideOverlays = el => !el.closest('[role="dialog"]') && !el.closest('.cdk-overlay-container');
              const promptMediaCount = Array.from(promptRoot.querySelectorAll(
                'img,video,canvas,[style*="background-image"],[class*="chip"],[class*="thumbnail"],' +
                '[class*="reference"],[class*="attachment"],[class*="ingredient"],[data-asset-id],[data-reference-id]'
              )).filter(el => visible(el) && outsideOverlays(el)).length;
              if (window.__flowgenPromptBaseline == null) window.__flowgenPromptBaseline = promptMediaCount;
              const mediaAdded = promptMediaCount - (window.__flowgenPromptBaseline || 0);
              const attachedByName = expected.every(name => controls.some(control =>
                isInsideComposer(control) && outsideOverlays(control) && labelOf(control).includes(norm(name))
              ));
              const nameInPrompt = expected.some(name =>
                Array.from(promptRoot.querySelectorAll('*')).some(el =>
                  el.children.length === 0 && outsideOverlays(el) && visible(el)
                    && norm(el.textContent || '').includes(norm(name))
                ) || Array.from(promptRoot.querySelectorAll('img')).some(im =>
                  outsideOverlays(im) && norm(im.getAttribute('alt') || '').includes(norm(name))
                )
              );
              // Count REAL reference chips (one per photo). The old media count
              // matched ~6 elements per chip (bar, chip, wrapper, img…), so one
              // photo already looked like two.
              // Chip foto = flow-image-ingredient-chip, chip VIDEO =
              // flow-video-ingredient-chip (badge "videocam"). Pembungkus
              // flow-ingredient-chip bisa ber-ukuran 0 (display: contents), jadi
              // chip dihitung terlihat bila dirinya ATAU tombol/gambarnya terlihat.
              // Ambil hitungan terbesar dari semua penanda — sebelumnya hanya chip
              // foto yang terhitung sehingga foto+video (2 chip) terbaca 1 dan
              // FLOWGEN terus membuka daftar aset padahal semua sudah masuk.
              const chipShown = el => visible(el)
                || Array.from(el.querySelectorAll('button,img,video')).some(visible);
              const chipRoots = [promptRoot].concat(
                Array.from(document.querySelectorAll('flow-ingredient-bar,.prompt-ingredient-bar,.ingredient-bar-container'))
                  .filter(b => outsideOverlays(b) && !promptRoot.contains(b))
              );
              const chipEls = (sel) => {
                const set = new Set();
                chipRoots.forEach(r => r.querySelectorAll(sel).forEach(el => {
                  if (outsideOverlays(el) && chipShown(el)) set.add(el);
                }));
                return Array.from(set);
              };
              const chipCount = () => {
                const typed = chipEls('*').filter(el => /^flow-[a-z-]+-ingredient-chip$/i.test(el.tagName || ''));
                const n = Math.max(
                  chipEls('flow-ingredient-chip').length,
                  typed.length,
                  chipEls('button.chip-container').length,
                  chipEls('img.chip-image').length
                );
                window.__flowgenChipKinds = {
                  image: typed.filter(el => /image/i.test(el.tagName)).length,
                  video: typed.filter(el => /video/i.test(el.tagName)).length,
                  total: n
                };
                if (n) return n;
                return Array.from(promptRoot.querySelectorAll('img,video'))
                  .filter(el => outsideOverlays(el) && visible(el) && !el.closest('.bottom-controls')).length;
              };
              // ---- Mode Frames: slot frame awal / akhir di kotak prompt ----
              const outsideAll = el => !el.closest('[role="dialog"]') && !el.closest('.cdk-overlay-container');
              let slotScope = editor;
              for (let up = editor.parentElement, i = 0; up && i < 7; up = up.parentElement, i++) {
                if (up === document.body || up === document.documentElement) break;
                if (up.getBoundingClientRect().height > 460 || up.querySelector('.footer-title,flow-tile-hover-footer')) break;
                slotScope = up;
              }
              const slotLabel = e => norm([
                e.getAttribute('aria-label'), e.getAttribute('title'), e.getAttribute('data-tooltip'),
                e.getAttribute('placeholder'), e.className && String(e.className), e.innerText || e.textContent
              ].filter(Boolean).join(' '));
              const notGenerate = l => !/generat|buat video|kirim|send|setelan|settings|model|crop_|arrow_forward/.test(l);
              const frameCands = framesMode ? Array.from(slotScope.querySelectorAll(
                'button,[role="button"],[class*="frame"],[class*="Frame"],[data-frame],[aria-label*="frame" i],[aria-label*="bingkai" i]'
              )).filter(e => visible(e) && outsideAll(e) && e !== editor && !e.contains(editor)) : [];
              const startRe = /(\b(start|first|awal|pertama|mulai|begin(ning)?)\b.*\b(frame|bingkai)|\b(frame|bingkai)\b.*\b(start|first|awal|pertama|mulai|begin(ning)?)\b|^(start|awal|first)$)/;
              const endRe = /(\b(end|last|akhir|terakhir|ending)\b.*\b(frame|bingkai)|\b(frame|bingkai)\b.*\b(end|last|akhir|terakhir|ending)\b|^(end|akhir|last)$)/;
              const pickSlot = (re, other) => {
                // Cocok dengan label slot ini saja (bukan wadah yang memuat kedua slot).
                const hits = frameCands.filter(e => { const l = slotLabel(e); return re.test(l) && !other.test(l) && notGenerate(l); });
                // Pilih elemen terluar yang masih cocok (slot, bukan ikon di dalamnya).
                return hits.find(h => !hits.some(o => o !== h && o.contains(h))) || null;
              };
              let startSlot = framesMode ? pickSlot(startRe, endRe) : null;
              let endSlot = framesMode ? pickSlot(endRe, startRe) : null;
              if (framesMode && (!startSlot || !endSlot)) {
                // Tanpa label: dua slot frame berurutan (kelas *frame*) di kotak prompt.
                const generic = frameCands.filter(e => /frame/.test(String(e.className || '').toLowerCase()) && notGenerate(slotLabel(e)))
                  // Slot = elemen *frame* terdalam (tidak memuat kandidat *frame* lain).
                  .filter((e, i, arr) => !arr.some(o => o !== e && e.contains(o)));
                if (!startSlot && generic[0]) startSlot = generic[0];
                if (!endSlot && generic.length > 1) endSlot = generic.find(g => g !== startSlot) || null;
              }
              const slotFilled = slot => !!slot && Array.from(slot.querySelectorAll('img,video,canvas,[style*="background-image"]'))
                .some(m => visible(m) && !(m.tagName === 'IMG' && /icon|placeholder/i.test(m.className || '')));
              const framesFilled = () => (slotFilled(startSlot) ? 1 : 0) + (slotFilled(endSlot) ? 1 : 0);
              window.__flowgenFrameSlots = framesMode
                ? {start: !!startSlot, end: !!endSlot, startFilled: slotFilled(startSlot), endFilled: slotFilled(endSlot)} : null;
              const chipsNow = framesMode ? framesFilled() : chipCount();
              window.__flowgenChipsNow = chipsNow;
              // Referensi VIDEO wajib terlihat sebagai chip video (flow-video-ingredient-chip)
              // — chip foto / gambar lain di kotak prompt tidak boleh dihitung sebagai video.
              const expVideo = expected.filter(n => /\.(mp4|m4v|mov|3gp|3g2|avi|webm|mkv|mpe?g)$/i.test(n)).length;
              const kindsNow = window.__flowgenChipKinds || {image: 0, video: 0, total: 0};
              const videoChipsOk = framesMode || expVideo === 0 || kindsNow.video >= expVideo;
              const attached = framesMode
                ? (slotFilled(startSlot) && (expected.length < 2 || slotFilled(endSlot)))
                : ((attachedByName || chipsNow >= expected.length) && videoChipsOk);
              // Tombol yang membuka dialog aset pada fase sisip: mode Frames memakai
              // slot frame yang belum terisi (awal dulu, lalu akhir).
              const frameTarget = framesMode ? (!slotFilled(startSlot) ? startSlot : (expected.length > 1 && !slotFilled(endSlot) ? endSlot : null)) : null;
              const insertTrigger = framesMode ? (frameTarget || null) : promptAddBtn;
              const insertTriggerLabel = framesMode ? (frameTarget === endSlot ? 'slot frame akhir' : 'slot frame awal') : 'tombol + prompt';
              void nameInPrompt; void mediaAdded;

              const tapSequence = (el) => {
                try {
                  const r = el.getBoundingClientRect();
                  const cx = r.left + r.width / 2;
                  const cy = r.top + r.height / 2;
                  const base = {bubbles: true, cancelable: true, clientX: cx, clientY: cy, view: window};
                  el.dispatchEvent(new PointerEvent('pointerdown', Object.assign({}, base, {pointerId: 1, isPrimary: true, pointerType: 'touch', buttons: 1})));
                  el.dispatchEvent(new PointerEvent('pointerup', Object.assign({}, base, {pointerId: 1, isPrimary: true, pointerType: 'touch', buttons: 0})));
                  el.dispatchEvent(new MouseEvent('mousedown', base));
                  el.dispatchEvent(new MouseEvent('mouseup', base));
                  el.dispatchEvent(new MouseEvent('click', base));
                } catch (err) {
                  try { el.click(); } catch (err2) {}
                }
              };

              // Mobile add-asset dialog ("Tambahkan aset ke project") + its close.
              const addDialog = Array.from(document.querySelectorAll('[role="dialog"]')).find(d =>
                /tambahkan aset ke (dalam )?project|add assets? to (the )?project/i.test(
                  (d.getAttribute('aria-label') || '') + ' ' + (d.innerText || '')
                )
              ) || document.querySelector('[role="dialog"].mobile-overlay')
                || (framesMode ? (Array.from(document.querySelectorAll('[role="dialog"],mat-dialog-container,.cdk-overlay-pane'))
                  .filter(visible).find(d => d.querySelector('img,button.asset-item,[class*="asset"]') || /upload|unggah|aset|asset/i.test(d.innerText || '')) || null) : null);
              const findCloseIn = (root) => {
                if (!root) return null;
                return Array.from(root.querySelectorAll('button,[role="button"]'))
                  .filter(visible)
                  .find(b => {
                    const icons = Array.from(b.querySelectorAll('mat-icon,.mat-icon'))
                      .map(i => norm(i.textContent)).join(' ');
                    const aria = norm(b.getAttribute('aria-label') || '');
                    return icons === 'close'
                      || aria === 'close'
                      || aria.includes('tutup')
                      || aria === 'dismiss'
                      || aria.includes('tutup menu');
                  }) || null;
              };
              // ---- inspect-before-act helpers ----
              const inspectWait = (phase) => {
                const li = window.__flowgenLastInspect || {};
                return 'INSPECT_WAIT|' + phase + '|' + (li.label || '') + '|' + (li.reason || '');
              };
              const inspectedTap = (el, label) => {
                const chk = window.__fgInspect(el, label);
                if (!chk.ok && !chk.forceable) return false;
                tapSequence(el);
                return true;
              };
              // true = closed, 'wait' = close button found but inspection not passed yet,
              // false = no close button.
              const closeAddDialog = () => {
                const btn = findCloseIn(addDialog);
                if (!btn) return false;
                return inspectedTap(btn, 'tutup dialog aset') ? true : 'wait';
              };

              const restoreGaveUp = (window.__flowgenRestoreCount || 0) >= 2;
              if (attached && (promptReady || restoreGaveUp)) {
                // TARGET STEP TERPENUHI: semua chip referensi (foto & video) +
                // prompt sudah ada di kotak prompt. Jangan buka daftar aset lagi —
                // tutup dialog aset yang masih terbuka (diinspeksi), lalu lanjut ke
                // step berikutnya (setelan → Generate).
                if (addDialog && visible(addDialog) && (window.__flowgenDlgCloseTries || 0) < 8) {
                  const closed = closeAddDialog();
                  if (closed === 'wait') return inspectWait('INSERT');
                  if (closed === true) {
                    window.__flowgenDlgCloseTries = (window.__flowgenDlgCloseTries || 0) + 1;
                    window.__flowgenDlgCloseDone = true;
                    return 'ASSET_DIALOG_CLOSING';
                  }
                }
                window.__flowgenInsertPhase = false;
                window.__flowgenReferencesVerified = true;
                return 'REFERENCES_VERIFIED';
              }
              // Inserting the photo may move/clear the prompt text. Re-add the text
              // at the END of the editor (never overwrite innerText — that deletes
              // the freshly inserted photo chip).
              if (attached && !promptReady) {
                window.__flowgenRestoreCount = (window.__flowgenRestoreCount || 0) + 1;
                try {
                  editor.focus();
                  const sel = window.getSelection();
                  const range = document.createRange();
                  range.selectNodeContents(editor);
                  range.collapse(false);
                  sel.removeAllRanges();
                  sel.addRange(range);
                  const ok = document.execCommand('insertText', false, (editorText ? ' ' : '') + expectedPrompt);
                  if (!ok) {
                    editor.dispatchEvent(new InputEvent('input', {bubbles: true, data: expectedPrompt, inputType: 'insertText'}));
                  }
                } catch (err) {}
                // Pemulihan teks selesai: lepas fokus supaya query box tidak
                // tertinggal terbuka saat proses berlanjut ke Generate.
                try { editor.blur(); } catch (err) {}
                return 'PROMPT_RESTORED';
              }

              // ===== INSERT PHASE =====================================================
              // The photo was handed to Flow's uploader. Never press Upload again.
              // Steps (exactly like a user): wait for the upload (≥60 s from upload
              // start, longer while a spinner shows) → press the PROMPT "+" → in the
              // "Tambahkan aset ke project" dialog tap the uploaded photo → Flow puts
              // it into the prompt. Repeats + → photo until the chip is confirmed.
              // Generate sudah terjadi selama fase upload (mis. pengguna menekan Generate
              // sendiri): tile hasil baru berjudul prompt muncul → jangan upload ulang /
              // lapor gagal, langsung pantau & unduh hasilnya.
              {
                const pKey = norm(expectedPrompt).slice(0, 24);
                if (pKey.length >= 12) {
                  const pTiles = Array.from(document.querySelectorAll('.footer-title')).filter(el => {
                    const t = norm(el.textContent || '').replace(/(…|\.\.\.)$/, '').trim();
                    return t.length >= 12 && (t.startsWith(pKey) || pKey.startsWith(t));
                  });
                  const base = window.__flowgenPromptTileBase;
                  if (!base || base.p !== location.pathname) {
                    pTiles.forEach(el => el.setAttribute('data-fg-prompt-old', '1'));
                    window.__flowgenPromptTileBase = {p: location.pathname, n: pTiles.length};
                  } else {
                    const fresh = pTiles.filter(el => el.getAttribute('data-fg-prompt-old') !== '1');
                    if (fresh.length && !window.__flowgenAutoGenerateClicked) {
                      const roots = fresh.map(el => {
                        let n = el;
                        for (let i = 0; n && i < 8; i++, n = n.parentElement) {
                          if (n.querySelectorAll && n.querySelectorAll('.footer-title').length > 1) break;
                          if (n.querySelector && n.querySelector('img,video')) return n;
                        }
                        return null;
                      }).filter(Boolean);
                      window.__flowgenRefNames = expected.slice();
                      try { localStorage.setItem('flowgen:refNames', JSON.stringify(expected)); } catch (e) {}
                      window.__fgGenSnapshotExcept(roots);
                      try { sessionStorage.removeItem('flowgen:openedKeys'); } catch (e) {}
                      window.__flowgenOpenIndex = 0;
                      try { if (window.__flowgenArmFailureWatch) window.__flowgenArmFailureWatch(); } catch (e) {}
                      window.__flowgenAutoGenerateClicked = true;
                      window.__flowgenInsertPhase = false;
                      return 'MANUAL_GENERATED';
                    }
                  }
                }
              }
              if (window.__flowgenInsertPhase) {
                const now = Date.now();
                if (!window.__flowgenUploadStart) window.__flowgenUploadStart = now;
                const elapsed = now - window.__flowgenUploadStart;
                let assetItems = Array.from(document.querySelectorAll(
                  'button.asset-item,[role="option"].asset-item,flow-add-menu-asset-item button'
                )).filter(visible);
                if (framesMode && !assetItems.length && addDialog) {
                  // Dialog pemilih frame: item = tombol/opsi yang memuat thumbnail.
                  assetItems = Array.from(addDialog.querySelectorAll('button,[role="option"],[role="button"],[role="gridcell"]'))
                    .filter(e => visible(e) && e.querySelector('img,video'));
                }
                // Exact file-name match on word boundaries ("images.jpeg" must not
                // match "images (2).jpeg").
                // Flow menampilkan aset VIDEO tanpa ekstensi ("motion-51438ebe Video"),
                // aset foto dengan ekstensi ("images.jpeg Image"). Cocokkan juga nama
                // tanpa ekstensi bila diikuti jenis aset / akhir label.
                const stemRe = name => {
                  const stem = norm(name).replace(/\.[a-z0-9]{2,5}$/, '');
                  if (!stem || stem === norm(name)) return null;
                  const esc = stem.replace(/[.*+?^${'$'}{}()|[\]\\]/g, '\\${'$'}&');
                  return new RegExp('(^| )' + esc + '( (video|image|gambar|foto|videocam))?${'$'}');
                };
                // Flow kadang menampilkan nama ganda ekstensi apa adanya ("x.jpg.jpg"),
                // kadang dipendekkan ("x.jpg") → cocokkan semua varian nama.
                const nameVars = name => {
                  const n0 = String(name || '');
                  const c = n0.replace(/(\.[A-Za-z0-9]{2,5})\1$/, '$1');
                  const m = c.match(/\.[A-Za-z0-9]{2,5}$/);
                  return Array.from(new Set([n0, c, m ? c + m[0] : c])).filter(Boolean);
                };
                const nameIn = (text, name) => nameVars(name).some(v => nameIn1(text, v));
                const nameIn1 = (text, name) => {
                  const t = norm(text);
                  if ((' ' + t + ' ').includes(' ' + norm(name) + ' ')) return true;
                  const re = stemRe(name);
                  return !!re && re.test(t.replace(/^(uploading|mengunggah|processing|memproses) /, ''));
                };
                // Judul aset persis (span.asset-title / .footer-title). textContent tombol
                // aset menempelkan judul & jenis tanpa spasi ("motion-7a75783dVideo"), jadi
                // label gabungan tidak cocok untuk video tanpa ekstensi → cek judul & innerText.
                const stemOf = name => norm(name).replace(/\.[a-z0-9]{2,5}${'$'}/, '');
                const titleOf = el => {
                  const t = el && el.querySelector ? el.querySelector('.asset-title,.footer-title,[class*="asset-title"]') : null;
                  return t ? norm(t.textContent || '') : '';
                };
                const hasName = (el, name) => nameVars(name).some(v => hasName1(el, v));
                const hasName1 = (el, name) => {
                  const tt = titleOf(el);
                  if (tt && (tt === norm(name) || tt === stemOf(name))) return true;
                  return nameIn(labelOf(el), name)
                    || nameIn(el.innerText || '', name)
                    || norm(el.getAttribute('aria-label') || '') === norm(name);
                };
                // Jenis aset dari subjudul ("Video"/"Gambar"/"Image") atau ikon.
                const assetKindOf = el => {
                  const sub = el.querySelector ? el.querySelector('.type-subtitle,[class*="subtitle"]') : null;
                  const t = norm(sub ? sub.textContent : '') + ' ' + Array.from(el.querySelectorAll ? el.querySelectorAll('mat-icon,.mat-icon') : [])
                    .map(i => norm(i.textContent)).join(' ');
                  if (/(^| )(video|videocam|play_circle|movie)( |${'$'})/.test(t)) return 'video';
                  if (/(^| )(gambar|image|foto|photo)( |${'$'})/.test(t)) return 'image';
                  return '';
                };
                // Penanda upload gagal (teks / ikon error) pada tile atau aset.
                const failRe = /(upload(ing)? (failed|gagal)|failed to upload|couldn.t (be )?upload|could not upload|unable to upload|gagal (meng)?(unggah|upload)|(peng)?unggahan gagal|upload gagal|tidak dapat (meng)?unggah|can.t be used|cannot be used|tidak dapat digunakan)/;
                const tileFailRe = /(^| )(failed|gagal|error|error_outline|warning|coba lagi|try again|retry)( |$)/;
                const uploadFailedIn = (el) => {
                  if (!el) return false;
                  const t = norm(el.innerText || el.textContent || '');
                  if (failRe.test(t) || tileFailRe.test(t)) return true;
                  return Array.from(el.querySelectorAll('mat-icon,.mat-icon,.google-symbols'))
                    .some(i => /^(error|error_outline|warning|report|sync_problem)$/.test(norm(i.textContent)));
                };
                // Tile milik SATU judul saja (jangan naik ke grid yang memuat tile lain,
                // mis. tile hasil generate yang gagal).
                const tileOf = (el) => {
                  let n = el, last = el;
                  for (let i = 0; n && i < 6; i++, n = n.parentElement) {
                    if (n !== el && n.querySelectorAll && n.querySelectorAll('.footer-title,.asset-title,flow-tile-hover-footer').length > 2) break;
                    last = n;
                    if (n.querySelector && (n.querySelector('img,video') || /tile|asset|thumbnail/i.test(n.className || ''))) return n;
                  }
                  return last;
                };
                // Which photos are already in the prompt: a photo counts as inserted
                // when the chip count grew after tapping it.
                const inserted = window.__flowgenInsertedNames = window.__flowgenInsertedNames || [];
                if (window.__flowgenPendingName && chipsNow > (window.__flowgenChipsBeforeTap || 0)) {
                  inserted.push(window.__flowgenPendingName);
                  window.__flowgenPendingName = '';
                  window.__flowgenInsertTaps = 0;
                  window.__flowgenNoNamePolls = 0;
                }
                const isVideoName = n => /\.(mp4|m4v|mov|3gp|3g2|avi|webm|mkv|mpe?g)$/i.test(n);
                let remaining = expected.slice();
                const chipKinds = window.__flowgenChipKinds || {image: 0, video: 0};
                if (!framesMode && ((chipKinds.image || 0) + (chipKinds.video || 0)) > 0) {
                  // Hitung per JENIS chip: chip foto hanya mengurangi daftar foto, chip
                  // video hanya daftar video. Sebelumnya chip foto yang sudah masuk
                  // menghapus nama VIDEO (urutan pertama) sehingga FLOWGEN mencari
                  // foto lagi / membuka daftar aset berulang padahal videonya belum ada.
                  const imgLeft = expected.filter(n => !isVideoName(n)).slice(chipKinds.image || 0);
                  const vidLeft = expected.filter(isVideoName).slice(chipKinds.video || 0);
                  remaining = expected.filter(n => imgLeft.includes(n) || vidLeft.includes(n));
                } else {
                  inserted.forEach(n => { const i = remaining.indexOf(n); if (i >= 0) remaining.splice(i, 1); });
                  // Chips may also come from earlier attempts (retry keeps the photos).
                  while (remaining.length > Math.max(0, expected.length - chipsNow)) remaining.shift();
                }
                const currentName = remaining[0] || expected[expected.length - 1] || '';
                const named = assetItems.filter(item => hasName(item, currentName) && !uploadFailedIn(item));
                // Fallback (Flow renamed the file): an asset not inserted yet.
                // Video tidak pernah memakai aset cadangan (bisa salah video); foto boleh.
                const currentIsVideo = isVideoName(currentName);
                const kindWord = currentIsVideo ? 'video ' : 'foto ';
                // Video: cadangan aman hanya bila tepat SATU aset berjenis Video di daftar
                // (dan namanya bukan file lain yang diharapkan) → tidak bisa salah video.
                const videoAssets = assetItems.filter(a => assetKindOf(a) === 'video' && !uploadFailedIn(a));
                const soleVideo = (currentIsVideo && videoAssets.length === 1
                  && !expected.some(n => n !== currentName && hasName(videoAssets[0], n))) ? videoAssets[0] : null;
                const target = named[0]
                  || (currentIsVideo ? soleVideo : (assetItems.find(a => assetKindOf(a) !== 'video' && !inserted.some(n => hasName(a, n)) && !uploadFailedIn(a))
                  || assetItems.find(a => assetKindOf(a) !== 'video' && !uploadFailedIn(a)) || null));
                const tileNamed = Array.from(document.querySelectorAll('.footer-title,.asset-title'))
                  .some(el => expected.some(name => norm(el.textContent || '').includes(norm(name)) || nameIn(el.textContent || '', name)));
                const spinSel = 'mat-progress-spinner,mat-spinner,[class*="spinner"],[class*="progress"],[class*="uploading"],[class*="processing"]';
                const tileSpinning = Array.from(document.querySelectorAll('flow-tile-hover-footer,.footer-title'))
                  .some(el => {
                    const tile = el.closest('[class*="tile"]') || el.parentElement;
                    return !!tile && expected.some(name => norm(tile.textContent || '').includes(norm(name)))
                      && !!tile.querySelector(spinSel);
                  });
                const spinning = (!!target && !!target.querySelector(spinSel)) || tileSpinning;
                // ---- HASIL UPLOAD: inspeksi halaman project sampai tiap file BERHASIL / GAGAL ----
                // Foto yang sudah berhasil tidak pernah diunggah ulang. Video yang gagal
                // ("Upload video gagal. Coba lagi.") diunggah ulang SENDIRIAN dari halaman
                // project; 3x gagal di project ini → buka project baru (Kotlin).
                const tileRootOf = (el) => {
                  let n = el;
                  for (let i = 0; n && i < 8; i++, n = n.parentElement) {
                    if (n !== el && n.querySelectorAll && n.querySelectorAll('.footer-title,.asset-title,flow-tile-hover-footer').length > 2) break;
                    if (n.querySelector && (n.querySelector('img,video')
                      || /tile|asset|thumbnail/i.test(n.className || ''))) return n;
                  }
                  return el;
                };
                const titleEls = Array.from(document.querySelectorAll(
                  '.footer-title,.asset-title,[class*="tile"] [class*="title"],' +
                  '[class*="tile-title"],[class*="asset-title"],[class*="name"],[class*="filename"]'
                ));
                const busyRe = /(^| )(uploading|mengunggah|processing|memproses|\d{1,3} ?%)( |$)/;
                const tilesFor = name => titleEls.filter(el => nameVars(name).some(v => (' ' + norm(el.textContent || '') + ' ').includes(' ' + norm(v) + ' '))
                  || nameIn(el.textContent || '', name))
                  .map(tileRootOf).filter(Boolean)
                  .filter(t => !uploadFailedIn(t));
                const readyFor = name => tilesFor(name).some(t => !t.querySelector(spinSel) && !busyRe.test(norm(t.innerText || t.textContent || '')))
                  || assetItems.some(a => hasName(a, name) && !uploadFailedIn(a) && !a.querySelector(spinSel) && !busyRe.test(labelOf(a)));
                const readyNames = expected.filter(readyFor);
                const notReady = expected.filter(n => !readyNames.includes(n));
                const uploadBusy = tileSpinning || Array.from(document.querySelectorAll('mat-progress-spinner,mat-spinner,mat-progress-bar,[class*="uploading"]'))
                  .some(e => visible(e) && outsideOverlays(e) && !promptRoot.contains(e));
                // Tanda gagal upload di halaman (tile "Upload video gagal. Coba lagi." /
                // notifikasi). Dihitung per jenis dan dibandingkan dengan dasar saat file
                // dikirim → tile gagal lama tidak memicu upload ulang lagi.
                const failMarkRe = /(upload\s+(video|gambar|foto|image|photo|media|file)?\s*gagal|(video|image|photo|file|media)?\s*upload\s+failed|failed to upload|couldn.t upload|could not upload|unable to upload|gagal\s+(meng)?(unggah|upload)|(peng)?unggahan\s+(video|gambar|foto)?\s*gagal)/i;
                const failMarks = () => {
                  const out = {video: 0, image: 0, other: 0};
                  Array.from(document.querySelectorAll('div,span,p,mat-snack-bar-container,simple-snack-bar,[role="alert"],[role="status"]')).forEach(el => {
                    const t = el.textContent || '';
                    if (t.length > 160 || !failMarkRe.test(t)) return;
                    if (Array.from(el.children).some(c => failMarkRe.test(c.textContent || ''))) return;
                    if (!visible(el) || promptRoot.contains(el)) return;
                    if (/video/i.test(t)) out.video++;
                    else if (/gambar|image|foto|photo/i.test(t)) out.image++;
                    else out.other++;
                  });
                  return out;
                };
                const marks = failMarks();
                if (!window.__flowgenFailMarkBase) window.__flowgenFailMarkBase = Object.assign({}, marks);
                const markBase = window.__flowgenFailMarkBase;
                ['video', 'image', 'other'].forEach(k => { if (marks[k] < markBase[k]) markBase[k] = marks[k]; });
                const newV = marks.video - markBase.video, newI = marks.image - markBase.image, newO = marks.other - markBase.other;
                const failCountFor = name => {
                  const tiles = Array.from(document.querySelectorAll('.footer-title,.asset-title'))
                    .filter(el => nameIn(el.textContent || '', name)).map(tileOf).filter(uploadFailedIn);
                  const assets = assetItems.filter(a => hasName(a, name) && uploadFailedIn(a));
                  return Math.max(tiles.length, assets.length);
                };
                const failBase = window.__flowgenFailBase = window.__flowgenFailBase || {};
                const failedByName = expected.filter(name => failCountFor(name) > (failBase[name] || 0));
                const failNow = !attached && (newV > 0 || newI > 0 || newO > 0 || failedByName.length > 0);
                window.__flowgenFailSeenPolls = failNow ? (window.__flowgenFailSeenPolls || 0) + 1 : 0;
                // File yang harus diunggah ulang: hanya yang gagal & belum berhasil.
                const pickFailed = () => {
                  const notIn = l => l.filter(n => !remaining.length || remaining.includes(n));
                  const vids = expected.filter(isVideoName), imgs = expected.filter(n => !isVideoName(n));
                  let list = failedByName.slice();
                  if (newV > 0) { const v = vids.filter(n => !readyNames.includes(n)); list = list.concat(v.length ? v : vids); }
                  if (newI > 0) { const i = imgs.filter(n => !readyNames.includes(n)); list = list.concat(i.length ? i : imgs); }
                  if (newO > 0 || !list.length) list = list.concat(notReady.length ? notReady : remaining);
                  list = notIn(Array.from(new Set(list)));
                  return list.length ? list : (notReady.length ? notReady : expected.slice());
                };
                const reupload = (why, onlyNames) => {
                  const want = (onlyNames && onlyNames.length) ? onlyNames : (notReady.length ? notReady : (remaining.length ? remaining : expected));
                  const idx = [];
                  expected.forEach((n, i) => { if (want.includes(n)) idx.push(i); });
                  window.__flowgenReuploads = (window.__flowgenReuploads || 0) + 1;
                  window.__flowgenInsertPhase = false;
                  window.__flowgenRefsFed = false;
                  window.__flowgenPromptUploadOptionClicked = false;
                  window.__flowgenUploadOptionJsTapped = false;
                  window.__flowgenAddBtnJsTapped = false;
                  window.__flowgenUploadStart = 0;
                  window.__flowgenUploadConfirmed = false;
                  window.__flowgenUploadInspections = 0;
                  window.__flowgenNoNamePolls = 0;
                  window.__flowgenDialogEmptyPolls = 0;
                  window.__flowgenInsertEverTapped = false;
                  window.__flowgenPendingName = '';
                  window.__flowgenInsertTaps = 0;
                  window.__flowgenAddTaps = 0;
                  return 'INSERT_REUPLOAD|' + why + '|' + idx.join(',');
                };
                // Catat kegagalan (dasar tanda gagal diperbarui), lalu jalankan tindak
                // lanjut setelah halaman project bersih (dialog aset ditutup, diinspeksi).
                const processPendingReupload = () => {
                  const pend = window.__flowgenPendingReupload;
                  if (!pend) return null;
                  if (addDialog && visible(addDialog)) {
                    const closed = closeAddDialog();
                    if (closed === 'wait') return inspectWait('INSERT');
                    if (closed === true) { window.__flowgenInsertLastTap = now; return 'INSERT_WAIT_REACT'; }
                  }
                  window.__flowgenPendingReupload = null;
                  if (pend.newProject) return 'UPLOAD_NEW_PROJECT|' + pend.why;
                  return reupload(pend.why, pend.names);
                };
                const closeThenReupload = (why, onlyNames) => {
                  window.__flowgenFailMarkBase = Object.assign({}, marks);
                  expected.forEach(name => { failBase[name] = failCountFor(name); });
                  window.__flowgenFailSeenPolls = 0;
                  const fails = window.__flowgenUploadFails = (window.__flowgenUploadFails || 0) + 1;
                  window.__flowgenPendingReupload = {why: why + ' — gagal ke-' + fails + '/3 di project ini',
                    names: onlyNames || [], newProject: fails >= 3};
                  return processPendingReupload();
                };
                const pendingRes = processPendingReupload();
                if (pendingRes) return pendingRes;
                window.__flowgenUploadInspections = (window.__flowgenUploadInspections || 0) + (window.__flowgenUploadConfirmed ? 0 : 1);
                const inspN = window.__flowgenUploadInspections;
                if (failNow) {
                  const names = pickFailed();
                  const kind = newV > 0 ? 'video' : (newI > 0 ? 'foto' : 'file');
                  if (window.__flowgenFailSeenPolls >= 2) {
                    window.__flowgenLastInspect = {t: now, label: names.join(', '), ok: false,
                      reason: 'upload ' + kind + ' GAGAL — upload ulang file ini saja (' + (readyNames.length ? readyNames.join(', ') + ' sudah berhasil, tidak diunggah lagi' : 'dari halaman project') + ')',
                      desc: 'tanda gagal di halaman project', x: 0, y: 0};
                    return closeThenReupload('upload ' + kind + ' ' + names.join(', ') + ' gagal', names);
                  }
                  window.__flowgenLastInspect = {t: now, label: names.join(', '), ok: false,
                    reason: 'tanda upload ' + kind + ' gagal terlihat — inspeksi ulang untuk memastikan', desc: 'halaman project', x: 0, y: 0};
                  return 'INSERT_INSPECT_UPLOAD|' + inspN + '|memastikan tanda gagal upload ' + kind;
                }
                // ---- UPLOAD INSPECTION (kontinu, tanpa jeda tetap) ----
                // Tetap di halaman project dan inspeksi terus sampai SEMUA file berhasil
                // (tile bernama file, tanpa spinner/progres) atau ada tanda gagal.
                if (!window.__flowgenUploadConfirmed) {
                  if (readyNames.length >= expected.length) {
                    window.__flowgenUploadConfirmed = true;
                    window.__flowgenLastInspect = {t: now, label: expected.join(', '), ok: true,
                      reason: 'upload berhasil ' + readyNames.length + '/' + expected.length + ' (inspeksi #' + inspN + ')', desc: 'tile di project', x: 0, y: 0};
                  } else {
                    // Dialog aset ditutup agar hasil upload terlihat di halaman project.
                    if (addDialog && visible(addDialog) && !window.__flowgenUploadDlgClosed) {
                      const closed = closeAddDialog();
                      if (closed === 'wait') return inspectWait('INSERT');
                      window.__flowgenUploadDlgClosed = true;
                      if (closed === true) { window.__flowgenInsertLastTap = now; return 'INSERT_WAIT_REACT'; }
                    }
                    const why = (readyNames.length ? readyNames.join(', ') + ' berhasil; ' : '')
                      + notReady.join(', ') + (uploadBusy || notReady.some(n => tilesFor(n).length) ? ' masih diunggah' : ' belum muncul') + ' — menunggu hasil';
                    window.__flowgenLastInspect = {t: now, label: notReady.join(', '), ok: false,
                      reason: why + ' (inspeksi #' + inspN + ')', desc: Math.round(elapsed / 1000) + ' dtk sejak upload', x: 0, y: 0};
                    // File tidak muncul sama sekali (tanpa tile/aset, tidak ada yang sedang
                    // diunggah) selama 90 dtk → dianggap gagal; batas keras 10 menit.
                    const missingNames = notReady.filter(nm => !tilesFor(nm).length && !assetItems.some(a => hasName(a, nm)));
                    if (missingNames.length && !uploadBusy && elapsed > 90000) {
                      return closeThenReupload('file ' + missingNames.join(', ') + ' tidak muncul di project', missingNames);
                    }
                    if (elapsed > 600000) {
                      return closeThenReupload('upload ' + notReady.join(', ') + ' tidak selesai dalam 10 menit', notReady);
                    }
                    return 'INSERT_INSPECT_UPLOAD|' + inspN + '|' + why;
                  }
                }

                // Give Flow time to react to the previous tap before acting again.
                if (now - (window.__flowgenInsertLastTap || 0) < 2200) return 'INSERT_WAIT_REACT';

                const addExpanded = !framesMode && !!promptAddBtn && promptAddBtn.getAttribute('aria-expanded') === 'true';
                const dialogOpen = !!addDialog || assetItems.length > 0 || addExpanded;
                if (dialogOpen) {
                  window.__flowgenAddTaps = 0;
                  window.__flowgenBlurred = false;
                  if (!target) {
                    window.__flowgenDialogEmptyPolls = (window.__flowgenDialogEmptyPolls || 0) + 1;
                    if (window.__flowgenDialogEmptyPolls > 20 && !tileNamed && !spinning && elapsed > 45000) {
                      window.__flowgenDialogEmptyPolls = 0;
                      return closeThenReupload('file ' + currentName + ' tidak ada di daftar aset', [currentName]);
                    }
                    if (window.__flowgenDialogEmptyPolls > 12) {
                      window.__flowgenDialogEmptyPolls = 0;
                      const closed = closeAddDialog();
                      if (closed === 'wait') return inspectWait('INSERT');
                      window.__flowgenInsertLastTap = now;
                      if (closed === true) return 'INSERT_DIALOG_RESET';
                    }
                    return 'INSERT_WAIT_ASSETS';
                  }
                  window.__flowgenDialogEmptyPolls = 0;
                  // Inspect identity first: only tap the photo whose name matches
                  // the uploaded file. Fall back to the newest asset only after
                  // ~20 inspections found no name match (Flow may rename files).
                  if (!named.length) {
                    window.__flowgenNoNamePolls = (window.__flowgenNoNamePolls || 0) + 1;
                    // File tidak ada di daftar aset MAUPUN di project dan tidak sedang
                    // diproses → upload sebelumnya gagal. Jangan buka-tutup daftar aset
                    // berulang: tutup dialog lalu upload ulang di halaman project.
                    if (window.__flowgenNoNamePolls > 20 && !tileNamed && !spinning && elapsed > 45000) {
                      return closeThenReupload('file ' + currentName + ' tidak ada di project', [currentName]);
                    }
                    if (window.__flowgenNoNamePolls <= 20) {
                      window.__flowgenLastInspect = {t: now, label: kindWord + currentName, ok: false,
                        reason: 'nama file belum terlihat di daftar aset', desc: assetItems.length + ' aset', x: 0, y: 0};
                      return inspectWait('INSERT');
                    }
                  } else {
                    window.__flowgenNoNamePolls = 0;
                  }
                  // Aset masih "Uploading"/diproses: belum bisa dipasang ke prompt.
                  // Tunggu (inspeksi ulang) sampai siap — maks. 4 menit sejak upload.
                  const stillUploading = /(^| )(uploading|mengunggah|processing|memproses)( |$)/.test(labelOf(target))
                    || !!target.querySelector(spinSel);
                  if (stillUploading && elapsed < 240000) {
                    window.__flowgenLastInspect = {t: now, label: kindWord + currentName, ok: false,
                      reason: 'aset masih diunggah Google Flow — menunggu siap', desc: Math.round(elapsed / 1000) + ' dtk sejak upload', x: 0, y: 0};
                    window.__flowgenInsertLastTap = now - 1200;
                    return inspectWait('INSERT');
                  }
                  const tr = target.getBoundingClientRect();
                  if (tr.top < 0 || tr.bottom > window.innerHeight) {
                    try { target.scrollIntoView({block: 'center'}); } catch (err) {}
                    window.__flowgenInsertLastTap = now - 1200;
                    return 'INSERT_WAIT_REACT';
                  }
                  const nextTaps = (window.__flowgenInsertTaps || 0) + 1;
                  if (nextTaps > 6) {
                    // Photo taps did not insert → close the dialog and start the
                    // + → photo cycle again from a clean state.
                    const closed = closeAddDialog();
                    if (closed === 'wait') return inspectWait('INSERT');
                    window.__flowgenInsertTaps = 0;
                    window.__flowgenInsertLastTap = now;
                    if (closed === true) return 'INSERT_DIALOG_RESET';
                    if (promptAddBtn && addExpanded) {
                      const cc = window.__fgInspect(promptAddBtn, 'tombol X dialog aset');
                      if (cc.ok) {
                        window.__fgMark(promptAddBtn, cc.label);
                        return 'NATIVE_TAP|' + cc.x + '|' + cc.y + '|INSERT_CLOSE';
                      }
                      if (cc.forceable) tapSequence(promptAddBtn);
                    }
                    return 'INSERT_DIALOG_RESET';
                  }
                  // Alternate between the photo row (button.asset-item) and the
                  // photo thumbnail image; from tap 5 also add a synthetic click.
                  const img = target.querySelector('.asset-thumbnail-image') || target.querySelector('img')
                    || target.querySelector('.asset-thumbnail');
                  const el = (nextTaps % 2 === 0 && img) ? img : target;
                  const chk = window.__fgInspect(el, kindWord + currentName + ' (' + (inserted.length + 1) + '/' + expected.length + ')');
                  if (!chk.ok && !chk.forceable) return inspectWait('INSERT');
                  window.__flowgenPendingName = currentName;
                  window.__flowgenChipsBeforeTap = chipsNow;
                  window.__flowgenInsertTaps = nextTaps;
                  window.__flowgenInsertLastTap = now;
                  window.__flowgenInsertEverTapped = true;
                  if (!chk.ok) {
                    tapSequence(target);
                    return 'INSERT_ASSET_JS_TAPPED';
                  }
                  // Satu jenis ketukan per percobaan (bukan JS + native sekaligus):
                  // ketukan ganda bisa jatuh ke tile project setelah dialog tertutup
                  // dan membuka halaman detail aset.
                  if (nextTaps >= 5 && nextTaps % 2 === 1) {
                    tapSequence(target);
                    return 'INSERT_ASSET_JS_TAPPED';
                  }
                  window.__fgMark(el, chk.label);
                  return 'NATIVE_TAP|' + chk.x + '|' + chk.y + '|INSERT_ASSET';
                }

                // Dialog closed → press the PROMPT "+" (mode Frames: slot frame) to open the asset dialog.
                if (!insertTrigger) return framesMode ? 'FRAME_SLOT_NOT_FOUND' : 'PROMPT_ADD_BUTTON_NOT_FOUND';
                if (document.activeElement === editor && !window.__flowgenBlurred) {
                  // Close the soft keyboard first so the + doesn't move under the tap.
                  window.__flowgenBlurred = true;
                  try { editor.blur(); } catch (err) {}
                  window.__flowgenInsertLastTap = now - 1000;
                  return 'INSERT_WAIT_REACT';
                }
                const ar = insertTrigger.getBoundingClientRect();
                if (ar.width < 1 || ar.height < 1) return framesMode ? 'FRAME_SLOT_NOT_FOUND' : 'PROMPT_ADD_BUTTON_NOT_FOUND';
                if (ar.top < 0 || ar.bottom > window.innerHeight) {
                  try { insertTrigger.scrollIntoView({block: 'center'}); } catch (err) {}
                  window.__flowgenInsertLastTap = now - 1200;
                  return 'INSERT_WAIT_REACT';
                }
                // Inspect the prompt + / frame slot (identity, visible, enabled, not
                // covered, stable) before touching it.
                const addChk = window.__fgInspect(insertTrigger, insertTriggerLabel);
                if (!addChk.ok && !addChk.forceable) return inspectWait('INSERT');
                window.__flowgenAddTaps = (window.__flowgenAddTaps || 0) + 1;
                window.__flowgenInsertLastTap = now;
                if (!addChk.ok || window.__flowgenAddTaps % 3 === 0) {
                  tapSequence(insertTrigger);
                  return 'INSERT_ADD_JS_TAPPED';
                }
                window.__fgMark(insertTrigger, addChk.label);
                return 'NATIVE_TAP|' + addChk.x + '|' + addChk.y + '|INSERT_ADD';
              }
              // ===== END INSERT PHASE =================================================

              // Reference upload starts from the plus button INSIDE the prompt
              // composer, not the separate media/library button at the top or sidebar.
              const addButton = document.querySelector('button.add-menu-trigger[aria-label="Tambahkan bahan ke kotak perintah"]')
                || document.querySelector('button.add-menu-trigger')
                || controls.find(e => {
                  const l = norm(e.getAttribute('aria-label'));
                  return l === 'tambahkan bahan ke kotak perintah'
                    || l.includes('add material')
                    || l.includes('add media')
                    || l.includes('add to prompt');
                })
                // Mode Frames tanpa tombol + prompt: unggah lewat slot frame awal.
                || (framesMode ? (frameTarget || startSlot) : null);
              if (!addButton) return framesMode ? 'FRAME_SLOT_NOT_FOUND' : 'PROMPT_ADD_BUTTON_NOT_FOUND';

              const menuOpen = addButton.getAttribute('aria-expanded') === 'true';

              // addDialog / findCloseIn / closeAddDialog are hoisted above.
              const findUploadIn = (root) => {
                if (!root) return null;
                return Array.from(root.querySelectorAll('button,[role="button"]'))
                  .filter(visible)
                  .find(b => {
                    const aria = norm(b.getAttribute('aria-label') || '');
                    const text = norm((b.innerText || '') + ' ' + (b.textContent || ''));
                    const icons = Array.from(b.querySelectorAll('mat-icon,.mat-icon'))
                      .map(i => norm(i.textContent)).join(' ');
                    return aria === 'upload media'
                      || aria.includes('upload')
                      || text === 'upload'
                      || text.includes('upload media')
                      || icons.includes('drive_folder_upload')
                      || icons === 'upload';
                  }) || null;
              };
              const uploadBtn = findUploadIn(addDialog)
                || (menuOpen ? findUploadIn(addButton.parentElement && addButton.parentElement.parentElement) : null)
                || controls.find(e => {
                  if (e === addButton || !visible(e)) return false;
                  const label = labelOf(e);
                  const role = norm(e.getAttribute('role'));
                  return (role === 'menuitem' || e.tagName === 'BUTTON' || role === 'button')
                    && (label.includes('upload') || label.includes('unggah'));
                });

              // Dialog open (or + menu open) with no asset yet → press Upload.
              if (uploadBtn && (addDialog || menuOpen)) {
                const upChk = window.__fgInspect(uploadBtn, 'tombol Upload media');
                if (!upChk.ok && !upChk.forceable) return inspectWait('UPLOAD');
                window.__flowgenPromptUploadOptionClicked = true;
                if (!window.__flowgenUploadOptionJsTapped || !upChk.ok) {
                  window.__flowgenUploadOptionJsTapped = true;
                  tapSequence(uploadBtn);
                  return 'UPLOAD_OPTION_JS_TAPPED';
                }
                window.__fgMark(uploadBtn, upChk.label);
                return 'NATIVE_TAP|' + upChk.x + '|' + upChk.y + '|UPLOAD';
              }
              window.__flowgenUploadOptionJsTapped = false;

              if (window.__flowgenPromptUploadOptionClicked) return 'WAITING_FOR_NATIVE_FILE_CHOOSER';

              if (!menuOpen) {
                const addChk0 = window.__fgInspect(addButton, 'tombol + prompt');
                if (!addChk0.ok && !addChk0.forceable) return inspectWait('UPLOAD');
                if (!window.__flowgenAddBtnJsTapped || !addChk0.ok) {
                  window.__flowgenAddBtnJsTapped = true;
                  tapSequence(addButton);
                  return 'ADD_BTN_JS_TAPPED';
                }
                window.__fgMark(addButton, addChk0.label);
                return 'NATIVE_TAP|' + addChk0.x + '|' + addChk0.y + '|ADD';
              }
              window.__flowgenAddBtnJsTapped = false;

              if (window.__flowgenRefsFed) return 'REFS_FED_WAITING';
              return 'PROMPT_ADD_MENU_WAITING';
            })();
        """.trimIndent()
        setTaskStatus(
            "Mengunggah referensi",
            "Mengunggah file ke aset Google Flow, memilih aset, lalu memverifikasi pemasangannya pada kotak prompt…"
        )
        webView.evaluateJavascript(inspectorJs + script) { raw ->
            val state = raw?.trim('"').orEmpty()
            if (state != "UPLOAD_CONSENT_REQUIRED") {
                awaitingManualAction = false
                consentManualWaits = 0
            }
            when (state) {
                "UPLOAD_CONSENT_REQUIRED" -> {
                    // Fallback only: the consent card was present but the agree
                    // button could not be found/clicked automatically. Wait for
                    // the user instead of stalling silently.
                    awaitingManualAction = true
                    consentManualWaits += 1
                    revealFlowForManualTouch(required = true)
                    taskResumeUploadView?.visibility = View.VISIBLE
                    setTaskStatus(
                        "Persetujuan upload diperlukan",
                        "Kartu persetujuan hak penggunaan muncul tetapi tombol “Saya setuju, jangan tampilkan lagi” belum dapat diklik otomatis. Ketuk tombol tersebut pada halaman Flow, lalu tekan LANJUTKAN UPLOAD bila diminta.",
                        true
                    )
                    if (consentManualWaits < 400) {
                        handler.postDelayed({ uploadFlowReferences(0) }, 300L)
                    } else {
                        setTaskStatus("Persetujuan belum diberikan", "Batas waktu persetujuan tercapai. Setujui kartu pada halaman Flow lalu jalankan generate kembali.", false)
                    }
                }
                "MANUAL_GENERATED" -> {
                    if (!generationSubmitted) {
                        generationSubmitted = true
                        submittedExactModelVerified = false
                        referenceFlowModelUsed = false
                        referenceFlowQuotedCredits = -1
                        referenceFlowDuration = -1
                        clearReferenceConsent()
                        persistTaskState()
                        taskResumeUploadView?.visibility = View.GONE
                        setTaskStatus("Generate terdeteksi", "Hasil generate baru untuk prompt ini muncul di project Google Flow — upload dihentikan, memantau & mengunduh hasil…")
                        monitorGenerationCompletion()
                    }
                }
                "REFERENCES_VERIFIED" -> {
                    taskResumeUploadView?.visibility = View.GONE
                    setTaskStatus("Referensi berhasil diverifikasi", "Semua " + taskReferenceNames.size + " file sudah terpasang pada kotak prompt Google Flow.")
                    configureFlowSettings(0)
                }
                "ASSET_PICKED_WAITING", "ASSET_UPLOADING" -> {
                    // Photo is still uploading/processing inside Google Flow. Do NOT
                    // tap it — pausing here (≥60s, enforced in JS) lets the upload
                    // finish so the attachment can succeed afterwards.
                    setTaskStatus(
                        "Mengunggah referensi",
                        "Menunggu proses upload Google Flow selesai (min. 1 menit) sebelum menyisipkan foto ke kotak prompt…"
                    )
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    else setTaskStatus(
                        "Upload referensi gagal",
                        "Proses upload melebihi batas waktu. Generate dihentikan — jalankan generate ulang.",
                        false
                    )
                }
                "UPLOAD_CONSENT_CLICKED" -> {
                    consentPolls += 1
                    setTaskStatus(
                        "Persetujuan upload diklik otomatis",
                        "Kartu “Rights to use” sudah disetujui (I agree, do not show again) setelah tombolnya lolos inspeksi — kartu tidak muncul lagi dan upload dilanjutkan…"
                    )
                    // Tidak memakan jatah attempt upload: lanjut ke step berikutnya
                    // (inspeksi upload / + prompt) dengan attempt yang sama.
                    if (consentPolls < 400) handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 700L)
                    else setTaskStatus("Kartu persetujuan terus muncul", "Google Flow terus menampilkan kartu persetujuan. Setujui kartu secara manual lalu jalankan generate kembali.", false)
                }
                "ASSET_SELECTED", "PROMPT_RESTORED", "ASSET_DIALOG_CLOSING" -> {
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    else setTaskStatus("Menunggu konfirmasi Google Flow", "Google Flow belum menyelesaikan pemasangan referensi. Generate tidak dijalankan.", false)
                }
                "REFS_FED_WAITING" -> {
                    // Files are inside Chromium; give Flow time to attach them. If
                    // nothing appears, unlock the upload path so the chooser can run again.
                    if (attempt == 25 || attempt == 55) {
                        allowReferenceRefeed = true
                        webView.evaluateJavascript(
                            "window.__flowgenRefsFed=false;window.__flowgenPromptUploadOptionClicked=false;window.__flowgenAssetClickDone={};window.__flowgenAssetNativeTried=false;window.__flowgenAssetNativeCount=0;window.__flowgenAssetCloseTried=false;window.__flowgenDlgCloseDone=false;window.__flowgenAssetPickStart=0;window.__flowgenUploadStart=0;document.querySelectorAll('[data-flowgen-asset-picked]').forEach(function(el){el.removeAttribute('data-flowgen-asset-picked');});'RETRY';",
                            null
                        )
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    } else if (attempt < 120) {
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    } else {
                        setTaskStatus(
                            "File referensi belum masuk",
                            "File sudah dikirim ke Google Flow tetapi tidak muncul di kotak prompt. Coba unggah ulang referensi dari layar Generate.",
                            false
                        )
                    }
                }
                "WAITING_FOR_NATIVE_FILE_CHOOSER" -> {
                    // The chooser should open right after the upload tap. If it does
                    // not, clear the latch so the + / upload path can run again.
                    if (attempt >= 10 && attempt % 10 == 0) {
                        webView.evaluateJavascript(
                            "window.__flowgenPromptUploadOptionClicked=false;" +
                                "window.__flowgenAddBtnJsTapped=false;" +
                                "window.__flowgenUploadOptionJsTapped=false;" +
                                "window.__flowgenAssetNativeTried=false;'UNLOCKED';",
                            null
                        )
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    } else if (attempt < 120) {
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    } else {
                        setTaskStatus(
                            "Pemilih file tidak terbuka",
                            "Google Flow tidak memanggil pemilih file Android. Jalankan generate ulang atau unggah referensi manual.",
                            false
                        )
                    }
                }
                "ASSET_SELECTION_WAITING" -> {
                    // Asset was tapped but did not insert — close the add-menu
                    // overlay (commits pick / un-sticks + button), then un-pick
                    // and retry the whole selection.
                    if (attempt == 8) {
                        webView.evaluateJavascript(
                            "(function(){var d=document.querySelector('[role=\"dialog\"].mobile-overlay')||document.querySelector('[role=\"dialog\"]');if(!d)return 'NO_DLG';var b=Array.from(d.querySelectorAll('button')).find(function(x){var t=(x.innerText||'')+' '+(x.getAttribute('aria-label')||'');return /close|tutup|dismiss/i.test(t);});if(b){b.click();return 'CLOSED';}return 'NO_BTN';})();",
                            null
                        )
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 600L)
                    } else if (attempt == 20 || attempt == 55) {
                        webView.evaluateJavascript(
                            "document.querySelectorAll('[data-flowgen-asset-picked]').forEach(function(el){el.removeAttribute('data-flowgen-asset-picked');});" +
                                "window.__flowgenAssetNativeTried=false;window.__flowgenAssetNativeCount=0;window.__flowgenAssetCloseTried=false;window.__flowgenDlgCloseDone=false;window.__flowgenAssetPickStart=0;window.__flowgenUploadStart=0;'RETRY_ASSET';",
                            null
                        )
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    } else if (attempt < 120) {
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    } else {
                        setTaskStatus(
                            "Foto belum masuk ke prompt",
                            "Aset sudah dipilih tetapi belum masuk ke kotak prompt. Ketuk aset " + taskReferenceNames.firstOrNull().orEmpty() + " secara manual di panel Flow, lalu tekan LANJUTKAN UPLOAD.",
                            false
                        )
                    }
                }
                "ASSET_PAGE_BACK" -> {
                    // Halaman detail aset terbuka (ketukan jatuh ke tile project):
                    // sudah kembali ke project — inspeksi ulang kotak prompt.
                    assetPageBacks += 1
                    setTaskStatus(
                        "Kembali ke project",
                        "Halaman detail aset terbuka tanpa sengaja — FLOWGEN menekan tombol kembali lalu memeriksa ulang kotak prompt…"
                    )
                    if (assetPageBacks < 20) handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 1200L)
                    else setTaskStatus("Tidak bisa kembali ke project", "Halaman detail aset terus terbuka. Tekan kembali di Flow lalu jalankan generate ulang.", false)
                }
                "PROMPT_EDITOR_WAIT", "PROMPT_COMPOSER_NOT_FOUND" -> {
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    else setTaskStatus("Blok prompt belum terverifikasi", "FLOWGEN tidak dapat memastikan teks prompt tetap terisi setelah memilih foto.", false)
                }
                "PROMPT_ADD_MENU_OPENED" -> {
                    setTaskStatus("Menu referensi terbuka", "Memeriksa pilihan Upload pada menu tombol + prompt…")
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    else setTaskStatus("Menu referensi tidak terbuka", "Tombol + prompt tidak membuka menu. Generate dihentikan.", false)
                }
                "PROMPT_ADD_MENU_WAITING" -> {
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    else setTaskStatus("Opsi upload tidak ditemukan", "Menu + prompt terbuka, tetapi opsi Upload belum terdeteksi. Generate dihentikan.", false)
                }
                "PROMPT_UPLOAD_OPTION_CLICKED" -> {
                    setTaskStatus("Membuka pemilih file", "Opsi upload dari menu + prompt dipilih. Menunggu pemilih file Android…")
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    else setTaskStatus("Pemilih file Android tidak terbuka", "Opsi upload prompt sudah dipilih, tetapi Android tidak memanggil file chooser. Generate dihentikan.", false)
                }
                "ADD_BTN_JS_TAPPED" -> {
                    setTaskStatus("Menekan tombol + referensi", "Membuka menu tambah bahan di kotak prompt…")
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    else setTaskStatus("Menu referensi tidak terbuka", "Tombol + prompt tidak membuka menu. Generate dihentikan.", false)
                }
                "UPLOAD_OPTION_JS_TAPPED" -> {
                    setTaskStatus("Memilih opsi upload", "Menu referensi terbuka — memilih Upload…")
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                    else setTaskStatus("Opsi upload tidak ditemukan", "Menu + prompt terbuka, tetapi opsi Upload belum terdeteksi. Generate dihentikan.", false)
                }
                "INSERT_WAIT_REACT" -> continueInsertPhase(
                    attempt, 600L, "Menyisipkan foto ke prompt",
                    "Menunggu Google Flow merespons ketukan sebelumnya…"
                )
                "INSERT_WAIT_ASSETS" -> continueInsertPhase(
                    attempt, 700L, "Membuka daftar aset",
                    "Dialog aset terbuka — menunggu foto yang diunggah tampil…"
                )
                "INSERT_DIALOG_RESET" -> continueInsertPhase(
                    attempt, 1200L, "Mengulang penyisipan foto",
                    "Foto belum masuk — menutup dialog lalu menekan + prompt dan foto lagi…"
                )
                "INSERT_ASSET_JS_TAPPED" -> continueInsertPhase(
                    attempt, 900L, "Menekan foto yang diunggah",
                    "Mengetuk foto " + taskReferenceNames.firstOrNull().orEmpty() + " langsung pada elemennya agar masuk ke kotak prompt…"
                )
                "INSERT_ADD_JS_TAPPED" -> continueInsertPhase(
                    attempt, 900L, "Menekan tombol + prompt",
                    "Membuka dialog Tambahkan aset ke project dari tombol + di blok prompt…"
                )
                "INSERT_REUPLOAD" -> {
                    allowReferenceRefeed = true
                    setTaskStatus("Mengunggah ulang referensi", "Foto tidak muncul di Google Flow setelah 4 menit — mengunggah ulang…")
                    handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 300L)
                }
                "FRAME_SLOT_NOT_FOUND" -> {
                    setTaskStatus("Mencari slot Frames", "Menunggu slot frame awal/akhir tampil di kotak prompt Google Flow (mode Frames)…")
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    else setTaskStatus("Slot frame tidak ditemukan", "Mode Frames aktif tetapi slot frame awal/akhir tidak terdeteksi di kotak prompt. Kirim laporan INSPEK agar dapat diperbaiki.", false)
                }
                "PROMPT_ADD_BUTTON_NOT_FOUND" -> {
                    if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    else setTaskStatus("Tombol + prompt tidak ditemukan", "Google Flow belum menampilkan tombol Tambahkan bahan ke kotak perintah.", false)
                }
                else -> {
                    val response = raw?.trim('"').orEmpty()
                    val tapLabel = response.split("|").getOrNull(3).orEmpty()
                    if (response.startsWith("INSPECT_WAIT|")) {
                        // Inspection did not pass yet (covered, moving, disabled,
                        // wrong file…) — do NOT act; re-inspect shortly.
                        val parts = response.split("|")
                        val phase = parts.getOrNull(1).orEmpty()
                        val what = parts.getOrNull(2).orEmpty().ifBlank { "elemen" }
                        val why = parts.drop(3).joinToString("|").ifBlank { "memeriksa" }
                        val title = "Inspeksi: $what"
                        val detail = "Belum ditekan — $why. FLOWGEN memeriksa ulang sebelum bertindak…"
                        if (phase == "INSERT") {
                            continueInsertPhase(attempt, 450L, title, detail)
                        } else if (phase == "COOKIE") {
                            consentPolls += 1
                            setTaskStatus("Inspeksi bilah cookie", "Bilah cookie Google menutupi halaman — $what: $why. Disetujui otomatis lalu halaman diinspeksi ulang…")
                            if (consentPolls < 400) handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 300L)
                            else setTaskStatus("Bilah cookie tidak tertutup", "Tombol “Setuju” pada bilah cookie Google tidak dapat diklik otomatis. Ketuk Setuju di halaman Flow secara manual.", false)
                        } else if (phase == "CONSENT") {
                            consentPolls += 1
                            setTaskStatus("Inspeksi kartu persetujuan", "Kartu “Rights to use” terdeteksi — $what: $why. Diklik otomatis begitu tombolnya terlihat & stabil…")
                            if (consentPolls < 400) handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 250L)
                            else setTaskStatus("Inspeksi persetujuan tidak lolos", "Tombol “I agree” pada kartu persetujuan tidak dapat diklik otomatis. Setujui kartu pada halaman Flow secara manual.", false)
                        } else if (attempt < 160) {
                            setTaskStatus(title, detail)
                            handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 200L)
                        } else {
                            setTaskStatus(title, "Inspeksi tidak lolos: $why. Tindakan dibatalkan agar tidak menekan elemen yang salah.", false)
                        }
                    } else if (response.startsWith("INSERT_REUPLOAD|")) {
                        val parts = response.split("|")
                        val why = parts.getOrNull(1).orEmpty()
                        refeedOnlyIndices = parts.getOrNull(2).orEmpty().split(",")
                            .mapNotNull { it.trim().toIntOrNull() }
                            .filter { it in taskReferenceUris.indices }
                            .toSet()
                        allowReferenceRefeed = true
                        val which = if (refeedOnlyIndices.isNotEmpty() && refeedOnlyIndices.size < taskReferenceUris.size)
                            refeedOnlyIndices.sorted().joinToString(", ") { taskReferenceNames.getOrNull(it).orEmpty() }
                        else "semua file"
                        setTaskStatus("Mengunggah ulang referensi", "Upload sebelumnya gagal ($why). Halaman project sudah bersih — mengunggah ulang $which…")
                        handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, 600L)
                    } else if (response.startsWith("UPLOAD_NEW_PROJECT|")) {
                        val why = response.substringAfter("|")
                        if (uploadProjectAttempts >= MAX_UPLOAD_PROJECTS) {
                            val msg = "Upload referensi gagal: Google Flow terus menolak file ($why) setelah 3x upload di " +
                                "$uploadProjectAttempts project. Coba video/foto lain (format MP4 H.264, durasi pendek) lalu jalankan generate kembali."
                            updateGenerationHistoryFailure(msg)
                            setTaskStatus("Upload referensi gagal", msg, false)
                        } else {
                            restartInNewProject(why)
                        }
                    } else if (response.startsWith("UPLOAD_FAILED_FINAL|")) {
                        val why = response.substringAfter("|")
                        setTaskStatus(
                            "Upload referensi gagal",
                            "Google Flow menolak/gagal mengunggah file setelah 3x upload ulang ($why). Coba video/foto lain (tanpa wajah orang nyata) lalu jalankan generate kembali.",
                            false
                        )
                    } else if (response.startsWith("INSERT_INSPECT_UPLOAD|")) {
                        // No fixed pause: inspect every 5 s until the uploaded photo
                        // really exists in Flow, then inspection stops and + → photo runs.
                        val parts = response.split("|")
                        val n = parts.getOrNull(1)?.toIntOrNull() ?: 0
                        val why = parts.drop(2).joinToString("|")
                        val projectNote = if (uploadProjectAttempts > 1) " (project $uploadProjectAttempts/$MAX_UPLOAD_PROJECTS)" else ""
                        continueInsertPhase(
                            attempt, 1500L, "Inspeksi hasil upload #$n",
                            "Halaman project diinspeksi terus sampai upload berhasil atau gagal — $why.$projectNote"
                        )
                    } else if (response.startsWith("NATIVE_TAP|") && tapLabel.startsWith("INSERT_")) {
                        val parts = response.split("|")
                        val x = parts.getOrNull(1)?.toFloatOrNull()
                        val y = parts.getOrNull(2)?.toFloatOrNull()
                        if (x != null && y != null) {
                            dispatchNativeFlowTap(x, y)
                            when (tapLabel) {
                                "INSERT_ADD" -> continueInsertPhase(
                                    attempt, 900L, "Menekan tombol + prompt",
                                    "Membuka dialog Tambahkan aset ke project dari tombol + di blok prompt…"
                                )
                                "INSERT_ASSET" -> continueInsertPhase(
                                    attempt, 900L, "Menekan foto yang diunggah",
                                    "Mengetuk foto " + taskReferenceNames.firstOrNull().orEmpty() + " agar masuk ke kotak prompt…"
                                )
                                else -> continueInsertPhase(
                                    attempt, 1200L, "Mengulang penyisipan foto",
                                    "Menutup dialog aset lalu mengulang + prompt → foto…"
                                )
                            }
                        } else {
                            setTaskStatus("Koordinat kontrol tidak valid", "Sistem tidak dapat menentukan posisi tombol + / foto.", false)
                        }
                    } else if (response.startsWith("NATIVE_TAP|") || response.startsWith("PROMPT_ADD_NATIVE_TAP|")) {
                        val parts = response.split("|")
                        val x = parts.getOrNull(1)?.toFloatOrNull()
                        val y = parts.getOrNull(2)?.toFloatOrNull()
                        if (x != null && y != null) {
                            setTaskStatus("Menekan kontrol referensi", "Mengirim sentuhan Android langsung ke tombol upload di dalam blok prompt…")
                            dispatchNativeFlowTap(x, y)
                            if (attempt < 120) handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 550L)
                            else setTaskStatus("Menu referensi tidak terbuka", "Tombol + prompt tidak membuka menu. Generate dihentikan.", false)
                        } else {
                            setTaskStatus("Koordinat kontrol tidak valid", "Sistem tidak dapat menentukan posisi tombol upload.", false)
                        }
                    } else if (attempt < 120) {
                        handler.postDelayed({ uploadFlowReferences(attempt + 1) }, 300L)
                    } else {
                        setTaskStatus("Upload referensi gagal", "Kontrol upload Google Flow tidak ditemukan atau file tidak dapat dipasang. Generate dihentikan.", false)
                    }
                }
            }
        }
    }

    /**
     * Keeps polling the post-upload insert phase (prompt + → tap uploaded photo)
     * on its own budget so the ≥60 s upload pause never exhausts `attempt`.
     */
    private fun continueInsertPhase(attempt: Int, delayMs: Long, title: String, detail: String) {
        insertPolls += 1
        if (insertPolls < 600) {
            setTaskStatus(title, detail)
            handler.postDelayed({ uploadFlowReferences(attempt.coerceAtLeast(1)) }, delayMs)
        } else {
            taskResumeUploadView?.visibility = View.VISIBLE
            setTaskStatus(
                "Foto belum masuk ke prompt",
                "FLOWGEN sudah menekan + prompt dan foto berulang kali tetapi Google Flow belum memasukkannya. Ketuk + lalu foto " +
                    taskReferenceNames.firstOrNull().orEmpty() + " secara manual, lalu tekan LANJUTKAN UPLOAD.",
                false
            )
        }
    }

    /**
     * Sends a real Android touch sequence to a DOM-confirmed Google Flow control.
     * Coordinates are CSS viewport pixels returned by getBoundingClientRect().
     * This bypasses Angular Material's occasional rejection of synthetic DOM clicks.
     */
    private fun dispatchNativeFlowTap(cssX: Float, cssY: Float) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        runOnUiThread {
            if (isFinishing || isDestroyed || !::webView.isInitialized) return@runOnUiThread
            // FINAL INSPECTION right before touching: re-find the element the
            // script marked, re-run the hit test at its CURRENT centre and use
            // those fresh coordinates. If anything now covers it (or it moved
            // away / disappeared) the touch is skipped instead of landing on the
            // wrong control. Also maps CSS px → view px via the real viewport.
            val viewportScript = "(function(){var w=window.innerWidth,h=window.innerHeight;" +
                "var el=document.querySelector('[data-flowgen-tap]');" +
                "if(!el||!el.isConnected)return 'BLOCK,'+w+','+h+',target sudah hilang dari layar';" +
                "if(!window.__fgInspect)return 'LEGACY,'+w+','+h;" +
                "var r=window.__fgInspect(el,el.getAttribute('data-flowgen-tap'),{stableMs:0});" +
                "if(!r.ok)return 'BLOCK,'+w+','+h+','+(r.label+': '+r.reason).split(',').join(' ');" +
                "return 'OK,'+w+','+h+','+r.x+','+r.y;})()"
            webView.evaluateJavascript(viewportScript) { raw ->
                if (isFinishing || isDestroyed || !::webView.isInitialized) return@evaluateJavascript
                val parts = raw?.trim('"')?.split(",")
                val verdict = parts?.getOrNull(0).orEmpty()
                if (verdict == "BLOCK") {
                    val why = parts?.drop(3)?.joinToString(" ").orEmpty()
                    setTaskStatus("Inspeksi akhir: sentuhan dibatalkan", "$why — FLOWGEN tidak menekan dan akan memeriksa ulang.")
                    return@evaluateJavascript
                }
                val cssW = parts?.getOrNull(1)?.toFloatOrNull() ?: 0f
                val cssH = parts?.getOrNull(2)?.toFloatOrNull() ?: 0f
                val freshX = if (verdict == "OK") parts?.getOrNull(3)?.toFloatOrNull() else null
                val freshY = if (verdict == "OK") parts?.getOrNull(4)?.toFloatOrNull() else null
                val tapX = freshX ?: cssX
                val tapY = freshY ?: cssY
                val viewW = webView.width.toFloat()
                val viewH = webView.height.toFloat()
                val x: Float
                val y: Float
                if (cssW > 1f && cssH > 1f && viewW > 1f && viewH > 1f) {
                    x = tapX * (viewW / cssW)
                    y = tapY * (viewH / cssH)
                } else {
                    val density = resources.displayMetrics.density
                    x = tapX * density
                    y = tapY * density
                }
                val xC = x.coerceIn(1f, (viewW - 2f).coerceAtLeast(1f))
                val yC = y.coerceIn(1f, (viewH - 2f).coerceAtLeast(1f))
                val wasClickable = webView.isClickable
                val wasFocusable = webView.isFocusable
                val wasFocusableInTouchMode = webView.isFocusableInTouchMode
                webView.isClickable = true
                webView.isFocusable = true
                webView.isFocusableInTouchMode = true
                webView.requestFocus()
                val downTime = android.os.SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, xC, yC, 0)
                down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try {
                    webView.dispatchTouchEvent(down)
                } finally {
                    down.recycle()
                }
                // Lift the finger ~70 ms later like a real tap — an UP delivered in
                // the same frame as DOWN is sometimes dropped by Angular/CDK
                // handlers (the prompt + and asset rows ignored such taps).
                handler.postDelayed({
                    if (isFinishing || isDestroyed || !::webView.isInitialized) return@postDelayed
                    val upTime = android.os.SystemClock.uptimeMillis()
                    val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, xC, yC, 0)
                    up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try {
                        webView.dispatchTouchEvent(up)
                    } finally {
                        up.recycle()
                        webView.isClickable = wasClickable
                        webView.isFocusable = wasFocusable
                        webView.isFocusableInTouchMode = wasFocusableInTouchMode
                    }
                }, 70L)
            }
        }
    }

    /** ±75 dtk inspeksi setelan (poll 200–600 ms) — cukup untuk menunggu tiap target step terlihat. */
    private val SETTINGS_MAX_POLLS = 300

    private fun clearReferenceConsent(resetPage: Boolean = true) {
        referenceConsentEpoch += 1
        referenceApprovalInFlight = false
        referenceConsentTask = ""
        referenceConsentToken = ""
        referenceConsentCredits = -1
        referenceConsentDuration = -1
        referenceApprovalDialog?.dismiss()
        referenceApprovalDialog = null
        if (resetPage && ::webView.isInitialized && !isDestroyed) {
            webView.evaluateJavascript("window.__fgFlowVideo && window.__fgFlowVideo.reset();", null)
        }
    }

    /** The page supplies no model identity in the inspected reference-only layout.
     * Never turn that absence into Omni confirmation: ask the user in native UI,
     * then revalidate the short-lived JS quote/parameters/chips before any click.
     */
    private fun requestReferenceModelApproval() {
        if (isFinishing || isDestroyed || generationSubmitted || referenceApprovalDialog != null || referenceApprovalInFlight || referenceConsentInterrupted) return
        if (!browserResumed || batchIndex >= 0) {
            setTaskStatus("Konfirmasi Flow memerlukan layar aktif", "Flow tidak menampilkan model untuk referensi video. Persetujuan setelan/biaya hanya tersedia untuk satu tugas Motion di layar aktif, bukan batch otomatis. Generate tidak dikirim.", false)
            return
        }
        referenceApprovalInFlight = true
        val requestEpoch = referenceConsentEpoch
        val requestTask = taskId
        val requestBatch = batchGeneration
        webView.evaluateJavascript("JSON.stringify(window.__fgFlowVideo && window.__fgFlowVideo.proposal())") quoteResult@{ raw ->
            if (isFinishing || isDestroyed || !browserResumed || generationSubmitted || taskId != requestTask || batchGeneration != requestBatch || referenceConsentEpoch != requestEpoch) return@quoteResult
            referenceApprovalInFlight = false
            val quote = runCatching {
                JSONObject(org.json.JSONTokener(raw.orEmpty()).nextValue() as String)
            }.getOrNull()
            val credits = quote?.optInt("credits", -1) ?: -1
            val observedDuration = quote?.optInt("duration", -1) ?: -1
            val token = quote?.optString("token").orEmpty()
            val valid = quote != null && token.length in 1..96 && quote.optString("task") == taskId &&
                quote.optString("requestedModel") == taskModel && quote.optString("ratio") == taskRatio &&
                quote.optString("resolution") == taskResolution && quote.optInt("requestedDuration", -1) == taskDuration.toIntOrNull() &&
                quote.optString("durationSource") == "ingredient" &&
                quote.optInt("output") == taskOutputCount && !quote.optBoolean("modelVerified", true) &&
                FlowReferencePolicy.canOffer(taskMotion, taskType.equals("VIDEO", true), taskVideoMode, taskModel,
                    taskOutputCount, taskDuration.toIntOrNull() ?: 0, taskVideoReferenceCount > 0, browserResumed && batchIndex < 0, credits, observedDuration)
            if (!valid) {
                setTaskStatus("Model referensi tidak dapat diverifikasi", "Flow tidak menampilkan nama model. Persetujuan hanya tersedia untuk Motion x1 di browser aktif dengan parameter dan biaya yang terbaca. Generate tidak dikirim.", false)
                return@quoteResult
            }
            fun cancel() {
                if (isFinishing || isDestroyed) return
                referenceConsentInterrupted = true
                clearReferenceConsent()
                setTaskStatus("Generate dibatalkan", "Tidak ada persetujuan memakai setelan Flow tanpa identitas model. Generate tidak dikirim.", false)
            }
            setTaskStatus("Konfirmasi setelan Flow diperlukan", "Output x1, durasi Flow $observedDuration detik (diminta $taskDuration detik), $credits credit. Nama model tidak ditampilkan; menunggu persetujuan Anda sebelum Generate.")
            // Regular generation hides its WebView too. Required consent must be
            // visible even there; this does not enable unattended/bulk approval.
            setHeadlessHidden(false)
            referenceApprovalDialog = AlertDialog.Builder(this)
                .setTitle(if (observedDuration != taskDuration.toIntOrNull()) "Durasi dan model Flow perlu konfirmasi" else "Nama model tidak ditampilkan")
                .setMessage(FlowReferencePolicy.explanation(taskModel, taskRatio, taskResolution, observedDuration, credits, taskDuration.toIntOrNull() ?: 0))
                .setNegativeButton("Batal") { _, _ -> cancel() }
                .setPositiveButton("Gunakan setelan Flow") { _, _ ->
                    if (isFinishing || isDestroyed || !browserResumed || generationSubmitted || taskId != requestTask || batchGeneration != requestBatch || referenceConsentEpoch != requestEpoch) return@setPositiveButton
                    val js = "(function(){return !!window.__fgFlowVideo && window.__fgFlowVideo.approve(" +
                        JSONObject.quote(token) + "," + JSONObject.quote(requestTask) + ");})()"
                    referenceApprovalInFlight = true
                    webView.evaluateJavascript(js) approvalResult@{ accepted ->
                        if (isFinishing || isDestroyed || !browserResumed || generationSubmitted || taskId != requestTask || batchGeneration != requestBatch || referenceConsentEpoch != requestEpoch) return@approvalResult
                        referenceApprovalInFlight = false
                        if (accepted == "true") {
                            referenceConsentTask = requestTask
                            referenceConsentToken = token
                            referenceConsentCredits = credits
                            referenceConsentDuration = observedDuration
                            setTaskStatus("Setelan Flow disetujui", "Persetujuan hanya untuk tugas ini: x1, $observedDuration detik, $credits credit sesuai tampilan Flow. Memvalidasi ulang sebelum Generate…")
                            handler.postDelayed({ configureFlowSettings(1) }, 100L)
                        } else {
                            setTaskStatus("Setelan Flow berubah", "Parameter, referensi, biaya atau halaman berubah/kedaluwarsa saat konfirmasi. Generate tidak dikirim; jalankan ulang dari Generate.", false)
                        }
                    }
                }
                .setOnCancelListener { cancel() }
                .create().also { dialog ->
                    dialog.setOnDismissListener {
                        if (referenceApprovalDialog === dialog) referenceApprovalDialog = null
                        setHeadlessHidden(true)
                    }
                    dialog.setCanceledOnTouchOutside(false)
                    dialog.show()
                }
        }
    }

    private fun configureFlowSettings(attempt: Int) {
        if (isFinishing || isDestroyed || referenceConsentInterrupted || !::webView.isInitialized || !validateVideoTaskModel()) return
        if (attempt == 0) clearReferenceConsent()
        val prepareMotionJson = (isMotionReferenceTask && !motionSettingsPrepared).toString()
        val motionJson = taskMotion.toString()
        val videosJson = taskVideoReferenceCount.toString()
        val imagesJson = (taskReferenceUris.size - taskVideoReferenceCount).coerceAtLeast(0).toString()
        val taskJson = JSONObject.quote(taskId)
        val typeJson = JSONObject.quote(if (taskType.equals("VIDEO", true)) "video" else "gambar")
        val modelJson = JSONObject.quote(taskModel)
        val ratioJson = JSONObject.quote(taskRatio)
        val outputJson = taskOutputCount.coerceIn(1, 10).toString()
        val durationJson = JSONObject.quote(
            if (taskType.equals("VIDEO", true)) taskDuration.filter(Char::isDigit).take(2) else ""
        )
        val videoModeJson = JSONObject.quote(
            if (taskType.equals("VIDEO", true)) taskVideoMode.lowercase().let { if (it == "frames" || it == "ingredients") it else "" } else ""
        )
        val resolutionJson = JSONObject.quote(
            if (taskType.equals("VIDEO", true)) taskResolution.lowercase().filter { it.isLetterOrDigit() } else ""
        )
        val script = """
            (function() {
              const wantedTask = $taskJson;
              const Models = window.__fgFlowModels;
              const Video = window.__fgFlowVideo;
              const prepareMotion = $prepareMotionJson && !window.__flowgenReferencesVerified;
              const motion = $motionJson;
              if (!Models || !Video) return 'MODEL_INSPECTOR_WAIT';
              const wantedVideoMode = $videoModeJson;
              const wantedRes = $resolutionJson;
              const wantedType = $typeJson;
              const wantedModel = $modelJson;
              const wantedRatio = $ratioJson;
              const wantedOutput = 'x' + $outputJson;
              const wantedDuration = $durationJson;
              const norm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
              const visible = e => {
                const r=e.getBoundingClientRect(),s=getComputedStyle(e);
                return r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden';
              };
              const radios = Array.from(document.querySelectorAll('button[role="radio"],[role="radio"]')).filter(visible);
              const selected = e => e.getAttribute('aria-checked')==='true'
                || e.getAttribute('aria-pressed')==='true'
                || e.classList.contains('checked')
                || e.classList.contains('mdc-radio--selected');
              const radioLabel = e => norm((e.innerText||e.textContent||'')+' '+(e.getAttribute('aria-label')||''));
              const settings = document.querySelector('button[aria-label="Pemicu setelan"]')
                || document.querySelector('button[aria-label="Settings trigger"]')
                || Array.from(document.querySelectorAll('button')).find(b => {
                  const l = norm(b.getAttribute('aria-label') || '');
                  return l.includes('pemicu setelan') || l.includes('settings trigger') || l === 'settings';
                });
              const settingsVisible = !!settings && visible(settings);
              // Mobile Flow: controls live in .prompt-box-body .bottom-controls
              // (+ · model · crop_9_16 · x4 · →); .base-prompt-box may not exist.
              const inlineControls = document.querySelector('.base-prompt-box .bottom-controls')
                || document.querySelector('.prompt-box-body .bottom-controls')
                || document.querySelector('.bottom-controls');
              const inlineButtons = inlineControls
                ? Array.from(inlineControls.querySelectorAll('button,[role="button"]')).filter(visible) : [];
              const inlineLabel = e => norm((e.innerText||e.textContent||'')+' '+(e.getAttribute('aria-label')||'')+' '+Array.from(e.querySelectorAll('mat-icon')).map(i=>i.textContent||'').join(' '));
              const inlineSummary = norm(inlineControls && (inlineControls.innerText||inlineControls.textContent));
              const ratioTokenInline = 'crop_' + wantedRatio.replace(/:/g, '_');
              const ratioReadyInline = inlineSummary.includes(norm(ratioTokenInline)) || inlineSummary.includes(norm(wantedRatio));
              const outputReadyInline = inlineSummary.includes(wantedOutput);
              const typeRadio = radios.find(e => {
                const label = radioLabel(e);
                return wantedType==='video'
                  ? label.includes('video')
                  : (label.includes('gambar') || label.includes('image'));
              });

              // New mobile Flow composer exposes model, aspect ratio and output
              // count directly in .bottom-controls instead of the settings drawer.
              // Text of an element WITHOUT its mat-icon ligatures ("check", "crop_9_16"…).
              const plain = e => {
                try { const c = e.cloneNode(true); c.querySelectorAll('mat-icon,.mat-icon,.google-symbols').forEach(i => i.remove()); return norm(c.textContent); }
                catch (err) { return norm(e.textContent); }
              };
              const popupRoots = Array.from(document.querySelectorAll('.cdk-overlay-container,.cdk-overlay-pane,flow-prompt-box-settings,[role="menu"],[role="listbox"],[role="radiogroup"],[role="dialog"],.mat-mdc-menu-panel,mat-bottom-sheet-container'))
                .filter(visible).filter(r => !r.closest('.bottom-controls'));
              const allOptions = Array.from(document.querySelectorAll('[role^="menuitem"],[role="option"],[role="radio"],[role="tab"],button,mat-option,mat-button-toggle,li'))
                .filter(visible).filter(e => !e.closest('.bottom-controls'));
              const popupOptions = allOptions.filter(e => popupRoots.some(r => r.contains(e)));
              const menuOptions = popupOptions.length ? popupOptions : allOptions;
              const backdrop = Array.from(document.querySelectorAll('.cdk-overlay-backdrop')).find(visible);
              const closeMenus = () => {
                try { if (backdrop) backdrop.click(); } catch (e) {}
                try { document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true})); } catch (e) {}
                try { document.body.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true})); } catch (e) {}
              };
              const describeOptions = () => menuOptions.map(e => (e.innerText||e.textContent||'').replace(/\s+/g, ' ').trim())
                .filter(Boolean).slice(0, 14).join(' | ');
              // Pilih opsi rasio yang PALING SPESIFIK: elemen pembungkus (baris/grup
              // berisi semua rasio "16:9 4:3 1:1 3:4 9:16") dulu ikut cocok lebih dulu
              // karena urutan DOM — klik jatuh ke tengah grup (rasio lain) atau status
              // "checked" terbaca dari rasio lain, sehingga 16:9 tidak pernah dipilih.
              window.__fgPickRatio = function(cands, ratio, plainFn) {
                const want = norm(ratio);
                const tok = 'crop_' + ratio.replace(/:/g, '_');
                const ratioRe = /(^|[^0-9])([0-9]{1,2}:[0-9]{1,2})(?![0-9])/g;
                const info = e => {
                  const icons = Array.from(e.querySelectorAll('mat-icon,.mat-icon,.google-symbols')).map(i => norm(i.textContent)).filter(t => t.startsWith('crop_'));
                  const txt = norm((plainFn ? plainFn(e) : e.textContent) + ' ' + (e.getAttribute('aria-label') || ''));
                  const ratios = new Set();
                  let m; ratioRe.lastIndex = 0;
                  while ((m = ratioRe.exec(txt)) !== null) ratios.add(m[2]);
                  icons.forEach(t => ratios.add(t.replace('crop_', '').replace(/_/g, ':')));
                  return {icons: icons, ratios: ratios, exact: plainFn && plainFn(e) === want};
                };
                const matches = cands.map(e => ({e: e, i: info(e)}))
                  .filter(x => x.i.ratios.has(want) || x.i.icons.includes(tok));
                const leaves = matches.filter(x => !matches.some(o => o !== x && x.e.contains(o.e)));
                const single = leaves.filter(x => x.i.ratios.size <= 1);
                const pick = single.find(x => x.i.exact) || single[0] || leaves.find(x => x.i.exact) || null;
                return pick ? pick.e : null;
              };
              const stateKey = JSON.stringify([wantedTask, wantedType, wantedModel, wantedVideoMode, wantedRatio, wantedOutput, wantedDuration, wantedRes]);
              if (!window.__flowgenSettingsState || window.__flowgenSettingsState.key !== stateKey) {
                Models.reset(); Video.reset();
                window.__flowgenSettingsState = {key: stateKey, modelTries: 0, ratioTries: 0, outputTries: 0};
              }
              const S = window.__flowgenSettingsState;
              const wantedOutputN = parseInt(wantedOutput.slice(1), 10);

              // ===== Step demi step — sama seperti generate gambar =====
              // Setiap klik mencatat TARGET step berikutnya (S.expect). Selama target
              // itu belum terlihat, sistem hanya menginspeksi (tanpa klik apa pun);
              // begitu terlihat, step berikutnya baru dijalankan. Ini mencegah klik
              // beruntun yang membuat panel/menu model hanya buka-tutup.
              const modelContext = {task: wantedTask, type: wantedType, model: wantedModel, settings: settingsVisible ? settings : null, inlineControls,
                mode: wantedVideoMode, ratio: wantedRatio, resolution: wantedRes, duration: wantedDuration, output: wantedOutputN,
                motion, videos: $videosJson, images: $imagesJson};
              const modelState = Models.inspect(modelContext);
              const familyBtn = modelState.trigger;
              const modelMenuEl = modelState.menu;
              const modelReadyInline = modelState.confirmed;
              const isChecked = e => {
                try {
                  const r = e.matches('[role="radio"]') ? e : e.querySelector('[role="radio"],button');
                  return (!!r && (r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-pressed') === 'true'))
                    || e.classList.contains('mat-button-toggle-checked') || !!e.closest('.mat-button-toggle-checked')
                    || e.getAttribute('aria-selected') === 'true';
                } catch (err) { return false; }
              };
              const panelUp = !!familyBtn || radios.length > 0;
              // Flow baru: rasio = tombol "Aspect ratio: 9:16" (.aspect-ratio-menu-trigger)
              // di panel setelan → menu .aspect-ratio-menu-panel berisi menuitemradio
              // ("16:9 Widescreen", label di span.label). Ikon berupa SVG, bukan crop_*.
              const wantRatioN = norm(wantedRatio);
              const arTrigger = Array.from(document.querySelectorAll(
                'button.aspect-ratio-menu-trigger,button[aria-label^="Aspect ratio"],button[aria-label^="Rasio aspek"]'
              )).filter(visible)[0] || null;
              const arCur = arTrigger
                ? ((norm((arTrigger.querySelector('.aspect-ratio-menu-trigger-label') || {}).textContent || '')
                    || norm(arTrigger.getAttribute('aria-label') || '')).match(/[0-9]{1,2}:[0-9]{1,2}/) || [''])[0]
                : '';
              const arLab = i => norm(((i.querySelector('.label') || i).textContent) || '');
              const arPanel = Array.from(document.querySelectorAll('.aspect-ratio-menu-panel')).filter(visible).pop()
                || Array.from(document.querySelectorAll('[role="menu"],.mat-mdc-menu-panel')).filter(visible).find(m => {
                  const its = Array.from(m.querySelectorAll('[role^="menuitem"]'));
                  return its.length >= 3 && its.every(i => /^[0-9]{1,2}:[0-9]{1,2}/.test(arLab(i)));
                }) || null;
              const expectStep = (k, label, ms, el) => {
                document.querySelectorAll('[data-flowgen-expect]').forEach(x => x.removeAttribute('data-flowgen-expect'));
                if (el) { try { el.setAttribute('data-flowgen-expect', '1'); } catch (err) {} }
                S.expect = {k: k, label: label, ms: ms || 3000, at: Date.now()};
              };
              if (S.expect) {
                const ex = S.expect;
                const mark = document.querySelector('[data-flowgen-expect]');
                const met = ex.k === 'panel' ? panelUp
                  : ex.k === 'menu' ? !!modelMenuEl
                  : ex.k === 'model' ? (!modelMenuEl && modelState.confirmed)
                  : ex.k === 'opt' ? (!mark || isChecked(mark))
                  : ex.k === 'type' ? (!!typeRadio && selected(typeRadio))
                  : ex.k === 'armenu' ? !!arPanel
                  : ex.k === 'arset' ? (!arPanel && arCur === wantRatioN)
                  : ex.k === 'closed' ? (!panelUp && !backdrop)
                  : true;
                if (!met && Date.now() - ex.at < ex.ms) return 'STEP_WAIT|' + ex.label;
                S.expect = null;
                if (!met) S.expectMiss = (S.expectMiss || 0) + 1;
              }

              // Same exact, popup-scoped model path for every Flow layout.
              const chooseModel = inline => {
                S.modelTries++;
                window.__flowgenModelTries = S.modelTries;
                window.__flowgenModelOptions = modelState.items.map(i => i.label).filter(Boolean).slice(0, 14).join(' | ');
                const choice = Models.pick(modelState, wantedModel);
                if (choice.code === 'MODEL_AMBIGUOUS' || choice.code === 'MODEL_DISABLED') return choice.code;
                if (choice.el) {
                  if ((S.modelClicks || 0) >= 4) return 'MODEL_SELECTION_UNVERIFIED';
                  if (!Models.click(choice.el, 'opsi model ' + wantedModel)) return 'INSPECTING';
                  S.modelClicks = (S.modelClicks || 0) + 1;
                  delete S.resAccepted; delete S.durationAccepted; delete S.ratioAccepted;
                  S.modelMenuOpened = false;
                  expectStep('model', 'model ' + wantedModel + ' benar-benar terpilih', 3500);
                  return inline ? 'INLINE_MODEL_SET' : 'MODEL_SET';
                }
                if (modelMenuEl) return S.modelTries > 14 ? 'INLINE_MODEL_NOT_FOUND' : 'MODEL_CONTROL_WAIT';
                if (S.modelTries > 40) return 'INLINE_MODEL_NOT_FOUND';
                if (familyBtn && (!S.modelMenuOpened || S.modelTries % 5 === 0)) {
                  if (!Models.click(familyBtn, 'menu model ' + wantedModel)) return 'INSPECTING';
                  S.modelMenuOpened = true;
                  expectStep('menu', 'menu model terbuka', 3000);
                  return inline ? 'INLINE_MODEL_MENU_OPENED' : 'MODEL_MENU_OPENED';
                }
                return 'MODEL_CONTROL_WAIT';
              };

              // The mobile composer has NO image/video radio — the model decides
              // the type. Only require the radio when the desktop drawer is used.
              if (!typeRadio && !inlineControls && !settingsVisible) return 'TYPE_CONTROL_WAIT';
              if (typeRadio && !selected(typeRadio)) {
                Models.reset();
                if (!window.__fgClickEl(typeRadio, 'jenis ' + wantedType)) return 'INSPECTING';
                expectStep('type', 'jenis ' + wantedType + ' aktif', 3000);
                return 'TYPE_SET';
              }
              // ===== Mobile/desktop Flow: one visible "Pemicu setelan" button whose
              // label summarises the settings ("🍌 Nano Banana 2.1 crop_9_16 x4").
              // Read the summary first; open the panel ONLY when something differs.
              if (settingsVisible) {
                const sumText = norm(settings.innerText || settings.textContent);
                const sumIcons = Array.from(settings.querySelectorAll('mat-icon,.mat-icon')).map(i => norm(i.textContent)).join(' ');
                const sumPlain = plain(settings);
                const referenceApproved = Video.approved(modelContext);
                const sumModelOk = modelState.confirmed || referenceApproved;
                const preparingWithoutModel = prepareMotion && modelState.unobservable;
                // Share the visible summary parser with the final reference gate:
                // Indonesian "10 dtk" / "10 detik" is the same duration as "10s".
                const visibleSettings = Video.summary(settings);
                const curDur = visibleSettings.duration ? String(visibleSettings.duration) : '';
                // A different ingredient duration is usable only under the
                // exact, task-bound reference approval, never S.durationAccepted.
                const sumDurOk = !wantedDuration || curDur === wantedDuration || (!motion && !curDur) || referenceApproved;
                const curRatioTok = ((sumIcons + ' ' + sumText).match(/crop_[0-9_]+/) || [''])[0];
                const sumRatioOk = curRatioTok === norm(ratioTokenInline) || (' ' + sumPlain + ' ').includes(' ' + norm(wantedRatio) + ' ');
                const curOut = visibleSettings.output;
                const sumOutOk = curOut === wantedOutputN;
                // Resolusi video ("Video · 360p · 8s …"). Flow default 360p.
                const resM = sumPlain.match(/(?:^|\s)(\d{3,4})\s*p(?:\s|$)/);
                const curRes = resM ? resM[1] + 'p' : '';
                const sumResOk = !wantedRes || curRes === wantedRes || !!S.resAccepted;
                // Mode video (Frames / Ingredients) tidak tampil di ringkasan →
                // dipastikan lewat toggle di panel (S.modeAccepted).
                const sumModeOk = !wantedVideoMode || !!S.modeAccepted;
                const panelOpen = radios.length > 0 || !!modelMenuEl || !!familyBtn || !!backdrop || settings.getAttribute('aria-expanded') === 'true'
                  || popupOptions.length > 0;
                // Motion pra-unggah referensi: durasi di panel masih tampilan awal
                // Flow (bahan belum terpasang, jadi belum terkunci). Jangan gagalkan
                // tugas di sini — loloskan ke MOTION_SETTINGS_PREPARED agar video
                // gerakan terunggah dulu; durasi diverifikasi ulang secara KETAT
                // setelah bahan terpasang (prepareMotion kini false, blok durasi
                // di bawah berlaku penuh termasuk kegagalan Motion tanpa fallback).
                if (sumModeOk && (sumModelOk || preparingWithoutModel) && (sumRatioOk || S.ratioAccepted) && sumResOk && (sumDurOk || (!motion && S.durationAccepted) || prepareMotion) && sumOutOk) {
                  if (panelOpen) {
                    if ((S.closeTries || 0) >= 6) return 'MODEL_SELECTION_UNVERIFIED';
                    S.closeTries = (S.closeTries || 0) + 1;
                    if (S.closeTries <= 2 && !backdrop) {
                      if (!window.__fgClickEl(settings, 'tutup setelan')) return 'INSPECTING';
                    } else closeMenus();
                    expectStep('closed', 'panel setelan tertutup', 2500);
                    return 'SETTINGS_PANEL_CLOSING';
                  }
                  if (prepareMotion) return 'MOTION_SETTINGS_PREPARED';
                  if (Video.creditBlocked(settings.closest('.base-prompt-box,flow-base-prompt-box,.prompt-box-body'))) return 'INSUFFICIENT_CREDITS';
                  if (referenceApproved ? !Video.seal(modelContext) : !Models.seal(modelContext)) return 'MODEL_CONTROL_WAIT';
                  window.__flowgenTaskSettingsVerified = {
                    task: wantedTask, type: wantedType, model: wantedModel, modelKey: referenceApproved ? '' : Models.key(wantedModel),
                    modelSelection: referenceApproved ? 'flow-reference' : 'exact', ratio: wantedRatio, output: wantedOutput,
                    // Rasio yang dipilih pengguna wajib terlihat sebelum Generate; hanya
                    // bila Flow benar-benar menolak (fallback 5× klik / tidak ditemukan)
                    // rasio Flow dipakai. Dulu rasio salah (mis. crop_16_9) ikut tercatat
                    // sebagai "terverifikasi" sehingga Generate jalan dengan rasio salah.
                    ratioToken: sumRatioOk ? (curRatioTok || '')
                      : S.ratioByTrigger ? ''
                      : ((S.ratioAccepted === norm(ratioTokenInline) && curRatioTok) ? norm(ratioTokenInline) : curRatioTok),
                    outputToken: curOut ? ('x' + curOut) : '',
                    duration: curDur, requestedDuration: wantedDuration,
                    durationSource: referenceApproved ? 'ingredient' : 'requested',
                    // Exact visible evidence is scoped/expired by the model helper.
                    modelConfirmed: !referenceApproved,
                    videoMode: wantedVideoMode ? (S.modeAccepted || '') : '',
                    resolution: curRes,
                    inline: true
                  };
                  return referenceApproved ? 'REFERENCE_SETTINGS_VERIFIED' : 'SETTINGS_VERIFIED';
                }
                // Open the panel once; afterwards look for the options even when the
                // panel cannot be detected, re-opening at most every 5th inspection.
                S.panelPolls = (S.panelPolls || 0) + 1;
                if (!panelOpen && (!S.openClicked || (S.panelPolls % 5 === 0 && (S.openTries || 0) < 4))) {
                  if (!window.__fgClickEl(settings, 'Pemicu setelan')) return 'INSPECTING';
                  S.openClicked = true;
                  S.openTries = (S.openTries || 0) + 1;
                  expectStep('panel', 'panel setelan terbuka', 3500);
                  return 'SETTINGS_OPENED';
                }
                const panelOpts = (popupOptions.length ? popupOptions : allOptions).filter(e => e !== settings && !settings.contains(e));
                // Is a panel option already selected? (inner role=radio aria-checked or
                // .mat-button-toggle-checked) — then the value IS applied even if the
                // summary chip has not re-rendered yet.
                const optChecked = e => {
                  try {
                    const r = e.matches('[role="radio"]') ? e : e.querySelector('[role="radio"],button');
                    return (!!r && (r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-pressed') === 'true'))
                      || e.classList.contains('mat-button-toggle-checked') || !!e.closest('.mat-button-toggle-checked')
                      || e.getAttribute('aria-selected') === 'true';
                  } catch (err) { return false; }
                };
                const optLabel = e => norm((e.innerText || e.textContent || '') + ' ' + (e.getAttribute('aria-label') || ''));
                // Output is a cost boundary, not an optional fallback. In the supplied
                // Motion UI x4/120 credits blocked Generate before x1 was ever attempted.
                if (!sumOutOk) {
                  S.outputTries++;
                  const outputPanel = Video.panel();
                  const outputOptions = outputPanel ? Array.from(outputPanel.querySelectorAll('button,[role="button"],[role="radio"],[role="option"],[role^="menuitem"]')) : popupOptions;
                  const choice = Video.outputChoice(outputOptions, wantedOutputN);
                  if (choice.code === 'OUTPUT_AMBIGUOUS' || choice.code === 'OUTPUT_DISABLED') return choice.code;
                  if (S.outputTries > 20 || (S.outputClicks || 0) >= 5) return 'OUTPUT_SELECTION_UNVERIFIED';
                  if (choice.el && !choice.checked) {
                    if (!Video.click(choice.el, 'output wajib ' + wantedOutput)) return 'INSPECTING';
                    S.outputClicks = (S.outputClicks || 0) + 1;
                    expectStep('opt', 'output ' + wantedOutput + ' terpilih', 2500, choice.el);
                    return 'OUTPUT_SET';
                  }
                  return 'OUTPUT_CONTROL_WAIT';
                }
                if (!sumModeOk) {
                  // Step 1 video: toggle Frames (Frame awal–akhir) / Ingredients (Material).
                  S.modeTries = (S.modeTries || 0) + 1;
                  const modeRe = wantedVideoMode === 'frames'
                    ? /^(frames?|bingkai|frame awal.*|start.*end.*frames?)$/
                    : /^(ingredients?|bahan|materials?)$/;
                  const option = panelOpts.find(e => modeRe.test(plain(e)) || modeRe.test(norm(e.getAttribute('aria-label') || '')));
                  if (option && optChecked(option)) {
                    S.modeCheckedSeen = (S.modeCheckedSeen || 0) + 1;
                    if (S.modeCheckedSeen >= 2) { S.modeAccepted = wantedVideoMode; return 'VIDEO_MODE_SET'; }
                    return 'VIDEO_MODE_CONTROL_WAIT';
                  }
                  if (option && (S.modeClicks || 0) < 5) {
                    Models.reset();
                    if (!window.__fgClickEl(option, 'mode video ' + wantedVideoMode)) return 'INSPECTING';
                    S.modeClicks = (S.modeClicks || 0) + 1;
                    expectStep('opt', 'mode ' + (wantedVideoMode === 'frames' ? 'Frames' : 'Ingredients') + ' terpilih', 3000, option);
                    return 'VIDEO_MODE_SET';
                  }
                  if (option || S.modeTries > 14) {
                    if (wantedVideoMode === 'frames') {
                      window.__flowgenModelOptions = describeOptions();
                      return 'VIDEO_MODE_NOT_FOUND';
                    }
                    // Ingredients = default Flow; lanjut bila toggle tidak ada.
                    S.modeAccepted = 'flow';
                    return 'VIDEO_MODE_SET';
                  }
                  return 'VIDEO_MODE_CONTROL_WAIT';
                }
                if (!sumModelOk && !modelState.unobservable) return chooseModel(false);
                if (!sumRatioOk && !S.ratioAccepted && (arTrigger || arPanel)) {
                  // Step: tombol rasio → menu rasio terbuka → pilih "16:9" → label tombol 16:9.
                  S.ratioTries++;
                  if (!arPanel && arCur === wantRatioN) {
                    S.ratioAccepted = norm(ratioTokenInline);
                    S.ratioByTrigger = true;
                    return 'RATIO_SET';
                  }
                  if (arPanel) {
                    const items = Array.from(arPanel.querySelectorAll('[role^="menuitem"]')).filter(visible);
                    const item = items.find(i => arLab(i) === wantRatioN) || items.find(i => arLab(i).split(' ')[0] === wantRatioN);
                    if (item && (S.arItemClicks || 0) < 5) {
                      if (!window.__fgClickEl(item, 'rasio ' + wantedRatio)) return 'INSPECTING';
                      S.arItemClicks = (S.arItemClicks || 0) + 1;
                      expectStep('arset', 'rasio ' + wantedRatio + ' terpasang di tombol rasio', 3000);
                      return 'RATIO_SET';
                    }
                    if (!item && S.ratioTries <= 14) return 'RATIO_CONTROL_WAIT';
                    S.ratioAccepted = curRatioTok || 'flow';
                    window.__flowgenSettingsNote = 'Rasio ' + wantedRatio + (item ? ' tidak terpasang setelah 5× dipilih' : ' tidak ada di menu rasio (opsi: ' + items.map(arLab).slice(0, 16).join(' | ') + ')') + '; memakai rasio Flow ' + (arCur || curRatioTok || '?') + '.';
                    closeMenus();
                    return 'INLINE_RATIO_ACCEPTED';
                  }
                  if ((S.arOpenClicks || 0) < 6) {
                    if (!window.__fgClickEl(arTrigger, 'tombol rasio (' + (arCur || '?') + ')')) return 'INSPECTING';
                    S.arOpenClicks = (S.arOpenClicks || 0) + 1;
                    expectStep('armenu', 'menu rasio terbuka', 3000);
                    return 'RATIO_CONTROL_WAIT';
                  }
                  S.ratioAccepted = curRatioTok || 'flow';
                  window.__flowgenSettingsNote = 'Menu rasio tidak terbuka setelah 6× tombol rasio ditekan; memakai rasio Flow ' + (arCur || curRatioTok || '?') + '.';
                  return 'INLINE_RATIO_ACCEPTED';
                }
                if (!sumRatioOk && !S.ratioAccepted) {
                  S.ratioTries++;
                  const option = window.__fgPickRatio(panelOpts, wantedRatio, plain);
                  if (option && optChecked(option)) {
                    S.ratioCheckedSeen = (S.ratioCheckedSeen || 0) + 1;
                    if (S.ratioCheckedSeen >= 2) { S.ratioAccepted = norm(ratioTokenInline); return 'RATIO_SET'; }
                    return 'RATIO_CONTROL_WAIT';
                  }
                  if (option && (S.ratioClicks || 0) < 5) {
                    if (!window.__fgClickEl(option, 'rasio ' + wantedRatio)) return 'INSPECTING';
                    S.ratioClicks = (S.ratioClicks || 0) + 1;
                    expectStep('opt', 'rasio ' + wantedRatio + ' terpilih', 2500, option);
                    return 'RATIO_SET';
                  }
                  if (option) {
                    // Clicked 5× without effect: do not block Generate forever.
                    S.ratioAccepted = curRatioTok || 'flow';
                    window.__flowgenSettingsNote = 'Rasio ' + wantedRatio + ' tidak berubah setelah 5× ditekan; memakai rasio Flow ' + (curRatioTok || '?') + '.';
                    return 'INLINE_RATIO_ACCEPTED';
                  }
                  if (S.ratioTries > 14) {
                    S.ratioAccepted = curRatioTok || 'flow';
                    window.__flowgenSettingsNote = 'Rasio ' + wantedRatio + ' tidak ditemukan di panel (opsi: ' + describeOptions() + '); memakai rasio Flow ' + (curRatioTok || '?') + '.';
                    return 'INLINE_RATIO_ACCEPTED';
                  }
                  return 'RATIO_CONTROL_WAIT';
                }
                if (!sumResOk) {
                  // Resolusi video (360p / 720p …) di panel setelan.
                  S.resTries = (S.resTries || 0) + 1;
                  const resRe = new RegExp('^' + wantedRes.replace(/p$/, '') + '\\s*p$');
                  const option = panelOpts.find(e => resRe.test(plain(e)) || resRe.test(norm(e.getAttribute('aria-label') || '')));
                  if (option && optChecked(option)) {
                    S.resCheckedSeen = (S.resCheckedSeen || 0) + 1;
                    if (S.resCheckedSeen >= 2) { S.resAccepted = wantedRes; return 'RESOLUTION_SET'; }
                    return 'RESOLUTION_CONTROL_WAIT';
                  }
                  if (option && (S.resClicks || 0) < 5) {
                    if (!window.__fgClickEl(option, 'resolusi ' + wantedRes)) return 'INSPECTING';
                    S.resClicks = (S.resClicks || 0) + 1;
                    expectStep('opt', 'resolusi ' + wantedRes + ' terpilih', 2500, option);
                    return 'RESOLUTION_SET';
                  }
                  if (option || S.resTries > 14) {
                    S.resAccepted = curRes || 'flow';
                    window.__flowgenSettingsNote = 'Resolusi ' + wantedRes + ' tidak tersedia di Flow untuk model ini (opsi: ' + describeOptions() + '); memakai ' + (curRes || 'resolusi Flow') + '.';
                    return 'INLINE_RESOLUTION_ACCEPTED';
                  }
                  return 'RESOLUTION_CONTROL_WAIT';
                }
                // A reference-based lock is not a selectable 10s option. Read
                // its actual duration/quote BEFORE generic duration retries.
                // This only proposes native consent; it never changes the task.
                if (!sumModelOk && !prepareMotion && motion && modelState.unobservable && window.__flowgenReferencesVerified) {
                  if (Video.creditBlocked(settings.closest('.base-prompt-box,flow-base-prompt-box,.prompt-box-body'))) return 'INSUFFICIENT_CREDITS';
                  const referenceStep = Video.prepare(modelContext, modelState);
                  if (referenceStep === 'REFERENCE_PARAMETERS_WAIT') {
                    S.referenceWaits = (S.referenceWaits || 0) + 1;
                    return S.referenceWaits > 20 ? 'REFERENCE_SETTINGS_UNVERIFIED' : 'REFERENCE_SETTINGS_WAIT';
                  }
                  if (referenceStep) return referenceStep;
                }
                if (!sumDurOk && (motion || !S.durationAccepted)) {
                  // Durasi video (4s / 6s / 8s / 10s) di panel setelan.
                  S.durationTries = (S.durationTries || 0) + 1;
                  const durRe = new RegExp('^' + wantedDuration + '\\s*(s|sec|secs|seconds?|detik|dtk)$');
                  const option = panelOpts.find(e => durRe.test(plain(e)) || durRe.test(norm(e.getAttribute('aria-label') || '')));
                  if (option && optChecked(option)) {
                    // For Motion, a checked option alone cannot override the
                    // contradictory/missing duration in the composer summary.
                    if (motion) return S.durationTries > 14 ? 'MOTION_DURATION_UNVERIFIED' : 'DURATION_CONTROL_WAIT';
                    S.durationCheckedSeen = (S.durationCheckedSeen || 0) + 1;
                    if (S.durationCheckedSeen >= 2) { S.durationAccepted = wantedDuration; return 'DURATION_SET'; }
                    return 'DURATION_CONTROL_WAIT';
                  }
                  if (option && (S.durationClicks || 0) < 5) {
                    if (!window.__fgClickEl(option, 'durasi ' + wantedDuration + 's')) return 'INSPECTING';
                    S.durationClicks = (S.durationClicks || 0) + 1;
                    expectStep('opt', 'durasi ' + wantedDuration + 's terpilih', 2500, option);
                    return 'DURATION_SET';
                  }
                  if (option || S.durationTries > 14) {
                    if (motion) return 'MOTION_DURATION_UNVERIFIED';
                    S.durationAccepted = curDur || 'flow';
                    window.__flowgenSettingsNote = 'Durasi ' + wantedDuration + 's tidak tersedia di Flow (opsi: ' + describeOptions() + '); memakai ' + (curDur ? curDur + 's' : 'durasi Flow') + '.';
                    return 'INLINE_DURATION_ACCEPTED';
                  }
                  return 'DURATION_CONTROL_WAIT';
                }
                if (Video.creditBlocked(settings.closest('.base-prompt-box,flow-base-prompt-box,.prompt-box-body'))) return 'INSUFFICIENT_CREDITS';
                if (!sumModelOk) return chooseModel(false);
                return 'SETTINGS_VERIFY_WAIT';
              }

              if (inlineControls && !settingsVisible) {
                // Current output count shown by Flow (the "x4" chip).
                const outputBtn = inlineButtons.find(e => /^x\s*(?:[1-9]|10)$/.test(plain(e)))
                  || inlineButtons.find(e => /(^|\s)x\s*(?:[1-9]|10)(\s|$)/.test(inlineLabel(e)) && !/banana|veo|omni|imagen|crop_|arrow_forward/.test(inlineLabel(e)));
                const currentOutput = outputBtn ? Video.summary(outputBtn).output : 0;
                const ratioBtn = inlineButtons.find(e => /crop_|aspect|rasio|ratio/.test(inlineLabel(e)) && !/banana|veo|omni|imagen/.test(inlineLabel(e)));
                const currentRatioToken = ratioBtn ? ((inlineLabel(ratioBtn).match(/crop_[0-9_]+/) || [''])[0]) : '';
                const ratioOk = ratioReadyInline || S.ratioAccepted;
                const outputOk = Video.summary(inlineControls).output === wantedOutputN;

                if (!outputOk) {
                  S.outputTries++;
                  const choice = Video.outputChoice(popupOptions.filter(e => e !== outputBtn), wantedOutputN);
                  if (choice.code === 'OUTPUT_AMBIGUOUS' || choice.code === 'OUTPUT_DISABLED') return choice.code;
                  if (S.outputTries > 20 || (S.outputClicks || 0) >= 5) return 'OUTPUT_SELECTION_UNVERIFIED';
                  if (choice.el && !choice.checked) {
                    if (!Video.click(choice.el, 'output wajib ' + wantedOutput)) return 'INSPECTING';
                    S.outputClicks = (S.outputClicks || 0) + 1;
                    return 'INLINE_OUTPUT_SET';
                  }
                  if (outputBtn && !backdrop) { if (!Video.click(outputBtn, 'menu jumlah output')) return 'INSPECTING'; return 'INLINE_OUTPUT_MENU_OPENED'; }
                  return 'INLINE_OUTPUT_WAIT';
                }
                if (!modelReadyInline) return chooseModel(true);
                if (!ratioOk) {
                  S.ratioTries++;
                  const wantedRatioN = norm(wantedRatio);
                  const option = window.__fgPickRatio(menuOptions.filter(e => e !== ratioBtn), wantedRatio, plain);
                  if (option) { if (!window.__fgClickEl(option, 'opsi rasio ' + wantedRatio)) return 'INSPECTING'; return 'INLINE_RATIO_SET'; }
                  if (S.ratioTries > 14) {
                    // Could not change it: keep Flow's ratio rather than never generating.
                    S.ratioAccepted = currentRatioToken || 'flow';
                    window.__flowgenSettingsNote = 'Rasio ' + wantedRatio + ' tidak bisa dipilih (opsi: ' + describeOptions() + '); memakai rasio Flow ' + (currentRatioToken || '?') + '.';
                    if (backdrop) closeMenus();
                    return 'INLINE_RATIO_ACCEPTED';
                  }
                  if (ratioBtn && !backdrop) { if (!window.__fgClickEl(ratioBtn, 'menu rasio')) return 'INSPECTING'; return 'INLINE_RATIO_MENU_OPENED'; }
                  if (backdrop && S.ratioTries % 4 === 0) { closeMenus(); return 'INLINE_MENU_CLOSING'; }
                  return 'INLINE_RATIO_WAIT';
                }
                // Never leave a model/ratio/output menu open over the Generate button.
                if (backdrop || modelMenuEl) {
                  if ((S.closeTries || 0) >= 6) return 'MODEL_SELECTION_UNVERIFIED';
                  S.closeTries = (S.closeTries || 0) + 1;
                  closeMenus(); return 'INLINE_MENU_CLOSING';
                }
                if (prepareMotion) return 'MOTION_SETTINGS_PREPARED';
                if (Video.creditBlocked(inlineControls)) return 'INSUFFICIENT_CREDITS';
                if (motion && Video.summary(inlineControls).duration !== Number(wantedDuration)) return 'MOTION_DURATION_UNVERIFIED';
                if (!Models.seal(modelContext)) return 'MODEL_CONTROL_WAIT';
                window.__flowgenTaskSettingsVerified = {
                  task: wantedTask, type: wantedType, model: wantedModel, modelKey: Models.key(wantedModel), ratio: wantedRatio, output: wantedOutput,
                  modelConfirmed: true,
                  ratioToken: ratioReadyInline ? norm(ratioTokenInline) : (currentRatioToken || ''),
                  outputToken: currentOutput ? ('x' + currentOutput) : (outputReadyInline ? wantedOutput : ''),
                  inline: true
                };
                return 'SETTINGS_VERIFIED_INLINE';
              }

              if (!settings && !inlineControls) return 'SETTINGS_CONTROL_WAIT';
              const ratioRadio = radios.find(e => radioLabel(e).includes(norm(wantedRatio)));
              if (!ratioRadio) return 'RATIO_CONTROL_WAIT';
              if (!selected(ratioRadio)) {
                if (!window.__fgClickEl(ratioRadio, 'rasio ' + wantedRatio)) return 'INSPECTING';
                return 'RATIO_SET';
              }

              if (!modelState.confirmed) return chooseModel(false);

              const outputRadio = radios.find(e => radioLabel(e) === wantedOutput);
              if (!outputRadio) return 'OUTPUT_CONTROL_WAIT';
              if (!selected(outputRadio)) {
                if (!window.__fgClickEl(outputRadio, 'output ' + wantedOutput)) return 'INSPECTING';
                return 'OUTPUT_SET';
              }

              const summary = norm(settings && (settings.innerText||settings.textContent));
              const ratioToken = 'crop_' + wantedRatio.replace(/:/g, '_');
              if (!modelState.confirmed || !summary.includes(ratioToken)
                || !summary.includes(wantedOutput)) return 'SETTINGS_VERIFY_WAIT';
              if (!Models.seal(modelContext)) {
                closeMenus();
                return 'SETTINGS_PANEL_CLOSING';
              }
              window.__flowgenTaskSettingsVerified = {
                task: wantedTask, type: wantedType, model: wantedModel, modelKey: Models.key(wantedModel), ratio: wantedRatio, output: wantedOutput,
                modelConfirmed: true
              };
              return 'SETTINGS_VERIFIED';
            })();
        """.trimIndent()
        if (attempt == 0) webView.evaluateJavascript("window.__flowgenModelTries=0;window.__flowgenSettingsState=null;window.__flowgenTaskSettingsVerified=null;window.__fgFlowModels&&window.__fgFlowModels.reset();window.__fgFlowVideo&&window.__fgFlowVideo.reset();window.__flowgenSettingsNote='';'OK';", null)
        setTaskStatus("Mengatur parameter Google Flow", "Inspeksi & penerapan model, rasio, dan jumlah output sesuai konfigurasi FLOWGEN…")
        webView.evaluateJavascript(inspectorJs + modelPickerJs + script) { raw ->
            val code = raw?.trim('"').orEmpty()
            logStep("setelan", code)
            if (code == "INLINE_RATIO_ACCEPTED" && taskStrictRatio) {
                // Rasio wajib (mis. Character Sheet 16:9): jangan lanjut dengan rasio Flow.
                strictRatioRetries++
                if (strictRatioRetries <= 2) {
                    setTaskStatus("Memilih ulang rasio $taskRatio", "Rasio Flow belum $taskRatio — menutup panel lalu memilih ulang (percobaan $strictRatioRetries/2)…")
                    webView.evaluateJavascript("window.__flowgenSettingsState=null;window.__flowgenTaskSettingsVerified=null;window.__fgFlowModels&&window.__fgFlowModels.reset();window.__fgFlowVideo&&window.__fgFlowVideo.reset();window.__flowgenSettingsNote='';'OK';", null)
                    handler.postDelayed({ configureFlowSettings(1) }, 800L)
                } else {
                    setTaskStatus("Rasio $taskRatio tidak bisa dipilih", "Google Flow tidak menerima rasio $taskRatio. Generate tidak dikirim agar hasil tidak salah rasio. Tekan ANALISIS UI FLOW dan kirim hasilnya.", false)
                }
                return@evaluateJavascript
            }
            if (code == "INLINE_RATIO_ACCEPTED" || code == "INLINE_DURATION_ACCEPTED" || code == "INLINE_RESOLUTION_ACCEPTED") {
                // Flow did not let us change it: continue with Flow's value instead of
                // never pressing Generate. Requested output is never changed here.
                webView.evaluateJavascript("(function(){return window.__flowgenSettingsNote||'';})()") { note ->
                    val text = runCatching { org.json.JSONTokener(note.orEmpty()).nextValue().toString() }.getOrDefault("")
                    settingsNote = text
                    setTaskStatus("Parameter disesuaikan dengan Flow", text.ifBlank { "Pengaturan Flow dipakai apa adanya." } + " Melanjutkan ke Generate…")
                }
                handler.postDelayed({ configureFlowSettings(attempt + 1) }, 300L)
                return@evaluateJavascript
            }
            if (code.startsWith("STEP_WAIT|")) {
                // Klik terakhir belum menampilkan target step berikutnya: inspeksi
                // ulang tanpa klik apa pun sampai target terlihat.
                setTaskStatus("Inspeksi: menunggu target step berikutnya", code.substringAfter('|') + " — belum terlihat, sistem menunggu tanpa menekan apa pun…")
                if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 250L)
                else setTaskStatus("Parameter Google Flow belum terverifikasi", "Target step \"" + code.substringAfter('|') + "\" tidak kunjung terlihat. Generate tidak dikirim.", false)
                return@evaluateJavascript
            }
            when (code) {
                "INLINE_MENU_CLOSING", "SETTINGS_PANEL_CLOSING" -> {
                    setTaskStatus("Menutup menu setelan", "Menu model/rasio/output masih terbuka — menutupnya dulu lalu inspeksi ulang…")
                    if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 600L)
                    else setTaskStatus("Panel setelan belum tertutup", "Menu Flow masih terbuka. Generate tidak dikirim; periksa ANALISIS UI FLOW.", false)
                }
                "INSPECTING" -> {
                    setTaskStatus("Inspeksi: setelan Flow", "Memastikan tombol setelan terlihat dan stabil sebelum ditekan…")
                    if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 200L)
                    else setTaskStatus("Setelan tidak lolos inspeksi", "Kode: INSPECTING. Generate tidak dikirim.", false)
                }
                "MOTION_SETTINGS_PREPARED" -> {
                    motionSettingsPrepared = true
                    setTaskStatus("Setelan awal Motion siap", "Output x1 dipasang sebelum referensi video. Mengunggah referensi; model dan credit akan diperiksa lagi setelahnya…")
                    insertPolls = 0
                    uploadFlowReferences(0, resetSession = true)
                }
                "REFERENCE_MODEL_APPROVAL_REQUIRED" -> requestReferenceModelApproval()
                "REFERENCE_SETTINGS_WAIT", "REFERENCE_APPROVED" -> {
                    if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 250L)
                    else setTaskStatus("Setelan referensi belum stabil", "Setelan/biaya Flow berubah. Generate tidak dikirim.", false)
                }
                "MOTION_DURATION_UNVERIFIED" -> {
                    setTaskStatus("Durasi Motion belum sesuai", "FLOWGEN meminta $taskDuration detik. Flow belum menunjukkan durasi tersebut; durasi lain tidak diterima otomatis. Hanya durasi yang dikunci berdasarkan bahan, cocok dengan ringkasan, dan disetujui di dialog setelan referensi yang dapat dipakai. Generate tidak dikirim.", false)
                }
                "REFERENCE_SETTINGS_UNVERIFIED" -> {
                    setTaskStatus("Setelan Motion belum dapat diverifikasi", "Flow menyembunyikan model untuk referensi video ini, tetapi parameter, referensi atau biaya belum terbaca/cocok. Generate tidak dikirim. Periksa setelan Flow atau jalankan ulang dari Generate.", false)
                }
                "REFERENCE_SETTINGS_VERIFIED" -> {
                    if (referenceConsentTask != taskId || referenceConsentToken.isBlank() ||
                        !FlowReferencePolicy.canOffer(taskMotion, taskType.equals("VIDEO", true), taskVideoMode, taskModel,
                            taskOutputCount, taskDuration.toIntOrNull() ?: 0, taskVideoReferenceCount > 0,
                            browserResumed && batchIndex < 0, referenceConsentCredits, referenceConsentDuration)) {
                        clearReferenceConsent()
                        setTaskStatus("Persetujuan setelan Flow belum valid", "Durasi, biaya dan model yang tidak ditampilkan harus disetujui pada dialog aplikasi untuk tugas ini. Generate tidak dikirim.", false)
                        return@evaluateJavascript
                    }
                    setTaskStatus("Setelan Flow disetujui", "Output x1, $referenceConsentDuration detik (diminta $taskDuration detik), $referenceConsentCredits credit. Nama model tidak ditampilkan; melanjutkan sesuai persetujuan Anda.")
                    clickFlowGenerate(0)
                }
                "OUTPUT_AMBIGUOUS", "OUTPUT_DISABLED", "OUTPUT_SELECTION_UNVERIFIED" -> {
                    setTaskStatus("Output x$taskOutputCount belum terpasang", "Kode: $code. FLOWGEN tidak menerima jumlah output lain karena dapat menambah penggunaan credit. Generate tidak dikirim.", false)
                }
                "INSUFFICIENT_CREDITS" -> {
                    setTaskStatus("Credit Google Flow tidak cukup", "Flow masih menampilkan peringatan credit setelah output x$taskOutputCount dan parameter dipasang. Pilih akun dengan credit cukup atau ubah parameter di Generate. Tidak ada perintah Generate dikirim.", false)
                }
                "INLINE_MODEL_NOT_FOUND", "MODEL_DISABLED", "MODEL_AMBIGUOUS", "MODEL_SELECTION_UNVERIFIED" -> {
                    webView.evaluateJavascript("(function(){return window.__flowgenModelOptions||'';})()") { opts ->
                        val list = runCatching {
                            (org.json.JSONTokener("[" + opts + "]").nextValue() as JSONArray).optString(0)
                        }.getOrDefault("")
                        setTaskStatus(
                            when (code) {
                                "MODEL_DISABLED" -> "Model tidak tersedia untuk akun ini"
                                "MODEL_AMBIGUOUS" -> "Pilihan model Flow ambigu"
                                "MODEL_SELECTION_UNVERIFIED" -> "Pilihan model belum terpasang"
                                else -> "Model tidak ditemukan di Google Flow"
                            },
                            "Model \"$taskModel\" belum bisa diverifikasi ($code). Pilihan yang terlihat: " +
                                list.ifBlank { "(tidak terbaca)" } + ". Generate tidak dikirim agar tidak memakai model yang salah. Buka Google Flow untuk memeriksa akses model, atau gunakan ANALISIS UI FLOW bila masih gagal.",
                            false
                        )
                    }
                }
                "VIDEO_MODE_NOT_FOUND" -> {
                    webView.evaluateJavascript("(function(){return window.__flowgenModelOptions||'';})()") { opts ->
                        val list = runCatching {
                            (org.json.JSONTokener("[" + opts + "]").nextValue() as JSONArray).optString(0)
                        }.getOrDefault("")
                        setTaskStatus(
                            "Mode Frames tidak ditemukan",
                            "Tombol Frames (Frame awal–akhir) tidak ada di panel setelan video Google Flow. Opsi terlihat: " +
                                list.ifBlank { "(tidak terbaca)" } + ". Generate tidak dikirim.",
                            false
                        )
                    }
                }
                "SETTINGS_VERIFIED", "SETTINGS_VERIFIED_INLINE" -> {
                    if (isFramesTask && !framesSettingsDone) {
                        framesSettingsDone = true
                        setTaskStatus("Mode Frames aktif", "Parameter video terpasang. Mengunggah frame awal" + (if (taskReferenceUris.size > 1) " & frame akhir" else "") + " ke slot Frames…")
                        insertPolls = 0
                        uploadFlowReferences(0, resetSession = true)
                        return@evaluateJavascript
                    }
                    setTaskStatus("Parameter berhasil diverifikasi", "Jenis generate, mode video, model, rasio, resolusi, durasi, dan jumlah output sesuai pilihan pengguna.")
                    clickFlowGenerate(0)
                }
                "INLINE_MODEL_MENU_OPENED", "INLINE_MODEL_SET", "INLINE_RATIO_MENU_OPENED", "INLINE_RATIO_SET",
                "INLINE_OUTPUT_MENU_OPENED", "INLINE_OUTPUT_SET", "INLINE_MODEL_WAIT", "INLINE_RATIO_WAIT",
                "INLINE_OUTPUT_WAIT", "SETTINGS_OPENED", "TYPE_SET", "RATIO_SET", "MODEL_MENU_OPENED", "MODEL_SET", "OUTPUT_SET",
                "SETTINGS_CONTROL_WAIT", "TYPE_CONTROL_WAIT", "RATIO_CONTROL_WAIT", "MODEL_CONTROL_WAIT",
                "OUTPUT_CONTROL_WAIT", "SETTINGS_VERIFY_WAIT", "DURATION_SET", "DURATION_CONTROL_WAIT",
                "VIDEO_MODE_SET", "VIDEO_MODE_CONTROL_WAIT", "RESOLUTION_SET", "RESOLUTION_CONTROL_WAIT" -> {
                    setTaskStatus("Mengatur parameter Google Flow", "Inspeksi setelan #" + (attempt + 1) + " — $code")
                    if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 200L)
                    else setTaskStatus("Parameter Google Flow belum terverifikasi", "Kode terakhir: $code. Sistem tidak menekan Generate karena pengaturan belum cocok.", false)
                }
                else -> {
                    if (attempt < SETTINGS_MAX_POLLS) handler.postDelayed({ configureFlowSettings(attempt + 1) }, 200L)
                    else setTaskStatus("Pengaturan Google Flow gagal", "Kode terakhir: $code. Kontrol jenis, model, rasio, atau output tidak ditemukan.", false)
                }
            }
        }
    }

    private fun clickFlowGenerate(attempt: Int) {
        if (isFinishing || isDestroyed || generationSubmitted || referenceConsentInterrupted || !::webView.isInitialized) return
        if (!validateVideoTaskModel()) return
        val dispatchTask = taskId
        val dispatchBatch = batchGeneration
        val dispatchReferenceToken = referenceConsentToken.takeIf {
            browserResumed && batchIndex < 0 && referenceConsentTask == dispatchTask && isMotionReferenceTask
        }.orEmpty()
        // Callback audit must describe this dispatched attempt, even if onPause
        // clears RAM consent after the page click but before its result arrives.
        // These local values do not restore permission or authorize a later call.
        val dispatchReferenceCredits = if (dispatchReferenceToken.isNotBlank()) referenceConsentCredits else -1
        val dispatchReferenceDuration = if (dispatchReferenceToken.isNotBlank()) referenceConsentDuration else -1
        val approvalTokenJson = JSONObject.quote(dispatchReferenceToken)
        val approvalCreditsJson = dispatchReferenceCredits.toString()
        val approvalDurationJson = dispatchReferenceDuration.toString()
        val motionJson = taskMotion.toString()
        val videosJson = taskVideoReferenceCount.toString()
        val imagesJson = (taskReferenceUris.size - taskVideoReferenceCount).coerceAtLeast(0).toString()
        val videoModeJson = JSONObject.quote(taskVideoMode)
        val resolutionJson = JSONObject.quote(taskResolution)
        val durationJson = JSONObject.quote(taskDuration)
        val taskJson = JSONObject.quote(taskId)
        // The failure watcher must be running before Generate is pressed.
        monitorGenerationFailure()
        val promptJson = JSONObject.quote(taskPrompt)
        val modelJson = JSONObject.quote(taskModel)
        val ratioJson = JSONObject.quote(taskRatio)
        val namesJson = JSONArray(taskReferenceNames).toString()
        val typeJson = JSONObject.quote(if (taskType.equals("VIDEO", true)) "video" else "gambar")
        val outputJson = taskOutputCount.coerceIn(1, 10).toString()
        val framesJs = if (isFramesTask) "true" else "false"
        val script = """
            (function() {
              const expectedTask = $taskJson;
              const Models = window.__fgFlowModels;
              const Video = window.__fgFlowVideo;
              if (!Models || !Video) return 'SETTINGS_VERIFY_WAIT|pemeriksa model belum siap';
              const expectedPrompt = $promptJson;
              const expectedModel = $modelJson;
              const expectedRatio = $ratioJson;
              const expectedNames = $namesJson;
              const expectedType = $typeJson;
              const expectedOutput = 'x' + $outputJson;
              const norm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
              const visible = e => {
                const r=e.getBoundingClientRect(),s=getComputedStyle(e);
                return r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden';
              };
              if (window.__flowgenAutoGenerateClicked) return window.__flowgenSubmittedModelSelection === 'flow-reference' ? 'ALREADY_CLICKED|flow-reference' : 'ALREADY_CLICKED';
              // Query box (editor prompt) tidak boleh tetap fokus saat Generate:
              // tutup keyboard dulu supaya pemeriksaan tombol memakai layout final
              // dan query tidak ikut terlihat terbuka.
              try {
                const ae = document.activeElement;
                if (ae && ae !== document.body && (ae.isContentEditable || ae.matches('input,textarea,[contenteditable="true"]'))) ae.blur();
              } catch (e) {}
              const prompt = document.querySelector('[role="textbox"][aria-label="Apa yang ingin Anda buat?"]')
                || document.querySelector('[role="textbox"][aria-label="What do you want to create?"]')
                || document.querySelector('[role="textbox"][contenteditable="true"]');
              // Halaman detail aset terbuka → kembali ke project dulu (diinspeksi).
              if ((!prompt || /\/edit\//.test(location.pathname)) && window.__fgAssetPageBack) {
                if (window.__fgAssetPageBack()) return 'PROMPT_VERIFY_WAIT';
              }
              const promptNow = prompt ? norm(prompt.innerText||prompt.textContent) : '';
              // Contained, not equal: an inserted photo chip may live inline in the editor.
              if (!prompt || !(promptNow === norm(expectedPrompt) || (norm(expectedPrompt) && promptNow.includes(norm(expectedPrompt))))) return 'PROMPT_VERIFY_WAIT';
              const buttons = Array.from(document.querySelectorAll('button,[role="button"]')).filter(visible);
              const composer = (document.querySelector('.base-prompt-box') && document.querySelector('.base-prompt-box').contains(prompt)
                  ? document.querySelector('.base-prompt-box') : null)
                || prompt.closest('flow-base-prompt-box')
                || (document.querySelector('.prompt-box-body') && document.querySelector('.prompt-box-body').contains(prompt)
                  ? document.querySelector('.prompt-box-body') : null);
              if (!composer || !composer.contains(prompt)) return 'PROMPT_COMPOSER_VERIFY_WAIT';
              const composerLabels = Array.from(composer.querySelectorAll('button,[role="button"],[aria-label],[title]'))
                .map(e => norm((e.getAttribute('aria-label')||'')+' '+(e.getAttribute('title')||'')+' '+(e.innerText||e.textContent||'')));
              const attachedByName = expectedNames.every(name => composerLabels.some(label => label.includes(norm(name))));
              const attachedMedia = Array.from(composer.querySelectorAll('img,video,[data-testid*="asset"],[data-testid*="media"]'))
                .filter(visible).length;
              if (!window.__flowgenReferencesVerified && !attachedByName && attachedMedia < expectedNames.length) return 'REFERENCES_VERIFY_WAIT';
              // Tugas dengan referensi VIDEO: chip video harus benar-benar ada di kotak
              // prompt sebelum Generate. Hilang/tidak masuk → kembali ke fase sisip
              // (pilih aset dari daftar, TANPA unggah ulang).
              const expVideos = expectedNames.filter(n => /\.(mp4|m4v|mov|3gp|3g2|avi|webm|mkv|mpe?g)$/i.test(n)).length;
              if (expVideos > 0 && expectedType === 'video' && !$framesJs) {
                const vChips = Array.from(document.querySelectorAll('flow-video-ingredient-chip')).filter(c =>
                  !c.closest('[role="dialog"],.cdk-overlay-container') &&
                  (visible(c) || Array.from(c.querySelectorAll('button,img,video')).some(visible))).length;
                if (vChips < expVideos) {
                  window.__flowgenReferencesVerified = false;
                  return 'REFERENCES_REINSERT|chip video ' + vChips + '/' + expVideos;
                }
              }
              const settings = document.querySelector('button[aria-label="Pemicu setelan"]')
                || document.querySelector('button[aria-label="Settings trigger"]')
                || Array.from(document.querySelectorAll('button')).find(b => {
                  const l = norm(b.getAttribute('aria-label') || '');
                  return l.includes('pemicu setelan') || l.includes('settings trigger') || l === 'settings';
                });
              const inlineControls = composer.querySelector('.bottom-controls');
              const settingsShown = settings && visible(settings) ? settings : null;
              const summary = norm((settingsShown && (settingsShown.innerText||settingsShown.textContent)) || (inlineControls && (inlineControls.innerText||inlineControls.textContent))
                || (settings && (settings.innerText||settings.textContent)));
              const ratioToken = 'crop_' + expectedRatio.replace(/:/g, '_');
              const configured = window.__flowgenTaskSettingsVerified;
              // Inline (mobile) settings record what Flow really shows. Legacy ratio
              // fallback is retained; requested output always remains exact.
              const wantRatio = configured && configured.inline ? (configured.ratioToken || '') : ratioToken;
              const wantOutput = configured && configured.inline ? (configured.outputToken || '') : expectedOutput;
              if (!configured || configured.task!==expectedTask || configured.type!==expectedType) return 'SETTINGS_VERIFY_WAIT|belum diverifikasi';
              const videoContext = {task: expectedTask, type: expectedType, model: expectedModel, settings: settingsShown, inlineControls,
                mode: $videoModeJson, ratio: expectedRatio, resolution: $resolutionJson, duration: $durationJson, output: $outputJson,
                motion: $motionJson, videos: $videosJson, images: $imagesJson};
              const referenceFlow = configured.modelSelection === 'flow-reference';
              if (Video.summary(settingsShown || inlineControls).output !== $outputJson) return 'SETTINGS_VERIFY_WAIT|jumlah output harus ' + expectedOutput;
              if (Video.creditBlocked(composer)) return 'INSUFFICIENT_CREDITS';
              if (!referenceFlow && $motionJson && Video.summary(settingsShown || inlineControls).duration !== Number($durationJson))
                return 'SETTINGS_VERIFY_WAIT|durasi Motion belum sesuai; perubahan memerlukan persetujuan setelan referensi';
              if (referenceFlow ? !Video.verify(videoContext, $approvalTokenJson, $approvalCreditsJson, $approvalDurationJson) : (configured.modelKey!==Models.key(expectedModel) || !Models.verify(videoContext)))
                return 'SETTINGS_VERIFY_WAIT|model/izin setelan referensi berubah; verifikasi ulang tanpa Generate';
              if (wantRatio && !summary.includes(wantRatio)) return 'SETTINGS_VERIFY_WAIT|rasio ' + wantRatio + ' tidak terlihat di: ' + summary.slice(0, 80);
              if (wantOutput && !summary.includes(wantOutput)) return 'SETTINGS_VERIFY_WAIT|output ' + wantOutput + ' tidak terlihat di: ' + summary.slice(0, 80);
              // Agent switch is optional: verify OFF only when the control exists.
              const agent = buttons.find(e => {
                const l = norm(e.getAttribute('aria-label'));
                return l === 'agen flow' || l === 'flow agent' || l === 'agent flow' || l === 'agent';
              });
              if (agent && !(agent.getAttribute('aria-pressed')==='false'||!agent.classList.contains('checked'))) return 'AGENT_VERIFY_WAIT';
              let generate = document.querySelector('button[type="submit"][aria-label="Mulai pembuatan"]')
                || document.querySelector('button[type="submit"][aria-label="Start creation"]')
                || document.querySelector('button[type="submit"][aria-label="Start generating"]');
              if (!generate && inlineControls) {
                generate = Array.from(inlineControls.querySelectorAll('button,[role="button"]')).find(e => {
                  const iconText = Array.from(e.querySelectorAll('mat-icon')).map(i=>norm(i.textContent)).join(' ');
                  const label = norm((e.getAttribute('aria-label')||'')+' '+(e.innerText||e.textContent||''));
                  return iconText.includes('arrow_forward') || label.includes('mulai pembuatan')
                    || label.includes('start creation') || label.includes('start generating')
                    || label.includes('generate') || label === 'create';
                });
              }
              if (!generate) {
                generate = buttons.find(e => {
                  const label = norm((e.getAttribute('aria-label')||'')+' '+(e.innerText||e.textContent||''));
                  const type = e.getAttribute('type')||'';
                  return type === 'submit' && (label.includes('mulai pembuatan') || label.includes('start creation')
                    || label.includes('generate') || label === 'create');
                });
              }
              if (!generate || generate.disabled || generate.getAttribute('aria-disabled')==='true') return 'GENERATE_BUTTON_WAIT';
              // A model/ratio/output menu left open puts a backdrop over the
              // Generate button — close it first, then re-inspect.
              const backdrop = Array.from(document.querySelectorAll('.cdk-overlay-backdrop')).find(visible);
              if (backdrop) {
                try { backdrop.click(); } catch (e) {}
                try { document.body.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true})); } catch (e) {}
                return 'MENU_CLOSING';
              }
              // The failure watch must be armed before submitting.
              if (!window.__flowgenArmFailureWatch) return 'FAILURE_WATCH_WAIT';
              // Final inspection of the Generate button before the one-shot click.
              const genCheck = window.__fgInspect(generate, 'tombol Generate');
              if (!genCheck.ok && (referenceFlow || !genCheck.forceable)) return 'INSPECTING';
              Array.from(document.querySelectorAll('button,a,[role="button"]')).filter(visible).forEach(e => {
                const label=norm((e.getAttribute('aria-label')||'')+' '+(e.getAttribute('title')||'')+' '+(e.innerText||e.textContent||''));
                if (/download|unduh/.test(label)) e.setAttribute('data-flowgen-old-download', '1');
              });
              // Snapshot everything that exists BEFORE Generate (incl. the uploaded
              // reference tile) so the result inspection only counts NEW media.
              window.__flowgenRefNames = expectedNames.slice();
              try { localStorage.setItem('flowgen:refNames', JSON.stringify(expectedNames)); } catch (e) {}
              window.__fgGenSnapshot();
              try { sessionStorage.removeItem('flowgen:openedKeys'); } catch (e) {}
              window.__flowgenOpenIndex = 0;
              window.__flowgenArmFailureWatch();
              if (referenceFlow && !Video.consume(videoContext, $approvalTokenJson, $approvalCreditsJson, $approvalDurationJson)) return 'SETTINGS_VERIFY_WAIT|persetujuan referensi kedaluwarsa';
              window.__flowgenSubmittedModelSelection = referenceFlow ? 'flow-reference' : 'exact';
              window.__flowgenAutoGenerateClicked = true;
              window.__fgMark(generate, 'tombol Generate');
              generate.click();
              return referenceFlow ? 'GENERATE_CLICKED|flow-reference' : 'GENERATE_CLICKED';
            })();
        """.trimIndent()
        if (attempt == 0) {
            setTaskStatus("Memvalidasi tugas akhir", "Memastikan prompt, referensi, mode Toggle, dan parameter sudah benar…")
        }
        webView.evaluateJavascript(inspectorJs + modelPickerJs + script) generateResult@{ raw ->
            if (taskId != dispatchTask || batchGeneration != dispatchBatch) return@generateResult
            val full = raw?.trim('"').orEmpty()
            val code = full.substringBefore('|')
            val why = full.substringAfter('|', "")
            logStep("generate", full)
            // Inspect every 0.6 s for the first ~30 s, then every 5 s, up to ~4 min.
            val nextDelay = if (attempt < 50) 600L else 5000L
            val canRetry = attempt < 90
            when (code) {
                "GENERATE_CLICKED" -> {
                    generationSubmitted = true
                    referenceFlowModelUsed = why == "flow-reference"
                    submittedExactModelVerified = !referenceFlowModelUsed
                    if (!referenceFlowModelUsed) referenceFlowQuotedCredits = -1
                    else if (dispatchReferenceCredits >= 0) referenceFlowQuotedCredits = dispatchReferenceCredits
                    if (!referenceFlowModelUsed) referenceFlowDuration = -1
                    else if (dispatchReferenceDuration >= 1) referenceFlowDuration = dispatchReferenceDuration
                    clearReferenceConsent()
                    persistTaskState()
                    setTaskStatus("Tombol Generate ditekan", "Memeriksa apakah Google Flow benar-benar mulai membuat hasil…")
                    handler.postDelayed({ verifyGenerationStarted(0) }, 200L)
                }
                "ALREADY_CLICKED" -> {
                    generationSubmitted = true
                    referenceFlowModelUsed = why == "flow-reference"
                    submittedExactModelVerified = !referenceFlowModelUsed
                    if (!referenceFlowModelUsed) referenceFlowQuotedCredits = -1
                    else if (dispatchReferenceCredits >= 0) referenceFlowQuotedCredits = dispatchReferenceCredits
                    if (!referenceFlowModelUsed) referenceFlowDuration = -1
                    else if (dispatchReferenceDuration >= 1) referenceFlowDuration = dispatchReferenceDuration
                    clearReferenceConsent()
                    persistTaskState()
                    setTaskStatus("Generasi sedang berjalan", "Perintah Generate sudah dikirim; mencegah pengiriman ganda. Melanjutkan inspeksi…")
                    monitorGenerationCompletion()
                }
                "MENU_CLOSING" -> {
                    setTaskStatus("Menutup menu terbuka", "Menu model/rasio/output masih terbuka dan menutupi tombol Generate — menutupnya dulu…")
                    if (canRetry) handler.postDelayed({ clickFlowGenerate(attempt + 1) }, 600L)
                    else setTaskStatus("Menu tidak bisa ditutup", "Menu Flow tetap terbuka di atas tombol Generate. Generate tidak dikirim.", false)
                }
                "INSPECTING" -> {
                    setTaskStatus("Inspeksi: tombol Generate #" + (attempt + 1), "Memastikan tombol Generate terlihat, aktif, tidak tertutup, dan posisinya stabil sebelum ditekan…")
                    if (canRetry) handler.postDelayed({ clickFlowGenerate(attempt + 1) }, 200L)
                    else setTaskStatus("Tombol Generate tidak lolos inspeksi", "Tombol Generate tertutup atau tidak aktif. Generate tidak dikirim.", false)
                }
                "REFERENCES_REINSERT" -> {
                    referenceReinserts++
                    if (referenceReinserts > 4) {
                        setTaskStatus("Referensi video tidak masuk", "Chip video referensi tidak muncul di kotak prompt setelah beberapa percobaan ($why). Generate tidak dikirim agar hasil tidak salah.", false)
                    } else {
                        setTaskStatus("Video referensi belum di kotak prompt", "Terdeteksi $why — memilih ulang video dari daftar aset (tanpa unggah ulang)… percobaan $referenceReinserts/4")
                        webView.evaluateJavascript(
                            "window.__flowgenReferencesVerified=false;window.__flowgenInsertPhase=true;window.__flowgenInsertedNames=[];" +
                                "window.__flowgenPendingName='';window.__flowgenChipsBeforeTap=0;window.__flowgenAssetClickDone={};" +
                                "window.__flowgenDlgCloseDone=false;window.__flowgenDlgCloseTries=0;window.__flowgenRestoreCount=0;", null
                        )
                        insertPolls = 0
                        handler.postDelayed({ uploadFlowReferences(0) }, 400L)
                    }
                }
                "INSUFFICIENT_CREDITS" -> {
                    setTaskStatus("Credit Google Flow tidak cukup", "Flow menampilkan peringatan credit untuk output x$taskOutputCount. Generate tidak dikirim; ubah parameter atau pilih akun lain.", false)
                }
                "SETTINGS_VERIFY_WAIT" -> {
                    setTaskStatus("Validasi setelan sebelum Generate #" + (attempt + 1), why.ifBlank { "Menunggu setelan Flow sesuai…" })
                    settingsRecheckCount++
                    if (settingsRecheckCount >= 90) {
                        setTaskStatus("Validasi Generate gagal", "Kode: $full. Setelan Flow terus berubah/tidak cocok. Generate tidak dikirim.", false)
                    } else if (settingsRecheckCount in listOf(3, 8, 20, 30, 45, 60, 75)) {
                        // Settings drifted or were never confirmed: re-run the settings
                        // inspection, which comes back here when it is done.
                        handler.postDelayed({ configureFlowSettings(0) }, 200L)
                    } else if (canRetry) handler.postDelayed({ clickFlowGenerate(attempt + 1) }, nextDelay)
                    else setTaskStatus("Validasi Generate gagal", "Kode: $full. Generate tidak dikirim.", false)
                }
                else -> {
                    val label = when (code) {
                        "PROMPT_VERIFY_WAIT" -> "teks prompt belum sesuai"
                        "PROMPT_COMPOSER_VERIFY_WAIT" -> "kotak prompt belum ditemukan"
                        "REFERENCES_VERIFY_WAIT" -> "foto referensi belum terlihat di prompt"
                        "AGENT_VERIFY_WAIT" -> "mode Agen Flow masih aktif"
                        "GENERATE_BUTTON_WAIT" -> "tombol Generate belum aktif"
                        "FAILURE_WATCH_WAIT" -> "menyiapkan pemantau kegagalan"
                        else -> full.ifBlank { "tidak ada respons" }
                    }
                    setTaskStatus("Validasi sebelum Generate #" + (attempt + 1), "Menunggu: $label ($code)…")
                    if (canRetry) handler.postDelayed({ clickFlowGenerate(attempt + 1) }, nextDelay)
                    else setTaskStatus("Validasi Generate gagal", "Kode terakhir: $full ($label). Generate tidak dikirim.", false)
                }
            }
        }
    }

    private fun verifyGenerationStarted(attempt: Int) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        val allowRetryJson = (!referenceFlowModelUsed).toString()
        val motionJson = taskMotion.toString()
        val durationJson = JSONObject.quote(taskDuration)
        val taskJson = JSONObject.quote(taskId)
        val typeJson = JSONObject.quote(if (taskType.equals("VIDEO", true)) "video" else "gambar")
        val modelJson = JSONObject.quote(taskModel)
        val expected = taskOutputCount.coerceIn(1, 10)
        val script = """
            (function() {
              const st = window.__fgGenState($expected);
              const started = st.running || st.fresh > 0 || st.failNew > 0 || st.promptCleared || st.genDisabled;
              if (started) {
                const why = st.running ? 'proses pembuatan terlihat' : st.fresh > 0 ? 'hasil baru muncul'
                  : st.failNew > 0 ? 'kartu gagal muncul' : st.promptCleared ? 'kotak prompt dikosongkan Flow' : 'tombol Generate nonaktif';
                return 'STARTED|' + why;
              }
              // Flow did not react to the element click (prompt still filled,
              // Generate still enabled, nothing running): press Generate once more
              // with a real Android touch after 6 s, after inspecting it again.
              if ($allowRetryJson && !window.__flowgenGenNativeRetry && st.sinceSubmit >= 6) {
                const Models = window.__fgFlowModels, Video = window.__fgFlowVideo;
                const settings = document.querySelector('button[aria-label="Pemicu setelan"],button[aria-label="Settings trigger"]');
                const inlineControls = document.querySelector('.base-prompt-box .bottom-controls,.prompt-box-body .bottom-controls,.bottom-controls');
                const ctx = {task: $taskJson, type: $typeJson, model: $modelJson, settings, inlineControls};
                if (!Models || !Video || !Models.verify(ctx) || Video.summary(settings || inlineControls).output !== $expected
                  || ($motionJson && Video.summary(settings || inlineControls).duration !== Number($durationJson))
                  || Video.creditBlocked(settings ? settings.closest('.base-prompt-box,flow-base-prompt-box,.prompt-box-body') : inlineControls))
                  return 'RETRY_NOT_VERIFIED';
                const gen = document.querySelector('[data-flowgen-tap="tombol Generate"]')
                  || document.querySelector('button[type="submit"][aria-label="Start generation"]')
                  || document.querySelector('button[type="submit"][aria-label="Mulai pembuatan"]');
                if (gen && !gen.disabled && gen.getAttribute('aria-disabled') !== 'true') {
                  const chk = window.__fgInspect(gen, 'tombol Generate (ulang)');
                  if (chk.ok) {
                    window.__flowgenGenNativeRetry = true;
                    window.__fgMark(gen, 'tombol Generate');
                    return 'NATIVE_TAP|' + chk.x + '|' + chk.y;
                  }
                  if (chk.forceable) {
                    window.__flowgenGenNativeRetry = true;
                    try { gen.click(); } catch (e) {}
                    return 'JS_RETRY|' + st.sinceSubmit;
                  }
                }
              }
              return 'NOT_YET|' + st.sinceSubmit;
            })();
        """.trimIndent()
        webView.evaluateJavascript(inspectorJs + modelPickerJs + script) { raw ->
            val response = raw?.trim('"').orEmpty()
            when {
                response.startsWith("STARTED|") -> {
                    setTaskStatus("Generate dimulai", "Terkonfirmasi: " + response.substringAfter("|") + ". Inspeksi hasil setiap 5 detik…")
                    monitorGenerationCompletion()
                }
                response == "RETRY_NOT_VERIFIED" -> {
                    setTaskStatus("Generate dikirim, tanpa klik ulang", "Identitas model, output atau credit tidak lagi terverifikasi. Tidak menekan Generate lagi; hanya memantau hasil dari perintah pertama.")
                    monitorGenerationCompletion()
                }
                response.startsWith("NATIVE_TAP|") -> {
                    val parts = response.split("|")
                    val x = parts.getOrNull(1)?.toFloatOrNull()
                    val y = parts.getOrNull(2)?.toFloatOrNull()
                    if (x != null && y != null) {
                        setTaskStatus("Generate belum terdeteksi", "Flow belum bereaksi setelah 6 detik — menekan tombol Generate sekali lagi dengan sentuhan langsung (setelah inspeksi)…")
                        dispatchNativeFlowTap(x, y)
                    }
                    handler.postDelayed({ verifyGenerationStarted(attempt + 1) }, 200L)
                }
                response.startsWith("JS_RETRY|") -> {
                    setTaskStatus("Generate belum terdeteksi", "Flow belum bereaksi — menekan tombol Generate sekali lagi langsung pada elemennya…")
                    handler.postDelayed({ verifyGenerationStarted(attempt + 1) }, 200L)
                }
                // ~25 s (200 ms per inspection) so the one-time re-press at 6 s can
                // actually happen before the long-running monitor takes over.
                attempt < 125 -> {
                    setTaskStatus("Memeriksa awal generate", "Inspeksi #" + (attempt + 1) + ": menunggu tanda Google Flow mulai membuat hasil…")
                    handler.postDelayed({ verifyGenerationStarted(attempt + 1) }, 200L)
                }
                else -> {
                    // Nothing visible yet — keep inspecting in the long-running monitor.
                    setTaskStatus("Generate dikirim", "Tanda proses belum terlihat; inspeksi hasil tetap berjalan setiap 5 detik…")
                    monitorGenerationCompletion()
                }
            }
        }
    }

    /**
     * Inspect every 5 s until the generation is finished — success or failure.
     * Phase 1 (INSPECT): reads running/progress %, new result media (compared with
     * the pre-Generate snapshot), and new "Coba lagi" failure cards.
     * Phase 2 (DOWNLOAD): opens ONLY the new results and downloads them in 1K.
     * Failures are handled by monitorGenerationFailure (retry up to 3x).
     */
    private fun monitorGenerationCompletion() {
        if (isFinishing || isDestroyed) return
        // Results already stored (e.g. after renderer recovery) — finalize now.
        if (downloadedResultCount.get() >= taskOutputCount && activeResultDownloads.get() == 0) {
            finishGenerationSuccess()
            return
        }
        if (completionMonitorRunning) return
        completionMonitorRunning = true
        var inspections = 0
        var downloadPolls = 0
        // Batas waktu berbasis jam (bukan jumlah poll) karena interval poll kini
        // dinamis: cepat setelah aksi, lebih lambat saat menunggu.
        var stuckSince = 0L
        var stuckRetries = 0
        var stuckSavedCount = -1
        var downloadStartedAt = 0L
        var allOpenedSince = 0L
        val inspectStartedAt = System.currentTimeMillis()
        var lastSignature = ""
        var stableInspections = 0
        var sawRunning = false
        var idleSince = 0L
        var failAccountedSince = 0L
        val expected = taskOutputCount.coerceIn(1, 10)

        fun finishIfDone(): Boolean {
            if (downloadedResultCount.get() >= taskOutputCount && activeResultDownloads.get() == 0) {
                completionMonitorRunning = false
                finishGenerationSuccess()
                return true
            }
            return false
        }

        fun downloadStep() {
            if (!completionMonitorRunning || isFinishing || isDestroyed) return
            if (finishIfDone()) return
            if (downloadStartedAt == 0L) downloadStartedAt = System.currentTimeMillis()
            // Tunggu hanya selama file sedang dipindahkan dari Flow ke perangkat.
            // Upload ke server berjalan paralel di latar, jadi hasil berikutnya
            // langsung dibuka tanpa menunggu upload hasil sebelumnya selesai.
            if (transfersInProgress.get() > 0) {
                handler.postDelayed({ downloadStep() }, 700L)
                return
            }
            val saved = capturedResultCount.get()
            val isVideoJs = if (taskType.equals("VIDEO", true)) "true" else "false"
            val script = """
                (function() {
                  const saved = $saved;
                  const expected = $expected;
                  const isVideo = $isVideoJs;
                  const visible = e => { if (!e) return false; const r = e.getBoundingClientRect(), s = getComputedStyle(e);
                    return r.width > 0 && r.height > 0 && s.display !== 'none' && s.visibility !== 'hidden'; };
                  const norm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
                  const menus = Array.from(document.querySelectorAll('[role="menu"]')).filter(visible);
                  const items = menus.flatMap(m => Array.from(m.querySelectorAll('[role="menuitem"],button')).filter(visible));
                  let oneK = items.find(e => /^1k( |$)/.test(norm(e.innerText || e.textContent)));
                  if (!oneK && isVideo) {
                    // Video tidak punya opsi 1K: pilih kualitas video asli (720p / 1080p /
                    // "Original size"), utamakan yang BUKAN upscale/GIF agar tidak memakai
                    // kredit tambahan dan file langsung tersedia.
                    const lab = e => norm(e.innerText || e.textContent);
                    const q = items.filter(e => /([0-9]{3,4} ?p\b|original|asli|full size|ukuran penuh)/.test(lab(e)) && !/gif/.test(lab(e)));
                    oneK = q.find(e => !/upscal|ditingkatkan|tingkatkan|\b4k\b|2k/.test(lab(e))) || q[0] || null;
                  }
                  if (oneK && oneK.getAttribute('data-flowgen-1k-clicked') !== '1') {
                    if (!window.__fgClickEl(oneK, isVideo ? 'opsi unduh video' : 'opsi unduh 1K')) return 'INSPECTING';
                    oneK.setAttribute('data-flowgen-1k-clicked', '1');
                    window.__flowgenDlRequested = (window.__flowgenDlRequested || 0) + 1;
                    window.__flowgenViewDownloaded = location.pathname + '#' + (window.__flowgenOpenIndex || 0);
                    return 'DOWNLOAD_1K_SELECTED';
                  }
                  const downloadMedia = items.find(e => /download media|unduh media|^download$|^unduh$/.test(norm(e.innerText || e.textContent)));
                  if (downloadMedia && downloadMedia.getAttribute('data-flowgen-download-menu-clicked') !== '1') {
                    if (!window.__fgClickEl(downloadMedia, 'Download media')) return 'INSPECTING';
                    downloadMedia.setAttribute('data-flowgen-download-menu-clicked', '1');
                    return 'DOWNLOAD_MENU_OPENED';
                  }
                  if ((window.__flowgenDlRequested || 0) > saved) return 'WAITING_DOWNLOAD_FILE';
                  // Poll kini cepat: beri waktu animasi tampilan hasil untuk menutup /
                  // terbuka agar tidak menekan dua kali atau membuka hasil lain.
                  const sinceBack = Date.now() - (window.__flowgenBackAt || 0);
                  const sinceOpen = Date.now() - (window.__flowgenOpenedAt || 0);
                  if (saved >= expected) return 'ALL_SAVED';
                  // Result viewer: own URL (/edit/) or a full-screen dialog with media.
                  const viewerDialog = Array.from(document.querySelectorAll('[role="dialog"]')).filter(visible)
                    .find(d => d.querySelector('img,video') && d.getBoundingClientRect().width > window.innerWidth * 0.8);
                  const onView = location.pathname.includes('/edit/') || location.pathname.includes('/result') || !!viewerDialog;
                  const viewKey = location.pathname + '#' + (window.__flowgenOpenIndex || 0);
                  if (onView) {
                    if (window.__flowgenViewDownloaded === viewKey) {
                      if (sinceBack < 3500) return 'WAITING_CLOSE';
                      // This result is saved → leave the viewer to open the next one.
                      const closeBtn = viewerDialog && Array.from(viewerDialog.querySelectorAll('button')).filter(visible).find(b =>
                        /close|tutup|arrow_back|kembali|back/.test(norm((b.getAttribute('aria-label') || '') + ' ' + (b.innerText || ''))));
                      if (closeBtn) { if (!window.__fgClickEl(closeBtn, 'tutup tampilan hasil')) return 'INSPECTING'; }
                      else history.back();
                      window.__flowgenBackAt = Date.now();
                      return 'BACK_TO_PROJECT';
                    }
                    const scope = viewerDialog || document;
                    const more = Array.from(scope.querySelectorAll('button,[role="button"]')).filter(visible).filter(e =>
                      !e.closest('.prompt-box-body,.base-prompt-box') && e.getAttribute('data-flowgen-more-clicked') !== viewKey
                    ).find(e => /more_vert|more_horiz|opsi lainnya|more options|lainnya|download|unduh/.test(
                      norm((e.getAttribute('aria-label') || '') + ' ' + (e.getAttribute('title') || '') + ' ' + (e.innerText || e.textContent || ''))));
                    if (more) {
                      if (!window.__fgClickEl(more, 'menu opsi hasil')) return 'INSPECTING';
                      more.setAttribute('data-flowgen-more-clicked', viewKey);
                      return 'RESULT_MENU_OPENED';
                    }
                    return 'WAITING_FOR_DOWNLOAD_MENU';
                  }
                  // Project page: open the next NEW result (never the old/reference media).
                  // Which results were already opened is remembered by MEDIA IDENTITY in
                  // sessionStorage: Flow re-renders the grid after the viewer closes, so a
                  // DOM attribute was lost and the FIRST result was re-opened every time
                  // (4 downloads of the same photo).
                  if (sinceOpen < 4000) return 'WAITING_VIEWER';
                  const st = window.__fgGenState(expected);
                  const mediaKey = el => {
                    const raw = el.currentSrc || el.src || el.getAttribute('src') || el.poster || '';
                    return raw.split('#')[0].replace(/=[swh][0-9]+[^/]*$/, '').split('?')[0];
                  };
                  let opened = [];
                  try { opened = JSON.parse(sessionStorage.getItem('flowgen:openedKeys') || '[]'); } catch (e) { opened = []; }
                  if (!Array.isArray(opened)) opened = [];
                  const sorted = st.readyEls.slice()
                    .sort((a, b) => { const ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect(); return ra.top - rb.top || ra.left - rb.left; });
                  let next = sorted.find(el => !opened.includes(mediaKey(el)));
                  // Keys not stable (e.g. blob URLs re-created on render): none of the
                  // visible results matches an opened key → fall back to position.
                  if (opened.length && !sorted.some(el => opened.includes(mediaKey(el)))) {
                    next = sorted[opened.length] || null;
                  }
                  if (!next) return sorted.length ? 'ALL_RESULTS_OPENED|' + opened.length + '/' + sorted.length : 'NO_NEW_RESULT_TO_OPEN';
                  const clickable = next.closest('button,[role="button"],a') || next;
                  if (!window.__fgClickEl(clickable, 'hasil baru ' + (opened.length + 1) + '/' + expected)) return 'INSPECTING';
                  opened.push(mediaKey(next));
                  try { sessionStorage.setItem('flowgen:openedKeys', JSON.stringify(opened)); } catch (e) {}
                  window.__flowgenOpenedKey = mediaKey(next);
                  window.__flowgenOpenIndex = opened.length;
                  window.__flowgenOpenedAt = Date.now();
                  return 'RESULT_OPENED|' + opened.length;
                })();
            """.trimIndent()
            webView.evaluateJavascript(inspectorJs + script) { raw ->
                val full = raw?.trim('"').orEmpty()
                val state = full.substringBefore('|')
                val why = full.substringAfter('|', "")
                logStep("unduh", full)
                val progressText = "Tersimpan: " + downloadedResultCount.get() + "/" + taskOutputCount
                // Laporan status tiap fase unduhan.
                when (state) {
                    "DOWNLOAD_1K_SELECTED" -> { stuckSince = 0L
                        if (taskType.equals("VIDEO", true)) setTaskStatus("Mengunduh video", "Kualitas video dipilih. Menunggu file dari Google Flow. $progressText")
                        else setTaskStatus("Mengunduh hasil resolusi 1K", "Opsi 1K dipilih. Menunggu file dari Google Flow. $progressText") }
                    "DOWNLOAD_MENU_OPENED" -> { stuckSince = 0L
                        setTaskStatus("Memilih kualitas unduhan", "Menu Download media terbuka — memilih " + (if (taskType.equals("VIDEO", true)) "kualitas video" else "1K") + ". $progressText") }
                    "RESULT_OPENED" -> { stuckSince = 0L
                        setTaskStatus("Membuka hasil baru", "Hasil generate baru dibuka untuk diunduh. $progressText") }
                    "ALL_RESULTS_OPENED" -> setTaskStatus("Menunggu file unduhan", "Semua hasil sudah dibuka ($why). $progressText")
                    "RESULT_MENU_OPENED" -> { stuckSince = 0L
                        setTaskStatus("Menu hasil terbuka", "Memilih Download media… $progressText") }
                    "BACK_TO_PROJECT" -> { stuckSince = 0L
                        setTaskStatus("Hasil tersimpan", "Kembali ke project untuk membuka hasil berikutnya. $progressText") }
                    "WAITING_DOWNLOAD_FILE" -> setTaskStatus("Menunggu file unduhan", "Google Flow sedang menyiapkan file 1K. $progressText")
                    "INSPECTING" -> setTaskStatus("Inspeksi sebelum menekan", "Memastikan kontrol unduhan terlihat dan tidak tertutup… $progressText")
                    "WAITING_FOR_DOWNLOAD_MENU" -> setTaskStatus("Menunggu menu unduhan", "Memeriksa tombol opsi hasil hingga fungsi unduh muncul… $progressText")
                    else -> if (downloadPolls % 5 == 0) setTaskStatus("Menyiapkan unduhan hasil", "Status: $state. $progressText")
                }
                downloadPolls += 1
                if (finishIfDone()) return@evaluateJavascript

                // Jangan stuck di proses unduhan: sistem menginspeksi tiap 5 dtk sampai
                // fungsi unduh muncul, lalu mengunduh seperti biasa. Bila fungsi unduh
                // tak kunjung terpicu (menu terbuka tanpa opsi, atau 1K diklik namun
                // file tak pernah mulai), reset flag per-hasil dan picu ulang menu unduh
                // PADA HASIL YANG SAMA agar hasil lain tidak terlewati.
                val stuckWaiting = state == "WAITING_FOR_DOWNLOAD_MENU" || state == "INSPECTING" ||
                    (state == "WAITING_DOWNLOAD_FILE" && transfersInProgress.get() == 0)
                val nowMs = System.currentTimeMillis()
                if (stuckWaiting) { if (stuckSince == 0L) stuckSince = nowMs } else stuckSince = 0L
                // Sebagian output gagal di Flow: semua hasil yang ada sudah dibuka &
                // tersimpan → selesaikan dengan hasil yang ada (tidak menunggu 15 mnt).
                val allOpenedIdle = (state == "ALL_RESULTS_OPENED" || state == "NO_NEW_RESULT_TO_OPEN") &&
                    transfersInProgress.get() == 0 && activeResultDownloads.get() == 0 && downloadedResultCount.get() > 0
                if (allOpenedIdle) { if (allOpenedSince == 0L) allOpenedSince = nowMs } else allOpenedSince = 0L

                if (allOpenedSince > 0L && nowMs - allOpenedSince >= 20_000L) {
                    completionMonitorRunning = false
                    setTaskStatus("Menyimpan hasil yang tersedia", "Semua hasil yang berhasil dibuat sudah tersimpan. $progressText")
                    finishGenerationSuccess()
                } else if (nowMs - downloadStartedAt >= 15 * 60_000L) {
                    completionMonitorRunning = false
                    setTaskStatus("Hasil belum berhasil diunduh", "Generate selesai, tetapi file 1K tidak terkirim dalam 15 menit. $progressText", false)
                    updateGenerationHistoryFailure(
                        if (taskType.equals("VIDEO", true)) "Video Google Flow selesai dibuat tetapi tidak dapat diunduh."
                        else "Hasil Google Flow selesai dibuat tetapi tidak dapat diunduh dalam resolusi 1K."
                    )
                } else if (stuckSince > 0L && nowMs - stuckSince >= 60_000L && stuckRetries >= 3 &&
                    downloadedResultCount.get() > 0 && transfersInProgress.get() == 0 && activeResultDownloads.get() == 0) {
                    // Sudah 3× dipicu ulang (±4 menit) tanpa hasil baru tersimpan: jangan
                    // stuck selamanya — simpan hasil yang sudah ada dan lanjutkan tugas.
                    completionMonitorRunning = false
                    setTaskStatus(
                        "Menyimpan hasil yang tersedia",
                        "Hasil ke-" + (downloadedResultCount.get() + 1) + " tidak bisa diunduh setelah 3× dicoba ulang. $progressText"
                    )
                    finishGenerationSuccess()
                } else if (stuckSince > 0L && nowMs - stuckSince >= 60_000L) {
                    stuckSince = 0L
                    val savedNow = downloadedResultCount.get()
                    if (savedNow != stuckSavedCount) { stuckSavedCount = savedNow; stuckRetries = 0 }
                    stuckRetries += 1
                    setTaskStatus("Mencoba ulang unduhan", "Fungsi unduh belum terpicu — memicu ulang menu unduh pada hasil ini… $progressText")
                    webView.evaluateJavascript(
                        "(function(){" +
                        "document.querySelectorAll('[data-flowgen-1k-clicked],[data-flowgen-download-menu-clicked],[data-flowgen-more-clicked]')" +
                        ".forEach(function(el){el.removeAttribute('data-flowgen-1k-clicked');el.removeAttribute('data-flowgen-download-menu-clicked');el.removeAttribute('data-flowgen-more-clicked');});" +
                        "try{document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',keyCode:27,bubbles:true}));}catch(e){}" +
                        "})();", null)
                    handler.postDelayed({ downloadStep() }, 1500L)
                } else {
                    // Interval dinamis: langkah berikutnya segera setelah aksi (menu
                    // terbuka cepat), sedikit lebih lama saat menunggu tampilan/menu.
                    val next = when (state) {
                        "RESULT_OPENED" -> 1500L
                        "BACK_TO_PROJECT" -> 1200L
                        "DOWNLOAD_1K_SELECTED", "DOWNLOAD_MENU_OPENED", "RESULT_MENU_OPENED" -> 900L
                        "WAITING_DOWNLOAD_FILE", "ALL_SAVED", "WAITING_VIEWER", "WAITING_CLOSE" -> 700L
                        else -> 1500L
                    }
                    handler.postDelayed({ downloadStep() }, next)
                }
            }
        }

        fun inspect() {
            if (!completionMonitorRunning || isFinishing || isDestroyed) return
            if (finishIfDone()) return
            val script = """
                (function() {
                  const st = window.__fgGenState($expected);
                  delete st.readyEls;
                  return JSON.stringify(st);
                })();
            """.trimIndent()
            webView.evaluateJavascript(inspectorJs + script) { raw ->
                if (!completionMonitorRunning || isFinishing || isDestroyed) return@evaluateJavascript
                inspections += 1
                val json = runCatching {
                    JSONObject((org.json.JSONTokener("[" + raw + "]").nextValue() as JSONArray).optString(0))
                }.getOrNull()
                if (json == null) {
                    setTaskStatus("Inspeksi generate #$inspections", "Halaman belum dapat dibaca — mencoba lagi…")
                    handler.postDelayed({ inspect() }, 2000L)
                    return@evaluateJavascript
                }
                val running = json.optBoolean("running")
                val progress = json.optInt("progress", -1)
                val ready = json.optInt("ready")
                val fresh = json.optInt("fresh")
                val failNew = json.optInt("failNew")
                val since = json.optInt("sinceSubmit")
                val signature = "$running|$progress|$ready|$fresh|$failNew"
                if (signature == lastSignature) stableInspections += 1 else { stableInspections = 0; lastSignature = signature }
                val summary = (if (running) "sedang dibuat" + (if (progress >= 0) " $progress%" else "") else "tidak ada proses berjalan") +
                    " • hasil baru $ready/$expected" + (if (fresh > ready) " (+" + (fresh - ready) + " memuat)" else "") +
                    " • gagal $failNew • " + since + " dtk sejak Generate"
                val allAccounted = !running && (ready + failNew) >= expected
                val partialSettled = !running && ready > 0 && stableInspections >= 8
                val failText = json.optString("failText")
                val policyText = json.optString("policyText")
                val nowMs = System.currentTimeMillis()
                if (running || fresh > 0) { sawRunning = true; idleSince = 0L }
                else if (idleSince == 0L) idleSince = nowMs
                val idleMs = if (idleSince > 0L) nowMs - idleSince else 0L
                if (!(allAccounted && ready == 0)) failAccountedSince = 0L
                else if (failAccountedSince == 0L) failAccountedSince = nowMs
                when {
                    !running && ready == 0 && policyText.isNotBlank() && (sawRunning || since >= 20) && idleMs >= 4_000L -> {
                        // Flow menampilkan kartu "Failed — Our policies prevent…". Coba ulang
                        // dengan referensi yang sama pasti ditolak lagi: hentikan sekarang.
                        completionMonitorRunning = false
                        markFailureHandledInPage()
                        handleDetectedGenerationFailure("Kartu gagal Google Flow: $policyText", failNew.coerceAtLeast(1))
                    }
                    allAccounted && ready == 0 && failAccountedSince > 0L && nowMs - failAccountedSince >= 12_000L -> {
                        // Monitor kegagalan belum bereaksi — proses langsung dari inspeksi
                        // agar tidak berputar "gagal N" tanpa akhir.
                        completionMonitorRunning = false
                        markFailureHandledInPage()
                        handleDetectedGenerationFailure(
                            "Terdeteksi $failNew output gagal pada batch ini. " + failText.ifBlank { "Kartu gagal muncul di Google Flow." },
                            failNew.coerceAtLeast(1)
                        )
                    }
                    allAccounted && ready == 0 -> {
                        // Every output failed — monitorGenerationFailure records/retries it.
                        setTaskStatus("Inspeksi #$inspections: generate GAGAL", "$summary. Kegagalan diproses (coba ulang otomatis bila tersedia)…")
                        handler.postDelayed({ inspect() }, 2000L)
                    }
                    sawRunning && !running && ready == 0 && failNew == 0 && idleMs >= 180_000L -> {
                        // Progres sempat berjalan lalu hilang tanpa hasil maupun kartu gagal.
                        completionMonitorRunning = false
                        failureMonitorRunning = false
                        val msg = "Proses generate di Google Flow berhenti tanpa hasil (progres hilang, tidak ada video/gambar baru selama 3 menit)."
                        setTaskStatus("Generate berhenti tanpa hasil", msg, false)
                        updateGenerationHistoryFailure(msg)
                    }
                    allAccounted || partialSettled -> {
                        setTaskStatus(
                            "Inspeksi #$inspections: generate SELESAI",
                            "$summary. Inspeksi berhenti — mengunduh $ready hasil baru dalam 1K…"
                        )
                        downloadStep()
                    }
                    System.currentTimeMillis() - inspectStartedAt >= 30 * 60_000L -> {
                        completionMonitorRunning = false
                        setTaskStatus("Generate tidak selesai", "Setelah 30 menit inspeksi, Google Flow belum menyelesaikan generate. $summary.", false)
                        updateGenerationHistoryFailure("Google Flow tidak menyelesaikan generate dalam 30 menit.")
                    }
                    else -> {
                        setTaskStatus("Inspeksi generate #$inspections", summary)
                        handler.postDelayed({ inspect() }, 2000L)
                    }
                }
            }
        }
        inspect()
    }

    private fun handleFlowDownload(
        downloadUrl: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (downloadUrl.isBlank() || !downloadedFlowUrls.add(downloadUrl)) return
        if (appUserId.isBlank() || appAccessToken.isBlank() || historyRowId.isBlank()) {
            downloadedFlowUrls.remove(downloadUrl)
            setTaskStatus("Tidak dapat menyimpan hasil", "Sesi FLOWGEN atau riwayat Supabase tidak tersedia.", false)
            return
        }
        activeResultDownloads.incrementAndGet()
        transfersInProgress.incrementAndGet()
        setTaskStatus(
            "Mengunduh hasil Google Flow",
            "File hasil sedang diunduh. Selesai: " + downloadedResultCount.get() + "/" + taskOutputCount
        )
        if (downloadUrl.startsWith("blob:") || downloadUrl.startsWith("data:")) {
            streamBlobResultFromWebView(downloadUrl, contentDisposition, mimeType)
            return
        }
        Thread({
            var file: File? = null
            var captured = false
            try {
                check(downloadUrl.startsWith("http://") || downloadUrl.startsWith("https://")) {
                    "Google Flow memberikan URL unduhan yang tidak didukung."
                }
                val guessedName = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
                    .ifBlank { "flowgen-result-" + System.currentTimeMillis() }
                val safeName = guessedName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                file = File(cacheDir, "flowgen_" + taskId + "_" + System.currentTimeMillis() + "_" + safeName)
                val connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 30000
                    readTimeout = 180000
                    setRequestProperty("User-Agent", userAgent.orEmpty().ifBlank { WebSettings.getDefaultUserAgent(this@GoogleFlowBrowserActivity) })
                    setRequestProperty("Referer", FLOW_URL)
                    CookieManager.getInstance().getCookie(downloadUrl)?.takeIf { it.isNotBlank() }?.let {
                        setRequestProperty("Cookie", it)
                    }
                }
                val responseCode = connection.responseCode
                check(responseCode in 200..299) { "Unduhan Google Flow gagal ($responseCode)." }
                val responseMime = connection.contentType?.substringBefore(';')?.ifBlank { mimeType.orEmpty() } ?: mimeType.orEmpty()
                connection.inputStream.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                connection.disconnect()
                check(file.exists() && file.length() > 0L) { "File hasil Google Flow kosong." }
                markResultCaptured()
                captured = true
                uploadDownloadedResultInBackground(file, safeName, responseMime, downloadUrl)
                file = null
            } catch (error: Exception) {
                if (!captured) transferEnded()
                file?.delete()
                recordResultDownloadFailure(downloadUrl, error.message ?: "Unduhan Google Flow gagal.")
                finishActiveResultDownload()
            }
        }, "FlowGen-Result-Download").start()
    }

    private fun streamBlobResultFromWebView(downloadUrl: String, contentDisposition: String?, mimeType: String?) {
        val busy = synchronized(blobTransferLock) {
            if (blobTransferSourceUrl.isNotBlank() && blobTransferSourceUrl != downloadUrl) {
                true
            } else {
                blobTransferSourceUrl = downloadUrl
                false
            }
        }
        if (busy) {
            // One blob transfer slot per activity: never clobber an active file.
            // The completion monitor will retry this URL after the slot frees up.
            transferEnded()
            recordResultDownloadFailure(downloadUrl, "Transfer hasil lain masih berjalan; unduhan ini dijadwalkan ulang.")
            finishActiveResultDownload()
            return
        }
        val urlJson = JSONObject.quote(downloadUrl)
        val tokenJson = JSONObject.quote(blobTransferToken)
        val nameJson = JSONObject.quote(URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType).ifBlank { "flowgen-result" })
        val mimeJson = JSONObject.quote(mimeType.orEmpty())
        val script = """
            (async function() {
              const token = $tokenJson;
              try {
                const response = await fetch($urlJson);
                if (!response.ok) throw new Error('Blob result fetch failed: ' + response.status);
                const blob = await response.blob();
                const mime = blob.type || $mimeJson || '';
                let name = $nameJson;
                if (!/\\.[a-z0-9]{2,5}$/i.test(name)) {
                  const ext = mime==='video/mp4'?'mp4':mime==='video/webm'?'webm':mime==='video/quicktime'?'mov':
                    mime==='image/jpeg'?'jpg':mime==='image/webp'?'webp':mime==='image/avif'?'avif':'png';
                  name = name + '.' + ext;
                }
                FlowGenBridge.begin(token, name, mime);
                const reader = blob.stream().getReader();
                while (true) {
                  const item = await reader.read();
                  if (item.done) break;
                  const bytes = item.value;
                  let binary = '';
                  for (let i=0; i<bytes.length; i+=0x8000) {
                    binary += String.fromCharCode.apply(null, bytes.subarray(i, i+0x8000));
                  }
                  FlowGenBridge.append(token, btoa(binary));
                }
                FlowGenBridge.finish(token);
              } catch (error) {
                FlowGenBridge.fail(token, String(error));
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
        handler.postDelayed({
            val timedOut = synchronized(blobTransferLock) {
                if (blobTransferSourceUrl != downloadUrl) {
                    false
                } else {
                    runCatching { blobTransferStream?.close() }
                    runCatching { blobTransferFile?.delete() }
                    blobTransferStream = null
                    blobTransferFile = null
                    blobTransferName = ""
                    blobTransferMime = ""
                    blobTransferSourceUrl = ""
                    true
                }
            }
            if (timedOut) {
                transferEnded()
                recordResultDownloadFailure(downloadUrl, "Transfer file hasil Google Flow melewati batas waktu 10 menit.")
                finishActiveResultDownload()
            }
        }, 600000L)
    }

    private inner class FlowGenJavascriptBridge {
        @JavascriptInterface
        fun begin(token: String, fileName: String, mimeType: String) {
            if (token != blobTransferToken) return
            synchronized(blobTransferLock) {
                runCatching { blobTransferStream?.close() }
                runCatching { blobTransferFile?.delete() }
                val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                blobTransferFile = File(cacheDir, "flowgen_blob_" + taskId + "_" + System.currentTimeMillis() + "_" + safeName)
                blobTransferStream = FileOutputStream(blobTransferFile!!)
                blobTransferName = safeName
                blobTransferMime = mimeType
            }
        }

        @JavascriptInterface
        fun append(token: String, chunkBase64: String) {
            if (token != blobTransferToken || chunkBase64.isBlank()) return
            val bytes = Base64.decode(chunkBase64, Base64.DEFAULT)
            synchronized(blobTransferLock) {
                blobTransferStream?.write(bytes)
            }
        }

        @JavascriptInterface
        fun finish(token: String) {
            if (token != blobTransferToken) return
            val file: File?
            val name: String
            val mime: String
            val sourceUrl: String
            synchronized(blobTransferLock) {
                runCatching { blobTransferStream?.flush() }
                runCatching { blobTransferStream?.close() }
                blobTransferStream = null
                file = blobTransferFile
                name = blobTransferName
                mime = blobTransferMime
                sourceUrl = blobTransferSourceUrl
                blobTransferFile = null
                blobTransferName = ""
                blobTransferMime = ""
                blobTransferSourceUrl = ""
            }
            if (sourceUrl.isBlank()) return
            if (file != null && file.exists() && file.length() > 0L) {
                markResultCaptured()
                uploadDownloadedResultInBackground(file, name, mime, sourceUrl)
            } else {
                transferEnded()
                recordResultDownloadFailure(sourceUrl, "File hasil Google Flow kosong setelah dibaca.")
                finishActiveResultDownload()
            }
        }

        @JavascriptInterface
        fun fail(token: String, message: String) {
            if (token != blobTransferToken) return
            synchronized(blobTransferLock) {
                runCatching { blobTransferStream?.close() }
                runCatching { blobTransferFile?.delete() }
                blobTransferStream = null
                blobTransferFile = null
            }
            val sourceUrl = synchronized(blobTransferLock) { blobTransferSourceUrl.also { blobTransferSourceUrl = "" } }
            if (sourceUrl.isBlank()) return
            transferEnded()
            recordResultDownloadFailure(sourceUrl, message.take(300))
            finishActiveResultDownload()
        }
    }

    private fun markResultCaptured() {
        transfersInProgress.updateAndGet { (it - 1).coerceAtLeast(0) }
        val captured = capturedResultCount.incrementAndGet()
        // Video kadang langsung terunduh begitu "Download" ditekan (tanpa submenu
        // kualitas). Tandai hasil yang sedang dibuka sebagai sudah diunduh agar
        // sistem menutup tampilan dan lanjut ke hasil berikutnya — bukan menunggu
        // menu kualitas yang tidak pernah muncul.
        handler.post {
            if (isFinishing || isDestroyed || !::webView.isInitialized) return@post
            webView.evaluateJavascript(
                "(function(){window.__flowgenDlRequested=Math.max(window.__flowgenDlRequested||0,$captured);" +
                    "if(!window.__flowgenViewDownloaded||window.__flowgenViewDownloaded!==location.pathname+'#'+(window.__flowgenOpenIndex||0))" +
                    "{window.__flowgenViewDownloaded=location.pathname+'#'+(window.__flowgenOpenIndex||0);window.__flowgenBackAt=Date.now();}})();",
                null
            )
        }
    }

    private fun transferEnded() {
        transfersInProgress.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    private fun uploadDownloadedResultInBackground(file: File, fileName: String, mimeType: String?, sourceUrl: String? = null) {
        val generation = batchGeneration
        Thread({
            var uploadFile = file
            var uploadName = fileName
            try {
                var finalMime = resolveResultMimeType(mimeType, fileName)
                // MOTION: tempel audio asli video gerakan ke video hasil Flow.
                if (taskMotionAudio.isNotBlank() && finalMime.startsWith("video/")) {
                    handler.post { if (!isFinishing && !isDestroyed) setTaskStatus("Menempel suara asli", "Mengganti audio hasil dengan suara video referensi gerakan…") }
                    runCatching { FlowMotion.mergeAudio(this, file, taskMotionAudio) }
                        .onSuccess { merged ->
                            uploadFile = merged
                            uploadName = fileName.substringBeforeLast('.', fileName) + ".mp4"
                            finalMime = "video/mp4"
                        }
                        .onFailure { e ->
                            handler.post {
                                if (!isFinishing && !isDestroyed) setTaskStatus("Suara asli tidak bisa ditempel", (e.message ?: "Format audio tidak didukung") + " — hasil disimpan dengan audio Flow.")
                            }
                        }
                }
                val index = resultIndexSeq.incrementAndGet()
                // Upload berjalan paralel dengan unduhan hasil berikutnya; coba
                // ulang singkat agar gangguan jaringan sesaat tidak menggagalkan hasil.
                var storagePath = ""
                var lastError: Exception? = null
                for (attempt in 0 until 3) {
                    try {
                        storagePath = uploadResultToSupabase(uploadFile, uploadName, finalMime, index)
                        lastError = null
                        break
                    } catch (e: Exception) {
                        lastError = e
                        if (attempt < 2) Thread.sleep(1500L * (attempt + 1))
                    }
                }
                lastError?.let { throw it }
                // Batch sudah berganti (browser lanjut ke batch berikutnya): abaikan.
                if (generation != batchGeneration) return@Thread
                if (!uploadedResultPaths.contains(storagePath)) uploadedResultPaths.add(storagePath)
                persistTaskState()
                persistUploadedPathsToHistory()
                val signedUrl = createResultSignedUrl(storagePath)
                uploadedResultUrls.add(signedUrl)
                downloadedResultCount.incrementAndGet()
                persistTaskState()
                handler.post {
                    if (!isFinishing && !isDestroyed) {
                        setTaskStatus(
                            "Hasil tersimpan di Supabase",
                            "Berhasil menyimpan " + downloadedResultCount.get() + "/" + taskOutputCount + " file. Masa simpan 24 jam."
                        )
                    }
                }
            } catch (error: Exception) {
                if (generation == batchGeneration) {
                    capturedResultCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                    handler.post {
                        if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                            webView.evaluateJavascript(
                                "window.__flowgenDlRequested=Math.max(0,(window.__flowgenDlRequested||0)-1);", null
                            )
                        }
                    }
                    recordResultDownloadFailure(sourceUrl, error.message ?: "Upload hasil ke Supabase gagal.")
                }
            } finally {
                file.delete()
                if (uploadFile !== file) uploadFile.delete()
                if (generation == batchGeneration) finishActiveResultDownload()
            }
        }, "FlowGen-Result-Storage").start()
    }

    private fun recordResultDownloadFailure(downloadUrl: String?, message: String) {
        resultDownloadFailures.incrementAndGet()
        if (!downloadUrl.isNullOrBlank()) downloadedFlowUrls.remove(downloadUrl)
        handler.post {
            if (!isFinishing && !isDestroyed) {
                webView.evaluateJavascript(
                    "document.querySelectorAll('[data-flowgen-auto-download],[data-flowgen-auto-media]').forEach(e=>{e.removeAttribute('data-flowgen-auto-download');e.removeAttribute('data-flowgen-auto-media');});",
                    null
                )
                setTaskStatus("Unduhan gagal, sistem mencoba kembali", message, true)
            }
        }
    }

    private fun finishActiveResultDownload() {
        val remaining = activeResultDownloads.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (downloadedResultCount.get() >= taskOutputCount && remaining == 0) {
            finishGenerationSuccess()
        }
    }

    private fun resolveResultMimeType(provided: String?, fileName: String): String {
        val mime = provided.orEmpty().substringBefore(';').trim().lowercase()
        if (mime in setOf("image/png", "image/jpeg", "image/webp", "image/avif", "video/mp4", "video/webm", "video/quicktime")) return mime
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            else -> throw IllegalStateException("Format hasil tidak didukung untuk penyimpanan Supabase: " + fileName)
        }
    }

    private fun uploadResultToSupabase(file: File, fileName: String, mimeType: String, index: Int): String {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
        val storagePath = appUserId + "/" + taskId + "/" + index.toString().padStart(2, '0') + "_" + safeName
        val encodedPath = Uri.encode(storagePath, "/")
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') + "/storage/v1/object/generation-results/" + encodedPath
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30000
            readTimeout = 180000
            doOutput = true
            setFixedLengthStreamingMode(file.length())
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer " + appAccessToken)
            setRequestProperty("Content-Type", mimeType)
            setRequestProperty("x-upsert", "true")
        }
        file.inputStream().use { input ->
            connection.outputStream.use { output -> input.copyTo(output) }
        }
        val code = connection.responseCode
        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "Upload Supabase gagal ($code): " + response.take(240) }
        return storagePath
    }

    private fun createResultSignedUrl(storagePath: String): String {
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') +
            "/storage/v1/object/sign/generation-results/" + Uri.encode(storagePath, "/")
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer " + appAccessToken)
            setRequestProperty("Content-Type", "application/json")
        }
        connection.outputStream.use { it.write("""{"expiresIn":86400}""".toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "Pembuatan tautan hasil Supabase gagal ($code): " + response.take(240) }
        val signed = JSONObject(response).optString("signedURL")
            .ifBlank { JSONObject(response).optString("signedUrl") }
        check(signed.isNotBlank()) { "Supabase tidak mengembalikan signed URL." }
        if (signed.startsWith("http")) return signed
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        val relative = signed.trimStart('/')
        return if (relative.startsWith("storage/v1/")) base + "/" + relative
        else base + "/storage/v1/" + relative
    }

    private fun persistUploadedPathsToHistory() {
        val metadata = historyMetadata()
            .put("task_id", taskId)
            .put("provider", "google_flow")
            .put("model", recordedTaskModel)
            .put("ratio", taskRatio)
            .put("output_count", taskOutputCount)
            .put("duration", recordedTaskDuration)
            .put("account_slot", accountSlot)
            .put("reference_count", taskReferenceUris.size)
            .put("reference_names", JSONArray(taskReferenceNames))
            .put("storage_paths", JSONArray(uploadedResultPaths.toList()))
            .put("results_saved_at", java.time.Instant.now().toString())
            .put("expires_at", java.time.Instant.now().plusSeconds(86400).toString())
        patchGenerationHistory(JSONObject().put("metadata", metadata))
    }

    private fun finishGenerationSuccess() {
        if (historyFinalized || historyFinalizeInProgress || isFinishing || isDestroyed) return
        historyFinalizeInProgress = true
        completionMonitorRunning = false
        failureMonitorRunning = false
        val savedAt = java.time.Instant.now()
        val expiresAt = savedAt.plusSeconds(86400)
        val metadata = historyMetadata()
            .put("task_id", taskId)
            .put("provider", "google_flow")
            .put("model", recordedTaskModel)
            .put("ratio", taskRatio)
            .put("output_count", taskOutputCount)
            .put("duration", recordedTaskDuration)
            .put("account_slot", accountSlot)
            .put("reference_count", taskReferenceUris.size)
            .put("reference_names", JSONArray(taskReferenceNames))
            .put("storage_paths", JSONArray(uploadedResultPaths.toList()))
            .put("results_saved_at", savedAt.toString())
            .put("expires_at", expiresAt.toString())
        val body = JSONObject()
            .put("status", "success")
            .put("result_urls", JSONArray(uploadedResultUrls.toList()))
            .put("metadata", metadata)
        Thread({
            var lastError: Exception? = null
            var success = false
            for (attempt in 0..2) {
                try {
                    patchGenerationHistory(body)
                    success = true
                    break
                } catch (error: Exception) {
                    lastError = error
                    if (attempt < 2) Thread.sleep(1500L)
                }
            }
            handler.post {
                historyFinalizeInProgress = false
                if (success) {
                    historyFinalized = true
                    persistTaskState()
                    if (batchIndex < 0) {
                        Toast.makeText(
                            applicationContext,
                            "✅ Generate berhasil — " + uploadedResultUrls.size + " hasil tersimpan di History",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    if (!isFinishing && !isDestroyed) {
                        setTaskStatus(
                            "GENERATE BERHASIL",
                            uploadedResultUrls.size.toString() + " hasil sudah tersimpan di Supabase. Kembali ke halaman Generate…",
                            false
                        )
                        // Generate selesai: kembali otomatis ke halaman Generate Google
                        // Flow di dalam aplikasi FLOWGEN, alih-alih tetap tertahan di
                        // halaman Google Flow. Biarkan pesan sukses terlihat sebentar
                        // sebelum aktivitas ditutup.
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed) {
                                setResult(RESULT_OK, bulkResultIntent(true))
                                // Bulk Flow: lanjut batch berikutnya di browser yang sama.
                                if (!advanceToNextBatch()) finish()
                            }
                        }, 200L)
                    }
                } else if (!isFinishing && !isDestroyed) {
                    setTaskStatus("Hasil tersimpan, riwayat sedang dicoba ulang", lastError?.message ?: "Pembaruan riwayat Supabase gagal.", true)
                    handler.postDelayed({ finishGenerationSuccess() }, 5000L)
                }
            }
        }, "FlowGen-History-Success").start()
    }

    private fun updateGenerationHistoryFailure(message: String) {
        if (historyRowId.isBlank() || historyFinalized || historyFinalizeInProgress) return
        historyFinalizeInProgress = true
        val metadata = historyMetadata()
            .put("task_id", taskId)
            .put("provider", "google_flow")
            .put("model", recordedTaskModel)
            .put("ratio", taskRatio)
            .put("output_count", taskOutputCount)
            .put("duration", recordedTaskDuration)
            .put("account_slot", accountSlot)
            .put("error", message.take(500))
            .put("storage_paths", JSONArray(uploadedResultPaths.toList()))
            .put("results_saved_at", java.time.Instant.now().toString())
            .put("expires_at", java.time.Instant.now().plusSeconds(86400).toString())
        val body = JSONObject()
            .put("status", "failed")
            .put("result_urls", JSONArray(uploadedResultUrls.toList()))
            .put("metadata", metadata)
        Thread({
            var lastError: Exception? = null
            var success = false
            for (attempt in 0..2) {
                try {
                    patchGenerationHistory(body)
                    success = true
                    break
                } catch (error: Exception) {
                    lastError = error
                    if (attempt < 2) Thread.sleep(1500L)
                }
            }
            handler.post {
                historyFinalizeInProgress = false
                if (success) {
                    historyFinalized = true
                    persistTaskState()
                } else if (!isFinishing && !isDestroyed) {
                    setTaskStatus("Riwayat gagal diperbarui", lastError?.message ?: "Pembaruan status Supabase gagal.", false)
                }
            }
        }, "FlowGen-History-Failure").start()
    }

    private fun patchGenerationHistory(body: JSONObject) {
        check(historyRowId.isNotBlank() && appAccessToken.isNotBlank()) { "ID riwayat atau sesi Supabase tidak tersedia." }
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') +
            "/rest/v1/generation_history?id=eq." + Uri.encode(historyRowId)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer " + appAccessToken)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "Pembaruan riwayat Supabase gagal ($code): " + response.take(240) }
    }

    /** Persist Generate submission state across page reloads and app backgrounding. */
    private fun monitorGenerationFailure() {
        if (failureMonitorRunning || taskPrompt.isBlank()) return
        failureMonitorRunning = true
        val prefs = getSharedPreferences("flowgen_retry_log", Context.MODE_PRIVATE)
        val submittedKey = "${retryLogKey}_submitted"
        val baselineKey = "${retryLogKey}_retry_baseline"
        val signaturesKey = "${retryLogKey}_retry_signatures"
        fun poll() {
            if (!failureMonitorRunning || isFinishing || isDestroyed || !::webView.isInitialized) return
            val submitted = prefs.getBoolean(submittedKey, false)
            val baseline = prefs.getInt(baselineKey, -1)
            val baselineSignatures = JSONObject.quote(prefs.getString(signaturesKey, "[]").orEmpty())
            val safeTaskId = JSONObject.quote(taskId)
            val script = """
                (function() {
                  const taskKey = $safeTaskId;
                  const submittedKey = 'flowgen:' + taskKey + ':submitted';
                  const baselineKey = 'flowgen:' + taskKey + ':baseline';
                  const signaturesKey = 'flowgen:' + taskKey + ':signatures';
                  const outputCountKey = 'flowgen:' + taskKey + ':outputCount';
                  const visible = e => { const r=e.getBoundingClientRect(),s=getComputedStyle(e); return r.width>0&&r.height>0&&s.display!=="none"&&s.visibility!=="hidden"; };
                  const retries = () => window.__fgFailureMarkers ? window.__fgFailureMarkers() : Array.from(document.querySelectorAll('button,[role="button"]')).filter(visible).filter(e => {
                    const label=(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim().toLowerCase();
                    const aria=(e.getAttribute('aria-label')||'').trim().toLowerCase();
                    return label==='coba lagi'||label==='try again'||aria==='coba lagi'||aria==='try again';
                  });
                  const signatures = () => retries().map(e => {
                    const card=e.closest('article,[role="listitem"],[data-testid]')||e.parentElement?.parentElement||e.parentElement;
                    const body=((card&&(card.innerText||card.textContent))||(e.innerText||e.textContent)||'').replace(/\s+/g,' ').trim().toLowerCase().slice(0,500);
                    return ((e.getAttribute('aria-label')||'coba lagi').trim().toLowerCase()+'|'+body);
                  });
                  if (!window.__flowgenFailureListener) {
                    window.__flowgenFailureListener=true;
                    window.__flowgenGenerateClicked=localStorage.getItem(submittedKey)==="1"||$submitted;
                    const saved=parseInt(localStorage.getItem(baselineKey)||'',10);
                    window.__flowgenRetryBaseline=Number.isFinite(saved)?saved:($baseline>=0?$baseline:retries().length);
                    try { window.__flowgenRetrySignatures=JSON.parse(localStorage.getItem(signaturesKey)||$baselineSignatures||'[]'); } catch(e) { window.__flowgenRetrySignatures=[]; }
                    window.__flowgenOutputCount=parseInt(localStorage.getItem(outputCountKey)||'',10)||0;
                    // Exposed so FLOWGEN's own Generate click (mobile → button) arms
                    // the failure watch explicitly, not only the desktop submit button.
                    window.__flowgenArmFailureWatch=function(){
                        window.__flowgenGenerateClicked=true;
                        window.__flowgenFailureHandled=false;
                        window.__flowgenRetryBaseline=retries().length;
                        window.__flowgenRetrySignatures=signatures();
                        const settings=document.querySelector('button[aria-label="Pemicu setelan"]');
                        const settingsText=(settings&&(settings.innerText||settings.textContent)||'').replace(/\s+/g,' ').trim();
                        const outputMatch=settingsText.match(/(?:^|\s)x\s*(\d+)(?:\s|$)/i);
                        window.__flowgenOutputCount=outputMatch?parseInt(outputMatch[1],10):0;
                        if(window.__flowgenOutputCount>0)localStorage.setItem(outputCountKey,String(window.__flowgenOutputCount));
                        localStorage.setItem(submittedKey,"1");
                        localStorage.setItem(baselineKey,String(window.__flowgenRetryBaseline));
                        localStorage.setItem(signaturesKey,JSON.stringify(window.__flowgenRetrySignatures));
                      };
                    document.addEventListener("click",function(event){
                      const target=event.target&&event.target.closest?event.target.closest('button[type="submit"][aria-label="Mulai pembuatan"],button[type="submit"][aria-label="Start creation"]'):null;
                      if(target) window.__flowgenArmFailureWatch();
                    },true);
                  }
                  // Refresh output count on every monitor poll; Flow may update the
                  // settings control after the click listener has been installed.
                  const readOutputCount=()=>{
                    const candidates=Array.from(document.querySelectorAll('button,[role="button"]'))
                      .filter(visible)
                      .map(e=>(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim());
                    const settings=document.querySelector('button[aria-label="Pemicu setelan"]');
                    if(settings)candidates.unshift((settings.innerText||settings.textContent||'').replace(/\s+/g,' ').trim());
                    for(const candidate of candidates){
                      const match=candidate.match(/(?:^|\s)x\s*(\d+)(?:\s|$)/i);
                      if(match){const count=parseInt(match[1],10);if(count>=1&&count<=10)return count;}
                    }
                    return window.__flowgenOutputCount||0;
                  };
                  const liveOutputCount=readOutputCount();
                  if(liveOutputCount>0){
                    window.__flowgenOutputCount=liveOutputCount;
                    localStorage.setItem(outputCountKey,String(liveOutputCount));
                  }
                  if(!window.__flowgenGenerateClicked||window.__flowgenFailureHandled)return JSON.stringify({submitted:!!window.__flowgenGenerateClicked});
                  const current=retries();
                  const currentSignatures=signatures();
                  const previous=Array.isArray(window.__flowgenRetrySignatures)?window.__flowgenRetrySignatures:[];
                  // Multiset difference counts duplicate failure cards correctly and also
                  // detects an existing card whose failure text changed after this submit.
                  const unmatched=previous.slice();
                  const added=[];
                  currentSignatures.forEach(sig=>{const at=unmatched.indexOf(sig);if(at>=0)unmatched.splice(at,1);else added.push(sig);});
                  const newFailureCount=Math.max(added.length,current.length-window.__flowgenRetryBaseline,0);
                  if(newFailureCount<=0)
                    return JSON.stringify({submitted:true,baseline:window.__flowgenRetryBaseline,signatures:JSON.stringify(previous)});
                  const retry=current[Math.max(0,current.length-1)];
                  window.__flowgenFailureHandled=true;
                  window.__flowgenGenerateClicked=false;
                  localStorage.removeItem(submittedKey);
                  let card=retry;
                  let detail='';
                  for(let depth=0;card&&depth<7;depth++,card=card.parentElement){
                    const text=((card.innerText||card.textContent)||'').replace(/\s+/g,' ').trim();
                    if(/maaf, gambar ini gagal dibuat|tidak perlu menggunakan kredit/i.test(text)){detail=text;break;}
                  }
                  if(!detail&&retry.tagName!=='BUTTON')detail=((retry.innerText||retry.textContent)||'').replace(/\s+/g,' ').trim();
                  if(!detail)detail=((retry.parentElement&&(retry.parentElement.innerText||retry.parentElement.textContent))||retry.innerText||'Tombol Coba lagi muncul').replace(/\s+/g,' ').trim();
                  detail=detail.slice(0,300);
                  const outputCount=liveOutputCount||window.__flowgenOutputCount||parseInt(localStorage.getItem(outputCountKey)||'',10)||0;
                  const message='Terdeteksi '+newFailureCount+' output gagal pada batch ini. '+detail;
                  return JSON.stringify({failed:true,submitted:false,message:message,failureCount:newFailureCount,outputCount:outputCount});
                })();
            """.trimIndent()
            webView.evaluateJavascript(script) { raw ->
                val decoded=runCatching { org.json.JSONTokener(raw.orEmpty()).nextValue().toString() }.getOrDefault("")
                if(decoded.startsWith("{")) {
                    val result=runCatching { JSONObject(decoded) }.getOrNull()
                    if(result!=null) {
                        if(result.optBoolean("submitted")) {
                            val edit=prefs.edit().putBoolean(submittedKey,true).putInt(baselineKey,result.optInt("baseline",baseline))
                            result.optString("signatures").takeIf { it.isNotBlank() }?.let { edit.putString(signaturesKey,it) }
                            edit.apply()
                        }
                        if(result.optBoolean("failed")) {
                            prefs.edit().putBoolean(submittedKey,false).putInt(baselineKey,-1).putString(signaturesKey,"[]").apply()
                            val detectedFailures = result.optInt("failureCount", 1).coerceAtLeast(1)
                            val observedOutputCount = result.optInt("outputCount", 0)
                            // Observations describe a failure; they are never permission
                            // to increase the requested output count on the next attempt.
                            val drift = if (observedOutputCount > 0 && observedOutputCount != taskOutputCount)
                                " Setelan Flow terlihat x$observedOutputCount; permintaan tetap x$taskOutputCount." else ""
                            handleDetectedGenerationFailure(result.optString("message") + drift, detectedFailures)
                        }
                    }
                }
                if(failureMonitorRunning&&!isFinishing&&!isDestroyed)handler.postDelayed({poll()},1000L)
            }
        }
        poll()
    }
    private fun handleDetectedGenerationFailure(message: String, detectedFailures: Int) {
        if (isFinishing || isDestroyed) return
        // Ditolak kebijakan Google Flow (mis. "Our policies prevent editing or
        // generating speech for people in uploaded videos"): mencoba ulang dengan
        // referensi yang sama pasti gagal lagi — hentikan dan jelaskan alasannya.
        if (isPolicyRejection(message)) {
            // Motion + Flow menilai PROMPT bermasalah ("Coba perintah lain") → coba
            // sekali lagi dengan prompt gerakan netral (kredit gagal dikembalikan Flow).
            if (isPromptRejection(message) && taskMotionSafePrompt.isNotBlank() && !motionSafeRetried &&
                taskPrompt.trim() != taskMotionSafePrompt.trim()) {
                motionSafeRetried = true
                taskPrompt = taskMotionSafePrompt
                completionMonitorRunning = false
                generationSubmitted = false
                submittedExactModelVerified = false
                clearReferenceConsent()
                settingsRecheckCount = 0
                referenceReinserts = 0
                taskReferencesDelivered = false
                lastReferenceFeedAt = 0L
                allowReferenceRefeed = false
                persistTaskState()
                setTaskStatus(
                    "Prompt ditolak Google Flow",
                    "Flow menilai prompt mungkin melanggar kebijakan. Mencoba ulang 1x dengan prompt gerakan netral: \"" + taskPrompt.take(140) + "\""
                )
                handler.postDelayed({
                    if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                        webView.evaluateJavascript(RETRY_RESET_JS, null)
                        runPromptAutomation(taskPrompt, 0)
                    }
                }, 600L)
                return
            }
            failureMonitorRunning = false
            completionMonitorRunning = false
            val reason = policyReasonText(message)
            getSharedPreferences("flowgen_retry_log", Context.MODE_PRIVATE).edit()
                .putString("${retryLogKey}_message", reason)
                .apply()
            updateGenerationHistoryFailure(reason)
            setTaskStatus("Ditolak kebijakan Google Flow", reason, false)
            return
        }
        retryCount = (retryCount + 1).coerceAtMost(3)
        val failedOutputs = detectedFailures.coerceAtLeast(1)
        val totalKnown = taskOutputCount >= failedOutputs
        val totalOutputs = if (totalKnown) taskOutputCount else failedOutputs
        val successfulOutputs = if (totalKnown) (totalOutputs - failedOutputs).coerceAtLeast(0) else 0
        val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val detailedMessage = if (totalKnown) "Batch $retryCount/3: $failedOutputs dari $totalOutputs output gagal, $successfulOutputs berhasil. $message" else "Batch $retryCount/3: $failedOutputs output gagal; total output tidak terbaca. $message"
        getSharedPreferences("flowgen_retry_log", Context.MODE_PRIVATE).edit()
            .putInt(retryLogKey, retryCount)
            .putInt("${retryLogKey}_failed_outputs", failedOutputs)
            .putInt("${retryLogKey}_total_outputs", if (totalKnown) totalOutputs else 0)
            .putString("${retryLogKey}_message", detailedMessage)
            .putString("${retryLogKey}_time", timestamp)
            .apply()

        if (retryCount >= 3) {
            failureMonitorRunning = false
            completionMonitorRunning = false
            updateGenerationHistoryFailure(detailedMessage)
            setTaskStatus("GENERATE GAGAL 3/3", "Batas percobaan ulang tercapai. Riwayat kegagalan disimpan di Supabase.", false)
            return
        }

        completionMonitorRunning = false
        generationSubmitted = false
        submittedExactModelVerified = false
        clearReferenceConsent()
        settingsRecheckCount = 0
        referenceReinserts = 0
        taskReferencesDelivered = false
        lastReferenceFeedAt = 0L
        allowReferenceRefeed = false
        persistTaskState()
        setTaskStatus("Mencoba ulang generate", "Memulihkan prompt, mempertahankan referensi dan parameter di project yang sama. Percobaan " + (retryCount + 1) + "/3…")
        handler.postDelayed({
            if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                webView.evaluateJavascript(RETRY_RESET_JS, null)
                runPromptAutomation(taskPrompt, 0)
            }
        }, 300L)
    }

    /** Cegah monitor kegagalan memproses kartu gagal yang sama dua kali. */
    private fun markFailureHandledInPage() {
        getSharedPreferences("flowgen_retry_log", Context.MODE_PRIVATE).edit()
            .putBoolean("${retryLogKey}_submitted", false).putInt("${retryLogKey}_retry_baseline", -1)
            .putString("${retryLogKey}_retry_signatures", "[]").apply()
        if (::webView.isInitialized) webView.evaluateJavascript(
            "window.__flowgenFailureHandled=true;window.__flowgenGenerateClicked=false;" +
                "try{localStorage.removeItem('flowgen:'+" + JSONObject.quote(taskId) + "+':submitted');}catch(e){}", null
        )
    }

    /** Reset status JS halaman Flow sebelum mengulang generate di project yang sama. */
    private val RETRY_RESET_JS = "window.__flowgenAutoGenerateClicked=false;window.__flowgenSubmittedModelSelection=null;window.__fgFlowVideo&&window.__fgFlowVideo.reset();window.__flowgenTaskSettingsVerified=null;window.__fgFlowModels&&window.__fgFlowModels.reset();window.__flowgenSettingsOpened=false;window.__flowgenModelMenuOpened=false;window.__flowgenMaterialMenuOpened=false;window.__flowgenReferencePickerOpened=false;window.__flowgenUploadMediaClicked=false;window.__flowgenPromptUploadOptionClicked=false;window.__flowgenRefsFed=false;window.__flowgenAssetClickDone={};window.__flowgenAddBtnJsTapped=false;window.__flowgenUploadOptionJsTapped=false;window.__flowgenReferencesVerified=false;window.__flowgenInsertPhase=false;window.__flowgenPromptBaseline=null;window.__flowgenRestoreCount=0;window.__flowgenUploadConfirmed=false;window.__flowgenUploadInspections=0;window.__flowgenGenNativeRetry=false;window.__flowgenDlRequested=0;window.__flowgenViewDownloaded=null;window.__flowgenInsertedNames=[];window.__flowgenPendingName='';window.__flowgenChipsBeforeTap=0;"

    /** Flow meminta mengganti PROMPT ("Coba perintah lain" / "Try a different prompt"). */
    private fun isPromptRejection(message: String): Boolean = Regex(
        "coba perintah lain|perintah lain|try a different prompt|different prompt|try another prompt|might violate|mungkin melanggar",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(message) && !Regex("people in uploaded videos|orang (di|dalam) video", RegexOption.IGNORE_CASE).containsMatchIn(message)

    private fun isPolicyRejection(message: String): Boolean = Regex(
        "our policies|policies prevent|prohibited use|violat|not allowed|tidak diizinkan|kebijakan kami|melanggar kebijakan|safety filter|might violate",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(message)

    private fun policyReasonText(message: String): String {
        val raw = message.substringAfter("batch ini. ", message).trim()
        val people = Regex("people in uploaded videos|orang (di|dalam) video", RegexOption.IGNORE_CASE).containsMatchIn(raw)
        val explain = when {
            people -> "Google Flow menolak: kebijakannya tidak mengizinkan mengedit atau membuat suara untuk orang yang ada di video yang diunggah. Ganti referensi video (tanpa wajah/orang asli) atau gunakan foto saja."
            isPromptRejection(raw) && motionSafeRetried ->
                "Google Flow tetap menolak walau sudah dicoba dengan prompt gerakan netral — kemungkinan besar karena isi REFERENSI (wajah orang asli/tokoh terkenal di foto atau video). Ganti foto karakter / video gerakan lalu coba lagi."
            isPromptRejection(raw) ->
                "Google Flow menilai prompt mungkin melanggar kebijakannya. Ubah prompt: hindari nama tokoh/orang nyata, merek, kekerasan, atau konten dewasa, lalu coba lagi."
            else -> "Google Flow menolak generate karena melanggar kebijakan penggunaannya. Ubah prompt atau referensi lalu coba lagi."
        }
        val refund = if (Regex("refund", RegexOption.IGNORE_CASE).containsMatchIn(raw)) " Kredit dikembalikan oleh Google Flow." else ""
        return "$explain$refund Pesan Flow: ${raw.take(220)}"
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = WebSettings.getDefaultUserAgent(this@GoogleFlowBrowserActivity)
        }
        webView.addJavascriptInterface(FlowGenJavascriptBridge(), "FlowGenBridge")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            handleFlowDownload(url, userAgent, contentDisposition, mimeType)
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            // Bridge HTML file inputs in Google Flow to Android's system document/photo picker.
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@GoogleFlowBrowserActivity.fileChooserCallback?.onReceiveValue(null)
                this@GoogleFlowBrowserActivity.fileChooserCallback = filePathCallback
                if (filePathCallback == null || fileChooserParams == null) {
                    this@GoogleFlowBrowserActivity.fileChooserCallback = null
                    return false
                }
                // Feed the references already selected on FLOWGEN into Chromium's
                // file input. Always re-feed while a task is active so a retried
                // chooser never falls through to a second system picker.
                // Do NOT drop URIs that fail openFileDescriptor — WebView can often
                // still read content:// grants that way (filtering caused empty feeds).
                if (taskReferenceUris.isNotEmpty()) {
                    val sinceFeed = System.currentTimeMillis() - lastReferenceFeedAt
                    if (taskReferencesDelivered && !allowReferenceRefeed && sinceFeed < 180_000L) {
                        // Files already sent for this task — a second feed would upload
                        // the same photo again (3 identical tiles). Cancel this chooser.
                        filePathCallback.onReceiveValue(null)
                        this@GoogleFlowBrowserActivity.fileChooserCallback = null
                        logStep("upload", "CHOOSER_DUPLICATE_BLOCKED|" + (sinceFeed / 1000) + "s")
                        return true
                    }
                    allowReferenceRefeed = false
                    // Upload ulang sebagian: hanya file yang gagal/tidak muncul di project.
                    val feedUris = if (refeedOnlyIndices.isNotEmpty())
                        taskReferenceUris.filterIndexed { i, _ -> i in refeedOnlyIndices }.ifEmpty { taskReferenceUris }
                    else taskReferenceUris
                    refeedOnlyIndices = emptySet()
                    lastReferenceFeedAt = System.currentTimeMillis()
                    taskReferencesDelivered = true
                    this@GoogleFlowBrowserActivity.fileChooserCallback = null
                    webView?.evaluateJavascript(
                        "window.__flowgenPromptUploadOptionClicked = true;" +
                            "window.__flowgenRefsFed = true;" +
                            "window.__flowgenRefsFedWait = 0;" +
                            "window.__flowgenUploadStart = Date.now();" +
                            // Enter the insert phase: from now on the automation
                            // never presses Upload again — it waits for the upload,
                            // presses the prompt + and then taps the uploaded photo.
                            "window.__flowgenInsertPhase = true;" +
                            "window.__flowgenInsertTaps = 0;window.__flowgenAddTaps = 0;" +
                            "window.__flowgenInsertLastTap = 0;window.__flowgenInsertEverTapped = false;" +
                            "window.__flowgenBlurred = false;window.__flowgenDialogEmptyPolls = 0;" +
                            "window.__flowgenUploadConfirmed = false;window.__flowgenUploadInspections = 0;" +
                            "window.__flowgenInsertedNames = [];window.__flowgenPendingName = '';window.__flowgenChipsBeforeTap = 0;" +
                            // Dasar tanda gagal dihitung ulang setelah file dikirim (tile gagal
                            // lama tidak dihitung); dialog aset ditutup sekali untuk inspeksi project.
                            "window.__flowgenFailMarkBase = null;window.__flowgenFailSeenPolls = 0;window.__flowgenUploadDlgClosed = false;'FED';",
                        null
                    )
                    setTaskStatus(
                        "Mengunggah referensi",
                        "Mengirim ${feedUris.size} file pilihan pengguna ke Google Flow…"
                    )
                    filePathCallback.onReceiveValue(feedUris.toTypedArray())
                    return true
                }
                return try {
                    // Keep Chromium's picker intent and MIME filters unchanged for OEM compatibility.
                    val chooserIntent = fileChooserParams.createIntent()
                    startActivityForResult(chooserIntent, fileChooserRequestCode)
                    true
                } catch (_: Exception) {
                    this@GoogleFlowBrowserActivity.fileChooserCallback?.onReceiveValue(null)
                    this@GoogleFlowBrowserActivity.fileChooserCallback = null
                    Toast.makeText(
                        this@GoogleFlowBrowserActivity,
                        "Tidak dapat membuka pemilih file Android.",
                        Toast.LENGTH_LONG
                    ).show()
                    false
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                if (view == null || view !== webView) return true
                val parent = view.parent as? ViewGroup
                val restoreUrl = view.url?.takeIf { it.startsWith("https://flow.google.com/") } ?: FLOW_URL
                if (rendererRecoveryAttempted || parent == null || isFinishing || isDestroyed) {
                    Toast.makeText(
                        this@GoogleFlowBrowserActivity,
                        "Mesin halaman Google Flow berhenti. Tutup halaman ini lalu coba buka kembali.",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                    return true
                }
                rendererRecoveryAttempted = true
                // A new WebView document loses all __flowgen* JS state; allow the
                // Android-side automation pipeline to restart after recovery.
                automationStarted = false
                flowReadyMonitorRunning = false
                awaitingManualAction = false
                consentManualWaits = 0
                val childIndex = parent.indexOfChild(view)
                val layoutParams = view.layoutParams
                parent.removeView(view)
                runCatching {
                    view.stopLoading()
                    view.webChromeClient = null
                    view.webViewClient = WebViewClient()
                    view.destroy()
                }
                // Renderer recovery must preserve the visible inspection mode.
                webView = WebView(this@GoogleFlowBrowserActivity).apply {
                    alpha = 1f
                    isClickable = true
                    isFocusable = true
                    isFocusableInTouchMode = true
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                }
                parent.addView(webView, childIndex, layoutParams)
                configureWebView()
                webView.loadUrl(restoreUrl)
                Toast.makeText(
                    this@GoogleFlowBrowserActivity,
                    "Halaman Google Flow dipulihkan. Silakan lanjutkan dari project terakhir.",
                    Toast.LENGTH_LONG
                ).show()
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase()
                if (scheme != "https" && scheme != "http") return true
                // Mode penambahan akun: saat login Google selesai, accounts.google.com
                // mengarah balik ke flow.google.com. Batalkan navigasi itu (agar
                // halaman depan Flow tidak tertampil) dan langsung kembali ke FLOWGEN.
                if (signinOnly && !signinFinishing) {
                    val host = runCatching {
                        android.net.Uri.parse(request?.url?.toString().orEmpty()).host.orEmpty().lowercase()
                    }.getOrDefault("")
                    if ((host == "flow.google.com" || host.endsWith(".flow.google.com")) && onSignInPage) {
                        // Login sukses: biarkan flow.google.com ter-load (WebView disembunyikan)
                        // agar credit + email bisa dibaca dari panel akun sebelum activity selesai.
                        onSignInPage = false
                        hideWebViewForSignin()
                        return false
                    }
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (!generationSubmitted && (referenceApprovalDialog != null || referenceApprovalInFlight || referenceConsentToken.isNotEmpty())) {
                    referenceConsentInterrupted = true
                    setTaskStatus("Konfirmasi Flow dihentikan", "Halaman berubah saat konfirmasi. Generate tidak dikirim; jalankan ulang dari Generate.", false)
                }
                clearReferenceConsent(resetPage = false)
                progress.visibility = View.VISIBLE
                val host = runCatching {
                    android.net.Uri.parse(url.orEmpty()).host.orEmpty().lowercase()
                }.getOrDefault("")
                if (host == "accounts.google.com" || host.endsWith(".accounts.google.com")) {
                    googleSignInStarted = true
                    onSignInPage = true
                    setHeadlessHidden(false)
                    // Google sign-in requires direct user interaction; temporarily
                    // uncover the same WebView, then restore the FLOWGEN task screen.
                    taskOverlayFrame?.visibility = View.GONE
                    webView.alpha = 1f
                    webView.isClickable = true
                    webView.isFocusable = true
                    webView.isFocusableInTouchMode = true
                    webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    setTaskStatus("Akun Google memerlukan autentikasi", "Selesaikan login Google pada layar ini untuk melanjutkan tugas otomatis.", true)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                val finishedUrl = url.orEmpty()
                val host = runCatching {
                    android.net.Uri.parse(url.orEmpty()).host.orEmpty().lowercase()
                }.getOrDefault("")
                val returnedToFlow = host == "flow.google.com" || host.endsWith(".flow.google.com")

                // Mode penambahan akun: jika flow.google.com langsung ter-load
                // (sudah login / cookie belum terhapus) tanpa melalui kartu login,
                // langsung selesaikan tanpa menampilkan halaman depan Flow.
                if (signinOnly && returnedToFlow && !signinFinishing) {
                    // flow.google.com ter-load setelah login: tunggu READY, baca credit + email
                    // dari panel akun, lalu selesaikan (lihat branch READY di waitForFlowReady).
                    signinFinishing = true
                    hideWebViewForSignin()
                    waitForFlowReady(0)
                    return
                }

                if (returnedToFlow && taskPrompt.isNotBlank()) {
                    // Wait for the Flow SPA to expose real UI landmarks before automation.
                    revealGoogleFlowPage()
                    monitorGenerationFailure()
                    if (!googleSignInStarted) waitForFlowReady(0)
                }

                // Keep this task alive after a real Google sign-in redirect so the
                // same isolated account session can continue the pending automation.
                if (googleSignInStarted && returnedToFlow && !returningAfterSignIn) {
                    returningAfterSignIn = true
                    CookieManager.getInstance().flush()
                    if (taskPrompt.isNotBlank()) {
                        googleSignInStarted = false
                        returningAfterSignIn = false
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed) {
                                monitorGenerationFailure()
                                waitForFlowReady(0)
                            }
                        }, 300L)
                    } else {
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed) {
                                setResult(RESULT_OK)
                                finish()
                            }
                        }, 300L)
                    }
                }
            }
        }
    }

    /**
     * Mode penambahan akun: saat login Google selesai dan redirect balik ke
     * flow.google.com dibatalkan, ambil email dari halaman login yang sedang
     * ditampilkan (accounts.google.com) lalu selesaikan activity agar kembali
     * ke FLOWGEN. Halaman depan flow.google.com tidak tertampil.
     */
    private fun finishAfterSignIn() {
        val script = """
            (function() {
              const re = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/;
              const attrs = ['aria-label','title','data-email','data-email-address'];
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                for (const a of attrs) { const m = (el.getAttribute(a) || '').match(re); if (m) return m[0]; }
              }
              for (const el of Array.from(document.querySelectorAll('body *'))) {
                if (el.children.length > 0) continue;
                const m = (el.textContent || '').match(re);
                if (m && !/example\.com|support\.google/i.test(m[0])) return m[0];
              }
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            val email = raw?.trim('"')?.trim().orEmpty()
            if (email.isNotEmpty()) {
                runCatching { GoogleFlowAccountStore.updateEmail(this@GoogleFlowBrowserActivity, accountSlot, email) }
            }
            setResult(RESULT_OK)
            if (!isFinishing && !isDestroyed) finish()
        }
    }

    /** Sembunyikan WebView saat mode sign-in-only membaca credit dari flow.google.com agar halaman depan Flow tidak tertampil. */
    private fun hideWebViewForSignin() {
        if (!::webView.isInitialized) return
        webView.alpha = 0f
        webView.isClickable = false
        webView.isFocusable = false
    }

    private fun clearAccountSession() {
        val cleaner = WebView(this)
        cleaner.clearCache(true)
        cleaner.clearHistory()
        cleaner.clearFormData()
        CookieManager.getInstance().removeAllCookies {
            WebStorageCompat.clearAll()
            cleaner.destroy()
            setResult(RESULT_OK)
            finish()
        }
    }

    @Deprecated("Deprecated in Android, retained for WebView file chooser compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == fileChooserRequestCode) {
            val callback = fileChooserCallback
            fileChooserCallback = null
            val results: Array<Uri>? = if (resultCode == Activity.RESULT_OK && data != null) {
                // Android photo/document pickers may return selected items in ClipData.
                val selected = LinkedHashSet<Uri>()
                data.data?.let { selected.add(it) }
                data.clipData?.let { clip ->
                    for (index in 0 until clip.itemCount) {
                        clip.getItemAt(index).uri?.let { selected.add(it) }
                    }
                }
                runCatching {
                    WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                }.getOrNull().orEmpty().forEach { selected.add(it) }

                selected.filter { uri ->
                    runCatching {
                        contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                    }.getOrDefault(false)
                }.toTypedArray().takeIf { it.isNotEmpty() }
            } else null

            callback?.onReceiveValue(results)
            if (resultCode == Activity.RESULT_OK && results.isNullOrEmpty()) {
                Toast.makeText(this, "File dipilih, tetapi akses file tidak diterima Android. Coba pilih dari Galeri atau File.", Toast.LENGTH_LONG).show()
            } else if (!results.isNullOrEmpty()) {
                Toast.makeText(this, results.size.toString() + " file diteruskan ke Google Flow.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (inspectMode) { hideBulkInspect(); return }
        if (taskPrompt.isNotBlank() && taskCloseView?.visibility != View.VISIBLE && !isFinishing) {
            Toast.makeText(
                this,
                "Generate masih berjalan. Tunggu sampai proses selesai agar Google Flow tetap aktif.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        setResult(RESULT_CANCELED, bulkResultIntent(false))
        finish()
    }

    override fun onResume() {
        super.onResume()
        browserResumed = true
    }

    override fun onPause() {
        browserResumed = false
        if (!generationSubmitted && (referenceApprovalDialog != null || referenceApprovalInFlight || referenceConsentToken.isNotEmpty())) {
            referenceConsentInterrupted = true
            clearReferenceConsent()
            setTaskStatus("Konfirmasi Flow dihentikan", "Layar ditinggalkan saat konfirmasi. Persetujuan tidak disimpan; jalankan ulang dari Generate.", false)
        }
        super.onPause()
    }

    override fun onDestroy() {
        clearReferenceConsent(resetPage = false)
        // Browser batch ditutup tanpa hasil (mis. dihentikan sistem) → laporkan
        // agar Bulk Flow tidak menunggu akun ini selamanya.
        reportBulkResult(historyFinalized)
        reportRemainingBatchesFailed()
        if (cancelReceiverRegistered) { runCatching { unregisterReceiver(cancelReceiver) }; cancelReceiverRegistered = false }
        if (inspectReceiverRegistered) { runCatching { unregisterReceiver(inspectReceiver) }; inspectReceiverRegistered = false }
        if (taskPrompt.isNotBlank() && batchIndex < 0 && !historyFinalized && !terminalHandled) {
            FlowGenerateStatusStore.write(this, taskId, accountSlot, "Generate dihentikan",
                "Proses Google Flow ditutup sebelum selesai.", "stopped", headless, uploadedResultUrls.size)
        }
        FlowSlotProcessState.browserActivities = (FlowSlotProcessState.browserActivities - 1).coerceAtLeast(0)
        handler.removeCallbacksAndMessages(null)
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        /** Maks. project untuk upload referensi (tiap project: maks. 3x upload gagal). */
        private const val MAX_UPLOAD_PROJECTS = 3

        const val EXTRA_EMAIL = "flowgen.google.email"
        const val EXTRA_CLEAR_SESSION = "flowgen.google.clear_session"
        const val EXTRA_TASK_JSON = "flowgen.google.generate_task"
        const val EXTRA_APP_USER_ID = "flowgen.app.user_id"
        const val EXTRA_APP_ACCESS_TOKEN = "flowgen.app.access_token"
        /** Indeks batch bulk (urutan global) — dikembalikan saat activity selesai. */
        const val EXTRA_BATCH_INDEX = "flowgen.bulk.batch_index"
        const val ACTION_BULK_RESULT = "com.flowgen.ai.BULK_BATCH_RESULT"
        const val EXTRA_BULK_SLOT = "flowgen.bulk.slot"
        const val EXTRA_BULK_SUCCESS = "flowgen.bulk.success"
        /** Buka/tutup inspeksi browser akun Bulk Flow (khusus Owner/Admin). */
        const val ACTION_BULK_INSPECT = "com.flowgen.ai.BULK_INSPECT"
        const val EXTRA_INSPECT_SHOW = "flowgen.bulk.inspect_show"
        /** Tautan hasil (signed URL) yang diupload — dikembalikan saat activity selesai. */
        const val EXTRA_RESULT_URLS = "flowgen.bulk.result_urls"
        /** true → activity berjalan di balik layar: WebView disembunyikan, tidak
         *  menampilkan halaman Google Flow (hanya otomatisasi di background). */
        const val EXTRA_HEADLESS = "flowgen.bulk.headless"
        /** true → mode penambahan akun: paksa kartu login Google; setelah login
         *  sukses langsung kembali ke FLOWGEN tanpa menampilkan flow.google.com. */
        const val EXTRA_SIGNIN_ONLY = "flowgen.google.signin_only"
        /** Alpha WebView saat di balik layar: tak terlihat tetapi tetap digambar. */
        const val HEADLESS_ALPHA = 0.01f
        const val FLOW_URL = "https://flow.google.com/"
        /** Kartu login Google Accounts; continue ke flow.google.com agar setelah
         *  login sukses redirect balik tertangkap dan activity bisa diselesaikan
         *  tanpa menampilkan halaman depan Flow. */
        const val GOOGLE_SIGNIN_URL =
            "https://accounts.google.com/signin?continue=https%3A%2F%2Fflow.google.com%2F"
    }
}

private object WebStorageCompat {
    fun clearAll() {
        android.webkit.WebStorage.getInstance().deleteAllData()
    }
}

class GoogleFlowBrowserSlot0Activity : GoogleFlowBrowserActivity() { override val accountSlot = 0 }
class GoogleFlowBrowserSlot1Activity : GoogleFlowBrowserActivity() { override val accountSlot = 1 }
class GoogleFlowBrowserSlot2Activity : GoogleFlowBrowserActivity() { override val accountSlot = 2 }
class GoogleFlowBrowserSlot3Activity : GoogleFlowBrowserActivity() { override val accountSlot = 3 }
class GoogleFlowBrowserSlot4Activity : GoogleFlowBrowserActivity() { override val accountSlot = 4 }
class GoogleFlowBrowserSlot5Activity : GoogleFlowBrowserActivity() { override val accountSlot = 5 }
class GoogleFlowBrowserSlot6Activity : GoogleFlowBrowserActivity() { override val accountSlot = 6 }
class GoogleFlowBrowserSlot7Activity : GoogleFlowBrowserActivity() { override val accountSlot = 7 }

data class GoogleFlowAccount(
    val email: String,
    val slot: Int,
    val credit: String = "",
    /** Nilai credit (angka) diparse dari [credit]; -1 bila belum terbaca. Dipakai
     *  sebagai syarat generate video (credit < 10 → tidak cukup). */
    val creditNumber: Int = -1
)

object GoogleFlowAccountStore {
    private const val PREFS = "flowgen_machine_accounts"
    private const val KEY_V2 = "google_flow_accounts_v2"
    private const val LEGACY_KEY = "google_flow_accounts"
    const val FILE_NAME = "google_flow_accounts.json"
    /** Batas teknis slot akun di perangkat (proses terpisah per akun).
     *  Batas per paket langganan diatur oleh [FlowPlanLimits]. */
    const val MAX_ACCOUNTS = 100
    /** Batas minimal credit Google Flow untuk generate video. Di bawah ini →
     *  notif "credit tidak cukup" saat akun dipilih untuk video (image tetap bisa). */
    const val MIN_CREDIT_FOR_VIDEO = 10

    /**
     * Akun disimpan di file di [Context.filesDir], bukan SharedPreferences.
     * Browser slot berjalan di proses terpisah (:flow_account_N); proses private
     * app berbagi data dir yang sama, sehingga file ini bisa dibaca/ditulis
     * lintas proses. SharedPreferences MODE_PRIVATE tidak di-share lintas proses
     * (cache per-proses), sehingga email/credit dari browser tidak pernah muncul
     * di proses utama — itulah mengapa email/credit tidak tampil.
     */
    private fun accountsFile(context: Context): File =
        File(context.filesDir, FILE_NAME)

    private fun parse(json: String): List<GoogleFlowAccount> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val email = item.optString("email").trim()
                val slot = item.optInt("slot", -1)
                val credit = item.optString("credit").trim()
                if (slot in 0 until MAX_ACCOUNTS)
                    add(GoogleFlowAccount(email, slot, credit, parseCreditNumber(credit)))
            }
        }
    }.getOrDefault(emptyList())

    fun load(context: Context): List<GoogleFlowAccount> {
        val file = accountsFile(context)
        if (file.exists()) {
            return runCatching { parse(file.readText()) }.getOrDefault(emptyList())
        }
        // Migrasi dari SharedPreferences lama, lalu tulis ke file agar proses
        // lain (browser slot) bisa membacanya.
        val legacy = runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_V2, null)
            if (!stored.isNullOrBlank()) parse(stored)
            else {
                val arr = JSONArray(prefs.getString(LEGACY_KEY, "[]"))
                val migrated = mutableListOf<GoogleFlowAccount>()
                for (i in 0 until arr.length()) {
                    val candidateEmail = arr.optString(i).trim()
                    val alreadyExists = migrated.any { a -> a.email.equals(candidateEmail, true) }
                    if (candidateEmail.isNotBlank() && !alreadyExists && migrated.size < MAX_ACCOUNTS) {
                        migrated.add(GoogleFlowAccount(candidateEmail, migrated.size))
                    }
                }
                migrated.toList()
            }
        }.getOrDefault(emptyList())
        if (legacy.isNotEmpty()) persist(context, legacy)
        return legacy
    }

    private val jvmLock = Any()

    /**
     * Read-modify-write under a cross-process file lock: the main process and up to
     * 8 slot processes (browser + background sync) write this file; without the
     * lock a concurrent write could be read half-written and wipe the account list.
     */
    private inline fun <T> locked(context: Context, block: () -> T): T = synchronized(jvmLock) {
        val lockFile = File(context.filesDir, "google_flow_accounts.lock")
        val raf = runCatching { java.io.RandomAccessFile(lockFile, "rw") }.getOrNull()
            ?: return@synchronized block()
        raf.use { file ->
            val lock = runCatching { file.channel.lock() }.getOrNull()
            try { block() } finally { runCatching { lock?.release() } }
        }
    }

    fun create(context: Context): Pair<GoogleFlowAccount?, String?> = locked(context) {
        val accounts = load(context).toMutableList()
        val limit = FlowPlanLimits.currentMaxAccounts()
        if (accounts.size >= limit) return null to "Paket Anda maksimal $limit akun Google Flow. Berlangganan untuk menambah akun."
        val used = accounts.map { it.slot }.toSet()
        val slot = (0 until MAX_ACCOUNTS).firstOrNull { it !in used }
            ?: return null to "Maksimal $MAX_ACCOUNTS akun Google Flow per perangkat."
        val account = GoogleFlowAccount("", slot)
        accounts.add(account)
        persist(context, accounts)
        account to null
    }

    fun removeBySlot(context: Context, slot: Int) = locked(context) {
        persist(context, load(context).filterNot { it.slot == slot })
    }

    fun add(context: Context, email: String): Pair<Boolean, String?> {
        val accounts = load(context).toMutableList()
        if (accounts.any { it.email.equals(email, true) }) return false to "Email ini sudah terdaftar."
        val limit = FlowPlanLimits.currentMaxAccounts()
        if (accounts.size >= limit) return false to "Paket Anda maksimal $limit akun Google Flow."
        val used = accounts.map { it.slot }.toSet()
        val slot = (0 until MAX_ACCOUNTS).firstOrNull { it !in used }
            ?: return false to "Maksimal " + MAX_ACCOUNTS + " akun Google Flow untuk tahap ini."
        accounts.add(GoogleFlowAccount(email, slot))
        persist(context, accounts)
        return true to null
    }

    fun remove(context: Context, email: String) {
        persist(context, load(context).filterNot { it.email.equals(email, true) })
    }

    /** Simpan credit (kuota) Google Flow yang dibaca dari sesi untuk slot tertentu. */
    fun updateCredit(context: Context, slot: Int, credit: String) = locked(context) {
        persist(context, load(context).map {
            if (it.slot == slot) it.copy(credit = credit, creditNumber = parseCreditNumber(credit)) else it
        })
    }

    /** Simpan email akun Google Flow yang terdeteksi dari sesi untuk slot tertentu. */
    fun updateEmail(context: Context, slot: Int, email: String) {
        val clean = email.trim()
        if (clean.isEmpty()) return
        locked(context) {
            persist(context, load(context).map {
                if (it.slot == slot && it.email.isBlank()) it.copy(email = clean) else it
            })
        }
    }

    /**
     * Hasil sinkronisasi latar belakang (panel akun Google Flow): email dan credit
     * yang terlihat di Flow adalah sumber kebenaran, jadi keduanya ditimpa bila terbaca.
     */
    fun updateFromSync(context: Context, slot: Int, email: String, credit: String) {
        val cleanEmail = email.trim()
        val cleanCredit = credit.trim()
        if (cleanEmail.isEmpty() && cleanCredit.isEmpty()) return
        locked(context) {
            val current = load(context)
            if (current.none { it.slot == slot }) return@locked
            persist(context, current.map {
                if (it.slot != slot) it
                else it.copy(
                    email = cleanEmail.ifEmpty { it.email },
                    credit = cleanCredit.ifEmpty { it.credit },
                    creditNumber = if (cleanCredit.isNotEmpty()) parseCreditNumber(cleanCredit) else it.creditNumber
                )
            })
        }
    }

    /** Extract angka credit dari string seperti "50 Google Flow credits" / "50" -> 50. */
    private fun parseCreditNumber(credit: String): Int = runCatching {
        Regex("\\d+").find(credit.replace(",", "").replace(" ", ""))?.value?.toIntOrNull() ?: -1
    }.getOrDefault(-1)

    private fun persist(context: Context, accounts: List<GoogleFlowAccount>) {
        val objects = JSONArray()
        val legacy = JSONArray()
        accounts.forEach { account ->
            objects.put(JSONObject().put("email", account.email).put("slot", account.slot)
                .put("credit", account.credit).put("creditNumber", account.creditNumber))
            legacy.put(account.email)
        }
        // Tulis langsung ke file (truncate) agar FileObserver di proses utama
        // mendapatkan event MODIFIED dan me-refresh daftar akun.
        val file = accountsFile(context)
        runCatching {
            FileOutputStream(file).use { fos ->
                fos.write(objects.toString().toByteArray(Charsets.UTF_8))
            }
        }
        // Juga tulis SharedPreferences untuk backward-compat pembaca lama.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_V2, objects.toString())
            .putString(LEGACY_KEY, legacy.toString())
            .apply()
    }
}
