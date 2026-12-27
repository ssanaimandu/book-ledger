# Android UI Design Guide — Material 3 Expressive (`DESIGN.md`)

## 1. 디자인 방향 (Design Direction)
- **컨셉:** 생동감 있고 감각적인 2026년형 네이티브 안드로이드 (Material 3 Expressive)
- **목표:** 밋밋한 기본 M3(보라색 기본값, 단조로운 사각형)와 딱딱한 웹풍 미니멀리즘을 벗어나, **형태·색상·타이포그래피·물리 모션**으로 명확한 시선 흐름과 촉각적 재미를 줄 것
- **UI 스택:** Jetpack Compose + `material3` Expressive API (`MaterialExpressiveTheme`, `MotionScheme.expressive()`)
- **핵심 원칙:** 모든 요소를 튀게 만들지 말고, **핵심 액션과 상태 변화(Hero 영역)**에만 과감한 Expressive 요소를 집중해 위계를 세울 것

## 2. 금지 사항 (Strict Anti-Patterns)
- **구형 기본 팔레트 금지:** Jetpack Compose 템플릿 기본 보라색(`Purple40` / `Purple80`, `#6650A4`) 그대로 사용 금지
- **AI 특유의 장식 금지:** 무분별한 네온 글로우, 보라/분홍 그라데이션, 과도한 글래스모피즘(블러 남발) 금지
- **1dp 테두리 도배 금지:** 영역 구분에 얇은 선을 반복해서 쓰지 말고, **`surfaceContainer` 톤 단계 차이**로 구분할 것 (테두리는 `OutlinedButton`·입력창 등 꼭 필요한 곳만 제한 사용)
- **그림자 남발 금지:** 높은 `elevation` 드롭 섀도우 대신 tonal surface stepping 사용
- **과한 형태 남발 금지:** 특수 도형(`MaterialShapes`: Cookie, Sunny, Arch, SoftBurst 등)은 아바타, 배지, 로딩, 선택된 강조 카드 등 **화면당 1~2곳**에만 사용
- **모션 오용 금지:** 색상/투명도 변화에 통통 튀는 `spatial` 스프링 적용 금지 (크기·위치·모양만 `spatial`, 색·알파는 `effects` 사용)
- **더미 텍스트 금지:** `Lorem ipsum`이나 어색한 직역 대신 실제 맥락에 맞는 자연스러운 한국어 사용

## 3. 디자인 토큰 (Tokens)

### Color (Dynamic Color 우선 + Expressive Fallback)
- **Android 12+:** 기본적으로 `dynamicDarkColorScheme` / `dynamicLightColorScheme` 지원 (설정에서 끌 수 있도록 옵션 구조 고려)
- **Fallback 테마:** `primary`, `secondary`, `tertiary` 세 역할을 모두 살려 리듬감을 주되, 배경은 차분한 `surfaceContainer` 5단계(`Lowest` ~ `Highest`)로 계층 분리
  - **시드 컬러 예시 (코랄/시트러스·틸 계열 중 택 1 — 프로젝트 성격에 맞게 `Color.kt`에서 1세트만 고정):**
    - 활기찬 유틸리티: Primary `#006A60` (Teal) / Secondary `#4A635F` / Tertiary `#B34B2E` (Warm Terracotta)
    - 크리에이티브/감성: Primary `#3F51B5` 대신 `#2D5BFF` (Cobalt) / Secondary `#5A5D72` / Tertiary `#FF6B4A` (Coral)
- **Container 적극 활용:** 모든 핵심 버튼을 원색(`primary`)으로 칠하지 말고, 보조 강조에는 `primaryContainer`, `secondaryContainer`, `tertiaryContainer` + `on*Container` 조합을 사용해 부드럽고 트렌디한 대비 형성
- **원색 대비 회피:** 다크 모드 배경에 순수 `#000000` 대신 `surface` / `surfaceContainerLowest` 톤 사용

### Typography (Emphasized Editorial Scale)
- **폰트:** 가변 글꼴(`Pretendard Variable` 또는 `Wanted Sans Variable`) 권장 (미포함 시 `FontFamily.SansSerif` 임시 지정 후 TODO 표시)
- **위계:** 제목은 크고 단단하게(좁은 자간), 본문은 넉넉한 행간으로 가독성 확보
  - Display / Hero 숫자: `36sp`~`44sp` / Bold~ExtraBold / letterSpacing `-0.8sp`
  - Screen Title (Large TopAppBar): `28sp`~`32sp` / Bold / letterSpacing `-0.5sp`
  - Section Title: `17sp`~`18sp` / SemiBold~Bold
  - Body: `14sp`~`15sp` / Normal / lineHeight `21sp`
  - Label / Chip / Button: `13sp` / SemiBold
- **숫자/통계:** 카운터·날짜·지표에는 `fontFeatureSettings = "tnum"` 적용

