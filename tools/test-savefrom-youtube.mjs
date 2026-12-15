// Representative offline DOMs, NOT a claim that a live SaveFrom download works.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/downloaders/savefrom-youtube.js', import.meta.url), 'utf8');
const source = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/MotionSource.kt', import.meta.url), 'utf8');
const target = 'https://www.youtube.com/watch?v=fixture';
function page(html, url = 'https://savefrom.co.id/youtube-downloader-app') {
  const dom = new JSDOM(html, { url, runScripts: 'outside-only' });
  const w = dom.window;
  w.HTMLElement.prototype.getBoundingClientRect = function () { return { width: 100, height: 30 }; };
  let time = 100000;
  w.Date.now = () => time;
  w.eval(helper);
  return {
    w, run(excluded = []) { time += 2000; return w.FlowgenSavefrom.run(target, excluded); },
    settled(excluded = []) { this.run(excluded); return this.run(excluded); },
  };
}
const link = (q, attrs = '') => `<a href="https://cdn.example.test/${q}.mp4" ${attrs}>Download MP4 ${q}p</a>`;

test('fills the form with native input events and submits only once', () => {
  const p = page('<form><input id="sf_url" name="sf_url"><button type="submit">Unduh</button></form>');
  let submits = 0, inputs = 0;
  p.w.document.querySelector('form').addEventListener('submit', e => { e.preventDefault(); submits++; });
  p.w.document.querySelector('input').addEventListener('input', () => inputs++);
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.w.document.querySelector('input').value, target);
  assert.equal(p.run(), 'SUBMITTED');
  p.run(); p.run();
  assert.equal(submits, 1);
  assert.equal(inputs, 1);
});

