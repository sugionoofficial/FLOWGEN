// Offline DOM regression: no account, authentication or Google requests.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/google-flow/account-email.js', import.meta.url), 'utf8');
const browser = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowBrowserActivity.kt', import.meta.url), 'utf8');
const sync = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowAccountSync.kt', import.meta.url), 'utf8');

function page(html) {
  const dom = new JSDOM(html, { url: 'https://flow.google.com/project/fixture', runScripts: 'outside-only' });
  const w = dom.window;
  w.HTMLElement.prototype.getBoundingClientRect = function () {
    return { width: this.hidden ? 0 : 100, height: this.hidden ? 0 : 20 };
  };
  w.eval(helper);
  return w;
}
function browserScript(name) {
  return browser.split(`private fun ${name}(`)[1].match(/val script = accountEmailJs \+ """([\s\S]*?)"""\.trimIndent\(\)/)[1];
}
const merged = '<div class="user-details"><span class="user-name">Jane Smith</span><span class="user-email">jane.smith+flow@gmail.com</span></div>';

test('never joins display name to email even when parent precedes email selector', () => {
  const w = page(merged);
  assert.equal(w.document.querySelector('.user-details').textContent, 'Jane Smithjane.smith+flow@gmail.com');
  assert.equal(w.FlowgenAccountEmail.read(), 'jane.smith+flow@gmail.com');
});

test('preserves full email when markup wraps parts of the address', () => {
  const w = page('<div class="user-details"><span class="user-name">Jane Smith</span><span class="user-email"><span>jane.</span><span>smith</span><span>@gmail.com</span></span></div>');
  assert.equal(w.FlowgenAccountEmail.read(), 'jane.smith@gmail.com');
});

test('preserves name-like email prefixes: do not guess which letters belong to a name', () => {
  const w = page('<div class="user-details"><span>Jane Smith</span><span>JaneSmith123@example.org</span></div>');
  assert.equal(w.FlowgenAccountEmail.read(), 'JaneSmith123@example.org');
});

test('handles direct email text node after name and skips hidden stale accounts', () => {
  const w = page('<div hidden class="user-email">stale@example.org</div><div class="user-details"><strong class="user-name">Jane Smith</strong>jane@gmail.com</div>');
  assert.equal(w.FlowgenAccountEmail.read(), 'jane@gmail.com');
});

test('explicit email attributes and avatar labels do not include the account name', () => {
  for (const html of [
    '<div data-email="jane@gmail.com">Jane Smith</div>',
    '<button aria-label="Google Account: Jane Smith (jane@gmail.com)">JS</button>',
    '<a href="mailto:jane@gmail.com">Jane Smith</a>',
  ]) {
    assert.equal(page(html).FlowgenAccountEmail.read(), 'jane@gmail.com');
  }
});

test('prefers actual account panel to an email mentioned in project text', () => {
  const w = page('<p>Send a message to someone@example.org</p><div class="user-details"><span>Jane Smith</span><span>jane@gmail.com</span></div>');
  assert.equal(w.FlowgenAccountEmail.read(), 'jane@gmail.com');
});

test('ignores display names without email, placeholders, hidden fields and scripts', () => {
  const w = page('<div class="user-name">Just a Name</div><div class="user-email" style="display:none">hidden@gmail.com</div><p>user@example.com</p><script>const x="script@gmail.com"</script>');
  assert.equal(w.FlowgenAccountEmail.read(), '');
});

test('visible browser scripts all use the shared reader and return only email', () => {
  for (const name of ['scrapeMenuEmail', 'readAndStoreFlowEmail', 'finishAfterSignIn']) {
    assert.equal(page(merged).eval(browserScript(name)), 'jane.smith+flow@gmail.com', name);
  }
  assert.match(browser, /assets\.open\("google-flow\/account-email\.js"\)/);
});

test('background sync executes the same reader, without parent textContent concatenation', () => {
  const w = page(merged + '<span class="credits-count">50 credits</span>');
  const script = sync.match(/private val stateJs get\(\) = accountEmailJs \+ """([\s\S]*?)"""\.trimIndent\(\)/)[1]
    .replace('$avatarFinderJs', 'const fgFindAvatar = () => null;');
  const result = JSON.parse(w.eval(script));
  assert.equal(result.email, 'jane.smith+flow@gmail.com');
  assert.equal(result.credit, '50 credits');
  assert.match(sync, /assets\.open\("google-flow\/account-email\.js"\)/);
});
