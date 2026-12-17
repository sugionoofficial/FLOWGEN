import json
import logging
import os
import re
import sys
import threading
import time
import urllib.error
import urllib.request

from maxadz.client import MaxAdzClient
from maxadz.config import load_settings
from maxadz.database import AccountDatabase
from maxadz.token_store import TokenStore
from maxadz.tempmail_client import TempMailClient


BIND_PHONE_CLAIM_URL = "https://maxadz.com/api/marketing/activity/BIND_PHONE/click-claim?lang=id"
BIND_PHONE_CLAIM_TIMEOUT = 30


class _NoClaimRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # Jangan kirim Authorization ke URL lain, termasuk saat HTTP 301/302/303.
        return None


class UI:
    RED = "\033[91m"
    WHITE = "\033[97m"
    GRAY = "\033[90m"
    RESET = "\033[0m"

    @classmethod
    def header(cls):
        print(cls.RED + "=" * 62 + cls.RESET)
        print(cls.RED + r"""
  M   M   AAAAA   X   X   AAAAA   DDDD    ZZZZZ
  MM MM  A     A   X X   A     A  D   D       Z
  M M M  AAAAAAA    X    AAAAAAA  D   D      Z
  M   M  A     A   X X   A     A  D   D     Z
  M   M  A     A  X   X  A     A  DDDD    ZZZZZ
""" + cls.RESET)
        print(cls.GRAY + "IMAGE GENERATION PLATFORM".center(62) + cls.RESET)
        print(cls.GRAY + "PREMIUM CONSOLE".center(62) + cls.RESET)
        print(cls.RED + "=" * 62 + cls.RESET)
    @classmethod
    def menu(cls, account_count: int):
        print(cls.WHITE + "MAIN MENU" + cls.RESET)
        print(f"[01] Login akun                 LOGIN")
        print(f"[02] Register akun baru         REGISTER")
        print(f"[03] Lihat daftar akun          ACCOUNTS")
        print(f"[04] Generate image             GENERATE")
        print(f"[05] TempMail-MCP               MAIL SERVICE")
        print(f"[06] Claim bonus BIND_PHONE     BONUS")
        print("[Q ] Keluar dari MAXADZ")
        print(cls.GRAY + f"APP : READY | ACCOUNTS : {account_count}" + cls.RESET)


def sync_dashboard_balances(
    settings, db: AccountDatabase, token_store: TokenStore
) -> tuple[int, int]:
    """Sinkronkan saldo semua akun yang memiliki refresh token tersimpan."""
    accounts = db.list_accounts()
    updated = 0
    skipped = 0

    if not accounts:
        return updated, skipped

    with MaxAdzClient(settings) as client:
        for account in accounts:
            email = account.get("email")
            if not email:
                skipped += 1
                continue

            refresh = token_store.load(email)
            if not refresh:
                skipped += 1
                continue

            try:
                client.set_tokens("", refresh)
                if not client.refresh_session():
                    skipped += 1
                    continue

                result = client.get_balance()
                if not is_success(result):
                    skipped += 1
                    continue

                data = result.get("data") or {}
                balance = data.get("balance")
                if balance is None:
                    skipped += 1
                    continue

                db.update_balance(email, balance)
                if client.refresh_token:
                    token_store.save(email, client.refresh_token)
                updated += 1
            except Exception as exc:
                logging.warning(
                    "Sinkronisasi credit %s gagal (%s).",
                    email,
                    type(exc).__name__,
                )
                skipped += 1

    return updated, skipped


def _background_dashboard_sync(settings, database_path: str, state: dict) -> None:
    """Jalankan sinkronisasi di thread terpisah dengan koneksi SQLite sendiri."""
    db = AccountDatabase(database_path)
    try:
        updated, skipped = sync_dashboard_balances(settings, db, TokenStore())
        state["result"] = (updated, skipped)
    except Exception as exc:
        logging.warning("Sinkronisasi dashboard gagal (%s).", type(exc).__name__)
        state["result"] = (0, len(db.list_accounts()))
    finally:
        db.close()


def print_dashboard_stats(db: AccountDatabase) -> None:
    accounts = db.list_accounts()
    total_credit = 0.0
    accounts_with_balance = 0

    for account in accounts:
        raw_balance = account.get("balance")
        if raw_balance is None or str(raw_balance).strip() == "":
            continue
        try:
            value = float(str(raw_balance).replace(",", "").strip())
        except (TypeError, ValueError):
            continue
        total_credit += value
        accounts_with_balance += 1

    print("\n" + UI.RED + "SYSTEM OVERVIEW" + UI.RESET)
    print(f"TOTAL ACCOUNTS       : {len(accounts)}")
    print(f"TOTAL CREDIT         : {total_credit:,.2f}")
    print(f"ACCOUNTS WITH BALANCE: {accounts_with_balance}")
    print("\nRECENT ACCOUNTS")
    if not accounts:
        print("Belum ada akun tersimpan.")
    else:
        for account in accounts[:5]:
            balance = account.get("balance")
            balance_text = f"{balance}" if balance not in (None, "") else "Belum tersedia"
            print(f"- {account.get('email', '-')}: {balance_text}")


