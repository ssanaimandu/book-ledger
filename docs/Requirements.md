# BookLedger

이전 초안(v1)은 기능 목록을 빠르게 정리하는 데는 충분하지만, **실제 구현 단계에서 스키마 충돌·데이터 정합성 깨짐·외부 API 예외·데이터 유실**이 발생할 수 있는 허점이 몇 군데 있었습니다.

이를 반영해 구현과 테스트에 바로 투입할 수 있는 수준(v2.0)으로 요구사항 명세서를 전면 재작성했습니다.

---

# 독서기록 안드로이드 앱 (BookLedger) 요구사항 명세서 (SRS v2.0)

## 1. v1 대비 핵심 보완 사항

| 영역 | v1의 문제점 (허점) | v2에서의 해결책 |
| --- | --- | --- |
| **스키마 충돌** | `books.isbn`에 `UNIQUE`를 걸면서 동시에 "재독(다회독) 추가"를 요구해 구조적 모순 발생 | 도서(`books`)와 독서 세션(`reading_sessions`)을 1:N으로 분리 |
| **로그 정합성** | `current_page`와 `reading_logs`가 이중 관리되며, 과거 날짜 추가·중간 로그 삭제·오타 역행 입력 시 계산이 깨짐 | 단일 진실 공급원(SSOT) 불변 조건 정의 및 `@Transaction` 내 **결정론적 재계산 규칙** 수립 |
| **비선형 독서** | 페이지 누적 입력만 가정해 기술서/발췌독(예: 120p에서 280p로 건너뛰어 20p 읽기) 시 통계 왜곡 | **책갈피(Checkpoint) 모드**와 **증분(Delta, `+Np`) 모드** 병행 지원 |
| **국내 바코드/API** | 한국 도서의 2중 바코드(EAN-13 + 부가기호 EAN-5), 알라딘 API 신규 발급 중단 및 대체 공공 API의 표지 미제공 미고려 | `978`/`979` 프리픽스 및 체크섬 검증, 스캔 상태 머신, **국립중앙도서관 ISBN 서지정보 API + 교보문고 CDN / Open Library 자동 표지 조회 + 직접 표지 촬영** 명시 |
| **통계 왜곡** | 공백일 누락, 진행 중인 달의 분모 모호성, 중단 도서/재독 권수 처리 기준, 1000p 책과 150p 책의 비중 차이 미정의 | 0-채우기(Zero-fill), 경과일/활동일 기준 일평균 수식, 중단 도서 페이지 합산 및 **권수/페이지 비중 전환** 명시 |
| **데이터 유실** | 개인 사이드로딩 앱에서 치명적인 DB 마이그레이션 초기화 및 서명 키 분실 대책 누락 | `schemaLocation` 내보내기, `fallbackToDestructiveMigration` 금지, 서명 키 보관, 버전화된 SAF JSON 백업 명시 |

---

## 2. 프로젝트 개요 및 범위

* **프로젝트명:** BookLedger
* **목적:** 개인의 독서 이력(희망·진행·완독·중단)과 다회독을 정확하게 기록하고, 기간별·분야별 독서량을 왜곡 없이 추적·분석한다.
* **대상 사용자:** 1인 (개인용, Google Play 스토어 미출시 / 로컬 APK 사이드로딩)
* **플랫폼:** Android `minSdk 26` (Android 8.0) / `targetSdk 35` 이상 (최신 갤럭시 기기 기준 Edge-to-Edge 및 다크모드 최적화)
* **실행 모델:** **Local-First, Backend-less.** 도서 메타데이터 조회 시에만 외부 API를 호출하며, 모든 핵심 CRUD·통계·백업은 오프라인에서 100% 동작한다.

### 명시적 비목표 (Non-Goals)

범위 확장을 막기 위해 아래 항목은 본 프로젝트 범위에서 제외한다.

* 회원가입·로그인·클라우드 실시간 동기화 서버 구축
* 소셜 기능(독서 공유, 친구, 랭킹, 외부 SNS 연동)
* 전자책(EPUB/PDF) 뷰어 및 책 본문 문장 OCR/하이라이트 스크랩 기능
* Google Play 스토어 배포 심사 대응 및 다국어(L10n) 지원

### 단계별 로드맵

| 단계 | 목표 | 포함 범위 |
| --- | --- | --- |
| **MVP (1차)** | ISBN 기반의 무결한 코어 완성 | ISBN 바코드 스캔, 국립중앙도서관 ISBN API(+ 교보문고/Open Library 자동 표지 조회), 표지 직접 촬영/변경, 수동 입력/편집, 다중 구매 링크, 다회독 세션, Checkpoint/Delta 페이지 기록, 주간/월간/연간 통계, 버전화 JSON 백업·복원 |
| **P2 (2차)** | 탐색 편의성 및 확장성 고도화 | 책 표지 OCR 검색(블록 선택 UI + 쿼리 정제), Google Books API 폴백, 홈 화면 위젯, 백업 병합(Merge) 모드, Markdown(YAML frontmatter) 단방향 내보내기 |

---

## 3. 도메인 모델 및 불변 조건 (Invariants)

### 3.1. 핵심 엔티티 관계

