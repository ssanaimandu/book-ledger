# 홈서버 설계서 (Tailscale + LiteLLM + `bookledger-api`)

- **문서 상태**: 리뷰 반영 완료 (v2)
- **대상 스프린트**: `sprint-homeserver`
- **작성 기준일**: 2026-12-25
- **연관 문서**: [Architecture_Design.md](Architecture_Design.md), [Android_Design.md](Android_Design.md), [Design_Review.md](Design_Review.md)
- **함께 제공되는 실행 파일**: [docker-compose.yml](docker-compose.yml), [config.yaml](config.yaml), [tailscale/serve.json](tailscale/serve.json), [.env.example](.env.example), [.gitignore](.gitignore)

---

## 1. 서버 목표 및 보안 원칙

1. **포트포워딩 0개 & 외부 인터넷 비노출**
   - 어떤 컨테이너도 호스트 OS 포트(`ports:`)를 바인딩하지 않는다.
   - `tailscale` 사이드카와 `network_mode: "service:tailscale"`로 네트워크 네임스페이스를 공유하고, `tailscale serve` 자동 HTTPS(443)로만 Tailnet 내부에 노출한다.
   - `AllowFunnel`은 반드시 `false`로 고정한다.
2. **컨테이너별 최소 권한 환경변수 분리 (리뷰 반영)**
   - `env_file: .env` 전체 공유를 금지한다.
   - `TS_AUTHKEY`는 `tailscale` 컨테이너에만, `GEMINI_API_KEY`·`OPENROUTER_API_KEY`·`LITELLM_MASTER_KEY`는 `litellm`에만, `NL_API_KEY`·`BOOKLEDGER_API_TOKEN` 등은 `bookledger-api`에만 명시 주입한다.
3. **2단계 전환 가능한 배포 구조**
   - **Stage 1 (즉시 기동 가능)**: 같은 디렉터리의 [docker-compose.yml](docker-compose.yml)로 **Tailscale + LiteLLM**만 먼저 띄워 `https://bookledger.<tailnet>.ts.net` → `127.0.0.1:4000`으로 동작 검증.
   - **Stage 2 (`bookledger-api` 합류)**: `bookledger-api` 컨테이너 주석을 해제하고 [tailscale/serve.json](tailscale/serve.json) 프록시 대상을 `4000` → `8080`으로 전환해 **`litellm(4000)`을 루프백 내부 전용으로 격리**한다.

---

## 2. 디렉터리 구조

```text
docs/sprint-homeserver/         # (배포 시 홈서버 ~/homeserver/bookledger 로 복사)
├── Architecture_Design.md      # 전체 아키텍처 개요 및 문서 인덱스
├── Server_Design.md            # 본 문서 (서버 상세 설계)
├── Android_Design.md           # Android 연동 상세 설계
├── Design_Review.md            # 설계 리뷰 및 반영 현황
├── .env.example                # 환경변수 템플릿
├── .gitignore                  # .env, ts-state/, data/ 제외
├── docker-compose.yml          # Tailscale + LiteLLM (+ bookledger-api 확장 블록)
├── config.yaml                 # LiteLLM 무료 Vision 모델 폴백 체인
├── tailscale/
│   └── serve.json              # HTTPS 443 프록시 규칙 (AllowFunnel: false)
└── (운영 시 생성/추가)
    ├── .env                    # 실제 비밀키 (Git 제외)
    ├── ts-state/               # Tailscale 노드 상태 볼륨 (Git 제외)
    ├── data/                   # SQLite DB, 백업 스냅샷, 표지 파일 (Git 제외)
    └── bookledger-api/         # Stage 2 FastAPI 서버 소스 및 Dockerfile
```

---

## 3. Tailscale 사이드카 구성 (리뷰 #3, #4 반영)

### 3.1 Tailscale Admin Console 사전 수동 설정
1. **MagicDNS 활성화**: `DNS` → `Enable MagicDNS`
2. **HTTPS Certificates 활성화**: `DNS` → `HTTPS Certificates` → `Enable HTTPS`
3. **ACL 정책 설정** (`tag:android` 제거 → 개인 기기 소유권 유지)

