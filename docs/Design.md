# BookLedger 소프트웨어 설계서 (SDD v1.0)

본 문서는 [Requirements.md](file:///Users/ssanaimandu/dev/book-ledger/docs/Requirements.md) (SRS v2.0)를 바탕으로 **BookLedger** 안드로이드 앱의 아키텍처, 데이터베이스, 핵심 도메인 알고리즘, 외부 연동, 백업/복원 및 UI 상태 관리를 구현 가능한 수준으로 정의한다.

---

## 1. 설계 개요 및 원칙

* **대상 범위:** MVP(1차) 전체 기능 구현을 기준으로 하되, P2(표지 OCR, Google Books 폴백, JSON 병합) 확장을 위한 인터페이스와 스키마(`uuid` 등)를 함께 반영한다.
* **핵심 설계 원칙:**
  1. **Local-First & 오프라인 우선:** 도서 메타데이터 조회를 제외한 모든 CRUD, 통계, 백업/복원은 네트워크 없이 100% 동작한다.
  2. **SSOT (Single Source of Truth):** Room DB를 유일한 진실 공급원으로 두고, 파생 컬럼(`current_page`, `active_book_id`, `started_date`)은 반드시 단일 `@Transaction` 내에서 결정론적으로 갱신한다.
  3. **UDF (Unidirectional Data Flow):** ViewModel은 불변 `StateFlow<UiState>`로 상태를 노출하고, 일회성 부수 효과(스낵바, 네비게이션, 햅틱)는 `Channel<UiEffect>`로 전달한다.
  4. **실용적 단순성:** 1인 개인 앱 규모에 맞춰 단일 모듈 + 수동 DI(`AppContainer`)로 빌드 속도와 유지보수성을 확보한다.

---

## 2. 아키텍처 및 패키지 구조

### 2.1. 레이어 구성

```mermaid
flowchart TD
    UI["UI Layer (Compose Screens & ViewModels)"] --> Domain["Domain Layer (UseCases, Recalculator, Validators)"]
    UI --> DataRepo["Repository Interfaces"]
    Domain --> DataRepo
    DataRepo --> Local["Local Data Source (Room DB, DataStore, CoverFiles)"]
    DataRepo --> Remote["Remote Data Source (NL Seoji + Naver Book / Composite)"]
    UI --> Camera["CameraX + ML Kit BarcodeAnalyzer"]
```

### 2.2. 패키지 구조 (`com.bookledger`)

단일 `:app` 모듈 내에서 데이터/도메인은 계층별로, UI는 화면(Feature)별로 구성한다.

```text
com.bookledger
├── BookLedgerApp.kt                # Application 클래스 (AppContainer 초기화)
├── MainActivity.kt                 # Edge-to-Edge, NavHost, Material 3 테마
├── di/
│   ├── AppContainer.kt             # 의존성 컨테이너 인터페이스 & 기본 구현체
│   └── ViewModelFactory.kt         # 수동 DI용 ViewModelProvider.Factory
├── domain/
│   ├── model/                      # 도메인 모델 (Book, ReadingSession, ReadingLog, Stats...)
│   ├── logic/
│   │   ├── IsbnNormalizer.kt       # EAN-13 체크섬 검증, ISBN-10 -> ISBN-13 변환
│   │   ├── LogicalDateProvider.kt  # day_cutoff_hour 반영 논리적 오늘 날짜 계산
│   │   ├── ReadingLogRecalculator.kt # CHECKPOINT 재계산 및 역전 감지
│   │   ├── SessionStateRules.kt    # 상태 전이 검증 및 active_book_id 규칙
│   │   ├── StatsCalculator.kt      # Zero-fill, 일평균, Streak, 분야별 Top5+기타 집계
│   │   └── UrlValidator.kt         # http/https 스킴 검증 및 http->https 정규화
│   └── lookup/
│       ├── BookLookupDataSource.kt # ISBN 도서 조회 추상 인터페이스
│       └── QueryRefiner.kt         # [P2 예약] OCR 검색어 정제 훅
├── data/
│   ├── local/
│   │   ├── db/
│   │   │   ├── BookLedgerDatabase.kt
│   │   │   ├── entity/             # BookEntity, BookLinkEntity, ReadingSessionEntity, ReadingLogEntity
│   │   │   └── dao/                # BookDao, BookLinkDao, ReadingSessionDao, ReadingLogDao, StatsDao, BackupDao
│   │   ├── prefs/
│   │   │   └── UserPreferencesRepository.kt # DataStore (day_cutoff_hour 등)
│   │   └── file/
│   │       └── CoverImageManager.kt # 로컬 WebP 표지 리사이징 저장/삭제
│   ├── remote/
│   │   ├── HttpClientFactory.kt    # Ktor HttpClient (타임아웃, 1회 재시도)
│   │   ├── HtmlEntityDecoder.kt    # HTML 태그 제거 및 엔티티 디코딩
│   │   ├── CompositeBookLookupDataSource.kt # NL(주) + Naver(표지/링크 보강·폴백)
│   │   ├── nl/                     # 국립중앙도서관 ISBN 서지정보 API
│   │   ├── naver/                  # 네이버 책 검색 API (표지/링크 보강)
│   │   ├── gemini/                 # 1차(기본): Google AI Studio Gemini 직접 연동 (Flash → Gemma)
│   │   ├── openrouter/             # 2차(기본): OpenRouter 무료 Vision 표지 인식
│   │   └── FallbackBookCoverRecognizer.kt # 동적 우선순위 순차 폴백 체인
│   ├── backup/
│   │   ├── BackupModels.kt         # JSON Envelope 및 직렬화 모델
│   │   ├── BackupValidator.kt      # 메모리 사전 검증 (버전, 필수값, FK, active_book_id)
│   │   └── BackupManager.kt        # SAF 입출력 및 원자적 복원 오케스트레이션
│   └── repository/
│       ├── BookRepository.kt       # 도서/링크/세션/로그 트랜잭션 통합 관리
│       └── StatsRepository.kt      # 통계 쿼리 및 StatsCalculator 결합
└── ui/
    ├── theme/                      # Material 3 Dynamic Color, Typography
    ├── navigation/                 # Screen Route 정의, BottomBar, NavGraph
    ├── components/                 # 공통 컴포넌트 (BookCover, ProgressBar, QuickLogSheet 등)
    ├── home/                       # 서재 탭 (HomeScreen, HomeViewModel)
    ├── scanner/                    # 바코드 스캔 (ScannerScreen, ScannerViewModel, BarcodeAnalyzer)
    ├── editor/                     # 도서 등록/편집 (BookEditorScreen, BookEditorViewModel)
    ├── detail/                     # 도서 상세 (BookDetailScreen, BookDetailViewModel)
    ├── stats/                      # 통계 탭 (StatsScreen, StatsViewModel)
    └── settings/                   # 설정 탭 (SettingsScreen, SettingsViewModel)
```

### 2.3. 수동 DI (`AppContainer`)

```kotlin
interface AppContainer {
    val database: BookLedgerDatabase
    val userPreferences: UserPreferencesRepository
    val logicalDateProvider: LogicalDateProvider
    val coverImageManager: CoverImageManager
    val bookLookupDataSource: BookLookupDataSource
    val bookRepository: BookRepository
    val statsRepository: StatsRepository
    val backupManager: BackupManager
}
```

* `BookLedgerApp.onCreate()`에서 `DefaultAppContainer(this)`를 1회 생성한다.
* 각 화면의 ViewModel은 `ViewModelFactory(appContainer)`를 통해 필요한 Repository/UseCase만 주입받는다.

---

## 3. 데이터베이스 및 엔티티 설계 (Room v1)

### 3.1. ERD

```mermaid
erDiagram
    books ||--o{ book_links : "has (CASCADE)"
    books ||--o{ reading_sessions : "has (CASCADE)"
    reading_sessions ||--o{ reading_logs : "has (CASCADE)"

    books {
        INTEGER id PK
        TEXT uuid UK
        TEXT isbn13 UK
        TEXT title
        TEXT subtitle
        TEXT author
        TEXT publisher
        INTEGER pub_year
        TEXT raw_category
        TEXT category_l1
        TEXT category_l2
        INTEGER total_pages
        TEXT cover_url
        TEXT cover_local_path
        TEXT source
        INTEGER created_at
        INTEGER updated_at
    }

    book_links {
        INTEGER id PK
        TEXT uuid UK
        INTEGER book_id FK
        TEXT label
        TEXT url
        INTEGER is_primary
        INTEGER created_at
    }

    reading_sessions {
        INTEGER id PK
        TEXT uuid UK
        INTEGER book_id FK
        INTEGER active_book_id UK
        INTEGER session_number
        TEXT status
        INTEGER current_page
        TEXT started_date
        TEXT finished_date
        TEXT memo
        INTEGER created_at
        INTEGER updated_at
    }

    reading_logs {
        INTEGER id PK
        TEXT uuid UK
        INTEGER session_id FK
        TEXT read_date
        TEXT entry_mode
        INTEGER start_page
        INTEGER end_page
        INTEGER delta_pages
        INTEGER created_at
    }
```

### 3.2. Room `@Entity` 정의 핵심 규약

* **ISBN 정규화:** ISBN이 없는 도서는 빈 문자열(`""`)이 아닌 반드시 `null`로 저장해 `UNIQUE(isbn13)` 충돌을 방지한다.
* **활성 세션 중복 방지 (`active_book_id`):**
  * Room은 `WHERE` 절이 포함된 SQLite 부분 유니크 인덱스를 `@Entity`에서 지원하지 않으므로, `active_book_id: Long?` 컬럼에 `@Index(value = ["active_book_id"], unique = true)`를 선언한다.
  * `status`가 `WISH` 또는 `READING`일 때 `active_book_id = bookId`, `DONE` 또는 `DROPPED`일 때 `active_book_id = null`로 유지한다.
  * SQLite는 `UNIQUE` 컬럼에 다수의 `NULL`을 허용하므로, Room 스키마 검증과 마이그레이션 테스트를 100% 호환하면서도 DB 레벨에서 도서당 활성 세션 최대 1개 제약을 강제할 수 있다.

```kotlin
@Entity(
    tableName = "books",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["isbn13"], unique = true),
        Index(value = ["category_l1"])
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val isbn13: String?,
    val title: String,
    val subtitle: String? = null,
    val author: String,
    val publisher: String? = null,
    @ColumnInfo(name = "pub_year") val pubYear: Int? = null,
    @ColumnInfo(name = "raw_category") val rawCategory: String? = null,
    @ColumnInfo(name = "category_l1", defaultValue = "'미분류'") val categoryL1: String = "미분류",
    @ColumnInfo(name = "category_l2") val categoryL2: String? = null,
    @ColumnInfo(name = "total_pages", defaultValue = "0") val totalPages: Int = 0,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "cover_local_path") val coverLocalPath: String? = null,
    val source: String, // "NATIONAL_LIBRARY", "NAVER", "MANUAL", "GOOGLE_BOOKS"
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "book_links",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["book_id"])
    ]
)
data class BookLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "book_id") val bookId: Long,
    val label: String,
    val url: String,
    @ColumnInfo(name = "is_primary", defaultValue = "0") val isPrimary: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

@Entity(
    tableName = "reading_sessions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["book_id"]),
        Index(value = ["book_id", "session_number"], unique = true),
        Index(value = ["active_book_id"], unique = true),
        Index(value = ["status"]),
        Index(value = ["finished_date"])
    ]
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "active_book_id") val activeBookId: Long?,
    @ColumnInfo(name = "session_number") val sessionNumber: Int,
    val status: String, // "WISH", "READING", "DONE", "DROPPED"
    @ColumnInfo(name = "current_page", defaultValue = "0") val currentPage: Int = 0,
    @ColumnInfo(name = "started_date") val startedDate: String? = null,
    @ColumnInfo(name = "finished_date") val finishedDate: String? = null,
    val memo: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "reading_logs",
    foreignKeys = [
        ForeignKey(
            entity = ReadingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["session_id"]),
        Index(value = ["read_date"]),
        Index(value = ["session_id", "read_date", "id"])
    ]
)
data class ReadingLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "read_date") val readDate: String, // YYYY-MM-DD
    @ColumnInfo(name = "entry_mode") val entryMode: String, // "CHECKPOINT", "DELTA"
    @ColumnInfo(name = "start_page") val startPage: Int? = null,
    @ColumnInfo(name = "end_page") val endPage: Int? = null,
    @ColumnInfo(name = "delta_pages") val deltaPages: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
```

### 3.3. 주요 DAO 쿼리 설계

* **서재 목록 조회 (`BookDao.observeLibraryItems`):**
  * 각 도서의 **최신 세션(`MAX(session_number)`)**과 해당 세션의 마지막 로그 일자(`MAX(read_date)`), 누적 `DELTA` 합계를 조인해 반환한다.
  * 필터(`status`, `query`: 제목/저자 `LIKE`)와 정렬(`최근 기록순`, `최근 등록순`, `제목순`, `진행률순`)은 SQLite 쿼리 또는 메모리 정렬로 처리한다. (`진행률순`에서 `total_pages == 0`인 도서는 진행률 `-1.0`으로 취급해 하단 배치, `최근 기록순`에서 로그가 없는 도서는 `updated_at`을 2차 정렬 키로 사용).
* **통계 조회 (`StatsDao`):**
  * 기간별 일자 집계: `SELECT read_date, SUM(delta_pages) AS pages FROM reading_logs WHERE read_date BETWEEN :start AND :end GROUP BY read_date`
  * 연간 월별 집계: `SELECT substr(read_date, 1, 7) AS year_month, SUM(delta_pages) AS pages FROM reading_logs WHERE read_date BETWEEN :start AND :end GROUP BY year_month`
  * 기간 완독 세션 수: `SELECT COUNT(*) FROM reading_sessions WHERE status = 'DONE' AND finished_date BETWEEN :start AND :end`
  * 분야별(페이지 기준): `reading_logs` → `reading_sessions` → `books` 조인 후 `GROUP BY books.category_l1`
  * 분야별(권수 기준): `reading_sessions` (`status = 'DONE'`, `finished_date BETWEEN :start AND :end`) → `books` 조인 후 `GROUP BY books.category_l1`
  * Streak 계산용 고유 활동일: `SELECT DISTINCT read_date FROM reading_logs WHERE delta_pages > 0 AND read_date <= :logicalToday ORDER BY read_date DESC`

### 3.4. 영속성 및 마이그레이션 가드레일

* `build.gradle.kts`의 KSP 인자에 `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`를 설정하고 생성된 JSON 스키마를 Git에 커밋한다.
* `Room.databaseBuilder(...)`에서 **`fallbackToDestructiveMigration()`을 절대 호출하지 않는다.**
* 스키마 버전 v2 이상 변경 시 반드시 `Migration(old, new)` 객체와 `MigrationTestHelper` 테스트를 함께 작성한다.
* 사용자 설정(`day_cutoff_hour: Int`, 기본 `0`, 범위 `0..4`)은 `DataStore<Preferences>`에 저장한다.

---

## 4. 핵심 도메인 로직 및 알고리즘 설계

### 4.1. 논리적 오늘 날짜 계산 (`LogicalDateProvider`)

```kotlin
class LogicalDateProvider(
    private val clock: Clock = Clock.systemDefaultZone()
) {
    fun currentLogicalDate(dayCutoffHour: Int): LocalDate {
        require(dayCutoffHour in 0..4)
        val now = LocalDateTime.now(clock)
        return if (now.hour < dayCutoffHour) {
            now.toLocalDate().minusDays(1)
        } else {
            now.toLocalDate()
        }
    }
}
```

* 로그 입력 시 기본 `read_date`, 통계의 "오늘 포함" 경과 일수, Streak의 오늘/어제 판정 모두 이 함수를 통해 일관된 날짜를 사용한다.

### 4.2. 세션 상태 전이 규칙 (`SessionStateRules`)

| 현재 상태 | 대상 상태 | 허용 조건 | 부수 효과 |
| --- | --- | --- | --- |
| `WISH` | `READING` | 첫 로그 기록 시 자동 | `started_date = firstLog.read_date`, `active_book_id = bookId` |
| `WISH` | `DONE` | 과거 완독 도서 등록/전환 | `finished_date = 지정일(기본 오늘)`, `active_book_id = null` |
| `READING` | `DONE` | 페이지 도달 제안 또는 수동 | `finished_date = 지정일(기본 오늘)`, `active_book_id = null`. (옵션: 남은 페이지 `CHECKPOINT` 로그 1건 추가) |
| `READING` | `DROPPED` | 수동 중단 | `active_book_id = null` (기존 로그 유지) |
| `DROPPED` | `READING` | 이어 읽기 재개 | 동일 도서에 다른 활성 세션 없을 때만 허용. `active_book_id = bookId` |
| `DONE` | `READING` | 오조작 되돌리기 | **동일 도서에 다른 활성 세션(`WISH`/`READING`)이 없을 때만 허용.** `finished_date = null`, `active_book_id = bookId` |
| `DONE` | 신규 세션 | N+1회독 시작 | `session_number = max + 1`, `status = READING`, `current_page = 0`, `active_book_id = bookId` |

### 4.3. 독서 로그 SSOT 재계산 알고리즘 (`ReadingLogRecalculator`)

모든 로그 CUD(생성/수정/삭제)는 `BookRepository`의 단일 `database.withTransaction { ... }` 내부에서 아래 순서로 실행한다.

1. 대상 세션의 모든 `CHECKPOINT` 로그를 `(read_date ASC, id ASC)` 순으로 조회한다.
   * 신규 삽입인 경우 가상의 임시 로그(실제 `id` 부여 전이므로 같은 `read_date` 내 맨 뒤, 즉 `Long.MAX_VALUE` 위치)를 리스트에 포함해 시뮬레이션한다.
   * 수정인 경우 해당 `id`의 `read_date`/`end_page`를 반영한 상태로 재정렬한다.
   * 삭제인 경우 해당 `id`를 리스트에서 제외한다.
2. 순차적으로 순회하며 `prevEnd = 0`부터 재계산한다:
   ```kotlin
   var prevEnd = 0
   val updatedLogs = mutableListOf<ReadingLogEntity>()
   for (log in sortedCheckpoints) {
       val end = requireNotNull(log.endPage)
       val delta = end - prevEnd
       if (delta <= 0) {
           return RecalculationResult.InversionConflict(
               conflictingLog = log,
               previousEndPage = prevEnd,
               attemptedEndPage = end
           )
       }
       updatedLogs += log.copy(startPage = prevEnd, deltaPages = delta)
       prevEnd = end
   }
   ```
3. **충돌(`InversionConflict`) 발생 시:** 트랜잭션을 커밋하지 않고 즉시 중단하며, UI에 직전 로그 정보(`previousEndPage`)를 전달해 `[직전 로그 수정]` 또는 `[입력값 재확인]` 선택지를 띄운다.
4. **검증 통과 시:**
   * 대상 로그 삽입/수정/삭제 및 변경된 `CHECKPOINT` 로그들의 `start_page`, `delta_pages` 일괄 업데이트.
   * 세션 파생 값 동기화:
     * `current_page = prevEnd` (`CHECKPOINT` 로그가 없으면 `0`)
     * `started_date`: 세션 내 전체 로그(`CHECKPOINT` + `DELTA`)의 `MIN(read_date)`가 존재하면 갱신 (`WISH`였다면 `READING`으로 자동 전환).
     * 전체 로그가 0건이 된 경우 `current_page = 0` 유지, 상태는 기본 `READING` 유지(UI에서 `WISH`로 되돌리기 옵션 제공).
5. **총 페이지 초과 확인:** `book.totalPages > 0 && newEndPage > book.totalPages`인 경우 저장은 완료하되 결과에 `ExceedsTotalPages(suggestedTotalPages = newEndPage)` 플래그를 담아 UI에서 총 페이지 업데이트 확인 다이얼로그를 표시한다.
6. **`DELTA` 모드 삽입/수정/삭제:**
   * `delta_pages >= 1` 검증 후 저장하며 `start_page = null`, `end_page = null`, 세션의 `current_page`는 변경하지 않는다. `WISH` 상태였다면 `READING`으로 전환하고 `started_date`를 갱신한다.

### 4.4. ISBN 정규화 및 검증 (`IsbnNormalizer`)

* **EAN-13 체크 디짓 검증:** 13자리 숫자에 대해 가중치 `1, 3, 1, 3, ...`을 곱한 합으로 체크 디짓 계산: `(10 - (sum % 10)) % 10 == digits[12]`.
* **도서 ISBN 필터링:** `978` 또는 `979`로 시작하고 EAN-13 체크 디짓을 통과한 값만 허용 (`880` 공산품 바코드, `EAN-5` 부가기호 배제).
* **ISBN-10 → ISBN-13 변환:** 하이픈/공백 제거 후 10자리 검증(마지막 자리 `X` 허용) → 앞 9자리에 `"978"` 접두사를 붙인 12자리로 EAN-13 체크 디짓을 산출해 13자리 생성. 수동 입력 시 중복 검사(FR-03) 전에 항상 먼저 실행한다.

---

## 5. 외부 인터페이스 및 스캔 파이프라인 설계

### 5.1. 바코드 스캔 상태 머신

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> SCANNING: 카메라 권한 허용 및 프리뷰 시작
    SCANNING --> STABILIZING: ROI 내 유효 ISBN-13 1차 감지
    STABILIZING --> SCANNING: 다른 값 감지 또는 300ms 내 이탈
    STABILIZING --> FETCHING: 연속 2프레임 동일 ISBN 확정 (햅틱 + 분석 정지)
    FETCHING --> DUPLICATE: 로컬 DB에 동일 isbn13 존재
    FETCHING --> RESOLVED: 알라딘 API 조회 성공
    FETCHING --> ERROR: 네트워크 오류 / 결과 없음
    DUPLICATE --> SCANNING: 다시 스캔
    ERROR --> FETCHING: 재시도
    ERROR --> SCANNING: 다시 스캔
```

* **ML Kit 설정:** `BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_13).build()`로 포맷을 제한해 한국 도서 뒷면의 EAN-5 부가기호 인식을 원천 차단한다.
* **ROI 필터링:** 프리뷰 중앙 가이드 박스의 정규화 좌표(예: 가로 70%, 세로 25%)를 `ImageProxy` 좌표계(회전 각도 `imageInfo.rotationDegrees` 보정 포함)로 변환하고, `barcode.boundingBox` 중심점이 ROI 내부에 있는 경우만 채택한다.
* **중복 호출 차단:** `STABILIZING` → `FETCHING` 진입 시 `BarcodeAnalyzer`의 `isPaused` 플래그를 즉시 `true`로 전환하고 햅틱 피드백(`HapticFeedbackType.LongPress`)을 발생시킨다.
* **카메라 제어:** CameraX `CameraControl`을 통해 Torch 토글, `FocusMeteringAction` 기반 Tap-to-Focus, `ScaleGestureDetector` 기반 핀치 줌(`setLinearZoom` / `setZoomRatio`)을 제공한다.

### 5.2. 도서 메타데이터 조회 (`BookLookupDataSource`)

```kotlin
interface BookLookupDataSource {
    suspend fun findByIsbn(isbn13: String): Result<BookMetadata?>
}
```

* **MVP 구현 (`CompositeBookLookupDataSource`):**
  * **Primary — `NationalLibraryBookLookupDataSource`:**
    * Endpoint: `https://www.nl.go.kr/seoji/SearchApi.do`
    * Query Params: `cert_key`, `result_style=json`, `page_no=1`, `page_size=1`, `isbn={isbn13}`
    * HTTP `200 OK` 내 `RESULT == "ERROR"` / `ERR_CODE` 감지 시 실패 반환.
    * `PAGE` 문자열에서 `;`·`:` 앞부분 숫자 추출, `SUBJECT` KDC 코드(`0`~`9`) 대분류 매핑 및 `>` 계층 분리.
  * **Enrichment/Fallback — `NaverBookLookupDataSource`:**
    * Endpoint: `https://openapi.naver.com/v1/search/book_adv.json?d_isbn={isbn13}`
    * Headers: `X-Naver-Client-Id`, `X-Naver-Client-Secret`
    * `<b>` 태그 제거 + HTML 엔티티 디코딩, `author`의 `^` 구분자를 `, `로 치환, `image`/`link` `https://` 정규화.
  * **병렬 호출 및 병합:** `coroutineScope { async }`로 동시 조회. 둘 다 성공 시 국립중앙도서관 서지·페이지·분류에 네이버 표지·링크(및 누락 출판사/연도) 보강. 한쪽만 성공 시 성공한 쪽 결과 반환.
  * **네트워크 정책 (`HttpClientFactory`):** `connectTimeoutMillis = 5_000`, `socketTimeoutMillis = 8_000`, `5xx`/타임아웃 시 1회(500ms) 자동 재시도.

