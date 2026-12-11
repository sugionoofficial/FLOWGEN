/* Google Flow model controls only. No prompt, session, storage, or network access.
 * Read an exact version AND variant; a click/menu closure is never confirmation.
 * Shared by the drawer, inline composer, legacy controls and final Generate gate.
 */
(function () {
  'use strict';
  if (window.__fgFlowModels && window.__fgFlowModels.version === 2) return;
  const controls = 'button,[role="button"],[role="combobox"],[role^="menuitem"],[role="option"],[role="radio"],mat-option,mat-button-toggle';
  const roots = '.flow-model-picker-panel,.mat-mdc-menu-panel,.mat-menu-panel,[role="menu"],[role="listbox"],[role="radiogroup"],[role="dialog"],mat-bottom-sheet-container,.cdk-overlay-pane';
  const optionRoles = '[role^="menuitem"],[role="option"],[role="radio"],mat-option';
  const icons = 'mat-icon,.mat-icon,.google-symbols,.material-icons,.material-symbols-outlined,svg';
  const descriptions = '.description,.model-description,.subtitle,.mat-mdc-menu-item-subtitle';
  const onFlow = () => location.protocol === 'https:' && location.hostname === 'flow.google.com';
  const supported = new Set(['omni1.2flash', 'veo3.1lite', 'nanobanana2.1', 'nanobanana2lite', 'nanobananapro']);
  const norm = text => String(text || '').normalize('NFKC').toLowerCase()
    .replace(/[\u200b-\u200d\ufeff\u00ad]/g, '').replace(/[\u2010-\u2015_-]/g, ' ').replace(/\s+/g, ' ').trim();
  const compact = text => norm(text).replace(/\s+/g, '');
  const requestedKey = text => supported.has(compact(text)) ? compact(text) : '';
  const visible = el => {
    if (!el || !el.isConnected || el.closest('[hidden],[aria-hidden="true"],[inert]')) return false;
    for (let p = el; p; p = p.parentElement) {
      const s = getComputedStyle(p);
      if (s.display === 'none' || s.visibility === 'hidden' || Number(s.opacity || 1) === 0) return false;
    }
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };
  const enabled = el => !!el && !el.disabled && !el.closest('[disabled],[aria-disabled="true"],[inert]');
  function plain(el) {
    if (!el) return '';
    const copy = el.cloneNode(true);
    copy.querySelectorAll(icons + ',' + descriptions + ',[hidden],[aria-hidden="true"],script,style').forEach(n => n.remove());
    const walker = document.createTreeWalker(copy, NodeFilter.SHOW_TEXT);
    const parts = []; let n;
    while ((n = walker.nextNode())) parts.push(n.textContent);
    return norm(parts.join(' '));
  }
  // Only presentation differences are ignored. Never alias 1.20, Flash Lite,
  // Fast, Pro, an incomplete family name, or a different Nano Banana variant.
  function parse(text) {
    const t = norm(text), keys = new Set();
    const re = /\b(?:omni\s*\d+(?:\.\d+)+\s*flash|veo\s*\d+(?:\.\d+)+\s*(?:lite|fast|quality)|nano\s*banana\s*(?:\d+(?:\.\d+)*(?:\s*lite)?|pro)|imagen\s*\d+(?:\.\d+)*(?:\s*(?:fast|ultra))?)(?=$|[^a-z0-9.])/g;
    let m, invalid = false, count = 0;
    while ((m = re.exec(t))) {
      count++;
      const tail = t.slice(m.index + m[0].length).replace(/^[\s•·|,;:()[\]{}]+/, '');
      const word = (tail.match(/^[a-z]+/) || [''])[0];
      // Badges/summary tokens are not model suffixes. Unrecognised suffixes
      // fail closed; descriptions should be separate, labelled DOM children.
      if (word && !/^(new|baru|leaving|segera|recommended|rekomendasi|selected|terpilih|check|credits?|kredit|crop|x|video|image|gambar|expand|arrow|chevron|omni|veo|nano|imagen)$/.test(word)) invalid = true;
      keys.add(compact(m[0]));
    }
    const mentions = (t.match(/\b(?:omni|veo|nano\s*banana|imagen)(?=\s|\d|$)/g) || []).length;
    if (mentions > count) invalid = true;
    return { key: !invalid && keys.size === 1 ? Array.from(keys)[0] : '', invalid: invalid || keys.size > 1, keys: Array.from(keys) };
  }
  function read(el) {
    if (!el) return { key: '', invalid: false, keys: [] };
    const labels = [plain(el), el.getAttribute('aria-label'), el.getAttribute('title')];
    const ids = (el.getAttribute('aria-labelledby') || '').trim().split(/\s+/).filter(Boolean).slice(0, 4);
    ids.forEach(id => { const label = document.getElementById(id); if (label && visible(label)) labels.push(plain(label)); });
    const parsed = labels.filter(Boolean).map(parse);
    const keys = Array.from(new Set(parsed.flatMap(p => p.keys)));
    const invalid = parsed.some(p => p.invalid) || keys.length > 1;
    return { key: !invalid && keys.length === 1 ? keys[0] : '', invalid, keys };
  }
  function isTrigger(el, ctx) {
    if (!el || el === ctx.settings || el.closest(optionRoles)) return false;
    const label = norm((el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || ''));
    const named = /select model|choose model|pilih model|pilih rangkaian model|pilih keluarga model/.test(label)
      || /^(model|model family|rangkaian model)$/.test(label.trim());
    const inline = ctx.inlineControls && ctx.inlineControls.contains(el) && (read(el).key || /\bmodel\b/.test(label));
    return !!(named || inline || (el.getAttribute('aria-haspopup') && read(el).key));
  }
  function itemsIn(root, trigger, ctx) {
    return Array.from(root.querySelectorAll(controls)).filter(visible)
      .filter(el => el !== trigger && el !== ctx.settings && !isTrigger(el, ctx))
      .map(el => ({ el, label: plain(el) || norm(el.getAttribute('aria-label')), ...read(el) }))
      .filter(item => item.key || item.invalid)
      .filter(item => !Array.from(item.el.querySelectorAll(controls)).some(child => visible(child) && read(child).key));
  }
  function dom(ctx) {
    const candidates = Array.from(document.querySelectorAll(controls)).filter(visible).filter(el => isTrigger(el, ctx));
    const triggers = candidates.filter(el => !candidates.some(other => other !== el && el.contains(other)));
    const trigger = triggers.length === 1 ? triggers[0] : null;
    let menus = Array.from(document.querySelectorAll(roots)).filter(visible)
      .filter(root => !root.closest('.bottom-controls') && !root.contains(ctx.settings) && !triggers.some(t => root.contains(t)))
      .map(root => ({ root, items: itemsIn(root, trigger, ctx) })).filter(m => m.items.length);
    // aria-controls/owns also supports a portalled popup without Material classes.
    if (trigger) {
      for (const id of ((trigger.getAttribute('aria-controls') || '') + ' ' + (trigger.getAttribute('aria-owns') || '')).split(/\s+/).filter(Boolean)) {
        const root = document.getElementById(id);
        if (visible(root) && !root.contains(trigger)) {
          const items = itemsIn(root, trigger, ctx);
          if (items.length && !menus.some(m => m.root === root)) menus.push({ root, items });
        }
      }
    }
    menus = menus.filter(m => !menus.some(other => other !== m && m.root.contains(other.root)));
    const menu = menus.length === 1 ? menus[0].root : null;
    const items = menu ? menus[0].items : [];
    return { trigger, menu, items, ambiguous: triggers.length > 1 || menus.length > 1 };
  }
  const checkedControl = el => el.getAttribute('aria-selected') === 'true' || el.getAttribute('aria-checked') === 'true'
    || el.getAttribute('aria-pressed') === 'true' || el.getAttribute('data-state') === 'checked'
    || el.classList.contains('mat-button-toggle-checked') || !!el.closest('.mat-button-toggle-checked');
  const checked = el => {
    const parent = el.closest(optionRoles);
    return checkedControl(el) || !!parent && read(parent).key === read(el).key && checkedControl(parent);
  };
  let proof = null;
  function reset() { proof = null; }
  const contextKey = ctx => JSON.stringify([location.origin, location.pathname, ctx.task, ctx.type, requestedKey(ctx.model)]);
  const anchorOf = ctx => visible(ctx.settings) ? ctx.settings : visible(ctx.inlineControls) ? ctx.inlineControls : null;
  const signature = el => el ? norm(plain(el) + ' ' + (el.getAttribute('aria-label') || '')) : '';
  function proofValid(ctx, anchor) {
    return !!proof && proof.context === contextKey(ctx) && proof.key === requestedKey(ctx.model)
      && Date.now() - proof.at < 30000 && proof.anchor === anchor && !!anchor && anchor.isConnected
      && proof.summary === signature(anchor)
      // The source can be detached by Angular after closing. It is used ONLY
      // to invalidate existing visible evidence, never to acquire evidence.
      && read(proof.source).key === proof.key;
  }
  function inspect(ctx) {
    if (!onFlow()) { reset(); return { trigger: null, menu: null, items: [], ambiguous: false, confirmed: false, liveConfirmed: false, key: '' }; }
    const state = dom(ctx), wanted = requestedKey(ctx.model), anchor = anchorOf(ctx);
    if (!wanted || !anchor || state.ambiguous) {
      reset();
      window.__flowgenModelDiagnostic = { wanted, observed: '', confirmed: false, ambiguous: state.ambiguous, menu: !!state.menu, options: [] };
      return { ...state, confirmed: false, liveConfirmed: false, key: '' };
    }
    const family = read(state.trigger), summary = read(anchor);
    const selected = state.items.filter(item => checked(item.el));
    const observations = [family, summary, ...selected];
    const observedKeys = Array.from(new Set(observations.flatMap(p => p.keys)));
    const invalid = observations.some(p => p.invalid) || observedKeys.some(k => k !== wanted);
    if (invalid) reset();
    const source = family.key === wanted ? state.trigger : summary.key === wanted ? anchor
      : selected.length === 1 && selected[0].key === wanted ? selected[0].el : null;
    const liveConfirmed = !invalid && !!source;
    if (liveConfirmed) {
      const sealed = proofValid(ctx, anchor) && proof.sealed;
      proof = { context: contextKey(ctx), key: wanted, at: Date.now(), anchor, summary: signature(anchor), source, sealed };
    }
    const inherited = !invalid && !state.trigger && !state.menu && proofValid(ctx, anchor);
    const confirmed = liveConfirmed || inherited;
    window.__flowgenModelDiagnostic = {
      wanted, observed: observedKeys.join(' | '), confirmed, liveConfirmed,
      ambiguous: state.ambiguous, menu: !!state.menu, unobservable: !invalid && !state.trigger && !state.menu && observedKeys.length === 0,
      options: state.items.slice(0, 14).map(item => ({ label: item.label.slice(0, 140), key: item.key, disabled: !enabled(item.el) }))
    };
    return { ...state, confirmed, liveConfirmed, unobservable: !invalid && !state.trigger && !state.menu && observedKeys.length === 0, key: observedKeys.length === 1 ? observedKeys[0] : '' };
  }
  function pick(state, wantedModel) {
    if (state.ambiguous) return { code: 'MODEL_AMBIGUOUS' };
    const wanted = requestedKey(wantedModel);
    const matches = wanted ? state.items.filter(item => !item.invalid && item.key === wanted) : [];
    if (matches.length > 1) return { code: 'MODEL_AMBIGUOUS' };
    if (!matches.length) return { code: 'INLINE_MODEL_NOT_FOUND' };
    if (!enabled(matches[0].el)) return { code: 'MODEL_DISABLED' };
    return { el: matches[0].el };
  }
  function seal(ctx) {
    const state = inspect(ctx);
    // Never certify while a popup (including a popup without a backdrop) is up.
    const panelTrigger = state.trigger && !(ctx.inlineControls && ctx.inlineControls.contains(state.trigger));
    if (!state.confirmed || state.menu || state.ambiguous || panelTrigger || !proofValid(ctx, anchorOf(ctx))) return false;
    proof.sealed = true;
    return true;
  }
  function verify(ctx) {
    const sealed = !!proof && proof.sealed && proofValid(ctx, anchorOf(ctx));
    const state = inspect(ctx);
    const panelTrigger = state.trigger && !(ctx.inlineControls && ctx.inlineControls.contains(state.trigger));
    return sealed && state.confirmed && !state.menu && !state.ambiguous && !panelTrigger;
  }
  function click(el, label) {
    if (!onFlow() || !visible(el) || !enabled(el) || typeof window.__fgInspect !== 'function') return false;
    // Unlike the generic legacy click helper, model changes are never forced
    // through an overlay or animation. Reinspect on the next poll instead.
    const result = window.__fgInspect(el, label);
    if (!result.ok) return false;
    reset();
    el.click();
    return true;
  }
  // A receipt for a hidden video drawer is task/page/anchor-scoped, short lived,
  // and invalidated when the user reopens/changes its controls. It is not the
  // previous implementation's unscoped, indefinitely cached modelConfirmed bool.
  document.addEventListener('click', event => {
    if (!proof || !proof.sealed) return;
    const el = event.target.closest && event.target.closest(controls);
    if (el && (proof.anchor.contains(el) || el.closest(roots))) reset();
  }, true);
  window.__fgFlowModels = { version: 2, key: requestedKey, parse, read, visible, inspect, pick, seal, verify, click, reset };
})();
