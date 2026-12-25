// youtube-resolve — resolusi tautan YouTube menjadi URL media langsung di sisi server.
// Dipanggil aplikasi SEBELUM mencoba scraping situs unduh; tanpa scraping sama sekali.
//
// Body: { url } (tautan youtube.com/youtu.be apa pun — sudah dinormalisasi klien)
// Balasan: { ok, video_id, title, duration_s, formats: [{ url, height, width, fps,
//            mime, has_audio, has_video, quality }] }
// Format TANPA url langsung (signature cipher) dilewati — klien ANDROID/IOS InnerTube
// yang dipakai di sini menerbitkan URL langsung untuk sebagian besar video publik.

import { assertAccountActive } from "../_shared/account-status.ts";

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

export function extractVideoId(input: unknown): string | null {
  const raw = String(input ?? "").trim();
  if (/^[A-Za-z0-9_-]{6,20}$/.test(raw)) return raw;
  let m = /(?:youtu\.be\/|\/shorts\/|\/embed\/|\/live\/|\/v\/)([A-Za-z0-9_-]{6,20})/.exec(raw);
  if (m) return m[1];
  m = /[?&]v=([A-Za-z0-9_-]{6,20})/.exec(raw);
  return m ? m[1] : null;
}

export interface ResolvedFormat {
  url: string;
  height: number;
  width: number;
  fps: number;
  mime: string;
  has_audio: boolean;
  has_video: boolean;
  quality: string;
}

/** Ubah respons InnerTube player menjadi daftar format ber-URL langsung. */
export function pickMediaFormats(data: unknown): ResolvedFormat[] {
  const root = (data ?? {}) as Record<string, any>;
  const sd = root.streamingData ?? {};
  const out: ResolvedFormat[] = [];
  const seen = new Set<string>();
  const push = (f: any, muxed: boolean) => {
    const url = String(f?.url ?? "");
    if (!/^https?:/i.test(url) || seen.has(url)) return;
    const mime = String(f?.mimeType ?? "");
    const hasVideo = mime.startsWith("video/");
    const hasAudio = muxed || mime.startsWith("audio/");
    if (!hasVideo && !hasAudio) return;
    seen.add(url);
    const height = Number(f?.height ?? 0) || 0;
    const width = Number(f?.width ?? 0) || 0;
    out.push({
      url,
      height,
      width,
      fps: Number(f?.fps ?? 0) || 0,
      mime,
      has_audio: hasAudio,
      has_video: hasVideo,
      quality: String(f?.qualityLabel ?? (height ? `${height}p` : hasVideo ? "video" : "audio")),
    });
  };
  for (const f of Array.isArray(sd.formats) ? sd.formats : []) push(f, true);
  for (const f of Array.isArray(sd.adaptiveFormats) ? sd.adaptiveFormats : []) push(f, false);
  return out;
}

const CLIENTS = [
  {
    name: "ANDROID",
    version: "19.09.37",
    ua: "com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip",
    key: "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8",
    headerId: "3",
  },
  {
    name: "IOS",
    version: "19.09.3",
    ua: "com.google.ios.youtube/19.09.3 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;) gzip",
    key: "AIzaSyB-63vPrdThhKuerbB2N_l7Kwwcxj6yUAc",
    headerId: "5",
  },
];

async function queryClient(client: (typeof CLIENTS)[number], videoId: string) {
  const res = await fetch(`https://www.youtube.com/youtubei/v1/player?prettyPrint=false&key=${client.key}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "User-Agent": client.ua,
      "X-Youtube-Client-Name": client.headerId,
      "X-Youtube-Client-Version": client.version,
    },
    body: JSON.stringify({
      videoId,
      context: {
        client: {
          clientName: client.name,
          clientVersion: client.version,
          ...(client.name === "ANDROID" ? { androidSdkVersion: 30 } : {}),
          hl: "en",
          gl: "US",
        },
      },
      params: "CgIQBg==",
    }),
    signal: AbortSignal.timeout(20_000),
  });
  if (!res.ok) return { data: null, error: `YouTube ${client.name} merespons ${res.status}` };
  return { data: await res.json().catch(() => null), error: null };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  try {
    const auth = req.headers.get("authorization") ?? "";
    if (!auth.startsWith("Bearer ")) return json({ error: "Login diperlukan." }, 401);
    const supa = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
    const keys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
    const anon = keys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";
    const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
    const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const user = await fetch(`${supa}/auth/v1/user`, { headers: { apikey: anon, Authorization: auth } });
    const userId = user.ok ? String((await user.json().catch(() => null))?.id ?? "") : "";
    if (!userId) return json({ error: "Sesi login tidak valid." }, 401);
    const blocked = await assertAccountActive(supa, serviceKey, userId, json);
    if (blocked) return blocked;

    const body = await req.json().catch(() => null);
    const videoId = extractVideoId((body ?? {}).url);
    if (!videoId) return json({ error: "Tautan YouTube tidak dikenali." }, 400);

    let lastError = "";
    for (const client of CLIENTS) {
      const { data, error } = await queryClient(client, videoId);
      if (error) { lastError = error; continue; }
      const playability = data?.playabilityStatus;
      if (playability && playability.status && playability.status !== "OK") {
        const reason = String(playability?.reason ?? playability?.status ?? "tidak tersedia");
        return json({ error: `Video tidak dapat diakses (${reason}). Pastikan video bersifat publik.` }, 422);
      }
      const formats = pickMediaFormats(data);
      if (formats.length) {
        return json({
          ok: true,
          video_id: videoId,
          title: String(data?.videoDetails?.title ?? ""),
          duration_s: Number(data?.videoDetails?.lengthSeconds ?? 0) || 0,
          formats,
        });
      }
      lastError = `YouTube ${client.name} tidak mengembalikan URL media langsung.`;
    }
    return json({ error: lastError || "Resolusi video gagal. Coba lagi atau gunakan layanan web." }, 502);
  } catch (e) {
    console.error("youtube-resolve failed", e instanceof Error ? e.name : "unknown");
    return json({ error: "Resolusi video gagal. Periksa koneksi lalu coba lagi." }, 500);
  }
});
