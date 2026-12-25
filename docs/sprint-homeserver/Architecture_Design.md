# 홈서버 연동 전체 아키텍처 개요

- **문서 상태**: 리뷰 반영 완료 (v2 — 서버/Android 설계 분리)
- **대상 스프린트**: `sprint-homeserver`
- **작성 기준일**: 2026-12-25

---

## 1. 문서 구성 (인덱스)

| 문서 / 파일 | 설명 |
| --- | --- |
| [Server_Design.md](Server_Design.md) | **서버 상세 설계** — Tailscale 사이드카, LiteLLM 무료 폴백 체인, `bookledger-api` REST API·SQLite 스키마·보안 가드·2단계 기동 절차 |
| [Android_Design.md](Android_Design.md) | **Android 연동 설계** — `AppContainer` 매핑, `HomeServerConfig`, 타임아웃 분리, `HomeServerCircuitBreaker`, 3단계 Fallback, 백업 가드, UI/테스트 계획 |
| [Design_Review.md](Design_Review.md) | **설계 리뷰 결과** — 리스크 7건 분석, 원본 초안 대비 개선점, 반영 현황 및 Phase 1~3 로드맵 |
| [docker-compose.yml](docker-compose.yml) | Tailscale + LiteLLM 즉시 실행용 Compose 파일 (`bookledger-api` 확장 블록 포함) |
| [config.yaml](config.yaml) | LiteLLM `book-cover-vision` 무료 모델 자동 폴백 설정 |
| [tailscale/serve.json](tailscale/serve.json) | `tailscale serve` 자동 HTTPS 프록시 규칙 (`AllowFunnel: false`) |
| [.env.example](.env.example) | 환경변수 템플릿 (`.env`는 Git 제외) |
| [.gitignore](.gitignore) | `.env`, `ts-state/`, `data/` Git 제외 규칙 |

---

## 2. 4계층 시스템 아키텍처

```mermaid
flowchart TD
    subgraph Phone["Android 기기 (BookLedger 앱)"]
        UI["Compose UI (Home / Scanner / Detail / Stats / Settings)"]
        Room["Room DB + DataStore (Local-First 진실 공급원)"]
        ML["온디바이스 ML Kit (ISBN 바코드 / 한국어 OCR / 페이지 OCR)"]
        CB["HomeServerCircuitBreaker (connect 5s / 쿨다운 60s)"]
        FallbackAPI["앱 직접 API Fallback (선택: 기기 내 키 보유 시)"]
    end

    VPN["Tailscale VPN (Tailnet 암호화 터널 / 자동 HTTPS)"]

    subgraph HomeServer["홈서버 (Docker Compose — 포트포워딩 없음)"]
        subgraph SharedNS["공유 네트워크 네임스페이스 (service:tailscale)"]
            TS["tailscale 사이드카 (443 HTTPS 종료 / AllowFunnel=false)"]
            API["bookledger-api (127.0.0.1:8080 / Stage 2)"]
            LLM["litellm Proxy (127.0.0.1:4000 / Stage 1 노출 -> Stage 2 내부 전용)"]
        end
        Data["./data 볼륨 (SQLite WAL / JSON 스냅샷 / 표지 파일)"]
        TSState["./ts-state 볼륨 (노드 상태)"]
        Config["./config.yaml (무료 모델 폴백 체인)"]
    end

    subgraph External["외부 서비스"]
        Gemini["Google AI Studio (Gemini Flash / Flash-Lite / Gemma)"]
        OpenRouter["OpenRouter (:free Vision 모델)"]
        NL["국립중앙도서관 ISBN 서지정보 API"]
        Covers["교보문고 표지 CDN / Open Library / Google Books"]
    end

    UI --> Room
    UI --> ML
    UI --> CB
    CB -->|"Tailscale ON 및 서버 정상"| VPN
    CB -.->|"장애 / VPN OFF / 502-504"| FallbackAPI
    CB -.->|"키 미설정 또는 직접 호출 실패"| ML

    VPN --> TS
    TS -->|"Stage 2: HTTPS 443 -> 127.0.0.1:8080"| API
    TS -.->|"Stage 1: HTTPS 443 -> 127.0.0.1:4000"| LLM
    API -->|"내부 루프백 호출"| LLM
    API --> Data
    TS --> TSState
    LLM --> Config

    LLM --> Gemini
    LLM --> OpenRouter
    API --> NL
    API --> Covers
    FallbackAPI -.-> Gemini
    FallbackAPI -.-> OpenRouter
    FallbackAPI -.-> NL
    FallbackAPI -.-> Covers
```

---

## 3. 핵심 시퀀스 (정상 원스톱 vs Fallback)

```mermaid
sequenceDiagram
    actor User as 사용자
    participant App as BookLedger 앱
    participant CB as CircuitBreaker
    participant API as bookledger-api
    participant LLM as litellm (127.0.0.1:4000)
    participant Ext as NL API / 표지 CDN

    User->>App: 표지 사진 촬영 (1024px JPEG 리사이징)
    App->>CB: 홈서버 호출 가능 여부 확인

    alt 정상 경로 (Tailscale ON / Circuit Closed)
        CB->>API: POST /api/books/recognize-cover (connect 5s, read 45s)
        API->>LLM: POST /v1/chat/completions (model="book-cover-vision")
        Note over LLM: Flash -> Flash-Lite -> Gemma -> OpenRouter :free 자동 폴백
        LLM-->>API: JSON (제목, 저자, 출판사)
        API->>Ext: 서지정보 + 표지 병렬 조회 및 SQLite 캐싱
        Ext-->>API: 도서 후보 목록
        API-->>App: 200 OK (extractedQuery + candidates)
        App-->>User: 후보 선택 화면 즉시 표시
    else Fallback 경로 (Tailscale OFF / 연결 실패 / 5xx)
        CB-->>App: Circuit Open (60초간 홈서버 우회)
        alt 기기에 직접 API 키가 설정된 경우
            App->>Ext: 기존 직접 경로 (Gemini -> OpenRouter) 호출
        else 키 미설정 또는 직접 호출 실패
            App->>App: 기기 내 ML Kit 한국어 OCR 실행
            App-->>User: OCR 텍스트 칩 선택 화면 표시
        end
    end
```

---

## 4. 계층별 책임 요약

| 계층 | 핵심 책임 | 장애 시 동작 |
| --- | --- | --- |
| **Tailscale 사이드카** | 포트포워딩 없는 암호화 터널, 자동 HTTPS(443), ACL(`autogroup:member` → `tag:bookledger:443`), `AllowFunnel: false` | 노드 다운/VPN OFF 시 앱이 5초 내 감지 후 우회 |
| **LiteLLM Proxy** | 외부 LLM 키 보관, `book-cover-vision` 무료 Vision 모델 자동 폴백 체인, 파라미터 정리(`drop_params: true`) | 429/503/타임아웃 시 다음 무료 모델로 자동 전환 |
| **`bookledger-api`** | Bearer 인증, ISBN 통합 캐시·병렬 표지 보완, 표지 원스톱 처리, 0권 가드 백업 스냅샷(30개), 표지 파일 보관 | 장애 시 앱이 직접 API 또는 로컬 모드로 전환 |
| **Android 앱** | Room DB 기반 Local-First 진실 공급원, 온디바이스 ML Kit, `HomeServerCircuitBreaker` 기반 3단계 Fallback | 오프라인·홈서버 중단 시 핵심 기능 100% 로컬 동작 |
