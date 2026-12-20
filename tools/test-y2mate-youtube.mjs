// Representative offline DOMs for the y2-mate.sc adapter, NOT a claim that the live site works.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/downloaders/y2mate-youtube.js', import.meta.url), 'utf8');
const source = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/MotionSource.kt', import.meta.url), 'utf8');
const target = 'https://www.youtube.com/watch?v=fixture';

function page(html, url = 'https://y2-mate.sc/') {
  const dom = new JSDOM(html, { url, runScripts: 'outside-only' });
  const w = dom.window;
  w.HTMLElement.prototype.getBoundingClientRect = function () { return { width: 100, height: 30 }; };
  w.FlowGenMotionBridge = {};
  let time = 100000;
  w.Date.now = () => time;
  w.eval(helper);
  return {
    w,
    run(excluded = []) { time += 2000; return w.FlowgenY2mate.run(target, excluded); },
    settled(excluded = []) { this.run(excluded); return this.run(excluded); },
    advance(ms) { time += ms; },
  };
}

const link = (q, attrs = '') => `<a href="https://cdn.example.test/${q}.mp4" ${attrs}>Download MP4 ${q}p</a>`;
const form = (extra = '') =>
  `<form><input id="url" name="video_url" placeholder="Paste your YouTube link">${extra}` +
  `<button type="button">MP3</button><button type="button">MP4</button><button type="submit">Convert</button></form>`;

test('fills the link field, selects MP4 (site default is MP3) and converts only once', () => {
  let submits = 0, mp4 = 0, mp3 = 0;
  const p = page(form());
  p.w.document.querySelector('form').addEventListener('submit', e => { e.preventDefault(); submits++; });
  p.w.document.querySelectorAll('button').forEach(b => {
    if (b.textContent === 'MP4') b.addEventListener('click', () => mp4++);
    if (b.textContent === 'MP3') b.addEventListener('click', () => mp3++);
  });
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.w.document.querySelector('input').value, target);
  assert.match(p.run(), /^CLICKED\|Memilih format MP4/);
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengonversi…');
  p.run(); p.run();
  assert.equal(submits, 1);
  assert.equal(mp4, 1);
  assert.equal(mp3, 0);
});

test('chooses the highest-quality MP4 and never an MP3 row', () => {
  const p = page(`<div id="result">${link(720)}${link(2160)}${link(1080)}<a href="https://cdn.example.test/audio.mp3">MP3 320 kbps</a></div>`);
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('when only MP3 is offered the failure is explicit', () => {
  const p = page('<div id="result"><a href="https://cdn.example.test/audio.mp3">MP3 320 kbps</a></div>');
  assert.match(p.run(), /^WAIT/);
  p.w.__flowgenY2mate.startedAt = 0;
  assert.match(p.run(), /^ERROR\|Y2Mate hanya menawarkan MP3/);
});

test('blob download results are supported', () => {
  const p = page('<div id="result"><a href="blob:https://y2-mate.sc/fixture">MP4 2160p Download</a></div>');
  assert.equal(p.settled(), 'BLOB|blob:https://y2-mate.sc/fixture');
});

test('excluded, ad, installer and source links are never selected', () => {
  const p = page(
    `<div id="result">${link(2160)}${link(1080)}<a href="https://cdn.example.test/app.apk">Install MP4 4320p Download</a>` +
    `<a href="javascript:alert(1)">MP4 4320p Download</a><a href="${target}">MP4 4320p Download</a></div>`
  );
  assert.equal(p.settled(['https://cdn.example.test/2160.mp4']), 'LINK|https://cdn.example.test/1080.mp4');
});

test('download button without href clicks once, then the final link is used', () => {
  let clicks = 0;
  const p = page(form() + '<div class="result" hidden></div>');
  p.run(); p.run();
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengonversi…');
  const box = p.w.document.querySelector('.result');
  box.hidden = false;
  box.insertAdjacentHTML('beforeend', '<button>Download</button>');
  box.querySelector('button').addEventListener('click', () => clicks++);
  assert.match(p.run(), /^CLICKED\|Mengambil MP4/);
  p.run();
  assert.equal(clicks, 1);
  box.insertAdjacentHTML('beforeend', link(1080));
  assert.match(p.run(), /^LINK\|https:\/\/cdn\.example\.test\/1080\.mp4/);
});

test('quality select near the download button is set to the highest option', () => {
  const p = page(form() + '<div class="result" hidden></div>');
  p.run(); p.run(); p.run();
  const box = p.w.document.querySelector('.result');
  box.hidden = false;
  box.insertAdjacentHTML('beforeend', '<select><option>360</option><option>2160</option></select><button>Download</button>');
  let quality = '';
  box.querySelector('select').addEventListener('change', e => { quality = e.target.value; });
  assert.match(p.run(), /^CLICKED/);
  assert.equal(quality, '2160');
});

test('page error messages are surfaced instead of hanging', () => {
  const p = page('<div class="alert">Video ini tidak tersedia</div>');
  assert.match(p.run(), /^WAIT/);
  p.w.__flowgenY2mate.startedAt = 0;
  assert.match(p.run(), /^ERROR\|Y2Mate: Video ini tidak tersedia/);
});

test('unknown pages are rejected without touching them', () => {
  assert.match(page('', 'https://unrelated.example/').run(), /^ERROR\|Y2Mate: halaman tidak dikenal/);
});

test('cookie/consent banner is dismissed exactly once', () => {
  let accepts = 0;
  const p = page('<div class="cookie"><button>Accept</button></div>' + form());
  p.w.document.querySelector('.cookie button').addEventListener('click', () => accepts++);
  assert.match(p.run(), /^CLICKED\|Menutup banner persetujuan/);
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.w.document.querySelector('input').value, target);
  assert.equal(accepts, 1);
});

test('convert is retried once after 20s with zero results, never twice', () => {
  let submits = 0;
  const p = page(form());
  p.w.document.querySelector('form').addEventListener('submit', e => { e.preventDefault(); submits++; });
  p.run(); p.run();
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengonversi…');
  p.advance(21000);
  assert.match(p.run(), /^SUBMITTED\|Mengulang proses konversi/);
  p.advance(21000);
  assert.match(p.run(), /^WAIT/);
  assert.equal(submits, 2);
});

test('ad-blocked submit still settles through the visible form state', () => {
  // Form terisi tapi tombol Convert hilang (iklan menelan DOM) → jangan crash, tetap WAIT.
  const p = page('<form><input type="url" placeholder="Paste your YouTube link"></form>');
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.w.document.querySelector('input').value, target);
  assert.match(p.run(), /^WAIT\|Menunggu tombol Convert/);
});

