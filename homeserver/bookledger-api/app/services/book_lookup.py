from __future__ import annotations

import asyncio
import html
import re
from typing import Any

import httpx

from app.db import Database

NL_ENDPOINT_URL = "https://www.nl.go.kr/seoji/SearchApi.do"
GOOGLE_BOOKS_URL = "https://www.googleapis.com/books/v1/volumes"

CACHE_TTL_HIT_SECONDS = 30 * 24 * 60 * 60
CACHE_TTL_MISS_SECONDS = 24 * 60 * 60

_NUMBER_RE = re.compile(r"(\d+)")
_KDC_PREFIX_RE = re.compile(r"^(\d)\d*.*$")
_KDC_MAP = {
    "0": "총류",
    "1": "철학",
    "2": "종교",
    "3": "사회과학",
    "4": "자연과학",
    "5": "기술과학",
    "6": "예술",
    "7": "언어",
    "8": "문학",
    "9": "역사",
}


def normalize_isbn13(raw: str) -> str | None:
    cleaned = re.sub(r"[^0-9Xx]", "", raw).upper()
    if len(cleaned) == 13 and cleaned.isdigit() and cleaned.startswith(("978", "979")):
        return cleaned
    if len(cleaned) == 10 and cleaned[:9].isdigit():
        body = "978" + cleaned[:9]
        total = sum(int(ch) * (1 if idx % 2 == 0 else 3) for idx, ch in enumerate(body))
        check = (10 - (total % 10)) % 10
        return body + str(check)
    return None


def parse_page_count(raw_page: str | None) -> int:
    if not raw_page:
        return 0
    main_part = raw_page.split(";")[0].split(":")[0].strip()
    matches = _NUMBER_RE.findall(main_part)
    if not matches:
        return 0
    value = int(matches[-1])
    return value if value > 0 else 0


def map_subject(raw_subject: str | None) -> tuple[str, str | None]:
    value = (raw_subject or "").strip()
    if not value:
        return "미분류", None
    kdc_match = _KDC_PREFIX_RE.match(value)
    if kdc_match:
        return _KDC_MAP.get(kdc_match.group(1), "미분류"), None
    if ">" in value:
        parts = [p.strip() for p in value.split(">") if p.strip()]
        return (parts[0] if parts else "미분류"), (parts[1] if len(parts) > 1 else None)
    return value, None


def _clean_text(value: Any) -> str:
    if value is None:
        return ""
    return html.unescape(str(value)).strip()


def parse_nl_items(payload: dict[str, Any]) -> list[dict[str, Any]]:
    if str(payload.get("RESULT", "")).upper() == "ERROR" or payload.get("ERR_CODE"):
        raise RuntimeError(
            f"National Library API error ({payload.get('ERR_CODE', '')}): {payload.get('ERR_MESSAGE', '')}"
        )
    docs = payload.get("docs") or []
    items: list[dict[str, Any]] = []
    for doc in docs:
        raw_isbn = _clean_text(doc.get("EA_ISBN")).replace("-", "")
        raw_cat = _clean_text(doc.get("SUBJECT")) or None
        cat_l1, cat_l2 = map_subject(raw_cat)
        raw_date = _clean_text(doc.get("PUBLISH_PREDATE")) or _clean_text(doc.get("PUBLISH_DATE"))
        pub_year = int(raw_date[:4]) if len(raw_date) >= 4 and raw_date[:4].isdigit() else None
        if pub_year is not None and not (1000 <= pub_year <= 9999):
            pub_year = None
        items.append(
            {
                "isbn13": raw_isbn or None,
                "title": _clean_text(doc.get("TITLE")),
                "author": _clean_text(doc.get("AUTHOR")),
                "publisher": _clean_text(doc.get("PUBLISHER")) or None,
                "pubYear": pub_year,
                "rawCategory": raw_cat,
                "categoryL1": cat_l1,
                "categoryL2": cat_l2,
                "totalPages": parse_page_count(doc.get("PAGE")),
                "coverUrl": None,
                "sources": ["nl"],
            }
        )
    return items


def kyobo_cover_url(isbn13: str) -> str:
    return f"https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/{isbn13}.jpg"


def open_library_cover_url(isbn13: str) -> str:
    return f"https://covers.openlibrary.org/b/isbn/{isbn13}-L.jpg?default=false"


