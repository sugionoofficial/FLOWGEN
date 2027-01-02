package com.flowgen.ai

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sumber video MOTION dari URL (TikTok / Facebook / YouTube / link .mp4 langsung).
 *
 * TikTok  → ssstik.io   (tanpa watermark)
 * Facebook→ fdownloader.net (pilih 720p)
 * YouTube → snapany.com/youtube-video-downloader (pilih MP4 resolusi tertinggi; situs juga mendukung MP3)
 * Halaman layanan dibuka di WebView yang TERLIHAT: link diisi & tombol unduh
 * ditekan otomatis (diinspeksi), lalu file MP4 hasilnya diunduh ke penyimpanan
 * aplikasi. Bila layanan menampilkan captcha/iklan, pengguna bisa mengetuk sendiri.
 */
object MotionUrlSource {
    enum class Service(val label: String, val pageUrl: String) {
        TIKTOK("TikTok • ssstik.io", "https://ssstik.io/"),
        FACEBOOK("Facebook • fdownloader.net", "https://fdownloader.net/id1"),
        YOUTUBE("YouTube • snapany.com (MP3/MP4)", "https://snapany.com/youtube-video-downloader"),
        DIRECT("Link video langsung", "")
    }

    private const val AUTHORITY = "com.flowgen.ai.fileprovider"
    private const val MAX_BYTES = 400L * 1024 * 1024

    /** UA desktop: situs konverter sering menyajikan tabel hasil lengkap hanya ke UA desktop. */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun detect(raw: String): Service? {
        val url = raw.trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        return when {
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> Service.TIKTOK
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host.endsWith(".fb.watch") || host == "fb.com" || host.endsWith(".fb.com") -> Service.FACEBOOK
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") || host == "youtu.be" -> Service.YOUTUBE
            host.isNotBlank() -> Service.DIRECT
            else -> null
        }
    }

    /** Ambil URL pertama dari teks yang ditempel (share TikTok sering berisi teks lain). */
    fun extractUrl(text: String): String =
        Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd('.', ',', ')', ']') ?: text.trim()

    /**
     * Kanonikkan URL YouTube sebelum dikirim ke layanan unduh: link Shorts/share
     * (youtube.com/shorts/<id>?si=…, youtu.be/<id>?si=…) sering gagal diproses layanan,
     * sedangkan format kanonik https://www.youtube.com/watch?v=<id> hampir selalu dikenali.
     * URL non-YouTube dikembalikan tanpa perubahan.
     */
    fun normalizeTarget(url: String): String {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        val host = parsed.host?.lowercase() ?: return url
        val isYoutube = host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtu.be" || host.endsWith(".youtu.be")
        if (!isYoutube) return url
        val idPattern = Regex("^[A-Za-z0-9_-]{6,20}$")
        val path = runCatching { parsed.path.orEmpty() }.getOrDefault("")
        val pathId = Regex("^/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{6,20})").find(path)?.groupValues?.getOrNull(1)
        val id = when {
            host == "youtu.be" || host.endsWith(".youtu.be") ->
                path.trim('/').split('/').firstOrNull { idPattern.matches(it) }
            pathId != null -> pathId
            else -> runCatching { parsed.getQueryParameter("v") }.getOrNull()?.takeIf { idPattern.matches(it) }
        }
        return if (id != null) "https://www.youtube.com/watch?v=$id" else url
    }

    /** Format media hasil edge function `youtube-resolve`. */
    data class ResolvedMedia(
        val url: String,
        val height: Int,
        val mime: String,
        val hasAudio: Boolean,
        val hasVideo: Boolean,
        val quality: String
    )

    /**
     * Minta URL media YouTube langsung dari edge function `youtube-resolve` (tanpa scraping).
     * Melempar Exception bila server tidak memberi hasil — pemanggil memakai jalur layanan web.
     */
    fun resolveYoutubeMedia(baseUrl: String, apiKey: String, token: String, videoUrl: String): List<ResolvedMedia> {
        val connection = (URL(baseUrl.trimEnd('/') + "/functions/v1/youtube-resolve").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        connection.outputStream.use {
            it.write(org.json.JSONObject().put("url", videoUrl).toString().toByteArray(Charsets.UTF_8))
        }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        val root = runCatching { org.json.JSONObject(text) }.getOrNull() ?: error("Respons server tidak valid.")
        if (code !in 200..299 || !root.optBoolean("ok")) {
            error(root.optString("error").ifBlank { "Server tidak memberi hasil ($code)." })
        }
        val arr = root.optJSONArray("formats") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val f = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = f.optString("url")
            if (!url.startsWith("http")) null else ResolvedMedia(
                url = url,
                height = f.optInt("height"),
                mime = f.optString("mime"),
                hasAudio = f.optBoolean("has_audio"),
                hasVideo = f.optBoolean("has_video"),
                quality = f.optString("quality")
            )
        }
    }

    /** Hasil resolusi TikTok: link video tanpa watermark dan/atau link MP3 musiknya. */
    data class TiktokResolved(val videoUrl: String?, val audioUrl: String?, val error: String? = null)

    /** Link musik/sound TikTok (…/music/…) hanya berisi audio, tidak ada videonya. */
    fun isTiktokMusicLink(url: String): Boolean {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase().orEmpty()
        if (host != "tiktok.com" && !host.endsWith(".tiktok.com")) return false
        return parsed.path.orEmpty().contains("/music/")
    }

    /** Link hasil yang isinya audio saja (MP3 musik ssstik / file .mp3). */
    fun looksLikeAudioLink(url: String): Boolean =
        url.contains("/ssstik/m/") || Regex("\\.mp3(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /**
     * Parse halaman hasil ssstik.io. Link video biasa memberi tombol
     * "Without watermark" (tikcdn.io/ssstik/<id>) + "Download MP3";
     * link musik/sound HANYA memberi "Download MP3" — otomasi WebView lama
     * menyaring label mp3/audio/musik sehingga link musik tidak pernah
     * terunduh dan berakhir timeout. Parser ini mengambil keduanya.
     */
    fun parseSsstikResult(html: String): TiktokResolved {
        var video: String? = null
        var audio: String? = null
        val anchorRe = Regex("<a[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in anchorRe.findAll(html)) {
            val href = m.groupValues[1].replace("&amp;", "&").trim()
            if (!href.startsWith("http")) continue
            val label = m.groupValues[2].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().lowercase()
            val isVideo = label.contains("without watermark") || label.contains("tanpa watermark") ||
                Regex("tikcdn\\.io/ssstik/\\d+").containsMatchIn(href)
            val isAudio = label.contains("mp3") || looksLikeAudioLink(href)
            if (isVideo && video == null) video = href
            else if (isAudio && audio == null) audio = href
        }
        if (video != null || audio != null) return TiktokResolved(video, audio)
        val text = html.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
        val error = when {
            Regex("private|pribadi", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
                "Video TikTok ini bersifat privat, jadi tidak bisa diambil. Pakai link video/musik yang publik."
            Regex("multiple videos|none at all|error code", RegexOption.IGNORE_CASE).containsMatchIn(text) ->
                "Link TikTok ini tidak berisi satu video/musik yang bisa diambil (mungkin sudah dihapus atau link-nya salah). Periksa lagi link-nya lalu coba lagi."
            else -> "Layanan TikTok tidak memberi hasil untuk link ini. Pastikan video/musik bersifat publik lalu coba lagi."
        }
        return TiktokResolved(null, null, error)
    }

    /**
     * Resolusi TikTok langsung lewat HTTP ke ssstik.io (tanpa WebView):
     * ambil token halaman (s_furl/s_tt), POST link, parse hasilnya.
     * Link pendek vt/vm.tiktok.com diikuti redirect-nya dulu ke link kanonik.
     * Melempar Exception bila jaringan/layanan gagal — pemanggil memakai
     * jalur WebView sebagai cadangan.
     */
    fun resolveTiktokMedia(target: String): TiktokResolved {
        var url = target
        // Link pendek share (vt./vm.tiktok.com) → ikuti redirect ke /video/ atau /music/.
        val host0 = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host0.startsWith("vt.") || host0.startsWith("vm.")) {
            repeat(5) {
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    setRequestProperty("User-Agent", DESKTOP_UA)
                }
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank()) return@repeat
                url = URL(URL(url), loc).toString()
                if (url.contains("/video/") || url.contains("/music/") || url.contains("/photo/")) return@repeat
            }
        }
        // 1) Halaman ssstik: token endpoint (s_furl) + token form (s_tt) + cookie.
        val page = (URL("https://ssstik.io/").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", DESKTOP_UA)
            setRequestProperty("Accept", "text/html")
        }
        if (page.responseCode !in 200..299) { page.disconnect(); error("ssstik.io mengembalikan HTTP ${page.responseCode}.") }
        val cookies = page.headerFields["Set-Cookie"].orEmpty()
            .map { it.substringBefore(';') }.filter { it.contains('=') }.joinToString("; ")
        val pageHtml = page.inputStream.bufferedReader().use { it.readText() }
        page.disconnect()
        val furl = Regex("s_furl\\s*=\\s*'([^']+)'").find(pageHtml)?.groupValues?.getOrNull(1)?.ifBlank { null } ?: "abc"
        val tt = Regex("s_tt\\s*=\\s*'([^']*)'").find(pageHtml)?.groupValues?.getOrNull(1).orEmpty()
        // 2) POST link TikTok seperti form htmx di halaman.
        val post = (URL("https://ssstik.io/$furl?url=dl").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("User-Agent", DESKTOP_UA)
            setRequestProperty("Referer", "https://ssstik.io/")
            setRequestProperty("HX-Request", "true")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            if (cookies.isNotBlank()) setRequestProperty("Cookie", cookies)
        }
        val body = "id=" + java.net.URLEncoder.encode(url, "UTF-8") +
            "&locale=en&tt=" + java.net.URLEncoder.encode(tt, "UTF-8")
        post.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = post.responseCode
        val html = (if (code in 200..299) post.inputStream else post.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        post.disconnect()
        if (code !in 200..299) error("ssstik.io mengembalikan HTTP $code.")
        return parseSsstikResult(html)
    }

