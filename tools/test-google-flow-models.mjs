// Representative OFFLINE fixtures, not a claim about an authenticated/live Flow
// page. Executes the shipped helper AND the actual Kotlin-embedded settings /
// Generate scripts. No accounts, credentials, generation requests or credits.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../.cache/browser-test-deps/package.json', import.meta.url));
const { JSDOM } = require('jsdom');
const helper = readFileSync(new URL('../app/src/main/assets/google-flow/model-picker.js', import.meta.url), 'utf8');
const activity = readFileSync(new URL('../app/src/main/java/com/flowgen/ai/GoogleFlowBrowserActivity.kt', import.meta.url), 'utf8');
const wanted = 'Omni 1.2 flash';
const defaults = { task: 'task-1', model: wanted, type: 'video', ratio: '9:16', output: 1, duration: '10', resolution: '720p', mode: '', prompt: 'A flower moving in the wind' };
function script(method, overrides = {}) {
  const data = { ...defaults, ...overrides }, q = JSON.stringify;
  const vars = {
    taskJson: q(data.task), modelJson: q(data.model), typeJson: q(data.type), ratioJson: q(data.ratio), outputJson: String(data.output),
    durationJson: q(data.duration), resolutionJson: q(data.resolution), videoModeJson: q(data.mode),
    promptJson: q(data.prompt), namesJson: '[]', framesJs: 'false'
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
  for (const el of w.document.querySelectorAll('[type="submit"]')) el.addEventListener('click', () => sends++);
  const $ = s => w.document.querySelector(s);
  const ctx = (overrides = {}) => ({ task: defaults.task, type: defaults.type, model: wanted, settings: $('#settings'), inlineControls: $('.bottom-controls'), ...overrides });
  const configure = (data = {}) => { now += 400; return w.eval(script('configureFlowSettings', data)); };
  const generate = (data = {}) => w.eval(script('clickFlowGenerate', data));
  const run = (data = {}, limit = 100) => {
    const codes = [];
    for (let n = 0; n < limit; n++) {
      const code = configure(data); codes.push(code);
      if (/^SETTINGS_VERIFIED|^INLINE_MODEL_NOT_FOUND$|^MODEL_(DISABLED|AMBIGUOUS|SELECTION_UNVERIFIED)$/.test(code)) break;
    }
    return codes;
  };
  return { dom, w, $, ctx, models: w.__fgFlowModels, configure, generate, run, advance: ms => { now += ms; }, sends: () => sends };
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
