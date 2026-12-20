// Adapter unduh YouTube via Y2Mate (https://y2-mate.sc/) untuk FLOWGEN.
// Dijalankan lewat evaluateJavascript pada halaman y2-mate.sc di WebView.
// Kontrak status (dibaca MotionUrlSource.youtubeAutomationJs):
//   LINK|<url>   BLOB|<url>   ERROR|<pesan>   SUBMITTED   CLICKED|<status>
//   WAIT|<status>   INFO|<status>   EXCLUDED|<url>
// Alur situs: tempel tautan → pilih format MP4 (default situs MP3!) → Convert → Download.
// Fixture offline: tools/test-y2mate-youtube.mjs (bukan klaim situs hidup bekerja).
(function (global) {
  'use strict';

  var HOST_RE = /(^|\.)y2-mate\.sc$/;
  var CHROME_RE = /(add-?on|bookmarklet|terms|privacy|contact|copyright|facebook|twitter|instagram)/i;
  var AD_RE = /\.apk\b|\.exe\b|\.dmg\b|\.msi\b|play\.google|apps?\.store|chrome\.google|extension/i;
  var CONVERT_RE = /convert|konversi|mulai|start|proses|cari|search/i;
  var DOWNLOAD_RE = /download|unduh|simpan|save/i;
  var ACTION_RE = /download|unduh|simpan|save|render/i;

  /** "MP4 1080p", "2160p60", "Download MP4 720" → 1080/2160/720; 0 bila tidak ada (bitrate "320 kbps" diabaikan). */
  function quality(text) {
    var m = /(\d{3,4})\s*p(?![a-z])/i.exec(text || '') || /(\d{3,4})(?!\s*k)/i.exec(text || '');
    return m ? parseInt(m[1], 10) : 0;
  }

  function compact(text) {
    return (text || '').replace(/\s+/g, ' ').trim();
  }

  /** Teks baris/baris hasil terdekat (tr, li, kartu, container hasil). */
  function rowText(el) {
    var row = el && el.closest
      ? el.closest('tr, li, .row, .item, #result, [id*=result], [class*=format], [class*=quality], [class*=option], [class*=download], [class*=result], .card')
      : null;
    var base = row ? row.textContent : (el && el.parentElement ? el.parentElement.textContent : '');
    return compact((el && el.textContent || '') + ' ' + (base || ''));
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

  function findExactMp4(scope) {
    var els = scope.querySelectorAll('button, label, [role="radio"], [role="tab"], .btn, a, input[type="radio"]');
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (!isVisible(el)) continue;
      if (el.tagName === 'INPUT') {
        if (/^mp4$/i.test(compact(el.value))) return el;
        continue;
      }
      if (/^mp4$/i.test(compact(el.textContent))) return el;
    }
    return null;
  }

  function findMp4(scope) {
    var forms = scope.querySelectorAll('form');
    for (var f = 0; f < forms.length; f++) {
      var hit = findExactMp4(forms[f]);
      if (hit) return hit;
    }
    return findExactMp4(scope);
  }

  function findConvert(scope) {
    var els = scope.querySelectorAll('button, input[type="submit"], [role="button"], a');
    var fallback = null;
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (!isVisible(el)) continue;
      var txt = compact(el.textContent || el.value || '');
      if (DOWNLOAD_RE.test(txt) || /^mp3$|^mp4$/i.test(txt)) continue;
      if (CONVERT_RE.test(txt)) return el;
      if (!fallback && ((el.tagName === 'BUTTON' && (el.type || 'submit') === 'submit') || el.type === 'submit')) fallback = el;
    }
    return fallback;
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

  /** Isi nilai + event native (situs React/Vue hanya melihat setter asli). */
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

  function run(target, excluded) {
    var host = (global.location.hostname || '').toLowerCase();
    if (!HOST_RE.test(host)) return 'ERROR|Y2Mate: halaman tidak dikenal (' + (host || 'kosong') + ')';
    if (typeof global.FlowGenMotionBridge === 'undefined') return 'WAIT|Menyiapkan jembatan unduhan…';

    var state = global.__flowgenY2mate || (global.__flowgenY2mate = { startedAt: Date.now(), excluded: {} });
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
      var ctx = rowText(a);
      if ((AD_RE.test(raw) || AD_RE.test(ctx)) && !/\.mp4/i.test(raw)) continue;
      var audio = /\bmp3\b|audio|musik|music/i.test(ctx);
      var video = /mp4|video/i.test(ctx) || /\.mp4/i.test(raw);
      if (audio && !video) { audioOnly = true; continue; }
      var q = quality(ctx + ' ' + raw);
      if (/^blob:/i.test(raw)) {
        if (!best || q >= best.q) best = { kind: 'BLOB', url: raw, q: q };
        continue;
      }
      if (!/^https?:/i.test(raw)) continue;
      var looksMedia = /\.mp4(\?|#|$)/i.test(raw);
      var mediaish = looksMedia || /download|unduh|\/dl\b|files?|storage|cdn|media|convert/i.test(raw);
      if (!mediaish) continue;
      var dlText = DOWNLOAD_RE.test(compact(a.textContent || ''));
      if (!looksMedia && !dlText) continue;
      var linkHost = (a.host || '').toLowerCase();
      var samePage = linkHost === host && !/\.mp4|download|\/dl\b/i.test(raw);
      if (samePage) continue;
      if (!best || q >= best.q) best = { kind: 'LINK', url: abs, q: q };
    }
    if (best) return best.kind + '|' + best.url;

    // 2) Pesan kesalahan halaman (setelah konversi, atau lewat 12 detik).
    if (state.submitted || Date.now() - state.startedAt > 12000) {
      var errs = document.querySelectorAll(
        '[role="alert"], .error, .alert, .alert-danger, .alert-warning, .notice, .message, .text-danger, .invalid-feedback, [class*=error], [class*=invalid]'
      );
      for (var e2 = 0; e2 < errs.length; e2++) {
        var et = compact(errs[e2].textContent || '');
        if (et.length < 3 || et.length > 200) continue;
        if (/(tidak valid|not valid|invalid|unavailable|not available|tidak tersedia|private|pribadi|gagal|failed|unsupported|tidak didukung|copyright|dihapus|removed|expired|kadaluarsa|region|wilayah|terbatas|restrict|melebihi|konversi gagal|conversion failed|tidak dapat|could not|cannot|tidak ditemukan|not found|coba lagi|try again)/i.test(et)) {
          return 'ERROR|Y2Mate: ' + et;
        }
      }
      if (audioOnly) return 'ERROR|Y2Mate hanya menawarkan MP3 untuk video ini. Unduhan video (MP4) tidak tersedia.';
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
        if (/\bmp3\b|audio|musik/i.test(ctx2) && !/mp4|video/i.test(ctx2)) continue;
        var q2 = quality(ctx2 + ' ' + txt);
        if (!pick || q2 > pq) { pick = el; pq = q2; }
      }
      if (pick) {
        var scope = (pick.closest && pick.closest('form, #result, [id*=result], [class*=result], [class*=download], tr, li, .card, .row')) || pick.parentElement;
        if (scope) pickBestSelect(scope);
        var err = click(pick);
        if (err) return 'ERROR|Tombol unduh tidak bisa diklik: ' + err;
        state.clickedEls.add(pick);
        return 'CLICKED|Mengambil MP4' + (pq > 0 ? ' ' + pq + 'p' : '') + '…';
      }
      // Konversi tampaknya tidak terkirim (pop-up menelan klik) → ulang sekali.
      if (!state.resubmitted && Date.now() - (state.submitted || 0) > 20000 &&
          !document.querySelector('[class*=result], #result, [class*=download], [class*=format]')) {
        var again = findConvert(document);
        if (again) {
          click(again);
          state.resubmitted = true;
          state.submitted = Date.now();
          return 'SUBMITTED|Mengulang proses konversi…';
        }
      }
      return 'WAIT|Menunggu hasil konversi…';
    }

    // 4) Formulir: tempel tautan → pilih format MP4 (default situs MP3) → Convert.
    var input = findInput();
    if (!input) return 'WAIT|Menunggu kolom tautan Y2Mate…';
    if (compact(input.value) !== target) {
      setNative(input, target);
      return 'WAIT|Menempel tautan video…';
    }
    if (!state.formatClicked) {
      var fmt = findMp4(document);
      state.formatClicked = true;
      if (fmt) {
        click(fmt);
        return 'CLICKED|Memilih format MP4…';
      }
    }
    var conv = findConvert(document);
    if (!conv) return 'WAIT|Menunggu tombol Convert…';
    var cerr = click(conv);
    if (cerr) return 'ERROR|Tombol Convert tidak bisa diklik: ' + cerr;
    state.submitted = Date.now();
    return 'SUBMITTED|Tautan diterima. Mengonversi…';
  }

  global.FlowgenY2mate = { run: run, quality: quality };
})(window);
