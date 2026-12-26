from __future__ import annotations

import base64
import json
import re
from typing import Any

import httpx

EXTRACTION_PROMPT = (
    '이 책 표지 이미지에서 도서의 본 제목, 저자, 출판사를 추출하세요. '
    '홍보 문구("베스트셀러", "100만 부 돌파" 등), 띠지 문구, 부제는 제외하고 아래 JSON 형식만 출력하세요.\n'
    '{"title":"제목","author":"저자 또는 null","publisher":"출판사 또는 null"}'
)

REPORT_PROMPT = (
    "다음은 한 사용자의 월간 독서 통계 요약 JSON입니다. "
    "토큰을 최소화해 한국어로 간결하게 분석하고 아래 JSON 형식만 출력하세요.\n"
    '{"summary":"2문장 이내 월간 독서 요약","highlights":["핵심 포인트 2~3개"],'
    '"recommendations":[{"title":"추천 책 제목","author":"저자","reason":"한 줄 추천 이유"}]}\n'
    "recommendations는 최대 3권만 제안하세요.\n입력: "
)

_CODE_FENCE_RE = re.compile(r"^```(?:json)?\s*|\s*```$", re.IGNORECASE | re.MULTILINE)


def _extract_json_object(raw_text: str) -> dict[str, Any]:
    cleaned = _CODE_FENCE_RE.sub("", raw_text).strip()
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start == -1 or end == -1 or end <= start:
        raise ValueError(f"LLM response does not contain valid JSON: {raw_text[:200]}")
    return json.loads(cleaned[start : end + 1])


def parse_extracted_query(raw_text: str) -> dict[str, str | None]:
    data = _extract_json_object(raw_text)
    title = str(data.get("title") or "").strip()
    if not title or title.lower() == "null":
        raise ValueError("Extracted book title is empty.")

    def _opt(key: str) -> str | None:
        val = data.get(key)
        if val is None:
            return None
        text = str(val).strip()
        if not text or text.lower() == "null":
            return None
        return text

    return {
        "title": title,
        "author": _opt("author"),
        "publisher": _opt("publisher"),
    }


def parse_monthly_report(raw_text: str) -> dict[str, Any]:
    data = _extract_json_object(raw_text)
    summary = str(data.get("summary") or "").strip()
    if not summary:
        raise ValueError("Report summary is empty.")
    highlights = [
        str(x).strip() for x in (data.get("highlights") or []) if str(x).strip()
    ][:4]
    recs: list[dict[str, str]] = []
    for item in (data.get("recommendations") or [])[:3]:
        if not isinstance(item, dict):
            continue
        title = str(item.get("title") or "").strip()
        if not title:
            continue
        recs.append(
            {
                "title": title,
                "author": str(item.get("author") or "").strip(),
                "reason": str(item.get("reason") or "").strip(),
            }
        )
    return {
        "summary": summary,
        "highlights": highlights,
        "recommendations": recs,
    }