def masked_input(prompt: str) -> str:
    """Baca input tersembunyi dan tampilkan satu * untuk setiap karakter."""
    print(prompt, end="", flush=True)

    if sys.platform == "win32":
        import msvcrt

        chars = []
        while True:
            char = msvcrt.getwch()
            if char in ("\r", "\n"):
                print()
                return "".join(chars)
            if char == "\x03":
                raise KeyboardInterrupt
            if char == "\x08":
                if chars:
                    chars.pop()
                    sys.stdout.write("\b \b")
                    sys.stdout.flush()
                continue
            # Abaikan tombol khusus seperti panah dan function keys.
            if char in ("\x00", "\xe0"):
                msvcrt.getwch()
                continue
            if char.isprintable():
                chars.append(char)
                sys.stdout.write("*")
                sys.stdout.flush()

    import termios
    import tty

    fd = sys.stdin.fileno()
    old_settings = termios.tcgetattr(fd)
    chars = []
    try:
        tty.setraw(fd)
        while True:
            char = sys.stdin.read(1)
            if char in ("\r", "\n"):
                sys.stdout.write("\r\n")
                sys.stdout.flush()
                return "".join(chars)
            if char == "\x03":
                raise KeyboardInterrupt
            if char in ("\x7f", "\x08"):
                if chars:
                    chars.pop()
                    sys.stdout.write("\b \b")
                    sys.stdout.flush()
                continue
            if char.isprintable():
                chars.append(char)
                sys.stdout.write("*")
                sys.stdout.flush()
    finally:
        termios.tcsetattr(fd, termios.TCSADRAIN, old_settings)


def safe_email(value: str) -> str:
    value = value.strip()
    if not re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", value):
        raise ValueError("Format email tidak valid.")
    return value


def is_success(body: dict) -> bool:
    return body.get("success") is True and body.get("code") == 0


def print_result(label: str, body: dict) -> bool:
    success = is_success(body)
    message = body.get("msg") or body.get("desc") or "Tidak ada pesan"
    print(f"{label}: {'BERHASIL' if success else 'GAGAL'}")
    print(f"Pesan server: {message}")
    if not success:
        print(f"Kode respons: {body.get('code', 'tidak tersedia')}")
    return success


class BindPhoneClaimError(RuntimeError):
    pass


def _authorization_header(value) -> str:
    if not isinstance(value, str) or not value.strip():
        raise BindPhoneClaimError("Authorization MaxAdz kosong; klaim tidak dikirim.")
    if len(value) > 8192 or any(ord(char) < 32 or ord(char) == 127 for char in value):
        raise BindPhoneClaimError("Nilai Authorization MaxAdz tidak valid.")
    value = value.strip()
    if re.fullmatch(r"[A-Za-z][A-Za-z0-9_-]*\s+\S+", value):
        return value
    if any(char.isspace() for char in value):
        raise BindPhoneClaimError("Nilai Authorization MaxAdz tidak valid.")
    return f"Bearer {value}"


def _response_access_token(result) -> str | None:
    if isinstance(result, str):
        if result.startswith("Bearer ") or re.fullmatch(r"[\w-]+\.[\w-]+\.[\w-]+", result):
            return result
        return None
    if not isinstance(result, dict):
        return None
    data = result.get("data")
    for source in (data, result):
        if isinstance(source, dict):
            for key in ("accessToken", "access_token", "access", "token", "authorization", "Authorization"):
                value = source.get(key)
                if isinstance(value, str) and value.strip():
                    return value
    return None


def _client_access_token(client) -> str | None:
    for name in ("access_token", "accessToken", "_access_token", "_accessToken", "token", "_token"):
        value = getattr(client, name, None)
        if isinstance(value, str) and value.strip():
            return value

    for name in ("headers", "_headers", "client", "_client", "http", "_http", "http_client", "_http_client", "session", "_session"):
        obj = getattr(client, name, None)
        headers = obj if name in ("headers", "_headers") else getattr(obj, "headers", None)
        if headers is None:
            continue
        for key in ("Authorization", "authorization"):
            value = headers.get(key) if hasattr(headers, "get") else None
            if isinstance(value, str) and value.strip():
                return value
        if hasattr(headers, "items"):
            for key, value in headers.items():
                if isinstance(key, str) and key.lower() == "authorization" and isinstance(value, str) and value.strip():
                    return value
    return None


def _safe_claim_message(value, authorization: str) -> str:
    message = str(value)
    parts = authorization.split(None, 1)
    token = parts[1] if len(parts) == 2 else authorization
    for secret in (authorization, token):
        if len(secret) >= 8:
            message = message.replace(secret, "[disembunyikan]")
    return message


