# BookLedger — 프로젝트 개발 현황 및 기술 문서

> 기준일: 2026-12-30 · 대상 버전: **v1.5.3** (`versionCode = 15`)

이 문서는 BookLedger 모노레포의 **최신 구현 상태**를 정리한 기술 기준 문서입니다.  
초기 설계서([Requirements.md](Requirements.md), [Design.md](Design.md))와 홈서버 도입 스프린트 설계서([sprint-homeserver/](sprint-homeserver/))는 아카이브 성격이며, 현재 코드와 다른 부분이 있을 경우 **본 문서와 실제 소스 코드**를 기준으로 판단하세요.

---

## 1. 버전 및 릴리즈 요약

| 항목 | 현재 상태 |
| :--- | :--- |
| Android 앱 버전 | **v1.5.3** (`versionCode = 15`, `minSdk = 26`, `targetSdk = 35`, `compileSdk = 36`, `arm64-v8a`) |
| Android DB 스키마 | Room DB **`SCHEMA_VERSION = 5`** (`MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`, `MIGRATION_4_5`) |
| Android 단위 테스트 | **99/99 통과** (`failures=0`, `errors=0`, `skipped=0`), Kotlin 컴파일러 경고 **0건** |
| Release APK 크기 | **3.2 MB** (R8 축소·난독화, `arm64-v8a` 단일 ABI) |
| 홈서버 스택 | Docker Compose 4컨테이너 (`bookledger-tailscale`, `bookledger-postgres`, `bookledger-litellm`, `bookledger-api`) 모두 `healthy` |
| 홈서버 단위 테스트 | **18/18 통과** (`homeserver/bookledger-api/tests/test_api.py`) |
| 운영 엔드포인트 | `https://bookledger.tail11f7a2.ts.net` (관리자 콘솔: `/admin`) |

### 주요 릴리즈 히스토리
- **v1.0.0**: Local-First 독서 기록 앱 초기 정식 릴리즈 (ISBN/표지 스캔, 독서 세션/통계, 백업)
- **v1.3.0**: 홈서버 연동 안정화, Google Sign-In 도입, AI 모델 우선순위 서버 이관, 설정 화면 정리(NL API 키+테스트 통합, 로컬 JSON 백업 UI 제거), `/admin` 테이블 토큰 숨김+복사 버튼
- **v1.3.2**: 도서관 반납일 목록·상세 배너 및 알람, 문장 하이라이트 사진 메모 전환, 안드로이드 8종 테마(`AD1`~`AD8`), `/admin` SD4 테마 적용
- **v1.4.0** (`c87f2ee`): `N1` 가족 책장 공유(ISBN+소유자만), 다중 하이라이트 사진(카메라 연속+갤러리 다중+확대+갤러리 저장), 표지/하이라이트 사진 편집기(크롭/`2:3` 프리셋/90도 회전/형광펜)
- **v1.4.1** (`ba3d6c3`): Google 미등록 계정 신규 가입 신청(Android) 및 `/admin` 승인·거절 워크플로우, 모노레포 폴더 구조 통일(`homeserver/`), 안드로이드 미사용 코드/경고 정리, `README.md` 최신화
- **v1.5.0**: 홈서버·로컬·클라우드 `.blbak` 암호화 백업/복원(SAF), 표지 3열 그리드 뷰 및 커스텀 책장(컬렉션), 소장 형태(`OwnershipType`)·대여자 관리(Room v4 `MIGRATION_3_4`), 제목+저자 중복 등록 방지 및 서재 일괄 정리 도구, GitHub Releases 인앱 새 버전 확인, `DESIGN.md` 기반 Material 3 Expressive 디자인 토큰·공통 컴포넌트 및 Dynamic Expressive 테마 개편
- **v1.5.1**: 서재 상단 「지금 읽고 있는 책」 표지 블러 히어로 카드, 상태 1줄 필터 + 상세 필터 바텀시트 다이어트, 입체 책 표지(`TactileBookCover`)·책장 선반(`BookshelfPlank`) 그리드 뷰, 도서 상세 표지 블러 히어로 헤더, 빈 서재·통계용 커스텀 벡터 일러스트 추가
- **v1.5.2**: 바코드 없는 도서용 인쇄 ISBN-10/13 숫자 실시간 하이브리드 OCR 스캔(`BarcodeAnalyzer` + `IsbnTextExtractor`) 및 표지·판권지 촬영/갤러리 인쇄 ISBN 우선 추출, 홈서버 LiteLLM 최신 Gemini/Gemma 모델(`gemini-3-flash-preview`, `gemini-3.1-flash-lite`, `gemma-4-31b-it`) 갱신
- **v1.5.3**: 0.0~5.0 반 개 단위 드래그 별점 평가(`HalfStarRatingBar`, Room DB v5 `MIGRATION_4_5`, 가족 책장 비공개 유지), 신규 등록 총 페이지 미상 기본값 `999`(수동 수정 가능), 첫 페이지 소장 형태·추천 태그 빠른 필터 및 8종 정렬, 썸네일 그리드 소장 아이콘 및 도서관 반납 만료(미보유) 아이콘 구분 표시
- *(과거 `rc` 프리릴리즈 6개 및 병합 완료된 `feat/homeserver-integration` 브랜치는 정리 완료)*