### 5.3. 오프라인 표지 이미지 관리 (`CoverImageManager`)

* Coil 3의 기본 메모리/디스크 캐시(50~100MB)를 사용하되, 도서 저장 시 백그라운드 코루틴으로 `cover_url` 이미지를 다운로드해 **최대 너비 600px, WebP(quality 80)**로 압축하여 `context.filesDir/covers/{book_uuid}.webp`에 저장하고 `books.cover_local_path`를 상대 경로(`covers/{book_uuid}.webp`)로 갱신한다.
* UI 표시 시 `cover_local_path` 파일이 존재하면 로컬 파일을 우선 로드하고, 없거나 복원 직후 `null`이면 `cover_url`로 폴백한다.
* 도서 삭제 시 `BookRepository.deleteBook()` 내에서 해당 로컬 파일도 함께 삭제한다.

---

## 6. 통계 엔진 설계 (`StatsCalculator`)

* **기간 네비게이션:** `StatsPeriod` sealed interface (`Weekly(weekStart: LocalDate)`, `Monthly(yearMonth: YearMonth)`, `Yearly(year: Int)`).
  * 다음 기간 이동 버튼은 `period.next()`의 시작일이 `logicalToday`보다 미래인 경우 비활성화한다.
* **Zero-fill 생성:**
  * `Weekly`: `weekStart`부터 7일(월~일)을 생성하고 DB 집계 Map과 매핑(누락일 `0`).
  * `Monthly`: `yearMonth.atDay(1)`부터 `yearMonth.lengthOfMonth()`일까지 생성.
  * `Yearly`: `1..12`월을 생성해 월별 페이지 합계와 월별 완독 세션 수를 함께 매핑.