def request_bind_phone_claim(authorization: str) -> dict:
    """Satu POST BIND_PHONE; tanpa penyimpanan token, redirect, atau retry."""
    auth = _authorization_header(authorization)
    request = urllib.request.Request(
        BIND_PHONE_CLAIM_URL,
        data=b"",
        headers={
            "Authorization": auth,
            "Accept": "application/json",
            "Accept-Language": "id-ID",
            "Content-Type": "application/json",
            "X-Region": "GLOBAL",
        },
        method="POST",
    )
    try:
        with urllib.request.build_opener(_NoClaimRedirect()).open(
            request, timeout=BIND_PHONE_CLAIM_TIMEOUT
        ) as response:
            raw = response.read()
    except urllib.error.HTTPError as exc:
        try:
            raw = exc.read()
        finally:
            exc.close()
        try:
            body = json.loads(raw.decode("utf-8-sig"))
        except (UnicodeDecodeError, ValueError):
            body = None
        message = f"HTTP {exc.code}"
        if isinstance(body, dict):
            message = body.get("msg") or body.get("desc") or body.get("message") or message
        return {"success": False, "code": exc.code, "msg": _safe_claim_message(message, auth)}
    except (urllib.error.URLError, OSError):
        raise BindPhoneClaimError("Koneksi ke MaxAdz gagal; klaim tidak diulang otomatis.") from None

    try:
        body = json.loads(raw.decode("utf-8-sig"))
    except (UnicodeDecodeError, ValueError):
        raise BindPhoneClaimError("Respons MaxAdz bukan JSON yang valid.") from None
    if not isinstance(body, dict):
        raise BindPhoneClaimError("Respons MaxAdz tidak berformat objek.")
    return body


def claim_bind_phone(client: MaxAdzClient, authorization: str | None = None) -> bool:
    try:
        token = authorization or _client_access_token(client)
        auth = _authorization_header(token)
        body = request_bind_phone_claim(auth)
        display = dict(body)
        for key in ("msg", "desc"):
            if body.get(key):
                display[key] = _safe_claim_message(body[key], auth)
        success = print_result("Claim BIND_PHONE", display)
        if not success:
            return False
        data = body.get("data")
        if not isinstance(data, dict):
            data = {}
        if data.get("alreadyClaimed") is True or body.get("alreadyClaimed") is True:
            print("Bonus BIND_PHONE sudah pernah diklaim; tidak ada bonus baru dari request ini.")
        else:
            reward = data.get("rewardAmount", body.get("rewardAmount"))
            if reward is not None:
                print(f"Reward BIND_PHONE: {reward}")
        return True
    except BindPhoneClaimError as exc:
        print(f"Claim BIND_PHONE: GAGAL ({exc})")
    except Exception as exc:
        print(f"Claim BIND_PHONE: GAGAL ({type(exc).__name__}).")
    return False


def select_saved_account(db: AccountDatabase) -> dict | None:
    rows = db.list_accounts()
    print("\n=== AKUN TERSIMPAN ===")
    if not rows:
        print("Belum ada akun tersimpan. Pilih Register untuk menambahkan akun.")
        return None
    for index, row in enumerate(rows, start=1):
        balance = row["balance"] if row["balance"] is not None else "belum tersedia"
        print(f"[{index}] {row['email']} | Credit tersimpan: {balance}")
    while True:
        choice = input("Pilih nomor akun (0 untuk batal): ").strip()
        if choice == "0":
            return None
        if choice.isdigit() and 1 <= int(choice) <= len(rows):
            return rows[int(choice) - 1]
        print("Pilihan tidak valid.")


def _authenticate_saved_account(
    client: MaxAdzClient, token_store: TokenStore, email: str, require_access: bool = False
) -> tuple[bool, str | None]:
    refresh = token_store.load(email)
    refreshed = False
    if refresh:
        client.set_tokens("", refresh)
        try:
            refreshed = client.refresh_session()
        except Exception as exc:
            print(f"Pemulihan sesi gagal ({type(exc).__name__}).")
            refreshed = False
        if refreshed:
            access = _response_access_token(refreshed) or _client_access_token(client)
            if access or not require_access:
                return True, access
            print("Access token tidak tersedia dari sesi tersimpan; login diperlukan.")
        else:
            token_store.delete(email)

    if not refreshed:
        print("Sesi tidak tersedia atau kedaluwarsa. Login diperlukan untuk akun ini.")
    password = masked_input("Password akun: ")
    login_result = client.login(email, password)
    if not print_result("Login", login_result):
        return False, None
    data = login_result.get("data") or {}
    access = data.get("accessToken")
    refresh = data.get("refreshToken") or ""
    if not access:
        print("Access token tidak ditemukan; aksi tidak dilanjutkan.")
        return False, None
    client.set_tokens(access, refresh)
    if refresh and not token_store.save(email, refresh):
        print("Peringatan: refresh token gagal disimpan di credential manager.")
    return True, access


def refresh_saved_account_balance(
    client: MaxAdzClient, db: AccountDatabase, token_store: TokenStore
) -> None:
    saved = select_saved_account(db)
    if not saved:
        return

    email = saved["email"]
    authenticated, _ = _authenticate_saved_account(client, token_store, email)
    if not authenticated:
        return

    try:
        result = client.get_balance()
        if not is_success(result):
            print(f"Gagal mengambil saldo: {result.get('msg') or result.get('desc') or 'Respons server tidak berhasil'}.")
            return
        data = result.get("data") or {}
        balance = data.get("balance")
        if balance is None:
            print("Server tidak menyertakan nilai balance.")
            return
        db.update_balance(email, balance)
        if client.refresh_token:
            token_store.save(email, client.refresh_token)
        print(f"Credit terbaru {email}: {balance}")
        print("Saldo berhasil diperbarui di database lokal.")
    except Exception as exc:
        print(f"Gagal memperbarui saldo ({type(exc).__name__}): {exc}")


