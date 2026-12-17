import importlib.util
import io
import json
import sys
import types
import unittest
import urllib.error
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, patch


ROOT = Path(__file__).resolve().parents[1]


def load_main():
    package = types.ModuleType("maxadz")
    package.__path__ = []
    modules = {"maxadz": package}
    for name, attribute in (
        ("client", "MaxAdzClient"),
        ("config", "load_settings"),
        ("database", "AccountDatabase"),
        ("token_store", "TokenStore"),
        ("tempmail_client", "TempMailClient"),
    ):
        module = types.ModuleType(f"maxadz.{name}")
        setattr(module, attribute, type(attribute, (), {}))
        setattr(package, name, module)
        modules[module.__name__] = module
    spec = importlib.util.spec_from_file_location("maxadz_user_main", ROOT / "main.py")
    module = importlib.util.module_from_spec(spec)
    with patch.dict(sys.modules, modules):
        spec.loader.exec_module(module)
    return module


main = load_main()
TOKEN = "offline-test-token"
EMAIL = "owner@example.test"


def success(already=False):
    return {"success": True, "code": 0, "msg": "Berhasil", "data": {
        "activityKey": "BIND_PHONE", "alreadyClaimed": already, "rewardAmount": 50,
    }}


def response(body):
    if not isinstance(body, bytes):
        body = json.dumps(body).encode("utf-8")
    return io.BytesIO(body)