1. **Book (`books`):** 책의 물리적/서지적 메타데이터(제목, 저자, ISBN-13, 총 페이지 등). 동일 판본은 1행만 존재한다.
2. **BookLink (`book_links`):** 한 권의 책에 연결된 0개 이상의 구매/열람 링크(알라딘, 교보문고, 예스24, 전자책 등).
3. **ReadingSession (`reading_sessions`):** 한 권의 책을 **1회 읽는 행위(회독)**. `Book`과 1:N 관계이며, `session_number`(1회독, 2회독…)로 구분한다.
4. **ReadingLog (`reading_logs`):** 특정 세션에서 발생한 개별 독서 이벤트. `ReadingSession`과 1:N 관계이다.

### 3.2. 상태 전이 및 제약 조건

* **세션 상태:** `WISH` (읽고 싶음), `READING` (읽는 중), `DONE` (완독), `DROPPED` (중단)
* **허용 전이:**
  * `WISH → READING` (첫 로그 기록 시 자동 전환, `started_date`는 첫 로그의 `read_date`로 기록하며 이후 더 이른 날짜 로그 삽입 시 `MIN(read_date)`로 갱신)
  * `WISH → DONE` (앱 사용 전 이미 완독한 도서 등록 시 허용, `finished_date` 기록)
  * `READING → DONE` (현재 페이지가 총 페이지에 도달 시 전환 제안 또는 수동 전환, `finished_date` 기록. 수동 전환 시 남은 페이지의 `CHECKPOINT` 로그 자동 생성 여부를 선택할 수 있으며, 미생성 시 기존 로그만 유지)
  * `READING → DROPPED` (수동 중단, 중단 시점까지 읽은 로그는 통계에 유지)
  * `DROPPED → READING` (이어 읽기 재개)
  * `DONE →` **신규 세션 생성** (`session_number + 1`, `READING`, `current_page = 0`)으로 재독 처리. 단, 오조작으로 완독 처리한 경우 **해당 도서에 다른 활성 세션(`WISH`/`READING`)이 없을 때만** 직전 세션의 `DONE → READING` 되돌리기 허용(`finished_date = NULL`).
  * `READING` 세션의 모든 로그를 삭제한 경우 기본은 `READING`(`current_page = 0`)을 유지하며, 필요 시 사용자 선택으로 `WISH`로 되돌릴 수 있다.


* **동시 진행 제약:** 하나의 `Book`에 대해 `status = 'READING'` 또는 `'WISH'`인 활성 세션은 **최대 1개**만 허용한다. Room `@Entity`는 SQLite 부분 유니크 인덱스(`WHERE` 절)를 지원하지 않으므로, DAO `@Transaction` 검증과 함께 파생 컬럼 `active_book_id`(활성 상태일 때만 `book_id`, 비활성 시 `NULL`)에 Room 표준 `UNIQUE` 인덱스를 걸어 DB 레벨에서 강제한다.

### 3.3. 독서 로그 정합성 및 재계산 규칙 (SSOT)

통계의 정확성과 책갈피 편의성을 동시에 보장하기 위해 로그 모드를 두 가지로 분리한다.

* **`CHECKPOINT` 모드 (기본):** 사용자가 현재 펼친 **절대 페이지 번호**(`end_page`)를 입력한다.
  * 시스템은 동일 세션의 기존 `CHECKPOINT` 로그를 `(read_date ASC, id ASC)` 순으로 정렬해 직전 `end_page`(없으면 `0`)를 `start_page`로 삼고, `delta_pages = end_page - start_page`를 계산한다.
  * **과거 날짜 삽입 / 중간 로그 수정 / 삭제 시:** 단일 Room `@Transaction` 내에서 해당 세션의 모든 `CHECKPOINT` 로그를 다시 정렬해 `start_page`와 `delta_pages`를 재계산한다.
  * **역전(Inversion) 및 0쪽 입력 방지:** 재계산 결과 어떤 로그라도 `delta_pages`가 `1` 미만(`<= 0`)이 되면(예: 어제 150p인데 오늘 120p 또는 동일 150p 입력, 같은 날 이미 150p 기록 후 100p 추가, 중간 날짜에 더 큰 페이지 삽입), 저장을 중단하고 사용자에게 선택지를 제시한다.
    1. 직전 로그의 `end_page`를 수정(오타 교정)
    2. 입력 날짜/페이지 재확인


* **`DELTA` 모드 (발췌독/비선형 독서용):** 사용자가 **이번에 읽은 쪽수**(`+N`, `1` 이상)만 입력한다.
  * `start_page`, `end_page`는 `NULL`로 저장되며, 책갈피(`current_page`)를 덮어쓰지 않고 **기간별 독서량 통계에만 합산**된다. 따라서 `DELTA` 전용으로 기록하는 도서의 진행률 바는 `0%`로 유지되며, 카드/상세 화면에는 누적 읽은 쪽수(`누적 Np`)를 보조 표기한다.


* **파생 값(`current_page`) 불변 조건:** `reading_sessions.current_page`는 캐시 컬럼이며, 항상 해당 세션 `CHECKPOINT` 로그의 마지막 `end_page`(없으면 `0`)와 일치해야 한다. 로그 CUD 외의 경로로 직접 수정하지 않는다.
* **총 페이지 예외 처리:**
* `total_pages`가 `0`인 경우(API 누락): 진행률은 나눗셈 오류 없이 `Np / 미지정`으로 표기하며 자동 완독 제안을 비활성화한다.
* `end_page`가 `total_pages`를 초과하는 경우(부록·해설 포함): 저장을 막지 않되 진행률 바는 100%로 고정하고, "총 페이지 수를 `end_page`로 업데이트할까요?" 안내를 띄운다.