    /** Pastikan file benar-benar audio (punya trek audio, tanpa trek video pun boleh). */
    fun isAudioFile(file: File): Boolean = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        } finally { ex.release() }
    }.getOrDefault(false)

    /** Sidik halaman untuk pesan galat: membantu diagnosis bila hasil tidak muncul. */
    fun pageFingerprintJs(): String = """
        (function(){
          try {
            var inputs = document.querySelectorAll('input, textarea');
            var filled = 0;
            for (var i = 0; i < inputs.length; i++) { try { if (String(inputs[i].value || '').length > 8) filled++; } catch (e) {} }
            var alertEl = document.querySelector('[role="alert"], .error, .alert, .message');
            var alertTxt = ((alertEl && alertEl.textContent) || '').replace(/\s+/g, ' ').trim().slice(0, 80);
            return 'INFO|' + String(location.href).slice(0, 90) + ' | input terisi: ' + filled +
              ' | tautan hasil: ' + document.querySelectorAll('a[href*=".mp4"], a[href*="download"], a[href^="blob:"]').length +
              ' | tombol: ' + document.querySelectorAll('button, [role=button]').length +
              ' | pesan: ' + (alertTxt || '-');
          } catch (e) { return 'INFO|sidik gagal: ' + e; }
        })();
    """.trimIndent()

    fun outDir(context: Context): File = File(context.filesDir, "motion").apply { mkdirs() }

    /** Pastikan file benar-benar video (punya trek video). */
    fun isVideoFile(file: File): Boolean = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
        } finally { ex.release() }
    }.getOrDefault(false)

    /** MIME trek video pertama (mis. video/avc, video/av01), "" bila tidak terbaca. */
    fun videoMime(file: File): String = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
                .firstOrNull { it.startsWith("video/") }.orEmpty()
        } finally { ex.release() }
    }.getOrDefault("")

    fun videoMime(context: Context, uri: Uri): String = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
                .firstOrNull { it.startsWith("video/") }.orEmpty()
        } finally { ex.release() }
    }.getOrDefault("")

    /**
     * Format yang bisa diputar di HP & diterima Google Flow: H.264 (avc) / H.265 (hevc).
     * Facebook sering memberi kualitas 1080p/HD dalam AV1 atau VP9 (DASH, tanpa audio)
     * — itu yang memunculkan "Can't play this video" dan upload Flow gagal.
     */
    fun isCompatibleMime(mime: String): Boolean = mime == "video/avc" || mime == "video/hevc"

    fun codecLabel(mime: String): String = when {
        mime.contains("av01") -> "AV1"
        mime.contains("vp9") -> "VP9"
        mime.contains("vp8") -> "VP8"
        mime == "video/avc" -> "H.264"
        mime == "video/hevc" -> "H.265"
        mime.isBlank() -> "tidak dikenal"
        else -> mime.removePrefix("video/").uppercase()
    }

    /**
     * Unduh [url] langsung (ikut redirect, cookie & user-agent WebView). Melempar error
     * bila bukan video. [onProgress] 0..1 (−1 bila ukuran tidak diketahui).
     */
    fun downloadDirect(context: Context, url: String, referer: String, userAgent: String, audioOnly: Boolean = false, onProgress: (Float) -> Unit): File {
        var current = url
        var conn: HttpURLConnection? = null
        for (hop in 0 until 6) {
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 120_000
                setRequestProperty("User-Agent", userAgent)
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                setRequestProperty("Accept", if (audioOnly) "audio/*,*/*;q=0.8" else "video/*,*/*;q=0.8")
                CookieManager.getInstance().getCookie(current)?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
            }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: error("Redirect tanpa tujuan.")
                current = URL(URL(current), loc).toString()
                c.disconnect()
                continue
            }
            if (code !in 200..299) {
                c.disconnect()
                error("Server mengembalikan HTTP $code.")
            }
            conn = c
            break
        }
        val c = conn ?: error("Terlalu banyak redirect.")
        val type = c.contentType.orEmpty().lowercase()
        if (type.startsWith("text/html") || type.startsWith("application/json")) {
            c.disconnect()
            error("Link ini bukan file " + (if (audioOnly) "audio" else "video") + " (" + type.substringBefore(';') + ").")
        }
        val total = c.contentLengthLong
        if (total > MAX_BYTES) { c.disconnect(); error("Video terlalu besar (> 400 MB).") }
        val out = File(outDir(context), "src-" + System.currentTimeMillis() + (if (audioOnly) ".mp3" else ".mp4"))
        try {
            c.inputStream.use { input ->
                FileOutputStream(out).use { o ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (done > MAX_BYTES) error("Video terlalu besar (> 400 MB).")
                        onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                    }
                }
            }
        } catch (e: Exception) {
            out.delete(); throw e
        } finally {
            c.disconnect()
        }
        val valid = if (audioOnly) isAudioFile(out) else isVideoFile(out)
        if (!valid) { out.delete(); error("File yang diunduh bukan " + (if (audioOnly) "audio" else "video") + " yang bisa dibaca.") }
        return out
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, AUTHORITY, file)

    /**
     * Otomasi halaman layanan (dijalankan berulang). Hasil:
     * WAIT|… • SUBMITTED • LINK|url • BLOB|url • CLICKED|label • INFO|teks
     */
    fun automationJs(target: String, exclude: Collection<String> = emptyList(), preferProgressive: Boolean = false, wantOtherQuality: Boolean = false, allowAudio: Boolean = false): String {
        val q = org.json.JSONObject.quote(target)
        val exc = org.json.JSONArray(exclude.toList()).toString()
        val prog = if (preferProgressive) "true" else "false"
        val want = if (wantOtherQuality) "true" else "false"
        // Tool Ambil Audio menerima hasil MP3 (link musik TikTok hanya memberi MP3):
        // label mp3/audio/musik tidak disaring di mode itu.
        val badPattern = if (allowAudio) "photo|foto|image|gambar|jpg|png|app ?store|google play|telegram|\\bapk\\b|another|lainnya|other video|unduh lagi|download another|kembali|back"
            else "mp3|audio|music|musik|sound|photo|foto|image|gambar|jpg|png|app ?store|google play|telegram|\\bapk\\b|another|lainnya|other video|unduh lagi|download another|kembali|back"
        return """
        (function(target){
          // Link yang sudah dicoba (mis. kualitas AV1/VP9 yang ditolak) dilewati.
          const EXC = $exc;
          // Facebook: 1080p biasanya DASH (AV1/VP9, tanpa audio) → utamakan HD 720/SD (H.264 + audio).
          const PROG = $prog;
          // Unduhan terakhir ditolak (AV1/VP9) → ganti kualitas di pemilih kualitas layanan.
          const WANT_OTHER = $want;
          const norm = s => (s || '').replace(/\s+/g, ' ').trim().toLowerCase();
          const vis = e => { if (!e) return false; const r = e.getBoundingClientRect(), s = getComputedStyle(e);
            return r.width > 0 && r.height > 0 && s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0'; };
          const labelOf = e => norm((e.innerText || e.textContent || '') + ' ' + (e.getAttribute('aria-label') || '') + ' ' + (e.getAttribute('title') || '') + ' ' + (e.getAttribute('download') != null ? 'download' : ''));
          const W = window;
          if (!W.__mgBase) {
            W.__mgBase = Array.from(document.querySelectorAll('a[href]')).map(a => a.href);
            W.__mgBaseBtns = new Set(Array.from(document.querySelectorAll('button,[role="button"]'))); W.__mgBaseRows = new Set(Array.from(document.querySelectorAll('tr, li, .row, [class*="quality"], [class*="item"]')));
          }
          const bad = /$badPattern/;
          // ---- Pilihan kualitas (mis. FvidGo "Unduh | 480p ▾") ----
          // Mis. "720p", "720p (HD)", "360p (Cepat)", "480p60".
          const qRe = /^(\d{3,4}p(\d{2})?( ?\([^()]{1,16}\))?( ?(hd|sd|hq))?|hd|sd|full ?hd)$/;
          const qKey = t => { const m = /(\d{3,4})p/.exec(t || ''); return m ? m[1] + 'p' : norm(t); };
          const qText = e => norm((e.innerText || e.textContent || '').replace(/expand_more|expand_less|arrow_drop_down|keyboard_arrow_down|[\u25BE\u25BC\u2304\u02C5]/g, ' '));
          const qTried = W.__mgQualTried = W.__mgQualTried || [];
          const isTried = t => qTried.includes(qKey(t));
          const markTried = t => { const k = qKey(t); if (k && !qTried.includes(k)) qTried.push(k); };
          const qualEls = () => Array.from(document.querySelectorAll('button,[role="button"],[role="option"],[role="menuitem"],[role="combobox"],li,a,div,span'))
            .filter(e => vis(e) && qRe.test(qText(e)) && !Array.from(e.children).some(c => qRe.test(qText(c))));
          const centerOf = e => { const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; };
          const qualSelector = (dl) => {
            const els = qualEls();
            if (!dl || !els.length) return null;
            const [dx, dy] = centerOf(dl);
            return els.map(e => { const [x, y] = centerOf(e); return {e, d: Math.hypot(x - dx, y - dy)}; })
              .filter(o => o.d < 400).sort((a, b) => a.d - b.d).map(o => o.e)[0] || null;
          };
          const dlBtnOf = () => {
            const c = Array.from(document.querySelectorAll('button,[role="button"],a'))
              .filter(b => { const t = qText(b); return vis(b) && !b.disabled && t.length < 30 && /(^|\s)(unduh|download)(\s|$)/.test(t)
                && !/\d{3,4}p/.test(t) && !bad.test(t) && !/dapatkan|\bapp\b|aplikasi|ultra|4k|premium/.test(t); });
            const qs = qualEls();
            // Tombol yang muncul setelah submit (lembar "Unduh File") didahulukan, lalu yang terdekat ke pemilih kualitas.
            const fresh = b => (W.__mgBaseBtns && W.__mgBaseBtns.has(b)) ? 1 : 0;
            const dist = b => { if (!qs.length) return 0; const [x, y] = centerOf(b); return Math.min.apply(null, qs.map(e => { const [a, z] = centerOf(e); return Math.hypot(a - x, z - y); })); };
            return c.sort((p, r) => (fresh(p) - fresh(r)) || (dist(p) - dist(r)))[0] || null;
          };
          const qPref = ['720p', '720p hd', 'hd', '540p', '480p', '1080p', '360p', 'sd', '240p'];
          const qRank = t => { const k = qKey(t); let i = qPref.indexOf(k); if (i < 0) i = qPref.indexOf(norm(t)); return i < 0 ? 50 : i; };
          // ---- 1. Hasil: link unduhan baru setelah submit ----
          if (W.__mgSubmitted) {
            // Tabel kualitas (mis. FDownloader: "720p (HD) | … | Unduh/Render") → ambil baris 720p.
            const rowQ = Array.from(document.querySelectorAll('tr, li, .row, [class*="quality"], [class*="item"]'))
              .filter(r => vis(r) && !(W.__mgBaseRows && W.__mgBaseRows.has(r)) && r.querySelector('a[href], button') && !r.querySelector('tr, li'))
              .map(r => {
                const t = norm(r.innerText || r.textContent || '');
                const m = /(\d{3,4})p/.exec(t);
                const q = m ? +m[1] : (/\bhd\b/.test(t) ? 720 : /\bsd\b/.test(t) ? 360 : 0);
                return {r, t, q};
              })
              .filter(x => x.q > 0 && x.t.length < 200 && !/mp3|audio|musik|kbps|tanpa suara|no audio|no sound|without audio/.test(x.t));
            if (rowQ.length) {
              const qOrder = q => q === 720 ? 0 : q === 540 ? 1 : q === 480 ? 2 : q === 360 ? 3 : q === 1080 ? 4 : 5 + Math.abs(q - 720) / 1000;
              rowQ.sort((a, b) => qOrder(a.q) - qOrder(b.q));
              for (const x of rowQ) {
                const a = Array.from(x.r.querySelectorAll('a[href]')).find(a => vis(a) && !/^javascript:|#$/i.test(a.getAttribute('href') || '#') && a.href !== location.href && !bad.test(labelOf(a)));
                if (a) {
                  if (EXC.includes(a.href)) continue;
                  if (/^blob:/i.test(a.href)) return 'BLOB|' + a.href;
                  return 'LINK|' + a.href;
                }
                // Hanya tombol (mis. "Render"/"Unduh") → klik sekali, tunggu link muncul.
                const b = Array.from(x.r.querySelectorAll('button, a, [role="button"]')).find(b => vis(b) && !b.disabled && /render|unduh|download|convert|konversi|get|ambil/.test(labelOf(b)));
                if (b && b.getAttribute('data-mg-clicked') !== '1') {
                  b.setAttribute('data-mg-clicked', '1');
                  W.__mgRowWaitAt = Date.now();
                  try { b.click(); } catch (e) {}
                  return 'CLICKED|' + (x.q + 'p ') + labelOf(b).slice(0, 20);
                }
                if (b && Date.now() - (W.__mgRowWaitAt || 0) < 60000) {
                  // Hasil render bisa muncul di luar tabel (mis. jendela/modal "Unduh").
                  const out = Array.from(document.querySelectorAll('a[href]')).find(a => vis(a) && !rowQ.some(y => y.r.contains(a))
                    && !W.__mgBase.includes(a.href) && !EXC.includes(a.href) && /snapcdn|download|\.mp4|token|cdn|fbcdn/i.test(a.href) && !bad.test(labelOf(a)));
                  if (out) return (/^blob:/i.test(out.href) ? 'BLOB|' : 'LINK|') + out.href;
                  return 'WAIT|memproses ' + x.q + 'p';
                }
              }
            }
            const fresh = Array.from(document.querySelectorAll('a[href]')).filter(a => vis(a) && !W.__mgBase.includes(a.href));
            const scored = fresh.map(a => {
              const href = a.href, t = labelOf(a) + ' ' + norm(a.className);
              if (/^javascript:|#$|^mailto:/i.test(href) || href === location.href || bad.test(t) || EXC.includes(href)) return null;
              let sc = 0;
              if (/\.mp4(\?|$)/i.test(href)) sc += 4;
              if (/without.?watermark|tanpa.?watermark|no.?watermark|hd|1080|720|mp4|video|download|unduh|save|simpan/.test(t)) sc += 2;
              if (/without.?watermark|tanpa.?watermark|no.?watermark/.test(t)) sc += 5;
              if (PROG) {
                if (/720|\bhd\b/.test(t) && !/1080|full ?hd/.test(t)) sc += 4;
                if (/\bsd\b|480|360/.test(t)) sc += 2;
                if (/1080|full ?hd|2k|4k/.test(t)) sc -= 1;
              } else {
                if (/1080|full ?hd|\bhd\b/.test(t)) sc += 3;
                if (/720/.test(t)) sc += 2;
              }
              if (/watermark/.test(t) && !/without|tanpa|no.?water/.test(t)) sc -= 6;
              if (/tikcdn|snapcdn|fbcdn|cdn|googlevideo|\/dl|download|video|\.mp4/i.test(href)) sc += 2;
              let host = ''; try { host = new URL(href).host; } catch (e) {}
              if (host === location.host && !/\.mp4|download|\/dl|cdn|video|token/i.test(href)) sc -= 8;
              return sc > 1 ? {a, href, sc, t} : null;
            }).filter(Boolean).sort((x, y) => y.sc - x.sc);
            if (scored.length) {
              const best = scored[0];
              if (/^blob:/i.test(best.href)) return 'BLOB|' + best.href;
              return 'LINK|' + best.href;
            }
            // Pilih 720p dulu di pemilih kualitas (mis. FvidGo "Unduh | 480p ▾"), baru tekan Unduh.
            // Bila 720p tak ada → kualitas terdekat. Hasil AV1/VP9 diubah ke MP4 H.264 di HP.
            if (!WANT_OTHER && !W.__mgQualSet) {
              const dl = dlBtnOf();
              const nativeSel = Array.from(document.querySelectorAll('select')).find(s => vis(s) && Array.from(s.options).some(o => qRe.test(norm(o.text))));
              const sel = dl ? (nativeSel || qualSelector(dl)) : null;
              if (dl && sel) {
                const cur = nativeSel ? norm(nativeSel.options[nativeSel.selectedIndex] ? nativeSel.options[nativeSel.selectedIndex].text : '') : qText(sel);
                const goDl = (why) => {
                  W.__mgQualSet = true; W.__mgQualPending = '';
                  if (cur) markTried(cur);
                  W.__mgQualDlAt = Date.now(); W.__mgLastClick = Date.now();
                  dl.setAttribute('data-mg-clicked', '1');
                  try { dl.click(); } catch (e) {}
                  return 'CLICKED|unduh ' + (cur || why);
                };
                const pend = W.__mgQualPending;
                if (qKey(cur) === '720p' || (pend && qKey(cur) === qKey(pend))) return goDl('');
                if (pend && Date.now() - (W.__mgQualPendingAt || 0) < 3500) return 'WAIT|memilih kualitas ' + pend;
                if (pend) return goDl(pend);
                if (nativeSel) {
                  const opt = Array.from(nativeSel.options).filter(o => qRe.test(norm(o.text)))
                    .sort((a, b) => qRank(norm(a.text)) - qRank(norm(b.text)))[0];
                  if (!opt || qKey(norm(opt.text)) === qKey(cur)) return goDl('');
                  nativeSel.value = opt.value;
                  nativeSel.dispatchEvent(new Event('change', {bubbles: true}));
                  W.__mgQualPending = norm(opt.text); W.__mgQualPendingAt = Date.now();
                  return 'CLICKED|pilih kualitas ' + norm(opt.text);
                }
                const qBase = W.__mgQualBase;
                const opts = qBase ? qualEls().filter(e => !qBase.has(e) && e !== sel && !sel.contains(e) && !e.contains(sel)) : [];
                if (opts.length) {
                  const pick = opts.slice().sort((a, b) => qRank(qText(a)) - qRank(qText(b)))[0];
                  W.__mgQualBase = null;
                  if (qKey(qText(pick)) === qKey(cur)) { try { pick.click(); } catch (e) {} return goDl(''); }
                  try { pick.click(); } catch (e) {}
                  W.__mgQualPending = qText(pick); W.__mgQualPendingAt = Date.now();
                  return 'CLICKED|pilih kualitas ' + qText(pick);
                }
                if (Date.now() - (W.__mgQualOpenAt || 0) > 2500) {
                  W.__mgQualPreOpens = (W.__mgQualPreOpens || 0) + 1;
                  if (W.__mgQualPreOpens > 4) return goDl('kualitas bawaan');
                  W.__mgQualBase = new Set(qualEls());
                  W.__mgQualOpenAt = Date.now();
                  try { sel.click(); } catch (e) {}
                  return 'CLICKED|buka pilihan kualitas (' + cur + ') → 720p';
                }
                return 'WAIT|membuka pilihan kualitas';
              }
            }
            // Kualitas terakhir ditolak (AV1/VP9) → pilih kualitas lain di pemilih kualitas
            // (mis. FvidGo "Unduh | 480p ▾"), lalu tekan Unduh. NOQUAL = semua sudah dicoba.
            if (WANT_OTHER) {
            const dl = dlBtnOf();
            if (!dl) return 'NOQUAL';
            const nativeSel = Array.from(document.querySelectorAll('select')).find(s => vis(s) && Array.from(s.options).some(o => qRe.test(norm(o.text))));
            const sel = nativeSel || qualSelector(dl);
            const cur = nativeSel ? norm(nativeSel.options[nativeSel.selectedIndex] ? nativeSel.options[nativeSel.selectedIndex].text : '') : (sel ? qText(sel) : '');
            if (cur && qTried.length === 0) markTried(cur);
            const pend = W.__mgQualPending;
            if (pend && (qKey(cur) === qKey(pend) || Date.now() - (W.__mgQualPendingAt || 0) > 3500)) {
              markTried(pend);
              W.__mgQualPending = '';
              W.__mgQualDlAt = Date.now();
              try { dl.click(); } catch (e) {}
              return 'CLICKED|unduh kualitas ' + pend;
            }
            if (pend) return 'WAIT|memilih kualitas ' + pend;
            if (Date.now() - (W.__mgQualDlAt || 0) < 8000) return 'WAIT|menunggu unduhan kualitas ' + (qTried[qTried.length - 1] || '');
            if (nativeSel) {
              const opt = Array.from(nativeSel.options).filter(o => qRe.test(norm(o.text)) && !isTried(norm(o.text)))
                .sort((a, b) => qRank(norm(a.text)) - qRank(norm(b.text)))[0];
              if (!opt) return 'NOQUAL';
              nativeSel.value = opt.value;
              nativeSel.dispatchEvent(new Event('change', {bubbles: true}));
              W.__mgQualPending = norm(opt.text); W.__mgQualPendingAt = Date.now();
              return 'CLICKED|pilih kualitas ' + norm(opt.text);
            }
            // Opsi = elemen kualitas yang BARU terlihat setelah pemilih dibuka (bukan
            // lencana "1080p" di halaman).
            const qBase = W.__mgQualBase;
            const opts = qBase ? qualEls().filter(e => !qBase.has(e) && e !== sel && !(sel && (sel.contains(e) || e.contains(sel)))) : [];
            if (opts.length) {
              const pick = opts.filter(o => !isTried(qText(o))).sort((a, b) => qRank(qText(a)) - qRank(qText(b)))[0];
              if (!pick) return 'NOQUAL';
              try { pick.click(); } catch (e) {}
              W.__mgQualBase = null;
              W.__mgQualPending = qText(pick); W.__mgQualPendingAt = Date.now();
              return 'CLICKED|pilih kualitas ' + qText(pick);
            }
            if (!sel) return 'NOQUAL';
            if (Date.now() - (W.__mgQualOpenAt || 0) > 2500) {
              W.__mgQualOpens = (W.__mgQualOpens || 0) + 1;
              if (W.__mgQualOpens > 8) return 'NOQUAL';
              W.__mgQualBase = new Set(qualEls());
              W.__mgQualOpenAt = Date.now();
              try { sel.click(); } catch (e) {}
              return 'CLICKED|buka pilihan kualitas (' + cur + ')';
            }
            return 'WAIT|membuka pilihan kualitas';
          }
            // Tombol unduh baru (mis. daftar kualitas) → klik yang terbaik sekali.
            const btns = Array.from(document.querySelectorAll('button,[role="button"]'))
              .filter(b => vis(b) && !b.disabled && !W.__mgBaseBtns.has(b) && b.getAttribute('data-mg-clicked') !== '1' && !qRe.test(qText(b)))
              .map(b => ({b, t: labelOf(b)}))
              .filter(x => /download|unduh|save|simpan|mp4|hd|720|1080/.test(x.t) && !bad.test(x.t) && !/tempel|paste|clear|hapus/.test(x.t))
              .sort((x, y) => {
                const rank = t => PROG ? (/720|\bhd\b/.test(t) && !/1080/.test(t) ? 2 : /\bsd\b|480|360/.test(t) ? 1 : 0)
                  : (/1080|\bhd\b/.test(t) ? 2 : /720/.test(t) ? 1 : 0);
                return rank(y.t) - rank(x.t);
              });
            if (btns.length && Date.now() - (W.__mgLastClick || 0) > 4000) {
              const x = btns[0];
              // Catat kualitas yang sedang dipilih (mis. 480p) sebagai sudah dicoba.
              const qs = qualSelector(x.b);
              if (qs) markTried(qText(qs));
              x.b.setAttribute('data-mg-clicked', '1');
              W.__mgLastClick = Date.now();
              try { x.b.click(); } catch (e) {}
              return 'CLICKED|' + x.t.slice(0, 40);
            }
            const err = Array.from(document.querySelectorAll('[role="alert"],.error,.alert,.notification,.toast,p,div'))
              .filter(e => vis(e) && e.children.length < 3)
              .map(e => norm(e.innerText || e.textContent))
              .find(t => t.length > 6 && t.length < 160 && /(error|invalid|tidak valid|gagal|failed|not found|private|pribadi|tidak ditemukan|try again|coba lagi)/.test(t));
            if (err) return 'INFO|' + err;
            // Belum ada hasil 25 dtk → kirim ulang sekali (nilai bisa terhapus framework).
            if (Date.now() - W.__mgSubmitted > 25000 && !W.__mgResubmitted) { W.__mgResubmitted = true; W.__mgSubmitted = 0; W.__mgQualSet = false; W.__mgQualPreOpens = 0; W.__mgQualPending = ''; }
            else return 'WAIT|menunggu link unduhan';
          }
          // ---- 2. Isi link & tekan tombol unduh ----
          const inputs = Array.from(document.querySelectorAll('input[type="text"],input[type="url"],input[type="search"],input:not([type]),textarea'))
            .filter(i => vis(i) && !i.disabled && !i.readOnly);
          if (!inputs.length) return 'WAIT|kotak link belum terlihat';
          const pick = inputs.find(i => /link|url|tempel|paste|http|tiktok|facebook|video/.test(norm((i.placeholder || '') + ' ' + (i.name || '') + ' ' + (i.id || '') + ' ' + (i.getAttribute('aria-label') || '')))) || inputs[0];
          const proto = pick.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
          if (pick.value !== target) {
            try { pick.focus(); } catch (e) {}
            Object.getOwnPropertyDescriptor(proto, 'value').set.call(pick, target);
            pick.dispatchEvent(new Event('input', {bubbles: true}));
            pick.dispatchEvent(new Event('change', {bubbles: true}));
            return 'WAIT|link diisi, memeriksa';
          }
          const form = pick.closest('form');
          const scope = form || document;
          const cands = Array.from(scope.querySelectorAll('button,input[type="submit"],[role="button"]'))
            .filter(b => vis(b) && !b.disabled)
            .map(b => ({b, t: labelOf(b) + ' ' + norm(b.value || '')}))
            .filter(x => !/tempel|paste|clear|hapus|bersihkan|menu|close|tutup|language|bahasa/.test(x.t));
          const btn = (cands.find(x => /download|unduh|save|simpan|submit|go|start|mulai|cari|search/.test(x.t)) || cands.find(x => x.b.type === 'submit') || {}).b;
          W.__mgBase = Array.from(document.querySelectorAll('a[href]')).map(a => a.href);
          W.__mgBaseBtns = new Set(Array.from(document.querySelectorAll('button,[role="button"]'))); W.__mgBaseRows = new Set(Array.from(document.querySelectorAll('tr, li, .row, [class*="quality"], [class*="item"]')));
          W.__mgSubmitted = Date.now();
          if (btn) { try { btn.click(); } catch (e) {} return 'SUBMITTED'; }
          if (form) { try { form.requestSubmit ? form.requestSubmit() : form.submit(); } catch (e) {} return 'SUBMITTED'; }
          pick.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true}));
          return 'SUBMITTED';
        })($q);
        """.trimIndent()
    }

    /**
     * Adapter YouTube (SnapAny, cadangan y2-mate.sc) — dibungkus try/catch agar error JS
     * tidak diam-diam menggagalkan unduhan (evaluateJavascript melempar → "null" → kosong).
     * Bila objek adapter belum terpasang (belum sempat disuntik), kembalikan WAIT.
     */
    fun youtubeAutomationJs(helper: String, target: String, exclude: Collection<String> = emptyList()): String =
        "(function(){ try {\n" + helper + "\nreturn (window.FlowgenSnapany || window.FlowgenY2mate).run(" + org.json.JSONObject.quote(target) + "," +
            org.json.JSONArray(exclude.toList()).toString() + ");\n" +
            "} catch (e) { return ((window.FlowgenSnapany || window.FlowgenY2mate) ? 'ERROR|adapter: ' : 'WAIT|menunggu adapter: ') + e; } })();"

    fun blobJs(href: String, token: String): String {
        val q = org.json.JSONObject.quote(href)
        return """
        (async function(href){
          try {
            const b = await (await fetch(href)).blob();
            FlowGenMotionBridge.begin('$token', b.type || '', b.size);
            const CH = 384 * 1024;
            for (let o = 0; o < b.size; o += CH) {
              const buf = new Uint8Array(await b.slice(o, o + CH).arrayBuffer());
              let s = ''; for (let i = 0; i < buf.length; i += 8192) s += String.fromCharCode.apply(null, buf.subarray(i, i + 8192));
              FlowGenMotionBridge.chunk('$token', btoa(s));
            }
            FlowGenMotionBridge.end('$token');
          } catch (e) { FlowGenMotionBridge.fail('$token', String(e)); }
        })($q);
        """.trimIndent()
    }
}