* **핵심 요약 지표:**
  * `totalPages`: 선택 기간 `SUM(delta_pages)` (`DROPPED` 포함, `entry_mode` 무관).
  * `completedCount`: 선택 기간 `status = 'DONE'` 및 `finished_date` 기준 세션 수.
  * `elapsedDays`: 과거 기간은 해당 기간 전체 일수, 현재 진행 중인 기간은 `ChronoUnit.DAYS.between(periodStart, logicalToday) + 1`, 미래 기간은 `0`.
  * `avgPagesPerElapsedDay`: `if (elapsedDays > 0) totalPages.toDouble() / elapsedDays else 0.0`
  * `avgPagesPerActiveDay`: `if (activeDays > 0) totalPages.toDouble() / activeDays else 0.0` (`activeDays`는 `delta_pages > 0`인 고유 `read_date` 개수)
  * `streakDays`: `distinctActiveDates`가 `logicalToday`를 포함하면 `logicalToday`부터, 아니면 `logicalToday.minusDays(1)`부터 하루씩 감소하며 연속 존재 일수를 카운트.
* **분야별 독서 비중 (`CategoryShare`):**
  * 선택된 기간 기준으로 `BY_PAGES`(기본) 또는 `BY_BOOKS`(완독 세션 수) 쿼리 결과를 내림차순 정렬한다.
  * 상위 5개 분야를 유지하고 6위 이후 항목은 합산해 `"기타"` 1개 항목으로 묶는다.

