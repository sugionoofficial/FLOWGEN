/* FLOWGEN TikTok browser adapter v1. DOM only: no fetch/XHR, cookies, storage,
 * tokens, framework state, private endpoints, CAPTCHA bypass or native bridge.
 * Selectors are conservative adapters, NOT proof of compatibility with a live
 * TikTok account. Unknown/ambiguous layouts stop rather than guess a click.
 */
(() => {
  'use strict';
  if (window.__fgTikTok?.version === 1) return;
  const unique = xs => [...new Set(xs)];
  const clean = s => String(s || '').replace(/\s+/g, ' ').trim();
  const text = el => clean(el?.innerText || el?.textContent);
  const all = (s, root = document) => Array.from(root.querySelectorAll(s));
  const shown = el => {
    if (!el?.isConnected || el.closest('[hidden],[aria-hidden="true"]')) return false;
    const r = el.getBoundingClientRect();
    if (r.width <= 1 || r.height <= 1) return false;
    for (let parent = el; parent; parent = parent.parentElement) {
      const s = getComputedStyle(parent);
      if (s.display === 'none' || s.visibility === 'hidden' || Number(s.opacity || '1') <= .05) return false;
    }
    return true;
  };
  const seen = (s, root = document) => all(s, root).filter(shown);
  const handle = value => /^[a-z0-9._]{1,24}$/i.test(value || '') ? value.toLowerCase() : '';
  const linkHandle = el => {
    try {
      const u = new URL(el.getAttribute('href'), location.origin);
      return u.protocol === 'https:' && ['www.tiktok.com', 'tiktok.com'].includes(u.hostname) && !u.username && !u.password && !u.port
        ? handle(u.pathname.match(/^\/@([a-z0-9._]+)\/?$/i)?.[1]) : '';
    } catch { return ''; }
  };
  const route = () => {
    if (location.protocol !== 'https:' || !['www.tiktok.com', 'tiktok.com'].includes(location.hostname) || location.port || location.username || location.password) return null;
    const m = location.pathname.match(/^\/@([a-z0-9._]+)\/(video|photo)\/([0-9]{1,25})\/?$/i);
    return m ? { owner: handle(m[1]), post: `https://www.tiktok.com/@${m[1].toLowerCase()}/${m[2]}/${m[3]}` } : null;
  };
  function account() {
    // Only signed-in navigation or an editable OWN profile, never a video
    // author's ordinary profile link. Multiple different accounts fail closed.
    const anchors = seen('a[data-e2e="nav-profile"],a[data-e2e="header-user-menu-profile"],a[data-e2e="profile-icon"],[data-e2e="profile-icon"] a[href]');
    const names = unique(anchors.map(linkHandle).filter(Boolean));
    const profile = location.pathname.match(/^\/@([a-z0-9._]+)\/?$/i);
    if (profile && seen('[data-e2e="edit-profile-button"]').length === 1) names.push(handle(profile[1]));
    return unique(names).length === 1 ? names[0] : '';
  }
  function blocker() {
    if (location.protocol !== 'https:' || !['www.tiktok.com', 'tiktok.com'].includes(location.hostname) || location.port || location.username || location.password) return 'origin';
    if (/^\/(login|signup|passport)(\/|$)/i.test(location.pathname)) return 'login';
    if (seen('[id*="captcha" i],[class*="captcha" i],iframe[src*="captcha" i],iframe[title*="captcha" i]').length) return 'challenge';
    if (seen('[data-e2e="login-modal"],[data-e2e="login-container"]').length) return 'login';
    if (seen('[role="alert"]').some(x => /too many|try again later|terlalu banyak|coba lagi nanti|verify|verification|verifikasi/i.test(text(x)))) return 'site_warning';
    return '';
  }
  const ROOT = '[data-e2e="comment-item"],[data-e2e="comment-item-container"],[class*="DivCommentItemContainer"]';
  const TOP_TEXT = '[data-e2e="comment-level-1"],[data-e2e="comment-text"]';
  const REPLY_TEXT = '[data-e2e="comment-level-2"]';
  function comments() {
    const roots = unique(seen(TOP_TEXT).map(el => el.closest(ROOT)).filter(Boolean));
    return roots.map(root => {
      const parts = seen(TOP_TEXT, root).filter(x => x.closest(ROOT) === root && !x.closest('[data-e2e="reply-item"],[class*="DivReplyContainer"],[class*="DivReplyItemContainer"]'));
      if (parts.length !== 1 || root.closest('[data-e2e="reply-item"]')) return null;
      const links = seen('a[href]', root).filter(x => x.closest(ROOT) === root && !x.closest('[data-e2e="reply-item"],[class*="DivReplyContainer"],[class*="DivReplyItemContainer"]'));
      const authors = unique(links.map(linkHandle).filter(Boolean));
      // Reply links nested below a comment must not be confused with its author.
      if (authors.length !== 1) return null;
      const body = text(parts[0]);
      if (!body || body.length > 2000) return null;
      const author = authors[0];
      const name = text(links.find(x => linkHandle(x) === author)).slice(0, 100);
      return { root, author, name, text: body };
    }).filter(Boolean).filter((row, _, rows) => rows.filter(x => x.author === row.author && x.text === row.text).length === 1).slice(0, 30);
  }
  function replies(row) {
    return seen(REPLY_TEXT, row.root).map(p => {
      const root = p.closest('[data-e2e="reply-item"],[class*="DivReplyContainer"],[class*="DivReplyItemContainer"]');
      if (!root || !row.root.contains(root)) return null;
      const names = unique(seen('a[href]', root).map(linkHandle).filter(Boolean));
      return names.length === 1 ? { author: names[0], text: text(p) } : null;
    }).filter(Boolean);
  }
  function context(args) {
    const block = blocker(); if (block) return { ok: false, code: block };
    const current = route();
    if (!current || current.post !== args.post || current.owner !== args.account || account() !== args.account) return { ok: false, code: 'context_changed' };
    const rows = comments().filter(c => c.author === args.author && c.text === args.comment);
    if (rows.length !== 1 || args.author === args.account) return { ok: false, code: 'comment_changed' };
    return { ok: true, row: rows[0] };
  }
  const rects = new WeakMap();
  function inspect(el) {
    if (!shown(el)) return 'not_visible';
    if (el.disabled || el.readOnly || el.getAttribute('aria-disabled') === 'true') return 'disabled';
    const r = el.getBoundingClientRect();
    if (r.top < 0 || r.left < 0 || r.bottom > innerHeight || r.right > innerWidth) {
      el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
      return 'wait';
    }
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    if (!hit || !(el === hit || el.contains(hit))) return 'covered';
    const signature = [r.x, r.y, r.width, r.height].map(n => Math.round(n * 2)).join(':');
    const prior = rects.get(el), now = performance.now();
    if (!prior || prior.signature !== signature) { rects.set(el, { signature, at: now }); return 'wait'; }
    return now - prior.at >= 250 ? '' : 'wait';
  }
  const replyControl = row => {
    const named = seen('[data-e2e="comment-reply-1"],[data-e2e="comment-reply"]', row.root);
    const fallback = seen('button,[role="button"]', row.root).filter(x => /^(reply|balas)$/i.test(text(x)));
    const candidates = unique(named.length ? named : fallback).filter(x => x.closest(ROOT) === row.root);
    return candidates.length === 1 ? candidates[0] : null;
  };
  const editor = () => {
    const candidates = unique(seen('[data-e2e="comment-input"][contenteditable="true"],[data-e2e="comment-input"] [contenteditable="true"],textarea[data-e2e="comment-input"],.public-DraftEditor-content[contenteditable="true"]'));
    return candidates.length === 1 ? candidates[0] : null;
  };
  const editorValue = el => clean(el && ('value' in el ? el.value : text(el)));
  function recipient(row) {
    const labels = seen('[data-e2e="comment-reply-title"],[data-e2e="reply-to"],[data-e2e="comment-reply-to"]');
    if (labels.length !== 1) return false;
    const value = text(labels[0]).replace(/^(replying to|reply to|balas kepada|balas ke|balas|membalas)\s+/i, '').replace(/[:：]$/, '').trim();
    return value.toLowerCase() === '@' + row.author || value.toLowerCase() === row.author;
  }
  const sendControl = () => {
    const candidates = seen('[data-e2e="comment-post"]');
    return candidates.length === 1 && /^(post|send|kirim|posting)$/i.test(text(candidates[0])) ? candidates[0] : null;
  };
  let pending = null;
  const matches = args => pending && ['nonce', 'post', 'account', 'author', 'comment', 'reply'].every(k => pending[k] === args[k]);
  const replyValid = value => typeof value === 'string' && value.trim() && Array.from(value).length <= 300 && !/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/u.test(value);
  function run(op, args = {}) {
    if (op === 'cancel') { pending = null; return { ok: true, code: 'cancelled' }; }
    if (op === 'inspect') {
      const block = blocker();
      if (block) return { ok: false, code: block, version: 1 };
      const current = route(), own = account();
      const rows = current && own && current.owner === own ? comments() : [];
      return { ok: true, version: 1, code: own ? (current ? (current.owner === own ? 'post_ready' : 'foreign_post') : 'account_ready') : 'account_missing',
        account: own, post: current?.post || '', owner: current?.owner || '',
        comments: rows.map(c => ({ author: c.author, text: c.text, replied: replies(c).some(r => r.author === own), replyControl: !!replyControl(c) })),
        // Shareable diagnostics deliberately omit all text, values, hrefs,
        // usernames, comments, page HTML, cookies and storage.
        diagnostics: { version: 1, kind: current ? 'post' : 'other', accountDetected: !!own, comments: rows.length,
          replyControls: rows.filter(c => replyControl(c)).length, editorCount: seen('[contenteditable="true"],textarea').length,
          components: unique(seen('[class]').flatMap(x => String(x.className).match(/(?:Div|P|Span)(?:Comment|Reply|Input)[A-Za-z]{0,45}/g) || [])).slice(0, 40),
          markers: unique(seen('[data-e2e]').map(x => x.getAttribute('data-e2e')).filter(x => /^[a-z0-9-]{1,60}$/.test(x) && /^(comment|reply|nav-profile|profile-icon|header-user-menu-profile|edit-profile)/.test(x))).slice(0, 40) } };
    }
    const checked = context(args);
    if (!checked.ok) return checked;
    const row = checked.row;
    if (!replyValid(args.reply) || !/^[a-f0-9-]{36}$/i.test(args.nonce || '')) return { ok: false, code: 'invalid_reply' };
    if (op === 'open') {
      if (pending) return { ok: matches(args), code: matches(args) ? pending.phase : 'busy' };
      if (replies(row).some(r => r.author === args.account)) return { ok: false, code: 'already_replied' };
      if (editorValue(editor())) return { ok: false, code: 'editor_not_empty' };
      const control = replyControl(row), problem = inspect(control);
      if (problem) return { ok: false, code: problem };
      pending = { ...args, phase: 'opened', attempted: false };
      control.click();
      return { ok: true, code: 'opened' };
    }
    if (!matches(args)) return { ok: false, code: 'stale_action' };
    if (op === 'confirm') {
      if (!pending.attempted) return { ok: false, code: 'not_attempted' };
      return { ok: true, code: replies(row).some(r => r.author === args.account && r.text === clean(args.reply)) ? 'observed' : 'unconfirmed' };
    }
    if (pending.attempted) return { ok: false, code: 'already_attempted' };
    if (replies(row).some(r => r.author === args.account)) return { ok: false, code: 'already_replied' };
    if (!recipient(row)) return { ok: false, code: 'recipient_missing' };
    const input = editor();
    if (op === 'fill') {
      if (pending.phase === 'filled') return { ok: editorValue(input) === clean(args.reply), code: 'filled' };
      if (editorValue(input)) return { ok: false, code: 'editor_not_empty' };
      const problem = inspect(input); if (problem) return { ok: false, code: problem };
      pending.phase = 'filled'; // At most one insert, even if TikTok rejects it.
      input.focus();
      if (input.tagName === 'TEXTAREA') {
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(input, args.reply);
        input.dispatchEvent(new Event('input', { bubbles: true }));
      } else {
        const selection = getSelection(), range = document.createRange();
        range.selectNodeContents(input); selection.removeAllRanges(); selection.addRange(range);
        document.execCommand('insertText', false, args.reply);
        input.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: args.reply }));
      }
      return { ok: editorValue(input) === clean(args.reply), code: 'filled' };
    }
    if (pending.phase !== 'filled' || editorValue(input) !== clean(args.reply)) return { ok: false, code: 'editor_changed' };
    const problem = inspect(input) || inspect(sendControl());
    if (problem) return { ok: false, code: problem };
    if (op === 'ready') return { ok: true, code: 'ready' };
    if (op === 'submit') {
      pending.attempted = true; // Never retry this click, including timeout/reload.
      sendControl().click();
      return { ok: true, code: 'attempted' };
    }
    return { ok: false, code: 'unknown_operation' };
  }
  Object.defineProperty(window, '__fgTikTok', { configurable: false, writable: false, value: Object.freeze({ version: 1, run }) });
})();