test('chooses numeric highest complete video, regardless of DOM order', () => {
  const p = page(`<div id="result">${link(720)}${link(2160)}${link(1080)}<a href="https://cdn.example.test/audio.mp3">MP3 320 kbps</a></div>`);
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('understands 4K, 8K, dimensions, frame rates and numeric quality attributes', () => {
  const p = page('<div id="result"><a href="https://cdn.example.test/4k.mp4">MP4 4K</a><a href="https://cdn.example.test/8k.mp4">MP4 8K</a></div>');
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/8k.mp4');
  assert.equal(p.w.FlowgenSavefrom.height('1920 × 1080 MP4'), 1080);
  assert.equal(p.w.FlowgenSavefrom.height('MP4 2160p60'), 2160);
  const numeric = page('<div id="result"><a data-quality="2160" href="https://cdn.example.test/high.mp4">Download</a><a data-resolution="1080" href="https://cdn.example.test/low.mp4">Download</a></div>');
  assert.equal(numeric.settled(), 'LINK|https://cdn.example.test/high.mp4');
});

test('does not choose audio-only, silent, premium or hidden results over a full video', () => {
  const p = page(`<div id="result">${link(1080)}<div hidden>${link(4320)}</div><div class="row"><span>2160p video only no audio</span><a href="https://cdn.example.test/silent.mp4">Download MP4</a></div><a href="https://cdn.example.test/premium.mp4">Premium 4320p MP4</a></div>`);
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/1080.mp4');
});

test('waits for asynchronous quality lists before choosing a low default', () => {
  const p = page(`<div id="result">${link(360)}</div>`);
  assert.match(p.run(), /^WAIT/);
  p.w.document.querySelector('#result').insertAdjacentHTML('beforeend', link(2160));
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.run(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('selects highest native option before returning the default download link', () => {
  const p = page('<div id="result"><select><option value="360">360p</option><option value="2160">2160p</option><option value="1080">1080p</option></select><a id="dl" href="https://cdn.example.test/360.mp4">Download MP4 360p</a></div>');
  const select = p.w.document.querySelector('select');
  select.addEventListener('change', () => {
    const a = p.w.document.querySelector('#dl');
    a.href = `https://cdn.example.test/${select.value}.mp4`;
    a.textContent = `Download MP4 ${select.value}p`;
  });
  assert.match(p.run(), /pilih kualitas tertinggi 2160p/);
  assert.equal(select.value, '2160');
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
  assert.match(p.run(['https://cdn.example.test/2160.mp4']), /pilih kualitas tertinggi 1080p/);
});

test('opens custom quality menu and chooses highest option, not the default', () => {
  const p = page('<div id="result"><button aria-haspopup="listbox">720p</button><div id="options" hidden><button role="option">1080p</button><button role="option">2160p</button></div><a id="dl" href="https://cdn.example.test/720.mp4">Download MP4 720p</a></div>');
  p.w.document.querySelector('[aria-haspopup]').onclick = () => { p.w.document.querySelector('#options').hidden = false; };
  for (const opt of p.w.document.querySelectorAll('[role="option"]')) opt.onclick = () => {
    const q = parseInt(opt.textContent);
    const a = p.w.document.querySelector('#dl');
    a.href = `https://cdn.example.test/${q}.mp4`;
    a.textContent = `Download MP4 ${q}p`;
    p.w.document.querySelector('#options').hidden = true;
  };
  assert.match(p.run(), /buka semua pilihan/);
  assert.match(p.run(), /pilih kualitas tertinggi 2160p/);
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('does not fall back to 720p while the 2160p render is pending', () => {
  const p = page(`<div id="result"><div class="row">MP4 2160p<button>Render</button></div>${link(720)}</div>`);
  let clicks = 0;
  p.w.document.querySelector('button').onclick = () => clicks++;
  assert.match(p.settled(), /CLICKED\|proses video 2160p/);
  assert.match(p.run(), /^WAIT/);
  assert.equal(clicks, 1);
  p.w.document.querySelector('#result').insertAdjacentHTML('beforeend', link(2160));
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('failed/unsupported link is excluded and next-best resolution is selected', () => {
  const p = page(`<div id="result">${link(720)}${link(2160)}${link(1080)}</div>`);
  assert.equal(p.settled(['https://cdn.example.test/2160.mp4']), 'LINK|https://cdn.example.test/1080.mp4');
});

test('supports blob results and never selects an install/ad/unsafe/source link', () => {
  const p = page(`<div id="result"><a href="blob:https://savefrom.co.id/fixture">MP4 2160p Download</a><div class="ads">${link(4320)}</div><a href="javascript:alert(1)">MP4 4320p Download</a><a href="${target}">MP4 4320p Download</a><a href="https://cdn.example.test/app.apk">Install MP4 4320p</a></div>`);
  assert.equal(p.settled(), 'BLOB|blob:https://savefrom.co.id/fixture');
});

test('region limits and verification stop clearly, without bypass attempts', () => {
  assert.match(page('<p>blocked.GB.text</p>', 'https://savefrom.co.id/blocked').run(), /^ERROR\|SaveFrom membatasi/);
  assert.match(page('<div class="g-recaptcha" data-sitekey="fixture"></div>').run(), /^ERROR\|SaveFrom meminta verifikasi manual/);
  assert.match(page('', 'https://unrelated.example/').run(), /^ERROR/);
});

test('all shared import callers route YouTube through the new adapter', () => {
  assert.match(source, /YOUTUBE\("YouTube.*SaveFrom.*https:\/\/savefrom\.co\.id\/youtube-downloader-app/);
  assert.match(source, /service == MotionUrlSource\.Service\.YOUTUBE\)\s*MotionUrlSource\.youtubeAutomationJs/);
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

test('audio tab in a shared results container does not hide valid video links', () => {
  const p = page(`<div class="link-box"><a href="https://cdn.example.test/sound.mp3">MP3 320 kbps</a>${link(1080)}${link(2160)}</div>`);
  assert.equal(p.settled(), 'LINK|https://cdn.example.test/2160.mp4');
});

test('generic render button uses selected highest option rather than first row text', () => {
  const p = page(`<div id="result"><div class="row"><select><option value="360">360p</option><option value="2160">2160p</option></select><button>Render</button></div>${link(720)}</div>`);
  let quality = '';
  p.w.document.querySelector('button').onclick = () => { quality = p.w.document.querySelector('select').value; };
  assert.match(p.run(), /pilih kualitas tertinggi 2160p/);
  assert.match(p.settled(), /CLICKED\|proses video 2160p/);
  assert.equal(quality, '2160');
});

test('invisible captcha configuration is not mistaken for an interactive challenge', () => {
  const p = page('<form><input type="url"><button type="submit" class="g-recaptcha" data-size="invisible" data-sitekey="fixture">Unduh</button></form>');
  p.w.document.querySelector('form').onsubmit = e => e.preventDefault();
  assert.match(p.run(), /^WAIT/);
  assert.equal(p.run(), 'SUBMITTED');
});