---

## 7. 백업 및 복원 설계 (`BackupManager`)

### 7.1. JSON Envelope 포맷 (`format_version = 1`)

```json
{
  "format_version": 1,
  "db_schema_version": 1,
  "exported_at": "2026-12-20T12:30:00Z",
  "app_version": "1.0.0",
  "counts": {
    "books": 12,
    "book_links": 15,
    "reading_sessions": 14,
    "reading_logs": 128
  },
  "data": {
    "books": [],
    "book_links": [],
    "reading_sessions": [],
    "reading_logs": []
  }
}
```

### 7.2. SAF 내보내기 / 원자적 복원 흐름

1. **내보내기 (`exportToUri(uri: Uri)`):**
   * `ActivityResultContracts.CreateDocument("application/json")`로 사용자가 선택한 `Uri`에 `ContentResolver.openOutputStream(uri)`으로 스트리밍 기록한다.
   * 파일명 기본 제안: `bookledger_backup_YYYYMMDD_HHmmss.json`.
2. **복원 (`restoreFromUri(uri: Uri)`):**
   * **1단계 — 메모리 사전 검증 (`BackupValidator`):**
     * JSON 파싱 실패 시 즉시 오류 반환 (DB 미접촉).
     * `format_version <= CURRENT_FORMAT_VERSION` 확인.
     * `books.uuid`, `book_links.uuid`, `reading_sessions.uuid`, `reading_logs.uuid` 중복 검사.
     * 외래 키 참조 무결성 검증: 모든 `book_links.book_id`와 `reading_sessions.book_id`가 `books.id` 집합에 존재하는지, 모든 `reading_logs.session_id`가 `reading_sessions.id` 집합에 존재하는지 검증.
     * `reading_sessions`에서 `status IN ('WISH', 'READING')`인 항목이 동일 `book_id`당 최대 1개인지 검증하고, `active_book_id`를 정규화(`WISH`/`READING`이면 `book_id`, 그 외 `null`).
     * `reading_logs.delta_pages >= 1` 검증.
   * **2단계 — 단일 트랜잭션 교체 (Replace):**
     * `database.withTransaction` 내부에서 자식 → 부모 순으로 기존 데이터 삭제(`reading_logs` → `reading_sessions` → `book_links` → `books`) 후, 부모 → 자식 순으로 백업된 **`id`를 보존하여 일괄 삽입**한다.
     * 삽입 시 `books.cover_local_path`는 `null`로 초기화해 타 기기 복원 시 깨진 파일 경로 참조를 방지한다.
     * 중간 예외 발생 시 Room 트랜잭션이 자동 롤백되어 기존 DB가 그대로 보존된다.