### 3.4. 날짜 및 시간대 규칙

* **독서일(`read_date`), 시작일(`started_date`), 완독일(`finished_date`):** UTC 변환으로 인한 날짜 밀림(예: KST 00:30 → 전날 15:30)을 원천 차단하기 위해 타임스탬프가 아닌 기기 로컬 기준 ISO-8601 문자열(`YYYY-MM-DD`)로 저장한다.
* **감사 시각(`created_at`, `updated_at`):** UTC Epoch Millis (`Long`)로 저장한다.
* **주간 기준:** ISO-8601(월요일 시작 ~ 일요일 종료)을 기본으로 한다.
* **새벽 독서 기준(선택 설정):** 기본 하루 경계는 `00:00`이나, 설정에서 `00:00 ~ 04:00` 사이의 하루 마감 시각(`day_cutoff_hour`)을 지정할 수 있다(예: `03:00` 설정 시 화요일 01:20 기록의 기본 `read_date`는 월요일로 제안). 이 설정이 반영된 **논리적 오늘 날짜**는 기록 기본 날짜뿐 아니라 통계(경과 일수, Streak)의 "오늘" 기준에도 일관 적용한다.

---

## 4. 데이터 모델 (Room DB 스키마 v1)

SQLite/Room 기반으로 설계하며, 향후 백업 병합이나 외부 연동을 위해 각 엔티티에 앱 생성 UUID(`uuid`)를 부여할 수 있도록 한다. SQLite에서 `UNIQUE` 제약은 다수의 `NULL`을 허용하므로, **ISBN이 없는 수동 입력 도서는 빈 문자열(`""`)이 아닌 반드시 `NULL`로 정규화**해 저장한다.

### 4.1. `books`

| 컬럼명 | 타입 | 제약조건 / 인덱스 | 설명 |
| --- | --- | --- | --- |
| `id` | `Long` | PK, AutoInc | 내부 식별자 |
| `uuid` | `String` | NOT NULL, UNIQUE | UUID v4 (백업/이식용 불변 ID) |
| `isbn13` | `String?` | UNIQUE (Nullable) | 하이픈 제거된 13자리 숫자 (`978`/`979` 시작) |
| `title` | `String` | NOT NULL | 도서명 |
| `subtitle` | `String?` | Nullable | 부제 (선택 분리) |
| `author` | `String` | NOT NULL | 저자/역자 원문 (예: `홍길동 (지은이)`) |
| `publisher` | `String?` | Nullable | 출판사 |
| `pub_year` | `Int?` | Nullable | 출간 연도 (`YYYY`) |
| `raw_category` | `String?` | Nullable | API 원문 계층 (예: `국내도서>컴퓨터/모바일>프로그래밍 언어>Rust`) |
| `category_l1` | `String` | NOT NULL, Default `'미분류'`, Index | 통계용 대분류 (사용자 수정 가능) |
| `category_l2` | `String?` | Nullable | 중분류 |
| `total_pages` | `Int` | NOT NULL, Default `0` | 총 페이지 수 (`0` 이상) |
| `cover_url` | `String?` | Nullable | 고해상도 표지 원본 URL |
| `cover_local_path` | `String?` | Nullable | 앱 내부 저장소 캐시 파일 상대 경로 (선택) |
| `source` | `String` | NOT NULL | `NATIONAL_LIBRARY`, `MANUAL` (P2: `GOOGLE_BOOKS`) |
| `created_at` | `Long` | NOT NULL | UTC Epoch Millis |
| `updated_at` | `Long` | NOT NULL | UTC Epoch Millis |

### 4.2. `book_links`

| 컬럼명 | 타입 | 제약조건 / 인덱스 | 설명 |
| --- | --- | --- | --- |
| `id` | `Long` | PK, AutoInc | 내부 식별자 |
| `uuid` | `String` | NOT NULL, UNIQUE | UUID v4 (P2 백업 병합 시 중복 판별용) |
| `book_id` | `Long` | FK (`books.id`, CASCADE), Index | 참조 도서 |
| `label` | `String` | NOT NULL | 표시명 (예: `알라딘`, `교보문고`, `예스24`, `전자책`) |
| `url` | `String` | NOT NULL | `https://` 또는 `http://` 검증 완료된 URL |
| `is_primary` | `Boolean` | NOT NULL, Default `false` | 대표 링크 여부 |
| `created_at` | `Long` | NOT NULL | UTC Epoch Millis |

### 4.3. `reading_sessions`

