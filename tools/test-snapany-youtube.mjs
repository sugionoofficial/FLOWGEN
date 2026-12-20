// Representative offline DOMs for the snapany.com adapter, NOT a claim that the live site works.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/downloaders/snapany-youtube.js', import.meta.url), 'utf8');
const source = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/MotionSource.kt', import.meta.url), 'utf8');
const target = 'https://www.youtube.com/watch?v=fixture';

function page(html, url = 'https://snapany.com/youtube-video-downloader') {
  const dom = new JSDOM(html, { url, runScripts: 'outside-only' });
  const w = dom.window;
  w.HTMLElement.prototype.getBoundingClientRect = function () { return { width: 100, height: 30 }; };
  w.FlowGenMotionBridge = {};
  let time = 100000;
  w.Date.now = () => time;
  w.eval(helper);
  return {
    w,
    run(excluded = []) { time += 2000; return w.FlowgenSnapany.run(target, excluded); },
    settled(excluded = []) { this.run(excluded); return this.run(excluded); },
    advance(ms) { time += ms; },
  };
}

const link = (tag, label) => `<a href="https://cdn.example.test/${tag}.mp4">Download ${label}</a>`;
const form = () =>
  '<form><input id="url" name="youtube_link" placeholder="Paste a YouTube link here..">' +
  '<button type="submit">Download</button></form>';

test('fills the link and parses only once', () => {
  let submits = 0, inputs = 0;
  const p = page(form());
  p.w.document.querySelector('form').addEventListener('submit', e => { e.preventDefault(); submits++; });
  p.w.document.querySelector('input').addEventListener('input', () => inputs++);
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.w.document.querySelector('input').value, target);
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…');
  p.run(); p.run(); p.run();
  assert.equal(submits, 1);
  assert.equal(inputs, 1);
});

test('picks the highest resolution tier (up to 8K) and never the MP3 row', () => {
  const p = page(
    `<div id="result">${link('1080', '1080P')}${link('4k', '4K')}${link('8k', '8K')}` +
    `<a href="https://cdn.example.test/audio.mp3">MP3 320 kbps</a></div>`
  );
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/8k.mp4');
});

test('quality() maps 4K/8K labels and ignores bitrate words', () => {
  const q = (t) => page('').w.FlowgenSnapany.quality(t);
  assert.equal(q('8K'), 4320);
  assert.equal(q('MP4 4K'), 2160);
  assert.equal(q('1080P'), 1080);
  assert.equal(q('MP4 2160p60'), 2160);
  assert.equal(q('mp3 320 kbps'), 0);
});

test('only-audio results fail explicitly', () => {
  const p = page('<div id="result"><a href="https://cdn.example.test/audio.mp3">MP3 320 kbps</a></div>');
  assert.match(p.run(), /^WAIT/);
  p.w.__flowgenSnapany.startedAt = 0;
  assert.match(p.run(), /^ERROR\|SnapAny hanya menawarkan audio/);
});

test('original audio track wins quality ties; audio-only track rows are skipped', () => {
  const p = page(
    `<div id="result">${link('en', '1080P English')}${link('id', '1080P Indonesian')}${link('720', '720P')}` +
    `<a href="https://cdn.example.test/audio-en.mp3">Audio English</a></div>`
  );
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/en.mp4');
});

test('blob download results are supported', () => {
  const p = page('<div id="result"><a href="blob:https://snapany.com/fixture">Download 2160P</a></div>');
  assert.equal(p.settled(), 'BLOB|blob:https://snapany.com/fixture');
});

test('excluded, installer, desktop-app, nav and source links are never selected', () => {
  const p = page(
    `<div id="result">${link('2160', '2160P')}${link('1080', '1080P')}` +
    `<a href="https://files.feeprint.com/snapany/desktop/SnapAny-1.1.6-installer.exe">Download for Windows</a>` +
    `<a href="https://snapany.com/youtube-video-downloader">Download video</a>` +
    `<a href="https://cdn.example.test/app.apk">Install 4320P Download</a>` +
    `<a href="javascript:alert(1)">Download 4320P</a><a href="${target}">Download 4320P</a></div>`
  );
  assert.equal(p.settled(['https://cdn.example.test/2160.mp4']), 'LINK|https://cdn.example.test/1080.mp4');
});

test('waits while the resolution list is still growing before choosing', () => {
  const p = page(form() + '<div class="result"></div>');
  p.run();
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…');
  const box = p.w.document.querySelector('.result');
  box.insertAdjacentHTML('beforeend', link('720', '720P'));
  assert.match(p.run(), /^WAIT\|Memindai pilihan resolusi/);
  box.insertAdjacentHTML('beforeend', link('2160', '2160P'));
  assert.match(p.run(), /^WAIT\|Memindai pilihan resolusi/);
  assert.match(p.run(), /^LINK\|https:\/\/cdn\.example\.test\/2160\.mp4/);
});