class BookLookupService:
    def __init__(
        self,
        http_client: httpx.AsyncClient,
        db: Database,
        nl_api_key: str,
        google_books_api_key: str = "",
        nl_api_key_provider: Any = None,
        google_books_api_key_provider: Any = None,
    ) -> None:
        self._http = http_client
        self._db = db
        self._nl_api_key_static = nl_api_key.strip()
        self._google_books_api_key_static = google_books_api_key.strip()
        self._nl_api_key_provider = nl_api_key_provider
        self._google_books_api_key_provider = google_books_api_key_provider

    @property
    def _nl_api_key(self) -> str:
        if self._nl_api_key_provider is not None:
            return str(self._nl_api_key_provider()).strip()
        return self._nl_api_key_static

    @property
    def _google_books_api_key(self) -> str:
        if self._google_books_api_key_provider is not None:
            return str(self._google_books_api_key_provider()).strip()
        return self._google_books_api_key_static

    async def find_by_isbn(self, isbn13: str) -> tuple[dict[str, Any] | None, bool]:
        """Returns (book_dict_or_none, cache_hit)."""
        hit, cached = await self._db.get_isbn_cache(isbn13)
        if hit:
            return cached, True

        nl_task = self._fetch_nl_isbn(isbn13)
        gb_task = self._fetch_google_books_isbn(isbn13)
        cover_task = self._resolve_cover(isbn13)
        nl_item, gb_item, (cover_url, cover_source) = await asyncio.gather(
            nl_task, gb_task, cover_task
        )

        merged = self._merge_isbn_results(isbn13, nl_item, gb_item, cover_url, cover_source)
        if merged is None:
            await self._db.set_isbn_cache(isbn13, None, [], CACHE_TTL_MISS_SECONDS)
            return None, False

        await self._db.set_isbn_cache(
            isbn13, merged, merged.get("sources", []), CACHE_TTL_HIT_SECONDS
        )
        return merged, False

    async def search_by_query(
        self, title: str, author: str | None = None, limit: int = 10
    ) -> list[dict[str, Any]]:
        clean_title = title.strip()
        if not clean_title:
            return []
        clean_author = (author or "").strip() or None
        clamped_limit = max(1, min(20, limit))

        items: list[dict[str, Any]] = []
        if self._nl_api_key:
            items = await self._fetch_nl_query(clean_title, clean_author, clamped_limit)
            if not items and clean_author:
                items = await self._fetch_nl_query(clean_title, None, clamped_limit)

        if not items:
            items = await self._fetch_google_books_query(clean_title, clean_author, clamped_limit)

        # Enrich top results with keyless cover URLs in parallel (capped for speed)
        enrich_targets = items[: min(len(items), 6)]
        cover_results = await asyncio.gather(
            *(
                self._resolve_cover(item["isbn13"])
                if item.get("isbn13") and not item.get("coverUrl")
                else asyncio.sleep(0, result=(item.get("coverUrl"), None))
                for item in enrich_targets
            )
        )
        for item, (cover_url, cover_source) in zip(enrich_targets, cover_results):
            if cover_url and not item.get("coverUrl"):
                item["coverUrl"] = cover_url
                if cover_source and cover_source not in item["sources"]:
                    item["sources"].append(cover_source)

        return items[:clamped_limit]

    async def _fetch_nl_isbn(self, isbn13: str) -> dict[str, Any] | None:
        if not self._nl_api_key:
            return None
        try:
            resp = await self._http.get(
                NL_ENDPOINT_URL,
                params={
                    "cert_key": self._nl_api_key,
                    "result_style": "json",
                    "page_no": 1,
                    "page_size": 1,
                    "isbn": isbn13,
                },
                timeout=8.0,
            )
            resp.raise_for_status()
            items = parse_nl_items(resp.json())
            return items[0] if items else None
        except Exception:
            return None

    async def _fetch_nl_query(
        self, title: str, author: str | None, limit: int
    ) -> list[dict[str, Any]]:
        params: dict[str, Any] = {
            "cert_key": self._nl_api_key,
            "result_style": "json",
            "page_no": 1,
            "page_size": limit,
            "title": title,
        }
        if author:
            params["author"] = author
        try:
            resp = await self._http.get(NL_ENDPOINT_URL, params=params, timeout=8.0)
            resp.raise_for_status()
            return parse_nl_items(resp.json())
        except Exception:
            return []

    async def _fetch_google_books_isbn(self, isbn13: str) -> dict[str, Any] | None:
        params: dict[str, Any] = {"q": f"isbn:{isbn13}", "maxResults": 1}
        if self._google_books_api_key:
            params["key"] = self._google_books_api_key
        try:
            resp = await self._http.get(GOOGLE_BOOKS_URL, params=params, timeout=6.0)
            resp.raise_for_status()
            items = self._parse_google_books_items(resp.json(), fallback_isbn=isbn13)
            return items[0] if items else None
        except Exception:
            return None

    async def _fetch_google_books_query(
        self, title: str, author: str | None, limit: int
    ) -> list[dict[str, Any]]:
        query = f"intitle:{title}"
        if author:
            query += f" inauthor:{author}"
        params: dict[str, Any] = {"q": query, "maxResults": min(limit, 10)}
        if self._google_books_api_key:
            params["key"] = self._google_books_api_key
        try:
            resp = await self._http.get(GOOGLE_BOOKS_URL, params=params, timeout=6.0)
            resp.raise_for_status()
            return self._parse_google_books_items(resp.json())
        except Exception:
            return []

    @staticmethod
    def _parse_google_books_items(
        payload: dict[str, Any], fallback_isbn: str | None = None
    ) -> list[dict[str, Any]]:
        results: list[dict[str, Any]] = []
        for entry in payload.get("items") or []:
            info = entry.get("volumeInfo") or {}
            title = _clean_text(info.get("title"))
            if not title:
                continue
            isbn13 = fallback_isbn
            for ident in info.get("industryIdentifiers") or []:
                if ident.get("type") == "ISBN_13":
                    candidate = normalize_isbn13(str(ident.get("identifier", "")))
                    if candidate:
                        isbn13 = candidate
                        break
            authors = info.get("authors") or []
            pub_date = _clean_text(info.get("publishedDate"))
            pub_year = int(pub_date[:4]) if len(pub_date) >= 4 and pub_date[:4].isdigit() else None
            categories = info.get("categories") or []
            raw_cat = _clean_text(categories[0]) if categories else None
            cat_l1, cat_l2 = map_subject(raw_cat)
            image_links = info.get("imageLinks") or {}
            thumb = image_links.get("thumbnail") or image_links.get("smallThumbnail")
            if isinstance(thumb, str) and thumb.startswith("http://"):
                thumb = "https://" + thumb[len("http://"):]
            page_count = info.get("pageCount")
            total_pages = int(page_count) if isinstance(page_count, int) and page_count > 0 else 0
            results.append(
                {
                    "isbn13": isbn13,
                    "title": title,
                    "author": ", ".join(_clean_text(a) for a in authors if a),
                    "publisher": _clean_text(info.get("publisher")) or None,
                    "pubYear": pub_year,
                    "rawCategory": raw_cat,
                    "categoryL1": cat_l1,
                    "categoryL2": cat_l2,
                    "totalPages": total_pages,
                    "coverUrl": thumb,
                    "sources": ["google_books"],
                }
            )
        return results

    async def _resolve_cover(self, isbn13: str) -> tuple[str | None, str | None]:
        cleaned = normalize_isbn13(isbn13)
        if not cleaned:
            return None, None
        for source, url in (
            ("kyobo", kyobo_cover_url(cleaned)),
            ("open_library", open_library_cover_url(cleaned)),
        ):
            try:
                resp = await self._http.head(url, follow_redirects=True, timeout=4.0)
                ctype = resp.headers.get("content-type", "").lower()
                if resp.status_code < 400 and ctype.startswith("image/"):
                    return url, source
            except Exception:
                continue
        return None, None

    @staticmethod
    def _merge_isbn_results(
        isbn13: str,
        nl_item: dict[str, Any] | None,
        gb_item: dict[str, Any] | None,
        cover_url: str | None,
        cover_source: str | None,
    ) -> dict[str, Any] | None:
        if nl_item is None and gb_item is None:
            return None

        base = dict(nl_item) if nl_item is not None else dict(gb_item)  # type: ignore[arg-type]
        base["isbn13"] = base.get("isbn13") or isbn13
        sources = list(base.get("sources") or [])

        if nl_item is not None and gb_item is not None:
            if not base.get("totalPages") and gb_item.get("totalPages"):
                base["totalPages"] = gb_item["totalPages"]
                if "google_books" not in sources:
                    sources.append("google_books")
            if not base.get("publisher") and gb_item.get("publisher"):
                base["publisher"] = gb_item["publisher"]
            if not base.get("pubYear") and gb_item.get("pubYear"):
                base["pubYear"] = gb_item["pubYear"]
            if not base.get("coverUrl") and gb_item.get("coverUrl"):
                base["coverUrl"] = gb_item["coverUrl"]
                if "google_books" not in sources:
                    sources.append("google_books")

        if cover_url:
            base["coverUrl"] = cover_url
            if cover_source and cover_source not in sources:
                sources.append(cover_source)

        base["sources"] = sources
        return base