| 컬럼명 | 타입 | 제약조건 / 인덱스 | 설명 |
| --- | --- | --- | --- |
| `id` | `Long` | PK, AutoInc | 내부 식별자 |
| `uuid` | `String` | NOT NULL, UNIQUE | UUID v4 |
| `book_id` | `Long` | FK (`books.id`, CASCADE), Index | 참조 도서 |
| `active_book_id` | `Long?` | UNIQUE (Nullable) | 활성 세션(`WISH`/`READING`)일 때만 `book_id`, 그 외 `NULL` |
| `session_number` | `Int` | NOT NULL | 회독 번호 (`1`부터 시작) |
| `status` | `String` | NOT NULL, Index | `WISH`, `READING`, `DONE`, `DROPPED` |
| `current_page` | `Int` | NOT NULL, Default `0` | 캐시된 마지막 `CHECKPOINT` 페이지 |
| `started_date` | `String?` | Nullable | `YYYY-MM-DD` |
| `finished_date` | `String?` | Nullable, Index | `YYYY-MM-DD` (완독 통계 쿼리용) |
| `memo` | `String?` | Nullable | 간단한 한줄평/상태 메모 (선택) |
| `created_at` | `Long` | NOT NULL | UTC Epoch Millis |
| `updated_at` | `Long` | NOT NULL | UTC Epoch Millis |

* **복합 인덱스:** `UNIQUE(book_id, session_number)`
* **활성 세션 중복 방지 인덱스:** `UNIQUE(active_book_id)` (Room `@Entity` 표준 인덱스 지원. SQLite에서 `NULL`은 중복 허용되므로 `DONE`/`DROPPED` 세션은 여러 개 존재할 수 있고, `WISH`/`READING` 세션은 도서당 최대 1개로 강제됨)

### 4.4. `reading_logs`

| 컬럼명 | 타입 | 제약조건 / 인덱스 | 설명 |
| --- | --- | --- | --- |
| `id` | `Long` | PK, AutoInc | 내부 식별자 |
| `uuid` | `String` | NOT NULL, UNIQUE | UUID v4 |
| `session_id` | `Long` | FK (`reading_sessions.id`, CASCADE), Index | 참조 세션 |
| `read_date` | `String` | NOT NULL, Index | `YYYY-MM-DD` (기간별 집계용) |
| `entry_mode` | `String` | NOT NULL | `CHECKPOINT` 또는 `DELTA` |
| `start_page` | `Int?` | Nullable | `CHECKPOINT`일 때만 값 존재 |
| `end_page` | `Int?` | Nullable | `CHECKPOINT`일 때만 값 존재 |
| `delta_pages` | `Int` | NOT NULL | 실제 읽은 쪽수 (`1` 이상) |
| `created_at` | `Long` | NOT NULL | UTC Epoch Millis |

* **복합 인덱스:** `INDEX(session_id, read_date, id)` (재계산 정렬 최적화)

---

## 5. 기능 요구사항 (Functional Requirements)

### 5.1. 도서 스캔 및 등록

* **FR-01 [MVP] ISBN 바코드 스캔 (상태 머신 및 필터링)**
* **상태 머신:** `IDLE` → `SCANNING` → `STABILIZING` → `FETCHING` → `RESOLVED` 또는 `ERROR` / `DUPLICATE`
* **포맷 제한:** 한국 도서 뒷면에는 EAN-13(ISBN)과 EAN-5(부가기호)가 나란히 인쇄되어 있으므로, ML Kit 포맷을 **`FORMAT_EAN_13`으로만 제한**하고, 인식된 값 중 `978` 또는 `979`로 시작하며 **EAN-13 체크 디짓 검증을 통과**한 값만 채택한다.
* **오인식 방지:** 화면 중앙 **ROI(관심 영역) 가이드 박스** 내부에 바코드 중심점이 들어온 프레임만 처리한다. 연속 **2프레임 동일 ISBN**(또는 300ms 안정화) 확인 시 즉시 햅틱 피드백을 주고 `ImageAnalysis`를 일시 정지해 중복 API 호출을 차단한다.
* **촬영 보조:** 유광 표지·어두운 환경을 위해 **플래시(Torch) 토글**, **탭하여 초점(Tap-to-focus)**, **핀치 줌**을 제공한다.
* *인수 조건:* 인접한 바코드(책장)나 `880`으로 시작하는 일반 공산품 바코드는 무시되어야 하며, 동일 ISBN을 계속 비추어도 API 요청은 정확히 1회만 발생해야 한다.


* **FR-02 [MVP] 도서 메타데이터 자동 입력**
* 인식된 ISBN-13으로 **국립중앙도서관 ISBN 서지정보 API**(`seoji/SearchApi.do`)를 조회하고, 키가 필요 없는 **교보문고 표지 CDN → Open Library Covers** 순서로 표지 이미지를 자동 보강해 등록 편집 폼을 미리 채운다(바로 DB에 저장하지 않고 **사용자 확인 후 저장**).
* `ISBN-10`을 수동 입력한 경우 하이픈 제거 후 중복 감지(FR-03)와 일관되게 동작하도록 **항상 `ISBN-13`으로 먼저 변환**(`978` 프리픽스 + EAN-13 체크 디짓 재계산)한 뒤 중복 검사 및 `ItemIdType=ISBN13`으로 조회한다.


* **FR-03 [MVP] 중복 등록 및 다회독 처리**
* 스캔 또는 수동 입력한 `isbn13`이 이미 `books`에 존재하면 API 호출 전(또는 저장 전) 즉시 감지한다.
* 해당 도서의 최신 세션 상태에 따라 분기한다:
* `WISH` / `READING`: "이미 서재에 등록된 책입니다" 안내 + `[기존 기록 열기]` 버튼.
* `DONE` / `DROPPED`: `[기존 기록 열기]` / `[N+1회독으로 새로 시작]` 선택.




