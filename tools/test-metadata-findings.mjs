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

// --- AIGC leftovers regression (30 Des 2026): markers hidden outside the
// usual EXIF/XMP spots must not survive cleaning. ---
import { deflateSync } from 'node:zlib';
const u32be = (n) => { const b = Buffer.alloc(4); b.writeUInt32BE(n); return b; };
const u32le = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
function pngChunk(type, data) {
  const payload = Buffer.concat([Buffer.from(type), data]);
  let crc = 0xffffffff;
  for (const b of payload) { crc ^= b; for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0); }
  return Buffer.concat([u32be(data.length), payload, u32be((crc ^ 0xffffffff) >>> 0)]);
}
function iccWithDesc(desc) {
  const data = Buffer.concat([Buffer.from('desc\0\0\0\0'), u32be(desc.length + 1), Buffer.from(desc + '\0')]);
  const off = 128 + 4 + 12;
  const prof = Buffer.alloc(128);
  prof.writeUInt32BE(off + data.length, 0);
  prof.write('acsp', 36);
  return Buffer.concat([prof, u32be(1), Buffer.from('desc'), u32be(off), u32be(data.length), data]);
}
const noMarker = (bytes) => assert.ok(!Buffer.from(bytes).toString('latin1').includes('AIGCMARK'), 'marker survived cleaning');

test('png: sPLT name, unknown chunk, iCCP desc and trailing data are cleaned', async () => {
  const bytes = Buffer.concat([
    png.subarray(0, -12),
    pngChunk('sPLT', Buffer.from('AIGCMARK\0\x08\x00\x01\x00\x02\x00\x03\x00\x04\x00\x01', 'latin1')),
    pngChunk('prVt', Buffer.from('AIGCMARK aigc')),
    pngChunk('iCCP', Buffer.concat([Buffer.from('AIGCMARK\0\0', 'latin1'), deflateSync(iccWithDesc('AIGCMARK generated by ai'))])),
    png.subarray(-12),
    Buffer.from('AIGCMARK trailing'),
  ]);
  const cleaned = await stripMediaMetadata(bytes, { fileName: 'x.png', mimeType: 'image/png' });
  noMarker(cleaned.cleanedBytes);
  assert.equal(cleaned.after.aiDetected, false);
});

test('jpeg: APP14 extra, ICC desc and trailing data after EOI are cleaned', async () => {
  // Minimal JPEG: SOI + APP0 + APP14 + APP2 ICC + SOS + entropy + EOI + trailing
  const seg = (m, data) => Buffer.concat([Buffer.from([0xff, m]), Buffer.from([(data.length + 2) >> 8, (data.length + 2) & 0xff]), data]);
  const bytes = Buffer.concat([
    Buffer.from([0xff, 0xd8]),
    seg(0xe0, Buffer.from('JFIF\0\x01\x01\0\0\x01\0\x01\0\0', 'latin1')),
    seg(0xee, Buffer.from('Adobe\0AIGCMARK aigc', 'latin1')),
    seg(0xe2, Buffer.concat([Buffer.from('ICC_PROFILE\0\x01\x01', 'latin1'), iccWithDesc('AIGCMARK generated by ai')])),
    seg(0xda, Buffer.from([1, 1, 0, 0, 63, 0])),
    Buffer.from([0x11, 0xff, 0x00, 0x22, 0xff, 0xd9]),
    Buffer.from('AIGCMARK trailing'),
  ]);
  const cleaned = await stripMediaMetadata(bytes, { fileName: 'x.jpg', mimeType: 'image/jpeg' });
  noMarker(cleaned.cleanedBytes);
});

test('webp: unknown chunk and ICC desc are cleaned, image chunk kept', async () => {
  const chunk = (t, data) => Buffer.concat([Buffer.from(t), u32le(data.length), data, data.length % 2 ? Buffer.from([0]) : Buffer.alloc(0)]);
  const body = Buffer.concat([
    chunk('VP8L', Buffer.from([0x2f, 0, 0, 0, 0])),
    chunk('AIGC', Buffer.from('AIGCMARK aigc label')),
    chunk('ICCP', iccWithDesc('AIGCMARK generated by ai')),
  ]);
  const bytes = Buffer.concat([Buffer.from('RIFF'), u32le(4 + body.length), Buffer.from('WEBP'), body]);
  const cleaned = await stripMediaMetadata(bytes, { fileName: 'x.webp', mimeType: 'image/webp' });
  noMarker(cleaned.cleanedBytes);
  assert.ok(Buffer.from(cleaned.cleanedBytes).toString('latin1').includes('VP8L'));
});

test('gif: plain text extension is cleaned', async () => {
  const sub = (data) => Buffer.concat([Buffer.from([data.length]), data, Buffer.from([0])]);
  const bytes = Buffer.concat([
    Buffer.from('GIF89a\x01\0\x01\0\x00\0\0', 'latin1'),
    Buffer.from([0x21, 0x01, 12]), Buffer.alloc(12), sub(Buffer.from('AIGCMARK aigc')),
    Buffer.from([0x3b]),
  ]);
  const cleaned = await stripMediaMetadata(bytes, { fileName: 'x.gif', mimeType: 'image/gif' });
  noMarker(cleaned.cleanedBytes);
});

