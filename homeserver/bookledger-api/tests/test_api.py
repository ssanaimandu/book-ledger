from __future__ import annotations

import asyncio
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

import httpx
from fastapi.testclient import TestClient
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.config import Settings
from app.main import create_app
from app.services.book_lookup import normalize_isbn13, parse_nl_items, parse_page_count
from app.services.litellm_client import LiteLLMClient, parse_extracted_query


def make_jpeg_bytes(size: tuple[int, int] = (32, 32)) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", size, color=(20, 90, 160)).save(buf, format="JPEG")
    return buf.getvalue()


class FakeLookupService:
    def __init__(self) -> None:
        self.isbn_calls = 0
        self.search_calls = 0
        self._cache: dict[str, dict] = {}

    async def find_by_isbn(self, isbn13: str):
        if isbn13 in self._cache:
            return self._cache[isbn13], True
        self.isbn_calls += 1
        if isbn13 == "9788966260959":
            book = {
                "isbn13": isbn13,
                "title": "Clean Code(클린 코드)",
                "author": "로버트 C. 마틴",
                "publisher": "인사이트",
                "pubYear": 2013,
                "rawCategory": "기술과학>컴퓨터",
                "categoryL1": "기술과학",
                "categoryL2": "컴퓨터",
                "totalPages": 584,
                "coverUrl": "https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/9788966260959.jpg",
                "sources": ["nl", "kyobo"],
            }
            self._cache[isbn13] = book
            return book, False
        return None, False

    async def search_by_query(self, title: str, author: str | None = None, limit: int = 10):
        self.search_calls += 1
        return [
            {
                "isbn13": "9788966260959",
                "title": title,
                "author": author or "",
                "publisher": "인사이트",
                "totalPages": 584,
                "sources": ["nl"],
            }
        ]


class FakeLiteLLMClient:
    def __init__(self) -> None:
        self.report_calls = 0

    async def check_health(self) -> str:
        return "reachable"

    async def extract_book_query(self, image_bytes: bytes, mime_type: str = "image/jpeg"):
        return (
            {"title": "클린 코드", "author": "로버트 C. 마틴", "publisher": "인사이트"},
            "book-cover-vision",
        )

    async def generate_monthly_report(self, compact_summary_json: str):
        self.report_calls += 1
        return (
            {
                "summary": "이번 달 기술서를 중심으로 꾸준히 읽으셨습니다.",
                "highlights": ["총 584페이지 완독", "연속 7일 독서"],
                "recommendations": [
                    {"title": "리팩터링 2판", "author": "마틴 파울러", "reason": "클린 코드 다음 단계로 좋습니다."}
                ],
            },
            "book-report-text",
        )


class BookLedgerApiTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.settings = Settings(
            api_token="test-secret-token",
            nl_api_key="dummy-nl-key",
            data_dir=Path(self._tmp.name),
            max_backup_snapshots=2,
            max_upload_bytes=50_000,
            max_backup_bytes=60_000,
            rate_limit_per_min=100,
            vision_rate_limit_per_min=2,
        )
        self.lookup = FakeLookupService()
        self.litellm = FakeLiteLLMClient()
        self.app = create_app(
            settings=self.settings,
            lookup_service=self.lookup,
            litellm_client=self.litellm,
        )
        self.headers = {"Authorization": "Bearer test-secret-token"}

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_helpers(self) -> None:
        self.assertEqual(normalize_isbn13("978-89-6626-095-9"), "9788966260959")
        self.assertEqual(normalize_isbn13("8966260959"), "9788966260959")
        self.assertIsNone(normalize_isbn13("invalid"))
        self.assertEqual(parse_page_count("584 p. ; 24 cm"), 584)
        self.assertEqual(parse_page_count("xxiv, 320쪽 : 삽화"), 320)

        parsed = parse_nl_items(
            {
                "docs": [
                    {
                        "EA_ISBN": "978-89-6626-095-9",
                        "TITLE": "Clean &amp; Code",
                        "AUTHOR": "마틴",
                        "PUBLISHER": "인사이트",
                        "PAGE": "584 p.",
                        "SUBJECT": "005.1",
                        "PUBLISH_PREDATE": "20131224",
                    }
                ]
            }
        )
        self.assertEqual(parsed[0]["title"], "Clean & Code")
        self.assertEqual(parsed[0]["categoryL1"], "총류")
        self.assertEqual(parsed[0]["pubYear"], 2013)

        extracted = parse_extracted_query('```json\n{"title":"토지","author":"박경리","publisher":null}\n```')
        self.assertEqual(extracted, {"title": "토지", "author": "박경리", "publisher": None})

    def test_health_and_auth(self) -> None:
        with TestClient(self.app) as client:
            r = client.get("/api/health")
            self.assertEqual(r.status_code, 200)
            self.assertEqual(r.json()["litellm"], "reachable")
            self.assertTrue(r.json()["nl_api_configured"])

            unauth = client.get("/api/books/isbn/9788966260959")
            self.assertEqual(unauth.status_code, 401)

            wrong = client.get(
                "/api/books/isbn/9788966260959",
                headers={"Authorization": "Bearer wrong-token"},
            )
            self.assertEqual(wrong.status_code, 401)

    def test_isbn_lookup_cache_and_404(self) -> None:
        with TestClient(self.app) as client:
            r1 = client.get("/api/books/isbn/978-89-6626-095-9", headers=self.headers)
            self.assertEqual(r1.status_code, 200)
            self.assertFalse(r1.json()["cacheHit"])

            r2 = client.get("/api/books/isbn/9788966260959", headers=self.headers)
            self.assertEqual(r2.status_code, 200)
            self.assertTrue(r2.json()["cacheHit"])
            self.assertEqual(self.lookup.isbn_calls, 1)

            r404 = client.get("/api/books/isbn/9780000000000", headers=self.headers)
            self.assertEqual(r404.status_code, 404)

    def test_recognize_cover_one_stop_and_guards(self) -> None:
        jpg = make_jpeg_bytes()
        with TestClient(self.app) as client:
            r1 = client.post(
                "/api/books/recognize-cover",
                headers=self.headers,
                files={"image": ("cover.jpg", jpg, "image/jpeg")},
            )
            self.assertEqual(r1.status_code, 200)
            body = r1.json()
            self.assertEqual(body["extractedQuery"]["title"], "클린 코드")
            self.assertEqual(len(body["candidates"]), 1)

            # Invalid image -> 400
            bad = client.post(
                "/api/books/recognize-cover",
                headers=self.headers,
                files={"image": ("bad.jpg", b"not-an-image", "image/jpeg")},
            )
            self.assertEqual(bad.status_code, 400)

            # Vision rate limit (limit=2) -> 3rd request returns 429
            limited = client.post(
                "/api/books/recognize-cover",
                headers=self.headers,
                files={"image": ("cover.jpg", jpg, "image/jpeg")},
            )
            self.assertEqual(limited.status_code, 429)

    def test_recognize_cover_413_too_large(self) -> None:
        oversized = b"x" * (self.settings.max_upload_bytes + 10)
        with TestClient(self.app) as client:
            r = client.post(
                "/api/books/recognize-cover",
                headers=self.headers,
                files={"image": ("big.jpg", oversized, "image/jpeg")},
            )
            self.assertEqual(r.status_code, 413)

    def test_backup_snapshots_and_empty_auto_guard(self) -> None:
        valid_backup = {
            "formatVersion": 1,
            "dbSchemaVersion": 1,
            "appVersion": "1.0.0",
            "counts": {"books": 2},
            "data": {"books": [{"id": 1}, {"id": 2}]},
        }
        empty_backup = {
            "formatVersion": 1,
            "dbSchemaVersion": 1,
            "appVersion": "1.0.0",
            "counts": {"books": 0},
            "data": {"books": []},
        }
        with TestClient(self.app) as client:
            r1 = client.post(
                "/api/backups?mode=manual",
                headers=self.headers,
                content=json.dumps(valid_backup),
            )
            self.assertEqual(r1.status_code, 201)

            # Auto backup with 0 books over existing valid snapshot -> 409
            r_guard = client.post(
                "/api/backups?mode=auto",
                headers=self.headers,
                content=json.dumps(empty_backup),
            )
            self.assertEqual(r_guard.status_code, 409)

            # Upload 2 more manual snapshots -> pruned to max_backup_snapshots=2
            r2 = client.post(
                "/api/backups?mode=manual",
                headers=self.headers,
                content=json.dumps(valid_backup),
            )
            r3 = client.post(
                "/api/backups?mode=manual",
                headers=self.headers,
                content=json.dumps(valid_backup),
            )
            self.assertEqual(r2.status_code, 201)
            self.assertEqual(r3.status_code, 201)

            listed = client.get("/api/backups", headers=self.headers).json()["snapshots"]
            self.assertEqual(len(listed), 2)

            latest = client.get("/api/backups/latest", headers=self.headers)
            self.assertEqual(latest.status_code, 200)
            self.assertEqual(latest.json()["counts"]["books"], 2)

            bad_name = client.get("/api/backups/..%2Fsecret.json", headers=self.headers)
            self.assertIn(bad_name.status_code, (400, 404))

    def test_encrypted_backup_blbak_round_trip_and_guards(self) -> None:
        blob = b"BLBK\x01" + bytes(range(64))
        with TestClient(self.app) as client:
            r = client.post(
                "/api/backups?mode=manual",
                headers={
                    **self.headers,
                    "Content-Type": "application/octet-stream",
                    "X-BookLedger-Book-Count": "5",
                    "X-BookLedger-Schema-Version": "1",
                    "X-BookLedger-App-Version": "1.1.0-rc.2",
                },
                content=blob,
            )
            self.assertEqual(r.status_code, 201)
            meta = r.json()
            self.assertTrue(meta["filename"].endswith(".blbak"))
            self.assertEqual(meta["bookCount"], 5)

            latest = client.get("/api/backups/latest", headers=self.headers)
            self.assertEqual(latest.status_code, 200)
            self.assertEqual(latest.headers["content-type"], "application/octet-stream")
            self.assertEqual(latest.content, blob)

            # Auto backup with 0 books over existing valid .blbak -> 409
            r_guard = client.post(
                "/api/backups?mode=auto",
                headers={
                    **self.headers,
                    "Content-Type": "application/octet-stream",
                    "X-BookLedger-Book-Count": "0",
                },
                content=b"BLBK\x01empty",
            )
            self.assertEqual(r_guard.status_code, 409)

            # Oversized backup -> 413
            oversized = b"BLBK\x01" + (b"z" * self.settings.max_backup_bytes)
            r_big = client.post(
                "/api/backups?mode=manual",
                headers={**self.headers, "Content-Type": "application/octet-stream"},
                content=oversized,
            )
            self.assertEqual(r_big.status_code, 413)

    def test_multi_user_backup_and_health_isolation(self) -> None:
        settings = Settings(
            api_token="default-tok",
            user_tokens={"default": "default-tok", "alice": "alice-tok", "bob": "bob-tok"},
            data_dir=Path(self._tmp.name) / "multi",
            max_backup_snapshots=5,
            max_backup_bytes=60_000,
        )
        app = create_app(settings=settings, lookup_service=self.lookup, litellm_client=self.litellm)
        alice_h = {"Authorization": "Bearer alice-tok"}
        bob_h = {"Authorization": "Bearer bob-tok"}
        with TestClient(app) as client:
            h_none = client.get("/api/health").json()
            self.assertIsNone(h_none["authenticated"])
            h_alice = client.get("/api/health", headers=alice_h).json()
            self.assertTrue(h_alice["authenticated"])
            self.assertEqual(h_alice["userId"], "alice")
            h_bad = client.get("/api/health", headers={"Authorization": "Bearer nope"}).json()
            self.assertFalse(h_bad["authenticated"])
            self.assertIsNone(h_bad["userId"])

            # Alice uploads her backup
            alice_blob = b"BLBK\x01alice-secret-data"
            up_a = client.post(
                "/api/backups?mode=manual",
                headers={**alice_h, "Content-Type": "application/octet-stream", "X-BookLedger-Book-Count": "3"},
                content=alice_blob,
            )
            self.assertEqual(up_a.status_code, 201)
            self.assertEqual(up_a.json()["userId"], "alice")

            # Bob cannot see Alice's backup
            self.assertEqual(client.get("/api/backups/latest", headers=bob_h).status_code, 404)
            self.assertEqual(client.get("/api/backups", headers=bob_h).json()["snapshots"], [])

            # Bob's 0-book auto backup succeeds because Bob has NO existing valid backups
            bob_empty = client.post(
                "/api/backups?mode=auto",
                headers={**bob_h, "Content-Type": "application/octet-stream", "X-BookLedger-Book-Count": "0"},
                content=b"BLBK\x01bob-empty",
            )
            self.assertEqual(bob_empty.status_code, 201)

            # Alice still gets her own backup
            alice_latest = client.get("/api/backups/latest", headers=alice_h)
            self.assertEqual(alice_latest.status_code, 200)
            self.assertEqual(alice_latest.content, alice_blob)

            # Separate directories on disk
            self.assertTrue((settings.backups_dir / "alice").is_dir())
            self.assertTrue((settings.backups_dir / "bob").is_dir())

    def test_admin_web_ui_users_settings_and_cache(self) -> None:
        settings = Settings(
            api_token="default-tok",
            admin_password="super-secret-admin-pw",
            nl_api_key="env-nl-key-12345",
            data_dir=Path(self._tmp.name) / "admin",
            max_backup_snapshots=10,
            max_backup_bytes=60_000,
            rate_limit_per_min=100,
        )
        app = create_app(settings=settings, lookup_service=self.lookup, litellm_client=self.litellm)
        with TestClient(app) as client:
            # HTML page served
            page = client.get("/admin")
            self.assertEqual(page.status_code, 200)
            self.assertIn("text/html", page.headers["content-type"])

            # Protected admin API requires login
            self.assertEqual(client.get("/admin/api/overview").status_code, 401)
            self.assertEqual(client.post("/admin/api/login", json={"password": "wrong"}).status_code, 401)

            # Valid login sets HttpOnly cookie
            login = client.post("/admin/api/login", json={"password": "super-secret-admin-pw"})
            self.assertEqual(login.status_code, 200)
            self.assertIn("bl_admin_session", login.cookies)

            # Create family user -> returned token works immediately
            created = client.post(
                "/admin/api/users",
                json={"userId": "wife", "displayName": "아내"},
            )
            self.assertEqual(created.status_code, 201)
            wife_tok = created.json()["token"]
            wife_h = {"Authorization": f"Bearer {wife_tok}"}

            # Admin list returns full tokens for both .env default and DB family users
            users_map = {u["userId"]: u for u in client.get("/admin/api/users").json()["users"]}
            self.assertEqual(users_map["default"]["token"], "default-tok")
            self.assertEqual(users_map["wife"]["token"], wife_tok)

            h = client.get("/api/health", headers=wife_h).json()
            self.assertTrue(h["authenticated"])
            self.assertEqual(h["userId"], "wife")

            up = client.post(
                "/api/backups?mode=manual",
                headers={**wife_h, "Content-Type": "application/octet-stream", "X-BookLedger-Book-Count": "2"},
                content=b"BLBK\x01wife-data",
            )
            self.assertEqual(up.status_code, 201)
            self.assertEqual(up.json()["userId"], "wife")

            # Disable user -> token immediately rejected (401)
            self.assertEqual(client.patch("/admin/api/users/wife", json={"isActive": False}).status_code, 200)
            self.assertEqual(client.get("/api/backups", headers=wife_h).status_code, 401)

            # Re-enable + rotate -> old token fails, new token works
            client.patch("/admin/api/users/wife", json={"isActive": True})
            rotated = client.post("/admin/api/users/wife/rotate")
            self.assertEqual(rotated.status_code, 200)
            new_tok = rotated.json()["token"]
            users_after_rot = {u["userId"]: u for u in client.get("/admin/api/users").json()["users"]}
            self.assertEqual(users_after_rot["wife"]["token"], new_tok)
            self.assertEqual(client.get("/api/backups", headers=wife_h).status_code, 401)
            self.assertEqual(
                client.get("/api/backups", headers={"Authorization": f"Bearer {new_tok}"}).status_code,
                200,
            )

            # Delete user
            self.assertEqual(client.delete("/admin/api/users/wife").status_code, 200)
            self.assertEqual(
                client.get("/api/backups", headers={"Authorization": f"Bearer {new_tok}"}).status_code,
                401,
            )

            # Runtime settings override + masking + reset
            s_get = client.get("/admin/api/settings").json()["settings"]
            self.assertTrue(s_get["nl_api_key"]["configured"])
            self.assertNotIn("env-nl-key-12345", s_get["nl_api_key"]["preview"])

            s_put = client.put(
                "/admin/api/settings",
                json={"max_backup_snapshots": 5, "nl_api_key": "new-nl-key-99999"},
            )
            self.assertEqual(s_put.status_code, 200)
            updated = s_put.json()["settings"]
            self.assertEqual(updated["max_backup_snapshots"]["value"], 5)
            self.assertTrue(updated["max_backup_snapshots"]["overridden"])
            self.assertTrue(updated["nl_api_key"]["overridden"])

            s_rst = client.delete("/admin/api/settings/max_backup_snapshots")
            self.assertEqual(s_rst.status_code, 200)
            self.assertEqual(s_rst.json()["settings"]["max_backup_snapshots"]["value"], 10)

            # Clear ISBN cache works
            cleared = client.delete("/admin/api/cache/isbn")
            self.assertEqual(cleared.status_code, 200)
            self.assertTrue(cleared.json()["ok"])

    def test_s1_s2_s3_s4_s8_and_a5_cached_monthly_report(self) -> None:
        settings = Settings(
            api_token="default-tok",
            admin_password="initial-admin-pw",
            data_dir=Path(self._tmp.name) / "s_all",
            max_backup_snapshots=10,
            max_backup_bytes=60_000,
            rate_limit_per_min=100,
            vision_rate_limit_per_min=10,
        )
        llm = FakeLiteLLMClient()
        app = create_app(settings=settings, lookup_service=self.lookup, litellm_client=llm)
        user_h = {"Authorization": "Bearer default-tok"}

        with TestClient(app) as client:
            # Login
            self.assertEqual(client.post("/admin/api/login", json={"password": "initial-admin-pw"}).status_code, 200)

            # S1: QR SVG endpoint
            qr = client.get("/admin/api/users/default/qr.svg")
            self.assertEqual(qr.status_code, 200)
            self.assertIn("image/svg+xml", qr.headers["content-type"])
            self.assertIn("<svg", qr.text)

            # S2: Upload backup -> browse -> download -> delete
            up = client.post(
                "/api/backups?mode=manual",
                headers={**user_h, "Content-Type": "application/octet-stream", "X-BookLedger-Book-Count": "4"},
                content=b"BLBK\x01sample-archive",
            )
            self.assertEqual(up.status_code, 201)
            fname = up.json()["filename"]
            snaps = client.get("/admin/api/backups").json()["snapshots"]
            self.assertEqual(len(snaps), 1)
            dl = client.get(f"/admin/api/backups/default/{fname}/download")
            self.assertEqual(dl.status_code, 200)
            self.assertEqual(dl.content, b"BLBK\x01sample-archive")
            self.assertEqual(client.delete(f"/admin/api/backups/default/{fname}").status_code, 200)
            self.assertEqual(client.get("/admin/api/backups").json()["snapshots"], [])

            # S3: API logs & errorsOnly filter (trigger a 404)
            client.get("/api/books/isbn/9780000000000", headers=user_h)
            all_logs = client.get("/admin/api/logs?limit=50").json()["logs"]
            self.assertTrue(len(all_logs) >= 2)
            err_logs = client.get("/admin/api/logs?errorsOnly=true").json()["logs"]
            self.assertTrue(any(l["statusCode"] == 404 for l in err_logs))

            # S4 + A5: Monthly report caches identical payload (only 1 LLM call!)
            report_req = {
                "yearMonth": "2026-12",
                "totalPages": 584,
                "completedCount": 1,
                "activeDays": 7,
                "streakDays": 7,
                "topCategories": ["기술과학"],
                "completedBooks": ["클린 코드"],
                "readingBooks": [],
            }
            r1 = client.post("/api/reports/monthly", headers=user_h, json=report_req)
            self.assertEqual(r1.status_code, 200)
            self.assertFalse(r1.json()["cached"])
            self.assertEqual(llm.report_calls, 1)

            r2 = client.post("/api/reports/monthly", headers=user_h, json=report_req)
            self.assertEqual(r2.status_code, 200)
            self.assertTrue(r2.json()["cached"])
            self.assertEqual(llm.report_calls, 1)  # Cache prevented second LLM call!

            stats = client.get("/admin/api/llm-stats?days=7").json()
            self.assertEqual(stats["totalCalls"], 1)
            self.assertEqual(stats["byModel"][0]["model"], "book-report-text")

            # S8: Webhook test validation without URL returns 400
            self.assertEqual(client.post("/admin/api/webhook/test", json={}).status_code, 400)

            # S8: Admin password change invalidates old password
            chg = client.post(
                "/admin/api/password",
                json={"currentPassword": "initial-admin-pw", "newPassword": "new-strong-password-123"},
            )
            self.assertEqual(chg.status_code, 200)
            client.post("/admin/api/logout")
            self.assertEqual(client.post("/admin/api/login", json={"password": "initial-admin-pw"}).status_code, 401)
            self.assertEqual(client.post("/admin/api/login", json={"password": "new-strong-password-123"}).status_code, 200)

    def test_cover_upload_and_fetch(self) -> None:
        jpg = make_jpeg_bytes()
        with TestClient(self.app) as client:
            put = client.put(
                "/api/covers/isbn-9788966260959",
                headers=self.headers,
                content=jpg,
            )
            self.assertEqual(put.status_code, 200)

            got = client.get("/api/covers/isbn-9788966260959", headers=self.headers)
            self.assertEqual(got.status_code, 200)
            self.assertEqual(got.headers["content-type"], "image/jpeg")
            self.assertEqual(got.content, jpg)

            invalid = client.put("/api/covers/a", headers=self.headers, content=jpg)
            self.assertEqual(invalid.status_code, 400)

    def test_client_config_endpoint(self) -> None:
        with TestClient(self.app) as client:
            unauth = client.get("/api/client-config")
            self.assertEqual(unauth.status_code, 401)

            ok = client.get("/api/client-config", headers=self.headers)
            self.assertEqual(ok.status_code, 200)
            self.assertEqual(
                ok.json(),
                {"userId": "default", "nlApiKey": "dummy-nl-key"},
            )

    def test_litellm_priority_fallback(self) -> None:
        calls: list[str] = []

        async def handler(request: httpx.Request) -> httpx.Response:
            payload = json.loads(request.content.decode("utf-8"))
            model = payload["model"]
            calls.append(model)
            if model == "gemini-flash":
                return httpx.Response(429, text="rate limited")
            return httpx.Response(
                200,
                json={
                    "model": model,
                    "choices": [
                        {"message": {"content": '{"title":"토지","author":"박경리","publisher":"마로니에북스"}'}}
                    ],
                },
            )

        async def run():
            transport = httpx.MockTransport(handler)
            async with httpx.AsyncClient(transport=transport) as http:
                client = LiteLLMClient(
                    http_client=http,
                    base_url="http://litellm.local/v1",
                    master_key="sk-test",
                    vision_priority_provider=lambda: ("gemini-flash", "gemini-flash-lite", "gemma-vision"),
                )
                return await client.extract_book_query(make_jpeg_bytes())

        extracted, model_used = asyncio.run(run())
        self.assertEqual(calls, ["gemini-flash", "gemini-flash-lite"])
        self.assertEqual(model_used, "gemini-flash-lite")
        self.assertEqual(extracted["title"], "토지")

    def test_admin_model_priority_update_and_reset(self) -> None:
        settings = Settings(
            api_token="default-tok",
            admin_password="admin-password-test",
            data_dir=Path(self._tmp.name) / "prio",
        )
        app = create_app(settings=settings, lookup_service=self.lookup, litellm_client=self.litellm)
        with TestClient(app) as client:
            self.assertEqual(
                client.post("/admin/api/login", json={"password": "admin-password-test"}).status_code,
                200,
            )
            initial = client.get("/admin/api/settings").json()
            self.assertIn("availableModels", initial)
            self.assertEqual(
                initial["settings"]["vision_model_priority"]["value"],
                ["gemini-flash", "gemini-flash-lite", "gemma-vision", "openrouter-free-vision"],
            )

            put = client.put(
                "/admin/api/settings",
                json={
                    "vision_model_priority": ["gemma-vision", "gemini-flash", "gemma-vision"],
                    "report_model_priority": "gemini-flash-lite, gemini-flash",
                },
            )
            self.assertEqual(put.status_code, 200)
            updated = put.json()["settings"]
            self.assertEqual(updated["vision_model_priority"]["value"], ["gemma-vision", "gemini-flash"])
            self.assertTrue(updated["vision_model_priority"]["overridden"])
            self.assertEqual(updated["report_model_priority"]["value"], ["gemini-flash-lite", "gemini-flash"])

            bad = client.put("/admin/api/settings", json={"vision_model_priority": []})
            self.assertEqual(bad.status_code, 400)

            rst = client.delete("/admin/api/settings/vision_model_priority")
            self.assertEqual(rst.status_code, 200)
            self.assertEqual(
                rst.json()["settings"]["vision_model_priority"]["value"],
                ["gemini-flash", "gemini-flash-lite", "gemma-vision", "openrouter-free-vision"],
            )

    def test_reset_admin_password_env_flag(self) -> None:
        data_dir = Path(self._tmp.name) / "reset_pw"
        normal_settings = Settings(
            api_token="default-tok",
            admin_password="env-initial-password",
            reset_admin_password=False,
            data_dir=data_dir,
        )
        app1 = create_app(settings=normal_settings, lookup_service=self.lookup, litellm_client=self.litellm)
        with TestClient(app1) as client:
            self.assertEqual(client.post("/admin/api/login", json={"password": "env-initial-password"}).status_code, 200)
            self.assertEqual(
                client.post(
                    "/admin/api/password",
                    json={"currentPassword": "env-initial-password", "newPassword": "db-custom-password-123"},
                ).status_code,
                200,
            )
            self.assertFalse(client.get("/admin/api/settings").json()["resetAdminPasswordActive"])

        # Restart without reset flag -> DB password must persist
        app2 = create_app(settings=normal_settings, lookup_service=self.lookup, litellm_client=self.litellm)
        with TestClient(app2) as client:
            self.assertEqual(client.post("/admin/api/login", json={"password": "env-initial-password"}).status_code, 401)
            self.assertEqual(client.post("/admin/api/login", json={"password": "db-custom-password-123"}).status_code, 200)

        # Restart with reset flag -> DB override cleared, .env password restored
        reset_settings = Settings(
            api_token="default-tok",
            admin_password="env-initial-password",
            reset_admin_password=True,
            data_dir=data_dir,
        )
        app3 = create_app(settings=reset_settings, lookup_service=self.lookup, litellm_client=self.litellm)
        with TestClient(app3) as client:
            self.assertEqual(client.post("/admin/api/login", json={"password": "db-custom-password-123"}).status_code, 401)
            self.assertEqual(client.post("/admin/api/login", json={"password": "env-initial-password"}).status_code, 200)
            info = client.get("/admin/api/settings").json()
            self.assertTrue(info["resetAdminPasswordActive"])
            self.assertFalse(info["passwordOverridden"])

    def test_google_oauth_login_and_admin_email_binding(self) -> None:
        async def fake_verifier(token: str, client_id: str):
            mapping = {
                "valid-wife-id-token-123456": {"email": "Wife@Gmail.com", "name": "아내"},
                "valid-owner-id-token-123456": {"email": "owner@gmail.com", "name": "주인"},
                "unregistered-id-token-123456": {"email": "stranger@gmail.com", "name": "외부인"},
            }
            if token not in mapping:
                raise ValueError("invalid token")
            return mapping[token]

        settings = Settings(
            api_token="default-tok",
            admin_password="admin-password-google",
            nl_api_key="server-nl-key-xyz",
            google_oauth_client_id="test-client-id.apps.googleusercontent.com",
            data_dir=Path(self._tmp.name) / "google_auth",
        )
        app = create_app(
            settings=settings,
            lookup_service=self.lookup,
            litellm_client=self.litellm,
            google_token_verifier=fake_verifier,
        )
        with TestClient(app) as client:
            self.assertTrue(client.get("/api/health").json()["google_oauth_configured"])
            self.assertEqual(
                client.post("/admin/api/login", json={"password": "admin-password-google"}).status_code,
                200,
            )

            created = client.post(
                "/admin/api/users",
                json={"userId": "wife", "displayName": "아내", "googleEmail": "wife@gmail.com"},
            )
            self.assertEqual(created.status_code, 201)
            wife_tok = created.json()["token"]
            self.assertEqual(created.json()["user"]["googleEmail"], "wife@gmail.com")

            # Bind default admin account to owner@gmail.com
            self.assertEqual(
                client.patch("/admin/api/users/default", json={"googleEmail": "owner@gmail.com"}).status_code,
                200,
            )

            # Duplicate email rejected
            dup = client.post(
                "/admin/api/users",
                json={"userId": "kid", "displayName": "아이", "googleEmail": "owner@gmail.com"},
            )
            self.assertEqual(dup.status_code, 409)

            # Valid wife login (case-insensitive email match)
            r_wife = client.post("/api/auth/google", json={"idToken": "valid-wife-id-token-123456"})
            self.assertEqual(r_wife.status_code, 200)
            self.assertEqual(r_wife.json()["userId"], "wife")
            self.assertEqual(r_wife.json()["apiToken"], wife_tok)
            self.assertEqual(r_wife.json()["nlApiKey"], "server-nl-key-xyz")

            # Valid default owner login
            r_owner = client.post("/api/auth/google", json={"idToken": "valid-owner-id-token-123456"})
            self.assertEqual(r_owner.status_code, 200)
            self.assertEqual(r_owner.json()["userId"], "default")
            self.assertEqual(r_owner.json()["apiToken"], "default-tok")

            # Unregistered email -> 403
            r_stranger = client.post("/api/auth/google", json={"idToken": "unregistered-id-token-123456"})
            self.assertEqual(r_stranger.status_code, 403)

            # Invalid token -> 401
            r_bad = client.post("/api/auth/google", json={"idToken": "totally-invalid-token-123456"})
            self.assertEqual(r_bad.status_code, 401)

            # Disabled user -> 403
            self.assertEqual(client.patch("/admin/api/users/wife", json={"isActive": False}).status_code, 200)
            r_disabled = client.post("/api/auth/google", json={"idToken": "valid-wife-id-token-123456"})
            self.assertEqual(r_disabled.status_code, 403)

    def test_family_shelf_isbn_and_owner_sharing(self) -> None:
        settings = Settings(
            api_token="default-tok",
            admin_password="admin-password-shelf",
            user_tokens={"default": "default-tok", "alice": "alice-tok", "bob": "bob-tok"},
            data_dir=Path(self._tmp.name) / "family_shelf",
        )
        app = create_app(settings=settings, lookup_service=self.lookup, litellm_client=self.litellm)
        alice_h = {"Authorization": "Bearer alice-tok"}
        bob_h = {"Authorization": "Bearer bob-tok"}

        with TestClient(app) as client:
            # Unauthenticated -> 401
            self.assertEqual(client.get("/api/family/shelf/isbn/9788966260959").status_code, 401)

            # Alice syncs ISBN list (includes invalid & duplicate & hyphenated)
            sync_res = client.put(
                "/api/family/shelf",
                headers=alice_h,
                json={"isbns": ["978-89-6626-095-9", "9788966260959", "invalid"]},
            )
            self.assertEqual(sync_res.status_code, 200)
            self.assertEqual(sync_res.json(), {"userId": "alice", "count": 1})

            # Bob sees Alice as owner (only userId & displayName, no ratings)
            bob_lookup = client.get("/api/family/shelf/isbn/9788966260959", headers=bob_h)
            self.assertEqual(bob_lookup.status_code, 200)
            self.assertEqual(
                bob_lookup.json(),
                {"isbn13": "9788966260959", "owners": [{"userId": "alice", "displayName": "alice"}]},
            )

            # Alice excludes herself
            alice_lookup = client.get("/api/family/shelf/isbn/9788966260959", headers=alice_h)
            self.assertEqual(alice_lookup.status_code, 200)
            self.assertEqual(alice_lookup.json()["owners"], [])

            # Alice clears her shelf -> Bob no longer sees her
            client.put("/api/family/shelf", headers=alice_h, json={"isbns": []})
            bob_after = client.get("/api/family/shelf/isbn/9788966260959", headers=bob_h)
            self.assertEqual(bob_after.json()["owners"], [])

    def test_google_registration_request_and_admin_approval(self) -> None:
        async def fake_verifier(token: str, client_id: str):
            mapping = {
                "mom-id-token-1234567890": {"email": "Mom@Gmail.com", "name": "엄마 구글이름"},
            }
            if token not in mapping:
                raise ValueError("invalid token")
            return mapping[token]

        settings = Settings(
            api_token="default-tok",
            admin_password="admin-password-signup",
            nl_api_key="server-nl-key-signup",
            google_oauth_client_id="test-client-id.apps.googleusercontent.com",
            data_dir=Path(self._tmp.name) / "google_signup",
        )
        app = create_app(
            settings=settings,
            lookup_service=self.lookup,
            litellm_client=self.litellm,
            google_token_verifier=fake_verifier,
        )
        with TestClient(app) as client:
            # 1) Unregistered login returns 403 with code="unregistered"
            r1 = client.post("/api/auth/google", json={"idToken": "mom-id-token-1234567890"})
            self.assertEqual(r1.status_code, 403)
            self.assertEqual(r1.json()["code"], "unregistered")
            self.assertEqual(r1.json()["email"], "mom@gmail.com")
            self.assertEqual(r1.json()["googleName"], "엄마 구글이름")

            # 2) Submit registration request -> 201 pending
            req_res = client.post(
                "/api/auth/google/register-request",
                json={
                    "idToken": "mom-id-token-1234567890",
                    "displayName": "엄마",
                    "note": "안방 폰입니다",
                },
            )
            self.assertEqual(req_res.status_code, 201)
            self.assertEqual(req_res.json()["status"], "pending")
            req_id = req_res.json()["id"]

            # Login now reports pending
            r_pending = client.post("/api/auth/google", json={"idToken": "mom-id-token-1234567890"})
            self.assertEqual(r_pending.status_code, 403)
            self.assertEqual(r_pending.json()["code"], "registration_pending")

            # 3) Admin overview and list show pending request
            self.assertEqual(
                client.post("/admin/api/login", json={"password": "admin-password-signup"}).status_code,
                200,
            )
            ov = client.get("/admin/api/overview").json()
            self.assertEqual(ov["pendingRegistrationCount"], 1)
            listed = client.get("/admin/api/registration-requests").json()["requests"]
            self.assertEqual(len(listed), 1)
            self.assertEqual(listed[0]["displayName"], "엄마")
            self.assertEqual(listed[0]["note"], "안방 폰입니다")

            # 4) Reject request -> login reports registration_rejected
            rej = client.post(f"/admin/api/registration-requests/{req_id}/reject")
            self.assertEqual(rej.status_code, 200)
            r_rejected = client.post("/api/auth/google", json={"idToken": "mom-id-token-1234567890"})
            self.assertEqual(r_rejected.status_code, 403)
            self.assertEqual(r_rejected.json()["code"], "registration_rejected")

            # 5) Re-submit moves back to pending
            reapply = client.post(
                "/api/auth/google/register-request",
                json={"idToken": "mom-id-token-1234567890", "displayName": "어머니", "note": "재신청"},
            )
            self.assertEqual(reapply.status_code, 201)
            self.assertEqual(reapply.json()["status"], "pending")
            self.assertEqual(client.get("/admin/api/overview").json()["pendingRegistrationCount"], 1)

            # 6) Approve request -> creates user & allows Google login
            appr = client.post(
                f"/admin/api/registration-requests/{req_id}/approve",
                json={"userId": "mom", "displayName": "어머니"},
            )
            self.assertEqual(appr.status_code, 200)
            mom_token = appr.json()["token"]
            self.assertEqual(client.get("/admin/api/overview").json()["pendingRegistrationCount"], 0)

            r_ok = client.post("/api/auth/google", json={"idToken": "mom-id-token-1234567890"})
            self.assertEqual(r_ok.status_code, 200)
            self.assertEqual(r_ok.json()["userId"], "mom")
            self.assertEqual(r_ok.json()["displayName"], "어머니")
            self.assertEqual(r_ok.json()["apiToken"], mom_token)
            self.assertEqual(r_ok.json()["nlApiKey"], "server-nl-key-signup")

            # 7) Already-registered account cannot submit registration request
            r_dup = client.post(
                "/api/auth/google/register-request",
                json={"idToken": "mom-id-token-1234567890", "displayName": "중복"},
            )
            self.assertEqual(r_dup.status_code, 409)


if __name__ == "__main__":
    unittest.main()
