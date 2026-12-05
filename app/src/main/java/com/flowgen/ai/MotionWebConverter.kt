package com.flowgen.ai

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Konversi video AV1/VP9 lewat WebView, untuk HP yang TIDAK punya decoder AV1
 * di MediaCodec. Chromium (WebView) punya decoder AV1 perangkat lunak (dav1d):
 * video diputar (tanpa suara) → digambar ke canvas → direkam MediaRecorder
 * (H.264, MP4/WebM) → hasilnya ditulis ke [outFile].
 *
 * [onDone] (file rekaman, mime kontainer) atau [onFail] (pesan) — dipanggil di main thread.
 * [webView] harus ditempel ke layar (boleh transparan) agar pemutaran berjalan.
 */
@SuppressLint("SetJavaScriptEnabled")
class MotionWebConverter(
    context: Context,
    private val src: File,
    private val outFile: File,
    private val onProgress: (Float) -> Unit,
    private val onDone: (File, String) -> Unit,
    private val onFail: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var ended = false
    @Volatile private var lastActivity = System.currentTimeMillis()
    private var out: FileOutputStream? = null
    private val raf = RandomAccessFile(src, "r")
    val webView: WebView = WebView(context)

    private inner class Bridge {
        @JavascriptInterface fun size(): Long = src.length()

        @JavascriptInterface fun read(offset: Long, len: Int): String {
            lastActivity = System.currentTimeMillis()
            return runCatching {
                synchronized(raf) {
                    val n = minOf(len.toLong(), src.length() - offset).toInt()
                    if (n <= 0) return@runCatching ""
                    val buf = ByteArray(n)
                    raf.seek(offset)
                    raf.readFully(buf)
                    Base64.encodeToString(buf, Base64.NO_WRAP)
                }
            }.getOrDefault("")
        }

        @JavascriptInterface fun write(b64: String) {
            if (ended) return
            lastActivity = System.currentTimeMillis()
            runCatching {
                val o = out ?: FileOutputStream(outFile).also { out = it }
                o.write(Base64.decode(b64, Base64.NO_WRAP))
            }.onFailure { fail("gagal menulis hasil: " + it.message) }
        }

        @JavascriptInterface fun progress(p: Double) {
            lastActivity = System.currentTimeMillis()
            if (!ended) main.post { onProgress(p.toFloat().coerceIn(0f, 0.97f)) }
        }

        @JavascriptInterface fun done(mime: String) {
            if (ended) return
            ended = true
            runCatching { out?.flush(); out?.close() }
            cleanup()
            if (!outFile.exists() || outFile.length() < 1024) { main.post { onFail("rekaman kosong") }; return }
            main.post { onDone(outFile, mime) }
        }

        @JavascriptInterface fun fail(msg: String) = this@MotionWebConverter.fail(msg)
    }

    private fun fail(msg: String) {
        if (ended) return
        ended = true
        runCatching { out?.close() }
        outFile.delete()
        cleanup()
        main.post { onFail(msg) }
    }

    private fun cleanup() {
        runCatching { raf.close() }
        main.post { runCatching { webView.stopLoading(); webView.loadUrl("about:blank") } }
    }

    fun start() {
        webView.apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(Bridge(), "FlowGenConv")
            loadDataWithBaseURL("https://flowgen-convert.local/", PAGE, "text/html", "utf-8", null)
        }
        // Pengawas: tidak ada aktivitas 25 dtk → gagal.
        val watchdog = object : Runnable {
            override fun run() {
                if (ended) return
                if (System.currentTimeMillis() - lastActivity > 25_000L) fail("konversi WebView macet")
                else main.postDelayed(this, 2_000L)
            }
        }
        main.postDelayed(watchdog, 2_000L)
    }

    /** Batalkan (mis. dialog ditutup). */
    fun cancel() {
        if (ended) return
        ended = true
        runCatching { out?.close() }
        outFile.delete()
        runCatching { raf.close() }
        runCatching { webView.stopLoading(); webView.destroy() }
    }

    fun destroy() { runCatching { webView.destroy() } }

    companion object {
        private val PAGE = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="margin:0;background:#000"><video id="v" playsinline style="width:100%;height:100%"></video>
<script>
(async function () {
  const B = window.FlowGenConv;
  const fail = m => { try { B.fail(String(m)); } catch (e) {} };
  try {
    // 1. Muat file dari aplikasi (potongan base64) → Blob.
    const size = B.size();
    const parts = [];
    for (let off = 0; off < size; ) {
      const b64 = B.read(off, 524288);
      if (!b64) break;
      const bin = atob(b64);
      const u = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) u[i] = bin.charCodeAt(i);
      parts.push(u);
      off += u.length;
    }
    const v = document.getElementById('v');
    v.muted = false; v.volume = 0;
    v.src = URL.createObjectURL(new Blob(parts, {type: 'video/mp4'}));
    await new Promise((res, rej) => {
      v.onloadedmetadata = res;
      v.onerror = () => rej('WebView tidak bisa membuka video (kode ' + (v.error ? v.error.code : '?') + ')');
      setTimeout(() => rej('WebView tidak bisa membaca video'), 20000);
    });
    const w = (v.videoWidth || 0) & ~1, h = (v.videoHeight || 0) & ~1;
    if (!w || !h) throw 'WebView tidak bisa mendekode video ini';
    // 2. Format rekaman: utamakan MP4/H.264.
    const types = ['video/mp4;codecs=avc1.42E01F', 'video/mp4;codecs=avc1', 'video/mp4', 'video/webm;codecs=h264', 'video/webm;codecs=avc1', 'video/webm;codecs=vp8', 'video/webm'];
    const mime = window.MediaRecorder ? types.find(t => MediaRecorder.isTypeSupported(t)) : null;
    if (!mime) throw 'perekam video WebView tidak tersedia';
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    const g = c.getContext('2d');
    const cs = c.captureStream(30);
    const rec = new MediaRecorder(cs, {mimeType: mime, videoBitsPerSecond: Math.min(8000000, Math.max(2500000, w * h * 5))});
    let chain = Promise.resolve();
    rec.ondataavailable = e => {
      if (!e.data || !e.data.size) return;
      const d = e.data;
      chain = chain.then(() => new Promise(r => {
        const fr = new FileReader();
        fr.onload = () => { try { B.write(String(fr.result).split(',')[1] || ''); } catch (x) {} r(); };
        fr.onerror = () => r();
        fr.readAsDataURL(d);
      }));
    };
    rec.onstop = () => { chain.then(() => B.done(rec.mimeType || mime)); };
    rec.onerror = ev => fail('perekam gagal: ' + ((ev && ev.error && ev.error.name) || '?'));
    // 3. Gambar setiap frame ke canvas.
    const draw = () => { try { g.drawImage(v, 0, 0, w, h); } catch (e) {} };
    let lastCb = 0;
    if (v.requestVideoFrameCallback) {
      const cb = () => { lastCb = Date.now(); draw(); if (!v.ended) v.requestVideoFrameCallback(cb); };
      v.requestVideoFrameCallback(cb);
    }
    const timer = setInterval(() => {
      if (!v.requestVideoFrameCallback || Date.now() - lastCb > 300) draw();
      if (v.duration > 0) B.progress(v.currentTime / v.duration);
    }, 33);
    // Pemutaran macet → gagal.
    let lastT = -1, stuckSince = Date.now();
    const guard = setInterval(() => {
      if (v.ended) return;
      if (v.currentTime !== lastT) { lastT = v.currentTime; stuckSince = Date.now(); }
      else if (Date.now() - stuckSince > 15000) { clearInterval(guard); clearInterval(timer); try { rec.stop(); } catch (e) {} fail('pemutaran video macet di WebView'); }
    }, 1000);
    v.onended = () => {
      draw();
      clearInterval(guard);
      setTimeout(() => { clearInterval(timer); try { rec.stop(); } catch (e) { fail(e); } }, 250);
    };
    draw();
    rec.start(1000);
    await v.play();
  } catch (e) {
    fail(e && e.message ? e.message : e);
  }
})();
</script></body></html>
"""
    }
}