---

## 8. UI 네비게이션, 상태 관리 및 보안 설계

### 8.1. 네비게이션 구조

* **하단 네비게이션 바 (3개 탭):** `Home`(서재), `Stats`(통계), `Settings`(설정).
* **전역 FAB (`+`):** 서재 탭 우측 하단에 배치. 탭 시 `Scanner`로 이동(또는 카메라 권한 영구 거부 시 `BookEditor` 직접 진입 옵션 제공).
* **서브 화면 (하단 바 숨김):**
  * `Scanner` → `BookEditor(prefillIsbn / metadata)` 또는 `BookDetail(bookId)`
  * `Home` → `BookDetail(bookId)` → `BookEditor(bookId)`
* **모달 바텀시트:** `QuickLogBottomSheet(sessionId)` — 서재 카드 `[+ 기록]` 버튼 및 상세 화면 `[페이지 기록]` CTA에서 공통 호출.

### 8.2. 화면별 상태(`UiState`) 및 이벤트(`UiEffect`) 요약

| 화면 | 주요 `UiState` 필드 | 주요 `UiEffect` |
| --- | --- | --- |
| **Home** | `books: List<LibraryBookItem>`, `selectedStatus`, `searchQuery`, `sortOption`, `isLoading` | `NavigateToDetail`, `OpenQuickLogSheet`, `ShowSnackbar` |
| **Scanner** | `scanState: ScanState` (`IDLE`~`ERROR`), `isTorchOn`, `hasCameraPermission` | `TriggerHaptic`, `NavigateToEditor`, `NavigateToDetail` |
| **BookEditor** | `formState` (제목, 저자, ISBN, 총페이지, 대/중분류, 초기상태, 링크 목록), `isSaving`, `validationErrors` | `NavigateBack`, `ShowSnackbar` |
| **BookDetail** | `book`, `links`, `sessions`, `selectedSessionId`, `logs`, `totalDeltaPages` | `OpenExternalUrl`, `ShowUndoDeleteSnackbar`, `ShowInversionDialog`, `ShowUpdateTotalPagesDialog` |
| **QuickLogSheet** | `mode` (`CHECKPOINT`/`DELTA`), `inputText`, `selectedDate`, `previewDelta`, `currentPage`, `totalPages`, `inversionConflict` | `DismissWithSuccess`, `ShowDoneSuggestionDialog` |
| **Stats** | `period`, `canGoNext`, `summary`, `chartEntries`, `categoryMode` (`PAGES`/`BOOKS`), `categoryShares` | `ShowSnackbar` |
| **Settings** | `dayCutoffHour`, `apiTestState`, `appVersion`, `dbSchemaVersion`, `isBackupRunning` | `LaunchExportPicker`, `LaunchImportPicker`, `ShowRestoreConfirmDialog`, `ShowSnackbar` |

