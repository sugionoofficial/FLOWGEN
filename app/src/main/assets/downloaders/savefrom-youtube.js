// SaveFrom adapter. Does not solve captchas, bypass region limits, or install apps.
// Kept separate from TikTok/Facebook automation so their policies stay unchanged.
(function () {
  const norm = value => String(value || '').replace(/\s+/g, ' ').trim().toLowerCase();
  const visible = el => {
    if (!el || el.hidden || el.disabled || el.getAttribute('aria-disabled') === 'true') return false;
    for (let p = el; p && p.nodeType === 1; p = p.parentElement) {
      const s = getComputedStyle(p);
      if (p.hidden || s.display === 'none' || s.visibility === 'hidden' || s.opacity === '0') return false;
    }
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };
  const content = el => {
    const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    const parts = [];
    while (walker.nextNode()) parts.push(walker.currentNode.nodeValue);
    return parts.join(' ');
  };
  const text = el => norm((el.innerText || content(el)) + ' ' +
    ['aria-label', 'title', 'data-quality', 'data-resolution'].map(a => { const v = el.getAttribute(a) || ''; return /^data-/.test(a) && /^\d{3,4}$/.test(v) ? v + 'p' : v; }).join(' '));
  const height = label => {
    const t = norm(label);
    const p = /(?:^|[^\d])(\d{3,4})\s*p(?:\d{2})?(?:\b|$)/.exec(t);
    if (p) return +p[1];
    const dimensions = /\b\d{3,5}\s*[x×]\s*(\d{3,4})\b/.exec(t);
    if (dimensions) return +dimensions[1];
    if (/\b8k\b/.test(t)) return 4320;
    if (/\b4k\b|ultra\s*hd|\buhd\b/.test(t)) return 2160;
    if (/\b2k\b|\bqhd\b/.test(t)) return 1440;
    if (/full\s*hd|\bfhd\b/.test(t)) return 1080;
    if (/\bhd\b/.test(t)) return 720;
    if (/\bsd\b/.test(t)) return 360;
    return 0;
  };
  const rejected = label => /\bmp3\b|\bm4a\b|\baac\b|\bopus\b|\bkbps\b|audio\s*only|hanya\s*audio|tanpa\s*(?:suara|audio)|no\s*(?:audio|sound)|without\s*audio|video\s*only|tanpa\s*watermark.*apk|premium|install|instal|extension|ekstensi|aplikasi|google\s*play|app\s*store|telegram/.test(norm(label));
  const validUrl = raw => {
    try { const u = new URL(raw, location.href); return /^(https?:|blob:)$/.test(u.protocol) ? u.href : ''; }
    catch (_) { return ''; }
  };
  const action = el => /download|unduh|simpan|save|convert|konversi|render|process|proses/.test(text(el));
  const qualityLabel = el => {
    const row = el.closest('tr, li, .row, .download-item, [data-quality], [data-resolution]');
    return text(el) + (row && row !== el ? ' ' + text(row) : '');
  };
  function run(target, excluded = []) {
    if (!/(^|\.)savefrom\.co\.id$/i.test(location.hostname)) return 'ERROR|Halaman bukan layanan SaveFrom yang dipilih.';
    const page = norm(document.body && (document.body.innerText || document.body.textContent));
    if (/^\/blocked(?:\/|$)/.test(location.pathname) || /blocked\.gb\.|not available in your country|tidak tersedia di (?:negara|wilayah)|access denied/.test(page)) {
      return 'ERROR|SaveFrom membatasi akses dari jaringan/wilayah ini. Coba jaringan lain atau unggah file dari galeri.';
    }
    if (Array.from(document.querySelectorAll('iframe[src*="bframe"], iframe[title="reCAPTCHA"], iframe[title*="challenge"], .g-recaptcha:not([data-size="invisible"]), .h-captcha:not([data-size="invisible"]), .captcha[data-sitekey]')).some(visible)) {
      return 'ERROR|SaveFrom meminta verifikasi manual. Unduh melalui browser Anda lalu pilih file dari galeri.';
    }
    const state = window.__fgSavefrom = window.__fgSavefrom || {};
    if (state.target !== target) {
      Object.keys(state).forEach(k => delete state[k]);
      state.target = target;
      state.clicked = new WeakSet();
      state.qualities = new Set();
    }
    const resultSelector = '#sf_result, #result, #results, #downloadlinks, .download-result, .result-box, .download-links, .list-result, .media-result, .link-box';
    const results = Array.from(document.querySelectorAll(resultSelector)).filter(visible);
    const scopes = results.length ? results : state.submitted ? [document] : [];
    const candidates = [];
    const seen = new Set();
    for (const scope of scopes) {
      for (const el of scope.querySelectorAll('a[href], a[data-href], a[data-url], button[data-url], button[data-href], button, [role="button"]')) {
        if (seen.has(el) || !visible(el) || el.closest('nav, header, footer, .ad, .ads, [class*="advert"], [id*="advert"]')) continue;
        seen.add(el);
        const label = qualityLabel(el);
        if (rejected(label)) continue;
        const q = height(label);
        const raw = el.getAttribute('data-url') || el.getAttribute('data-href') || el.getAttribute('href') || '';
        if (/^(?:javascript|data|file|intent):/i.test(raw)) continue;
        const url = raw && !/^#/.test(raw) ? validUrl(raw) : '';
        if (raw && !/^#/.test(raw) && !url) continue;
        const credible = (q > 0 && action(el)) || el.hasAttribute('download') || /\bmp4\b|\bwebm\b|download|unduh/.test(label) || /googlevideo|\.mp4(?:\?|$)|\/download|\/dl\b/i.test(url);
        if (!credible || (!q && !results.length) || (url && excluded.includes(url))) continue;
        if (url && (/^(?:www\.|m\.)?(?:youtube\.com|youtu\.be)$/i.test(new URL(url).hostname) || url === location.href || /(?:chrome|play)\.google\.com|\.apk(?:\?|$)|youtube-downloader-app\/?$/i.test(url))) continue;
        if (!url && (!action(el) || state.clicked.has(el))) continue;
        candidates.push({ el, url, q, label });
      }
    }
    if (state.renderAt && Date.now() - state.renderAt < 60000 && !candidates.some(c => c.url && c.q >= (state.renderQuality || 0))) {
      return 'WAIT|SaveFrom sedang menyiapkan video resolusi tertinggi';
    }
    // Open a quality chooser BEFORE accepting a default 360p/720p download link.
    const native = scopes.flatMap(s => Array.from(s.querySelectorAll('select'))).find(s => visible(s) && Array.from(s.options).some(o => height(o.textContent)));
    if (native) {
      const options = Array.from(native.options).filter(o => !o.disabled && height(o.textContent) && !rejected(o.textContent))
        .sort((a, b) => height(b.textContent) - height(a.textContent));
      const best = options.find(o => !state.qualities.has(o.value));
      if (best && native.value !== best.value) {
        const current = native.selectedOptions[0];
        // Only fall back after the currently selected quality was actually tried.
        if (!current || height(best.textContent) > height(current.textContent) || state.selectedValue === native.value) {
          native.value = best.value;
          state.selectedValue = best.value;
          state.selectionAt = Date.now();
          native.dispatchEvent(new Event('input', { bubbles: true }));
          native.dispatchEvent(new Event('change', { bubbles: true }));
          return 'CLICKED|pilih kualitas tertinggi ' + norm(best.textContent);
        }
      }
      if (state.selectionAt && Date.now() - state.selectionAt < 1500) return 'WAIT|memuat kualitas terpilih';
      const selected = native.selectedOptions[0];
      if (selected) {
        // A generic Download/Render button uses the select's value, not the
        // first quality mentioned by its containing row's textContent.
        for (const candidate of candidates) {
          if (!height(text(candidate.el)) && action(candidate.el)) candidate.q = height(selected.textContent);
        }
      }
    }
    if (!state.openedChooser) {
      const chooser = scopes.flatMap(s => Array.from(s.querySelectorAll('[aria-haspopup], [aria-expanded="false"], .quality-selector, .quality-dropdown, .drop-btn')))
        .find(el => visible(el) && !rejected(text(el)));
      if (chooser) {
        state.openedChooser = true;
        state.selectionAt = Date.now();
        chooser.click();
        return 'CLICKED|buka semua pilihan resolusi';
      }
    }
    const customOptions = scopes.flatMap(s => Array.from(s.querySelectorAll('[role="option"], [role="menuitem"], .quality-dropdown li, .quality-list li')))
      .filter(el => visible(el) && height(text(el)) && !rejected(text(el)))
      .sort((a, b) => height(text(b)) - height(text(a)));
    const custom = customOptions.find(el => !state.qualities.has('custom:' + height(text(el))));
    if (!native && custom && (!state.customQuality || height(text(custom)) > state.customQuality || state.qualities.has('custom:' + state.customQuality))) {
      state.customQuality = height(text(custom));
      state.selectionAt = Date.now();
      custom.click();
      return 'CLICKED|pilih kualitas tertinggi ' + state.customQuality + 'p';
    }
    if (state.selectionAt && Date.now() - state.selectionAt < 1500) return 'WAIT|memuat semua pilihan resolusi';
    // Rank numerically, not by DOM order or a 720p/1080p hard-coded preference.
    candidates.sort((a, b) => b.q - a.q || Number(!!b.url) - Number(!!a.url));
    if (candidates.length) {
      const best = candidates[0];
      // Allow AJAX quality lists to settle instead of taking the first low-res row.
      const signature = candidates.map(c => c.q + ':' + c.url + ':' + c.label).join('|');
      if (state.signature !== signature) {
        state.signature = signature;
        state.stableAt = Date.now();
        return 'WAIT|memeriksa resolusi video tertinggi';
      }
      if (Date.now() - state.stableAt < 1500) return 'WAIT|menunggu daftar resolusi lengkap';
      if (native) { state.qualities.add(native.value); state.selectedValue = native.value; }
      if (state.customQuality) state.qualities.add('custom:' + state.customQuality);
      if (best.url) return (best.url.startsWith('blob:') ? 'BLOB|' : 'LINK|') + best.url;
      state.clicked.add(best.el);
      state.renderAt = Date.now();
      state.renderQuality = best.q;
      best.el.click();
      return 'CLICKED|proses video ' + (best.q ? best.q + 'p' : 'resolusi tertinggi');
    }
    if (state.renderAt && Date.now() - state.renderAt < 60000) return 'WAIT|SaveFrom sedang menyiapkan video';
    if (state.submitted) {
      const error = Array.from(document.querySelectorAll('[role="alert"], .error, .alert-danger')).filter(visible)
        .map(text).find(t => /gagal|error|private|pribadi|not found|tidak ditemukan|unavailable|invalid/.test(t));
      if (error) return 'ERROR|' + error.slice(0, 220);
      return 'WAIT|menunggu hasil SaveFrom';
    }
    const inputs = Array.from(document.querySelectorAll('input[type="url"], input[type="text"], input:not([type]), textarea')).filter(el => visible(el) && !el.readOnly);
    const input = inputs.find(el => /sf_url|youtube|link|url|paste|tempel/.test(norm([el.id, el.name, el.placeholder].join(' ')))) || inputs[0];
    if (!input) return 'WAIT|menunggu kolom URL SaveFrom';
    if (input.value !== target) {
      const proto = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      Object.getOwnPropertyDescriptor(proto, 'value').set.call(input, target);
      input.dispatchEvent(new Event('input', { bubbles: true }));
      input.dispatchEvent(new Event('change', { bubbles: true }));
      return 'WAIT|URL YouTube sudah diisi';
    }
    const form = input.closest('form');
    const submit = Array.from((form || document).querySelectorAll('button, input[type="submit"], [role="button"]'))
      .find(el => visible(el) && !rejected(text(el)) && !/paste|tempel|hapus|clear/.test(text(el)) && (el.type === 'submit' || action(el)));
    if (!submit && !form) return 'WAIT|menunggu tombol proses SaveFrom';
    state.submitted = Date.now();
    if (submit) submit.click();
    else form.requestSubmit ? form.requestSubmit() : form.submit();
    return 'SUBMITTED';
  }
  window.FlowgenSavefrom = { run, height };
})();