test('quality() understands p-suffix, bare numbers and ignores bitrate words', () => {
  assert.equal(p_quality('MP4 2160p60'), 2160);
  assert.equal(p_quality('Download MP4 1080'), 1080);
  assert.equal(p_quality('mp3 320 kbps'), 0);
});

function p_quality(text) {
  return page('').w.FlowgenY2mate.quality(text);
}

test('MotionSource routes YouTube to y2-mate.sc with the crash-safe adapter', () => {
  assert.match(source, /YOUTUBE\("YouTube.*y2-mate\.sc.*https:\/\/y2-mate\.sc\/"/);
  assert.match(source, /service == MotionUrlSource\.Service\.YOUTUBE\)\s*MotionUrlSource\.youtubeAutomationJs/);
  assert.match(source, /downloaders\/y2mate-youtube\.js/);
  assert.match(source, /window\.FlowgenY2mate\.run/);
  assert.match(source, /fun normalizeTarget/);
  assert.match(source, /MotionUrlSource\.normalizeTarget\(MotionUrlSource\.extractUrl\(url\)\)/);
  // Wrapper try/catch wajib ada agar error JS tidak kembali senyap.
  assert.match(source, /catch \(e\) \{ return \(window\.FlowgenY2mate \? 'ERROR\|adapter: ' : 'WAIT\|menunggu adapter: '\) \+ e; \}/);
  assert.doesNotMatch(source, /FlowgenSavefrom/);
});

test('all shared import callers route YouTube through the adapter dialog', () => {
  for (const file of ['AudioToolScreen.kt', 'VideoToolScreen.kt', 'ClipToolScreen.kt']) {
    assert.match(readFileSync(new URL('../app/src/main/java/com/flowgen/ai/' + file, import.meta.url), 'utf8'), /VideoUrlImportRow\(/);
  }
  assert.match(readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowGenerateScreen.kt', import.meta.url), 'utf8'), /MotionUrlDownloadDialog\(/);
});

test('Facebook retains its existing 720p progressive preference', () => {
  const p = page('<table><tr><td>1080p MP4</td><td><a href="https://cdn.example.test/1080.mp4">Unduh</a></td></tr><tr><td>720p MP4</td><td><a href="https://cdn.example.test/720.mp4">Unduh</a></td></tr></table>', 'https://fdownloader.net/id1');
  p.w.__mgSubmitted = 100000;
  p.w.__mgBase = [];
  p.w.__mgBaseBtns = new Set();
  p.w.__mgBaseRows = new Set();
  const raw = source.split('fun automationJs(')[1].match(/return """([\s\S]*?)"""\.trimIndent\(\)/)[1];
  const script = raw.replace(/\$(exc|prog|want|q)\b/g, (_, name) => ({ exc: '[]', prog: 'true', want: 'false', q: JSON.stringify('https://fb.watch/fixture') })[name]);
  assert.equal(p.w.eval(script), 'LINK|https://cdn.example.test/720.mp4');
});