---

## 2. 전체 시스템 아키텍처

```mermaid
flowchart LR
  subgraph Android["Android 앱 (BookLedger v1.4.1)"]
    UI["Jetpack Compose UI (8 Themes)"]
    DB["Room DB v3 + DataStore + Files"]
    ML["ML Kit OCR / Barcode (오프라인 폴백)"]
  end

  subgraph HomeServer["홈서버 (/srv/bookledger, Rocky Linux 10.1 + SELinux)"]
    TS["bookledger-tailscale<br/>(443 Funnel / 6768 Tailnet-only)"]
    API["bookledger-api<br/>(FastAPI, :8080)"]
    PG["bookledger-postgres<br/>(PostgreSQL 19 Alpine, :5432)"]
    LLM["bookledger-litellm<br/>(LiteLLM Proxy, :4000)"]
    ORCA["호스트 Orca 서버<br/>(orca-serve.service, :6768)"]
  end

  subgraph External["외부 서비스"]
    GOAUTH["Google OAuth (ID Token 검증)"]
    NL["국립중앙도서관 / Google Books API"]
    COVER["교보문고 표지 CDN / Open Library Covers"]
    GENAI["Gemini / OpenRouter"]
  end

  UI --> DB
  UI --> ML
  UI -->|"HTTPS Bearer / Google ID Token"| TS
  TS -->|"443 Funnel -> 127.0.0.1:8080"| API
  TS -.->|"6768 Tailnet-only -> 172.18.0.1:6768"| ORCA
  API -->|"http://127.0.0.1:4000/v1"| LLM
  API -->|"127.0.0.1:5432 (psycopg pool)"| PG
  LLM --> GENAI
  API --> GOAUTH
  API --> NL
  UI -.->|"폴백 도서 조회 / 표지"| NL
  UI --> COVER
```

### 네트워크 및 인증 구조
- **컨테이너 네트워크 공유**: `bookledger-litellm`과 `bookledger-api`는 `network_mode: "service:tailscale"`로 `bookledger-tailscale`의 루프백(`127.0.0.1`)을 공유합니다.
- **포트 분리 (`serve.json`)**:
  - `443` (**Funnel ON**): 외부 HTTPS 공개 → `bookledger-api` (`127.0.0.1:8080`)
  - `6768` (**Tailnet 전용, Funnel OFF**): 호스트 Orca 서버 (`172.18.0.1:6768`) — 운영 서버 `/srv/bookledger/tailscale/serve.json`에만 존재하므로 로컬 파일로 덮어쓰지 않도록 주의
- **인증 방식**:
  - 일반 앱 API: 사용자별 Bearer 토큰 (`BOOKLEDGER_API_TOKEN`, `BOOKLEDGER_USER_TOKENS`, DB `users` 테이블 발급 토큰)
  - Google 연동: Android `Credential Manager`로 받은 ID Token을 서버 `POST /api/auth/google`에서 `google-auth`로 검증 후 해당 사용자 토큰과 `nlApiKey` 반환
  - 관리자 콘솔(`/admin`): `HttpOnly` + `SameSite=Strict` 서명 쿠키 세션 (DB `admin_password_hash` 우선, `.env` `BOOKLEDGER_ADMIN_PASSWORD` 기본, `BOOKLEDGER_RESET_ADMIN_PASSWORD=true`로 재시작 시 `.env` 암호로 복구)

---

## 3. Android 앱 상세 구성 (`app/src/main/kotlin/com/bookledger/`)

