package com.flowgen.ai.mail

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Notifikasi mail masuk di ATAS layar (overlay di dalam activity) — dipakai saat
 * login provider (ChatGPT / Freebeat / Google) supaya kode/link verifikasi dari
 * fitur Mail bisa dipakai tanpa keluar dari halaman login (OAuth tidak putus).
 *
 *  - Memantau alias Mail yang dibuat ≤ 30 menit terakhir (tiap 5 dtk, IMAP).
 *  - Kode → tampil besar + tombol SALIN (otomatis disalin juga).
 *  - Link → tombol KLIK LINK (dibuka di WebView login yang sama bila ada).
 *
 * Berjalan di proses activity itu sendiri (activity login punya proses terpisah);
 * pesan yang sudah ditampilkan dicatat di file bersama agar tidak muncul dua kali.
 */
class MailBanner private constructor(
    private val activity: Activity,
    private val onLink: ((String) -> Unit)?
) {
    companion object {
        private const val WATCH_WINDOW_MS = 30 * 60_000L
        private const val MAX_AGE_MS = 15 * 60_000L
        private const val POLL_MS = 5_000L
        private const val AUTO_HIDE_MS = 90_000L
        private val seenLock = Any()

        /** Pasang banner pada [activity]. [onLink] = buka link di WebView activity ini. */
        fun attach(activity: Activity, onLink: ((String) -> Unit)? = null): MailBanner =
            MailBanner(activity, onLink).also { it.register() }

        private fun seenFile(context: Context) = File(context.filesDir, "mail_banner_seen.txt")

        private fun isSeen(context: Context, id: String): Boolean = synchronized(seenLock) {
            runCatching { seenFile(context).takeIf { it.isFile }?.readLines()?.contains(id) == true }.getOrDefault(false)
        }

        private fun markSeen(context: Context, id: String) = synchronized(seenLock) {
            runCatching {
                val f = seenFile(context)
                val lines = (if (f.isFile) f.readLines() else emptyList()).takeLast(300) + id
                f.writeText(lines.joinToString("\n"))
            }
        }

        private fun copy(context: Context, label: String, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            runCatching { cm.setPrimaryClip(ClipData.newPlainText(label, text)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null
    private var hideJob: Job? = null
    private var holder: FrameLayout? = null
    private val app: Application = activity.application

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(a: Activity) { if (a === activity) start() }
        override fun onActivityPaused(a: Activity) { if (a === activity) stop() }
        override fun onActivityDestroyed(a: Activity) {
            if (a === activity) {
                stop()
                scope.cancel()
                app.unregisterActivityLifecycleCallbacks(this)
            }
        }
        override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivityStopped(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
    }

    private fun register() {
        app.registerActivityLifecycleCallbacks(callbacks)
        // Activity mungkin sudah resumed saat attach dipanggil (jarang) — mulai saat onResume.
    }

    private fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                val wait = runCatching { pollOnce() }.getOrDefault(POLL_MS)
                delay(wait)
            }
        }
    }

    private fun stop() {
        loop?.cancel()
        loop = null
    }

    /** Satu putaran cek. Mengembalikan jeda sebelum putaran berikutnya. */
    private suspend fun pollOnce(): Long {
        val ctx = activity.applicationContext
        val (config, aliases) = withContext(Dispatchers.IO) { MailVault.load(ctx) to MailVault.aliases(ctx) }
        // Tanpa akun Gmail di fitur Mail, kode tidak bisa dibaca dari HP.
        if (config.accounts.isEmpty()) return 20_000L
        val now = System.currentTimeMillis()

        // 1) Email yang sedang ditunggu kode verifikasinya (mis. email akun Freebeat).
        //    Dicari lewat email aslinya, jadi tidak bergantung pada alias Mail.
        val watched = withContext(Dispatchers.IO) { MailWatch.target(ctx) }
        // 2) Alias Mail yang dibuat ≤ 30 menit terakhir.
        val active = aliases.filter { now - it.createdAt in 0..WATCH_WINDOW_MS }.sortedByDescending { it.createdAt }.take(4)

        val targets = buildList {
            if (!watched.isNullOrBlank()) {
                val acc = config.account(watched) ?: config.inboxAccount
                if (acc != null) add(Triple(watched, acc, now - WATCH_WINDOW_MS))
            }
            active.forEach { alias ->
                val acc = config.account(alias.inbox) ?: config.inboxAccount
                if (acc != null) add(Triple(alias.email, acc, alias.createdAt - 120_000L))
            }
        }
        if (targets.isEmpty()) return 10_000L

        for ((email, acc, minDate) in targets) {
            val msgs = runCatching { MailEngine.messagesFor(acc, email, 5) }.getOrNull() ?: continue
            // Terlama dulu → banner akhir berisi pesan terbaru.
            for (m in msgs.sortedBy { it.date }) {
                val id = email.lowercase() + "|" + m.messageId.ifBlank { m.key }
                if (withContext(Dispatchers.IO) { isSeen(ctx, id) }) continue
                withContext(Dispatchers.IO) { markSeen(ctx, id) }
                val fresh = m.date <= 0L || (now - m.date <= MAX_AGE_MS && m.date >= minDate)
                if (fresh) show(email, m)
            }
        }
        return POLL_MS
    }

    private fun dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private fun statusBarHeight(): Int {
        val id = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) activity.resources.getDimensionPixelSize(id) else dp(24f)
    }

    private fun text(s: String, sizeSp: Float, color: Int, bold: Boolean = false, lines: Int = 1): TextView =
        TextView(activity).apply {
            text = s
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun button(label: String, bg: Int, fg: Int, onClick: (TextView) -> Unit): TextView =
        TextView(activity).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat(); setColor(bg) }
            isClickable = true
            setOnClickListener { onClick(this) }
        }

    private fun openLink(url: String) {
        val handler = onLink
        // Link email hanya boleh dimuat di WebView sesi login bila host-nya
        // provider resmi; selain itu buka di browser eksternal tanpa sesi.
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        val trusted = listOf("google.com", "openai.com", "chatgpt.com", "freebeat.ai", "maxadz.com")
            .any { host == it || host.endsWith(".$it") }
        if (handler != null && trusted) {
            runCatching { handler(url) }
            Toast.makeText(activity, "Membuka link verifikasi…", Toast.LENGTH_SHORT).show()
        } else {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Toast.makeText(activity, "Link tidak bisa dibuka.", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun hide() {
        hideJob?.cancel()
        val h = holder ?: return
        h.animate().translationY(-h.height.toFloat() - dp(40f)).alpha(0f).setDuration(220).withEndAction {
            (h.parent as? ViewGroup)?.removeView(h)
        }.start()
        holder = null
    }

    private fun show(alias: String, m: MailMessage) {
        if (activity.isFinishing || activity.isDestroyed) return
        val code = m.code
        val links = m.links
        if (code != null) copy(activity, "Kode verifikasi", code)

        // Ganti banner lama dengan yang terbaru.
        holder?.let { (it.parent as? ViewGroup)?.removeView(it) }
        hideJob?.cancel()

        val magenta = 0xFFE879F9.toInt()
        val cyan = 0xFF22D3EE.toInt()
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(0xF2202027.toInt())
                setStroke(dp(1.2f), magenta)
            }
            elevation = dp(14f).toFloat()
            isClickable = true // jangan teruskan sentuhan ke halaman di bawah
        }
        // Baris judul
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(
            text("✉  MAIL MASUK • $alias", 10f, magenta, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(text("✕", 15f, 0xFF96969F.toInt(), bold = true).apply {
            setPadding(dp(10f), 0, dp(2f), 0)
            setOnClickListener { hide() }
        })
        card.addView(head)
        val from = m.from.substringBefore('<').trim().trim('"').ifBlank { m.from }
        card.addView(text(m.subject.ifBlank { "(tanpa subjek)" }, 12.5f, Color.WHITE, bold = true, lines = 2).apply { setPadding(0, dp(4f), 0, 0) })
        if (from.isNotBlank()) card.addView(text(from, 10f, 0xFF96969F.toInt()))
        if (code != null) card.addView(text("Kode sudah otomatis disalin — tinggal tempel.", 9.5f, 0xFF39FF88.toInt()).apply { setPadding(0, dp(3f), 0, 0) })

        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        if (code != null) {
            actions.addView(text(code, 22f, cyan, bold = true).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.12f
                setOnClickListener {
                    copy(activity, "Kode verifikasi", code)
                    Toast.makeText(activity, "Kode $code disalin", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(button("SALIN", 0xFF39FF88.toInt(), Color.BLACK) { b ->
                copy(activity, "Kode verifikasi", code)
                b.text = "TERSALIN ✓"
                Toast.makeText(activity, "Kode $code disalin — tempel di kolom kode", Toast.LENGTH_SHORT).show()
            })
        }
        val link = links.firstOrNull()
        if (link != null) {
            if (code != null) card.addView(actions)
            val linkRow = if (code != null) LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6f), 0, 0)
            } else actions
            val host = runCatching { Uri.parse(link).host.orEmpty() }.getOrDefault("")
            linkRow.addView(text("🔗 " + host.ifBlank { link }, 10.5f, 0xFFB9B9C2.toInt()), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            linkRow.addView(button("SALIN", 0xFF2C2C35.toInt(), Color.WHITE) {
                copy(activity, "Link verifikasi", link)
                Toast.makeText(activity, "Link disalin", Toast.LENGTH_SHORT).show()
            })
            linkRow.addView(View(activity), LinearLayout.LayoutParams(dp(6f), 1))
            linkRow.addView(button("KLIK LINK", magenta, Color.BLACK) {
                openLink(link)
                hide()
            })
            card.addView(linkRow)
        } else if (code != null) {
            card.addView(actions)
        } else {
            val snippet = m.plain.replace(Regex("\\s+"), " ").take(180)
            if (snippet.isNotBlank()) card.addView(text(snippet, 10.5f, 0xFFCFCFD6.toInt(), lines = 3).apply { setPadding(0, dp(5f), 0, 0) })
            actions.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            actions.addView(button("SALIN TEKS", 0xFF2C2C35.toInt(), Color.WHITE) {
                copy(activity, "Isi email", m.plain)
                Toast.makeText(activity, "Isi email disalin", Toast.LENGTH_SHORT).show()
            })
            card.addView(actions)
        }

        val frame = FrameLayout(activity).apply {
            setPadding(dp(10f), statusBarHeight() + dp(6f), dp(10f), 0)
            addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            translationZ = dp(30f).toFloat()
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        frame.bringToFront()
        holder = frame
        frame.translationY = -dp(160f).toFloat()
        frame.alpha = 0f
        frame.animate().translationY(0f).alpha(1f).setDuration(260).start()
        hideJob = scope.launch { delay(AUTO_HIDE_MS); hide() }
    }
}