private fun fmtSec(ms: Long): String {
    val s = ms / 1000.0
    val m = (s / 60).toInt()
    return "%02d:%04.1f".format(m, s - m * 60)
}

/**
 * Dialog unduh video dari URL. [onDone] dipanggil dengan file video lokal
 * (sudah divalidasi) — dialog tidak menutup sendiri sebelum itu kecuali dibatalkan.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun MotionUrlDownloadDialog(url: String, showBrowser: Boolean, allowAudioOnly: Boolean = false, onDone: (Uri, String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val target = remember(url) { MotionUrlSource.normalizeTarget(MotionUrlSource.extractUrl(url)) }
    val service = remember(target) { MotionUrlSource.detect(target) }
    val youtubeHelper = remember(service) {
        if (service == MotionUrlSource.Service.YOUTUBE)
            context.assets.open("downloaders/snapany-youtube.js").bufferedReader().use { it.readText() }
        else ""
    }
    val youtubeFallbackHelper = remember(service) {
        if (service == MotionUrlSource.Service.YOUTUBE)
            context.assets.open("downloaders/y2mate-youtube.js").bufferedReader().use { it.readText() }
        else ""
    }
    var status by remember { mutableStateOf("Menyiapkan…") }
    var progress by remember { mutableFloatStateOf(-2f) }
    var finished by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val main = remember { Handler(Looper.getMainLooper()) }
    val webRef = remember { arrayOfNulls<WebView>(1) }
    val ua = remember { WebSettings.getDefaultUserAgent(context) }

    var downloading by remember { mutableStateOf(false) }
    var rejectedAt by remember { mutableLongStateOf(0L) }
    var rejectedLabel by remember { mutableStateOf("") }
    // File AV1/VP9 terbaik yang bisa didekode HP → cadangan untuk dikonversi ke H.264
    // bila semua kualitas di layanan ternyata AV1/VP9.
    val fallback = remember { arrayOfNulls<File>(1) }
    val fallbackH = remember { intArrayOf(0) }
    var converting by remember { mutableStateOf(false) }
    val disposed = remember { booleanArrayOf(false) }
    val giveUpRef = remember { arrayOfNulls<() -> Unit>(1) }
    val startWebConvertRef = remember { arrayOfNulls<(File) -> Unit>(1) }
    val webConvTried = remember { booleanArrayOf(false) }
    val lastConvError = remember { arrayOf("") }
    var webConv by remember { mutableStateOf<MotionWebConverter?>(null) }
    fun finishWith(file: File) {
        if (finished || disposed[0]) { file.delete(); return }
        // Hasil audio saja (link musik/sound TikTok → MP3): hanya untuk tool Ambil Audio.
        if (!MotionUrlSource.isVideoFile(file) && MotionUrlSource.isAudioFile(file)) {
            downloading = false
            progress = -2f
            if (!allowAudioOnly) {
                file.delete()
                failed = "Link ini link musik/sound TikTok (audio saja, tidak ada videonya). " +
                    "Untuk mengambil audionya pakai Tools → Ambil Audio, atau tempel link video TikTok."
                return
            }
            finished = true
            fallback[0]?.let { if (it != file) it.delete() }
            fallback[0] = null
            val name = "audio-" + (service?.name?.lowercase() ?: "url") + "-" + System.currentTimeMillis().toString().takeLast(6) + ".mp3"
            val dest = File(MotionUrlSource.outDir(context), name)
            if (!file.renameTo(dest)) { file.copyTo(dest, overwrite = true); file.delete() }
            main.post { onDone(MotionUrlSource.uriFor(context, dest), name) }
            return
        }
        // Format AV1/VP9 tidak bisa diputar di banyak HP ("Can't play this video") dan
        // ditolak Google Flow → ubah ke MP4 H.264 di HP; bila HP tak bisa mendekode,
        // coba kualitas lain di layanan.
        val mime = MotionUrlSource.videoMime(file)
        if (!MotionUrlSource.isCompatibleMime(mime)) {
            downloading = false
            progress = -2f
            rejectedLabel = MotionUrlSource.codecLabel(mime)
            val h = MotionTranscoder.videoHeight(file)
            val score = { v: Int -> if (v <= 1080) v else 2160 - v }
            val decodable = mime.isNotBlank() && MotionTranscoder.canDecode(mime)
            // HP tanpa decoder AV1/VP9 (mis. "Can't play this video") → ubah lewat WebView
            // (Chromium punya decoder AV1 perangkat lunak), sekali saja.
            if (!decodable && !webConvTried[0] && file.length() in 1L..250L * 1024 * 1024) {
                webConvTried[0] = true
                startWebConvertRef[0]?.let { start ->
                    rejectedAt = System.currentTimeMillis()
                    downloading = true
                    fallbackH[0] = h
                    main.post { start(file) }
                    return
                }
            }
            if (decodable && (fallback[0] == null || score(h) > score(fallbackH[0]))) {
                fallback[0]?.delete()
                fallback[0] = file
                fallbackH[0] = h
            } else file.delete()
            // Bisa didekode HP → langsung ubah ke MP4 H.264 (tanpa mencoba kualitas lain).
            if (fallback[0] != null || service == MotionUrlSource.Service.DIRECT) {
                rejectedAt = System.currentTimeMillis()
                downloading = true
                main.post { giveUpRef[0]?.invoke() }
                return
            }
            rejectedAt = System.currentTimeMillis()
            status = "Kualitas " + (if (h > 0) "${h}p " else "") + "berformat $rejectedLabel (tidak didukung) — mencoba kualitas lain…"
            return
        }
        finished = true
        fallback[0]?.let { if (it != file) it.delete() }
        fallback[0] = null
        val name = "video-" + (service?.name?.lowercase() ?: "url") + "-" + System.currentTimeMillis().toString().takeLast(6) + ".mp4"
        val dest = File(MotionUrlSource.outDir(context), name)
        if (!file.renameTo(dest)) { file.copyTo(dest, overwrite = true); file.delete() }
        main.post { onDone(MotionUrlSource.uriFor(context, dest), name) }
    }

    // Unduh link hasil secara native (dengan cookie halaman layanan).
    val tried = remember { mutableSetOf<String>() }
    fun startDownload(link: String, referer: String, audioOnly: Boolean = false) {
        if (downloading || finished) return
        downloading = true
        status = if (audioOnly) "Mengunduh audio…" else "Mengunduh video…"
        progress = 0f
        Thread({
            runCatching { MotionUrlSource.downloadDirect(context, link, referer, ua, audioOnly) { p -> main.post { progress = p } } }
                .onSuccess { f -> main.post { status = (if (audioOnly) "Audio" else "Video") + " terunduh — memeriksa format…"; finishWith(f) } }
                .onFailure { e ->
                    main.post {
                        downloading = false
                        progress = -2f
                        if (service == MotionUrlSource.Service.DIRECT) {
                            failed = e.message ?: "Unduhan gagal."
                        } else {
                            status = "Unduhan langsung gagal (" + (e.message ?: "?") + ") — coba ketuk tombol unduh di halaman."
                        }
                        Unit
                    }
                }
        }, "FlowGen-Motion-Download").start()
    }

    // Video AV1/VP9 → konversi ke MP4 H.264 di HP; bila tak bisa → gagal.
    fun giveUp() {
        if (finished || failed != null || converting) return
        val src = fallback[0]
        if (src == null || !src.exists()) {
            failed = "Video ini hanya tersedia dalam format $rejectedLabel yang tidak bisa diputar/diunggah ke Google Flow, dan HP ini tidak bisa mengonversinya" +
                (if (lastConvError[0].isNotBlank()) " (" + lastConvError[0] + ")" else "") + ". Coba link lain atau pilih file video MP4 dari galeri."
            return
        }
        converting = true
        downloading = true
        progress = 0f
        status = "Video " + (if (fallbackH[0] > 0) "${fallbackH[0]}p " else "") + "berformat $rejectedLabel — mengubah ke MP4 H.264 di HP…"
        Thread({
            val out = File(MotionUrlSource.outDir(context), "conv-" + System.currentTimeMillis() + ".mp4")
            runCatching {
                MotionTranscoder.toH264(src, out, { p -> main.post { progress = p } }, { disposed[0] })
                out
            }.onSuccess { f ->
                main.post {
                    src.delete(); fallback[0] = null
                    converting = false; downloading = false
                    status = "Konversi selesai — memeriksa format…"
                    finishWith(f)
                }
            }.onFailure { e ->
                main.post {
                    converting = false; downloading = false; progress = -2f
                    if (!disposed[0] && failed == null && !finished) failed = "Video ini hanya tersedia dalam format $rejectedLabel yang tidak bisa diputar/diunggah ke Google Flow. Konversi di HP gagal (" + (e.message ?: "?") + "). Coba link lain atau pilih file video MP4 dari galeri."
                    Unit
                }
            }
        }, "FlowGen-Motion-Convert").start()
    }
    giveUpRef[0] = { giveUp() }

    // Ubah AV1/VP9 → MP4 H.264 lewat WebView (HP tanpa decoder AV1).
    fun startWebConvert(src: File) {
        if (finished || failed != null || disposed[0]) { src.delete(); return }
        converting = true
        downloading = true
        progress = 0f
        status = "Video " + (if (fallbackH[0] > 0) "${fallbackH[0]}p " else "") + "berformat $rejectedLabel — mengubah ke MP4 H.264…"
        val dir = MotionUrlSource.outDir(context)
        val rec = File(dir, "rec-" + System.currentTimeMillis() + ".bin")
        fun convFailed(msg: String) {
            src.delete()
            webConv = null
            converting = false; downloading = false; progress = -2f
            lastConvError[0] = msg
            if (finished || failed != null || disposed[0]) return
            if (service == MotionUrlSource.Service.DIRECT) { giveUp(); return }
            // Coba kualitas lain di layanan (mungkin ada yang H.264).
            rejectedAt = System.currentTimeMillis()
            status = "Konversi gagal ($msg) — mencoba kualitas lain…"
        }
        webConv = MotionWebConverter(context, src, rec,
            onProgress = { p -> progress = p * 0.9f },
            onDone = { recorded, _ ->
                webConv = null
                status = "Menyimpan MP4…"
                Thread({
                    runCatching {
                        val out = File(dir, "conv-" + System.currentTimeMillis() + ".mp4")
                        val rMime = MotionUrlSource.videoMime(recorded)
                        if (rMime.contains("avc", true)) {
                            MotionTranscoder.muxWithAudio(recorded, src, out)
                        } else {
                            // Rekaman VP8/VP9 → encode ulang ke H.264 dengan MediaCodec.
                            val tmp = File(dir, "conv-v-" + System.currentTimeMillis() + ".mp4")
                            try {
                                MotionTranscoder.toH264(recorded, tmp, { p -> main.post { progress = 0.9f + p * 0.08f } }, { disposed[0] })
                                MotionTranscoder.muxWithAudio(tmp, src, out)
                            } finally { tmp.delete() }
                        }
                        out
                    }.onSuccess { out ->
                        recorded.delete()
                        main.post {
                            src.delete()
                            converting = false; downloading = false
                            status = "Konversi selesai — memeriksa format…"
                            finishWith(out)
                        }
                    }.onFailure { e ->
                        recorded.delete()
                        main.post { convFailed(e.message ?: "gagal menyimpan MP4") }
                    }
                }, "FlowGen-Motion-Mux").start()
            },
            onFail = { msg -> convFailed(msg) }
        ).also { it.start() }
    }
    startWebConvertRef[0] = { f -> startWebConvert(f) }

    // Link video langsung: tanpa WebView.
    LaunchedEffect(target) {
        if (service == null) { failed = "Link tidak valid. Tempel link TikTok, Facebook, YouTube, atau link video langsung."; return@LaunchedEffect }
        if (service == MotionUrlSource.Service.DIRECT) startDownload(target, "")
    }

    // Transfer blob: dari JS ke file.
    val bridgeToken = remember { java.util.UUID.randomUUID().toString() }
    val bridge = remember {
        MotionBlobBridge(MotionUrlSource.outDir(context), bridgeToken) { event, file, msg ->
            if (disposed[0]) return@MotionBlobBridge
            main.post {
                when (event) {
                    MotionBlobBridge.BEGIN -> { downloading = true; status = msg }
                    MotionBlobBridge.DONE -> file?.let { finishWith(it) }
                    else -> { downloading = false; status = msg }
                }
                Unit
            }
        }
    }

    // Loop otomasi halaman layanan (inspeksi tiap 1 dtk, maks ~3 menit).
    LaunchedEffect(service, target) {
        if (service == null || service == MotionUrlSource.Service.DIRECT) return@LaunchedEffect
        // 1) Resolusi server (YouTube) — tanpa scraping; jatuh ke layanan web bila gagal.
        if (service == MotionUrlSource.Service.YOUTUBE) {
            status = "Meminta tautan video dari server…"
            val resolved = runCatching {
                MotionUrlSource.resolveYoutubeMedia(
                    BuildConfig.SUPABASE_URL,
                    BuildConfig.SUPABASE_PUBLISHABLE_KEY,
                    com.flowgen.ai.auth.AuthRepository.currentAccessToken().orEmpty(),
                    target
                )
            }.getOrNull().orEmpty()
            val pick = resolved.filter { it.hasAudio && it.hasVideo && it.mime.startsWith("video") }
                .maxByOrNull { it.height }
            if (pick != null) {
                status = "Hasil server " + pick.quality + " — mengunduh…"
                if (tried.add(pick.url)) startDownload(pick.url, "https://www.youtube.com/")
                while (!finished && failed == null && downloading) delay(500)
                if (finished || failed != null) return@LaunchedEffect
                status = "Unduhan server tidak valid — memakai layanan web…"
            } else {
                status = "Server tidak memberi hasil — memakai layanan web…"
            }
        }
        // 2) Resolusi TikTok langsung (ssstik.io via HTTP, tanpa WebView) — link
        // musik/sound hanya memberi MP3 dan otomasi WebView menyaring label itu,
        // jadi jalur ini yang membuatnya bisa diunduh. Gagal → cadangan WebView.
        if (service == MotionUrlSource.Service.TIKTOK) {
            status = "Mengambil tautan dari TikTok…"
            val resolved = runCatching {
                withContext(Dispatchers.IO) { MotionUrlSource.resolveTiktokMedia(target) }
            }.getOrNull()
            val tiktokVideo = resolved?.videoUrl
            val tiktokAudio = resolved?.audioUrl
            when {
                tiktokVideo != null -> {
                    if (tried.add(tiktokVideo)) startDownload(tiktokVideo, "https://ssstik.io/")
                    while (!finished && failed == null && downloading) delay(500)
                    if (finished || failed != null) return@LaunchedEffect
                    status = "Unduhan langsung tidak valid — memakai halaman layanan…"
                }
                tiktokAudio != null -> {
                    if (!allowAudioOnly) {
                        failed = "Link ini link musik/sound TikTok (audio saja, tidak ada videonya). " +
                            "Untuk mengambil audionya pakai Tools → Ambil Audio, atau tempel link video TikTok."
                        return@LaunchedEffect
                    }
                    if (tried.add(tiktokAudio)) startDownload(tiktokAudio, "https://ssstik.io/", audioOnly = true)
                    while (!finished && failed == null && downloading) delay(500)
                    if (finished || failed != null) return@LaunchedEffect
                    status = "Unduhan audio langsung tidak valid — memakai halaman layanan…"
                }
                resolved?.error != null -> { failed = resolved.error; return@LaunchedEffect }
                else -> status = "Jalur langsung tidak memberi hasil — memakai halaman layanan…"
            }
        }
        var polls = 0
        var loadedAt = 0L
        var emptyReplies = 0
        var stage = 0 // 0 = SnapAny; 1 = y2-mate.sc (cadangan khusus YouTube)
        var stageError: String? = null
        fun switchToBackup(web: android.webkit.WebView) {
            stage = 1
            loadedAt = 0L
            emptyReplies = 0
            status = "SnapAny tidak memberi hasil — mencoba layanan cadangan y2-mate.sc…"
            web.loadUrl("https://y2-mate.sc/")
        }
        while (!finished && failed == null && polls < 180) {
            delay(1000)
            val web = webRef[0] ?: continue
            // Saat mengunduh/mengonversi batas waktu tidak dihitung.
            if (downloading) continue
            polls++
            if (web.progress < 100) { status = "Membuka " + service.label + "…"; continue }
            if (loadedAt == 0L) loadedAt = System.currentTimeMillis()
            if (System.currentTimeMillis() - loadedAt < 1200) continue
            // Tidak ada kualitas baru 60 dtk setelah ditolak → konversi cadangan / gagal.
            if (rejectedAt > 0L && System.currentTimeMillis() - rejectedAt > 60_000L) { giveUp(); break }
            // SnapAny buntu ~75 dtk tanpa hasil → otomatis pindah ke layanan cadangan.
            if (service == MotionUrlSource.Service.YOUTUBE && stage == 0 && polls >= 75) { switchToBackup(web); continue }
            val automation = if (service == MotionUrlSource.Service.YOUTUBE)
                MotionUrlSource.youtubeAutomationJs(if (stage == 0) youtubeHelper else youtubeFallbackHelper, target, tried)
            else MotionUrlSource.automationJs(target, tried, service == MotionUrlSource.Service.FACEBOOK, rejectedAt > 0L, allowAudioOnly)
            web.evaluateJavascript(automation) { raw ->
                val r = runCatching { org.json.JSONTokener(raw ?: "null").nextValue() as? String }.getOrNull().orEmpty()
                val code = r.substringBefore('|')
                val arg = r.substringAfter('|', "")
                // "null" / kosong = evaluasi JS gagal diam-diam → gagal cepat, jangan tunggu 3 menit.
                if (code.isBlank() || code.equals("null", true)) emptyReplies++ else emptyReplies = 0
                if (emptyReplies >= 12 && failed == null && !downloading && !finished) {
                    failed = "Skrip unduhan tidak merespons. Coba lagi atau pilih file video dari galeri."
                }
                when (code) {
                    "LINK" -> { if (tried.add(arg)) { rejectedAt = 0L; startDownload(arg, web.url.orEmpty(), allowAudioOnly && MotionUrlSource.looksLikeAudioLink(arg)) } }
                    "BLOB" -> {
                        if (tried.add(arg)) {
                            downloading = true
                            status = "Menyalin video dari halaman…"
                            web.evaluateJavascript(MotionUrlSource.blobJs(arg, bridgeToken), null)
                        }
                    }
                    "ERROR" -> {
                        if (service == MotionUrlSource.Service.YOUTUBE && stage == 0 && !finished && !downloading) {
                            // Layanan utama gagal → coba layanan cadangan dulu sebelum menyerah.
                            stageError = arg.ifBlank { "Layanan tidak bisa memproses video." }
                            switchToBackup(web)
                        } else {
                            failed = arg.ifBlank { "Layanan unduhan tidak tersedia. Coba lagi atau pilih file dari galeri." }
                        }
                    }
                    "SUBMITTED" -> { status = "Link dikirim ke " + service.label + " — menunggu link unduhan…" }
                    "CLICKED" -> { status = "Menekan tombol unduh: $arg" }
                    // Semua pilihan kualitas di layanan sudah dicoba dan AV1/VP9.
                    "NOQUAL" -> { if (rejectedAt > 0L && !downloading) giveUp() }
                    "INFO" -> { status = "Pesan layanan: $arg" }
                    "WAIT" -> { status = arg.replaceFirstChar { it.uppercase() } + "…" }
                    else -> {}
                }
                Unit
            }
        }
        if (!finished && failed == null && !downloading && rejectedAt > 0L) giveUp()
        if (!finished && failed == null && !downloading) {
            val base = if (showBrowser)
                "Layanan tidak memberikan link video dalam 3 menit. Ketuk tombol unduh di halaman secara manual atau coba link lain."
            else "Video tidak bisa diambil. Pastikan video bersifat publik lalu coba lagi, atau pilih file video dari galeri."
            failed = base + (if (status.isNotBlank()) "\nStatus terakhir: " + status.removeSuffix("…") else "") +
                (stageError?.let { "\nSnapAny: $it" } ?: "")
            // Sidik halaman: bantu diagnosis berikutnya bila hasil tidak muncul.
            webRef[0]?.evaluateJavascript(MotionUrlSource.pageFingerprintJs()) { raw ->
                val info = runCatching { org.json.JSONTokener(raw ?: "null").nextValue() as? String }
                    .getOrNull().orEmpty().substringAfter('|', "").trim()
                if (info.isNotBlank()) failed = (failed ?: "") + "\nSidik halaman: " + info
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { disposed[0] = true; webConv?.cancel(); fallback[0]?.let { if (!converting) it.delete() }; webRef[0]?.let { runCatching { it.stopLoading(); it.destroy() } }; webRef[0] = null }
    }

    // WebView layanan (dipakai di mode terlihat maupun di balik layar).
    val servicePageUrl = service?.pageUrl.orEmpty()
    val webFactory: (android.content.Context) -> WebView = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                if (service == MotionUrlSource.Service.YOUTUBE) settings.userAgentString = MotionUrlSource.DESKTOP_UA
                // Situs unduh sering membuka hasil/unduhan lewat window.open — jangan diblokir.
                // Iklan tetap aman: navigasi ke host non-layanan ditolak shouldOverrideUrlLoading.
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.setSupportMultipleWindows(true)
                settings.mediaPlaybackRequiresUserGesture = true
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(bridge, "FlowGenMotionBridge")
                val serviceHost = Uri.parse(servicePageUrl).host.orEmpty()
                webChromeClient = object : WebChromeClient() {
                    // window.open → arahkan ke WebView yang sama (hasil/unduhan ikut terproses).
                    override fun onCreateWindow(
                        view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?
                    ): Boolean {
                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                        transport.webView = view
                        resultMsg.sendToTarget()
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url.toString()
                        val host = request.url.host.orEmpty()
                        val base = serviceHost.removePrefix("www.")
                        // Layanan YouTube kini dua situs (SnapAny + cadangan y2-mate.sc).
                        val youtubeFamily = service == MotionUrlSource.Service.YOUTUBE &&
                            Regex("(^|\\.)(snapany\\.com|y2-mate\\.sc)$", RegexOption.IGNORE_CASE).containsMatchIn(host)
                        if (youtubeFamily || host == serviceHost || host == base || host.endsWith(".$base")) return false
                        // Link file video (CDN) → unduh native; domain lain (iklan) diblokir.
                        if (Regex("\\.mp4|video|cdn|download|/dl|tikcdn|snapcdn|fbcdn|token", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
                            if (tried.add(u)) startDownload(u, view.url.orEmpty(), allowAudioOnly && MotionUrlSource.looksLikeAudioLink(u))
                        } else {
                            if (showBrowser) status = "Halaman lain/iklan diblokir: $host"
                        }
                        return true
                    }
                }
                setDownloadListener { dl, _, _, _, _ ->
                    if (!dl.startsWith("blob:") && tried.add(dl)) startDownload(dl, webRef[0]?.url.orEmpty(), allowAudioOnly && MotionUrlSource.looksLikeAudioLink(dl))
                }
                webRef[0] = this
                loadUrl(servicePageUrl)
            }
    }
    val needsWeb = service != null && service != MotionUrlSource.Service.DIRECT

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
      Box(Modifier.fillMaxSize()) {
        // WebView konversi AV1 → H.264: harus menempel di layar agar video diputar; hampir transparan.
        webConv?.let { conv ->
            key(conv) {
                AndroidView(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(240.dp),
                    factory = { conv.webView.apply { (parent as? ViewGroup)?.removeView(this); alpha = 0.01f; isFocusable = false; setOnTouchListener { _, _ -> true } } },
                    onRelease = { v -> runCatching { v.destroy() } }
                )
            }
        }
        if (!showBrowser) {
            // ===== Mode di balik layar: halaman layanan TIDAK pernah terlihat, hanya proses loading. =====
            Box(Modifier.fillMaxSize()) {
                if (needsWeb) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx -> webFactory(ctx).apply { alpha = 0f; isFocusable = false; setOnTouchListener { _, _ -> true } } }
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(Color(0xF20E0E12)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.padding(24.dp).fillMaxWidth()
                            .background(Color(0xFF1A1A20), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("MENGAMBIL VIDEO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when (service) {
                                MotionUrlSource.Service.TIKTOK -> "TikTok"
                                MotionUrlSource.Service.FACEBOOK -> "Facebook"
                                MotionUrlSource.Service.YOUTUBE -> "YouTube"
                                else -> "Link video"
                            },
                            color = Color(0xFF8A8A94), fontSize = 9.sp
                        )
                        if (failed == null) {
                            if (progress >= 0f) {
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp), color = Color(0xFF39FF88))
                                Text("Mengunduh video… " + (progress * 100).toInt() + "%", color = Color(0xFF39FF88), fontSize = 9.sp)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp), color = Color(0xFF39FF88))
                                Text(
                                    when {
                                        downloading -> "Mengunduh video…"
                                        status.startsWith("Link dikirim") || status.startsWith("Menekan") || status.startsWith("Menunggu") -> "Memproses link…"
                                        else -> "Menyiapkan…"
                                    },
                                    color = Color(0xFF39FF88), fontSize = 9.sp
                                )
                            }
                        } else {
                            Text(failed ?: "", color = Color(0xFFFF7779), fontSize = 9.sp, textAlign = TextAlign.Center)
                        }
                        TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                            Text(if (failed != null) "TUTUP" else "BATAL", color = Color(0xFFFF3038), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
        Column(Modifier.fillMaxSize().background(Color(0xFF0E0E12))) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("UNDUH VIDEO GERAKAN • " + (service?.label ?: "—"), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(failed ?: status, color = if (failed != null) Color(0xFFFF7779) else Color(0xFF39FF88), fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                    Text(if (failed != null) "TUTUP" else "BATAL", color = Color(0xFFFF3038), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (progress >= 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Color(0xFF39FF88))
            else if (progress == -1f || (downloading && !finished)) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp), color = Color(0xFF39FF88))
            Text(
                target, color = Color(0xFF8A8A94), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
            )
            if (service != null && service != MotionUrlSource.Service.DIRECT) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx -> webFactory(ctx) }
                )
            } else {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        if (failed != null) "Unduhan gagal." else "Mengunduh langsung dari link…",
                        color = Color(0xFF8A8A94), fontSize = 10.sp
                    )
                }
            }
        }
        }
      }
    }
}

/**
 * Pemotong video gerakan: pratinjau + jendela potongan berpanjang TERKUNCI
 * tepat [maxLengthMs] (durasi generate, mis. 10 detik). Menggeser handle
 * awal/akhir atau badan jendela hanya memindahkan posisi — panjang tidak
 * pernah berubah, jadi potongan tidak bisa menyusut jadi 9 detik yang
 * ditolak Flow. Memanggil [onChange] (startMs, lengthMs).
 */
