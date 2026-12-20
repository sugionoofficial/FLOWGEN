// Adapter unduh YouTube via SnapAny (https://snapany.com/youtube-video-downloader)
// untuk FLOWGEN. Dijalankan lewat evaluateJavascript pada halaman SnapAny di WebView.
// Kontrak status (dibaca MotionUrlSource.youtubeAutomationJs):
//   LINK|<url>   BLOB|<url>   ERROR|<pesan>   SUBMITTED   CLICKED|<status>
//   WAIT|<status>   INFO|<status>   EXCLUDED|<url>
// Alur situs: tempel tautan → tombol parse (Download/Extract) → daftar resolusi
// (360p…8K, MP4 + MP3) → klik Download pada resolusi tertinggi.
// Fixture offline: tools/test-snapany-youtube.mjs (bukan klaim situs hidup bekerja).
(function (global) {
  'use strict';

  var HOST_RE = /(^|\.)snapany\.com$/;
  var CHROME_RE = /(add-?on|bookmarklet|terms|privacy|contact|copyright|desktop-app|downloader-1|manual-install|article|chromewebstore|microsoftedge\.microsoft|facebook|twitter|instagram)/i;
  var AD_RE = /\.apk\b|\.exe\b|\.dmg\b|\.msi\b|play\.google|apps?\.store|chrome\.google|extension/i;
  var PARSE_RE = /extract|parse|mulai|start|convert|konversi|proses|cari|search|download|unduh|go\b/i;
  var ACTION_RE = /download|unduh|simpan|save|render/i;
  var DOWNLOAD_RE = /download|unduh|simpan|save/i;

  /** "1080P", "2160p60", "8K", "MP4 4K", "720" → px; 0 bila tidak ada (bitrate "320 kbps" = 0). */
  function quality(text) {
    var t = String(text || '');
    var m = /(\d{3,4})\s*p(?![a-z])/i.exec(t);
    if (m) return parseInt(m[1], 10);
    var k = /(\d)\s*k\b/i.exec(t);
    if (k) {
      var n = parseInt(k[1], 10);
      return ({ 2: 1080, 4: 2160, 8: 4320 })[n] || n * 540;
    }
    var b = /(\d{3,4})(?!\s*k)/i.exec(t);
    return b ? parseInt(b[1], 10) : 0;
  }

  function compact(text) {
    return (text || '').replace(/\s+/g, ' ').trim();
  }

  var ROW_SEL = 'tr, li, .row, .item, [class*=format], [class*=quality], [class*=option], [class*=download], [class*=resolution], .card';

  /** Teks elemen + baris terdekatnya (tanpa fallback container besar → konteks per-baris). */
  function rowText(el) {
    var row = el && el.closest ? el.closest(ROW_SEL) : null;
    return compact((el && el.textContent || '') + ' ' + (row ? row.textContent : ''));
  }

  function isVisible(el) {
    if (!el || el.hidden || el.disabled) return false;
    if (!el.getBoundingClientRect) return true;
    var r = el.getBoundingClientRect();
    return !(r.width === 0 && r.height === 0);
  }

  function click(el) {
    try { el.click(); return null; } catch (e) { return String(e); }
  }

  function findInput() {
    var all = document.querySelectorAll('input, textarea');
    var fallback = null;
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      var type = (el.type || '').toLowerCase();
      if (type === 'hidden' || type === 'submit' || type === 'button' || type === 'checkbox' || type === 'radio') continue;
      if (!isVisible(el)) continue;
      var hint = (el.id || '') + ' ' + (el.name || '') + ' ' + (el.placeholder || '') + ' ' + (el.className || '');
      if (/link|url|youtube|paste|tempel|cari|search|video/i.test(hint)) return el;
      if (!fallback) fallback = el;
    }
    return fallback;
  }

  /** Isi nilai + event native (situs React hanya melihat setter asli). */
  function setNative(el, value) {
    var proto = el.tagName === 'TEXTAREA' ? global.HTMLTextAreaElement : global.HTMLInputElement;
    var setter = proto && Object.getOwnPropertyDescriptor(proto.prototype, 'value');
    if (setter && setter.set) setter.set.call(el, value);
    else el.value = value;
    try {
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    } catch (e) {}
  }

  /** Tombol parse tahap pertama (bukan tombol unduh hasil & bukan toggle MP3/MP4). */
  function findParse(scope) {
    var els = scope.querySelectorAll('button, input[type="submit"], [role="button"], a');
    var fallback = null;
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (!isVisible(el)) continue;
      var raw = el.getAttribute ? (el.getAttribute('href') || '') : '';
      // Anchor navigasi nyata di luar form (unduhan desktop, toko ekstensi) bukan tombol parse.
      if (el.tagName === 'A' && /^(https?:|javascript:)/i.test(raw)) {
        if (!el.closest || !el.closest('form')) continue;
        if (AD_RE.test(raw) || CHROME_RE.test(raw)) continue;
      }
      var txt = compact(el.textContent || el.value || '');
      if (/^mp3$|^mp4$/i.test(txt)) continue;
      if (/windows|macos|installer|extension|desktop|chrome|edge/i.test(txt)) continue;
      if (PARSE_RE.test(txt)) return el;
      if (!fallback && ((el.tagName === 'BUTTON' && (el.type || 'submit') === 'submit') || el.type === 'submit')) fallback = el;
    }
    return fallback;
  }

  function pickBestSelect(scope) {
    var sels = scope.querySelectorAll('select');
    for (var s = 0; s < sels.length; s++) {
      var sel = sels[s], bestOpt = null, bq = -1;
      for (var o = 0; o < sel.options.length; o++) {
        var oq = quality(sel.options[o].textContent || '');
        if (oq > bq) { bq = oq; bestOpt = sel.options[o]; }
      }
      if (bestOpt && sel.value !== bestOpt.value) {
        sel.value = bestOpt.value;
        try { sel.dispatchEvent(new Event('change', { bubbles: true })); } catch (e) {}
      }
    }
  }

  /** Penanda video: label format atau tingkat resolusi ("1080P", "4K", "MP4"). */
  function looksVideo(ctx) {
    return /mp4|video/i.test(ctx) || /(\d{3,4})\s*p(?![a-z])/i.test(ctx) || /(\d)\s*k\b/i.test(ctx);
  }

  function isAudioCtx(ctx) {
    // Baris audio: berlabel MP3, atau menyebut audio/musik tanpa penanda video.
    return /\bmp3\b/i.test(ctx) || (/\baudio\b|musik|music/i.test(ctx) && !looksVideo(ctx));
  }

  /** Jumlah kandidat hasil (tautan media + tombol unduh) untuk deteksi daftar yang masih tumbuh. */
  function countCandidates(clicked) {
    var scope = document.querySelector('#result, [id*=result], [class*=result], [class*=download], [class*=resolution], [class*=format]') || document;
    var n = 0;
    var links = scope.querySelectorAll('a[href]');
    for (var i = 0; i < links.length; i++) {
      if (!isVisible(links[i]) || (clicked && clicked.has(links[i]))) continue;
      var raw = links[i].getAttribute('href') || '';
      if (/^blob:/i.test(raw) || /\.mp4(\?|#|$)/i.test(raw) || (DOWNLOAD_RE.test(compact(links[i].textContent || '')) && /download|unduh|\/dl\b|files?|storage|cdn|media|\.mp4/i.test(raw))) n++;
    }
    var btns = scope.querySelectorAll('button, input[type="submit"], [role="button"]');
    for (var j = 0; j < btns.length; j++) {
      if (!isVisible(btns[j]) || (clicked && clicked.has(btns[j]))) continue;
      if (ACTION_RE.test(compact(btns[j].textContent || btns[j].value || ''))) n++;
    }
    return n;
  }

  function run(target, excluded) {
    var host = (global.location.hostname || '').toLowerCase();
    if (!HOST_RE.test(host)) return 'ERROR|SnapAny: halaman tidak dikenal (' + (host || 'kosong') + ')';
    if (typeof global.FlowGenMotionBridge === 'undefined') return 'WAIT|Menyiapkan jembatan unduhan…';

    var state = global.__flowgenSnapany || (global.__flowgenSnapany = { startedAt: Date.now(), excluded: {} });
    state.excluded = state.excluded || {};
    for (var i = 0; i < (excluded || []).length; i++) state.excluded[excluded[i]] = true;

    // Banner persetujuan/cookie menutupi tombol di beberapa penerapan — tutup sekali.
    if (!state.consentClicked) {
      var cands = document.querySelectorAll('button, [role="button"], input[type="submit"], a');
      for (var c = 0; c < cands.length; c++) {
        var cb = cands[c];
        if (!isVisible(cb)) continue;
        var ct = compact(cb.textContent || cb.value || '');
        if (ct.length <= 40 && /^(setuju|accept|agree|allow|izinkan|got it|mengerti|ok|oke|continue|lanjut|terima)/i.test(ct)) {
          click(cb);
          state.consentClicked = true;
          return 'CLICKED|Menutup banner persetujuan…';
        }
      }
      state.consentClicked = true;
    }

    // Tahan satu giliran bila daftar hasil masih tumbuh (resolusi muncul bertahap).
    // Hanya setelah parse — sebelum itu jangan biarkan iklan yang berputar mengunci form.
    if (state.submitted) {
      var candCount = countCandidates(state.clickedEls);
      if (candCount > 0 && candCount !== state.candCount) {
        state.candCount = candCount;
        return 'WAIT|Memindai pilihan resolusi…';
      }
    }

    // 1) Hasil nyata (tautan file / blob) selalu didahulukan daripada aksi form.
    var best = null;
    var audioOnly = false;
    var links = document.querySelectorAll('a[href]');
    for (var k = 0; k < links.length; k++) {
      var a = links[k];
      var raw = a.getAttribute('href') || '';
      if (/^(javascript:|#|mailto:|tel:|about:)/i.test(raw)) continue;
      var abs = a.href || raw;
      if (state.excluded[abs] || abs === target) continue;
      if (CHROME_RE.test(raw)) continue;
      var own = compact(a.textContent || '');
      var ctx = rowText(a);
      if ((AD_RE.test(raw) || AD_RE.test(own)) && !/\.mp4/i.test(raw)) continue;
      if ((isAudioCtx(own) || isAudioCtx(ctx)) && !looksVideo(own)) { audioOnly = true; continue; }
      var q = quality(own) || quality(ctx) || quality(raw);
      if (/^blob:/i.test(raw)) {
        if (!best || q > best.q) best = { kind: 'BLOB', url: raw, q: q };
        continue;
      }
      if (!/^https?:/i.test(raw)) continue;
      var looksMedia = /\.mp4(\?|#|$)/i.test(raw);
      var mediaish = looksMedia || /download|unduh|\/dl\b|files?|storage|cdn|media/i.test(raw);
      if (!mediaish) continue;
      var dlText = DOWNLOAD_RE.test(own);
      if (!looksMedia && !dlText) continue;
      var linkHost = (a.host || '').toLowerCase();
      // Tautan satu host tanpa akhiran file / endpoint unduh = halaman situs, bukan hasil.
      var samePage = linkHost === host && !/\.mp4\b/i.test(raw) && !/(^|\/)(download|dl)(\/|\.|\?|$)/i.test(raw);
      if (samePage) continue;
      if (!best || q > best.q) best = { kind: 'LINK', url: abs, q: q };
    }
    if (best) return best.kind + '|' + best.url;

    // 2) Pesan kesalahan halaman (setelah parse, atau lewat 12 detik).
    if (state.submitted || Date.now() - state.startedAt > 12000) {
      var errs = document.querySelectorAll(
        '[role="alert"], .error, .alert, .alert-danger, .alert-warning, .notice, .message, .text-danger, .invalid-feedback, [class*=error], [class*=invalid]'
      );
      for (var e2 = 0; e2 < errs.length; e2++) {
        var et = compact(errs[e2].textContent || '');
        if (et.length < 3 || et.length > 200) continue;
        if (/(private|pribadi|unavailable|not available|tidak tersedia|invalid|not valid|tidak valid|not found|tidak ditemukan|removed|dihapus|copyright|members-only|paywall|paywalled|age-restricted|region|wilayah|terbatas|restrict|limit|melebihi|failed|gagal|unsupported|tidak didukung|could not|cannot|tidak dapat|expired|kadaluarsa|try again|coba lagi|sign in|masuk)/i.test(et)) {
          return 'ERROR|SnapAny: ' + et;
        }
      }
      if (audioOnly) return 'ERROR|SnapAny hanya menawarkan audio (MP3) untuk video ini. Unduhan video (MP4) tidak tersedia.';
    }

    // 3) Tombol unduh hasil (tanpa href nyata) — klik sekali, unduhan lanjut native.
    if (state.submitted) {
      state.clickedEls = state.clickedEls || new global.WeakSet();
      var buttons = document.querySelectorAll('button, input[type="submit"], [role="button"], a');
      var pick = null;
      var pq = -1;
      for (var b = 0; b < buttons.length; b++) {
        var el = buttons[b];
        if (state.clickedEls.has(el)) continue;
        var raw2 = el.getAttribute ? (el.getAttribute('href') || '') : '';
        if (/^https?:|^blob:/i.test(raw2)) continue;
        var txt = compact(el.textContent || el.value || '');
        if (!ACTION_RE.test(txt)) continue;
        if (!isVisible(el)) continue;
        var ctx2 = rowText(el);
        if (isAudioCtx(ctx2) && !looksVideo(ctx2)) continue;
        var q2 = quality(ctx2 + ' ' + txt);
        if (!pick || q2 > pq) { pick = el; pq = q2; }
      }
      if (pick) {
        var scope = (pick.closest && pick.closest('form, #result, [id*=result], [class*=result], [class*=download], [class*=resolution], tr, li, .card, .row')) || pick.parentElement;
        if (scope) pickBestSelect(scope);
        var err = click(pick);
        if (err) return 'ERROR|Tombol unduh tidak bisa diklik: ' + err;
        state.clickedEls.add(pick);
        return 'CLICKED|Mengambil MP4' + (pq > 0 ? ' ' + pq + 'p' : '') + '…';
      }
      // Parse tampaknya tidak terkirim (pop-up menelan klik) → ulang sekali.
      if (!state.resubmitted && Date.now() - (state.submitted || 0) > 20000 && countCandidates(state.clickedEls) === 0) {
        var again = findParse(document);
        if (again) {
          click(again);
          state.clickedEls = state.clickedEls || new global.WeakSet();
          state.clickedEls.add(again);
          state.resubmitted = true;
          state.submitted = Date.now();
          return 'SUBMITTED|Mengulang proses parse…';
        }
      }
      return 'WAIT|Menunggu hasil ekstraksi…';
    }

    // 4) Formulir: tempel tautan → tombol parse.
    var input = findInput();
    if (!input) return 'WAIT|Menunggu kolom tautan SnapAny…';
    if (compact(input.value) !== target) {
      setNative(input, target);
      return 'WAIT|Menempel tautan video…';
    }
    var conv = findParse(document);
    if (!conv) return 'WAIT|Menunggu tombol Download…';
    var cerr = click(conv);
    if (cerr) return 'ERROR|Tombol Download tidak bisa diklik: ' + cerr;
    state.clickedEls = state.clickedEls || new global.WeakSet();
    state.clickedEls.add(conv);
    state.submitted = Date.now();
    return 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…';
  }

  global.FlowgenSnapany = { run: run, quality: quality };
})(window);
