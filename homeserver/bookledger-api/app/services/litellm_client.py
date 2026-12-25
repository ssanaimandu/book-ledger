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

_CODE_FENCE_RE = re.compile(r"^```(?:json)?\s*|\s*```$", re.IGNORECASE | re.MULTILINE)


def parse_extracted_query(raw_text: str) -> dict[str, str | None]:
    cleaned = _CODE_FENCE_RE.sub("", raw_text).strip()
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start == -1 or end == -1 or end <= start:
        raise ValueError(f"LLM response does not contain valid JSON: {raw_text[:200]}")
    data = json.loads(cleaned[start : end + 1])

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


class LiteLLMClient:
    def __init__(
        self,
        http_client: httpx.AsyncClient,
        base_url: str,
        master_key: str,
        vision_model: str = "book-cover-vision",
        vision_model_provider: Any = None,
    ) -> None:
        self._http = http_client
        self._base_url = base_url.rstrip("/")
        self._master_key = master_key.strip()
        self._vision_model_static = vision_model
        self._vision_model_provider = vision_model_provider

    @property
    def _vision_model(self) -> str:
        if self._vision_model_provider is not None:
            return str(self._vision_model_provider()).strip() or self._vision_model_static
        return self._vision_model_static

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

    async def extract_book_query(
        self, image_bytes: bytes, mime_type: str = "image/jpeg"
    ) -> tuple[dict[str, str | None], str]:
        if not self._master_key:
            raise RuntimeError("LITELLM_MASTER_KEY is not configured.")

        encoded = base64.b64encode(image_bytes).decode("ascii")
        payload: dict[str, Any] = {
            "model": self._vision_model,
            "temperature": 0.0,
            "messages": [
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
            ],
        }
        headers = {
            "Authorization": f"Bearer {self._master_key}",
            "Content-Type": "application/json",
        }
        resp = await self._http.post(
            f"{self._base_url}/chat/completions",
            json=payload,
            headers=headers,
            timeout=40.0,
        )
        if resp.status_code >= 400:
            raise RuntimeError(f"LiteLLM error HTTP {resp.status_code}: {resp.text[:300]}")
        body = resp.json()
        content = body["choices"][0]["message"]["content"]
        if isinstance(content, list):
            content = " ".join(str(part.get("text", "")) for part in content if isinstance(part, dict))
        extracted = parse_extracted_query(str(content))
        model_used = str(body.get("model") or self._vision_model)
        return extracted, model_used