### Shape & Spacing (유연하고 풍부한 곡률)
- **Spacing:** `4dp` / `8dp` 그리드 준수 (화면 좌우 패딩 `16dp`, 큰 카드 내부 패딩 `20dp`, 섹션 간격 `24dp`~`28dp`, 그룹 내 아이템 간격 `4dp`~`8dp`)
- **Radius:** 미니멀 스타일과 달리 **넉넉하고 둥근 형태**와 **각진 형태(4dp~8dp)**의 대비를 활용
  - Hero / 대형 컨테이너 카드: `24dp`~`28dp`
  - 일반 카드 / 시트: `16dp`~`20dp`
  - 그룹화된 리스트 아이템(Segmented List): 바깥쪽 모서리 `20dp`, 인접한 안쪽 모서리 `4dp`~`6dp` (간격 `2dp`~`4dp`)
  - 기본 버튼 / 칩: `CircleShape` (Pill) — **선택/눌림 시 `12dp`~`16dp` 둥근 사각형으로 모핑**

### Motion (Spring Physics)
- `MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())`를 루트에 적용
- 고정 `tween` 대신 `MaterialTheme.motionScheme`의 스프링 스펙 우선 사용
  - **Spatial (위치·크기·모양 변형):** `fastSpatialSpec()` (버튼·칩), `defaultSpatialSpec()` (카드 확장·바 전환), `slowSpatialSpec()` (화면·시트 전환)
  - **Effects (색상·투명도):** `fastEffectsSpec()`, `defaultEffectsSpec()` (바운스 없이 매끄럽게)
- **햅틱 피드백:** 주요 토글, Connected Button Group 선택, 롱프레스에 `LocalHapticFeedback` 짧게 연동

## 4. 컴포넌트 & 레이아웃 규칙
- **Edge-to-Edge:** `enableEdgeToEdge()` 필수 적용. `WindowInsets` (`statusBarsPadding`, `navigationBarsPadding`, `imePadding`)로 시스템 바·키보드 겹침 방지
- **Expressive 컴포넌트 우선 채택:** (사용 중인 `material3` 알파/정식 버전에 없는 API는 `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` 확인 후, 미지원 시 동일 원칙의 커스텀 Compose 컴포넌트로 대체)
  - **네비게이션/액션:** `FloatingToolbar` (하단/측면 플로팅 도크), `ShortNavigationBar` 또는 `NavigationSuiteScaffold`
  - **버튼:** `ButtonGroup` (Connected Button Group — 인접 버튼 모핑·폭 반응), `SplitButton`, `ToggleButton`
  - **FAB:** 보조 액션이 2개 이상이면 `FloatingActionButtonMenu` 활용
  - **로딩:** 기본 `CircularProgressIndicator` 대신 형태가 부드럽게 변하는 `LoadingIndicator` (Expressive) 사용
  - **상단 바:** `LargeFlexibleTopAppBar` / `MediumFlexibleTopAppBar`로 스크롤 시 자연스럽게 축소되는 헤더 구성
- **Segmented Group 리스트:** 설정·항목 목록은 `HorizontalDivider` 선으로 나누는 대신, `surfaceContainerLow`~`High` 배경을 가진 아이템들을 `2dp`~`4dp` 간격으로 쌓고 첫/끝 아이템만 크게 둥글리는 최신 Android 16/M3E 그룹 패턴 적용
- **상태 처리:** 모든 데이터 화면은 **Loading (`LoadingIndicator` 또는 둥근 스켈레톤) / Empty (`MaterialShapes` 배경 아이콘 + 1줄 안내 + 명확한 CTA) / Error (에러 컨테이너 + 재시도 버튼)** 3가지 상태를 함께 구현
- **호환성/접근성:** 모든 터치 영역 최소 `48dp x 48dp`, 라이트/다크 모두 텍스트 대비 `4.5:1` 이상(큰 텍스트 `3:1`), `prefers-reduced-motion` / 애니메이션 배율 환경에서도 상태 변화가 명확히 보이도록 설계

## 5. 에이전트 작업 순서 (Workflow)
1. **의존성 & 버전 확인:** `libs.versions.toml` / `build.gradle.kts`에서 현재 Compose BOM 및 `material3` 버전을 확인하고, `MaterialExpressiveTheme` / `ExperimentalMaterial3ExpressiveApi` 지원 여부를 먼저 보고할 것 (버전이 낮으면 업그레이드 제안 또는 폴백 전략 안내).
2. **토큰 선반영:** 화면 수정 전에 `ui/theme/` (`Color.kt`, `Type.kt`, `Shape.kt`, `Theme.kt`)를 위 규칙에 맞게 먼저 작성하고 확인받을 것.
3. **공통 Expressive 컴포넌트 분리:** Segmented List Row, Morphing Toggle, Expressive Card, Loading/Empty/Error 뷰는 `ui/components/`로 분리해 재사용.
4. **화면 단위 구현:** 전체 앱을 한 번에 바꾸지 말고 요청받은 화면 1개씩 구현하며, 각 화면의 Light/Dark `@Preview`를 함께 작성.
5. **자체 점검:** 구현 후 아래 항목을 체크해 위반 사항을 제거할 것.
   - 기본 보라색(`#6650A4`)이나 불필요한 1dp 테두리·높은 `elevation`이 남아 있지 않은가?
   - `spatial` 스프링이 색상/투명도에 잘못 쓰이지 않았는가?
   - 특수 도형(`MaterialShapes`)과 `tertiary` 포인트 컬러가 화면당 과도하게 남발되지 않았는가?
   - `WindowInsets` / Edge-to-Edge 및 라이트/다크 대비가 깨지지 않았는가?
   - Loading / Empty / Error 상태가 빠져 있지 않은가?