def bind_phone_claim_flow(
    client: MaxAdzClient, db: AccountDatabase, token_store: TokenStore
) -> None:
    saved = select_saved_account(db)
    if not saved:
        return
    email = saved["email"]
    confirm = input("Klaim bonus BIND_PHONE untuk akun ini? (y/n): ").strip().lower()
    if confirm != "y":
        print("Claim BIND_PHONE dibatalkan; tidak ada request dikirim.")
        return
    authenticated, authorization = _authenticate_saved_account(
        client, token_store, email, require_access=True
    )
    if not authenticated:
        return
    if claim_bind_phone(client, authorization):
        balance = show_balance(client, email)
        if balance is not None:
            db.update_balance(email, balance)
    if client.refresh_token:
        token_store.save(email, client.refresh_token)


def show_balance(client: MaxAdzClient, email: str) -> str | None:
    print("\n=== INFORMASI AKUN ===")
    print(f"Email: {email}")
    try:
        result = client.get_balance()
        if not is_success(result):
            print("Credit: gagal dibaca dari server.")
            print(f"Pesan: {result.get('msg') or result.get('desc') or 'Tidak diketahui'}")
            return None
        data = result.get("data") or {}
        balance = data.get("balance")
        print(f"Credit: {balance if balance is not None else 'tidak tersedia'}")
        return None if balance is None else str(balance)
    except Exception as exc:
        print(f"Credit: gagal dibaca ({type(exc).__name__}).")
        return None


def claim_and_refresh_balance(
    client: MaxAdzClient,
    db: AccountDatabase,
    token_store: TokenStore,
    email: str,
    user_id: str,
    auto_mode: bool = False,
    authorization: str | None = None,
    auto_bind_phone: bool | None = None,
) -> None:
    current_balance = show_balance(client, email)

    claim_status = "SKIPPED"
    reward = None

    if auto_mode:
        print("\nMode otomatis: mengklaim bonus login harian...")
        answer = "y"
    else:
        answer = input("Claim bonus login harian? (y/n): ").strip().lower()

    if answer == "y":
        try:
            claim_result = client.claim_daily()

            if print_result("Claim login harian", claim_result):
                claim_status = "SUCCESS"
                reward = (claim_result.get("data") or {}).get(
                    "rewardAmount"
                )
            else:
                claim_status = "FAILED"

        except Exception as exc:
            claim_status = "FAILED"
            print(f"Claim login harian: GAGAL ({type(exc).__name__})")

    elif answer == "n":
        print("Claim login harian dilewati.")
    else:
        print("Input tidak valid; claim login harian dilewati.")

    if auto_bind_phone is None:
        auto_bind_phone = auto_mode
    if auto_bind_phone:
        print("\nMode otomatis: mengklaim bonus BIND_PHONE setelah claim login harian...")
        bind_answer = "y"
    elif auto_mode:
        bind_answer = "n"
    else:
        bind_answer = input("Claim bonus BIND_PHONE? (y/n): ").strip().lower()

    if bind_answer == "y":
        claim_bind_phone(client, authorization)
    elif bind_answer == "n":
        print("Claim BIND_PHONE dilewati.")
    else:
        print("Input tidak valid; claim BIND_PHONE dilewati.")

    print("\n=== CREDIT TERBARU SETELAH CLAIM ===")
    updated_balance = show_balance(client, email)

    db.upsert_account(
        email,
        user_id,
        updated_balance if updated_balance is not None else current_balance,
        claim_status,
        reward
    )

    if client.refresh_token and not token_store.save(
        email, client.refresh_token
    ):
        print("Peringatan: refresh token terbaru gagal disimpan di credential manager.")

    print("Data akun diperbarui di SQLite.")


def register_flow(
    client: MaxAdzClient, db: AccountDatabase, token_store: TokenStore
) -> None:
    email = safe_email(input("Email: "))
    send_result = client.send_code(email)
    if not print_result("Kirim kode", send_result):
        return

    print("Periksa inbox email tersebut.")
    otp = masked_input("Kode verifikasi: ").strip()
    if not re.fullmatch(r"\d{4,8}", otp):
        raise ValueError("Format kode verifikasi tidak valid.")

    password = masked_input("Password akun: ")
    if len(password) < 8:
        raise ValueError("Password minimal 8 karakter.")
    invite_code = input("Invite code (manual): ").strip()
    if not invite_code:
        raise ValueError("Invite code wajib diisi.")

    confirm = input(f"Konfirmasi registrasi untuk {email}? Ketik REGISTER: ")
    if confirm != "REGISTER":
        print("Dibatalkan. Tidak ada request registrasi dikirim.")
        return

    result = client.register(email, password, otp, invite_code)
    if not print_result("Registrasi", result):
        return

    data = result.get("data") or {}
    access = data.get("accessToken")
    refresh = data.get("refreshToken") or ""
    user_id = str(data.get("userId") or "")
    if not access:
        print("Registrasi sukses, tetapi token tidak ditemukan; sesi tidak dapat dilanjutkan.")
        db.upsert_account(email, user_id, None, "NOT_ATTEMPTED", None)
        return

    client.set_tokens(access, refresh)
    if refresh and not token_store.save(email, refresh):
        print("Peringatan: refresh token tidak dapat disimpan di penyimpanan aman perangkat.")
    db.upsert_account(email, user_id, None, "PENDING", None)
    claim_and_refresh_balance(client, db, token_store, email, user_id, authorization=access)


