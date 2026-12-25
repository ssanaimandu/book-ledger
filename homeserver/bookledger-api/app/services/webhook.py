from __future__ import annotations

import httpx


async def send_webhook(
    http_client: httpx.AsyncClient | None,
    url: str,
    title: str,
    message: str,
) -> tuple[bool, str]:
    """Send Discord/Slack-compatible JSON webhook notification. Never raises."""
    clean_url = url.strip()
    if not clean_url or not clean_url.startswith(("https://", "http://")):
        return False, "유효한 웹훅 URL(https://...)이 설정되지 않았습니다."
    if http_client is None:
        return False, "HTTP 클라이언트가 준비되지 않았습니다."

    text = f"[BookLedger] {title}\n{message}"
    try:
        resp = await http_client.post(
            clean_url,
            json={"content": text, "text": text},
            timeout=5.0,
        )
        if resp.status_code < 400:
            return True, f"전송 성공 (HTTP {resp.status_code})"
        return False, f"웹훅 오류 (HTTP {resp.status_code})"
    except Exception as exc:
        return False, f"전송 실패: {exc}"