```json
{
  "tagOwners": {
    "tag:bookledger": ["autogroup:admin"]
  },
  "acls": [
    {
      "action": "accept",
      "src": ["autogroup:member"],
      "dst": ["tag:bookledger:443"]
    }
  ]
}
```

4. **Auth Key 발급**: `Settings` → `Keys` → `Generate auth key`
   - `Reusable`: OFF (최초 등록 후 `./ts-state` 볼륨으로 상태 유지)
   - `Ephemeral`: OFF (컨테이너 재시작 시 노드 유지)
   - `Pre-approved`: ON
   - `Tags`: **`tag:bookledger`** 필수 선택 (**리뷰 #4 반영**: 태그 노드는 기본 180일 Key Expiry가 비활성화됨)
   - *(권장)* 재배포 자동화가 필요하면 `devices:core` Write 권한의 OAuth Client Secret 사용을 고려한다.

### 3.2 `tailscale` 헬스체크 강화
- 단순 `tailscale status --peers=false`는 인증 완료 전에도 0을 반환할 수 있으므로 `BackendState`가 `"Running"`인지 확인한다.
- 적용 완료: [docker-compose.yml](docker-compose.yml)

```yaml
healthcheck:
  test: ["CMD-SHELL", "tailscale status --json | grep -q '\"BackendState\":\"Running\"'"]
  interval: 10s
  timeout: 5s
  retries: 6
  start_period: 15s
```

### 3.3 `tailscale/serve.json` 전환 규칙
- **Stage 1 (현재 파일 기본값)**: `http://127.0.0.1:4000` (Tailscale + LiteLLM 단독 기동 검증용)
- **Stage 2 (`bookledger-api` 활성화 후)**: `http://127.0.0.1:8080`으로 변경 (`litellm:4000`은 `bookledger-api`만 루프백으로 호출)
- 두 단계 모두 `"AllowFunnel": { "${TS_CERT_DOMAIN}:443": false }` 유지 필수.

---

## 4. LiteLLM Proxy 구성 (리뷰 #5 반영)

- **실행 파일**: [config.yaml](config.yaml)
- **모델 별칭 및 무료 폴백 체인**:
  - `book-cover-vision` (1순위 `gemini/gemini-2.5-flash`)
    - 폴백 순서: `gemini-flash-lite` (`gemini/gemini-2.5-flash-lite`) → `gemma-vision` (`gemini/gemma-3-27b-it`) → `openrouter-free-vision` (`openrouter/qwen/qwen2.5-vl-32b-instruct:free`)
  - `book-report-text` (향후 AI 독서 리포트 확장용)
    - 폴백 순서: `gemini-flash-lite` → `gemma-vision`
- **라우터 및 안정성 설정**:
  - `router_settings`: `num_retries: 1`, `timeout: 30`, `cooldown_time: 60`
  - `litellm_settings`: `drop_params: true` (Gemma 계열의 JSON 모드 미지원 HTTP 400 방지), `request_timeout: 45`
- **메모리 제한 및 이미지 고정 (리뷰 #5 반영)**:
  - 유휴 시 300~500MB RAM 사용을 고려해 `mem_limit: 768m` 적용.
  - 운영 안정화를 위해 `ghcr.io/berriai/litellm:main-stable` 롤링 태그 대신 검증된 버전 태그(예: `main-v1.xx.x-stable`)로 고정할 것을 권장한다.
- **응답 파싱 주의**:
  - `gemma-*` 모델이 ```` ```json ... ``` ```` 코드펜스를 포함해 응답할 수 있으므로 `bookledger-api` 파서에서 코드펜스를 제거한 뒤 JSON을 디코딩한다.

---

## 5. 추가 서버 앱 (`bookledger-api`) 상세 설계

### 5.1 권장 기술 스택 및 실행 옵션
- **런타임**: Python 3.12-slim
- **프레임워크**: FastAPI + Uvicorn (**단일 워커 `--workers 1`** — 리뷰 #6 SQLite 잠금 예방)
- **HTTP 클라이언트**: `httpx.AsyncClient` (커넥션 풀 재사용, 외부 API별 타임아웃 분리)
- **DB**: `aiosqlite` (SQLite, `WAL` 모드 + `busy_timeout=5000`)
- **이미지 처리/검증**: `Pillow` (유효 이미지 확인 및 폭주 방지)
- **메모리 제한**: `mem_limit: 256m`

### 5.2 인증 및 보안 가드
- **1차 방어**: Tailscale ACL (`autogroup:member` → `tag:bookledger:443`)
- **2차 방어**: `/api/health`를 제외한 모든 엔드포인트는 `Authorization: Bearer <BOOKLEDGER_API_TOKEN>`을 `hmac.compare_digest`로 상수 시간 검증 (불일치/누락 시 `401 Unauthorized`).
- **업로드 용량 상한 (리뷰 #7 반영)**: `MAX_UPLOAD_BYTES=5242880` (5MB). 초과 시 `413 Payload Too Large`로 즉시 거부.
- **빈 백업 업로드 차단 가드 (리뷰 #2 반영)**: `POST /api/backups?mode=auto` 요청 시 `counts.books == 0`이고 서버에 기존 유효 스냅샷이 존재하면 `409 Conflict`로 거부해 빈 DB가 정상 백업을 덮어쓰지 못하게 한다.

### 5.3 REST API 명세

| Method | Path | 인증 | 설명 | 주요 상태 코드 |
| --- | --- | --- | --- | --- |
| `GET` | `/api/health` | 불필요 | 서버 상태, LiteLLM 도달 여부, NL API 키 설정 여부 반환 | `200` |
| `GET` | `/api/books/isbn/{isbn}` | Bearer | SQLite 캐시 → 국립중앙도서관 + 교보문고 CDN / Open Library / Google Books 병렬 조회·보완 | `200`, `400`, `404` |
| `GET` | `/api/books/search?q=&author=&limit=10` | Bearer | 키워드 도서 검색 프록시 + 표지 URL 보완 | `200`, `400` |
| `POST` | `/api/books/recognize-cover` | Bearer | `multipart/form-data`(`image`) → LiteLLM `book-cover-vision` → 통합 도서 검색 원스톱 | `200`, `400`, `413`, `502` |
| `POST` | `/api/backups?mode=auto\|manual` | Bearer | 타임스탬프 JSON 스냅샷 누적 저장(최근 30개 보존), `mode=auto` 시 0권 가드 적용 | `201`, `400`, `409`, `413` |
| `GET` | `/api/backups` | Bearer | 저장된 백업 스냅샷 목록 조회 (최신순) | `200` |
| `GET` | `/api/backups/latest` | Bearer | 최신 백업 JSON 파일 다운로드 | `200`, `404` |
| `GET` | `/api/backups/{filename}` | Bearer | 특정 시점 스냅샷 다운로드 (롤백 복원용) | `200`, `404` |
| `PUT` | `/api/covers/{coverKey}` | Bearer | 직접 촬영 표지 이미지 업로드 (최대 5MB, `isbn-{isbn13}` 또는 SHA-256 키) | `200`, `400`, `413` |
| `GET` | `/api/covers/{coverKey}` | Bearer | 보관된 표지 이미지 조회 | `200`, `404` |

#### 주요 응답 예시

**`GET /api/health`**
```json
{
  "status": "ok",
  "version": "1.0.0",
  "litellm": "reachable",
  "nl_api_configured": true,
  "timestamp": "2026-12-25T20:45:00+09:00"
}
```

**`POST /api/books/recognize-cover`**
```json
{
  "extractedQuery": {
    "title": "클린 코드",
    "author": "로버트 C. 마틴",
    "publisher": "인사이트"
  },
  "modelUsed": "book-cover-vision",
  "candidates": [
    {
      "isbn13": "9788966260959",
      "title": "Clean Code(클린 코드)",
      "author": "로버트 C. 마틴",
      "publisher": "인사이트",
      "totalPages": 584,
      "category": "IT/컴퓨터",
      "coverUrl": "https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/9788966260959.jpg",
      "sources": ["nl", "kyobo"]
    }
  ]
}
```

### 5.4 SQLite 스키마 및 저장 정책 (리뷰 #1, #2, #6 반영)

```sql
PRAGMA journal_mode = WAL;
PRAGMA busy_timeout = 5000;

CREATE TABLE IF NOT EXISTS isbn_cache (
    isbn13 TEXT PRIMARY KEY,
    payload_json TEXT NOT NULL,
    sources TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS backup_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    filename TEXT NOT NULL UNIQUE,
    source_mode TEXT NOT NULL DEFAULT 'manual',
    schema_version INTEGER NOT NULL,
    app_version TEXT NOT NULL,
    book_count INTEGER NOT NULL,
    size_bytes INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS cover_files (
    cover_key TEXT PRIMARY KEY,
    filename TEXT NOT NULL,
    content_type TEXT NOT NULL,
    size_bytes INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    updated_at INTEGER NOT NULL
);
```

- **`isbn_cache` TTL**: 정상 조회 **30일**, 미존재(`null`) 결과 **1일**.
- **`backup_snapshots` 보존 정책**: 단일 파일 덮어쓰기 금지. `bookledger_backup_YYYYMMDD_HHMMSS.json` 형태로 누적 저장하고, `MAX_BACKUP_SNAPSHOTS=30` 초과 시 가장 오래된 파일부터 정리한다.
- **`cover_files.cover_key` 규칙 (리뷰 #1 반영)**: 로컬 Room auto-increment `id: Long`에 의존하지 않고, ISBN이 있으면 `isbn-{isbn13}`, 없으면 이미지/메타 기반 SHA-256 해시(`sha256-{prefix16}`)를 사용한다.

---

## 6. 단계별 기동 및 검증 절차

### Stage 1: Tailscale + LiteLLM 즉시 기동 (현재 파일 그대로)
1. `.env.example`을 `.env`로 복사하고 `TS_AUTHKEY`, `LITELLM_MASTER_KEY`, `GEMINI_API_KEY`, `OPENROUTER_API_KEY` 입력.
2. 문법 검증 및 기동:
   ```bash
   docker compose config --quiet
   docker compose up -d
   ```
3. 상태 및 포트 격리 확인:
   ```bash
   docker compose ps
   docker exec bookledger-tailscale tailscale status
   docker exec bookledger-tailscale tailscale serve status
   ss -tlnp | grep -E "4000|8080" || echo "OK: no host port exposed"
   docker exec bookledger-litellm env | grep TS_AUTHKEY || echo "OK: TS_AUTHKEY isolated"
   ```
4. Tailnet 연결 기기에서 LiteLLM 호출 테스트:
   ```bash
   curl -i https://bookledger.<tailnet>.ts.net/v1/models
   curl -s https://bookledger.<tailnet>.ts.net/v1/models \
     -H "Authorization: Bearer <LITELLM_MASTER_KEY>"
   ```

### Stage 2: `bookledger-api` 합류 후 전환
1. `bookledger-api/` 구현 완료 후 [docker-compose.yml](docker-compose.yml)의 `bookledger-api` 주석 해제.
2. [tailscale/serve.json](tailscale/serve.json)의 프록시 대상을 `http://127.0.0.1:4000` → `http://127.0.0.1:8080`으로 변경.
3. `docker compose up -d --build` 재기동 후 아래 검증:
   - `GET /api/health` → `200 OK`, `"litellm": "reachable"`
   - 토큰 미첨부 `GET /api/books/isbn/9788966260959` → `401 Unauthorized`
   - 유효 토큰 `GET /api/books/isbn/9788966260959` → `200 OK` (2회차 캐시 히트)
   - `book_count == 0`으로 `POST /api/backups?mode=auto` 호출 → 기존 백업 존재 시 `409 Conflict`
   - 5MB 초과 파일 업로드 → `413 Payload Too Large`
   - Tailscale Admin Console에서 `bookledger` 노드의 `Key expiry: Disabled` 육안 확인
