# 홈서버 연동 아키텍처 설계 리뷰

- **리뷰 대상**: [Architecture_Design.md](Architecture_Design.md) (원본 초안: `/Users/ssanaimandu/Downloads/tailscale_litellm.md`)
- **리뷰 기준일**: 2026-12-25
- **결론 요약**: **리뷰 지적 사항 7건 모두 설계서 및 실행 파일에 반영 완료** — Phase 1(Stage 1 Tailscale + LiteLLM 즉시 기동 → Stage 2 `bookledger-api` 합류 및 Android 연동) 착수 가능.

---

## 1. 총평 및 아키텍처 강점

1. **보안 모델이 매우 단순하고 강함**
   - 포트포워딩 0개, `AllowFunnel: false`, `tailscale serve` 자동 HTTPS, 그리고 Stage 2 기준 `litellm(4000)` 루프백 격리까지 더해져 **홈서버가 외부 인터넷에 전혀 노출되지 않는다.**
   - 기존 초안에서 지적된 **컨테이너 간 `env_file` 전체 공유 문제**를 해결해 `TS_AUTHKEY`가 `litellm`이나 `bookledger-api`에 노출되지 않는다.
2. **유지보수성과 비용 효율의 균형**
   - 무료 Vision 모델 ID가 자주 바뀌는 환경에서 LiteLLM `config.yaml`만 수정해 대응할 수 있어 **APK 재빌드·재배포 빈도가 크게 줄어든다.**
   - 국립중앙도서관 + 교보문고 CDN + Open Library + Google Books를 서버에서 병렬 조회·캐싱하면 모바일 데이터 절약과 속도 개선을 동시에 얻는다.
3. **Local-First 철학 훼손 없음**
   - `HomeServerCircuitBreaker`(connect 5s / 쿨다운 60s) 덕분에 홈서버를 끄거나 Tailscale을 꺼도 앱 사용성이 무너지지 않는다.

---

## 2. 발견된 리스크 및 보완 검토 항목 (7건) — 반영 현황

| # | 심각도 | 항목 | 문제점 및 영향 | 권장 해결책 | 반영 상태 |
| --- | :---: | --- | --- | --- | --- |
| 1 | **높음** | Room DB `BookEntity`에 글로벌 UUID 부재 | 현재 v1 스키마는 기기 로컬 auto-increment `id: Long`만 사용한다. 향후 태블릿·새 폰과 병합(멀티 기기 동기화)하거나 `id`를 서버 표지 키로 쓰면 **서로 다른 책이 같은 ID로 충돌**할 수 있다. | **Phase 1~2**는 단일 기기 스냅샷 백업으로 제한하고, 표지 키는 `isbn-{isbn13}` 또는 SHA-256 해시를 사용한다. 멀티 기기 동기화 시점에 Room DB v2(`sync_uuid`) 마이그레이션을 분리한다. | **반영 완료** ([Server_Design.md](Server_Design.md), [Android_Design.md](Android_Design.md)) |
| 2 | **높음** | 백업 자동 업로드 시 기존 데이터 덮어쓰기 위험 | 앱을 새로 설치하거나 초기화한 직후(도서 0권) 자동 백업이 먼저 돌면, **서버의 최신 정상 백업이 빈 백업으로 덮어씌워질 수 있다.** | 단일 파일 덮어쓰기 대신 **타임스탬프 스냅샷 누적 저장(최근 30개 보존)** 방식을 채택하고, 앱·서버 양쪽에 **0권 DB 자동 업로드 차단 가드**를 둔다. | **반영 완료** ([Server_Design.md](Server_Design.md), [Android_Design.md](Android_Design.md)) |
| 3 | **중간** | Android Tailscale VPN 제약 (타 VPN 충돌 및 배터리) | Android OS는 동시에 1개의 VPN 앱만 허용한다. AdGuard 로컬 VPN이나 회사 VPN을 켜면 Tailscale이 꺼지므로 홈서버 연결이 자주 끊길 수 있다. | 홈서버는 항상 **선택적 가속기**로 취급한다. `HomeServerCircuitBreaker`가 DNS/연결 실패 시 60초간 즉시 Fallback으로 우회하고, `401`은 Circuit을 열지 않고 안내한다. | **반영 완료** ([Android_Design.md](Android_Design.md)) |
| 4 | **중간** | Tailscale 노드 키 만료 (180일) | 기본 설정으로 등록된 Tailscale 노드는 180일 후 인증이 만료되어 어느 날 갑자기 모든 API 호출이 실패한다. | 반드시 `tag:bookledger` 태그를 부착해 등록한다(태그 노드는 기본 Key Expiry 비활성화). 검증 체크리스트에서 `Key expiry: Disabled` 상태를 육안 확인한다. | **반영 완료** ([Server_Design.md](Server_Design.md), [docker-compose.yml](docker-compose.yml)) |
| 5 | **중간** | LiteLLM 메모리 사용량 및 모델 ID 변동성 | LiteLLM Proxy는 유휴 상태에서도 대략 300~500MB RAM을 차지할 수 있으며, `main-stable` 롤링 태그 업데이트 시 동작이 바뀔 수 있다. | `mem_limit: 768m`을 설정하고, 배포 시 검증된 버전 태그(`main-v1.xx.x-stable`)로 고정할 것을 권장한다. | **반영 완료** ([Server_Design.md](Server_Design.md), [docker-compose.yml](docker-compose.yml)) |
| 6 | **낮음** | SQLite 동시 쓰기 잠금 | 표지 인식 중 `isbn_cache` 기록과 백업 스냅샷 등록이 동시에 들어오면 `database is locked` 오류가 발생할 수 있다. | `PRAGMA journal_mode = WAL; PRAGMA busy_timeout = 5000;`을 강제하고 Uvicorn 단일 워커(`--workers 1`)로 실행한다. | **반영 완료** ([Server_Design.md](Server_Design.md)) |
| 7 | **낮음** | 표지 업로드 용량 폭주 가능성 | 원본 고해상도 사진(5~15MB)이 그대로 업로드되면 모바일 지연, 서버 메모리 증가, LLM 토큰 초과가 발생할 수 있다. | 앱에서 최대 1024px / ~300KB JPEG로 리사이징하고, 서버에도 `MAX_UPLOAD_BYTES=5242880`(5MB) 초과 시 `413` 거부 가드를 둔다. | **반영 완료** ([Server_Design.md](Server_Design.md), [Android_Design.md](Android_Design.md)) |