* **FR-04 [MVP] 수동 입력 및 수정**
* API 검색 실패(독립출판물, 절판, 오프라인) 시에도 모든 필드를 직접 입력·저장할 수 있다. 최소 필수 필드는 `title`, `author`다.


* **FR-05 [구현 완료] 통합 스캐너 표지 촬영 검색 (ISBN 우선 + 3단계 폴백)**
* 동일 카메라 화면(`ScannerScreen`)에서 실시간 바코드(ISBN-13)가 감지되면 **LLM 호출 없이 즉시 ISBN 조회**로 처리한다.
* 바코드가 없을 때 사용자가 `[표지 촬영]`(또는 `[갤러리]`)으로 사진을 선택하면:
  1. 긴 변 최대 `896px` JPEG(품질 75%)로 압축한 뒤, 먼저 로컬 ML Kit(`FORMAT_EAN_13`)로 사진 내 ISBN-13을 검사한다(발견 시 LLM/OCR 생략).
  2. **1차 (기본):** **Google AI Studio Gemini 직접 연동**(`gemini-flash-latest` → `gemini-flash-lite-latest` → `gemma-4-26b-a4b-it` → `gemma-4-31b-it`)
  3. **2차 (기본):** **OpenRouter 무료 Vision 모델**(`google/gemma-4-26b-a4b-it:free` → `google/gemma-4-31b-it:free` → `openrouter/free`)
  4. **3차 (기본):** **온디바이스 ML Kit 한글 OCR**(`text-recognition-korean`) — 앞 순위 실패/미설정 시 기기 내에서 텍스트 블록을 글자 크기순으로 추출해 칩 선택 시트로 전환
  5. **사용자 설정:** 설정 화면에서 API 키 5종(기기 DataStore에만 저장, APK 미포함), 엔진 우선순위, Gemini/OpenRouter 모델 우선순위를 직접 변경할 수 있다.
  6. 추출된 검색어로 국립중앙도서관 `SearchApi.do`(`title` + `author`, 0건 시 `title` 단독 재검색)를 호출해 후보 목록 바텀시트를 띄우고, 사용자가 선택한 도서를 `BookEditor`에 자동 채운 뒤 ISBN 기반 표지(교보문고 CDN → Open Library)를 자동 보강한다.


* **FR-06 [P2] 해외 도서 폴백**
* 국립중앙도서관/네이버 조회 결과가 비어 있을 경우, `BookLookupDataSource` 체인을 통해 **Google Books API**로 자동 3차 조회한다.



### 5.2. 서재 및 구매 링크 관리

* **FR-07 [MVP] 서재 목록·필터·정렬**
* 상태별 탭(`전체`, `읽는 중`, `읽고 싶음`, `완독`, `중단`)은 각 도서의 **최신 세션 상태** 기준으로 표시한다.
* 로컬 검색(제목·저자 부분 일치)과 정렬(`최근 기록순`, `최근 등록순`, `제목순`, `진행률순`)을 지원한다.


* **FR-08 [MVP] 다중 구매 링크 관리**
* API 조회 시 네이버 도서 링크가 반환되면 `is_primary = true`로 자동 추가한다.
* 도서 상세/편집 화면에서 링크를 추가·수정·삭제할 수 있으며, 탭 시 외부 브라우저/서점 앱(`ACTION_VIEW`)으로 이동한다.
* **보안:** 저장 및 실행 전 URL 스킴이 `http` 또는 `https`인지 검증하고, 비정상 URL은 스낵바로 안내한다.



### 5.3. 독서 진행률 및 기록

* **FR-09 [MVP] 빠른 페이지 기록**
* 서재 카드의 `[+ 기록]` 버튼 또는 상세 화면에서 바텀시트를 열어 입력한다.
* 바텀시트는 `[현재 페이지(Checkpoint)]`와 `[읽은 쪽수(+p, Delta)]` 탭을 제공하며, 직전 페이지(예: `현재 120 / 350p`)와 계산될 증분(`+35p`)을 실시간 미리보기로 표시한다.
* 날짜 기본값은 오늘(새벽 마감 시각 설정 반영)이며, 과거 날짜 선택이 가능하다.


* **FR-10 [MVP] 로그 수정·삭제 및 Undo**
* 상세 화면에서 세션별 전체 독서 로그를 날짜 역순으로 조회·수정·삭제한다.
* 삭제 직후 3~5초간 `실행 취소(Undo)` 스낵바를 제공하거나 확인 다이얼로그를 띄운다. 수정/삭제 시 3.3절의 재계산 트랜잭션이 즉시 실행된다.



### 5.4. 통계 및 지표 정의

* **FR-11 [MVP] 기간별 독서량 차트**
* **주간:** 선택 주의 월~일(7개 막대), 일별 `SUM(delta_pages)`
* **월간:** 선택 월의 1일~말일(28~31개 막대), 일별 `SUM(delta_pages)`
* **연간:** 선택 연도의 1월~12월(12개 막대), 월별 `SUM(delta_pages)` + 월별 완독 세션 수(`DONE` 및 `finished_date` 기준)
* **공백일 처리(Zero-fill):** 기록이 없는 날짜/월도 차트 축에서 생략하지 않고 `0`으로 렌더링해 추세 왜곡을 막는다. 이전/다음 기간 이동 버튼을 제공하되, 현재 기간 이후(미래 기간)로는 이동을 비활성화한다.


