import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';

// Load the shipped WebView module as ESM without changing Android asset names.
const source = await readFile(new URL('../app/src/main/assets/metadata/mediaMetadata.js', import.meta.url), 'utf8');
const { mergeAiScanFindings, buildBinaryOnlyScan, scanMediaMetadata, stripMediaMetadata } =
  await import(`data:text/javascript;base64,${Buffer.from(source).toString('base64')}`);

const photoshop = { tag: 'EXIF Software', value: 'Adobe Photoshop', category: 'metadata', reason: 'Software edit gambar yang sering digunakan bersama AI' };
const ai = { ai_detected: true, detected_models: ['Midjourney', 'DALL-E'], metadata_tags_to_remove: [photoshop] };
const binary = (entries = []) => ({ format: 'mp4', mediaKind: 'video', entries });

test('screenshot: invented EXIF tag is not advertised as removable', () => {
  const scan = mergeAiScanFindings(binary(), ai);
  assert.equal(scan.aiDetected, true);
  assert.equal(scan.removable, false);
  assert.equal(scan.visualOnlyWarning, true);
  assert.equal(scan.removableEntriesCount, 0);
  assert.equal(scan.entries.length, 1);
  assert.equal(scan.entries[0].willRemove, false);
  assert.match(scan.entries[0].location, /tidak terverifikasi/);
});

test('verified binary metadata enables removal even alongside visual AI findings', () => {
  const scan = mergeAiScanFindings(binary([{ key: 'Software', value: 'Adobe Photoshop' }]), {
    ...ai, metadata_tags_to_remove: [photoshop, { tag: 'Watermark', category: 'visual', value: 'Midjourney' }],
  });
  assert.equal(scan.removable, true);
  assert.equal(scan.visualOnlyWarning, false);
  assert.equal(scan.removableEntriesCount, 1);
  assert.deepEqual(scan.entries.map(e => e.willRemove), [true, false]);
});

test('unmatched AI metadata suggestions stay unverified even when other real tags exist', () => {
  const scan = mergeAiScanFindings(binary([{ key: 'Title', value: 'Holiday' }]), ai);
  assert.deepEqual(scan.entries.map(e => e.willRemove), [true, false]);
  assert.equal(scan.removableEntriesCount, 1);
});

test('visual-only detection without suggested tags never enables a no-op removal', () => {
  const scan = mergeAiScanFindings(binary(), { ai_detected: true, visual_assessment: 'Terlihat seperti AI' });
  assert.equal(scan.visualOnlyWarning, true);
  assert.equal(scan.removable, false);
  assert.deepEqual(scan.entries, []);
});

test('binary-only fallback retains removal for standard metadata without AI', () => {
  const scan = buildBinaryOnlyScan(binary([{ key: 'Title', value: 'Holiday' }]), 'AI offline');
  assert.equal(scan.removable, true);
  assert.equal(scan.aiDetected, false);
  assert.equal(scan.aiSkipped, true);
  assert.equal(buildBinaryOnlyScan(binary()).removable, false);
});

// Real 1x1 PNG, with a tEXt chunk inserted before IEND (valid CRC).
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aV1cAAAAASUVORK5CYII=', 'base64');
function textChunk(text) {
  const payload = Buffer.from(`tEXtSoftware\0${text}`);
  let crc = 0xffffffff;
  for (const b of payload) {
    crc ^= b;
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
  }
  const length = Buffer.alloc(4);
  length.writeUInt32BE(payload.length - 4);
  const checksum = Buffer.alloc(4);
  checksum.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
  return Buffer.concat([length, payload, checksum]);
}

test('real embedded tag is removable and actually stripped, unlike AI-only suggestions', async () => {
  const bytes = Buffer.concat([png.subarray(0, -12), textChunk('Adobe Photoshop'), png.subarray(-12)]);
  const opts = { fileName: 'photo.png', mimeType: 'image/png' };
  const before = await scanMediaMetadata(bytes, opts);
  const merged = mergeAiScanFindings(before, ai);
  assert.equal(merged.removable, true);
  assert.equal(merged.removableEntriesCount, 1);
  assert.equal(merged.entries[0].willRemove, true);
  const cleaned = await stripMediaMetadata(bytes, opts);
  assert.equal(cleaned.ok, true);
  assert.equal(cleaned.after.totalEntries, 0);
  assert.deepEqual(Buffer.from(cleaned.cleanedBytes), png);
  const after = mergeAiScanFindings(cleaned.after, ai);
  assert.equal(after.removable, false);
  assert.equal(after.entries[0].willRemove, false);
});