### 8.3. Android 매니페스트 및 보안 설정

* `AndroidManifest.xml`:
  * `android:usesCleartextTraffic="false"` (명시적 HTTPS 강제)
  * `android:allowBackup="false"`
  * `android:dataExtractionRules="@xml/data_extraction_rules"` (`cloud-backup` 및 `device-transfer` 모두 `<exclude domain="root" path="." />` 설정으로 API 31+ D2D 자동 복원 차단)
  * 권한: `INTERNET`, `CAMERA` (`<uses-feature android:name="android.hardware.camera" android:required="false" />`로 카메라 미지원 환경 방어)
* **외부 링크 보안 (`UrlValidator`):** 구매 링크 저장 및 `Intent(Intent.ACTION_VIEW, Uri.parse(url))` 실행 전 `scheme`이 `http` 또는 `https`인지 반드시 검증하고, 실패 시 스낵바로 안내한다.
* **API 키 런타임 관리:** 외부 API 키(`NL_API_KEY`, `GEMINI_API_KEY`, `OPENROUTER_API_KEY`)는 APK(`BuildConfig`)에 포함하지 않고, 설정 화면에서 입력받아 기기 내 `DataStore`에만 저장한다. 표지 이미지는 API 키가 필요 없는 **교보문고 표지 CDN → Open Library Covers** 순서로 자동 보강하며, 편집 화면에서 직접 촬영·갤러리 선택으로 변경할 수 있다.