@Composable
fun MotionTrimPanel(
    uri: Uri?,
    maxLengthMs: Long,
    cut: FlowMotion.Prepared? = null,
    cutting: Boolean = false,
    cutProgress: Float = 0f,
    onCut: (() -> Unit)? = null,
    onChange: (Long, Long) -> Unit
) {
    if (uri == null) {
        Column(
            Modifier.fillMaxWidth().background(Color(0xFF1A1A20), RoundedCornerShape(8.dp)).padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("POTONG VIDEO GERAKAN", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier.fillMaxWidth().height(70.dp).background(Color.Black, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Pilih video gerakan untuk membuka pratinjau dan pemotong.",
                    color = Color(0xFF8A8A94), fontSize = 8.sp, textAlign = TextAlign.Center
                )
            }
        }
        return
    }
    // key(uri): VideoView & status dibuat ulang setiap kali video diganti.
    key(uri) { MotionTrimEditor(uri, maxLengthMs, cut, cutting, cutProgress, onCut, onChange) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MotionTrimEditor(
    uri: Uri,
    maxLengthMs: Long,
    cut: FlowMotion.Prepared?,
    cutting: Boolean,
    cutProgress: Float,
    onCut: (() -> Unit)?,
    onChange: (Long, Long) -> Unit
) {
    val context = LocalContext.current
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var thumb by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    var start by remember(uri) { mutableFloatStateOf(0f) }
    var end by remember(uri) { mutableFloatStateOf(0f) }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var codecWarn by remember(uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(uri) {
        val mime = withContext(Dispatchers.IO) { MotionUrlSource.videoMime(context, uri) }
        if (mime.isNotBlank() && !MotionUrlSource.isCompatibleMime(mime)) {
            codecWarn = "Format video " + MotionUrlSource.codecLabel(mime) + " tidak didukung (tidak bisa diputar & ditolak Google Flow). Pilih video MP4 H.264."
        }
    }
    LaunchedEffect(uri) {
        val info = withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    var d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (d <= 0L) d = runCatching {
                        val ex = MediaExtractor()
                        try {
                            ex.setDataSource(context, uri, null)
                            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                                .filter { it.containsKey(MediaFormat.KEY_DURATION) }
                                .maxOfOrNull { it.getLong(MediaFormat.KEY_DURATION) / 1000L } ?: 0L
                        } finally { ex.release() }
                    }.getOrDefault(0L)
                    check(d > 0L) { "durasi video tidak terbaca" }
                    d to runCatching { r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
                } finally { r.release() }
            }
        }
        info.onSuccess { (d, bmp: Bitmap?) ->
            durationMs = d
            thumb = bmp?.asImageBitmap()
            val w = FlowMotion.trimWindow(d, maxLengthMs, 0L)
            if (w != null) {
                start = w.startMs.toFloat(); end = w.endMs.toFloat()
                onChange(w.startMs, w.lengthMs)
            } else {
                // Sumber lebih pendek dari jendela: tampilkan utuh + peringatan,
                // onChange melaporkan durasi asli agar generate menolak dengan jelas.
                start = 0f; end = d.toFloat()
                onChange(0L, d)
            }
        }.onFailure { error = "Video tidak dapat dibaca: " + (it.message ?: "") }
    }
    // Durasi generate berubah → jendela dikunci ulang ke panjang baru.
    LaunchedEffect(maxLengthMs, durationMs) {
        if (durationMs <= 0L) return@LaunchedEffect
        val w = FlowMotion.trimWindow(durationMs, maxLengthMs, start.toLong())
        if (w != null) {
            if (w.startMs.toFloat() != start || w.endMs.toFloat() != end) {
                start = w.startMs.toFloat(); end = w.endMs.toFloat()
                onChange(w.startMs, w.lengthMs)
            }
        } else {
            start = 0f; end = durationMs.toFloat()
            onChange(0L, durationMs)
        }
    }
    // Pratinjau berhenti di akhir potongan.
    LaunchedEffect(playing) {
        while (playing) {
            val v = videoView ?: break
            val pos = runCatching { v.currentPosition.toLong() }.getOrDefault(0L)
            if (pos >= end.toLong() || !v.isPlaying) { runCatching { v.pause() }; playing = false; break }
            delay(80)
        }
    }

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1A20), RoundedCornerShape(8.dp)).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("POTONG VIDEO GERAKAN", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        codecWarn?.let { Text(it, color = Color(0xFFFF7779), fontSize = 8.sp) }
        val err = error
        if (err != null) {
            Text(err, color = Color(0xFFFF7779), fontSize = 8.sp)
        } else if (durationMs <= 0L) {
            Text("Membaca video…", color = Color(0xFF8A8A94), fontSize = 8.sp)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = Color(0xFF39FF88))
        } else {
        Box(Modifier.fillMaxWidth().height(170.dp).background(Color.Black, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        // Jangan tampilkan dialog sistem "Can't play this video"; tampilkan pesan sendiri.
                        setOnErrorListener { _, _, _ ->
                            playing = false
                            if (codecWarn == null) codecWarn = "Pratinjau tidak bisa diputar di HP ini — format video tidak didukung. Pilih video MP4 H.264."
                            true
                        }
                        setVideoURI(uri); setOnPreparedListener { mp -> mp.setVolume(1f, 1f); seekTo(0) }; videoView = this
                    }
                },
                update = { v -> if (videoView !== v) videoView = v }
            )
            if (!playing) thumb?.let {
                Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().background(Color.Black))
            }
        }
        RangeSlider(
            value = start..end,
            onValueChange = { r ->
                // Jendela terkunci tepat maxLengthMs: geseran apa pun hanya
                // memindahkan posisi, panjang tidak pernah berubah.
                val w = FlowMotion.dragTrimWindow(
                    durationMs, maxLengthMs, start.toLong(),
                    r.start.toDouble(), r.endInclusive.toDouble()
                )
                if (w != null) { start = w.startMs.toFloat(); end = w.endMs.toFloat() }
                if (playing) { runCatching { videoView?.pause() }; playing = false }
                thumb = null
            },
            onValueChangeFinished = {
                onChange(start.toLong(), (end - start).toLong())
                runCatching { videoView?.seekTo(start.toInt()) }
            },
            valueRange = 0f..durationMs.toFloat(),
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(thumbColor = Color(0xFFFF3038), activeTrackColor = Color(0xFFFF3038))
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Mulai " + fmtSec(start.toLong()) + " • Selesai " + fmtSec(end.toLong()) + " • " + "%.1f".format((end - start) / 1000f) + " dtk (terkunci " + (maxLengthMs / 1000) + " dtk) • total " + fmtSec(durationMs),
                color = Color(0xFF8A8A94), fontSize = 8.sp, modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = {
                    val v = videoView ?: return@TextButton
                    if (playing) { runCatching { v.pause() }; playing = false }
                    else { runCatching { v.seekTo(start.toInt()); v.start() }; playing = true; thumb = null }
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)
            ) { Text(if (playing) "JEDA" else "PUTAR POTONGAN", color = Color(0xFF39FF88), fontSize = 8.sp, fontWeight = FontWeight.Bold) }
        }
        if (durationMs < maxLengthMs) {
            Text(
                "Video sumber hanya " + "%.1f".format(durationMs / 1000f) + " detik — Motion Control butuh potongan tepat " +
                    (maxLengthMs / 1000) + " detik. Pilih video minimal " + (maxLengthMs / 1000) + " detik.",
                color = Color(0xFFFF7779), fontSize = 8.sp
            )
        }
        if (onCut != null) {
            // Potongan yang sudah dibuat masih sesuai rentang slider?
            val curStart = start.toLong()
            val curLen = (end - start).toLong()
            val valid = cut != null && cut.source == uri &&
                kotlin.math.abs(cut.requestedStartMs - curStart) < 50L && kotlin.math.abs(cut.requestedLengthMs - curLen) < 50L
            androidx.compose.material3.Button(
                onClick = { if (playing) { runCatching { videoView?.pause() }; playing = false }; onCut() },
                enabled = !cutting && durationMs >= maxLengthMs,
                modifier = Modifier.fillMaxWidth().height(30.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (valid) Color(0xFF26322B) else Color(0xFFFF3038),
                    disabledContainerColor = Color(0xFF3A2A2C)
                ),
                shape = RoundedCornerShape(7.dp)
            ) {
                Text(
                    when {
                        cutting -> "MEMOTONG VIDEO… " + (cutProgress.coerceIn(0f, 1f) * 100).toInt() + "%"
                        valid -> "POTONG ULANG"
                        else -> "POTONG VIDEO " + fmtSec(curStart) + " – " + fmtSec(curStart + curLen)
                    },
                    color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold
                )
            }
            if (cutting) {
                LinearProgressIndicator(
                    progress = { cutProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp), color = Color(0xFF39FF88)
                )
            }
            if (valid && cut != null && !cutting) MotionCutResult(cut)
        }
        }
    }
}