test('download button without href clicks once, then the final link is used', () => {
  let clicks = 0;
  const p = page(form() + '<div class="result" hidden></div>');
  p.run();
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…');
  const box = p.w.document.querySelector('.result');
  box.hidden = false;
  box.insertAdjacentHTML('beforeend', '<button>Download</button>');
  box.querySelector('button').addEventListener('click', () => clicks++);
  assert.match(p.run(), /^WAIT\|Memindai pilihan resolusi/);
  assert.match(p.run(), /^CLICKED\|Mengambil MP4/);
  p.run();
  assert.equal(clicks, 1);
  box.insertAdjacentHTML('beforeend', link('1080', '1080P'));
  assert.match(p.run(), /^LINK\|https:\/\/cdn\.example\.test\/1080\.mp4/);
});

test('quality select near the download button is set to the highest option', () => {
  const p = page(form() + '<div class="result" hidden></div>');
  p.run();
  p.run();
  const box = p.w.document.querySelector('.result');
  box.hidden = false;
  box.insertAdjacentHTML('beforeend', '<select><option>360P</option><option>2160P</option></select><button>Download</button>');
  let quality = '';
  box.querySelector('select').addEventListener('change', e => { quality = e.target.value; });
  p.run();
  assert.match(p.run(), /^CLICKED/);
  assert.equal(quality, '2160P');
});

test('page error messages are surfaced instead of hanging', () => {
  const p = page('<div class="alert">Video ini private atau tidak tersedia</div>');
  assert.match(p.run(), /^WAIT/);
  p.w.__flowgenSnapany.startedAt = 0;
  assert.match(p.run(), /^ERROR\|SnapAny: Video ini private atau tidak tersedia/);
});

test('unknown pages are rejected without touching them', () => {
  assert.match(page('', 'https://unrelated.example/').run(), /^ERROR\|SnapAny: halaman tidak dikenal/);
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

test('parse is retried once after 20s with zero results, never twice', () => {
  let submits = 0;
  const p = page(form());
  p.w.document.querySelector('form').addEventListener('submit', e => { e.preventDefault(); submits++; });
  p.run();
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…');
  p.run();
  assert.match(p.run(), /^WAIT\|Menunggu hasil ekstraksi/);
  p.advance(21000);
  assert.match(p.run(), /^SUBMITTED\|Mengulang proses parse/);
  p.advance(21000);
  assert.match(p.run(), /^WAIT\|Menunggu hasil ekstraksi/);
  assert.equal(submits, 2);
});

test('desktop installer and extension links never act as the parse button', () => {
  const p = page(
    '<a href="https://files.feeprint.com/snapany/desktop/SnapAny-1.1.6-installer.exe">Download for Windows</a>' +
    '<a href="https://chromewebstore.google.com/detail/x">Add to Chrome</a>' +
    '<form><input type="url" placeholder="Paste a YouTube link here.."><button type="submit">Download</button></form>'
  );
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.run(), 'SUBMITTED|Tautan diterima. Mengekstrak resolusi…');
});

test('MotionSource routes YouTube to snapany.com with the crash-safe adapter', () => {
  assert.match(source, /YOUTUBE\("YouTube.*snapany\.com.*https:\/\/snapany\.com\/youtube-video-downloader"/);
  assert.match(source, /service == MotionUrlSource\.Service\.YOUTUBE\)\s*MotionUrlSource\.youtubeAutomationJs/);
  assert.match(source, /downloaders\/snapany-youtube\.js/);
  assert.match(source, /window\.FlowgenSnapany\.run/);
  assert.match(source, /fun normalizeTarget/);
  assert.match(source, /MotionUrlSource\.normalizeTarget\(MotionUrlSource\.extractUrl\(url\)\)/);
  // Wrapper try/catch wajib ada agar error JS tidak kembali senyap.
  assert.match(source, /catch \(e\) \{ return \(window\.FlowgenSnapany \? 'ERROR\|adapter: ' : 'WAIT\|menunggu adapter: '\) \+ e; \}/);
  // UA desktop dipakai untuk layanan YouTube.
  assert.match(source, /if \(service == MotionUrlSource\.Service\.YOUTUBE\) settings\.userAgentString = MotionUrlSource\.DESKTOP_UA/);
  assert.doesNotMatch(source, /FlowgenY2mate|FlowgenSavefrom/);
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
