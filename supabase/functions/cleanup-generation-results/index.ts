const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const adminKey = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const allowedCallerKey = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";
// Dedicated scheduler token (vault: flowgen_cleanup_token). When configured,
// the public publishable key alone can no longer invoke this function.
const cleanupToken = Deno.env.get("CLEANUP_TOKEN") ?? "";

const adminHeaders: Record<string, string> = {
  apikey: adminKey,
  Authorization: "Bearer " + adminKey,
  "Content-Type": "application/json",
};

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return Response.json({ error: "Method not allowed" }, { status: 405 });
  }
  if (!SUPABASE_URL || !adminKey || !allowedCallerKey) {
    return Response.json({ error: "Supabase function secrets are unavailable" }, { status: 500 });
  }
  const providedToken = req.headers.get("x-flowgen-cleanup-token") ?? "";
  // Fail-closed: CLEANUP_TOKEN terpasang di produksi dan cron mengirimnya;
  // publishable key publik tidak lagi cukup untuk memanggil cleanup.
  const authorized = cleanupToken.length > 0 && providedToken === cleanupToken;
  if (!authorized) {
    return Response.json({ error: "Unauthorized" }, { status: 401 });
  }

  const now = new Date();
  const cutoff = now.toISOString();
  const query = new URLSearchParams({
    select: "id,user_id,metadata",
    status: "in.(success,failed,processing,cancelled)",
    limit: "100",
  });
  query.set("metadata->>expires_at", "lt." + cutoff);

  const listResponse = await fetch(
    SUPABASE_URL + "/rest/v1/generation_history?" + query.toString(),
    { headers: adminHeaders },
  );
  if (!listResponse.ok) {
    const detail = await listResponse.text();
    console.error("Unable to list expired generation rows", listResponse.status, detail.slice(0, 500));
    return Response.json({ error: "Unable to list expired generation rows" }, { status: 502 });
  }

  const rows = await listResponse.json() as Array<{
    id: string;
    user_id: string;
    metadata: Record<string, unknown> | null;
  }>;

  let expired = 0;
  const failures: Array<{ id: string; error: string }> = [];

  for (const row of rows) {
    const metadata = row.metadata ?? {};
    const rawPaths = metadata.storage_paths;
    const paths = Array.isArray(rawPaths)
      ? rawPaths.filter((path): path is string =>
          typeof path === "string" &&
          path.startsWith(row.user_id + "/") &&
          !path.split("/").some((part) => part === "..")
        )
      : [];

    if (paths.length > 0) {
      const deleteResponse = await fetch(
        SUPABASE_URL + "/storage/v1/object/generation-results",
        {
          method: "DELETE",
          headers: adminHeaders,
          body: JSON.stringify({ prefixes: paths }),
        },
      );
      if (!deleteResponse.ok) {
        const detail = await deleteResponse.text();
        failures.push({ id: row.id, error: "Storage delete failed: " + detail.slice(0, 300) });
        continue;
      }
    }

    const updatedMetadata = {
      ...metadata,
      storage_paths: [],
      expired_at: now.toISOString(),
    };
    const updateResponse = await fetch(
      SUPABASE_URL + "/rest/v1/generation_history?id=eq." + encodeURIComponent(row.id),
      {
        method: "PATCH",
        headers: { ...adminHeaders, Prefer: "return=minimal" },
        body: JSON.stringify({
          status: "expired",
          result_urls: [],
          metadata: updatedMetadata,
        }),
      },
    );
    if (!updateResponse.ok) {
      const detail = await updateResponse.text();
      failures.push({ id: row.id, error: "History update failed: " + detail.slice(0, 300) });
      continue;
    }
    expired += 1;
  }

  return Response.json({
    ok: failures.length === 0,
    checked: rows.length,
    expired,
    failures,
    cutoff,
  });
});