---

## 9. 테스트 및 검증 계획

### 9.1. JVM 단위 테스트 (JUnit5)

| 대상 클래스 | 핵심 검증 시나리오 |
| --- | --- |
| `IsbnNormalizer` | 정상 `978`/`979` 통과, 체크 디짓 오류 거부, `880` 공산품·EAN-5 거부, ISBN-10(`X` 포함) → ISBN-13 정확 변환 |
| `NationalLibraryParser` / `NaverBookParser` | `PAGE` 숫자 추출, KDC 대분류 매핑, HTTP 200 내 `RESULT: ERROR` 감지, `<b>` 제거·`^` 저자 분리, `http://` → `https://` 정규화 |
| `ReadingLogRecalculator` | 순차 `CHECKPOINT` 계산, 과거 날짜 삽입 재계산, 중간 로그 수정/삭제 재계산, `delta_pages <= 0` 역전 감지, `DELTA` 혼합 시 `current_page` 불변, `total_pages == 0` 및 초과 처리 |
| `LogicalDateProvider` | `day_cutoff_hour = 0, 3` 경계 시각(02:59 vs 03:00) 날짜 판정 |
| `StatsCalculator` | 주/월/년 Zero-fill, 경과일 vs 활동일 일평균(분모 0 방어), 오늘 미기록 상태 Streak 유지, 분야별 Top 5 + `기타` 합산 |
| `BackupValidator` | 상위 버전 거부, 깨진 FK 참조 거부, 동일 도서 활성 세션 2개 거부, `delta_pages <= 0` 거부 |

### 9.2. 계층 통합 테스트 (In-memory Room / MockWebServer)

* **Room 제약 검증:** 동일 `book_id`에 `WISH`/`READING` 세션 2개 삽입 시 `SQLiteConstraintException` 발생 확인, `DONE` 세션 완료 후 `N+1`회독 삽입 성공 확인, `Book` 삭제 시 `BookLink`·`ReadingSession`·`ReadingLog` `CASCADE` 삭제 확인.
* **백업/복원 원자성:** 정상 데이터 내보내기 → 손상된 JSON 복원 시도 시 기존 DB 100% 유지 확인 → 정상 JSON 복원 시 테이블별 레코드 및 `id` 완전 일치, `cover_local_path == null` 초기화 확인.
* **MockWebServer API 테스트:** 알라딘 실제 응답 Fixture JSON(정상 응답, `itemPage` 누락 응답, HTML 엔티티 및 `http://` 표지 포함 응답, `500` 후 2차 성공 재시도) 파싱 검증.
* **마이그레이션 테스트:** 스키마 v2 도입 시 `MigrationTestHelper`로 v1 → v2 데이터 보존 검증.
