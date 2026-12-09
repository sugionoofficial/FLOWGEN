// Shim `maxadz` — meneruskan setiap aksi ke fungsi yang menanganinya:
//   maxadz-gen   : submit, status, records, estimate
//   maxadz-tools : options, points, list, upload, video_info, video_frames,
//                  template_categories, templates, template_detail
//   maxadz-admin : accounts, create, send_code, save_session, set_active,
//                  delete, balance
//
// App (versi rilis) memanggil satu URL `functions/v1/maxadz`; pemisahan fungsi
// di server tidak boleh mengubah kontrak itu. Body + header Authorization
// diteruskan apa adanya supaya verifikasi JWT tetap dilakukan fungsi tujuan.

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

const GEN_ACTIONS = ["submit", "status", "records", "estimate"];
const TOOLS_ACTIONS = [
  "options",
  "points",
  "list",
  "upload",
  "video_info",
  "video_frames",
  "template_categories",
  "templates",
  "template_detail",
];

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

/** Nama fungsi tujuan untuk sebuah aksi (default: admin, mis. akun & saldo). */
function targetFor(action: string): string {
  if (GEN_ACTIONS.includes(action)) return "maxadz-gen";
  if (TOOLS_ACTIONS.includes(action)) return "maxadz-tools";
  return "maxadz-admin";
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method tidak didukung." }, 405);

  let body: Record<string, unknown> = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Body JSON tidak valid." }, 400);
  }

  const action = String(body?.action ?? "");
  const target = targetFor(action);
  const res = await fetch(`${SUPABASE_URL}/functions/v1/${target}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      apikey: anonKey || serviceKey,
      Authorization: req.headers.get("authorization") ?? "",
    },
    body: JSON.stringify(body),
  });
  return new Response(await res.text(), {
    status: res.status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
});
