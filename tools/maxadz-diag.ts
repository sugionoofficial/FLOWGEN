// Diagnostik read-only MaxAdz: cek saldo poin + riwayat record terakhir per akun.
// Jalankan dari sandbox setelah kredensial diisi lewat env:
//   MAXADZ_EMAIL=... MAXADZ_PASSWORD=... MAXADZ_ACCOUNT_ID=1 ./deno run -A tools/maxadz-diag.ts
// Tidak memakai poin (hanya /auth/email/login, /points/balance, /creation/list).
const MX_BASE = "https://maxadz.com/api";
const H = { "content-type": "application/json", "X-Region": "GLOBAL", "Accept-Language": "id-ID" };
const email = Deno.env.get("MAXADZ_EMAIL") ?? "";
const password = Deno.env.get("MAXADZ_PASSWORD") ?? "";
if (!email || !password) { console.error("MAXADZ_EMAIL / MAXADZ_PASSWORD belum diisi"); Deno.exit(2); }

const login = await fetch(`${MX_BASE}/auth/email/login`, {
  method: "POST", headers: H, body: JSON.stringify({ email, password }),
});
const lj = await login.json();
const token = lj?.data?.accessToken ?? "";
console.log("login:", login.status, token ? "ok" : JSON.stringify(lj).slice(0, 300));
if (!token) Deno.exit(1);
const auth = { ...H, Authorization: `Bearer ${token}` };

const bal = await (await fetch(`${MX_BASE}/points/balance`, { headers: auth })).json();
console.log("balance:", JSON.stringify(bal).slice(0, 300));

for (const type of [2, 1]) {
  const res = await fetch(`${MX_BASE}/creation/list`, {
    method: "POST", headers: auth, body: JSON.stringify({ pageNum: 1, pageSize: 5, type }),
  });
  const j = await res.json();
  console.log(`list type=${type}:`, res.status, JSON.stringify(j).slice(0, 1200));
}