def login_flow(
    client: MaxAdzClient, db: AccountDatabase, token_store: TokenStore
) -> None:
    print("\n=== LOGIN AKUN MAXADZ ===")
    email = safe_email(input("Email MaxAdz: "))
    saved = next(
        (row for row in db.list_accounts() if row["email"].lower() == email.lower()),
        None,
    )
    if saved:
        print(f"Credit terakhir tersimpan: {saved['balance'] or 'belum tersedia'}")
    password = masked_input("Password akun: ")

    result = client.login(email, password)
    if not print_result("Login", result):
        return

    data = result.get("data") or {}
    access = data.get("accessToken")
    refresh = data.get("refreshToken") or ""
    user_id = str(data.get("userId") or (saved or {}).get("user_id") or "")
    if not access:
        print("Login sukses, tetapi access token tidak ditemukan.")
        return

    client.set_tokens(access, refresh)
    if refresh and not token_store.save(email, refresh):
        print("Peringatan: refresh token tidak dapat disimpan di penyimpanan aman perangkat.")
    print(f"Login berhasil: {email}")
    claim_and_refresh_balance(client, db, token_store, email, user_id, authorization=access)



def update_local_env(values: dict[str, str]) -> None:
    """Perbarui hanya key integrasi TempMail di .env tanpa menimpa konfigurasi lain."""
    path = ".env"
    try:
        with open(path, "r", encoding="utf-8") as handle:
            lines = handle.read().splitlines()
    except FileNotFoundError:
        lines = []

    updated = set()
    output = []
    for line in lines:
        stripped = line.strip()
        key = stripped.split("=", 1)[0] if "=" in stripped else ""
        if key in values:
            output.append(f"{key}={values[key]}")
            updated.add(key)
        else:
            output.append(line)
    for key, value in values.items():
        if key not in updated:
            output.append(f"{key}={value}")
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\n".join(output).rstrip() + "\n")


def configure_tempmail() -> None:
    print("\n=== KONFIGURASI TEMPMAIL-MCP ===")
    current_url = os.getenv("TEMPMAIL_API_URL", "http://127.0.0.1:8000")
    current_provider = os.getenv("TEMPMAIL_PROVIDER", "gmail")
    current_length = os.getenv("TEMPMAIL_TAG_LENGTH", "10")
    current_timeout = os.getenv("TEMPMAIL_OTP_TIMEOUT", "180")

    url = input(f"URL API [{current_url}]: ").strip() or current_url
    if not url.startswith(("http://", "https://")):
        raise ValueError("URL API harus diawali http:// atau https://.")
    provider = input(f"Provider [{current_provider}]: ").strip() or current_provider
    if not re.fullmatch(r"[a-zA-Z0-9._-]+", provider):
        raise ValueError("Nama provider tidak valid.")
    length_text = input(f"Panjang Mail Tag 4-20 [{current_length}]: ").strip() or current_length
    tag_length = int(length_text)
    if not 4 <= tag_length <= 20:
        raise ValueError("Panjang Mail Tag harus 4 sampai 20 karakter.")
    timeout_text = input(f"Batas tunggu OTP dalam detik [{current_timeout}]: ").strip() or current_timeout
    timeout = int(timeout_text)
    if not 30 <= timeout <= 600:
        raise ValueError("Batas tunggu OTP harus 30 sampai 600 detik.")

    update_local_env({
        "TEMPMAIL_API_URL": url,
        "TEMPMAIL_PROVIDER": provider,
        "TEMPMAIL_TAG_LENGTH": str(tag_length),
        "TEMPMAIL_OTP_TIMEOUT": str(timeout),
    })
    print("Konfigurasi MAXADZ disimpan ke .env.")
    print("App Password Gmail tidak disimpan di MAXADZ.")
    print("Atur GMAIL_EMAIL dan GMAIL_APP_PASSWORD pada file .env milik server Tempmail-MCP, lalu restart server.")