* **FR-12 [MVP] 핵심 요약 지표 (수식 명시)**
* **기간 총 읽은 페이지:** 선택 기간 내 `reading_logs.delta_pages` 합계 (`DROPPED` 세션 포함, `entry_mode` 무관).
* **기간 완독 권수:** 선택 기간 내 `finished_date`가 속하고 `status = 'DONE'`인 `reading_sessions` 개수(재독 포함).
* **일평균 읽은 페이지:**
  * *전체 경과일 기준:* $\frac{\text{기간 총 읽은 페이지}}{\text{기간 내 경과 일수 (논리적 오늘 포함)}}$ (과거 기간은 해당 기간의 전체 일수, 분모 `0`이면 `0` 표시).
  * *활동일 기준(보조 표기):* $\frac{\text{기간 총 읽은 페이지}}{\text{delta\_pages > 0 기록이 존재하는 고유 날짜 수}}$ (분모 `0`이면 `0` 표시).


* **연속 독서일(Streak):** `day_cutoff_hour`가 반영된 **논리적 오늘**에 `delta_pages > 0` 기록이 있으면 오늘부터 역순 연속 일수, 오늘 기록이 아직 없으면 어제부터 역순 연속 일수를 계산(하루가 끝나기 전에 스트릭이 깨지지 않도록 처리).


* **FR-13 [MVP] 분야별 독서 비중**
* 선택된 기간(주간/월간/연간) 기준으로 `category_l1`별 도넛/수평 막대 차트를 제공한다.
* 분량 차이가 큰 책(예: 기술서 900p vs 에세이 150p)의 왜곡을 막기 위해 **`읽은 페이지 수 기준`(기본, 선택 기간 내 `reading_logs.delta_pages` 합계)과 `권수 기준`(선택 기간 내 `finished_date`가 속한 `DONE` 세션 수, 재독 포함) 토글**을 제공한다. 상위 5개 분야 + 나머지는 `기타`로 묶는다.



### 5.5. 데이터 백업 및 복원

* **FR-14 [MVP] 버전화된 JSON 내보내기/가져오기**
* **SAF(Storage Access Framework)** (`CreateDocument` / `OpenDocument`)를 사용해 별도 저장소 권한 없이 사용자가 원하는 폴더(다운로드, 클라우드 드라이브 등)에 단일 JSON 파일을 저장/선택한다.
* **JSON Envelope 구조:** `format_version` (정수, 초기값 `1`), `db_schema_version`, `exported_at` (ISO-8601 UTC), `app_version`, `counts` (테이블별 건수), `data` (`books`, `book_links`, `reading_sessions`, `reading_logs`).
* **원자적 복원(Atomic Restore):**
  1. 파일을 메모리에 파싱하고 `format_version` 호환성·필수 필드·외래 키(`book_id`, `session_id`) 참조 무결성을 **DB 수정 전에 검증**한다.
  2. 검증 통과 시 단일 `@Transaction` 내에서 기존 데이터를 비우고, 백업된 `id`를 보존하여 부모 → 자식 순서(`books` → `book_links`, `reading_sessions` → `reading_logs`)로 일괄 삽입한다(중간 실패 시 자동 롤백).
  3. 단일 JSON 백업에는 이미지 파일이 포함되지 않으므로, 복원 시 `books.cover_local_path`는 `NULL`로 초기화하여 깨진 경로 참조를 방지하고 온라인 시 `cover_url`에서 재캐싱한다.
  4. MVP에서는 **전체 덮어쓰기(Replace)** 방식을 기본으로 하며, 실행 전 명확한 경고 다이얼로그를 띄운다.





---

## 6. 외부 인터페이스 명세 (국립중앙도서관 ISBN 서지정보 API + 네이버 책 검색 API)

알라딘 Open API 신규 발급 중단에 따라 **국립중앙도서관 ISBN 서지정보 API(주 서지·페이지·분류)**와 **네이버 책 검색 API(표지·구매 링크 보강/폴백)**를 병렬 조합해 사용한다.

* **통신 프로토콜:** 반드시 **`HTTPS`**를 사용하여 매니페스트에 `usesCleartextTraffic="true"`를 열지 않는다.
* **주 데이터소스 — 국립중앙도서관 ISBN 서지정보 API (`seoji/SearchApi.do`):**
  * `GET https://www.nl.go.kr/seoji/SearchApi.do`
  * 파라미터: `cert_key={NL_API_KEY}`, `result_style=json`, `page_no=1`, `page_size=1`, `isbn={isbn13}`
  * **에러 감지:** 인증 오류 등에서도 HTTP `200 OK`를 반환하며 본문에 `{"RESULT":"ERROR","ERR_CODE":"010",...}`를 내려주므로 본문 체크 필수.
  * **파싱 규칙:**
    * `PAGE`: `;` 또는 `:` 앞부분에서 숫자 추출(예: `"xii, 432 p. ; 23 cm"` → `432`, `"392쪽"` → `392`), 실패 시 `0`.
    * `SUBJECT`: KDC 숫자 코드(`0`~`9` 시작)이면 10진 대분류(`총류`~`역사`)로 매핑하고, `>` 구분 문자열이면 계층 분리, 누락 시 `'미분류'`.
    * `PUBLISH_PREDATE` / `PUBLISH_DATE`: 앞 4자리 정수 추출 (`pub_year`).
    * HTML 엔티티(`&amp;`, `&lt;` 등) 디코딩.