---

## 3. 원본 초안(`tailscale_litellm.md`) 대비 주요 개선 요약

| 항목 | 원본 초안 | 현재 반영 결과 |
| --- | --- | --- |
| ACL 출발지 | `src: ["tag:android"]` | `src: ["autogroup:member"]` (개인 폰 소유권 유지) |
| 환경변수 주입 | `litellm`에 `env_file: .env` 전체 주입 | 컨테이너별 `environment:` 최소 권한 주입 (`TS_AUTHKEY` 격리) |
| Tailscale 노출 | `litellm(4000)` 단독 노출 | Stage 1: `litellm(4000)` 즉시 기동 → Stage 2: `bookledger-api(8080)`만 노출, `litellm(4000)` 루프백 전용 |
| LiteLLM 모델 설정 | `fast` / `smart` 단독 별칭 | `book-cover-vision` 무료 모델 자동 폴백 체인 + `router_settings` |
| Tailscale 헬스체크 | `tailscale status --peers=false` | `BackendState == "Running"` JSON 확인으로 강화 |
| 장애 대응 | 재시도 권장 수준 | 타임아웃 분리(connect 5s) + `HomeServerCircuitBreaker`(60s) + 3단계 Fallback |

---

## 4. 권장 구현 단계 (Roadmap)

### Phase 1 — MVP (핵심 가속 및 비밀키 서버 이관)
- **Stage 1**: [docker-compose.yml](docker-compose.yml)로 Tailscale + LiteLLM 즉시 기동 및 `/v1/models`·표지 모델 검증
- **Stage 2**: `bookledger-api` 기본 구현 (`GET /api/health`, `GET /api/books/isbn/{isbn}`, `GET /api/books/search`, `POST /api/books/recognize-cover`, SQLite `isbn_cache` WAL 모드) 및 `serve.json` `4000` → `8080` 전환
- **Android**: `HomeServerConfig`, `HomeServerCircuitBreaker`, `HomeServerFirstBookLookupDataSource`, 원스톱 표지 인식 연동, 설정 화면 카드 추가

### Phase 2 — 백업 및 표지 보관
- `POST /api/backups`, `GET /api/backups`, `GET /api/backups/latest` (스냅샷 30개 보존 + 0권 DB 자동 업로드 차단 가드)
- `PUT /api/covers/{coverKey}`, `GET /api/covers/{coverKey}` (`isbn-{isbn13}` 또는 SHA-256 해시 키 기반)
- Android 수동 "즉시 백업 / 서버에서 복원" UI 및 선택적 자동 백업

### Phase 3 — 선택적 확장
- 멀티 기기 실시간 동기화 (Room DB v2 `sync_uuid` 마이그레이션 선행 필수)
- `book-report-text` 별칭 기반 AI 월간/연간 독서 리포트 생성
- Tailnet 내부 전용 경량 웹 서재 뷰어 (읽기 전용 대시보드)