def tempmail_menu_flow(
    client: MaxAdzClient, db: AccountDatabase, token_store: TokenStore
) -> None:
    print("\n=== TEMPMAIL-MCP ===")
    print("[1] Konfigurasi koneksi, provider, dan Mail Tag")
    print("[2] Registrasi akun pengujian (claim login harian -> BIND_PHONE)")
    print("[0] Kembali")
    choice = input("Pilihan: ").strip().lower()

    if choice == "1":
        configure_tempmail()

    elif choice == "2":
        while True:
            try:
                total = int(input("Masukkan jumlah percobaan: ").strip())
                if total < 1:
                    print("Jumlah percobaan minimal 1.")
                    continue
                break
            except ValueError:
                print("Input tidak valid. Masukkan angka bulat.")

        while True:
            answer = input("Generate gambar setelah registrasi? (y/n): ").strip().lower()
            if answer in ("y", "n"):
                generate_after_register = answer == "y"
                break
            print("Input tidak valid. Masukkan y atau n.")

        attempted = 0
        errors = 0
        interrupted = False

        print(f"\nMemulai {total} percobaan.\n")

        for attempt_no in range(1, total + 1):
            print("\n" + "=" * 50)
            print(f"PERCOBAAN {attempt_no}/{total}")
            print("=" * 50)

            try:
                tempmail_register_flow(
                    client, db, token_store,
                    generate_after_register=generate_after_register,
                )
                attempted += 1
            except KeyboardInterrupt:
                interrupted = True
                print("\nPengujian dihentikan oleh pengguna.")
                break
            except Exception as exc:
                attempted += 1
                errors += 1
                print(f"Percobaan {attempt_no} mengalami error: "
                      f"{type(exc).__name__}: {exc}")

        print("\n" + "=" * 50)
        print("           RINGKASAN PENGUJIAN")
        print("=" * 50)
        print(f"Target percobaan     : {total}")
        print(f"Percobaan dijalankan : {attempted}")
        print(f"Error tidak tertangani: {errors}")
        print(f"Status               : {'DIHENTIKAN' if interrupted else 'SELESAI'}")
        print("=" * 50)
        input("\nTekan Enter untuk kembali ke menu utama...")

    elif choice != "0":
        print("Pilihan tidak valid.")


def tempmail_register_flow(
    client: MaxAdzClient,
    db: AccountDatabase,
    token_store: TokenStore,
    generate_after_register: bool = False,
) -> None:
    """Registrasi QA satu akun menggunakan satu mailbox TempMail-MCP."""
    api_url = os.getenv("TEMPMAIL_API_URL", "http://127.0.0.1:8000").strip()
    provider = os.getenv("TEMPMAIL_PROVIDER", "gmail").strip() or "gmail"
    timeout = int(os.getenv("TEMPMAIL_OTP_TIMEOUT", "180"))
    tag_length = int(os.getenv("TEMPMAIL_TAG_LENGTH", "10"))

    password = os.getenv("MAXADZ_REGISTER_PASSWORD", "")
    invite_code = os.getenv("MAXADZ_INVITE_CODE", "").strip()

    if len(password) < 8:
        raise ValueError(
            "MAXADZ_REGISTER_PASSWORD belum diatur atau kurang dari 8 karakter di .env."
        )
    if not invite_code:
        raise ValueError("MAXADZ_INVITE_CODE belum diatur di .env.")
    print("\n=== AUTO REGISTER (PENGUJIAN SATU AKUN) ===")
    print(f"TempMail API: {api_url}")
    print(f"Provider: {provider}")
    print("App Password Gmail tetap disimpan di konfigurasi server Tempmail-MCP, bukan di MAXADZ.")

    with TempMailClient(api_url, provider=provider) as mail:
        health = mail.health()
        provider_health = (health.get("providers") or {}).get(provider)
        if provider_health:
            if provider_health.get("status") != "ok":
                raise RuntimeError(
                    f"Provider {provider} belum sehat: {provider_health.get('status')}."
                )
        elif not health.get("healthy"):
            raise RuntimeError("Tempmail-MCP belum sehat. Periksa /api/health dan konfigurasi provider.")

        mailbox = mail.create_alias(tag_length=tag_length)
        email = safe_email(mailbox["email"])
        mail_token = mailbox["token"]
        mail_provider = mailbox["provider"]
        print(f"Alias email dibuat: {email}")
        print(f"Provider mailbox: {mail_provider}")

        send_result = client.send_code(email)
        if not print_result("Kirim OTP MAXADZ", send_result):
            print("Registrasi dihentikan karena permintaan OTP tidak berhasil.")
            return

        print(f"Menunggu email verifikasi (maksimal {timeout} detik).")
        started = time.monotonic()
        seen_ids: set[str] = set()
        otp = None
        spinner_frames = ("|", "/", "-", "\\")
        spinner_index = 0
        try:
            while time.monotonic() - started < timeout and not otp:
                messages = mail.list_messages(email, mail_token, mail_provider)
                for item in reversed(messages[-10:]):
                    message_id = str(item.get("id") or "")
                    if not message_id or message_id in seen_ids:
                        continue
                    seen_ids.add(message_id)
                    message = mail.read_message(email, message_id, mail_token, mail_provider)
                    otp = mail.extract_otp(message)
                    if otp:
                        break

                if otp:
                    sys.stdout.write("\r\033[2K")
                    sys.stdout.flush()
                    print(f"OTP terdeteksi: {otp}")
                    break

                elapsed = int(time.monotonic() - started)
                frame = spinner_frames[spinner_index % len(spinner_frames)]
                spinner_index += 1
                sys.stdout.write(
                    f"\r\033[2K\033[1;92m{frame} Menunggu OTP | Runtime {elapsed:02d}s\033[0m"
                )
                sys.stdout.flush()
                time.sleep(5)
        except KeyboardInterrupt:
            sys.stdout.write("\r\033[2K")
            sys.stdout.flush()
            print("Pemantauan OTP dibatalkan.")
            return

        if not otp:
            sys.stdout.write("\r\033[2K")
            sys.stdout.flush()
            print("OTP belum terdeteksi otomatis.")
            otp = masked_input("Masukkan OTP secara manual: ").strip()

        if not re.fullmatch(r"\d{4,8}", otp):
            raise ValueError("Format OTP tidak valid.")


        result = client.register(email, password, otp, invite_code)
        if not print_result("Registrasi MAXADZ", result):
            return

        data = result.get("data") or {}
        access = data.get("accessToken")
        refresh = data.get("refreshToken") or ""
        user_id = str(data.get("userId") or "")
        if not access:
            print("Registrasi berhasil, tetapi access token tidak tersedia.")
            db.upsert_account(email, user_id, None, "NOT_ATTEMPTED", None)
            return

        client.set_tokens(access, refresh)
        if refresh and not token_store.save(email, refresh):
            print("Peringatan: refresh token gagal disimpan ke credential manager.")
        db.upsert_account(email, user_id, None, "PENDING", None)
        print("Akun pengujian tersimpan.")
        # Menu 5 -> 2: BIND_PHONE mengikuti claim login harian, sebelum saldo akhir dibaca.
        claim_and_refresh_balance(
            client, db, token_store, email, user_id,
            auto_mode=True, authorization=access, auto_bind_phone=True,
        )

        if generate_after_register:
            print("\nRegistrasi berhasil. Melanjutkan generate dengan akun yang sama...")
            generate_image_flow(
                client,
                db,
                token_store,
                account_email=email,
                use_current_session=True,
                auto_submit=True,
            )
        else:
            print("\nRegistrasi berhasil. Generate gambar dilewati.")





