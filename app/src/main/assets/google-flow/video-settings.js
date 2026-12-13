/* Reference-locked UI exposes parameters and credits, not model identity.
 * Continue without a popup only when the exact visible request and quote match;
 * never infer a model from credit prices.
 */
(function () {
  'use strict';
  if (window.__fgFlowVideo) return;
  const norm = s => String(s || '').replace(/\s+/g, ' ').trim().toLowerCase();
  const models = () => window.__fgFlowModels;
  const visible = e => !!models() && models().visible(e);
  const onFlow = () => location.protocol === 'https:' && location.hostname === 'flow.google.com';
  const actionable = 'button,[role="button"],[role="radio"],[role="option"],[role^="menuitem"]';
  function text(e, stripIcons = false) {
    if (!e) return '';
    const parts = [], icon = 'mat-icon,.mat-icon,.google-symbols,svg';
    function walk(node) {
      if (node.nodeType === Node.TEXT_NODE) { parts.push(node.textContent); return; }
      if (node.nodeType !== Node.ELEMENT_NODE) return;
      const isIcon = node.matches(icon);
      if (node.matches('script,style,[hidden],[inert]') || (stripIcons && isIcon)
        || (node.getAttribute('aria-hidden') === 'true' && !isIcon)) return;
      const css = node.isConnected ? getComputedStyle(node) : node.style;
      if (css.display === 'none' || css.visibility === 'hidden' || Number(css.opacity || 1) === 0) return;
      node.childNodes.forEach(walk);
    }
    walk(e);
    return norm(parts.join(' '));
  }
  function unique(text, re) {
    const values = Array.from(text.matchAll(re), m => m[1]);
    const all = Array.from(new Set(values));
    return all.length === 1 ? all[0] : '';
  }
  function summary(el) {
    const t = text(el);
    const ratios = Array.from(t.matchAll(/crop_(\d{1,2}_\d{1,2})(?![\d_])/g), m => m[1].replace('_', ':'))
      .concat(Array.from(t.matchAll(/(?:^|[^\d])(\d{1,2}:\d{1,2})(?!\d)/g), m => m[1]));
    const ratio = Array.from(new Set(ratios)), resolution = unique(t, /\b(\d{3,4})\s*p\b/g);
    return {
      output: Number(unique(t, /(?:^|[\s·•])x\s*(10|[1-9])(?=$|[\s·•])/g)) || 0,
      ratio: ratio.length === 1 ? ratio[0] : '',
      resolution: resolution ? resolution + 'p' : '',
      duration: Number(unique(t, /(?:^|[\s·•])(\d{1,2})\s*(?:s|sec|secs|seconds?|dtk|detik)(?=$|[\s·•])/g)) || 0,
      video: /(?:^|\s)video(?=$|[\s·•])/.test(t)
    };
  }
  const checked = e => !!e && (e.getAttribute('aria-checked') === 'true' || e.getAttribute('aria-selected') === 'true'
    || e.getAttribute('aria-pressed') === 'true' || e.classList.contains('mat-button-toggle-checked') || !!e.closest('.mat-button-toggle-checked'));
  const enabled = e => !!e && !e.disabled && !e.closest('[disabled],[aria-disabled="true"],[inert]');
  function outputChoice(options, output) {
    const re = new RegExp('^(?:x\\s*' + output + '|' + output + '(?:\\s*(?:x|outputs?|hasil|gambar|images?|videos?))?)$');
    const all = options.filter(visible).filter(e => e.matches(actionable))
      .filter(e => re.test(text(e, true)) || re.test(norm(e.getAttribute('aria-label'))));
    const leaves = all.filter(e => !all.some(other => other !== e && e.contains(other)));
    if (leaves.length > 1) return { code: 'OUTPUT_AMBIGUOUS' };
    if (!leaves.length) return { code: 'OUTPUT_CONTROL_WAIT' };
    const el = leaves[0];
    if (!enabled(el)) return { code: 'OUTPUT_DISABLED' };
    return { el, checked: checked(el) };
  }
  function click(el, label) {
    if (!onFlow() || !visible(el) || !enabled(el) || !window.__fgInspect || !window.__fgInspect(el, label).ok) return false;
    el.click(); return true;
  }
  function panel() {
    const all = Array.from(document.querySelectorAll('flow-prompt-box-settings')).filter(visible);
    return all.length === 1 ? all[0] : null;
  }
  function composer(ctx) { return ctx.settings && ctx.settings.closest('.base-prompt-box,flow-base-prompt-box,.prompt-box-body'); }
  function creditBlocked(root) {
    return !!root && Array.from(root.querySelectorAll('button,[role="button"]')).filter(visible).some(e =>
      /^(insufficient credits warning|peringatan (kredit|credit) tidak (cukup|mencukupi))$/.test(norm(e.getAttribute('aria-label'))));
  }
  function selectedLabels(root) {
    return Array.from(root.querySelectorAll('[role="radio"],[role="option"],[role^="menuitem"],button')).filter(visible).filter(checked).map(e => {
      // Flow localizes these controls independently of the hidden model. Match
      // only whole, visible SELECTED labels, never ingredient/duration prose.
      // Canonicalize conflicting modes too: Gambar/Frame must still reject a
      // Video/Bahan lock even if a stale checked control is also present.
      const label = text(e, true);
      if (/^(ingredients?|bahan|materials?)$/.test(label)) return 'ingredients';
      if (/^(frames?|bingkai)$/.test(label)) return 'frames';
      return label === 'gambar' ? 'image' : label;
    });
  }
  function scope(ctx) {
    return JSON.stringify([location.origin, location.pathname, ctx.task, ctx.type, ctx.model, ctx.mode, ctx.ratio,
      ctx.resolution, ctx.duration, ctx.output, ctx.motion, ctx.videos, ctx.images]);
  }
  function chips(root) {
    const all = root ? Array.from(root.querySelectorAll('flow-video-ingredient-chip,flow-image-ingredient-chip')).filter(e =>
      visible(e) || Array.from(e.querySelectorAll('button')).some(visible)) : [];
    return all.filter(e => !e.closest('[role="dialog"],.cdk-overlay-container'));
  }
  function matchesSummary(s, ctx, duration = Number(ctx.duration)) {
    return s.video && s.output === 1 && Number(ctx.output) === 1 && s.ratio === ctx.ratio
      && s.resolution === ctx.resolution && s.duration === duration;
  }
  function ingredientDuration(p) {
    return Number(unique(text(p, true), /(?:length based on ingredient|durasi berdasarkan (?:bahan|referensi))\s*[·•:]?\s*(\d{1,2})\s*(?:s|detik|dtk)\b/g)) || 0;
  }
  let lastInspection = null;
  function diagnostic() { return lastInspection ? { ...lastInspection } : null; }
  function readLock(ctx, state) {
    const root = composer(ctx), p = panel(), s = summary(ctx.settings), duration = ingredientDuration(p);
    // Allowlisted numeric evidence/reason only; no task IDs, prompt or media URLs.
    lastInspection = { requestedDuration: Number(ctx.duration) || 0, observedDuration: s.duration, ingredientDuration: duration, reason: '' };
    const reject = reason => { lastInspection.reason = reason; return null; };
    if (!onFlow() || !ctx.motion || ctx.type !== 'video' || ctx.mode !== 'ingredients'
      || models().key(ctx.model) !== 'omni1.2flash' || Number(ctx.output) !== 1 || Number(ctx.duration) !== 10
      || !Number.isInteger(ctx.videos) || ctx.videos < 1 || !Number.isInteger(ctx.images) || ctx.images < 0
      || !root || !p || !state.unobservable) return reject('REFERENCE_CONTEXT_UNAVAILABLE');
    if (!window.__flowgenReferencesVerified) return reject('REFERENCES_UNVERIFIED');
    const nodes = chips(root);
    if (nodes.filter(e => e.matches('flow-video-ingredient-chip')).length !== ctx.videos
      || nodes.filter(e => e.matches('flow-image-ingredient-chip')).length !== ctx.images) return reject('REFERENCE_COUNT_MISMATCH');
    if (nodes.some(e => e.querySelector('[aria-busy="true"]'))) return reject('REFERENCE_BUSY');
    const labels = selectedLabels(p), t = text(p, true);
    if (!labels.includes('video') || !labels.includes('ingredients') || labels.includes('image') || labels.includes('frames')) return reject('MODE_UNVERIFIED');
    if (!labels.some(l => /^x\s*1$/.test(l)) || labels.some(l => /^x\s*(?:[2-9]|10)$/.test(l))) return reject('OUTPUT_UNVERIFIED');
    // The visible duration must match the immutable request. A real, enabled
    // requested-duration option may still be selected by the normal settings
    // flow; a locked mismatch is never adapted or inferred from its quote.
    if (!duration) return reject('DURATION_UNREADABLE');
    if (duration !== Number(ctx.duration)) {
      if (Array.from(p.querySelectorAll(actionable)).filter(visible).filter(enabled)
        .some(e => new RegExp('^' + Number(ctx.duration) + '\\s*(?:s|sec|secs|seconds?|detik|dtk)$').test(text(e, true))))
        return reject('DURATION_SELECTABLE');
      if (duration < 1 || duration > Number(ctx.duration)) return reject('DURATION_OUT_OF_RANGE');
      return reject('DURATION_MISMATCH');
    }
    if (s.duration !== duration) return reject('DURATION_LOCK_MISMATCH');
    if (!matchesSummary(s, ctx, duration)) return reject('PARAMETERS_MISMATCH');
    const cost = unique(t, /(?:generating will use|pembuatan (?:akan )?menggunakan)\s+(\d+)\s+(?:credits?|kredit)\b/g);
    if (!cost || Number(cost) > 100000) return reject('QUOTE_UNREADABLE');
    if (creditBlocked(root)) return reject('INSUFFICIENT_CREDITS');
    lastInspection.reason = 'READY_FOR_HOST_CHECK';
    return { root, panel: p, anchor: ctx.settings, nodes, cost: Number(cost), values: s, scope: scope(ctx) };
  }
  let pending = null, approval = null, serial = 0, stable = null;
  function disconnect(record) { if (record && record.observer) record.observer.disconnect(); }
  function reset() { disconnect(pending); disconnect(approval); pending = null; approval = null; stable = null; lastInspection = null; }
  function guard(record) {
    record.dirty = false;
    record.observer = new MutationObserver(() => { record.dirty = true; });
    const evidence = [record.snapshot.anchor, record.snapshot.panel, ...record.snapshot.nodes];
    Array.from(new Set(evidence.filter(Boolean))).forEach(node => record.observer.observe(node, {
      subtree: true, childList: true, characterData: true,
      attributes: true, attributeFilter: ['src', 'srcset', 'poster', 'href', 'title', 'aria-label', 'aria-busy', 'data-media-id', 'data-asset-id']
    }));
  }
  function dirty(record) { if (record.observer.takeRecords().length) record.dirty = true; return record.dirty; }
  function same(a, b) {
    return !!a && !!b && a.scope === b.scope && a.anchor === b.anchor && a.root === b.root && a.cost === b.cost
      && a.values.duration === b.values.duration
      && a.nodes.length === b.nodes.length && a.nodes.every((n, i) => n === b.nodes[i]);
  }
  function approved(ctx) {
    if (!approval || approval.used || Date.now() - approval.at >= 30000 || dirty(approval)) return false;
    const a = approval.snapshot, root = composer(ctx), state = models().inspect(ctx), nodes = chips(root);
    if (!onFlow() || a.scope !== scope(ctx) || a.anchor !== ctx.settings || !visible(ctx.settings) || root !== a.root
      || !window.__flowgenReferencesVerified || !state.unobservable || creditBlocked(root)
      || !matchesSummary(summary(ctx.settings), ctx, a.values.duration) || nodes.length !== a.nodes.length || nodes.some((n, i) => n !== a.nodes[i])) return false;
    // While open, a new quote/selection must match. Once closed, the previously
    // observed panel is only an invalidation source, never new model evidence.
    const livePanel = panel();
    if (livePanel && !same(a, readLock(ctx, state))) return false;
    const quote = unique(text(a.panel, true), /(?:generating will use|pembuatan (?:akan )?menggunakan)\s+(\d+)\s+(?:credits?|kredit)\b/g);
    return quote !== '' && Number(quote) === a.cost && ingredientDuration(a.panel) === a.values.duration;
  }
  function prepare(ctx, state) {
    if (approved(ctx)) return 'REFERENCE_APPROVED';
    const snap = readLock(ctx, state);
    if (!snap) {
      stable = null;
      if (lastInspection && lastInspection.reason === 'DURATION_SELECTABLE') return '';
      if (lastInspection && ['DURATION_MISMATCH', 'DURATION_OUT_OF_RANGE', 'DURATION_LOCK_MISMATCH'].includes(lastInspection.reason))
        return 'REFERENCE_SETTINGS_UNVERIFIED';
      const p = panel();
      if (ctx.motion && ctx.type === 'video' && ctx.mode === 'ingredients' && state.unobservable && p
        && /length based on ingredient|durasi berdasarkan (?:bahan|referensi)/.test(text(p, true))) return 'REFERENCE_PARAMETERS_WAIT';
      return '';
    }
    if (!stable || !same(stable.snapshot, snap)) { stable = { snapshot: snap, at: Date.now() }; return 'REFERENCE_SETTINGS_WAIT'; }
    if (Date.now() - stable.at < 400) return 'REFERENCE_SETTINGS_WAIT';
    if (!pending || dirty(pending) || !same(pending.snapshot, snap) || Date.now() - pending.at >= 300000) {
      disconnect(pending);
      pending = { token: String(++serial) + '-' + Date.now(), ctx: { ...ctx }, snapshot: snap, at: Date.now() };
      guard(pending);
    }
    return 'REFERENCE_MODEL_APPROVAL_REQUIRED';
  }
  function proposal() {
    if (!pending) return null;
    return { token: pending.token, task: pending.ctx.task, requestedModel: pending.ctx.model,
      ratio: pending.ctx.ratio, resolution: pending.ctx.resolution, requestedDuration: Number(pending.ctx.duration),
      duration: pending.snapshot.values.duration, durationSource: 'ingredient', output: 1,
      credits: pending.snapshot.cost, modelVerified: false };
  }
  function approve(token, task) {
    if (!pending || pending.token !== token || pending.ctx.task !== task || Date.now() - pending.at >= 300000 || dirty(pending)) return false;
    if (!same(pending.snapshot, readLock(pending.ctx, models().inspect(pending.ctx)))) return false;
    disconnect(approval);
    approval = { ...pending, at: Date.now(), sealed: false, used: false };
    pending = null; // guard belongs to the approval object from here onward
    disconnect(approval); guard(approval);
    return true;
  }
  function seal(ctx) {
    if (!approved(ctx) || panel()) return false;
    approval.sealed = true; return true;
  }
  function verify(ctx, nativeToken, nativeCredits, nativeDuration) {
    return !!approval && approval.sealed && approval.token === nativeToken && approval.snapshot.cost === nativeCredits
      && approval.snapshot.values.duration === nativeDuration && !panel() && approved(ctx);
  }
  function consume(ctx, token, credits, duration) { if (!verify(ctx, token, credits, duration)) return false; approval.used = true; disconnect(approval); return true; }
  document.addEventListener('click', event => {
    if (!approval || !approval.sealed || approval.used) return;
    const e = event.target.closest && event.target.closest(actionable);
    // Closing the persistent settings trigger is part of verification; any
    // interaction inside the option panel invalidates the captured quote.
    if (e && e.closest('flow-prompt-box-settings,.cdk-overlay-pane')) reset();
  }, true);
  window.__fgFlowVideo = { summary, outputChoice, click, panel, creditBlocked, readLock, diagnostic, prepare, proposal, approve, approved, seal, verify, consume, reset };
})();