/** Hasil potongan: file yang BENAR-BENAR dikirim ke Google Flow (+ audio asli potongan yang sama). */
@Composable
private fun MotionCutResult(cut: FlowMotion.Prepared) {
    var player by remember(cut.videoUri) { mutableStateOf<VideoView?>(null) }
    var playing by remember(cut.videoUri) { mutableStateOf(false) }
    val audio = remember(cut.audioPath) { arrayOfNulls<android.media.MediaPlayer>(1) }
    DisposableEffect(cut.videoUri) {
        onDispose {
            runCatching { audio[0]?.release() }
            audio[0] = null
            runCatching { player?.stopPlayback() }
        }
    }
    fun stop() {
        runCatching { player?.pause() }
        runCatching { audio[0]?.pause() }
        playing = false
    }
    val lenMs = if (cut.durationMs > 0L) cut.durationMs else cut.requestedLengthMs
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF14231A), RoundedCornerShape(7.dp)).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "✓ DIKIRIM KE GOOGLE FLOW: " + fmtSec(cut.actualStartMs) + " – " + fmtSec(cut.actualStartMs + lenMs) +
                " • " + "%.1f".format(lenMs / 1000f) + " dtk" + (if (cut.audioPath.isNotBlank()) " • audio ikut" else ""),
            color = Color(0xFF39FF88), fontSize = 8.sp, fontWeight = FontWeight.Bold
        )
        if (!cut.exact) Text("Potongan tepat gagal di HP ini — dimulai dari keyframe terdekat.", color = Color(0xFFFFB454), fontSize = 8.sp)
        Box(Modifier.fillMaxWidth().height(130.dp).background(Color.Black, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    VideoView(ctx).apply {
                        setOnErrorListener { _, _, _ -> playing = false; true }
                        setOnCompletionListener { runCatching { audio[0]?.pause() }; playing = false }
                        setVideoURI(cut.videoUri)
                        setOnPreparedListener { mp -> mp.setVolume(0f, 0f); seekTo(1) }
                        player = this
                    }
                },
                update = { v -> if (player !== v) player = v }
            )
        }
        TextButton(
            onClick = {
                val v = player ?: return@TextButton
                if (playing) { stop(); return@TextButton }
                runCatching { v.seekTo(0); v.start() }
                if (cut.audioPath.isNotBlank()) runCatching {
                    val mp = audio[0] ?: android.media.MediaPlayer().also { m ->
                        m.setDataSource(cut.audioPath)
                        m.prepare()
                        audio[0] = m
                    }
                    mp.seekTo(0)
                    mp.start()
                }
                playing = true
            },
            modifier = Modifier.align(Alignment.End).height(24.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
        ) { Text(if (playing) "JEDA" else "PUTAR HASIL POTONGAN", color = Color(0xFF39FF88), fontSize = 8.sp, fontWeight = FontWeight.Bold) }
    }
}