def read_multiline_prompt() -> str:
    print("Masukkan prompt. Akhiri dengan satu baris .END")
    lines = []
    while True:
        line = input()
        if line.strip() == ".END":
            break
        lines.append(line)
    prompt = "\n".join(lines).strip()
    if not prompt:
        raise ValueError("Prompt tidak boleh kosong.")
    return prompt


def generate_image_flow(
    client: MaxAdzClient,
    db: AccountDatabase,
    token_store: TokenStore,
    account_email: str | None = None,
    use_current_session: bool = False,
    auto_submit: bool = False,
) -> None:
    if account_email:
        email = account_email
    else:
        saved = select_saved_account(db)
        if not saved:
            return
        email = saved["email"]

    refresh = "" if use_current_session else token_store.load(email)
    authenticated = use_current_session

    if refresh:
        client.set_tokens("", refresh)
        try:
            authenticated = client.refresh_session()
        except Exception:
            authenticated = False
        if authenticated:
            print(f"Sesi akun tersimpan berhasil dipulihkan: {email}")
            if client.refresh_token and client.refresh_token != refresh:
                token_store.save(email, client.refresh_token)
        else:
            print("Sesi tersimpan tidak dapat diperbarui; login ulang diperlukan.")
            token_store.delete(email)

    if not authenticated:
        password = masked_input("Password akun: ")
        login_result = client.login(email, password)
        if not print_result("Login", login_result):
            return
        data = login_result.get("data") or {}
        access = data.get("accessToken")
        refresh = data.get("refreshToken") or ""
        if not access:
            print("Login berhasil, tetapi access token tidak ditemukan.")
            return
        client.set_tokens(access, refresh)
        if refresh and not token_store.save(email, refresh):
            print("Peringatan: refresh token tidak dapat disimpan di penyimpanan aman perangkat.")
        print(f"Login berhasil: {email}")

    payload = {
        "mode": 1,
        "modelId": "9005",
        "ratio": "1:1",
        "quality": "1K",
        "resolution": None,
        "duration": None,
        "prompt": "karakter maju kedepan",
        "refImages": [
            {
                "name": "Gambar 1",
                "url": "https://sg-cos.maxai.art/20261209/TfjtBhWaWEQgOyTJDO99TndvWiHSdtmKMKDFYC7k_WhatsApp_Image_2026-12-04_at_17.00.10.jpeg"
            }
        ],
        "templateId": None,
        "creatorTemplateId": None,
    }

    if auto_submit:
        print("Mode otomatis: mengirim permintaan generate image...")
    else:
        confirm = input("Kirim permintaan generate image? (y/n): ").strip().lower()
        if confirm != "y":
            print("Generate dibatalkan.")
            return

    submit = client.submit_image(payload)
    if client.refresh_token:
        token_store.save(email, client.refresh_token)
    if not print_result("Submit generate image", submit):
        return
    result_data = submit.get("data") or {}
    record_id = str(result_data.get("recordId") or "")
    task_id = str(result_data.get("taskId") or "")
    if not record_id.isdigit():
        print("Server tidak mengembalikan recordId yang valid.")
        return

    print(f"Record ID: {record_id}")
    if task_id:
        print(f"Task ID: {task_id}")
    print("Menunggu hasil generate. Tekan Ctrl+C untuk menghentikan pemantauan.")

    started = time.monotonic()
    attempt = 0
    spinner_frames = ("|", "/", "-", "\\")
    spinner_index = 0
    next_poll = 0.0
    status_text = "Menghubungi server"
    try:
        while True:
            now = time.monotonic()
            if now >= next_poll:
                attempt += 1
                try:
                    status_result = client.get_creation(record_id)
                    if client.refresh_token:
                        token_store.save(email, client.refresh_token)
                    if is_success(status_result):
                        result = status_result.get("data") or {}
                        result_url = result.get("resultUrl")
                        if result_url:
                            elapsed = int(time.monotonic() - started)
                            sys.stdout.write("\r\033[2K")
                            sys.stdout.flush()
                            print(f"Generate selesai dalam {elapsed} detik.")
                            print(f"Result URL: {result_url}")
                            return
                        error_msg = result.get("errorMsg")
                        if error_msg:
                            sys.stdout.write("\r\033[2K")
                            sys.stdout.flush()
                            print(f"Generate gagal: {error_msg}")
                            return
                        status_text = f"Status: {result.get('status', 'diproses')}"
                    else:
                        status_text = f"Server: {status_result.get('msg') or 'masih diproses'}"
                except Exception as exc:
                    status_text = f"Menunggu respons ({type(exc).__name__})"
                next_poll = time.monotonic() + 5.0

            elapsed = int(time.monotonic() - started)
            frame = spinner_frames[spinner_index % len(spinner_frames)]
            spinner_index += 1
            line = f"{frame} Generate image | Percobaan {attempt} | {status_text} | Runtime {elapsed:02d}s"
            sys.stdout.write("\r\033[2K\033[1;92m" + line + "\033[0m")
            sys.stdout.flush()
            time.sleep(0.1)
    except KeyboardInterrupt:
        sys.stdout.write("\r\033[2K")
        sys.stdout.flush()
        print("Pemantauan dihentikan. Tugas di server mungkin tetap berjalan.")

