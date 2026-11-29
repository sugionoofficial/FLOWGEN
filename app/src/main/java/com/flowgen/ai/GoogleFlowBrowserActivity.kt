package com.flowgen.ai

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.content.Intent
import android.webkit.ValueCallback
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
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
    private var promptPendingAfterReload: String? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequestCode = 4101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            showUnsupportedVersion()
            return
        }
        // Must run before creating any WebView in this process.
        WebView.setDataDirectorySuffix("flow_account_" + accountSlot)
        if (intent.getBooleanExtra(EXTRA_CLEAR_SESSION, false)) {
            clearAccountSession()
            return
        }
        buildBrowserUi(intent.getStringExtra(EXTRA_EMAIL).orEmpty())
        configureWebView()
        webView.loadUrl(FLOW_URL)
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(browserBgColor)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 10, 12, 10)
            setBackgroundColor(Color.rgb(23, 23, 28))
        }
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@GoogleFlowBrowserActivity).apply {
                text = "GOOGLE FLOW"
                setTextColor(Color.WHITE)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            })
            addView(TextView(this@GoogleFlowBrowserActivity).apply {
                text = if (email.isBlank()) "Akun " + (accountSlot + 1) else email
                setTextColor(muted)
                textSize = 10f
            })
        }
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "SELESAI"
            setTextColor(accent)
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding(12, 10, 4, 10)
            setOnClickListener { finish() }
        })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        webView = WebView(this)
        root.addView(header)
        buildTaskPanel(intent.getStringExtra(EXTRA_TASK_JSON))?.let { root.addView(it) }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 3))
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun buildTaskPanel(taskJson: String?): View? {
        if (taskJson.isNullOrBlank()) return null
        val task = runCatching { JSONObject(taskJson) }.getOrNull() ?: return null
        val type = task.optString("type", "IMAGE")
        val model = task.optString("model", "Google Flow")
        val ratio = task.optString("ratio", "—")
        val output = task.optInt("output", 1)
        val prompt = task.optString("prompt", "")
        val refs = task.optJSONArray("references")?.length() ?: 0
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 9, 14, 9)
            setBackgroundColor(Color.rgb(30, 25, 28))
        }
        panel.addView(TextView(this).apply {
            text = "TUGAS GENERATE SIAP • $type • $model • $ratio • $output output"
            setTextColor(Color.WHITE)
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
        })
        panel.addView(TextView(this).apply {
            text = if (prompt.isBlank()) "Prompt kosong" else prompt
            setTextColor(muted)
            textSize = 10f
            maxLines = 2
            setPadding(0, 5, 0, 3)
        })
        panel.addView(TextView(this).apply {
            text = "Referensi: $refs file • upload dilakukan di Google Flow"
            setTextColor(Color.rgb(255, 196, 198))
            textSize = 9f
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        actions.addView(TextView(this).apply {
            text = "ANALISIS UI FLOW"
            setTextColor(Color.WHITE)
            textSize = 9f
            setTypeface(null, Typeface.BOLD)
            setPadding(8, 9, 12, 5)
            setOnClickListener { inspectFlowDom() }
        })
        actions.addView(TextView(this).apply {
            text = "ISI PROMPT"
            setTextColor(accent)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setPadding(8, 9, 12, 5)
            setOnClickListener { fillFlowPrompt(prompt) }
        })
        actions.addView(TextView(this).apply {
            text = "SALIN PROMPT"
            setTextColor(accent)
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setPadding(8, 9, 2, 5)
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FLOWGEN prompt", prompt))
                Toast.makeText(this@GoogleFlowBrowserActivity, "Prompt disalin.", Toast.LENGTH_SHORT).show()
            }
        })
        panel.addView(actions)
        return panel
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
              )).filter(visible).slice(0, 120).map((e, i) => ({
                i: i,
                tag: e.tagName.toLowerCase(),
                role: e.getAttribute('role') || '',
                text: (e.innerText || e.getAttribute('aria-label') || e.getAttribute('placeholder') || '').trim().slice(0, 100),
                aria: e.getAttribute('aria-label') || '',
                placeholder: e.getAttribute('placeholder') || '',
                testid: e.getAttribute('data-testid') || '',
                type: e.getAttribute('type') || ''
              }));
              return JSON.stringify({
                url: location.href.split('?')[0].split('#')[0],
                title: document.title,
                elements: nodes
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
     * Insert the prepared prompt into the observed Google Flow prompt textbox.
     * This deliberately does not click Generate; the user reviews the prompt and settings first.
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

        val safePrompt = JSONObject.quote(prompt)
        val script = """
            (function() {
              const value = $safePrompt;
              const isEditor = () => location.hostname === 'flow.google.com'
                && location.pathname.startsWith('/project/');
              const insertPrompt = () => {
                const el = document.querySelector('[role="textbox"][aria-label="Apa yang ingin Anda buat?"]')
                  || document.querySelector('[role="textbox"][contenteditable="true"]');
                if (!el) return 'NOT_FOUND';
                el.focus();
                if (el.isContentEditable || el.getAttribute('contenteditable') === 'true') {
                  document.execCommand('selectAll', false, null);
                  const inserted = document.execCommand('insertText', false, value);
                  if (!inserted || (el.innerText || el.textContent || '').trim() !== value.trim()) {
                    el.textContent = value;
                    el.dispatchEvent(new InputEvent('input', {
                      bubbles: true, inputType: 'insertText', data: value
                    }));
                  }
                } else if (el instanceof HTMLTextAreaElement || el instanceof HTMLInputElement) {
                  const setter = Object.getOwnPropertyDescriptor(
                    Object.getPrototypeOf(el), 'value'
                  )?.set;
                  if (setter) setter.call(el, value); else el.value = value;
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                } else {
                  return 'UNSUPPORTED';
                }
                return ((el.innerText || el.value || el.textContent || '').trim() === value.trim())
                  ? 'OK' : 'VERIFY';
              };

              if (isEditor()) return insertPrompt();
              if (location.hostname !== 'flow.google.com' || location.pathname !== '/') {
                return 'NOT_HOME';
              }

              const projectButton = Array.from(document.querySelectorAll('button,[role="button"]'))
                .find(el => {
                  const label = (el.innerText || el.getAttribute('aria-label') || '')
                    .replace(/\\s+/g, ' ').trim().toLowerCase();
                  return label === 'add project baru' || label === 'project baru';
                });
              if (!projectButton) return 'NEW_PROJECT_NOT_FOUND';
              projectButton.click();

              let attempts = 0;
              const waitForEditor = () => {
                attempts++;
                if (isEditor()) {
                  const result = insertPrompt();
                  window.__flowgenPromptResult = result;
                  return;
                }
                if (attempts < 40) {
                  window.setTimeout(waitForEditor, 500);
                } else {
                  window.__flowgenPromptResult = 'EDITOR_TIMEOUT';
                }
              };
              window.__flowgenPromptResult = 'WAITING';
              window.setTimeout(waitForEditor, 500);
              return 'PROJECT_CLICKED';
            })();
        """.trimIndent()

        webView.evaluateJavascript(script) { raw ->
            val result = raw?.trim('"')
            when (result) {
                "OK" -> Toast.makeText(this, "Project siap dan prompt berhasil dimasukkan. Periksa pengaturan sebelum Generate.", Toast.LENGTH_LONG).show()
                "PROJECT_CLICKED" -> {
                    Toast.makeText(this, "Project baru dibuka. Menunggu editor lalu memasukkan prompt…", Toast.LENGTH_LONG).show()
                    waitForPromptInsertion(0)
                }
                "NOT_FOUND" -> Toast.makeText(this, "Editor project terbuka, tetapi kotak prompt belum ditemukan.", Toast.LENGTH_LONG).show()
                "UNSUPPORTED" -> Toast.makeText(this, "Format kotak prompt Google Flow belum didukung.", Toast.LENGTH_LONG).show()
                "NEW_PROJECT_NOT_FOUND" -> {
                    promptPendingAfterReload = prompt
                    Toast.makeText(this, "Tombol belum terbaca. Memuat ulang Google Flow, lalu mencoba kembali…", Toast.LENGTH_LONG).show()
                    webView.reload()
                }
                "NOT_HOME" -> Toast.makeText(this, "Buka halaman utama Google Flow atau editor project terlebih dahulu.", Toast.LENGTH_LONG).show()
                else -> Toast.makeText(this, "Google Flow belum siap menerima prompt. Periksa halaman lalu coba lagi.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun waitForPromptInsertion(attempt: Int) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        webView.evaluateJavascript("window.__flowgenPromptResult || 'WAITING'") { raw ->
            when (raw?.trim('"')) {
                "OK" -> Toast.makeText(this, "Prompt berhasil dimasukkan ke project baru. Periksa pengaturan sebelum Generate.", Toast.LENGTH_LONG).show()
                "NOT_FOUND" -> Toast.makeText(this, "Project terbuka, tetapi kotak prompt tidak ditemukan.", Toast.LENGTH_LONG).show()
                "UNSUPPORTED" -> Toast.makeText(this, "Format kotak prompt belum didukung.", Toast.LENGTH_LONG).show()
                "VERIFY" -> Toast.makeText(this, "Prompt dikirim. Pastikan teks terlihat benar sebelum Generate.", Toast.LENGTH_LONG).show()
                "EDITOR_TIMEOUT" -> Toast.makeText(this, "Project belum selesai dibuka. Tunggu sebentar lalu tekan ISI PROMPT lagi.", Toast.LENGTH_LONG).show()
                else -> if (attempt < 42) {
                    handler.postDelayed({ waitForPromptInsertion(attempt + 1) }, 500L)
                } else {
                    Toast.makeText(this, "Menunggu editor terlalu lama. Buka project lalu tekan ISI PROMPT lagi.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }


    /** Wait for the reloaded Flow home page, then detect and open Project Baru. */
    private fun retryProjectCreationAfterReload(prompt: String) {
        val safePrompt = JSONObject.quote(prompt)
        val script = """
            (function() {
              const value = $safePrompt;
              const isEditor = () => location.hostname === 'flow.google.com'
                && location.pathname.startsWith('/project/');
              const insertPrompt = () => {
                const el = document.querySelector('[role="textbox"][aria-label="Apa yang ingin Anda buat?"]')
                  || document.querySelector('[role="textbox"][contenteditable="true"]');
                if (!el) return 'NOT_FOUND';
                el.focus();
                document.execCommand('selectAll', false, null);
                const inserted = document.execCommand('insertText', false, value);
                if (!inserted || (el.innerText || el.textContent || '').trim() !== value.trim()) {
                  el.textContent = value;
                  el.dispatchEvent(new InputEvent('input', {
                    bubbles: true, inputType: 'insertText', data: value
                  }));
                }
                return ((el.innerText || el.textContent || '').trim() === value.trim())
                  ? 'OK' : 'VERIFY';
              };
              if (isEditor()) return insertPrompt();
              const normalize = s => (s || '').replace(/\\s+/g, ' ').trim().toLowerCase();
              const findProjectButton = () => Array.from(document.querySelectorAll(
                'button,[role="button"],a[role="button"]'
              )).find(el => {
                const labels = [el.innerText, el.textContent, el.getAttribute('aria-label'),
                  el.getAttribute('title')].map(normalize);
                return labels.some(label => label === 'project baru'
                  || label === 'add project baru' || label.endsWith(' project baru')
                  || label.includes('add project baru'));
              });
              let tries = 0;
              const seekAndClick = () => {
                if (isEditor()) {
                  window.__flowgenPromptResult = insertPrompt();
                  return;
                }
                const button = findProjectButton();
                if (button) {
                  button.click();
                  let editorTries = 0;
                  const waitEditor = () => {
                    editorTries++;
                    if (isEditor()) window.__flowgenPromptResult = insertPrompt();
                    else if (editorTries < 40) window.setTimeout(waitEditor, 500);
                    else window.__flowgenPromptResult = 'EDITOR_TIMEOUT';
                  };
                  window.__flowgenPromptResult = 'WAITING';
                  window.setTimeout(waitEditor, 500);
                  return;
                }
                tries++;
                if (tries < 30) window.setTimeout(seekAndClick, 500);
                else window.__flowgenPromptResult = 'NEW_PROJECT_NOT_FOUND';
              };
              window.__flowgenPromptResult = 'WAITING';
              seekAndClick();
              return 'RETRY_STARTED';
            })();
        """.trimIndent()
        webView.evaluateJavascript(script) { raw ->
            if (raw?.trim('"') == "RETRY_STARTED") {
                waitForPromptInsertion(0)
            } else {
                Toast.makeText(this, "Google Flow sudah dimuat ulang, tetapi kontrol Project Baru belum siap. Jalankan ANALISIS UI FLOW dan kirim hasilnya.", Toast.LENGTH_LONG).show()
            }
        }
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
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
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
                val childIndex = parent.indexOfChild(view)
                val layoutParams = view.layoutParams
                parent.removeView(view)
                runCatching {
                    view.stopLoading()
                    view.webChromeClient = null
                    view.webViewClient = WebViewClient()
                    view.destroy()
                }
                webView = WebView(this@GoogleFlowBrowserActivity)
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
                return scheme != "https" && scheme != "http"
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                progress.visibility = View.VISIBLE
                val host = runCatching {
                    android.net.Uri.parse(url.orEmpty()).host.orEmpty().lowercase()
                }.getOrDefault("")
                if (host == "accounts.google.com" || host.endsWith(".accounts.google.com")) {
                    googleSignInStarted = true
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                val finishedUrl = url.orEmpty()
                if (promptPendingAfterReload != null &&
                    finishedUrl.startsWith("https://flow.google.com/") &&
                    !finishedUrl.contains("/project/")
                ) {
                    val pendingPrompt = promptPendingAfterReload
                    promptPendingAfterReload = null
                    if (!pendingPrompt.isNullOrBlank()) {
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                                retryProjectCreationAfterReload(pendingPrompt)
                            }
                        }, 1400L)
                    }
                }
                val host = runCatching {
                    android.net.Uri.parse(url.orEmpty()).host.orEmpty().lowercase()
                }.getOrDefault("")
                val returnedToFlow = host == "flow.google.com" || host.endsWith(".flow.google.com")

                // Close only after a real Google sign-in navigation returns to Flow.
                // A normal Generate session never enters this branch.
                if (googleSignInStarted && returnedToFlow && !returningAfterSignIn) {
                    returningAfterSignIn = true
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            CookieManager.getInstance().flush()
                            setResult(RESULT_OK)
                            finish()
                        }
                    }, 700L)
                }
            }
        }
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
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onDestroy() {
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
        const val EXTRA_EMAIL = "flowgen.google.email"
        const val EXTRA_CLEAR_SESSION = "flowgen.google.clear_session"
        const val EXTRA_TASK_JSON = "flowgen.google.generate_task"
        const val FLOW_URL = "https://flow.google.com/"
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

data class GoogleFlowAccount(val email: String, val slot: Int)

object GoogleFlowAccountStore {
    private const val PREFS = "flowgen_machine_accounts"
    private const val KEY_V2 = "google_flow_accounts_v2"
    private const val LEGACY_KEY = "google_flow_accounts"
    const val MAX_ACCOUNTS = 8

    fun load(context: Context): List<GoogleFlowAccount> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_V2, null)
        if (!stored.isNullOrBlank()) {
            return runCatching {
                val json = JSONArray(stored)
                buildList {
                    for (i in 0 until json.length()) {
                        val item = json.optJSONObject(i) ?: continue
                        val email = item.optString("email").trim()
                        val slot = item.optInt("slot", -1)
                        if (email.isNotBlank() && slot in 0 until MAX_ACCOUNTS) add(GoogleFlowAccount(email, slot))
                    }
                }
            }.getOrDefault(emptyList())
        }
        val legacy = runCatching {
            val json = JSONArray(prefs.getString(LEGACY_KEY, "[]"))
            val migrated = mutableListOf<GoogleFlowAccount>()
            for (i in 0 until json.length()) {
                val candidateEmail = json.optString(i).trim()
                val alreadyExists = migrated.any { account -> account.email.equals(candidateEmail, true) }
                if (candidateEmail.isNotBlank() && !alreadyExists && migrated.size < MAX_ACCOUNTS) {
                    migrated.add(GoogleFlowAccount(candidateEmail, migrated.size))
                }
            }
            migrated.toList()
        }.getOrDefault(emptyList())
        persist(context, legacy)
        return legacy
    }

    fun add(context: Context, email: String): Pair<Boolean, String?> {
        val accounts = load(context).toMutableList()
        if (accounts.any { it.email.equals(email, true) }) return false to "Email ini sudah terdaftar."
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

    private fun persist(context: Context, accounts: List<GoogleFlowAccount>) {
        val objects = JSONArray()
        val legacy = JSONArray()
        accounts.forEach { account ->
            objects.put(JSONObject().put("email", account.email).put("slot", account.slot))
            legacy.put(account.email)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_V2, objects.toString())
            .putString(LEGACY_KEY, legacy.toString())
            .apply()
    }
}