test('mp4: free/skip boxes are cleaned, ftyp/mdat kept', async () => {
  const box = (t, data) => Buffer.concat([u32be(data.length + 8), Buffer.from(t, 'latin1'), data]);
  const bytes = Buffer.concat([
    box('ftyp', Buffer.from('isom\0\0\x02\0isomiso2', 'latin1')),
    box('free', Buffer.from('AIGCMARK aigc contentproducer')),
    box('skip', Buffer.from('AIGCMARK sora')),
    box('mdat', Buffer.from([0, 1, 2, 3])),
  ]);
  const cleaned = await stripMediaMetadata(bytes, { fileName: 'x.mp4', mimeType: 'video/mp4' });
  noMarker(cleaned.cleanedBytes);
  assert.ok(Buffer.from(cleaned.cleanedBytes).toString('latin1').includes('mdat'));
});

test('webm: Title and TrackName are scrubbed', async () => {
  const el = (id, data) => Buffer.concat([Buffer.from(id), Buffer.from([0x80 | data.length]), data]);
  const info = el([0x15, 0x49, 0xa9, 0x66], el([0x7b, 0xa9], Buffer.from('AIGCMARK title')));
  const tracks = el([0x16, 0x54, 0xae, 0x6b], el([0xae], el([0x53, 0x6e], Buffer.from('AIGCMARK track'))));
  const segment = Buffer.concat([Buffer.from([0x18, 0x53, 0x80, 0x67, 0xff]), info, tracks]);
  const ebml = el([0x1a, 0x45, 0xdf, 0xa3], el([0x42, 0x86], Buffer.from([1])));
  const cleaned = await stripMediaMetadata(Buffer.concat([ebml, segment]), { fileName: 'x.webm', mimeType: 'video/webm' });
  noMarker(cleaned.cleanedBytes);
});

test('heic/avif are refused instead of corrupted by the mp4 cleaner', async () => {
  const box = (t, data) => Buffer.concat([u32be(data.length + 8), Buffer.from(t, 'latin1'), data]);
  const bytes = Buffer.concat([
    box('ftyp', Buffer.from('heic\0\0\0\0heicmif1', 'latin1')),
    box('meta', Buffer.concat([Buffer.alloc(4), box('iinf', Buffer.from('AIGCMARK'))])),
    box('mdat', Buffer.alloc(8)),
  ]);
  await assert.rejects(() => stripMediaMetadata(bytes, { fileName: 'x.heic', mimeType: 'image/heic' }), /belum didukung/);
});

// --- Detail metadata panel: file bersih tetap menampilkan detail teknis ---
test('mp4 detail: android meta tags, brands and AIGC absence are reported', async () => {
  const box = (t, data) => Buffer.concat([u32be(data.length + 8), Buffer.from(t, 'latin1'), data]);
  const mvhd = box('mvhd', Buffer.concat([
    Buffer.alloc(4), u32be(3786820551), u32be(3786820551), u32be(1000), u32be(30210), Buffer.alloc(80),
  ]));
  const keyEntry = (name) => Buffer.concat([u32be(name.length + 8), Buffer.from('mdta'), Buffer.from(name)]);
  const keys = box('keys', Buffer.concat([Buffer.alloc(4), u32be(2),
    keyEntry('com.android.version'), keyEntry('com.video.file.type')]));
  const dataAtom = (type, val) => box('data', Buffer.concat([u32be(type), u32be(0), val]));
  const ilst = box('ilst', Buffer.concat([
    box('\x00\x00\x00\x01', dataAtom(1, Buffer.from('16'))),
    box('\x00\x00\x00\x02', dataAtom(67, Buffer.alloc(8))),
  ]));
  const hdlr = box('hdlr', Buffer.concat([Buffer.alloc(4), u32be(0), Buffer.from('mdta'), Buffer.alloc(12)]));
  // meta gaya muxer Android: tanpa header version/flags
  const meta = box('meta', Buffer.concat([hdlr, keys, ilst]));
  const bytes = Buffer.concat([
    box('ftyp', Buffer.from('mp42\0\0\0\0isommp42', 'latin1')),
    box('mdat', Buffer.alloc(16)),
    box('moov', Buffer.concat([mvhd, meta])),
  ]);
  const scan = await scanMediaMetadata(bytes, { fileName: 'video.mp4', mimeType: 'video/mp4' });
  const rows = Object.fromEntries(scan.detail.map((r) => [r.label, r.value]));
  assert.equal(rows['Brand utama'], 'mp42');
  assert.equal(rows['Brand kompatibel'], 'isom, mp42');
  assert.equal(rows['Durasi'], '30,21 detik');
  assert.equal(rows['com.android.version'], '16');
  assert.equal(rows['com.video.file.type'], '0');
  assert.equal(rows['GPS / lokasi'], 'tidak ada');
  assert.equal(rows['Penanda AI ditemukan'], 'tidak ada');
  assert.equal(scan.aiDetected, false);
  // detail bertahan melewati compact + merge (jalur engine/Kotlin)
  const { compactScanSummary } = await import(`data:text/javascript;base64,${Buffer.from(source).toString('base64')}`);
  const merged = buildBinaryOnlyScan(compactScanSummary(scan), 'offline');
  assert.ok(merged.detail.some((r) => r.label === 'com.android.version' && r.value === '16'));
});

test('png detail: dimensions and chunks are reported for a clean file', async () => {
  const scan = await scanMediaMetadata(png, { fileName: 'x.png', mimeType: 'image/png' });
  const rows = Object.fromEntries(scan.detail.map((r) => [r.label, r.value]));
  assert.equal(rows['Dimensi'], '1×1');
  assert.match(rows['Chunk'], /IHDR/);
  assert.equal(rows['Penanda AI ditemukan'], 'tidak ada');
});
