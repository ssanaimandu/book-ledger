from __future__ import annotations

import ipaddress
import socket
from urllib.parse import urlparse

import httpx

_CGNAT_NET = ipaddress.ip_network("100.64.0.0/10")
_BLOCKED_HOST_SUFFIXES = (".local", ".localhost", ".internal", ".ts.net")


def _is_forbidden_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    if (
        ip_obj.is_private
        or ip_obj.is_loopback
        or ip_obj.is_link_local
        or ip_obj.is_multicast
        or ip_obj.is_reserved
        or ip_obj.is_unspecified
    ):
        return True
    if isinstance(ip_obj, ipaddress.IPv4Address) and ip_obj in _CGNAT_NET:
        return True
    if isinstance(ip_obj, ipaddress.IPv6Address) and ip_obj.ipv4_mapped is not None:
        return _is_forbidden_ip(ip_obj.ipv4_mapped)
    return False


def validate_webhook_url(url: str, *, resolve_dns: bool = False) -> tuple[bool, str]:
    """Validate webhook URL against SSRF (HTTPS only, no private/loopback/Tailnet targets)."""
    clean_url = url.strip()
    if not clean_url:
        return False, "유효한 웹훅 URL(https://...)이 설정되지 않았습니다."
    parsed = urlparse(clean_url)
    if parsed.scheme.lower() != "https" or not parsed.hostname:
        return False, "웹훅 URL은 https:// 형식만 허용됩니다."

    host = parsed.hostname.strip().lower().rstrip(".")
    if host == "localhost" or host.endswith(_BLOCKED_HOST_SUFFIXES):
        return False, "내부망/로컬 호스트는 웹훅 대상으로 사용할 수 없습니다."

    try:
        literal_ip = ipaddress.ip_address(host)
    except ValueError:
        literal_ip = None

    if literal_ip is not None:
        if _is_forbidden_ip(literal_ip):
            return False, "사설/루프백 IP는 웹훅 대상으로 사용할 수 없습니다."
        return True, clean_url

    if resolve_dns:
        port = parsed.port or 443
        try:
            infos = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
        except OSError:
            return False, "웹훅 호스트의 DNS를 확인할 수 없습니다."
        if not infos:
            return False, "웹훅 호스트의 IP를 확인할 수 없습니다."
        for info in infos:
            addr_str = info[4][0]
            try:
                resolved_ip = ipaddress.ip_address(addr_str)
            except ValueError:
                return False, "유효하지 않은 웹훅 대상 IP입니다."
            if _is_forbidden_ip(resolved_ip):
                return False, "사설/내부망 IP로 해석되는 웹훅 URL은 차단됩니다."

    return True, clean_url


async def send_webhook(
    http_client: httpx.AsyncClient | None,
    url: str,
    title: str,
    message: str,
) -> tuple[bool, str]:
    """Send Discord/Slack-compatible JSON webhook notification with SSRF protection. Never raises."""
    ok, validated_or_err = validate_webhook_url(url, resolve_dns=True)
    if not ok:
        return False, validated_or_err
    if http_client is None:
        return False, "HTTP 클라이언트가 준비되지 않았습니다."

    text = f"[BookLedger] {title}\n{message}"
    try:
        resp = await http_client.post(
            validated_or_err,
            json={"content": text, "text": text},
            timeout=5.0,
            follow_redirects=False,
        )
        if resp.status_code < 400:
            return True, f"전송 성공 (HTTP {resp.status_code})"
        return False, f"웹훅 오류 (HTTP {resp.status_code})"
    except Exception as exc:
        return False, f"전송 실패: {exc}"
