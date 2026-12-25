# Android 앱 연동 설계서 (BookLedger ↔ 홈서버)

- **문서 상태**: 리뷰 반영 완료 (v2)
- **대상 스프린트**: `sprint-homeserver`
- **작성 기준일**: 2026-12-25
- **연관 문서**: [Architecture_Design.md](Architecture_Design.md), [Server_Design.md](Server_Design.md), [Design_Review.md](Design_Review.md)

---

## 1. 연동 원칙 및 범위 경계

1. **Local-First 절대 유지**
   - 홈서버는 핵심 DB가 아닌 **AI·서지검색·백업을 강화하는 선택적 가속기**다.
   - 서재 조회, 페이지 기록, 통계, ISBN 바코드 감지, 페이지 번호 OCR은 **홈서버·인터넷·Tailscale 상태와 무관하게 100% 로컬에서 동작**한다.
2. **Android Tailscale VPN 제약 대응 (리뷰 #3 반영)**
   - Android는 동시에 1개의 VPN만 허용하므로 AdGuard 등 로컬 VPN이나 회사 VPN과 충돌해 Tailscale이 자주 꺼질 수 있다.
   - 앱은 **짧은 연결 타임아웃(`5s`) + Circuit Breaker(`60s` 쿨다운)**를 통해 홈서버 미연결을 정상 상황처럼 매끄럽게 우회한다.
3. **Room DB 스키마 범위 (리뷰 #1 반영)**
   - **Phase 1~2**: 기존 Room DB **v1 스키마를 유지**하고, 백업은 단일 기기 JSON 스냅샷 업로드/복원으로 단순화한다. 표지 업로드 키는 로컬 auto-increment `id: Long`이 아닌 **`isbn-{isbn13}` 또는 SHA-256 해시**를 사용한다.
   - **Phase 3 (멀티 기기 동기화 시점)**: `BookEntity`에 글로벌 식별자(`sync_uuid`), `updated_at`, `deleted_at`을 추가하는 **Room DB v2 마이그레이션**을 별도 스프린트로 진행한다.

---

## 2. 기존 코드베이스 매핑

| 신규 / 수정 대상 | 패키지 / 파일 위치 | 기존 코드 매핑 |
| --- | --- | --- |
| `HomeServerConfig` | `domain/model/HomeServerConfig.kt` | `UserPreferencesRepository` DataStore 확장 |
| `HomeServerCircuitBreaker` | `data/remote/homeserver/HomeServerCircuitBreaker.kt` | 신규 (인메모리 상태 머신) |
| `HomeServerClient` | `data/remote/homeserver/HomeServerClient.kt` | `HttpClientFactory`에 홈서버 전용 클라이언트 팩토리 추가 |
| `HomeServerFirstBookLookupDataSource` | `data/remote/homeserver/HomeServerFirstBookLookupDataSource.kt` | `BookLookupDataSource` 구현체 (`AppContainer.bookLookupDataSource` 래핑) |
| `HomeServerFirstCoverRecognizer` | `data/remote/homeserver/HomeServerFirstCoverRecognizer.kt` | 원스톱 표지 검색 파이프라인 (`ScannerViewModel` / `BookCoverRecognizer` 연계) |
| `HomeServerBackupSyncManager` | `data/backup/HomeServerBackupSyncManager.kt` | 기존 `BackupManager.exportToJson()` / `restoreFromJson()` 재사용 |
| `SettingsScreen` / `SettingsViewModel` | `ui/settings/` | "홈서버 연동 (Tailscale)" 카드 추가 |

---

## 3. DataStore 설정 모델 (`HomeServerConfig`)

기존 `UserPreferencesRepository`(`book_ledger_prefs`)에 아래 키를 추가한다.

```kotlin
data class HomeServerConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "",          // 예: https://bookledger.<tailnet>.ts.net
    val apiToken: String = "",         // BOOKLEDGER_API_TOKEN (Bearer)
    val autoBackupEnabled: Boolean = false,
    val fallbackToDirectKeys: Boolean = true
)
```

- `baseUrl` 검증: `https://` 스킴 필수(공백·말미 `/` 자동 정규화). Tailscale 자동 HTTPS를 사용하므로 `cleartextTraffic` 예외 설정은 불필요하다.
- `isConfigured`: `enabled && baseUrl.isNotBlank() && apiToken.isNotBlank()`.
- 기존 `ApiKeysConfig`(`nlApiKey`, `geminiApiKey`, `openRouterApiKey`)는 **그대로 유지**한다. `enabled == true`일 때만 설정 화면에서 "(홈서버 장애 시 Fallback용 — 선택)" 안내 문구를 표시한다.

---

## 4. 타임아웃 분리 및 Circuit Breaker

### 4.1 `HttpClientFactory` 확장

기존 `create()` / `createVisionClient()`를 유지하고, 홈서버 전용 클라이언트를 추가한다.

| 용도 | `connectTimeoutMillis` | `socketTimeoutMillis` | `requestTimeoutMillis` | 재시도 |
| --- | :---: | :---: | :---: | :---: |
| `/api/health` | `5_000` | `5_000` | `5_000` | 없음 |
| 일반 API (ISBN / 검색 / 목록) | `5_000` | `12_000` | `15_000` | 없음 (Circuit Breaker + 즉시 Fallback) |
| 표지 원스톱 (`/api/books/recognize-cover`) | `5_000` | `45_000` | `45_000` | 없음 (서버 내부에서 모델 폴백 수행) |
| 백업 / 표지 업로드 | `5_000` | `20_000` | `25_000` | 없음 (백그라운드 실패 시 무시/다음 기회 재시도) |

> **설계 이유**: 기존 `HttpClientFactory.create()`처럼 `HttpRequestRetry`로 재시도하면 Tailscale OFF 상태에서 대기 시간이 2배로 늘어난다. 홈서버 클라이언트는 자동 재시도 대신 **빠른 실패 → 60초 우회**를 택한다.

### 4.2 `HomeServerCircuitBreaker` 상태 전이

```mermaid
stateDiagram-v2
    [*] --> CLOSED
    CLOSED --> OPEN: 연결/DNS 오류 1회 또는 read타임아웃/5xx 2회 연속
    OPEN --> HALF_OPEN: 60초 쿨다운 경과 후 다음 요청 1건
    HALF_OPEN --> CLOSED: 요청 성공
    HALF_OPEN --> OPEN: 연결/5xx 실패 (다시 60초)
    OPEN --> CLOSED: 설정 화면에서 수동 연결 테스트 실행
```

- **Circuit을 여는 오류 (Trigger)**:
  - `UnknownHostException` (Tailscale MagicDNS 해석 실패)
  - `ConnectException` (VPN OFF / 서버 다운)
  - `SocketTimeoutException` (연결 단계) 또는 연속 2회 read 타임아웃
  - HTTP `502`, `503`, `504`
- **Circuit을 열지 않는 오류 (제외)**:
  - HTTP `401` (토큰 오류 — 사용자에게 "홈서버 API 토큰을 확인해 주세요" 스낵바 즉시 표시)
  - HTTP `400`, `404`, `422` (정상적인 요청 오류 / 도서 미존재)
- **`OPEN` 상태 동작**: 홈서버 HTTP 요청 자체를 보내지 않고 **0ms 만에 Fallback 경로로 위임**한다.

---

## 5. 3단계 Fallback 매트릭스 및 데코레이터 설계

| 기능 | 1순위 (홈서버 정상) | 2순위 (직접 API 키 보유 시) | 3순위 (오프라인 / 키 미설정) |
| --- | --- | --- | --- |
| 서재 / 기록 / 통계 | Room DB (로컬) | - | Room DB (로컬) |
| ISBN 바코드 스캔 | 온디바이스 ML Kit (로컬) | - | 온디바이스 ML Kit (로컬) |
| ISBN 서지·표지 조회 | `bookledger-api` `/api/books/isbn/{isbn}` | `CoverEnrichingBookLookupDataSource` (NL + CDN) | 수동 입력 화면 이동 |
| 표지 사진 인식 + 검색 | `bookledger-api` 원스톱 `/api/books/recognize-cover` | 앱 `Gemini` → `OpenRouter` → 직접 서지검색 | 온디바이스 ML Kit 한국어 OCR 칩 선택 |
| 페이지 번호 OCR | 온디바이스 ML Kit (로컬) | - | 온디바이스 ML Kit (로컬) |
| 백업 및 복원 | 홈서버 스냅샷 업로드/다운로드 | SAF 수동 JSON 내보내기/복원 | SAF 수동 JSON 내보내기/복원 |

### 5.1 `HomeServerFirstBookLookupDataSource`
- 기존 `BookLookupDataSource` 인터페이스를 그대로 구현한다.
- `findByIsbn(isbn13)` / `searchByQuery(title, author, limit)`:
  1. `config.isConfigured && circuitBreaker.allowRequest()`이면 `HomeServerClient` 호출.
  2. 성공 시 `circuitBreaker.recordSuccess()` 후 결과 반환 (`404`는 정상 `null` 반환, fallback 불필요).
  3. Trigger 오류 시 `circuitBreaker.recordFailure()` 후 `fallbackToDirectKeys`가 켜져 있으면 기존 `CoverEnrichingBookLookupDataSource`로 위임.
  4. `401`은 Circuit을 열지 않고 오류 결과를 반환(또는 UI 안내 이벤트 발생).

### 5.2 원스톱 표지 인식 (`HomeServerFirstCoverRecognizer`)
- **업로드 용량 가드 (리뷰 #7 반영)**: 기존 `ImageResizeUtil`을 활용해 최대 **1024px / ~300KB JPEG**로 압축 후 `multipart/form-data`로 전송한다.
- **원스톱 장점**: 서버가 `extractedQuery`와 `candidates` 목록을 동시에 반환하면 `ScannerViewModel`이 추가 서지정보 API 왕복 없이 바로 후보 선택 화면으로 이동한다.
- 홈서버가 비활성이거나 `OPEN` 상태/실패 시, 기존 `FallbackBookCoverRecognizer`(앱 내 우선순위: Gemini → OpenRouter → ML Kit 한국어 OCR 칩 선택)로 매끄럽게 전환한다.

---

## 6. 백업 및 표지 동기화 규칙 (리뷰 #1, #2, #7 반영)

1. **`HomeServerBackupSyncManager` 재사용**:
   - 기존 `BackupManager.exportToJson()`과 `BackupManager.restoreFromJson(rawJson)`을 그대로 사용한다.
2. **0권 DB 자동 업로드 차단 가드 (리뷰 #2)**:
   - `autoBackupEnabled`에 의한 자동 백업 실행 전 `bookCount == 0`이면 **업로드 자체를 생략**한다.
   - 서버 역시 `mode=auto`에서 0권 업로드를 `409 Conflict`로 이중 차단한다.
3. **복원 안전장치**:
   - "서버에서 최신 복원" 실행 시 반드시 기존과 동일한 **확인 다이얼로그**("현재 저장된 모든 도서와 독서 기록이 백업 내용으로 덮어씌워집니다")를 띄운다.
   - 복원 전 필요 시 스냅샷 목록(`GET /api/backups`)에서 직전 시점을 선택할 수 있도록 확장 가능하게 API 클라이언트를 설계한다.
4. **직접 촬영 표지 이미지 업로드 (Phase 2)**:
   - `coverKey`는 `isbn-{isbn13}`(ISBN 존재 시) 또는 `sha256-{16자}`(미존재 시)로 생성한다.
   - 1024px JPEG로 리사이징해 `PUT /api/covers/{coverKey}`로 전송한다.

---

## 7. `SettingsScreen` UI 구성

기존 API 키 카드 상단에 **"홈서버 연동 (Tailscale)"** 카드를 추가한다.

- **홈서버 사용** 스위치 (`enabled`)
- **서버 주소** 입력 (`https://bookledger.<tailnet>.ts.net`)
- **API 토큰** 입력 (마스킹 + 보기/숨기기 토글)
- **연결 확인** 버튼 → `circuitBreaker.reset()` 후 `GET /api/health` 호출, 결과 배지 표시 (`연결됨 · LiteLLM 정상` / `토큰 오류 (401)` / `연결 불가 (Tailscale 확인)`)
- **장애 시 앱 직접 API 키로 전환** 스위치 (`fallbackToDirectKeys`)
- **자동 백업 (Tailscale 연결 시)** 스위치 (`autoBackupEnabled`) + **즉시 백업** / **서버에서 최신 복원** 버튼 (Phase 2)

---

## 8. 단위 테스트 계획 (TDD 기준)

| 테스트 대상 | 검증 시나리오 |
| --- | --- |
| `HomeServerCircuitBreakerTest` | DNS/연결 실패 1회 즉시 `OPEN`, read/5xx 2회 연속 `OPEN`, `OPEN` 중 호출 차단(0ms 우회), 60초 후 `HALF_OPEN` 전이 및 성공 시 `CLOSED` 복귀, `401`/`404` 미전환, `reset()` 즉시 `CLOSED` |
| `HomeServerFirstBookLookupDataSourceTest` | 홈서버 성공 시 직접 API 미호출, `404` 시 `null` 반환 및 직접 API 미호출, 연결 실패 시 `CoverEnrichingBookLookupDataSource`로 폴백, `config.enabled=false` 시 홈서버 미호출 |
| `HomeServerFirstCoverRecognizerTest` | 원스톱 응답 시 `extractedQuery + candidates` 반환, 홈서버 실패 시 기존 Gemini/OpenRouter/ML Kit 폴백 위임 |
| `HomeServerBackupSyncManagerTest` | `bookCount == 0`일 때 `mode=auto` 업로드 생략, 수동 복원 시 `BackupManager.restoreFromJson()` 호출 검증 |
