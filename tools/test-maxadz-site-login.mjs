// Offline regression for the embedded MaxAdz login; no network or real credentials.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const kotlin = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/account/MaxAdzSiteLoginDialog.kt', import.meta.url), 'utf8');
const admin = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/account/AdminMaxAdzSection.kt', import.meta.url), 'utf8');
const embedded = (name) => {
  const match = kotlin.match(new RegExp(`private val ${name} = """([\\s\\S]*?)"""`));
  assert.ok(match, name);
  return match[1];
};
const hook = embedded('MX_HOOK_JS');
const extract = embedded('MX_EXTRACT_JS');
const flush = () => new Promise((resolve) => setImmediate(resolve));
const token = (value) => JSON.stringify({ data: { accessToken: value, refreshToken: 'fixture-refresh' } });

function storage(entries = {}) {
  const values = new Map(Object.entries(entries));
  return {
    get length() { return values.size; },
    key(index) { return [...values.keys()][index] ?? null; },
    getItem(key) { return values.get(key) ?? null; },
  };
}

function environment({ local = {}, session = {}, origin = 'https://maxadz.com/' } = {}) {
  let response = { ok: true, text: token('fixture-access') };
  const xhr = [];
  class FakeXHR {
    constructor() { this.events = {}; this.status = 200; this.responseText = ''; xhr.push(this); }
    open(method, url) { this.url = url; }
    send() {}
    addEventListener(name, handler) { this.events[name] = handler; }
    emit(status, text) { this.status = status; this.responseText = text; this.events.load?.(); }
  }
  const window = {
    location: { href: origin },
    fetch: () => Promise.resolve({ ok: response.ok, clone: () => ({ text: () => Promise.resolve(response.text) }) }),
  };
  const context = vm.createContext({ window, XMLHttpRequest: FakeXHR, URL, localStorage: storage(local), sessionStorage: storage(session) });
  return { window, context, xhr, setResponse: (next) => { response = next; } };
}

function install(env) { vm.runInContext(hook, env.context); }
function read(env) { return vm.runInContext(extract, env.context); }

test('captures only successful fetch responses from official MaxAdz auth paths', async () => {
  const env = environment();
  install(env);
  for (const url of [
    'https://evil.test/api/auth/email/login', 'https://maxadz.com.evil.test/api/auth/email/login',
    'https://evil.test/?next=/auth/login', 'http://maxadz.com/api/auth/email/login',
    'https://user@maxadz.com/api/auth/email/login', 'https://maxadz.com:444/api/auth/email/login',
    'https://other.maxadz.com/api/auth/email/login', 'https://maxadz.com/api/points/balance',
  ]) {
    await env.window.fetch(url);
    await flush();
    assert.equal(env.window.__mxTokens, undefined, url);
  }
  env.setResponse({ ok: false, text: token('fixture-failure') });
  await env.window.fetch('/api/auth/email/login');
  await flush();
  assert.equal(env.window.__mxTokens, undefined);
  env.setResponse({ ok: true, text: JSON.stringify({ accessToken: ' ' }) });
  await env.window.fetch('/api/auth/email/login');
  await flush();
  assert.equal(env.window.__mxTokens, undefined);
  env.setResponse({ ok: true, text: token('fixture-access') });
  await env.window.fetch({ url: 'https://www.maxadz.com/api/auth/email/login' });
  await flush();
  assert.equal(env.window.__mxTokens, token('fixture-access'));
  env.setResponse({ ok: true, text: token('fixture-url-object') });
  await env.window.fetch(new URL('https://maxadz.com/api/auth/email/login'));
  await flush();
  assert.equal(env.window.__mxTokens, token('fixture-url-object'));
});

test('only successful official XHR auth responses are captured', () => {
  const env = environment();
  install(env);
  const xhr = new env.context.XMLHttpRequest();
  xhr.open('POST', 'https://evil.test/api/auth/email/login'); xhr.send();
  xhr.emit(200, token('fixture-wrong'));
  assert.equal(env.window.__mxTokens, undefined);
  const failed = new env.context.XMLHttpRequest();
  failed.open('POST', '/api/auth/email/login'); failed.send();
  failed.emit(401, token('fixture-failed'));
  assert.equal(env.window.__mxTokens, undefined);
  const success = new env.context.XMLHttpRequest();
  success.open('POST', '/api/auth/email/login'); success.send();
  success.emit(200, token('fixture-access'));
  assert.equal(env.window.__mxTokens, token('fixture-access'));
});

test('storage fallback never selects a password and prefers the captured response', () => {
  const env = environment({ local: { unrelated: 'fixture-password', invalid: JSON.stringify({ accessToken: '' }), session: token('fixture-storage') } });
  install(env);
  assert.equal(read(env), token('fixture-storage'));
  env.window.__mxTokens = JSON.stringify({ accessToken: '' });
  assert.equal(read(env), token('fixture-storage'));
  env.window.__mxTokens = token('fixture-captured');
  assert.equal(read(env), token('fixture-captured'));
  assert.equal(read(environment({ session: { session: token('fixture-session') } })), token('fixture-session'));
  assert.equal(read(environment({ local: { password: 'fixture-password' } })), '');
  assert.deepEqual(JSON.parse(read(environment({ local: { accessToken: 'fixture-direct', refreshToken: 'fixture-refresh' } }))), {
    accessToken: 'fixture-direct', refreshToken: 'fixture-refresh',
  });
  assert.deepEqual(JSON.parse(read(environment({ session: { access_token: JSON.stringify('fixture-quoted'), refresh_token: 'fixture-refresh' } }))), {
    accessToken: 'fixture-quoted', refreshToken: 'fixture-refresh',
  });
});

test('hook is installed once per document', async () => {
  const env = environment();
  install(env);
  const installed = env.window.fetch;
  install(env);
  assert.equal(env.window.fetch, installed);
  await env.window.fetch('/auth/email/login');
  await flush();
  assert.equal(env.window.__mxTokens, token('fixture-access'));
});

test('Android always cancels TLS failures and gates navigation, polling and save', () => {
  assert.match(kotlin, /handler\?\.cancel\(\)/);
  assert.doesNotMatch(kotlin, /handler\?\.proceed\(\)/);
  assert.match(kotlin, /it\.isForMainFrame && handleNavigation\(it\.url\?\.toString\(\)\)/);
  assert.match(kotlin, /isMaxAdzOfficialUrl\(wv\.url \?: pageUrl\)/);
  assert.match(kotlin, /isMaxAdzOfficialUrl\(webView\?\.url \?: pageUrl\)/);
  assert.match(kotlin, /pageError\.isNotBlank\(\)/);
  assert.match(kotlin, /Sertifikat HTTPS tidak valid/);
  assert.match(kotlin, /MIXED_CONTENT_NEVER_ALLOW/);
  assert.match(admin, /sandi tidak dikirim ke Supabase lewat cara ini/);
});