class BindPhoneTests(unittest.TestCase):
    def setUp(self):
        self.output = io.StringIO()
        self.redirect = redirect_stdout(self.output)
        self.redirect.__enter__()
        self.addCleanup(self.redirect.__exit__, None, None, None)

    def test_post_contract_raw_token(self):
        opener = Mock()
        opener.open.return_value = response(success())
        with patch.object(main.urllib.request, "build_opener", return_value=opener) as build:
            result = main.request_bind_phone_claim(TOKEN)
        self.assertEqual(result, success())
        self.assertEqual(build.call_count, 1)
        self.assertIsInstance(build.call_args.args[0], main._NoClaimRedirect)
        opener.open.assert_called_once()
        request = opener.open.call_args.args[0]
        self.assertEqual(request.full_url, "https://maxadz.com/api/marketing/activity/BIND_PHONE/click-claim?lang=id")
        self.assertEqual(request.get_method(), "POST")
        self.assertEqual(request.data, b"")
        headers = {key.lower(): value for key, value in request.header_items()}
        self.assertEqual(headers["authorization"], f"Bearer {TOKEN}")
        self.assertEqual(headers["accept"], "application/json")
        self.assertEqual(headers["accept-language"], "id-ID")
        self.assertEqual(headers["x-region"], "GLOBAL")
        self.assertEqual(opener.open.call_args.kwargs, {"timeout": 30})

    def test_complete_authorization_is_not_prefixed_again(self):
        for auth in (f"Bearer {TOKEN}", "Basic Zm9vOmJhcg=="):
            with self.subTest(auth=auth):
                self.assertEqual(main._authorization_header(auth), auth)

    def test_invalid_auth_never_sends(self):
        with patch.object(main.urllib.request, "build_opener") as build:
            for auth in (None, "", "   ", "Bearer token\r\nInjected: value", "invalid token extra"):
                with self.subTest(auth=auth), self.assertRaises(main.BindPhoneClaimError):
                    main.request_bind_phone_claim(auth)
        build.assert_not_called()

    def test_http_error_is_not_retried_and_message_redacts_token(self):
        opener = Mock()
        error_body = json.dumps({"msg": f"Rejected {TOKEN}"}).encode()
        opener.open.side_effect = urllib.error.HTTPError(
            main.BIND_PHONE_CLAIM_URL, 401, "Unauthorized", {}, io.BytesIO(error_body)
        )
        with patch.object(main.urllib.request, "build_opener", return_value=opener):
            result = main.request_bind_phone_claim(TOKEN)
        self.assertEqual(result, {"success": False, "code": 401, "msg": "Rejected [disembunyikan]"})
        opener.open.assert_called_once()

    def test_redirect_handler_never_forwards_authorization(self):
        handler = main._NoClaimRedirect()
        self.assertIsNone(handler.redirect_request(None, None, 302, "Found", {}, "https://other.example/"))

    def test_network_error_is_sanitized_and_not_retried(self):
        opener = Mock()
        opener.open.side_effect = urllib.error.URLError("offline")
        with patch.object(main.urllib.request, "build_opener", return_value=opener):
            with self.assertRaisesRegex(main.BindPhoneClaimError, "Koneksi ke MaxAdz gagal"):
                main.request_bind_phone_claim(TOKEN)
        opener.open.assert_called_once()

    def test_invalid_json_fails_without_retry(self):
        opener = Mock()
        opener.open.return_value = response(b"not-json")
        with patch.object(main.urllib.request, "build_opener", return_value=opener):
            with self.assertRaisesRegex(main.BindPhoneClaimError, "bukan JSON"):
                main.request_bind_phone_claim(TOKEN)
        opener.open.assert_called_once()

    def test_already_claimed_is_not_reported_as_new_reward(self):
        with patch.object(main, "request_bind_phone_claim", return_value=success(True)) as request:
            result = main.claim_bind_phone(types.SimpleNamespace(), TOKEN)
        self.assertTrue(result)
        self.assertIn("sudah pernah diklaim", self.output.getvalue())
        self.assertNotIn("Reward BIND_PHONE", self.output.getvalue())
        request.assert_called_once_with(f"Bearer {TOKEN}")

    def test_new_reward_is_reported(self):
        with patch.object(main, "request_bind_phone_claim", return_value=success(False)):
            self.assertTrue(main.claim_bind_phone(types.SimpleNamespace(), TOKEN))
        self.assertIn("Reward BIND_PHONE: 50", self.output.getvalue())

    def test_missing_token_never_sends(self):
        with patch.object(main, "request_bind_phone_claim") as request:
            self.assertFalse(main.claim_bind_phone(types.SimpleNamespace(refresh_token="refresh-only")))
        request.assert_not_called()
        self.assertIn("Authorization MaxAdz kosong", self.output.getvalue())

    def test_access_token_from_client_attribute_or_headers(self):
        for client in (
            types.SimpleNamespace(access_token=TOKEN),
            types.SimpleNamespace(_access_token=TOKEN),
            types.SimpleNamespace(headers={"authorization": f"Bearer {TOKEN}"}),
            types.SimpleNamespace(_client=types.SimpleNamespace(headers={"Authorization": TOKEN})),
        ):
            with self.subTest(client=client):
                self.assertIn(TOKEN, main._client_access_token(client))
        self.assertIsNone(main._client_access_token(types.SimpleNamespace(refresh_token=TOKEN)))

    def test_saved_account_refresh_result_supplies_auth(self):
        client = Mock()
        client.refresh_session.return_value = {"data": {"accessToken": TOKEN}}
        client.refresh_token = "rotated-refresh"
        store = Mock()
        store.load.return_value = "old-refresh"
        db = Mock()
        with patch.object(main, "select_saved_account", return_value={"email": EMAIL}), \
             patch("builtins.input", return_value="y"), \
             patch.object(main, "show_balance", return_value="150"), \
             patch.object(main, "request_bind_phone_claim", return_value=success()) as request:
            main.bind_phone_claim_flow(client, db, store)
        client.set_tokens.assert_called_once_with("", "old-refresh")
        client.login.assert_not_called()
        request.assert_called_once_with(f"Bearer {TOKEN}")
        db.update_balance.assert_called_once_with(EMAIL, "150")
        store.save.assert_called_once_with(EMAIL, "rotated-refresh")

    def test_saved_account_fallback_login_supplies_auth(self):
        client = Mock()
        client.refresh_session.return_value = False
        client.login.return_value = {"success": True, "code": 0, "data": {
            "accessToken": TOKEN, "refreshToken": "new-refresh",
        }}
        client.refresh_token = "new-refresh"
        store = Mock()
        store.load.return_value = "old-refresh"
        db = Mock()
        with patch.object(main, "select_saved_account", return_value={"email": EMAIL}), \
             patch("builtins.input", return_value="y"), \
             patch.object(main, "masked_input", return_value="offline-password"), \
             patch.object(main, "show_balance", return_value=None), \
             patch.object(main, "request_bind_phone_claim", return_value=success()) as request:
            main.bind_phone_claim_flow(client, db, store)
        store.delete.assert_called_once_with(EMAIL)
        client.login.assert_called_once_with(EMAIL, "offline-password")
        request.assert_called_once_with(f"Bearer {TOKEN}")
        store.save.assert_any_call(EMAIL, "new-refresh")

    def test_saved_account_prompts_login_if_refreshed_session_hides_access_token(self):
        client = types.SimpleNamespace(
            set_tokens=Mock(), refresh_session=Mock(return_value=True),
            login=Mock(return_value={"success": True, "code": 0, "data": {
                "accessToken": TOKEN, "refreshToken": "new-refresh",
            }}),
        )
        store = Mock()
        store.load.return_value = "old-refresh"
        with patch.object(main, "masked_input", return_value="offline-password"):
            authenticated, token = main._authenticate_saved_account(
                client, store, EMAIL, require_access=True
            )
        self.assertTrue(authenticated)
        self.assertEqual(token, TOKEN)
        client.login.assert_called_once_with(EMAIL, "offline-password")
        store.delete.assert_not_called()

    def test_saved_account_cancel_sends_nothing(self):
        client = Mock()
        store = Mock()
        db = Mock()
        with patch.object(main, "select_saved_account", return_value={"email": EMAIL}), \
             patch("builtins.input", return_value="n"), \
             patch.object(main, "request_bind_phone_claim") as request:
            main.bind_phone_claim_flow(client, db, store)
        request.assert_not_called()
        store.load.assert_not_called()
        client.login.assert_not_called()

    def test_daily_and_bind_phone_are_independent(self):
        client = Mock()
        client.refresh_token = ""
        client.get_balance.return_value = {"success": True, "code": 0, "data": {"balance": 100}}
        db = Mock()
        store = Mock()
        with patch("builtins.input", side_effect=["n", "y"]), \
             patch.object(main, "request_bind_phone_claim", return_value=success()) as request:
            main.claim_and_refresh_balance(client, db, store, EMAIL, "id", authorization=TOKEN)
        client.claim_daily.assert_not_called()
        request.assert_called_once_with(f"Bearer {TOKEN}")
        db.upsert_account.assert_called_once_with(EMAIL, "id", "100", "SKIPPED", None)

    def test_failed_bind_phone_does_not_skip_balance_refresh(self):
        client = Mock()
        client.refresh_token = ""
        client.get_balance.return_value = {"success": True, "code": 0, "data": {"balance": 100}}
        db = Mock()
        store = Mock()
        with patch("builtins.input", side_effect=["n", "y"]), \
             patch.object(main, "request_bind_phone_claim", return_value={"success": False, "code": 401}):
            main.claim_and_refresh_balance(client, db, store, EMAIL, "id", authorization=TOKEN)
        self.assertEqual(client.get_balance.call_count, 2)
        db.upsert_account.assert_called_once_with(EMAIL, "id", "100", "SKIPPED", None)

    def test_auto_mode_still_claims_bind_phone_after_daily_error(self):
        client = Mock()
        client.refresh_token = ""
        client.get_balance.return_value = {"success": True, "code": 0, "data": {"balance": 100}}
        client.claim_daily.side_effect = RuntimeError("offline")
        db = Mock()
        store = Mock()
        with patch("builtins.input") as user_input, \
             patch.object(main, "request_bind_phone_claim", return_value=success()) as request:
            main.claim_and_refresh_balance(client, db, store, EMAIL, "id", auto_mode=True, authorization=TOKEN)
        user_input.assert_not_called()
        client.claim_daily.assert_called_once()
        request.assert_called_once_with(f"Bearer {TOKEN}")
        db.upsert_account.assert_called_once_with(EMAIL, "id", "100", "FAILED", None)

    def test_tempmail_menu_5_2_claims_bind_phone_after_daily_login(self):
        events = []
        client = Mock()
        client.refresh_token = "offline-refresh"
        client.send_code.return_value = {"success": True, "code": 0}

        def register(*args):
            events.append("register")
            return {"success": True, "code": 0, "data": {
                "accessToken": TOKEN, "refreshToken": "offline-refresh", "userId": "123",
            }}

        def daily():
            events.append("daily")
            return {"success": True, "code": 0, "data": {"rewardAmount": 10}}

        def bind(auth):
            events.append(("bind", auth))
            return success()

        client.register.side_effect = register
        client.claim_daily.side_effect = daily
        client.get_balance.return_value = {"success": True, "code": 0, "data": {"balance": 100}}
        db = Mock()
        store = Mock()
        store.save.return_value = True
        mail = Mock()
        mail.health.return_value = {"healthy": True}
        mail.create_alias.return_value = {"email": EMAIL, "token": "mail-token", "provider": "gmail"}
        mail.list_messages.return_value = [{"id": "message"}]
        mail.read_message.return_value = {"body": "offline"}
        mail.extract_otp.return_value = "123456"
        env = {"MAXADZ_REGISTER_PASSWORD": "offline-password", "MAXADZ_INVITE_CODE": "offline-invite"}
        with patch.dict(main.os.environ, env), \
             patch("builtins.input", side_effect=["2", "1", "n", ""]), \
             patch.object(main, "TempMailClient") as tempmail, \
             patch.object(main, "request_bind_phone_claim", side_effect=bind):
            tempmail.return_value.__enter__.return_value = mail
            main.tempmail_menu_flow(client, db, store)
        self.assertEqual(events, ["register", "daily", ("bind", f"Bearer {TOKEN}")])
        self.assertEqual(client.get_balance.call_count, 2)
        self.assertIn("claim login harian -> BIND_PHONE", self.output.getvalue())
        self.assertIn("setelah claim login harian", self.output.getvalue())
        db.upsert_account.assert_any_call(EMAIL, "123", "100", "SUCCESS", 10)

    def test_auto_mode_can_explicitly_skip_bind_phone(self):
        client = Mock()
        client.refresh_token = ""
        client.get_balance.return_value = {"success": True, "code": 0, "data": {"balance": 100}}
        client.claim_daily.return_value = {"success": True, "code": 0}
        with patch("builtins.input") as user_input, \
             patch.object(main, "request_bind_phone_claim") as request:
            main.claim_and_refresh_balance(
                client, Mock(), Mock(), EMAIL, "id", auto_mode=True,
                authorization=TOKEN, auto_bind_phone=False,
            )
        client.claim_daily.assert_called_once()
        request.assert_not_called()
        user_input.assert_not_called()

    def test_menu_exposes_bind_phone(self):
        main.UI.menu(0)
        self.assertIn("[06] Claim bonus BIND_PHONE", self.output.getvalue())


if __name__ == "__main__":
    unittest.main()
