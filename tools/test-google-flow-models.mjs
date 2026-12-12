// Representative OFFLINE fixtures, not a claim about an authenticated/live Flow
// page. Executes the shipped helper AND the actual Kotlin-embedded settings /
// Generate scripts. No accounts, credentials, generation requests or credits.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/google-flow/model-picker.js', import.meta.url), 'utf8') + '\n' +
  readFileSync(new URL('../app/src/main/assets/google-flow/video-settings.js', import.meta.url), 'utf8');
const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowBrowserActivity.kt', import.meta.url), 'utf8');
const wanted = 'Omni 1.2 flash';
const defaults = { task: 'task-1', model: wanted, type: 'video', ratio: '9:16', output: 1, duration: '10', resolution: '720p', mode: '', prompt: 'A flower moving in the wind' };
function script(method, overrides = {}) {
  const data = { ...defaults, ...overrides }, q = JSON.stringify;
  const vars = {
    expected: String(data.output), allowRetryJson: String(!data.referenceApproved),
    taskJson: q(data.task), modelJson: q(data.model), typeJson: q(data.type), ratioJson: q(data.ratio), outputJson: String(data.output),
    durationJson: q(data.duration), resolutionJson: q(data.resolution), videoModeJson: q(data.mode),
    promptJson: q(data.prompt), namesJson: q(data.names || []), framesJs: 'false',
    approvalTokenJson: q(data.approvalToken || ''), approvalCreditsJson: String(data.approvalCredits ?? -1), approvalDurationJson: String(data.approvalDuration ?? -1),
    prepareMotionJson: String(!!data.prepareMotion), motionJson: String(!!data.motion), videosJson: String(data.videos || 0), imagesJson: String(data.images || 0)
  };
  const region = activity.split(`private fun ${method}(`)[1];
  assert.ok(region, method);
  const raw = region.match(/val script = """([\s\S]*?)"""\.trimIndent\(\)/)[1];
  return raw.replace(/\$([a-zA-Z]\w*)/g, (_, key) => { assert.ok(key in vars, `Unhandled Kotlin value: ${key}`); return vars[key]; });
}
function page(html, options = {}) {
  const dom = new JSDOM(html, { url: 'https://flow.google.com/project/offline-fixture', runScripts: 'outside-only' });
  const w = dom.window; let now = 1000, sends = 0;
  w.Date.now = () => now;
  w.HTMLElement.prototype.getBoundingClientRect = function () {
    let hidden = false;
    for (let p = this; p; p = p.parentElement) if (p.hidden || p.style.display === 'none' || p.style.visibility === 'hidden') hidden = true;
    return { x: 10, y: 10, left: 10, top: 10, width: hidden ? 0 : 100, height: hidden ? 0 : 30, right: 110, bottom: 40 };
  };
  w.HTMLElement.prototype.scrollIntoView = function () {};
  w.__fgInspect = el => ({ ok: !options.covered && !!el && el.isConnected && !el.disabled && el.getAttribute('aria-disabled') !== 'true', forceable: !!options.covered });
  w.__fgClickEl = el => { if (!w.__fgInspect(el).ok) return false; el.click(); return true; };
  w.__fgMark = () => {};
  w.__fgGenSnapshot = () => {};
  w.__flowgenArmFailureWatch = () => {};
  w.eval(helper);
  w.document.addEventListener('click', e => { if (e.target.closest('button[type="submit"]')) sends++; });
  const $ = s => w.document.querySelector(s);
  const ctx = (overrides = {}) => ({ task: defaults.task, type: defaults.type, model: wanted, settings: $('#settings'), inlineControls: $('.bottom-controls'), ...overrides });
  const configure = (data = {}) => { now += 400; return w.eval(script('configureFlowSettings', data)); };
  const generate = (data = {}) => w.eval(script('clickFlowGenerate', data));
  const run = (data = {}, limit = 100) => {
    const codes = [];
    for (let n = 0; n < limit; n++) {
      const code = configure(data); codes.push(code);
      if (/^SETTINGS_VERIFIED|^INLINE_MODEL_NOT_FOUND$|^MODEL_(DISABLED|AMBIGUOUS|SELECTION_UNVERIFIED)$|^OUTPUT_(SELECTION_UNVERIFIED|DISABLED|AMBIGUOUS)$|^REFERENCE_(MODEL_APPROVAL_REQUIRED|SETTINGS_VERIFIED|SETTINGS_UNVERIFIED)$|^MOTION_(SETTINGS_PREPARED|DURATION_UNVERIFIED)$|^INSUFFICIENT_CREDITS$/.test(code)) break;
    }
    return codes;
  };
  return { dom, w, $, ctx, models: w.__fgFlowModels, video: w.__fgFlowVideo, configure, generate, run, advance: ms => { now += ms; }, sends: () => sends };
}
const summary = 'Video · 720p · 10s <mat-icon>crop_9_16</mat-icon> x1';
const composer = controls => `<div class="base-prompt-box"><div role="textbox" contenteditable="true">${defaults.prompt}</div><div class="bottom-controls">${controls}<button type="submit" aria-label="Start creation">Generate</button></div></div>`;
function drawer(options = {}) {
  const p = page(composer(`<button id="settings" aria-label="Settings trigger" aria-expanded="false">${summary}</button>`), options);
  const { w, $ } = p; let model = options.current ?? 'Omni 1.1 Flash', choices = 0, opens = 0, family;
  const close = () => { $('#menu')?.remove(); $('#panel')?.remove(); $('#backdrop')?.remove(); $('#settings').setAttribute('aria-expanded', 'false'); };
  const open = () => {
    opens++;
    w.document.body.insertAdjacentHTML('beforeend', `<div id="backdrop" class="cdk-overlay-backdrop"></div><div id="panel" class="cdk-overlay-pane">
      <button role="radio" aria-checked="true">Video</button><button role="radio" aria-checked="false">Image</button>
      <button id="family" aria-label="${options.triggerLabel || 'Select model family'}" aria-haspopup="listbox" aria-controls="menu">${model}</button>
      <button role="radio" id="ingredients" aria-checked="${!options.frames}">Ingredients</button><button role="radio" id="frames" aria-checked="${!!options.frames}">Frames</button>
    </div>`);
    family = $('#family');
    $('#backdrop').addEventListener('click', close);
    $('#settings').setAttribute('aria-expanded', 'true');
    for (const mode of ['ingredients', 'frames']) $('#' + mode).addEventListener('click', () => {
      $('#ingredients').setAttribute('aria-checked', String(mode === 'ingredients')); $('#frames').setAttribute('aria-checked', String(mode === 'frames'));
    });
    family.addEventListener('click', () => {
      if ($('#menu')) return;
      w.document.body.insertAdjacentHTML('beforeend', `<div id="menu" ${options.menuAttrs || 'role="listbox"'}>
        ${options.options ?? '<div role="option" id="choice"><mat-icon>auto_awesome</mat-icon><span class="label">Omni 1.2 Flash</span><span>New</span><span class="description">A description, not part of the name</span><span>30 credits</span></div><div role="option">Veo 3.1 Lite</div>'}
      </div>`);
      $('#choice')?.addEventListener('click', () => {
        choices++;
        if (!options.noChange) {
          model = options.after ?? 'Omni 1.2 Flash New';
          family.innerHTML = `<mat-icon>auto_awesome</mat-icon>${model}`;
        }
        $('#menu').remove();
      });
    });
  };
  $('#settings').addEventListener('click', () => $('#panel') ? close() : open());
  w.document.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  return { ...p, close, open, family: () => family, choices: () => choices, opens: () => opens };
}