def main() -> int:
    settings = load_settings()
    logging.basicConfig(
        level=getattr(logging, settings.log_level, logging.INFO),
        format="%(asctime)s | %(levelname)s | %(message)s",
    )
    # HTTP request logs akan memecah baris animasi polling; tampilkan hanya warning/error.
    logging.getLogger("httpx").setLevel(logging.WARNING)
    logging.getLogger("httpcore").setLevel(logging.WARNING)
    db = AccountDatabase("maxadz_accounts.db")
    token_store = TokenStore()

    sync_state = {"thread": None, "result": None}

    try:
        while True:
            sync_thread = sync_state["thread"]
            if sync_thread is not None and not sync_thread.is_alive():
                sync_thread.join()
                sync_state["thread"] = None

            print("\033[2J\033[H", end="", flush=True)
            UI.header()
            account_count = len(db.list_accounts())
            UI.menu(account_count)

            if sync_thread is not None and sync_thread.is_alive():
                sync_label = "CREDIT SYNC : SEDANG BERJALAN DI LATAR BELAKANG"
            elif sync_state["result"] is not None:
                synced_count, skipped_count = sync_state["result"]
                sync_label = (
                    f"CREDIT SYNC : {synced_count} diperbarui | "
                    f"{skipped_count} dilewati"
                )
            else:
                sync_label = "CREDIT SYNC : MENUNGGU PROSES LATAR BELAKANG"

            print(UI.GRAY + sync_label + UI.RESET)
            print_dashboard_stats(db)
            print()

            # Mulai sinkronisasi setelah dashboard tampil; jangan tahan input menu.
            if sync_state["thread"] is None:
                worker = threading.Thread(
                    target=_background_dashboard_sync,
                    args=(settings, "maxadz_accounts.db", sync_state),
                    name="maxadz-credit-sync",
                    daemon=True,
                )
                sync_state["thread"] = worker
                worker.start()

            choice = input("MAXADZ > ").strip().lower()
            # Terima format nomor sesuai tampilan menu, misalnya 04 maupun 4.
            choice = choice.lstrip("0") or "0"

            if choice == "q":
                print("\nMAXADZ ditutup.")
                return 0
            if choice not in ("1", "2", "3", "4", "5", "6"):
                print("Pilihan tidak valid.")
                time.sleep(1)
                continue

            try:
                with MaxAdzClient(settings) as client:
                    if choice == "1":
                        login_flow(client, db, token_store)
                    elif choice == "2":
                        register_flow(client, db, token_store)
                    elif choice == "3":
                        refresh_saved_account_balance(client, db, token_store)
                    elif choice == "4":
                        generate_image_flow(client, db, token_store)
                    elif choice == "5":
                        tempmail_menu_flow(client, db, token_store)
                    elif choice == "6":
                        bind_phone_claim_flow(client, db, token_store)
            except KeyboardInterrupt:
                print("\nProses dibatalkan.")
            except Exception as exc:
                print(f"Error: {type(exc).__name__}: {exc}", file=sys.stderr)

            input("\nTekan Enter untuk kembali ke menu utama...")

    except KeyboardInterrupt:
        print("\nMAXADZ dihentikan.")
        return 130
    finally:
        db.close()


if __name__ == "__main__":
    raise SystemExit(main())