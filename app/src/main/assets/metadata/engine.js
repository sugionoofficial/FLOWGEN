// FLOWGEN Metadata Engine — berjalan di WebView tersembunyi.
//
// Memakai mediaMetadata.js BLEA apa adanya agar alur scan & pembersihan
// metadata identik dengan BLEA-AI (MetadataCheckPage.jsx + metadataJobs.js):
//   scan     → scanMediaMetadata + compactScanSummary + extractVisualFrames
//   finalize → mergeAiScanFindings / buildBinaryOnlyScan (sama seperti worker BLEA)
//   clean    → stripMediaMetadata (≤20 MB seperti worker, >20 MB asParts seperti browser BLEA)
// Kotlin berkomunikasi lewat window.FlowGenMeta (JavascriptInterface).
import {
  METADATA_WORKER_PROCESS_MAX_BYTES,
  buildBinaryOnlyScan,
  compactScanSummary,
  mergeAiScanFindings,
  scanMediaMetadata,
  stripMediaMetadata,
} from './mediaMetadata.js';

const bridge = window.FlowGenMeta;
const state = { inputId: '', bytes: null, fileName: '', mimeType: '', binarySummary: null, mediaKind: 'image' };

function reply(reqId, payload) {
  try {
    bridge.onResult(String(reqId), JSON.stringify(payload));
  } catch (err) {
    console.error('FlowGenMeta reply failed', err);
  }
}

function errText(err) {
  return String(err?.message || err || 'Terjadi kesalahan.');
}

async function loadInput(inputId) {
  if (state.inputId === inputId && state.bytes) return state.bytes;
  const res = await fetch(`/metadata-input/${encodeURIComponent(inputId)}`, { cache: 'no-store' });
  if (!res.ok) throw new Error(`Tidak dapat membaca file (${res.status}).`);
  const bytes = new Uint8Array(await res.arrayBuffer());
  state.inputId = inputId;
  state.bytes = bytes;
  return bytes;
}

// ---- Disalin dari BLEA src/auth/MetadataCheckPage.jsx ----------------------

function drawToJpegDataUrl(source, width, height, maxDim = 960) {
  if (typeof document === 'undefined' || !width || !height) return '';
  const scale = Math.min(1, maxDim / Math.max(width, height));
  const targetW = Math.max(1, Math.round(width * scale));
  const targetH = Math.max(1, Math.round(height * scale));
  const canvas = document.createElement('canvas');
  canvas.width = targetW;
  canvas.height = targetH;
  const ctx = canvas.getContext?.('2d');
  if (!ctx) return '';
  ctx.drawImage(source, 0, 0, targetW, targetH);
  const dataUrl = canvas.toDataURL('image/jpeg', 0.84);
  return /^data:image\/jpeg;base64,[a-z0-9+/=]+$/i.test(dataUrl) ? dataUrl : '';
}

