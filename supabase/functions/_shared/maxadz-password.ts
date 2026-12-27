// Enkripsi password akun MaxAdz bersama (at-rest di maxadz_accounts).
//
// Model akun bersama tidak berubah: yang berubah hanya penyimpanannya.
// Password tidak lagi disimpan plaintext; kolom `password_encrypted` berisi
// AES-256-GCM dengan IV acak per baris, format `enc:v1:<iv b64>:<ct b64>`.
// Kunci 32 byte (base64) hidup HANYA di secret edge function
// MAXADZ_PASSWORD_ENCRYPTION_KEY — bukan di database, bukan di repo — jadi
// dump database atau kebocoran service-role saja tidak cukup untuk membaca
// password pool. Dekripsi hanya terjadi di server (edge function) sesaat
// sebelum login ke MaxAdz; nilai plaintext tidak pernah dikirim ke klien.
//
// `password_fingerprint` adalah HMAC-SHA256 password dengan kunci yang sama,
// dipakai jalur import untuk memeriksa kesamaan password antar-akun tanpa
// mendekripsi apa pun di SQL.
//
// Kehilangan kunci = password pool tidak bisa didekripsi dan harus diinput
// ulang lewat Admin Center. Cadangan kunci disimpan owner di luar Supabase.

const ENV_KEY = "MAXADZ_PASSWORD_ENCRYPTION_KEY";
const PREFIX = "enc:v1:";

function keyMaterial(explicit?: string): Uint8Array {
  const raw = explicit ??
    (globalThis as { Deno?: { env: { get: (n: string) => string | undefined } } })
      .Deno?.env.get(ENV_KEY) ??
    "";
  if (!raw) {
    throw new Error(
      "Kunci enkripsi password MaxAdz belum terpasang di server. Hubungi admin.",
    );
  }
  let bytes: Uint8Array;
  try {
    bytes = Uint8Array.from(atob(raw.trim()), (c) => c.charCodeAt(0));
  } catch {
    throw new Error("Kunci enkripsi password MaxAdz tidak valid di server.");
  }
  if (bytes.length !== 32) {
    throw new Error("Kunci enkripsi password MaxAdz tidak valid di server.");
  }
  return bytes;
}

const b64 = (bytes: Uint8Array): string =>
  btoa(String.fromCharCode(...bytes));
const unb64 = (text: string): Uint8Array =>
  Uint8Array.from(atob(text), (c) => c.charCodeAt(0));

async function aesKey(explicit?: string): Promise<CryptoKey> {
  return await crypto.subtle.importKey(
    "raw",
    keyMaterial(explicit) as BufferSource,
    { name: "AES-GCM" },
    false,
    ["encrypt", "decrypt"],
  );
}

/** Enkripsi password untuk disimpan; string kosong tetap kosong. */
export async function encryptMaxAdzPassword(
  plain: string,
  key?: string,
): Promise<string> {
  if (!plain) return "";
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = new Uint8Array(
    await crypto.subtle.encrypt(
      { name: "AES-GCM", iv: iv as BufferSource },
      await aesKey(key),
      new TextEncoder().encode(plain),
    ),
  );
  return `${PREFIX}${b64(iv)}:${b64(ct)}`;
}

/**
 * Dekripsi nilai tersimpan. Nilai tanpa prefix `enc:v1:` dianggap plaintext
 * lama (masa transisi sebelum kolom plaintext dihapus) dan dikembalikan
 * apa adanya; string kosong tetap kosong.
 */
export async function decryptMaxAdzPassword(
  stored: string | null | undefined,
  key?: string,
): Promise<string> {
  const value = stored ?? "";
  if (!value) return "";
  if (!value.startsWith(PREFIX)) return value;
  const [, , ivB64, ctB64] = value.split(":");
  if (!ivB64 || !ctB64) {
    throw new Error("Password MaxAdz tersimpan rusak. Input ulang di Admin Center.");
  }
  try {
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(ivB64) as BufferSource },
      await aesKey(key),
      unb64(ctB64) as BufferSource,
    );
    return new TextDecoder().decode(plain);
  } catch {
    throw new Error(
      "Password MaxAdz tidak bisa didekripsi. Periksa kunci enkripsi server atau input ulang akun di Admin Center.",
    );
  }
}

/** HMAC-SHA256 (hex) untuk cek kesamaan password tanpa dekripsi. */
export async function maxAdzPasswordFingerprint(
  plain: string,
  key?: string,
): Promise<string> {
  if (!plain) return "";
  const hmacKey = await crypto.subtle.importKey(
    "raw",
    keyMaterial(key) as BufferSource,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = new Uint8Array(
    await crypto.subtle.sign(
      "HMAC",
      hmacKey,
      new TextEncoder().encode(`flowgen-maxadz-password:v1:${plain}`),
    ),
  );
  return [...sig].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** Field kolom untuk menulis password baru: selalu terenkripsi. */
export async function encryptedMaxAdzPasswordFields(
  plain: string,
  key?: string,
): Promise<{ password_encrypted: string; password_fingerprint: string }> {
  return {
    password_encrypted: await encryptMaxAdzPassword(plain, key),
    password_fingerprint: await maxAdzPasswordFingerprint(plain, key),
  };
}

/**
 * Password plaintext dari baris maxadz_accounts: utamakan kolom terenkripsi,
 * jatuh ke kolom plaintext lama hanya selama masa transisi.
 */
export async function resolveMaxAdzPassword(
  row: { password_encrypted?: string | null; password?: string | null },
  key?: string,
): Promise<string> {
  if (row.password_encrypted) {
    return await decryptMaxAdzPassword(row.password_encrypted, key);
  }
  return row.password ?? "";
}