### 패키지 맵
| 패키지 | 주요 파일 및 역할 |
| :--- | :--- |
| `data/local/db/` | `BookLedgerDatabase.kt`(v3, `MIGRATION_1_2`, `MIGRATION_2_3`), `entity/Entities.kt`, `dao/Daos.kt` |
| `data/local/prefs/` | `UserPreferencesRepository.kt` — DataStore 설정(홈서버 설정, NL API 키, 테마 `AppThemeStyle`, 하루 마감 시각, 반납일 알림 설정) |
| `data/local/file/` | `CoverImageManager.kt` — 앱 내부 표지/하이라이트 이미지 저장 및 정리 |
| `data/backup/` | `BackupManager.kt`, `BackupModels.kt`, `BackupValidator.kt`, `EncryptedBackupArchive.kt`(`.blbak` 암호화 압축), `HomeServerBackupSyncManager.kt` |
| `data/notification/` | `DueDateAlarmScheduler.kt`, `DueDateAlarmReceiver.kt` — 도서관 반납일 알림 (기본 전날 정오 12:00, 설정 변경 시 전체 재스케줄) |
| `data/remote/homeserver/` | `HomeServerClient.kt`, `HomeServerDtos.kt`, `HomeServerCircuitBreaker.kt`(`HomeServerAuthException`, `HomeServerHttpException`, `HomeServerGoogleAuthException`), `HomeServerFirstBookLookupDataSource.kt` |
| `data/remote/nl/`, `cover/` | `NationalLibraryBookLookupDataSource.kt`, `IsbnCoverResolver.kt`(교보문고 CDN → Open Library Covers), `CoverEnrichingBookLookupDataSource.kt` |
| `data/repository/` | `BookRepository.kt`, `StatsRepository.kt` |
| `domain/` | `IsbnNormalizer`, `LogicalDateProvider`, `PageNumberExtractor`, `ReadingLogRecalculator`, `SessionStateRules`, `StatsCalculator`, `UrlValidator`, `HomeServerQrParser`, 모델 클래스(`Models.kt`, `HomeServerConfig.kt`, `StatsModels.kt`, `RecognitionSettings.kt` 내 `ApiKeysConfig`) |
| `di/` | `AppContainer.kt`, `ViewModelFactory.kt` |
| `ui/home/` | `HomeScreen.kt`, `HomeViewModel.kt` — 상태/커스텀 태그 필터, 검색/정렬, 진행률, 도서관 반납일 배너, 빠른 페이지 기록 |
| `ui/scanner/` | `ScannerScreen.kt`, `ScannerViewModel.kt`, `BarcodeAnalyzer.kt`, `MlKitKoreanCoverOcr.kt`, `ImageResizeUtil.kt` — ISBN 스캔, 가족 책장 보유 알림, 표지 인식(서버 우선/온디바이스 OCR 폴백) |
| `ui/editor/` | `BookEditorScreen.kt`, `BookEditorViewModel.kt` — 도서 등록/수정, 표지 촬영·갤러리 선택 및 편집기 연동, 커스텀 태그, 도서관 반납일 |
| `ui/detail/` | `BookDetailScreen.kt`, `BookDetailViewModel.kt` — 회독 세션/기록 관리, 반납일 배너, 다중 하이라이트 사진(카메라 연속+갤러리 다중+편집+핀치 줌 전체화면+`MediaStore` 갤러리 저장) |
| `ui/stats/` | `StatsScreen.kt`, `StatsViewModel.kt` — 주간/월간/연간 지표, 스트릭, 차트, 홈서버 AI 월간 독서 결산 |
| `ui/settings/` | `SettingsScreen.kt`, `SettingsViewModel.kt`, `GoogleSignInHelper.kt`, `QrSetupScannerDialog.kt` — Google 로그인 및 **신규 가입 신청 다이얼로그**, 고급 설정(URL/토큰/QR), 암호화 백업/복원(스냅샷 선택), NL API 키+연결 테스트 통합 카드, 8종 테마 선택, 반납일 알림 설정, 하루 마감 시각 |
| `ui/components/` | `CommonComponents.kt`, `PageNumberOcr.kt`, `QuickLogBottomSheet.kt`, `PhotoBitmapEditor.kt`, `PhotoEditorDialog.kt`(크롭/`2:3` 프리셋/90° 회전/4색·3굵기 `Multiply` 형광펜/실행 취소/초기화) |
| `ui/theme/` | `AppThemeStyle.kt`(`AD1`~`AD8` 8종 테마), `Theme.kt`, `Color.kt`, `Type.kt` |
| `ui/navigation/` | `BookLedgerNavGraph.kt` — 하단 탭(서재/통계/설정) + 스캐너/편집/상세 네비게이션 |