async function extractVisualFrames(file, mediaKind) {
  if (typeof window === 'undefined' || typeof document === 'undefined' || typeof URL.createObjectURL !== 'function') {
    return [];
  }
  const probeCanvas = document.createElement('canvas');
  if (!probeCanvas?.getContext?.('2d')) {
    return [];
  }
  const objectUrl = URL.createObjectURL(file);
  try {
    if (mediaKind === 'image') {
      const ImgCtor = typeof window?.Image === 'function' ? window.Image : null;
      if (!ImgCtor) return [];
      return await new Promise((resolve) => {
        const timer = setTimeout(() => resolve([]), 3500);
        const img = new ImgCtor();
        img.onload = () => {
          clearTimeout(timer);
          try {
            const url = drawToJpegDataUrl(img, img.naturalWidth || img.width, img.naturalHeight || img.height, 960);
            resolve(url ? [url] : []);
          } catch {
            resolve([]);
          }
        };
        img.onerror = () => {
          clearTimeout(timer);
          resolve([]);
        };
        img.src = objectUrl;
      });
    }

    return await new Promise((resolve) => {
      const video = document.createElement('video');
      if (!video || typeof video.addEventListener !== 'function') {
        resolve([]);
        return;
      }
      let settled = false;
      const finish = (frames) => {
        if (settled) return;
        settled = true;
        clearTimeout(overallTimer);
        resolve(frames);
      };
      const overallTimer = setTimeout(() => finish([]), 4500);

      video.muted = true;
      video.playsInline = true;
      video.preload = 'auto';
      video.onerror = () => finish([]);
      video.onloadeddata = async () => {
        try {
          const w = video.videoWidth || 640;
          const h = video.videoHeight || 360;
          const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
          const points = dur >= 1.2 ? [dur * 0.12, dur * 0.5, dur * 0.85] : [0];
          const frames = [];
          for (const sec of points) {
            if (dur > 0 && typeof video.currentTime === 'number') {
              await new Promise((resSeek) => {
                const seekTimer = setTimeout(resSeek, 900);
                const onSeeked = () => {
                  clearTimeout(seekTimer);
                  video.removeEventListener('seeked', onSeeked);
                  resSeek();
                };
                video.addEventListener('seeked', onSeeked);
                try {
                  video.currentTime = Math.min(Math.max(0, sec), Math.max(0, dur - 0.05));
                } catch {
                  clearTimeout(seekTimer);
                  resSeek();
                }
              });
            }
            const frameUrl = drawToJpegDataUrl(video, w, h, 720);
            if (frameUrl && !frames.includes(frameUrl)) frames.push(frameUrl);
          }
          finish(frames);
        } catch {
          finish([]);
        }
      };
      video.src = objectUrl;
    });
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

// ---- API untuk Kotlin ---------------------------------------------------------

// Langkah 1 handleScan BLEA: baca struktur biner + ekstrak frame visual.
window.__fgMetaScan = async (reqId, inputId, fileName, mimeType) => {
  let report = null;
  try {
    const bytes = await loadInput(inputId);
    state.fileName = fileName;
    state.mimeType = mimeType;
    report = await scanMediaMetadata(bytes, { fileName, mimeType });
    if (!report.supported) {
      reply(reqId, { ok: false, supported: false, error: report.error || 'Format file tidak didukung.' });
      return;
    }
    const binarySummary = compactScanSummary(report);
    state.binarySummary = binarySummary;
    state.mediaKind = report.mediaKind;
    const file = new Blob([bytes], { type: mimeType || report.mimeType || '' });
    let frames = [];
    try {
      frames = await extractVisualFrames(file, report.mediaKind);
    } catch {
      frames = [];
    }
    reply(reqId, {
      ok: true,
      supported: true,
      mediaKind: report.mediaKind,
      mimeType: report.mimeType || mimeType || '',
      fileSize: bytes.length,
      binaryScan: binarySummary,
      frames,
    });
  } catch (err) {
    reply(reqId, { ok: false, supported: Boolean(report?.supported), error: `Gagal memindai file: ${errText(err)}` });
  }
};

// Langkah 2: gabungkan respons edge function metadata-scan — sama seperti
// handleMetadataScan (worker) + handleScan (halaman) BLEA.
window.__fgMetaFinalize = (reqId, aiResponse, transportError) => {
  const binarySummary = state.binarySummary || {};
  try {
    const data = aiResponse && typeof aiResponse === 'object' ? aiResponse : null;
    if (data?.ok && !data.ai_skipped) {
      const scan = mergeAiScanFindings(binarySummary, data.parsed, {
        provider: data.ai?.provider,
        model: data.ai?.model,
        mode: data.ai?.mode,
        fallback: Boolean(data.ai?.fallback),
        framesAnalyzed: Number(data.frames_analyzed || 0),
      });
      reply(reqId, { scan, warning: '' });
      return;
    }
    if (data?.ok && data.ai_skipped) {
      const scan = buildBinaryOnlyScan(binarySummary, data.ai_skip_reason);
      reply(reqId, { scan, warning: scan.aiSkipReason || data.ai_skip_reason || '' });
      return;
    }
    // Endpoint AI gagal total → tetap lanjut dengan pemindai container biner.
    const reason = String(transportError || data?.error || data?.message || '');
    const scan = buildBinaryOnlyScan(binarySummary, reason);
    reply(reqId, { scan, warning: reason || 'Model AI tidak dapat dihubungi.' });
  } catch (err) {
    const scan = buildBinaryOnlyScan(binarySummary, errText(err));
    reply(reqId, { scan, warning: errText(err) });
  }
};

function blobToBase64(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const s = String(reader.result || '');
      const comma = s.indexOf(',');
      resolve(comma >= 0 ? s.slice(comma + 1) : '');
    };
    reader.onerror = () => reject(reader.error || new Error('Gagal membaca hasil bersih.'));
    reader.readAsDataURL(blob);
  });
}

// Langkah 3 handleRemove BLEA: hapus metadata secara lossless lalu kirim hasil
// ke Kotlin per potongan.
window.__fgMetaClean = async (reqId, inputId, fileName, mimeType) => {
  try {
    const bytes = await loadInput(inputId);
    const asParts = bytes.length > METADATA_WORKER_PROCESS_MAX_BYTES;
    const stripped = await stripMediaMetadata(bytes, { fileName, mimeType, asParts });
    const cleanMime = stripped.mimeType || mimeType || 'application/octet-stream';
    const cleanBlob = new Blob(
      stripped.cleanedChunks && stripped.cleanedChunks.length ? stripped.cleanedChunks : [stripped.cleanedBytes],
      { type: cleanMime },
    );
    const CHUNK = 1024 * 1024;
    if (!bridge.beginOutput(String(reqId))) throw new Error('Tidak dapat menyiapkan file hasil.');
    for (let off = 0; off < cleanBlob.size; off += CHUNK) {
      const b64 = await blobToBase64(cleanBlob.slice(off, Math.min(cleanBlob.size, off + CHUNK)));
      if (!bridge.writeOutput(String(reqId), b64)) throw new Error('Gagal menulis file hasil bersih.');
    }
    reply(reqId, {
      ok: true,
      removedCount: stripped.removedCount,
      removedChunks: stripped.removedChunks,
      cleanedSize: cleanBlob.size,
      originalSize: stripped.originalSize,
      mimeType: cleanMime,
      ext: stripped.ext || '',
      mediaKind: stripped.mediaKind,
      before: compactScanSummary(stripped.before),
      after: compactScanSummary(stripped.after),
    });
  } catch (err) {
    reply(reqId, { ok: false, error: errText(err) });
  }
};

window.__fgMetaReset = () => {
  state.inputId = '';
  state.bytes = null;
  state.binarySummary = null;
};

try {
  bridge.ready();
} catch (err) {
  console.error('FlowGenMeta bridge missing', err);
}