/** Jembatan JS → file untuk video blob: (dipakai bila layanan membuat video di halaman).
 *  Hanya skrip blob milik sendiri yang tahu [token]; iframe/iklan tanpa token ditolak. */
class MotionBlobBridge(
    private val dir: File,
    private val token: String,
    private val onEvent: (Int, File?, String) -> Unit,
) {
    companion object {
        const val BEGIN = 0; const val DONE = 1; const val FAIL = 2
        private const val MAX_BYTES = 400L * 1024 * 1024
    }
    private var out: FileOutputStream? = null
    private var file: File? = null
    private var expected = -1L
    private var written = 0L
    private var failed = false

    private fun abort(msg: String) {
        runCatching { out?.close() }; out = null
        file?.delete(); file = null
        if (!failed) { failed = true; onEvent(FAIL, null, msg) }
    }

    @JavascriptInterface
    @Synchronized
    fun begin(t: String, type: String, size: Long) {
        if (t != token) return
        if (size !in 1..MAX_BYTES) { abort("Video dari halaman terlalu besar (> 400 MB)."); return }
        runCatching { out?.close() }
        val f = File(dir, "src-" + System.currentTimeMillis() + ".mp4")
        file = f; expected = size; written = 0; failed = false
        out = runCatching { FileOutputStream(f) }.getOrElse { abort("Tidak dapat menulis file unduhan."); return }
        onEvent(BEGIN, null, "Menyalin video dari halaman (" + (size / 1024 / 1024) + " MB)…")
    }

    @JavascriptInterface
    @Synchronized
    fun chunk(t: String, b64: String) {
        if (t != token || failed) return
        val stream = out ?: return
        if (b64.length > 1024 * 1024) { abort("Data dari halaman tidak valid."); return }
        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrElse { abort("Data dari halaman rusak."); return }
        written += bytes.size
        if (written > MAX_BYTES || (expected > 0 && written > expected)) { abort("Video dari halaman terlalu besar (> 400 MB)."); return }
        runCatching { stream.write(bytes) }.onFailure { abort("Gagal menulis file unduhan (penyimpanan penuh?).") }
    }

    @JavascriptInterface
    @Synchronized
    fun end(t: String) {
        if (t != token || failed) return
        runCatching { out?.close() }; out = null
        val f = file ?: return
        if (expected > 0 && written != expected) { f.delete(); onEvent(FAIL, null, "Unduhan dari halaman tidak lengkap — coba lagi."); return }
        if (MotionUrlSource.isVideoFile(f)) onEvent(DONE, f, "")
        else { f.delete(); onEvent(FAIL, null, "Data dari halaman bukan video — ketuk tombol unduh lain.") }
    }

    @JavascriptInterface
    @Synchronized
    fun fail(t: String, msg: String) {
        if (t != token) return
        abort("Gagal menyalin video: $msg")
    }
}
