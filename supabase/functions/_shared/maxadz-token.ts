// Enkripsi token sesi MaxAdz bersama (at-rest di maxadz_accounts).
//
// Kunci terpisah dari kunci password (MAXADZ_TOKEN_ENCRYPTION_KEY) agar
// kebocoran/rotasi satu kunci tidak membuka kredensial lain. Kunci 32 byte
// (base64) hanya hidup di secret edge function — bukan database/repo.
// Format ciphertext: enc:v1:<iv b64>:<ct b64>, IV acak per nilai, dan
// additionalData AES-GCM membedakan access vs refresh token agar keduanya
// tidak bisa tertukar antar-kolom. Dekripsi hanya di server saat token
// dipakai; plaintext tidak pernah dikirim ke klien.
//
// Kehilangan kunci = sesi tersimpan tidak bisa dipakai; admin login ulang /
// simpan sesi baru di Admin Center (password pool tidak terdampak).
import {
  decryptMaxAdzCredential,
  encryptMaxAdzCredential,
} from "./maxadz-password.ts";

const ENV_KEY = "MAXADZ_TOKEN_ENCRYPTION_KEY";
export type MaxAdzTokenKind = "access" | "refresh";
const aad = (kind: MaxAdzTokenKind) => `flowgen-maxadz-token:v1:${kind}`;

export async function encryptMaxAdzToken(
  plain: string,
  kind: MaxAdzTokenKind,
  key?: string,
): Promise<string> {
  return await encryptMaxAdzCredential(plain, ENV_KEY, aad(kind), key);
}

/** Nilai tanpa prefix dianggap plaintext lama selama masa transisi. */
export async function decryptMaxAdzToken(
  stored: string | null | undefined,
  kind: MaxAdzTokenKind,
  key?: string,
): Promise<string> {
return await decryptMaxAdzCredential(stored, ENV_KEY, aad(kind), key);
}

export async function encryptedMaxAdzTokenFields(
  access: string,
  refresh: string | null | undefined,
  key?: string,
): Promise<{ access_token_encrypted: string; refresh_token_encrypted: string }> {
  return {
    access_token_encrypted: await encryptMaxAdzToken(access, "access", key),
    refresh_token_encrypted: await encryptMaxAdzToken(refresh ?? "", "refresh", key),
  };
}

type TokenRow = {
  access_token_encrypted?: string | null;
  refresh_token_encrypted?: string | null;
  access_token?: string | null;
  refresh_token?: string | null;
};

export async function resolveMaxAdzAccessToken(row: TokenRow, key?: string): Promise<string> {
  if (row.access_token_encrypted) {
    return await decryptMaxAdzToken(row.access_token_encrypted, "access", key);
  }
  return row.access_token ?? "";
}

export async function resolveMaxAdzRefreshToken(row: TokenRow, key?: string): Promise<string> {
  if (row.refresh_token_encrypted) {
    return await decryptMaxAdzToken(row.refresh_token_encrypted, "refresh", key);
  }
  return row.refresh_token ?? "";
}