* **보강/폴백 데이터소스 — 네이버 책 검색 API (`book_adv.json`):**
  * `GET https://openapi.naver.com/v1/search/book_adv.json?d_isbn={isbn13}` (무료, 일 25,000건)
  * 헤더: `X-Naver-Client-Id`, `X-Naver-Client-Secret`
  * **파싱 규칙:** `<b>` 태그 제거 + HTML 엔티티 디코딩, `author`의 `^` 구분자를 `, `로 치환, `image`/`link` URL은 `http://` → `https://` 정규화, `primaryLinkLabel = "네이버 도서"`.
* **병합 정책 (`CompositeBookLookupDataSource`):**
  * 둘 다 성공: 국립중앙도서관 서지·`PAGE`·`KDC` 유지 + 네이버 `coverUrl`·`link` 보강(누락된 `publisher`/`pubYear` 보완).
  * 네이버 미설정/실패 + 국립중앙도서관 성공: 국립중앙도서관 결과 그대로 반환.
  * 국립중앙도서관 미설정/실패/결과 없음 + 네이버 성공: 네이버 결과로 폴백.
* **네트워크 장애 정책:** 연결 타임아웃 `5초`, 읽기 타임아웃 `8초`. `5xx` 또는 일시적 타임아웃 시 1회 자동 재시도(지연 500ms) 후 실패하면 `ERROR` 상태로 전환하고 `[재시도]` / `[직접 입력]` 버튼을 제공한다.

---

## 7. 비기능 요구사항 및 운영 가드레일

* **데이터 영속성 (최우선):**
* Room 빌드 시 **`fallbackToDestructiveMigration()` 사용을 금지**한다(Release 빌드). 개인 앱 업데이트 과정에서 수년간의 독서 기록이 초기화되는 사고를 방지한다.
* KSP `room.schemaLocation` 옵션을 활성화해 버전별 스키마 JSON을 Git에 커밋한다.
* **서명 키(Keystore) 관리:** 사이드로딩 업데이트 시 서명 불일치로 앱을 삭제·재설치해야 하는 상황을 막기 위해, 릴리스용 Keystore 파일과 비밀번호를 기기 외부의 안전한 곳에 반드시 백업한다.
* `AndroidManifest.xml`에 `android:allowBackup="false"`와 함께 Android 12+(API 31+) 기기 간 전송(D2D)까지 차단하는 `android:dataExtractionRules`를 설정해 의도치 않은 구버전 자동 복원 충돌을 막고, 명시적 JSON 백업을 단일 복원 수단으로 사용한다.


* **오프라인 표지 표시:** Coil 디스크 캐시(기본 50~100MB)를 사용하되, 캐시 만료나 오프라인 장기 사용을 대비해 등록 시 표지 이미지를 리사이징(예: 최대 너비 600px, WebP)하여 `context.filesDir/covers/{book_uuid}.webp`에 선택적으로 보존한다(도서 삭제 시 파일 함께 삭제).
* **보안:**
* **표지 자동 보강 (무인증 HTTPS):** `IsbnCoverResolver`가 **교보문고 표지 CDN**(`https://contents.kyobobook.co.kr/sih/fit-in/458x0/pdt/{isbn13}.jpg`) → **Open Library Covers**(`https://covers.openlibrary.org/b/isbn/{isbn13}-L.jpg?default=false`) 순서로 `HEAD` 확인 후 유효한 이미지 URL을 자동 등록한다.
* **직접 표지 촬영/변경:** `BookEditor`에서 표지 이미지를 탭해 카메라 촬영, 갤러리 선택 또는 표지 제거가 가능하다.
* `NL_API_KEY`, `OPENROUTER_API_KEY`, `GEMINI_API_KEY`는 APK(`BuildConfig`)에 포함하지 않고, 사용자가 **앱 설정 화면(기기 DataStore)**에 직접 입력·보관한다.


* **권한 최소화:** `CAMERA` 권한은 스캔 화면 최초 진입 시에만 요청한다. 영구 거부 상태에서는 앱 설정 이동 안내와 함께 `[직접 입력]`으로 즉시 우회할 수 있어야 한다.
* **성능:** 바코드 안정화 이후 API 응답 포함 편집 화면 표시까지 **2초 이내** (정상 LTE/Wi-Fi 기준). 통계 탭 전환 및 1년치 집계 쿼리 렌더링은 **200ms 이내**.

---

## 8. 아키텍처, 기술 스택 및 테스트 전략

### 8.1. 레이어 및 확장 포인트

* **패키지 구조:** 단일 모듈 내 Feature-first 또는 간결한 3-Layer (`ui` → `domain` → `data`).
* **상태 관리:** **UDF(Unidirectional Data Flow)**. 각 화면은 불변 `StateFlow<UiState>`로 상태를 노출하고, 일회성 이벤트(스낵바, 화면 이동, 햅틱)는 `Channel`로 전달한다.
* **P2 대비 추상화 인터페이스 (MVP부터 정의):**
* `interface BookLookupDataSource { suspend fun findByIsbn(isbn13: String): Result<BookMetadata?> }` — MVP는 `CompositeBookLookupDataSource(NationalLibrary, Naver)`, P2는 Google Books 폴백을 추가 확장.
* `interface QueryRefiner` (P2 예약) — 표지 OCR로 선택된 텍스트를 정제할 수 있는 훅(휴리스틱 규칙 기반 기본 구현체, 필요 시 온디바이스/외부 LLM 엔드포인트 연동 가능).