### Room DB v5 마이그레이션 요약
- **v1 → v2** (`MIGRATION_1_2`): `books`에 `tags`, `due_date` 컬럼 추가 및 `book_notes` 테이블 신설
- **v2 → v3** (`MIGRATION_2_3`): `book_notes`에 `photo_local_path` 컬럼 추가 (다중 사진 경로 지원 — `BookNotePhotoHelper`)
- **v3 → v4** (`MIGRATION_3_4`): `books`에 `ownership_type` (`OWNED_PAPER` 기본), `lent_to`, `shelf_name` 컬럼 추가
- **v4 → v5** (`MIGRATION_4_5`): `books`에 `rating` (`REAL NOT NULL DEFAULT 0.0`) 컬럼 추가

---

## 4. 홈서버 상세 구성 (`homeserver/`)

### 컨테이너 및 볼륨 (`homeserver/docker-compose.yml`)
- `bookledger-tailscale` (`tailscale/tailscale:stable`): `./ts-state`, `./tailscale:ro,Z`, `TS_USERSPACE=true`, `TS_SERVE_CONFIG=/config/serve.json`, `mem_limit: 512m`
- `bookledger-postgres` (`postgres:19-alpine`): `./pgdata:/var/lib/postgresql/data:Z` (`PGDATA=/var/lib/postgresql/data/pgdata`), `listen_addresses=127.0.0.1`, `mem_limit: 256m`, 포트 `127.0.0.1:5432`
- `bookledger-litellm` (`ghcr.io/berriai/litellm:main-stable`): `./config.yaml:ro,Z`, `mem_limit: 768m`, 포트 `127.0.0.1:4000`
- `bookledger-api` (`./bookledger-api` 빌드, Python 3.12-slim + uvicorn + `psycopg[binary,pool]`): `./data:/app/data:Z`, `DATABASE_URL` 연동(미설정 시 SQLite 폴백), `mem_limit: 256m`, 포트 `127.0.0.1:8080`

### PostgreSQL 테이블 (`bookledger`, 로컬 단위 테스트 시 SQLite 폴백)
1. `isbn_cache` — ISBN 서지정보 조회 캐시 (TTL 만료 관리)
2. `backup_snapshots` — 사용자별 백업 메타데이터 (`.json` / `.blbak`, 상한 초과 시 자동 정리)
3. `cover_files` — 사용자별 표지 이미지 메타데이터
4. `users` — 웹 관리 콘솔 발급 가족 계정 (`user_id`, `display_name`, `token_hash`, `token_plain`, `google_email`, `is_active`, `last_used_at`)
5. `runtime_settings` — `/admin` 런타임 설정 오버라이드 (API 키, 모델 우선순위, 레이트 리밋, 웹훅, `admin_password_hash`, `default_user_google_email`)
6. `api_logs` — API 요청 로그 (최근 500건 보존)
7. `llm_usage_logs` — LLM 모델별 호출 성공/429/응답시간 로그 (최근 1000건 보존)
8. `monthly_reports` — AI 월간 독서 결산 캐시 (`input_hash` 일치 시 재호출 방지)
9. `family_shelf_items` — 가족 책장 공유 (`user_id`, `isbn13`, `updated_at` — 별점 등 제외)
10. `registration_requests` — Google 미등록 계정 신규 가입 요청 (`google_email` UNIQUE, `google_name`, `display_name`, `note`, `status`: `pending`/`approved`/`rejected`, `assigned_user_id`)

### API 엔드포인트 목록