test('model helper is DOM-only: no private state, network, storage, bridge or dynamic code', () => {
  for (const re of [/\bfetch\s*\(/, /XMLHttpRequest/, /document\.cookie/, /localStorage/, /sessionStorage/, /FlowGenBridge/, /\beval\s*\(/]) assert.doesNotMatch(helper, re);
});
test('requested identity supports exact spelling/spacing, not a retired or incomplete alias', () => {
  const m = page('').models;
  for (const value of ['Omni 1.2 Flash', 'OMNI 1.2\nFLASH', 'Omni-1.2-Flash', 'Omni1.2Flash', 'Omni\u200b1.2 Flash']) assert.equal(m.key(value), 'omni1.2flash', value);
  for (const value of ['Omni 1.1 Flash', 'Omni 1.2', 'Omni 1.20 Flash', 'Omni 1.2 Flash Lite', 'Omni 1.2 Fast', 'Omni 1.2 Flash Pro']) assert.equal(m.key(value), '', value);
});
test('presentation badges, case, nonbreaking spaces, line wraps and icons do not change the model', () => {
  const p = page('<button id="m"><mat-icon>auto_awesome</mat-icon><span>OMNI 1.2</span><span>FLASH</span><span>Baru</span><span>30 kredit</span><svg></svg></button>');
  assert.equal(p.models.read(p.$('#m')).key, 'omni1.2flash');
});
test('aria-only and aria-labelledby model controls are read', () => {
  const p = page('<button id="aria" aria-label="Select model: Omni 1.2 Flash"></button><span id="name">Omni 1.2 Flash</span><button id="labelled" aria-labelledby="name"></button>');
  assert.equal(p.models.read(p.$('#aria')).key, 'omni1.2flash');
  assert.equal(p.models.read(p.$('#labelled')).key, 'omni1.2flash');
});
test('conflicting accessible labels or multiple model names are not one model', () => {
  const p = page('<button id="m" aria-label="Omni 1.1 Flash">Omni 1.2 Flash</button>');
  assert.equal(p.models.read(p.$('#m')).key, '');
  assert.equal(p.models.parse('Omni 1.2 Flash / Veo 3.1 Lite').key, '');
});
test('a model suffix is not a badge; full version and variant are mandatory', () => {
  const m = page('').models;
  for (const text of ['Omni 1.2 Flash Lite', 'Omni 1.2 Flash Turbo', 'Omni 1.2 Flash (Fast)', 'Omni 1.2 FlashExperimental', 'Omni 1.2', 'Omni 1.2 Flash / Omni 1.1 Flash']) assert.notEqual(m.parse(text).key, 'omni1.2flash', text);
  assert.equal(m.parse('Omni 1.20 Flash').key, 'omni1.20flash');
});
test('menu wrappers containing several models are never actionable choices', () => {
  const p = page(composer('<button id="settings">Video</button>') + '<div role="listbox"><div role="option"><button id="one">Omni 1.2 Flash</button><button>Veo 3.1 Lite</button></div></div>');
  assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).el, p.$('#one'));
});
for (const attrs of ['role="listbox"', 'role="menu"', 'class="flow-model-picker-panel"', 'class="mat-mdc-menu-panel"', 'class="mat-menu-panel"', 'role="dialog"', 'class="cdk-overlay-pane"']) {
  test(`model choices are found in supported popup container ${attrs}`, () => {
    const p = page(composer('<button id="settings">Video</button>') + `<div ${attrs}><button role="option" id="one">Omni 1.2 Flash New</button></div>`);
    assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).el, p.$('#one'));
  });
}
test('aria-controls connects an unclassed popup, including role=combobox trigger', () => {
  const p = page(composer('<button id="settings">Video</button>') + '<div role="combobox" aria-label="Pilih model" aria-controls="list">Omni 1.1 Flash</div><div id="list"><div role="option" id="one">Omni 1.2 Flash</div></div>');
  assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).el, p.$('#one'));
});
test('model-labelled history/content buttons outside a popup are never selected', () => {
  const p = page(composer('<button id="settings">Video</button>') + '<article><button id="history">Omni 1.2 Flash</button></article>');
  assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).code, 'INLINE_MODEL_NOT_FOUND');
});
test('hidden/aria-hidden popups and disabled options cannot receive model clicks', () => {
  const p = page(composer('<button id="settings">Video</button>') + '<div hidden role="menu"><button>Omni 1.2 Flash</button></div><div aria-hidden="true" role="menu"><button>Omni 1.2 Flash</button></div><div role="listbox"><div aria-disabled="true"><button id="disabled" role="option">Omni 1.2 Flash</button></div></div>');
  let clicks = 0; p.$('#disabled').addEventListener('click', () => clicks++);
  assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).code, 'MODEL_DISABLED');
  assert.equal(p.models.click(p.$('#disabled'), 'model'), false); assert.equal(clicks, 0);
});
test('duplicate matching options and disjoint model menus are ambiguous, not first-match wins', () => {
  for (const html of ['<div role="menu"><button>Omni 1.2 Flash</button><button>Omni 1.2 Flash</button></div>', '<div role="menu"><button>Omni 1.2 Flash</button></div><div role="listbox"><button>Omni 1.2 Flash</button></div>']) {
    const p = page(composer('<button id="settings">Video</button>') + html);
    assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).code, 'MODEL_AMBIGUOUS');
  }
});
test('covered/unstable model controls never use generic forceable bypass', () => {
  const p = page('<button id="m">Omni 1.2 Flash</button>', { covered: true }); let clicks = 0;
  p.$('#m').addEventListener('click', () => clicks++);
  for (let n = 0; n < 30; n++) assert.equal(p.models.click(p.$('#m'), 'model'), false);
  assert.equal(clicks, 0);
});
test('actual settings script selects Omni 1.2 role=option, verifies drawer label, closes, then generates once', () => {
  const p = drawer(), codes = p.run();
  assert.equal(codes.at(-1), 'SETTINGS_VERIFIED', codes.join('\n'));
  assert.equal(p.choices(), 1); assert.equal(p.opens(), 1);
  assert.equal(p.w.__flowgenTaskSettingsVerified.modelKey, 'omni1.2flash');
  assert.equal(p.generate(), 'GENERATE_CLICKED'); assert.equal(p.generate(), 'ALREADY_CLICKED'); assert.equal(p.sends(), 1);
});
test('Generate gate releases a still-focused prompt query box before clicking', () => {
  // Kotak tempat mengetik (query) tidak boleh tetap fokus/terbuka saat Generate.
  const p = drawer();
  assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED');
  const query = p.$('[role="textbox"][contenteditable="true"]');
  query.setAttribute('tabindex', '-1');
  query.focus();
  assert.equal(p.w.document.activeElement, query);
  assert.equal(p.generate(), 'GENERATE_CLICKED');
  assert.notEqual(p.w.document.activeElement, query, 'query box masih fokus setelah Generate');
  assert.equal(p.sends(), 1);
});
test('same flow supports Indonesian model-trigger label and unclassed linked popup', () => {
  const p = drawer({ triggerLabel: 'Pilih model', menuAttrs: 'class="new-popup"' });
  assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED'); assert.equal(p.generate(), 'GENERATE_CLICKED');
});
test('a click that closes the menu without applying the requested model is never success', () => {
  const p = drawer({ noChange: true }); const codes = p.run();
  assert.equal(codes.at(-1), 'MODEL_SELECTION_UNVERIFIED', codes.join('\n'));
  assert.equal(p.choices(), 4); assert.match(p.generate(), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('applied wrong-version model (1.20) is not accepted as 1.2', () => {
  const p = drawer({ after: 'Omni 1.20 Flash' });
  assert.equal(p.run().at(-1), 'MODEL_SELECTION_UNVERIFIED'); assert.match(p.generate(), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('missing exact model fails with the visible options, never falls back to a similar variant', () => {
  const p = drawer({ options: '<div role="option">Omni 1.2 Flash Lite</div><div role="option">Omni 1.2</div><div role="option">Veo 3.1 Lite</div>' });
  assert.equal(p.run().at(-1), 'INLINE_MODEL_NOT_FOUND'); assert.equal(p.choices(), 0);
  assert.match(p.w.__flowgenModelOptions, /veo 3.1 lite/); assert.equal(p.sends(), 0);
});
test('disabled exact model reports unavailable without clicking it', () => {
  const p = drawer({ options: '<div role="option" id="choice" aria-disabled="true">Omni 1.2 Flash</div>' });
  assert.equal(p.run().at(-1), 'MODEL_DISABLED'); assert.equal(p.choices(), 0); assert.equal(p.sends(), 0);
});
test('a pre-existing modelConfirmed boolean is not final verification', () => {
  const p = drawer();
  p.w.__flowgenSettingsState = { modelConfirmed: true };
  p.w.__flowgenTaskSettingsVerified = { task: defaults.task, type: 'video', model: wanted, modelKey: 'omni1.2flash', modelConfirmed: true };
  assert.match(p.generate(), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('task, type, page, anchor and lifetime changes invalidate a hidden-drawer receipt', () => {
  for (const change of [
    p => ({ task: 'another-task' }), p => ({ type: 'gambar' }),
    p => { p.dom.reconfigure({ url: 'https://flow.google.com/project/other' }); return {}; },
    p => { const el = p.$('#settings'); el.replaceWith(el.cloneNode(true)); return {}; },
    p => { p.advance(30001); return {}; }
  ]) {
    const p = drawer(); assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED');
    assert.match(p.generate(change(p)), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
  }
});
test('changing the observed family after verification or reopening settings invalidates the receipt', () => {
  for (const change of [p => { p.family().textContent = 'Veo 3.1 Lite'; }, p => { p.$('#settings').click(); p.close(); }]) {
    const p = drawer(); assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED'); change(p);
    assert.match(p.generate(), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
  }
});
test('Frames mode and its model both must be configured; model evidence is reacquired after upload delay', () => {
  const p = drawer(), data = { mode: 'frames' };
  assert.equal(p.run(data).at(-1), 'SETTINGS_VERIFIED');
  assert.equal(p.w.__flowgenTaskSettingsVerified.videoMode, 'frames');
  p.advance(45000); assert.match(p.generate(data), /^SETTINGS_VERIFY_WAIT/);
  p.w.__flowgenSettingsState = null; p.models.reset();
  assert.equal(p.run(data).at(-1), 'SETTINGS_VERIFIED'); assert.equal(p.generate(data), 'GENERATE_CLICKED');
});
test('inline composer uses exact same model picker and final gate (no substring matching)', () => {
  const p = page(composer('<button id="inline-model" aria-haspopup="listbox">Omni 1.1 Flash</button><button><mat-icon>crop_9_16</mat-icon></button><button>x1</button>'));
  p.$('#inline-model').addEventListener('click', () => {
    p.w.document.body.insertAdjacentHTML('beforeend', '<div role="listbox" id="menu"><div role="option" id="choice">Omni 1.2 Flash New</div></div>');
    p.$('#choice').addEventListener('click', () => { p.$('#inline-model').textContent = 'Omni 1.2 Flash New'; p.$('#menu').remove(); });
  });
  assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED_INLINE'); assert.equal(p.generate(), 'GENERATE_CLICKED');
});
test('already-selected inline image and Veo model choices still verify and generate', () => {
  for (const model of ['Nano banana 2.1', 'Nano banana 2 lite', 'Nano banana pro', 'Veo 3.1 lite']) {
    const p = page(composer(`<button aria-haspopup="menu">${model} New</button><button><mat-icon>crop_9_16</mat-icon></button><button>x1</button>`));
    const data = { model, type: model.startsWith('Nano') ? 'gambar' : 'video', duration: '', resolution: '' };
    const codes = p.run(data);
    assert.equal(codes.at(-1), 'SETTINGS_VERIFIED_INLINE', model + '\n' + codes.join('\n'));
    assert.equal(p.generate(data), 'GENERATE_CLICKED', model);
  }
});
test('unselected option text alone never proves a model and an open model popup cannot be sealed', () => {
  const p = page(composer('<button id="settings">Video · 720p · 10s x1</button>') + '<div role="listbox" id="menu"><div role="option" id="one">Omni 1.2 Flash</div></div>');
  assert.equal(p.models.inspect(p.ctx()).confirmed, false);
  p.$('#one').setAttribute('aria-selected', 'true'); assert.equal(p.models.inspect(p.ctx()).liveConfirmed, true);
  assert.equal(p.models.seal(p.ctx()), false); p.$('#menu').remove();
  assert.equal(p.models.seal(p.ctx()), true); assert.equal(p.models.verify(p.ctx()), true);
});
test('native ingress rejects stale video tasks, form migration occurs before task creation, and final gate uses helper', () => {
  assert.match(activity, /supportedModel\(taskModel, taskMotion\)/);
  assert.match(activity, /if \(!generationSubmitted && !validateVideoTaskModel\(\)\) return/);
  assert.match(activity, /modelPickerJs \+ script/g);
  assert.doesNotMatch(script('configureFlowSettings'), /wantedKey\.includes|k\.includes\(wantedKey\)|optText\(e\)\.includes/);
  assert.doesNotMatch(script('clickFlowGenerate'), /!configured\.modelConfirmed/);
  const form = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowGenerateScreen.kt', import.meta.url), 'utf8');
  assert.match(form, /val m = FlowVideoParams\.normalizeModel\(req\.model\)/);
  assert.match(form, /periksa|Periksa kembali parameter dan credit/);
});

test('model inspection and clicks refuse login/lookalike/HTTP pages', () => {
  for (const url of ['https://accounts.google.com/', 'https://flow.google.com.invalid/', 'http://flow.google.com/project/fixture']) {
    const p = page(composer('<button id="settings">Omni 1.2 Flash</button>'));
    p.dom.reconfigure({ url });
    assert.equal(p.models.inspect(p.ctx()).confirmed, false);
    assert.equal(p.models.click(p.$('#settings'), 'model'), false);
  }
});
test('nested button inherits selected state only from its exact model option', () => {
  const p = page(composer('<button id="settings">Video</button>') + '<div role="listbox" id="menu"><div role="option" aria-selected="true"><button id="one">Omni 1.2 Flash</button></div></div>');
  assert.equal(p.models.inspect(p.ctx()).liveConfirmed, true);
  assert.equal(p.models.pick(p.models.inspect(p.ctx()), wanted).el, p.$('#one'));
});
test('legacy direct menuitemradio models are verified by checked state, not by a click', () => {
  const p = page(composer(`<button id="settings" aria-label="Pemicu setelan">${summary}</button>`));
  p.$('#settings').addEventListener('click', () => {
    if (p.$('#panel')) { p.$('#panel').remove(); return; }
    p.w.document.body.insertAdjacentHTML('beforeend', '<div class="cdk-overlay-pane" id="panel"><button role="radio" aria-checked="true">Video</button><div role="menuitemradio" id="old" aria-checked="true">Veo 3.1 Lite</div><div role="menuitemradio" id="choice" aria-checked="false">Omni 1.2 Flash New</div></div>');
    p.$('#choice').addEventListener('click', () => { p.$('#old').setAttribute('aria-checked', 'false'); p.$('#choice').setAttribute('aria-checked', 'true'); });
  });
  const codes = p.run();
  assert.equal(codes.at(-1), 'SETTINGS_VERIFIED', codes.join('\n')); assert.equal(p.generate(), 'GENERATE_CLICKED');
});
test('drawer image summary still verifies supported Nano Banana variants', () => {
  for (const model of ['Nano banana 2.1', 'Nano banana 2 lite', 'Nano banana pro']) {
    const p = page(composer(`<button id="settings" aria-label="Settings trigger">🍌 ${model} New <mat-icon>crop_9_16</mat-icon> x1</button>`));
    const data = { type: 'gambar', model, resolution: '', duration: '' };
    const codes = p.run(data);
    assert.equal(codes.at(-1), 'SETTINGS_VERIFIED', model + '\n' + codes.join('\n'));
    assert.equal(p.generate(data), 'GENERATE_CLICKED');
  }
});
test('Veo drawer selection stays exact and retains its requested type', () => {
  const p = drawer({ options: '<button role="menuitemradio" id="choice">Veo 3.1 Lite New</button>', after: 'Veo 3.1 Lite New' });
  const data = { model: 'Veo 3.1 lite', resolution: '', duration: '' };
  assert.equal(p.run(data).at(-1), 'SETTINGS_VERIFIED');
  assert.equal(p.w.__flowgenTaskSettingsVerified.type, 'video'); assert.equal(p.generate(data), 'GENERATE_CLICKED');
});
test('ratio, resolution, duration and output are still applied after the new model is selected', () => {
  const p = drawer(), values = { ratio: '9:16', resolution: '360p', duration: '6', output: '2' };
  const update = () => { p.$('#settings').innerHTML = `Video · ${values.resolution} · ${values.duration}s <mat-icon>crop_${values.ratio.replace(':', '_')}</mat-icon> x${values.output}`; };
  update();
  p.$('#settings').addEventListener('click', () => {
    if (!p.$('#panel')) return;
    for (const [key, value, label] of [['ratio', '16:9', '16:9'], ['resolution', '720p', '720p'], ['duration', '10', '10s'], ['output', '1', 'x1']]) {
      const b = p.w.document.createElement('button'); b.setAttribute('role', 'radio'); b.textContent = label;
      b.addEventListener('click', () => { values[key] = value; b.setAttribute('aria-checked', 'true'); update(); });
      p.$('#panel').appendChild(b);
    }
  });
  const data = { ratio: '16:9' }, codes = p.run(data);
  assert.equal(codes.at(-1), 'SETTINGS_VERIFIED', codes.join('\n'));
  assert.deepEqual(values, { ratio: '16:9', resolution: '720p', duration: '10', output: '1' });
  assert.equal(p.generate(data), 'GENERATE_CLICKED');
});
test('a current exact Omni selection needs verification but no redundant model click', () => {
  const p = drawer({ current: 'Omni 1.2 Flash New' });
  assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED'); assert.equal(p.choices(), 0);
  assert.equal(p.generate(), 'GENERATE_CLICKED');
});

const referencePanel = readFileSync(new URL('./fixtures/google-flow-reference-settings.html', import.meta.url), 'utf8');
const localizedReferencePanel = readFileSync(new URL('./fixtures/google-flow-reference-settings-id.html', import.meta.url), 'utf8');
const localizedSummary = summary.replace('10s', '10 dtk');
const referenceTask = { motion: true, mode: 'ingredients', videos: 1, images: 1, names: ['motion-sample.mp4', 'character.jpg'] };
function lockedReference(options = {}) {
  const localized = options.locale === 'id', observedDuration = options.referenceDuration ?? 10;
  const currentSummary = (localized ? localizedSummary : summary).replace(/10(s| dtk)/, (_, unit) => observedDuration + unit);
  const initialOutput = options.initialOutput ?? (localized ? 1 : 4);
  const settingsLabel = localized ? 'Pemicu setelan' : 'Settings trigger';
  const generateButton = `<button type="submit" aria-label="${localized ? 'Mulai pembuatan' : 'Start creation'}">Generate</button>`;
  const warningButton = `<button id="warning" class="prompt-warning-button" aria-label="${localized ? 'Peringatan kredit tidak cukup' : 'Insufficient credits warning'}">info</button>`;
  const p = page(`<div class="base-prompt-box"><div class="prompt-box-body">
    <div class="prompt-top-row"><flow-ingredient-bar><div class="ingredient-bar-container">
      <flow-video-ingredient-chip><button aria-label="Ingredient" aria-busy="false"><img alt="Video ingredient image"><mat-icon>videocam</mat-icon></button></flow-video-ingredient-chip>
      <flow-image-ingredient-chip><button aria-label="Ingredient" aria-busy="false"><img alt="Ingredient image"></button></flow-image-ingredient-chip>
    </div></flow-ingredient-bar></div>
    <div role="textbox" contenteditable="true">${defaults.prompt}</div>
    <div class="bottom-controls"><div class="submit-controls">
      <button id="settings" aria-label="${settingsLabel}">${currentSummary.replace('x1', 'x' + initialOutput)}</button>
      ${initialOutput === 1 && !options.insufficient ? generateButton : warningButton}
    </div></div>
  </div></div>${localized ? localizedReferencePanel : referencePanel}`, options);
  const { w, $ } = p; let outputs = 0, nativeToken = '', nativeCredits = -1, nativeDuration = -1;
  // Representative ingredient-locked duration/quote; no original file or media.
  $('#ingredient-duration').textContent = localized ? `Durasi berdasarkan bahan · ${observedDuration} dtk` : `Length based on ingredient · ${observedDuration}s`;
  w.__flowgenReferencesVerified = true;
  const setOutput = n => {
    for (const count of [1, 4]) {
      const el = $('#reference-x' + count);
      el.setAttribute('aria-checked', String(n === count));
      el.parentElement.classList.toggle('mat-button-toggle-checked', n === count);
    }
    $('#settings').innerHTML = currentSummary.replace('x1', 'x' + n);
    $('#reference-cost span').textContent = String(n === 1 ? (options.cost ?? 30) : 120);
  };
  setOutput(initialOutput);
  $('#reference-x1').addEventListener('click', () => {
    outputs++;
    if (options.outputNoop) return;
    setOutput(1);
    if (!options.insufficient) {
      $('#warning')?.remove();
      if (!$('button[type="submit"]')) $('.submit-controls').insertAdjacentHTML('beforeend', generateButton);
    }
  });
  const close = () => $('#reference-settings-pane')?.remove();
  $('#settings').addEventListener('click', close);
  const ctx = extra => p.ctx({ ...referenceTask, ratio: defaults.ratio, resolution: defaults.resolution, duration: defaults.duration, output: 1, ...extra });
  const consent = () => {
    const q = w.__fgFlowVideo.proposal();
    assert.ok(q); assert.equal(q.modelVerified, false);
    const ok = w.__fgFlowVideo.approve(q.token, q.task);
    if (ok) { nativeToken = q.token; nativeCredits = q.credits; nativeDuration = q.duration; }
    return ok;
  };
  return { ...p, ctx, consent, outputs: () => outputs, close, video: w.__fgFlowVideo,
    generate: data => p.generate({ ...data, approvalToken: nativeToken, approvalCredits: nativeCredits, approvalDuration: nativeDuration }) };
}
test('nine-second ingredient lock quotes 9s/27 separately from requested 10s before any native consent', () => {
  const p = lockedReference({ locale: 'id', referenceDuration: 9, cost: 27 });
  const codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED', codes.join('\n'));
  assert.ok(codes.length < 12); assert.equal(p.outputs(), 0);
  assert.ok(!codes.includes('INLINE_DURATION_ACCEPTED')); assert.ok(!codes.includes('DURATION_CONTROL_WAIT'));
  const q = p.video.proposal(); assert.ok(q);
  assert.equal(q.requestedDuration, 10); assert.equal(q.duration, 9); assert.equal(q.durationSource, 'ingredient');
  assert.equal(q.credits, 27); assert.equal(q.modelVerified, false); assert.equal(q.output, 1);
  assert.equal(p.w.__flowgenSettingsState.durationAccepted, undefined);
  assert.equal(p.w.__flowgenTaskSettingsVerified, undefined);
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
const shorterReference = options => lockedReference({ locale: 'id', referenceDuration: 9, cost: 27, ...options });
function attachMotionFixture(p) {
  p.$('.base-prompt-box').insertAdjacentHTML('afterbegin', `<div class="prompt-top-row">
    <flow-video-ingredient-chip><button aria-busy="false"><img alt="Synthetic video reference"></button></flow-video-ingredient-chip>
    <flow-image-ingredient-chip><button aria-busy="false"><img alt="Synthetic image reference"></button></flow-image-ingredient-chip>
  </div>`);
  p.w.__flowgenReferencesVerified = true;
}
function showReferenceDuration(p, duration) {
  p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', duration + ' dtk');
  p.$('#ingredient-duration').textContent = `Durasi berdasarkan bahan · ${duration} dtk`;
}
test('9s is sealed as the approved duration, while the immutable task still requests 10s', () => {
  const p = shorterReference(); assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.equal(p.consent(), true); assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
  const v = p.w.__flowgenTaskSettingsVerified;
  assert.equal(v.duration, '9'); assert.equal(v.requestedDuration, '10'); assert.equal(v.durationSource, 'ingredient');
  assert.equal(v.modelConfirmed, false); assert.equal(v.modelSelection, 'flow-reference');
  assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
  assert.equal(p.generate(referenceTask), 'ALREADY_CLICKED|flow-reference'); assert.equal(p.sends(), 1);
  assert.equal(p.ctx().duration, '10'); assert.equal(p.outputs(), 0);
});
test('English ingredient-duration lock follows the same 9s/27 consent path', () => {
  const p = shorterReference({ locale: 'en', initialOutput: 1 });
  assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.equal(p.video.proposal().requestedDuration, 10); assert.equal(p.video.proposal().duration, 9);
  assert.equal(p.consent(), true); assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
  assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference'); assert.equal(p.sends(), 1);
});
test('cancel/reset leaves a shorter-duration proposal unapproved and sends nothing', () => {
  const p = shorterReference(); p.run(referenceTask); const q = p.video.proposal(); assert.ok(q);
  p.video.reset(); assert.equal(p.video.proposal(), null); assert.equal(p.video.approve(q.token, q.task), false);
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('a page-only 9s approval and correct token/cost cannot substitute for native duration consent', () => {
  const p = shorterReference(); p.run(referenceTask); const q = p.video.proposal(); assert.ok(q);
  assert.equal(p.video.approve(q.token, q.task), true); // intentionally no native callback
  assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/);
  for (const approvalDuration of [undefined, -1, 0, 8, 10, 11]) {
    const code = p.w.eval(script('clickFlowGenerate', { ...referenceTask, approvalToken: q.token, approvalCredits: q.credits, approvalDuration }));
    assert.match(code, /^SETTINGS_VERIFY_WAIT/, String(approvalDuration));
  }
  assert.equal(p.sends(), 0);
});
test('changing pending duration at the same price invalidates the original proposal', () => {
  const p = shorterReference(); p.run(referenceTask); const q = p.video.proposal(); assert.ok(q);
  showReferenceDuration(p, 8); // quote deliberately remains 27, not a price-derived duration
  assert.equal(p.video.approve(q.token, q.task), false); assert.equal(p.sends(), 0);
});
test('changing approved duration at the same price blocks both open and sealed receipts', () => {
  for (const sealed of [false, true]) {
    const p = shorterReference(); p.run(referenceTask); const q = p.video.proposal();
    const durationNode = p.$('#ingredient-duration'); assert.equal(p.consent(), true);
    if (sealed) assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
    p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', '8 dtk');
    durationNode.textContent = 'Durasi berdasarkan bahan · 8 dtk';
    assert.equal(p.video.approved(p.ctx()), false);
    assert.equal(p.video.verify(p.ctx(), q.token, q.credits, 9), false);
    assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
  }
});
test('detached duration source is an invalidation source, never permission to silently re-quote', () => {
  const p = shorterReference(); p.run(referenceTask);
  const node = p.$('#ingredient-duration'); assert.equal(p.consent(), true); p.run(referenceTask);
  node.textContent = 'Durasi berdasarkan bahan · 8 dtk'; // summary remains 9s
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('duration changes restart the stable-snapshot interval even when cost and references are identical', () => {
  const p = shorterReference(), step = () => p.video.prepare(p.ctx(), p.models.inspect(p.ctx()));
  assert.equal(step(), 'REFERENCE_SETTINGS_WAIT'); p.advance(400); showReferenceDuration(p, 8);
  assert.equal(step(), 'REFERENCE_SETTINGS_WAIT'); p.advance(399);
  assert.equal(step(), 'REFERENCE_SETTINGS_WAIT'); assert.equal(p.video.proposal(), null);
  p.advance(1); assert.equal(step(), 'REFERENCE_MODEL_APPROVAL_REQUIRED'); assert.equal(p.video.proposal().duration, 8);
  assert.equal(p.video.proposal().credits, 27); assert.equal(p.sends(), 0);
});
test('a missing intermediate lock cannot count as a continuously stable snapshot', () => {
  const p = shorterReference(), step = () => p.video.prepare(p.ctx(), p.models.inspect(p.ctx()));
  assert.equal(step(), 'REFERENCE_SETTINGS_WAIT'); p.advance(400);
  p.$('#ingredient-duration').textContent = 'Durasi berdasarkan bahan · menunggu';
  assert.equal(step(), 'REFERENCE_PARAMETERS_WAIT'); showReferenceDuration(p, 9);
  assert.equal(step(), 'REFERENCE_SETTINGS_WAIT'); assert.equal(p.video.proposal(), null);
});
test('only matching whole-second ingredient durations within the unchanged ten-second cap can be proposed', () => {
  for (const duration of [1, 6, 8, 9, 10]) {
    const p = shorterReference({ referenceDuration: duration, cost: 120 });
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())).values.duration, duration);
  }
  for (const duration of [0, -1, 11, 20, 99, 9.5, 'unknown']) {
    const p = shorterReference({ referenceDuration: duration });
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null, String(duration));
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
test('different requested duration, model, mode, output or task context cannot borrow shorter-duration consent', () => {
  for (const extra of [{ duration: '9' }, { duration: '20' }, { motion: false }, { type: 'gambar' },
    { model: 'Veo 3.1 lite' }, { mode: 'frames' }, { output: 2 }, { videos: 0 }, { images: 2 }]) {
    const p = shorterReference(), ctx = p.ctx(extra);
    assert.equal(p.video.readLock(ctx, p.models.inspect(ctx)), null);
  }
  for (const extra of [{ task: 'different-task' }, { duration: '9' }, { output: 2 }, { mode: 'frames' }]) {
    const p = shorterReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
    assert.match(p.generate({ ...referenceTask, ...extra }), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
  }
});
test('a bare or hidden duration, mismatched lock/summary or selectable duration cannot authorize adaptation', () => {
  for (const change of [
    p => { p.$('#ingredient-duration').textContent = 'Durasi · 9 dtk'; },
    p => { p.$('#ingredient-duration').hidden = true; },
    p => { p.$('#ingredient-duration').setAttribute('aria-hidden', 'true'); },
    p => { p.$('#ingredient-duration').textContent = 'Durasi berdasarkan bahan · 10 dtk'; },
    p => { p.$('#settings').innerHTML = localizedSummary; },
    p => p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<span>Durasi berdasarkan bahan · 8 dtk</span>'),
    p => p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<button role="radio" aria-checked="false">10 dtk</button>')
  ]) {
    const p = shorterReference(); change(p);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
test('a shorter lock still requires exact ratio, resolution, x1, ready references and a visible unique quote', () => {
  for (const change of [
    p => { p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', '9 dtk').replace('720p', '360p'); },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', '9 dtk').replace('crop_9_16', 'crop_16_9'); },
    p => { p.$('#reference-x4').setAttribute('aria-checked', 'true'); },
    p => { p.$('#localized-frames').setAttribute('aria-checked', 'true'); },
    p => { p.w.__flowgenReferencesVerified = false; },
    p => p.$('flow-video-ingredient-chip').remove(),
    p => { p.$('flow-image-ingredient-chip button').setAttribute('aria-busy', 'true'); },
    p => p.$('#reference-cost').remove(),
    p => { p.$('#reference-cost').hidden = true; },
    p => p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<span>Pembuatan akan menggunakan 30 kredit</span>'),
    p => p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<button aria-label="Pilih model">Omni 1.20 Flash</button>')
  ]) {
    const p = shorterReference(); change(p);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null); assert.equal(p.sends(), 0);
  }
  const p = shorterReference({ insufficient: true });
  assert.equal(p.run(referenceTask).at(-1), 'INSUFFICIENT_CREDITS'); assert.equal(p.video.proposal(), null);
});
test('shorter-duration consent expires, requires the same references/quote and never permits a forced retry', () => {
  for (const change of [
    p => p.advance(30001),
    p => { const chip = p.$('flow-video-ingredient-chip'); chip.replaceWith(chip.cloneNode(true)); },
    p => p.dom.reconfigure({ url: 'https://flow.google.com/project/another-fixture' }),
    p => { p.w.__fgInspect = () => ({ ok: false, forceable: true }); }
  ]) {
    const p = shorterReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
    change(p); assert.notEqual(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference'); assert.equal(p.sends(), 0);
  }
  for (const sealed of [false, true]) {
    const p = shorterReference(); p.run(referenceTask); const q = p.video.proposal(), quote = p.$('#reference-cost span');
    if (sealed) { assert.equal(p.consent(), true); p.run(referenceTask); }
    quote.textContent = '30';
    if (sealed) assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/);
    else assert.equal(p.video.approve(q.token, q.task), false);
    assert.equal(p.sends(), 0);
  }
});
test('Motion never silently uses an unchangeable 9s duration even with exact model identity', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p); p.$('#settings').innerHTML = summary.replace('10s', '9s');
  const codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'MOTION_DURATION_UNVERIFIED', codes.join('\n'));
  assert.ok(!codes.includes('INLINE_DURATION_ACCEPTED')); assert.equal(p.w.__flowgenSettingsState.durationAccepted, undefined);
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('a stale checked 10s option cannot overrule a 9s Motion summary or cause endless duration polling', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p); p.$('#settings').innerHTML = summary.replace('10s', '9s'); p.open();
  p.$('#panel').insertAdjacentHTML('beforeend', '<button role="radio" aria-checked="true">10s</button>');
  const codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'MOTION_DURATION_UNVERIFIED'); assert.ok(codes.length < 24);
  assert.equal(p.w.__flowgenSettingsState.durationAccepted, undefined); assert.equal(p.sends(), 0);
});
test('Motion can still select a real 10s control and verify the actual updated summary', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p); p.$('#settings').innerHTML = summary.replace('10s', '9s'); p.open();
  p.$('#panel').insertAdjacentHTML('beforeend', '<button id="duration-choice" role="radio" aria-checked="false">10s</button>');
  p.$('#duration-choice').addEventListener('click', () => {
    p.$('#duration-choice').setAttribute('aria-checked', 'true'); p.$('#settings').innerHTML = summary;
  });
  assert.equal(p.run(referenceTask).at(-1), 'SETTINGS_VERIFIED'); assert.equal(p.video.proposal(), null);
  assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED'); assert.equal(p.sends(), 1);
});
test('pre-upload Motion defers an unreadable panel duration to after reference upload instead of failing', () => {
  // Skenario pengguna nyata: ringkasan Flow masih menampilkan durasi awal (8s)
  // karena video gerakan BELUM terunggah — tugas tidak boleh gagal sebelum bahan.
  const p = drawer({ current: wanted }); attachMotionFixture(p);
  p.w.__flowgenReferencesVerified = false; // pra-unggah: referensi belum terverifikasi
  p.$('#settings').innerHTML = summary.replace('10s', '8s');
  const codes = p.run({ ...referenceTask, prepareMotion: true });
  assert.equal(codes.at(-1), 'MOTION_SETTINGS_PREPARED', codes.join('\n'));
  assert.equal(p.w.__flowgenSettingsState.durationAccepted, undefined);
  assert.equal(p.w.__flowgenTaskSettingsVerified, undefined);
  assert.equal(p.sends(), 0);
});
test('pre-upload Motion with a stale checked10s option prepares instead of polling to a false failure', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p);
  p.w.__flowgenReferencesVerified = false; // pra-unggah: referensi belum terverifikasi
  p.$('#settings').innerHTML = summary.replace('10s', '8s');
  p.open();
  p.$('#panel').insertAdjacentHTML('beforeend', '<button role="radio" aria-checked="true">10s</button>');
  const codes = p.run({ ...referenceTask, prepareMotion: true });
  assert.equal(codes.at(-1), 'MOTION_SETTINGS_PREPARED', codes.join('\n'));
  assert.ok(codes.length < 24, codes.join('\n'));
  assert.equal(p.sends(), 0);
});
test('a deferred Motion duration is re-checked strictly after the reference upload', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p);
  p.w.__flowgenReferencesVerified = false; // pra-unggah: referensi belum terverifikasi
  p.$('#settings').innerHTML = summary.replace('10s', '8s');
  assert.equal(p.run({ ...referenceTask, prepareMotion: true }).at(-1), 'MOTION_SETTINGS_PREPARED');
  // Sesi berikutnya: motionSettingsPrepared=true → prepareMotionJson=false dan
  // referensi sudah terverifikasi; ringkasan tetap8s → durasi gagal keras.
  p.w.__flowgenReferencesVerified = true;
  const codes = p.run({ ...referenceTask, prepareMotion: false });
  assert.equal(codes.at(-1), 'MOTION_DURATION_UNVERIFIED', codes.join('\n'));
  assert.equal(p.sends(), 0);
});
test('inline Motion without readable duration cannot silently claim a ten-second task', () => {
  const p = page(composer(`<button aria-haspopup="menu">${wanted}</button><button><mat-icon>crop_9_16</mat-icon></button><button>x1</button>`));
  assert.equal(p.run(referenceTask).at(-1), 'MOTION_DURATION_UNVERIFIED'); assert.equal(p.sends(), 0);
});
test('final Motion Generate gate checks duration independently of exact model proof', () => {
  const p = drawer({ current: wanted }); attachMotionFixture(p); assert.equal(p.run(referenceTask).at(-1), 'SETTINGS_VERIFIED');
  p.$('#settings').innerHTML = wanted + ' ' + summary.replace('10s', '9s');
  assert.equal(p.models.seal(p.ctx()), true); // even a fresh exact-model proof is not duration consent
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT\|durasi Motion/); assert.equal(p.sends(), 0);
});
test('duration diagnostics are allowlisted numbers/reason, with APK version and no approval token in inspection', () => {
  const p = shorterReference(); showReferenceDuration(p, 8); p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', '9 dtk');
  const ctx = p.ctx({ task: 'synthetic-private-task' });
  assert.equal(p.video.readLock(ctx, p.models.inspect(ctx)), null);
  assert.deepEqual(JSON.parse(JSON.stringify(p.video.diagnostic())),
    { requestedDuration: 10, observedDuration: 9, ingredientDuration: 8, reason: 'DURATION_LOCK_MISMATCH' });
  const inspect = activity.split('private fun inspectFlowUploadDom()')[1].split('private fun')[0];
  assert.match(inspect, /appVersion: \$appVersionJson, appVersionCode: \$appVersionCode/);
  assert.match(inspect, /referenceSettings: window\.__fgFlowVideo && typeof window\.__fgFlowVideo\.diagnostic === 'function'/);
  const proposal = inspect.split('referenceModelProposal:')[1].split('settingsState:')[0];
  assert.match(proposal, /requestedDuration: p\.requestedDuration/); assert.doesNotMatch(proposal, /p\.token/);
});
test('native duration consent is explicit, RAM-only and separate from requested input and submitted audit evidence', () => {
  const request = activity.split('private fun requestReferenceModelApproval()')[1].split('private fun configureFlowSettings')[0];
  assert.match(request, /quote\.optInt\("requestedDuration", -1\) == taskDuration\.toIntOrNull\(\)/);
  assert.match(request, /quote\.optString\("durationSource"\) == "ingredient"/);
  assert.match(request, /credits, observedDuration\)/);
  assert.match(request, /referenceConsentDuration = observedDuration/);
  assert.match(request, /setNegativeButton\("Batal"/); assert.match(request, /setPositiveButton\("Gunakan setelan Flow"/);
  assert.doesNotMatch(request, /taskDuration\s*=/);
  const persist = activity.split('private fun persistTaskState()')[1].split('private fun createGenerationHistory()')[0];
  assert.doesNotMatch(persist, /referenceConsentDuration|referenceConsentToken/);
  assert.match(persist, /referenceFlowDuration/); assert.match(persist, /put\("requested_duration", taskDuration\)/);
  assert.match(persist, /put\("provider_duration", referenceFlowDuration\)/);
  assert.equal((activity.match(/\.put\("duration", recordedTaskDuration\)/g) || []).length, 4);
  assert.doesNotMatch(activity, /\.put\("duration", taskDuration\)/);
  const clear = activity.split('private fun clearReferenceConsent(')[1].split('private fun requestReferenceModelApproval')[0];
  assert.match(clear, /referenceConsentDuration = -1/);
  const result = activity.split('"REFERENCE_SETTINGS_VERIFIED" -> {')[1].split('"OUTPUT_AMBIGUOUS"')[0];
  assert.match(result, /referenceConsentTask != taskId \|\| referenceConsentToken\.isBlank\(\)/);
  assert.match(result, /browserResumed && batchIndex < 0, referenceConsentCredits, referenceConsentDuration/);
  const generate = activity.split('private fun clickFlowGenerate(')[1].split('private fun verifyGenerationStarted')[0];
  assert.match(generate, /val dispatchReferenceDuration = if \(dispatchReferenceToken\.isNotBlank\(\)\) referenceConsentDuration else -1/);
  assert.match(generate, /val approvalDurationJson = dispatchReferenceDuration\.toString\(\)/);
  const callback = generate.split('generateResult@{ raw ->')[1];
  assert.match(callback, /taskId != dispatchTask \|\| batchGeneration != dispatchBatch/);
  assert.equal((callback.match(/referenceFlowDuration = dispatchReferenceDuration/g) || []).length, 2);
  assert.equal((callback.match(/referenceFlowQuotedCredits = dispatchReferenceCredits/g) || []).length, 2);
  assert.doesNotMatch(callback, /referenceConsentDuration|referenceConsentCredits/);
  assert.match(script('clickFlowGenerate'), /Video\.verify\(videoContext, "", -1, -1\)/);
});
test('Indonesian reference-only shape: selected Bahan at x1/30 reaches consent, not 21 failed waits', () => {
  const p = lockedReference({ locale: 'id' });
  assert.equal(p.models.inspect(p.ctx()).unobservable, true);
  assert.deepEqual(JSON.parse(JSON.stringify(p.video.summary(p.$('#settings')))),
    { output: 1, ratio: '9:16', resolution: '720p', duration: 10, video: true });
  const codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED', codes.join('\n'));
  assert.ok(codes.length < 12); assert.equal(p.outputs(), 0);
  assert.equal(p.w.__flowgenSettingsState.modelTries, 0);
  assert.equal(p.w.__flowgenSettingsState.modeAccepted, 'ingredients');
  assert.equal(p.video.proposal().credits, 30);
  assert.equal(p.video.proposal().modelVerified, false);
  assert.equal(p.w.__flowgenModelDiagnostic.observed, '');
  assert.equal(p.w.__flowgenTaskSettingsVerified, undefined);
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
for (const unit of ['dtk', 'detik']) {
  test(`Indonesian ${unit} settings require simulated native consent and record an unknown model for one submit`, () => {
    const p = lockedReference({ locale: 'id' });
    p.$('#settings').innerHTML = localizedSummary.replace('dtk', unit);
    p.$('#ingredient-duration').textContent = `Durasi berdasarkan bahan · 10 ${unit}`;
    assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
    assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
    assert.equal(p.consent(), true);
    assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
    const verified = p.w.__flowgenTaskSettingsVerified;
    assert.equal(verified.modelConfirmed, false); assert.equal(verified.modelKey, '');
    assert.equal(verified.modelSelection, 'flow-reference'); assert.equal(verified.duration, '10');
    assert.equal(verified.videoMode, 'ingredients'); assert.equal(verified.outputToken, 'x1');
    assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
    assert.equal(p.generate(referenceTask), 'ALREADY_CLICKED|flow-reference');
    assert.equal(p.outputs(), 0); assert.equal(p.sends(), 1);
  });
}
test('localized x4 is still reduced to x1 before quoting 30 credits, with no model guess', () => {
  const p = lockedReference({ locale: 'id', initialOutput: 4 });
  const codes = p.run(referenceTask);
  assert.equal(codes[0], 'OUTPUT_SET'); assert.equal(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.equal(p.outputs(), 1); assert.equal(p.video.proposal().credits, 30);
  assert.equal(p.video.proposal().modelVerified, false); assert.equal(p.sends(), 0);
});
test('localized remaining credit warning is terminal, never accepted as an unknown-model proposal', () => {
  const p = lockedReference({ locale: 'id', insufficient: true });
  assert.equal(p.run(referenceTask).at(-1), 'INSUFFICIENT_CREDITS');
  assert.equal(p.video.proposal(), null); assert.equal(p.outputs(), 0); assert.equal(p.sends(), 0);
});
test('localized approval called by the page alone cannot replace the native consent callback', () => {
  const p = lockedReference({ locale: 'id' }); p.run(referenceTask);
  const q = p.video.proposal(); assert.ok(q);
  assert.equal(p.video.approve(q.token, q.task), true);
  assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('known Ingredients labels match whole visible selected text, with icons, case and whitespace ignored', () => {
  for (const label of ['Bahan', '  BAHAN\u00a0\n', 'Ingredients', 'Ingredient', 'Material', 'Materials']) {
    const p = lockedReference({ locale: 'id' });
    p.$('#localized-ingredients .toggle-text').textContent = label;
    assert.ok(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), label);
  }
});
test('duration prose or an unselected/hidden/missing Bahan control cannot prove Ingredients mode', () => {
  for (const change of [
    p => { p.$('#localized-ingredients').setAttribute('aria-checked', 'false'); p.$('#localized-ingredients').parentElement.classList.remove('mat-button-toggle-checked'); },
    p => { p.$('#localized-ingredients').hidden = true; },
    p => { p.$('#localized-ingredients').parentElement.setAttribute('aria-hidden', 'true'); },
    p => { p.$('#localized-ingredients').style.opacity = '0'; },
    p => p.$('#localized-ingredients').remove(),
    p => { p.$('#localized-ingredients .toggle-text').textContent = 'Bahan tambahan'; },
    p => { p.$('#localized-ingredients .toggle-text').textContent = 'Bahan / Frame'; },
    p => { p.$('#localized-ingredients .toggle-text').textContent = 'No ingredients'; }
  ]) {
    const p = lockedReference({ locale: 'id' }); change(p);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
    assert.equal(p.video.prepare(p.ctx(), p.models.inspect(p.ctx())), 'REFERENCE_PARAMETERS_WAIT');
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
for (const label of ['Gambar', 'Image', 'Frame', 'Frames', 'Bingkai']) {
  test(`a selected conflicting ${label} mode rejects a localized Video/Bahan lock`, () => {
    const p = lockedReference({ locale: 'id' });
    const control = p.$(/gambar|image/i.test(label) ? '#localized-image' : '#localized-frames');
    control.querySelector('.toggle-text').textContent = label;
    control.setAttribute('aria-checked', 'true');
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  });
}
test('localized exact parameters, visible cost and verified reference counts remain mandatory', () => {
  for (const change of [
    p => { p.$('#ingredient-duration').textContent = 'Durasi berdasarkan bahan · 6 dtk'; },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('10 dtk', '6 dtk'); },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('crop_9_16', 'crop_16_9'); },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('720p', '360p'); },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('x1', 'x10'); },
    p => { p.$('#reference-x4').setAttribute('aria-checked', 'true'); },
    p => { p.$('#reference-x1').setAttribute('aria-checked', 'false'); p.$('#reference-x1').parentElement.classList.remove('mat-button-toggle-checked'); },
    p => p.$('#reference-cost').remove(),
    p => { p.$('#reference-cost').hidden = true; },
    p => { p.$('#reference-cost span').textContent = 'tidak diketahui'; },
    p => p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<span>Pembuatan akan menggunakan 60 kredit</span>'),
    p => { p.w.__flowgenReferencesVerified = false; },
    p => p.$('flow-video-ingredient-chip').remove(),
    p => p.$('flow-image-ingredient-chip').remove(),
    p => { const chip = p.$('flow-image-ingredient-chip'); chip.after(chip.cloneNode(true)); },
    p => { p.$('flow-video-ingredient-chip button').setAttribute('aria-busy', 'true'); }
  ]) {
    const p = lockedReference({ locale: 'id' }); change(p);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
test('localized consent does not bypass a wrong, ambiguous or merely unselected model selector', () => {
  for (const html of [
    '<button aria-label="Pilih model">Omni 1.20 Flash</button>',
    '<button aria-label="Pilih model">Omni 1.1 Flash</button>',
    '<button aria-label="Pilih model">Veo 3.1 Lite</button>',
    '<button aria-label="Pilih model">Model</button>',
    '<div role="listbox"><button role="option">Omni 1.2 Flash</button></div>',
    '<button aria-label="Pilih model">Omni 1.2 Flash</button><button aria-label="Pilih model">Veo 3.1 Lite</button>'
  ]) {
    const p = lockedReference({ locale: 'id' });
    p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', html);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
test('localized native consent remains task/quote/reference bound and expires before a paid action', () => {
  for (const afterApproval of [false, true]) for (const change of [
    p => { p.advance(300001); return {}; },
    p => { p.dom.reconfigure({ url: 'https://flow.google.com/project/other' }); return {}; },
    p => { p.$('#settings').innerHTML = localizedSummary.replace('720p', '360p'); return {}; },
    p => { const chip = p.$('flow-video-ingredient-chip'); chip.replaceWith(chip.cloneNode(true)); return {}; },
    p => { p.$('flow-image-ingredient-chip img').setAttribute('src', 'synthetic-changed-reference'); return {}; },
    p => { p.video.reset(); return {}; }
  ]) {
    const p = lockedReference({ locale: 'id' }); p.run(referenceTask);
    const q = p.video.proposal(); assert.ok(q);
    assert.equal(p.video.approve(q.token, 'other-task'), false);
    if (afterApproval) { assert.equal(p.consent(), true); p.run(referenceTask); }
    change(p);
    if (afterApproval) assert.notEqual(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
    else assert.equal(p.video.approve(q.token, q.task), false);
    assert.equal(p.sends(), 0);
  }
  const p = lockedReference({ locale: 'id' }); p.run(referenceTask);
  const q = p.video.proposal(); assert.ok(q);
  p.$('#reference-cost span').textContent = '60';
  assert.equal(p.video.approve(q.token, q.task), false); assert.equal(p.sends(), 0);
});
test('localized fixture contains only sanitized UI structure and declares its reconstructed tail', () => {
  assert.doesNotMatch(localizedReferencePanel, /https?:\/\/|Signature=|Expires=|<img|contenteditable/);
  assert.match(localizedReferencePanel, /representative reconstructions/);
  assert.match(localizedReferencePanel, /Durasi berdasarkan bahan · 10 dtk/);
  assert.match(localizedReferencePanel, /Pembuatan akan menggunakan <span>30<\/span> kredit/);
});
test('supplied reference-only shape: x4/120 is reduced to x1 before missing-model handling', () => {
  const p = lockedReference(), codes = p.run(referenceTask);
  assert.equal(codes[0], 'OUTPUT_SET', codes.join('\n'));
  assert.equal(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED', codes.join('\n'));
  assert.equal(p.outputs(), 1); assert.ok(codes.length < 12);
  assert.equal(p.w.__flowgenSettingsState.modelTries, 0);
  assert.equal(p.video.summary(p.$('#settings')).output, 1);
  assert.equal(p.video.proposal().credits, 30);
  assert.equal(p.w.__flowgenModelDiagnostic.observed, '');
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('no silent model alias: only explicit approval permits reference settings, marked unverified model', () => {
  const p = lockedReference(); assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.equal(p.consent(), true);
  const codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'REFERENCE_SETTINGS_VERIFIED', codes.join('\n'));
  assert.equal(p.w.__flowgenTaskSettingsVerified.modelConfirmed, false);
  assert.equal(p.w.__flowgenTaskSettingsVerified.modelKey, '');
  assert.equal(p.w.__flowgenTaskSettingsVerified.modelSelection, 'flow-reference');
  assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
  assert.equal(p.generate(referenceTask), 'ALREADY_CLICKED|flow-reference'); assert.equal(p.sends(), 1);
});
test('a no-op x1 control never falls back to x4 or changes requested count', () => {
  const p = lockedReference({ outputNoop: true }), codes = p.run(referenceTask);
  assert.equal(codes.at(-1), 'OUTPUT_SELECTION_UNVERIFIED');
  assert.equal(p.video.summary(p.$('#settings')).output, 4); assert.equal(p.video.proposal(), null);
  assert.equal(p.sends(), 0); assert.doesNotMatch(codes.join('\n'), /INLINE_OUTPUT_ACCEPTED/);
});
test('an insufficient-credit warning remaining at x1 is a terminal credit error, not model-not-found', () => {
  const p = lockedReference({ insufficient: true });
  assert.equal(p.run(referenceTask).at(-1), 'INSUFFICIENT_CREDITS');
  assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
});
test('a warning appearing again immediately before Generate blocks an approved reference task', () => {
  const p = lockedReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
  p.$('.submit-controls').insertAdjacentHTML('beforeend', '<button aria-label="Insufficient credits warning">info</button>');
  assert.equal(p.generate(referenceTask), 'INSUFFICIENT_CREDITS'); assert.equal(p.sends(), 0);
});
test('credit value never supplies a model identity: even a higher quote still requires explicit consent', () => {
  const p = lockedReference({ cost: 120 });
  assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.equal(p.video.proposal().credits, 120); assert.equal(p.video.proposal().modelVerified, false);
  assert.equal(p.models.inspect(p.ctx()).confirmed, false); assert.equal(p.sends(), 0);
});
test('missing cost, wrong lock duration, no video chip or unverified references cannot request consent', () => {
  for (const change of [
    p => p.$('#reference-cost').remove(), p => { p.$('#ingredient-duration').textContent = 'Length based on ingredient · 6s'; },
    p => p.$('flow-video-ingredient-chip').remove(), p => { p.w.__flowgenReferencesVerified = false; }
  ]) {
    const p = lockedReference(); change(p);
    const codes = p.run(referenceTask); assert.notEqual(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
    assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  }
});
test('reference-model exception is never available for images, Veo, non-Motion, wrong count or wrong mode', () => {
  for (const extra of [{ motion: false }, { model: 'Veo 3.1 lite' }, { type: 'gambar' }, { output: 4 }, { mode: 'frames' }]) {
    const p = lockedReference(); p.$('#reference-x1').click();
    const ctx = p.ctx(extra), state = p.models.inspect(ctx);
    assert.equal(p.video.readLock(ctx, state), null); assert.equal(p.sends(), 0);
  }
});
test('a visible model trigger with a wrong or unsupported model cannot be bypassed via reference consent', () => {
  const p = lockedReference();
  p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<button aria-label="Select model family">Omni 1.20 Flash</button>');
  p.$('#reference-x1').click();
  assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
});
test('approval requires correct one-task token; it expires and is invalidated by a changed quote', () => {
  for (const change of [
    p => p.advance(300001), p => { p.$('#reference-cost span').textContent = '60'; },
    p => p.dom.reconfigure({ url: 'https://flow.google.com/project/other' }),
    p => { p.$('#settings').innerHTML = summary.replace('x1', 'x4'); }
  ]) {
    const p = lockedReference(); p.run(referenceTask); const q = p.video.proposal();
    assert.equal(p.video.approve('wrong', q.task), false);
    assert.equal(p.video.approve(q.token, 'other-task'), false);
    change(p); assert.equal(p.video.approve(q.token, q.task), false); assert.equal(p.sends(), 0);
  }
});
test('changed or replaced reference chips invalidate pending consent and sealed authorization', () => {
  for (const afterApproval of [false, true]) for (const change of [
    p => { const chip = p.$('flow-video-ingredient-chip'); chip.replaceWith(chip.cloneNode(true)); },
    p => { p.$('flow-image-ingredient-chip img').setAttribute('src', 'synthetic-changed-reference'); },
    p => { p.$('flow-video-ingredient-chip button').setAttribute('aria-busy', 'true'); }
  ]) {
    const p = lockedReference(); p.run(referenceTask);
    if (afterApproval) { assert.equal(p.consent(), true); p.run(referenceTask); }
    change(p);
    if (afterApproval) assert.notEqual(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
    else { assert.equal(p.consent(), false); assert.equal(p.consent(), false, 'a consumed MutationObserver record must remain invalid'); }
    assert.equal(p.sends(), 0);
  }
});
test('sealed reference consent cannot survive expiry, page/anchor/task/parameter drift or reset', () => {
  for (const change of [
    p => { p.advance(30001); return {}; }, p => { p.video.reset(); return {}; },
    p => { const e = p.$('#settings'); e.replaceWith(e.cloneNode(true)); return {}; },
    p => { p.$('#settings').innerHTML = summary.replace('720p', '360p'); return {}; },
    () => ({ task: 'new-task' }), () => ({ ratio: '16:9' })
  ]) {
    const p = lockedReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
    assert.notEqual(p.generate({ ...referenceTask, ...change(p) }), 'GENERATE_CLICKED|flow-reference'); assert.equal(p.sends(), 0);
  }
});
test('Motion preparation can set x1 before upload without falsely verifying an absent model', () => {
  const p = lockedReference(); p.$('flow-ingredient-bar').remove(); p.w.__flowgenReferencesVerified = false;
  const codes = p.run({ ...referenceTask, prepareMotion: true });
  assert.equal(codes.at(-1), 'MOTION_SETTINGS_PREPARED', codes.join('\n'));
  assert.equal(p.outputs(), 1); assert.equal(p.w.__flowgenTaskSettingsVerified, undefined);
  assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
});
test('visible exact model continues normally without reference exception consent', () => {
  const p = drawer({ current: wanted });
  assert.equal(p.run(referenceTask).at(-1), 'SETTINGS_VERIFIED'); assert.equal(p.w.__fgFlowVideo.proposal(), null);
});
test('output matching is exact, checks leaf radios, and never lets x10 satisfy x1', () => {
  const p = page('<button id="s">Video · 720p · 10s x10</button><div id="o"><mat-button-toggle><button role="radio" id="one">x1</button></mat-button-toggle><button role="radio">x10</button></div>');
  assert.equal(p.w.__fgFlowVideo.summary(p.$('#s')).output, 10);
  assert.equal(p.w.__fgFlowVideo.outputChoice(Array.from(p.$('#o').querySelectorAll('*')), 1).el, p.$('#one'));
  p.$('#one').disabled = true;
  assert.equal(p.w.__fgFlowVideo.outputChoice(Array.from(p.$('#o').querySelectorAll('*')), 1).code, 'OUTPUT_DISABLED');
});
test('native integration keeps requested output immutable, displays native choice and records unobserved identity', () => {
  assert.match(activity, /isMotionReferenceTask && !motionSettingsPrepared/);
  assert.match(activity, /\.setPositiveButton\("Gunakan setelan Flow"/);
  assert.match(activity, /\.setNegativeButton\("Batal"/);
  assert.match(activity, /FlowReferencePolicy\.canOffer/);
  assert.match(activity, /\.put\("model", recordedTaskModel\)/);
  assert.doesNotMatch(script('configureFlowSettings'), /INLINE_OUTPUT_ACCEPTED/);
  assert.match(activity, /val allowRetryJson = \(!referenceFlowModelUsed\)\.toString\(\)/);
  assert.doesNotMatch(referencePanel, /https?:\/\/|Signature=|Expires=|<img|contenteditable/);
});
test('a page-only approval cannot stand in for native user consent', () => {
  const p = lockedReference(); p.run(referenceTask); const q = p.video.proposal();
  assert.equal(p.video.approve(q.token, q.task), true); // no native consent callback
  assert.equal(p.run(referenceTask).at(-1), 'REFERENCE_SETTINGS_VERIFIED');
  assert.match(p.generate(referenceTask), /^SETTINGS_VERIFY_WAIT/); assert.equal(p.sends(), 0);
});
test('approved reference task never force-clicks a covered Generate button', () => {
  const p = lockedReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
  p.w.__fgInspect = () => ({ ok: false, forceable: true });
  assert.equal(p.generate(referenceTask), 'INSPECTING'); assert.equal(p.sends(), 0);
});

test('already-verified references bypass preliminary upload preparation without losing x1 or the model gate', () => {
  const p = lockedReference();
  const codes = p.run({ ...referenceTask, prepareMotion: true });
  assert.equal(codes.at(-1), 'REFERENCE_MODEL_APPROVAL_REQUIRED');
  assert.ok(!codes.includes('MOTION_SETTINGS_PREPARED'));
  assert.equal(p.outputs(), 1); assert.equal(p.sends(), 0);
});
test('only visible selected controls and a visible unique quote can authorize reference settings', () => {
  for (const change of [
    p => { p.$('#reference-cost').style.display = 'none'; },
    p => { p.$('#reference-cost').setAttribute('aria-hidden', 'true'); },
    p => { p.$('#reference-x1').parentElement.hidden = true; },
    p => { p.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<span>Generating will use 40 credits</span>'); }
  ]) {
    const p = lockedReference(); p.$('#reference-x1').click(); change(p);
    assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
  }
});
test('aria-hidden ratio icons remain readable, conflicting ratio text does not', () => {
  const p = lockedReference(); p.$('#reference-x1').click();
  p.$('#settings mat-icon').setAttribute('aria-hidden', 'true');
  assert.equal(p.video.summary(p.$('#settings')).ratio, '9:16');
  assert.ok(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())));
  p.$('#settings').insertAdjacentHTML('beforeend', '<span>16:9</span>');
  assert.equal(p.video.summary(p.$('#settings')).ratio, '');
  assert.equal(p.video.readLock(p.ctx(), p.models.inspect(p.ctx())), null);
});
test('the native retry script also requires current exact identity, x1, Motion duration and no credit warning', () => {
  for (const [index, change] of [
    () => {}, p => p.models.reset(), p => { p.$('#settings').innerHTML = summary.replace('x1', 'x4'); },
    p => p.$('.base-prompt-box').insertAdjacentHTML('beforeend', '<button aria-label="Insufficient credits warning">info</button>')
  ].entries()) {
    const p = drawer(); assert.equal(p.run().at(-1), 'SETTINGS_VERIFIED');
    p.$('button[type="submit"]').setAttribute('data-flowgen-tap', 'tombol Generate');
    p.w.__fgGenState = () => ({ sinceSubmit: 6 });
    change(p);
    const result = p.w.eval(script('verifyGenerationStarted'));
    if (index === 0) assert.match(result, /^NATIVE_TAP/);
    else assert.equal(result, 'RETRY_NOT_VERIFIED');
  }
  for (const duration of ['10s', '9s', '', '8s 10s']) {
    const p = drawer(); attachMotionFixture(p);
    assert.equal(p.run(referenceTask).at(-1), 'SETTINGS_VERIFIED');
    p.$('button[type="submit"]').setAttribute('data-flowgen-tap', 'tombol Generate');
    p.w.__fgGenState = () => ({ sinceSubmit: 6 });
    p.$('#settings').innerHTML = summary.replace('10s', duration);
    // Isolate the independent duration check from model receipt invalidation.
    p.models.verify = () => true;
    const result = p.w.eval(script('verifyGenerationStarted', referenceTask));
    if (duration === '10s') assert.match(result, /^NATIVE_TAP/);
    else {
      assert.equal(result, 'RETRY_NOT_VERIFIED');
      assert.notEqual(p.w.__flowgenGenNativeRetry, true);
    }
    assert.equal(p.sends(), 0);
  }
});
test('reference-approved single submit cannot reach either legacy second-click path', () => {
  const p = lockedReference(); p.run(referenceTask); assert.equal(p.consent(), true); p.run(referenceTask);
  assert.equal(p.generate(referenceTask), 'GENERATE_CLICKED|flow-reference');
  p.$('button[type="submit"]').setAttribute('data-flowgen-tap', 'tombol Generate');
  p.w.__fgGenState = () => ({ sinceSubmit: 10 });
  assert.equal(p.w.eval(script('verifyGenerationStarted', { ...referenceTask, referenceApproved: true })), 'NOT_YET|10');
  assert.equal(p.sends(), 1);
});
test('native consent exposes required UI for regular hidden browsers, invalidates on pause/navigation and is never persisted', () => {
  const request = activity.split('private fun requestReferenceModelApproval()')[1].split('private fun configureFlowSettings')[0];
  assert.match(request, /setHeadlessHidden\(false\)/);
  assert.match(request, /browserResumed && batchIndex < 0/);
  assert.match(request, /referenceConsentEpoch != requestEpoch/);
  const pause = activity.split('override fun onPause()')[1].split('override fun onDestroy()')[0];
  assert.match(pause, /referenceConsentInterrupted = true/); assert.match(pause, /clearReferenceConsent\(\)/);
  const navigation = activity.split('override fun onPageStarted(')[1].split('override fun onPageFinished(')[0];
  assert.match(navigation, /clearReferenceConsent\(resetPage = false\)/);
  const persistence = activity.split('private fun persistTaskState()')[1].split('private fun createGenerationHistory()')[0];
  assert.doesNotMatch(persistence, /referenceConsentToken/);
  assert.match(persistence, /submittedExactModelVerified/);
  assert.doesNotMatch(activity, /taskOutputCount = observedOutputCount|taskOutputCount = detectedFailures/);
});

test('missing output menu never clicks a same-labelled button in unrelated page content', () => {
  const p = page(composer('<button id="settings" aria-label="Settings trigger">Video · 720p · 10s <mat-icon>crop_9_16</mat-icon> x4</button>') + '<article><button id="unrelated">x1</button></article>');
  let unrelated = 0; p.$('#unrelated').addEventListener('click', () => unrelated++);
  assert.equal(p.run().at(-1), 'OUTPUT_SELECTION_UNVERIFIED');
  assert.equal(unrelated, 0); assert.equal(p.sends(), 0);
});
test('output controls also refuse a forceable/covered target and duplicate x1 options', () => {
  const p = lockedReference({ covered: true }); p.run(referenceTask, 5);
  assert.equal(p.outputs(), 0); assert.equal(p.video.proposal(), null); assert.equal(p.sends(), 0);
  const q = lockedReference();
  q.$('flow-prompt-box-settings').insertAdjacentHTML('beforeend', '<button role="radio">x1</button>');
  assert.equal(q.run(referenceTask).at(-1), 'OUTPUT_AMBIGUOUS'); assert.equal(q.outputs(), 0);
});