class LiteLLMClient:
    def __init__(
        self,
        http_client: httpx.AsyncClient,
        base_url: str,
        master_key: str,
        vision_model: str = "book-cover-vision",
        report_model: str = "book-report-text",
        vision_model_provider: Any = None,
        report_model_provider: Any = None,
        vision_priority_provider: Any = None,
        report_priority_provider: Any = None,
    ) -> None:
        self._http = http_client
        self._base_url = base_url.rstrip("/")
        self._master_key = master_key.strip()
        self._vision_model_static = vision_model
        self._report_model_static = report_model
        self._vision_model_provider = vision_model_provider
        self._report_model_provider = report_model_provider
        self._vision_priority_provider = vision_priority_provider
        self._report_priority_provider = report_priority_provider

    @property
    def _vision_model(self) -> str:
        if self._vision_model_provider is not None:
            return str(self._vision_model_provider()).strip() or self._vision_model_static
        return self._vision_model_static

    @property
    def _report_model(self) -> str:
        if self._report_model_provider is not None:
            return str(self._report_model_provider()).strip() or self._report_model_static
        return self._report_model_static

    @staticmethod
    def _normalize_models(raw: Any, fallback: str) -> list[str]:
        items: list[str] = []
        seen: set[str] = set()
        if raw is not None:
            for m in raw:
                text = str(m).strip()
                if text and text not in seen:
                    seen.add(text)
                    items.append(text)
        return items if items else [fallback]

    @property
    def _vision_models(self) -> list[str]:
        raw = self._vision_priority_provider() if self._vision_priority_provider is not None else None
        return self._normalize_models(raw, self._vision_model)

    @property
    def _report_models(self) -> list[str]:
        raw = self._report_priority_provider() if self._report_priority_provider is not None else None
        return self._normalize_models(raw, self._report_model)

    @property
    def root_url(self) -> str:
        if self._base_url.endswith("/v1"):
            return self._base_url[:-3]
        return self._base_url

    async def check_health(self) -> str:
        try:
            resp = await self._http.get(f"{self.root_url}/health/liveliness", timeout=3.0)
            return "reachable" if resp.status_code < 400 else f"http_{resp.status_code}"
        except Exception:
            return "unreachable"

    async def list_models(self) -> list[str]:
        if not self._master_key:
            return []
        try:
            headers = {"Authorization": f"Bearer {self._master_key}"}
            resp = await self._http.get(f"{self._base_url}/models", headers=headers, timeout=3.0)
            if resp.status_code >= 400:
                return []
            body = resp.json()
            data = body.get("data") if isinstance(body, dict) else None
            if not isinstance(data, list):
                return []
            ids = {str(item.get("id") or "").strip() for item in data if isinstance(item, dict)}
            return sorted(i for i in ids if i)
        except Exception:
            return []

    async def _call_chat_with_priority(
        self,
        *,
        models: list[str],
        messages: list[dict[str, Any]],
        temperature: float,
        timeout: float,
        parser: Any,
        max_tokens: int | None = None,
    ) -> tuple[Any, str]:
        if not self._master_key:
            raise RuntimeError("LITELLM_MASTER_KEY is not configured.")

        headers = {
            "Authorization": f"Bearer {self._master_key}",
            "Content-Type": "application/json",
        }
        errors: list[str] = []
        for model in models:
            payload: dict[str, Any] = {
                "model": model,
                "temperature": temperature,
                "messages": messages,
            }
            if max_tokens is not None:
                payload["max_tokens"] = max_tokens
            try:
                resp = await self._http.post(
                    f"{self._base_url}/chat/completions",
                    json=payload,
                    headers=headers,
                    timeout=timeout,
                )
                if resp.status_code >= 400:
                    raise RuntimeError(f"HTTP {resp.status_code}: {resp.text[:300]}")
                body = resp.json()
                content = body["choices"][0]["message"]["content"]
                if isinstance(content, list):
                    content = " ".join(str(part.get("text", "")) for part in content if isinstance(part, dict))
                parsed = parser(str(content))
                model_used = str(body.get("model") or model)
                return parsed, model_used
            except Exception as exc:
                errors.append(f"{model}: {exc}")

        raise RuntimeError("All models failed: " + " | ".join(errors))

    async def extract_book_query(
        self, image_bytes: bytes, mime_type: str = "image/jpeg"
    ) -> tuple[dict[str, str | None], str]:
        encoded = base64.b64encode(image_bytes).decode("ascii")
        messages: list[dict[str, Any]] = [
            {
                "role": "user",
                "content": [
                    {"type": "text", "text": EXTRACTION_PROMPT},
                    {
                        "type": "image_url",
                        "image_url": {"url": f"data:{mime_type};base64,{encoded}"},
                    },
                ],
            }
        ]
        return await self._call_chat_with_priority(
            models=self._vision_models,
            messages=messages,
            temperature=0.0,
            timeout=40.0,
            parser=parse_extracted_query,
        )

    async def generate_monthly_report(
        self, compact_summary_json: str
    ) -> tuple[dict[str, Any], str]:
        messages: list[dict[str, Any]] = [
            {
                "role": "user",
                "content": REPORT_PROMPT + compact_summary_json,
            }
        ]
        return await self._call_chat_with_priority(
            models=self._report_models,
            messages=messages,
            temperature=0.3,
            max_tokens=450,
            timeout=35.0,
            parser=parse_monthly_report,
        )