**앱/공개 API (`app/main.py`)**
| 메서드 및 경로 | 인증 | 설명 |
| :--- | :---: | :--- |
| `GET /api/health` | 선택 | 서버/LiteLLM/NL API/Google OAuth 상태 및 토큰 검증 여부 |
| `POST /api/auth/google` | 공개 | Google ID Token 검증 → 등록 계정이면 토큰+`nlApiKey` 반환, 미등록/대기/거절 시 `403` + `code`(`unregistered` / `registration_pending` / `registration_rejected`) |
| `POST /api/auth/google/register-request` | 공개 | Google ID Token 검증 후 가입 신청/재신청 등록 (`201`, 분당 5회 제한, 기등록 `409`, 웹훅 `signup_request` 발송) |
| `GET /api/client-config` | Bearer | 클라이언트에 `nlApiKey` 동기화 |
| `PUT /api/family/shelf` | Bearer | 본인 책장 ISBN 목록 전체 동기화 |
| `GET /api/family/shelf/isbn/{isbn}` | Bearer | 본인 제외 가족 보유자 목록 조회 (`userId`, `displayName`) |
| `GET /api/books/isbn/{isbn}` | Bearer | ISBN 서지정보 조회 (캐시 + NL/Google Books) |
| `GET /api/books/search` | Bearer | 제목/저자 도서 검색 |
| `POST /api/books/recognize-cover` | Bearer | 표지 이미지 원스톱 AI 인식(LiteLLM 우선순위/폴백) + 후보 검색 |
| `POST /api/reports/monthly` | Bearer | AI 월간 독서 결산 생성 및 캐시 조회 |
| `POST /api/backups` | Bearer | 백업 업로드 (`.blbak` 암호화 / 레거시 `.json`) |
| `GET /api/backups`, `/latest`, `/{filename}` | Bearer | 사용자별 백업 목록 및 다운로드 |
| `PUT / GET /api/covers/{cover_key}` | Bearer | 사용자별 표지 이미지 업로드·조회 |

**관리자 콘솔 API (`app/admin_routes.py`, `/admin` — SD4 Glassmorphism Aurora UI)**
| 메서드 및 경로 | 설명 |
| :--- | :--- |
| `GET /admin` | 관리자 웹 UI (`app/static/admin.html`) |
| `POST /admin/api/login`, `/logout` | 관리자 로그인(IP당 분당 5회 제한)·로그아웃 |
| `GET /admin/api/overview` | 상태 요약, 백업 집계, `pendingRegistrationCount` |
| `GET / POST /admin/api/users`, `PATCH / DELETE /admin/api/users/{user_id}`, `POST .../rotate`, `GET .../qr.svg` | 가족 계정·토큰·Google 이메일·활성 상태·온보딩 QR 관리 |
| `GET /admin/api/registration-requests`, `POST .../{id}/approve`, `POST .../{id}/reject`, `DELETE .../{id}` | 신규 가입 요청 조회·승인(계정+토큰 자동 발급)·거절·삭제 |
| `GET /admin/api/backups`, `GET .../{user_id}/{filename}/download`, `DELETE .../{user_id}/{filename}` | 백업 스냅샷 브라우저 |
| `GET /admin/api/logs` | API 호출 로그 조회 (오류/경로 필터) |
| `GET /admin/api/llm-stats` | LLM 모델 사용량·429·평균 응답시간 통계 |
| `GET / PUT /admin/api/settings`, `DELETE /admin/api/settings/{key}` | AI 모델 우선순위(`vision_model_priority`, `report_model_priority`), API 키, Google OAuth 클라이언트 ID, 백업/레이트리밋, 웹훅 설정 |
| `POST /admin/api/password` | 관리자 암호 변경 (DB 저장, 기존 세션 만료) |
| `POST /admin/api/webhook/test` | 웹훅 테스트 발송 |
| `DELETE /admin/api/cache/isbn` | ISBN 캐시 비우기 |

---

## 5. 배포·보안 및 참고 사항

- **GitHub Releases**: [releases/latest](https://github.com/ssanaimandu/book-ledger/releases/latest) (유지 중인 태그: `v1.0.0`, `v1.3.0`, `v1.3.2`, `v1.4.0`, `v1.4.1`)
- **Android Developer Console**: 무료 **제한적 배포(Limited distribution)** 계정에 `com.bookledger` 및 릴리즈 서명키 SHA-256 지문·기기 등록 완료 (단, 삼성 One UI 및 Play 프로텍트의 직접 APK 설치 경고 자체를 없애려면 Play Console 내부 테스트 트랙 사용 필요).
- **관리자 암호 분실 복구**: `.env`에 `BOOKLEDGER_RESET_ADMIN_PASSWORD=true` 설정 후 컨테이너 재시작 → DB 오버라이드 제거 및 `.env` 암호 복구 (복구 후 반드시 `false`로 되돌릴 것).
- **알려진 소소한 참고 사항**:
  - [RecognitionSettings.kt](../app/src/main/kotlin/com/bookledger/domain/model/RecognitionSettings.kt)는 예전 파일명이 남아 있지만 내부의 `ApiKeysConfig`는 실제 사용 중이며 의도적으로 유지하고 있습니다.
  - 서버의 `GOOGLE_OAUTH_CLIENT_ID` 기본값은 `docker-compose.yml` 및 `/admin` 설정에서 관리하며, 실제 API 키/토큰/서명키 파일은 `.gitignore`로 차단되어 있습니다.
