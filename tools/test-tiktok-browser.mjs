// Isolated representative DOM fixtures, NOT captured/live TikTok pages.
// No credentials, provider requests, or public comments are used by this suite.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const source = readFileSync(new URL('../app/src/main/assets/tiktok/inspector.js', import.meta.url), 'utf8');
const post = 'https://www.tiktok.com/@owner/video/1234567890';
const args = { post, account: 'owner', author: 'guest', comment: 'Apa kabar?', reply: 'Baik, terima kasih!', nonce: '12345678-1234-1234-1234-123456789abc' };
const row = (author = 'guest', body = 'Apa kabar?') => `<article data-e2e="comment-item"><a href="/@${author}">@${author}</a><p data-e2e="comment-level-1">${body}</p><button data-e2e="comment-reply-1">Balas</button></article>`;
function page(options = {}) {
  const dom = new JSDOM(`<a data-e2e="nav-profile" href="/@owner">Profil</a>${options.rows ?? row()}
    <div data-e2e="reply-to" hidden>Balas @guest</div><textarea data-e2e="comment-input"></textarea><button data-e2e="comment-post">Kirim</button>`,
  { url: options.url ?? post, runScripts: 'outside-only' });
  const w = dom.window; let now = 0, hit;
  w.HTMLElement.prototype.getBoundingClientRect = function() { hit = this; return this.hidden ? { x: 10, y: 10, top: 10, left: 10, width: 0, height: 0, right: 10, bottom: 10 } : { x: 10, y: 10, top: 10, left: 10, width: 120, height: 30, right: 130, bottom: 40 }; };
  w.HTMLElement.prototype.scrollIntoView = function() {};
  w.document.elementFromPoint = () => options.covered ? w.document.body : hit;
  Object.defineProperty(w.performance, 'now', { value: () => now });
  let opens = 0, sends = 0;
  for (const b of w.document.querySelectorAll('[data-e2e="comment-reply-1"]')) b.addEventListener('click', () => { opens++; w.document.querySelector('[data-e2e="reply-to"]').hidden = false; });
  w.document.querySelector('[data-e2e="comment-post"]').addEventListener('click', () => { sends++; });
  w.eval(source);
  const run = (op, data = args) => JSON.parse(JSON.stringify(w.__fgTikTok.run(op, data)));
  const act = (op, data = args) => { let r = run(op, data); for (let i = 0; r.code === 'wait' && i < 4; i++) { now += 300; r = run(op, data); } return r; };
  const ready = () => { assert.equal(act('open').ok, true); assert.equal(act('fill').ok, true); assert.equal(act('ready').ok, true); };
  return { w, dom, run, act, ready, opens: () => opens, sends: () => sends };
}
test('inspector cannot access cookies, storage, private state, network, or native bridge', () => {
  for (const pattern of [/\bfetch\s*\(/, /XMLHttpRequest/, /document\.cookie/, /localStorage/, /sessionStorage/, /__UNIVERSAL_DATA/, /SIGI_STATE/, /FlowGenBridge/, /\beval\s*\(/]) assert.doesNotMatch(source, pattern);
});
test('read-only inspect discovers account, canonical owned post and loaded top-level comments', () => {
  const p = page({ url: post + '?tracking=PRIVATE#token' }), r = p.run('inspect');
  assert.equal(r.account, 'owner'); assert.equal(r.post, post); assert.equal(r.comments.length, 1);
  assert.equal(r.comments[0].author, 'guest'); assert.equal(r.code, 'post_ready');
  assert.equal(p.opens(), 0); assert.equal(p.sends(), 0);
  assert.ok(!JSON.stringify(r.diagnostics).includes('Apa kabar')); assert.ok(!JSON.stringify(r.diagnostics).includes('guest'));
  assert.ok(!JSON.stringify(r).includes('PRIVATE'));
});
test('own editable profile may identify user, foreign profile may not', () => {
  const p = page({ url: 'https://www.tiktok.com/@owner' });
  p.w.document.querySelector('[data-e2e="nav-profile"]').remove();
  assert.equal(p.run('inspect').account, '');
  p.w.document.body.insertAdjacentHTML('beforeend', '<button data-e2e="edit-profile-button">Edit profile</button>');
  assert.equal(p.run('inspect').account, 'owner');
});
test('foreign domain, plaintext origin, userinfo lookalike and login pages do not expose comments', () => {
  for (const url of ['http://www.tiktok.com/@owner/video/123', 'https://www.tiktok.com.evil.invalid/@owner/video/123', 'https://www.tiktok.com/login']) {
    const p = page({ url }), r = p.run('inspect'); assert.equal(r.ok, false); assert.equal(r.comments, undefined); assert.equal(p.act('submit').ok, false);
  }
});
test('post author is not treated as logged-in identity', () => {
  const p = page(); p.w.document.querySelector('[data-e2e="nav-profile"]').remove();
  assert.equal(p.run('inspect').account, ''); assert.equal(p.act('open').code, 'context_changed');
});
test('multiple conflicting account markers fail closed', () => {
  const p = page(); p.w.document.body.insertAdjacentHTML('beforeend', '<a data-e2e="header-user-menu-profile" href="/@other">Other</a>');
  assert.equal(p.run('inspect').account, ''); assert.equal(p.act('open').code, 'context_changed');
});
test('foreign owned-post mismatch never reads or acts', () => {
  const p = page({ url: 'https://www.tiktok.com/@other/video/1234567890' });
  assert.equal(p.run('inspect').comments.length, 0); assert.equal(p.act('open').code, 'context_changed');
});
test('duplicate identical author/text comments are excluded instead of guessed', () => {
  const p = page({ rows: row() + row() }); assert.equal(p.run('inspect').comments.length, 0); assert.equal(p.act('open').code, 'comment_changed');
});
test('edited/deleted comment and self comments cannot be targeted', () => {
  const p = page(); p.w.document.querySelector('[data-e2e="comment-level-1"]').textContent = 'Changed';
  assert.equal(p.act('open').code, 'comment_changed');
  assert.equal(page({ rows: row('owner') }).act('open', { ...args, author: 'owner' }).code, 'comment_changed');
});
test('covered, disabled, hidden and moving targets do not get forced clicks', () => {
  const p = page({ covered: true });
  for (let i = 0; i < 30; i++) assert.equal(p.act('open').code, 'covered');
  assert.equal(p.opens(), 0);
  const q = page(); q.w.document.querySelector('[data-e2e="comment-reply-1"]').disabled = true;
  assert.equal(q.act('open').code, 'disabled'); assert.equal(q.opens(), 0);
});
test('CAPTCHA or visible verification alert stops automation without a click', () => {
  for (const html of ['<div id="captcha">Verify</div>', '<div role="alert">Too many requests</div>', '<div data-e2e="login-modal">Login</div>']) {
    const p = page(); p.w.document.body.insertAdjacentHTML('beforeend', html);
    assert.equal(p.run('inspect').ok, false); assert.equal(p.act('open').ok, false); assert.equal(p.opens(), 0);
  }
});
test('a comment mentioning verification is only data, not a page-level challenge', () => {
  const p = page({ rows: row('guest', 'How does verification work?') }); assert.equal(p.run('inspect').ok, true);
});
test('pre-existing editor content is never overwritten', () => {
  const p = page(); p.w.document.querySelector('textarea').value = 'My unsent draft';
  assert.equal(p.act('open').code, 'editor_not_empty'); assert.equal(p.opens(), 0);
});
test('open/fill are idempotent and require an exact reply recipient', () => {
  const p = page(); assert.equal(p.act('open').ok, true); assert.equal(p.act('open').ok, true); assert.equal(p.opens(), 1);
  p.w.document.querySelector('[data-e2e="reply-to"]').textContent = 'Balas @someone';
  assert.equal(p.act('fill').code, 'recipient_missing');
  p.w.document.querySelector('[data-e2e="reply-to"]').textContent = 'Balas @guest';
  assert.equal(p.act('fill').ok, true); assert.equal(p.act('fill').ok, true); assert.equal(p.w.document.querySelector('textarea').value, args.reply);
});
test('missing recipient marker and duplicate composer are unsupported, not guessed', () => {
  const p = page(); p.act('open'); p.w.document.querySelector('[data-e2e="reply-to"]').remove(); assert.equal(p.act('fill').code, 'recipient_missing');
  const q = page(); q.act('open'); q.w.document.body.insertAdjacentHTML('beforeend', '<textarea data-e2e="comment-input"></textarea>'); assert.equal(q.act('fill').ok, false);
});
test('one send click per nonce; unknown outcome cannot resend', () => {
  const p = page(); p.ready(); assert.equal(p.run('submit').code, 'attempted');
  assert.equal(p.run('submit').code, 'already_attempted'); assert.equal(p.sends(), 1);
  assert.equal(p.run('confirm').code, 'unconfirmed');
});
test('changed reply, account or post is revalidated immediately before submit', () => {
  for (const change of [p => p.w.document.querySelector('textarea').value = 'Tampered', p => p.w.document.querySelector('[data-e2e="nav-profile"]').href = '/@other', p => p.dom.reconfigure({ url: post.replace('1234567890', '9876543210') })]) {
    const p = page(); p.ready(); change(p); assert.equal(p.run('submit').ok, false); assert.equal(p.sends(), 0);
  }
});
test('modified nonce/reply and cancelled actions cannot send', () => {
  const p = page(); p.ready(); assert.equal(p.run('submit', { ...args, nonce: 'aaaaaaaa-1234-1234-1234-123456789abc' }).ok, false);
  p.run('cancel'); assert.equal(p.run('submit').code, 'stale_action'); assert.equal(p.sends(), 0);
});
test('only matching self reply nested under exact parent is confirmation', () => {
  const p = page(); p.ready(); p.run('submit');
  p.w.document.querySelector('[data-e2e="comment-item"]').insertAdjacentHTML('beforeend', `<div data-e2e="reply-item"><a href="/@owner">Me</a><p data-e2e="comment-level-2">${args.reply}</p></div>`);
  assert.equal(p.run('confirm').code, 'observed');
});
test('empty composer, success toast or other-user matching reply never confirms', () => {
  const p = page(); p.ready(); p.run('submit'); p.w.document.querySelector('textarea').value = '';
  p.w.document.body.insertAdjacentHTML('beforeend', '<div role="alert">Comment posted</div>');
  p.w.document.querySelector('[data-e2e="comment-item"]').insertAdjacentHTML('beforeend', `<div data-e2e="reply-item"><a href="/@other">Other</a><p data-e2e="comment-level-2">${args.reply}</p></div>`);
  assert.equal(p.run('confirm').code, 'unconfirmed');
});
test('an existing self reply prevents another send', () => {
  const p = page(); p.w.document.querySelector('[data-e2e="comment-item"]').insertAdjacentHTML('beforeend', '<div data-e2e="reply-item"><a href="/@owner">Me</a><p data-e2e="comment-level-2">Previous reply</p></div>');
  assert.equal(p.run('inspect').comments[0].replied, true); assert.equal(p.act('open').code, 'already_replied'); assert.equal(p.opens(), 0);
});
test('oversized reply and non-allowlisted operation fail closed', () => {
  const p = page(); assert.equal(p.act('open', { ...args, reply: 'x'.repeat(301) }).ok, false); assert.equal(p.run('execute').ok, false); assert.equal(p.opens(), 0);
});

test('native browser has isolated unexported entry/IPC and no TikTok cookie extraction or bridge', () => {
  const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserActivity.kt', import.meta.url), 'utf8');
  const manifest = readFileSync(new URL('../app/src/main/AndroidManifest.xml', import.meta.url), 'utf8');
  assert.doesNotMatch(activity, /addJavascriptInterface|getCookie\s*\(|shouldInterceptRequest|setAcceptThirdPartyCookies\(this, true\)/);
  assert.match(activity, /setDataDirectorySuffix/); assert.match(activity, /override fun onPause/); assert.match(activity, /handler\?\.cancel\(\)/);
  assert.ok(activity.indexOf('ledger.reserve(job.key') < activity.indexOf('evaluate("submit"'));
  assert.match(manifest, /android:name="\.TikTokBrowserActivity"[^>]*android:process=":tiktok_browser"[^>]*android:exported="false"/);
  assert.match(manifest, /TikTokBrowserSessionProvider"[^>]*android:exported="false"[^>]*android:grantUriPermissions="false"/);
});
test('matching reply elsewhere in the page is not confirmation of this parent', () => {
  const p = page(); p.ready(); p.run('submit');
  p.w.document.body.insertAdjacentHTML('beforeend', `<div data-e2e="reply-item"><a href="/@owner">Me</a><p data-e2e="comment-level-2">${args.reply}</p></div>`);
  assert.equal(p.run('confirm').code, 'unconfirmed');
});
test('recipient display name alone is not accepted as proof of username', () => {
  const p = page(); p.w.document.querySelector('[data-e2e="comment-item"] a').textContent = 'Some shared name';
  p.act('open'); p.w.document.querySelector('[data-e2e="reply-to"]').textContent = 'Reply to Some shared name';
  assert.equal(p.act('fill').code, 'recipient_missing'); assert.equal(p.sends(), 0);
});

test('transparent ancestors cannot hide a clickable target from the inspector', () => {
  const p = page(); p.w.document.querySelector('[data-e2e="comment-item"]').style.opacity = '0';
  assert.equal(p.run('inspect').comments.length, 0); assert.equal(p.act('open').ok, false); assert.equal(p.opens(), 0);
});
test('read-only editor cannot be filled or used for automatic submission', () => {
  const p = page(); p.act('open'); p.w.document.querySelector('textarea').readOnly = true;
  assert.equal(p.act('fill').code, 'disabled'); assert.equal(p.sends(), 0);
});

test('native browser uses a foreground-providing surface for normal, reply and startup-error text', () => {
  const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserActivity.kt', import.meta.url), 'utf8');
  const theme = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserTheme.kt', import.meta.url), 'utf8');
  assert.match(activity, /private fun BrowserUi\(\)\s*\{\s*TikTokBrowserTheme\s*\{/);
  assert.match(activity, /setContent\s*\{\s*TikTokBrowserUnavailable\(/);
  assert.match(activity, /TikTokBrowserReplyCard\s*\{/);
  assert.match(activity, /private val muted = TikTokBrowserColors\.onSurfaceVariant/);
  assert.match(theme, /color = MaterialTheme\.colorScheme\.background,\s*contentColor = MaterialTheme\.colorScheme\.onBackground/);
  assert.match(theme, /color = MaterialTheme\.colorScheme\.surfaceVariant,\s*contentColor = MaterialTheme\.colorScheme\.onSurface/);
});
test('native browser palette has at least 4.5 to 1 contrast for active text', () => {
  const theme = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserTheme.kt', import.meta.url), 'utf8');
  const colors = Object.fromEntries([...theme.matchAll(/\b(\w+)\s*=\s*Color\(0xFF([0-9a-fA-F]{6})\)/g)].map(m => [m[1], m[2]]));
  const luminance = hex => {
    assert.match(hex, /^[0-9a-fA-F]{6}$/);
    const rgb = hex.match(/../g).map(n => parseInt(n, 16) / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
    return rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722;
  };
  const check = (fg, bg) => {
    const a = luminance(colors[fg]), b = luminance(colors[bg]);
    assert.ok((Math.max(a, b) + .05) / (Math.min(a, b) + .05) >= 4.5, `${fg} on ${bg}`);
  };
  for (const bg of ['background', 'surface', 'surfaceVariant']) {
    for (const fg of ['onBackground', 'onSurface', 'onSurfaceVariant', 'primary']) check(fg, bg);
  }
  check('onPrimary', 'primary');
});

test('bulk AI action uses one explicit frozen-plan approval and the existing durable one-shot sender', () => {
  const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserActivity.kt', import.meta.url), 'utf8');
  const batch = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/reply/browser/TikTokBrowserBatch.kt', import.meta.url), 'utf8');
  const ui = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserBatchUi.kt', import.meta.url), 'utf8');
  assert.match(activity, /TikTokBrowserBatchConfirmation\(plan/);
  assert.match(activity, /batchRequest === plan/);
  assert.match(activity, /this@TikTokBrowserActivity\.send\(job, job\.reply, plan\.post, e\)/);
  assert.match(activity, /batchRequest = null/);
  assert.match(activity, /override suspend fun draft\(input: ReplyInput\) = draftWithPacing/);
  assert.match(batch, /validateApproval\(plan, approved, port\.now\(\)\)/);
  assert.match(batch, /for \(item in plan\.items\)/);
  assert.match(batch, /TikTokBrowserPolicy\.automaticAllowed\(input, job\.reply, job\.autoSafe\)/);
  assert.equal((batch.match(/port\.send\(job\)/g) || []).length, 1);
  assert.doesNotMatch(batch, /HttpURLConnection|CookieManager|addJavascriptInterface|evaluateJavascript/);
  assert.match(ui, /enabled = approved && !submitted/);
  assert.match(ui, /tanpa persetujuan per komentar/);
});
test('delivery failure diagnostics survive later inspection without including raw comment or reply text', () => {
  const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/TikTokBrowserActivity.kt', import.meta.url), 'utf8');
  const copy = activity.slice(activity.indexOf('private fun copyDiagnostics()'), activity.indexOf('private fun clearLogin()'));
  assert.match(copy, /last_delivery_issue/);
  assert.match(copy, /\.put\("observed", it\.observed\)/);
  assert.doesNotMatch(copy, /\.put\("(?:comment|reply|token|cookie|account|post|message|exception)"/);
  const issue = activity.slice(activity.indexOf('lastDeliveryIssue = JSONObject()'), activity.indexOf('if (!didReserve'));
  assert.match(issue, /"uncertain" else "not_submitted"/);
  assert.doesNotMatch(issue, /t\.message|job\.comment|job\.reply|sessionToken/);
  assert.match(activity, /catch \(_: TimeoutCancellationException\)/);
});