### 8.2. 기술 스택 (1인 앱 실용성 기준)

| 구분 | 채택 기술 | 선정 근거 |
| --- | --- | --- |
| **언어 / UI** | Kotlin, Jetpack Compose, Material 3 | 보일러플레이트 최소화, 선언형 UI, Dynamic Color 및 다크모드 즉시 지원 |
| **DI (의존성 주입)** | **수동 DI (`AppContainer`)** | 화면 5~6개 규모의 개인 앱에서 Hilt의 빌드 속도 저하·어노테이션 복잡도 회피 (확장 시 Hilt 전환 용이) |
| **로컬 DB** | Room + KSP | 컴파일 타임 SQL 검증, Flow 기반 반응형 UI, 스키마 마이그레이션 테스트 지원 |
| **네트워크 / 직렬화** | Ktor Client (또는 Retrofit2 + OkHttp) + `kotlinx.serialization` | Kotlin 네이티브 null-safety, JSON 백업/복원과 직렬화 라이브러리 통일 |
| **카메라 / 스캔** | CameraX + ML Kit Barcode Scanning | 기기별 카메라 파편화 해소, 무료 온디바이스, P2 Text Recognition v2와 동일 파이프라인 |
| **이미지 / 차트** | Coil 3 / Vico (Compose 네이티브) | Compose 친화적 렌더링, 비동기 캐싱 |

### 8.3. 검증 및 테스트 전략

* **도메인 단위 테스트 (JUnit5 / JVM — 필수):**
* EAN-13/ISBN-13 체크 디짓 검증 및 `880`·`EAN-5` 필터링, ISBN-10 정규화
* 국립중앙도서관 `PAGE`/`SUBJECT`(KDC) 파싱 및 네이버 `<b>` 제거·`^` 저자 분리·HTML 엔티티 디코딩
* `CHECKPOINT` + `DELTA` 혼합 시 재계산 로직(과거 날짜 삽입, 중간 삭제, 역전 감지, `total_pages = 0`)
* 통계 지표(Zero-fill, 경과일 vs 활동일 일평균, 오늘 미기록 상태의 Streak, `day_cutoff_hour` 경계)


* **데이터 계층 통합 테스트 (In-memory Room / Robolectric 또는 AndroidTest):**
* 동일 도서 내 활성 세션(`WISH`/`READING`) 중복 생성 차단 확인
* `Book` 삭제 시 `BookLink`, `ReadingSession`, `ReadingLog` `CASCADE` 삭제 확인
* JSON 백업 → 손상된 JSON 복원 시 기존 DB 롤백 확인 → 정상 JSON 복원 시 데이터 완전 일치 확인
* 국립중앙도서관/네이버 API 응답 샘플 JSON을 이용한 Ktor MockEngine 파싱 및 재시도 테스트 (특히 HTTP 200 내 `RESULT: ERROR` 및 `PAGE` 문자열 케이스)
* 스키마 버전 v2 이후 `MigrationTestHelper` 테스트 필수 추가



---

## 9. 화면 구성 및 주요 UX 흐름

하단 네비게이션 바 **3개 탭** + 우측 하단 FAB(`+`)의 단순한 1-depth 구조를 유지한다.

1. **서재 탭 (Home):** 상단 검색바 및 상태별 필터 칩(`전체`/`읽는 중`/`완독`/`읽고 싶음`/`중단`), 정렬 버튼. 도서 카드에는 표지, 제목, 저자, 대분류 뱃지, 진행률 바, 빠른 `[+ 기록]` 버튼 배치. 빈 상태(Empty State)일 때 스캔/등록 유도 CTA 표시.
2. **스캔 화면 (Scanner):** 풀스크린 CameraX 프리뷰, 중앙 ROI 가이드 박스, 상단 플래시 토글/닫기, 하단 `[직접 입력]` 전환 버튼.
3. **도서 등록/편집 화면 (BookEditor):** 스캔 결과 프리필 폼, 표지 미리보기, 카테고리 대분류 드롭다운/직접 입력, 초기 상태 선택(`읽고 싶음`/`읽는 중`/`완독`), 다중 구매 링크 편집 영역.
4. **도서 상세 화면 (BookDetail):** 메타데이터, 대표 구매 링크 및 전체 링크 칩, 회독 셀렉터(다회독 도서인 경우), 현재 진행률 및 `[페이지 기록]` CTA, 날짜별 로그 리스트(스와이프 또는 탭으로 수정/삭제 + Undo 스낵바).
5. **통계 탭 (Stats):** `주간`/`월간`/`연간` 세그먼트 컨트롤, 기간 이동 화살표, 핵심 요약 카드(총 페이지·완독 권수·일평균·스트릭), 기간별 막대 차트, 분야별 비중 차트(`페이지`/`권수` 토글).
6. **설정 탭 (Settings):** `JSON 백업 내보내기`, `JSON 백업 복원하기`, `하루 마감 시각` 설정, `도서 API 연결 테스트`, 앱 버전 및 현재 DB 스키마 버전 표시.