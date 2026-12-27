# BookLedger — 에이전트 작업 가이드 (AGENTS.md)

이 문서는 BookLedger 모노레포에서 작업하는 코딩 에이전트(Orca 등)가 빠르게 맥락을 파악하고 프로젝트 규칙을 일관되게 따를 수 있도록 작성한 기준 문서입니다.  
현재 구현 현황·아키텍처·API·DB 스키마의 상세 내용은 [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md)를 먼저 확인하세요.

---

## 1. 기본 원칙 및 언어 규칙

- **한국어 필수**: 모든 문서, 설명, 커밋 외 사용자 응답은 **한국어**로 작성합니다. (소스 코드·식별자·명령어 제외)
- **`README.md` 유지 원칙**: [README.md](README.md)는 사용자 관점의 **기능 위주**로만 작성합니다. 내부 아키텍처/코드 설명이나 가짜로 그린 스크린샷은 넣지 않습니다.
- **배포/릴리즈 사전 확인**: 기능 구현 후 `git commit`/`push`, GitHub Release 업로드, 홈서버 컨테이너 배포는 **사용자가 명시적으로 요청하거나 승인한 뒤** 진행합니다.

---

## 2. 모노레포 구조

```text
book-ledger/
├── app/                          # Android 앱 (Kotlin, Jetpack Compose, Material3, Room v3)
│   ├── schemas/                  # Room DB 스키마 JSON (1.json, 2.json, 3.json)
│   └── src/main/kotlin/com/bookledger/
├── homeserver/                   # 홈서버 실행·배포 스택 + FastAPI 서버
│   ├── docker-compose.yml        # tailscale + litellm + bookledger-api
│   ├── config.yaml               # LiteLLM 모델 별칭/라우팅 설정
│   ├── tailscale/serve.json      # Tailscale Serve/Funnel 설정
│   ├── .env.example              # 환경변수 템플릿 (실제 .env는 gitignore)
│   └── bookledger-api/           # FastAPI + SQLite WAL 서버 (app/, tests/)
├── docs/
│   ├── PROJECT_STATUS.md         # ★ 최신 전체 개발 현황 및 기술 기준 문서
│   ├── Requirements.md           # 초기 v1.0 요구사항 (아카이브)
│   ├── Design.md                 # 초기 v1.0 설계서 (아카이브)
│   ├── sprint-homeserver/        # 홈서버 도입 시점 설계 문서 (아카이브)
│   └── store/                    # 개인정보처리방침, 512px 아이콘
├── AGENTS.md                     # 에이전트 작업 가이드 (이 문서)
└── README.md                     # 사용자용 기능 안내
```

- **Android 설정**: `applicationId = "com.bookledger"`, `minSdk = 26`, `targetSdk = 35`, `compileSdk = 36`, `abiFilters = ["arm64-v8a"]`.
- **현재 버전**: `v1.4.1` (`versionCode = 11`), Room DB `SCHEMA_VERSION = 3`.

---

## 3. 핵심 아키텍처 불변 규칙

1. **Local-First + 선택적 홈서버**
   - 홈서버가 미연동이거나 장애 상태여도 앱의 로컬 독서 기록 기능은 모두 정상 동작해야 합니다.
   - 홈서버 연결 실패 시 표지 인식은 **온디바이스 ML Kit 한국어 OCR로만 폴백**합니다. 단말에 Gemini/OpenRouter API 키나 직접 호출 클라이언트를 다시 넣지 마세요.
2. **AI 모델 우선순위는 서버 단독 관리**
   - 안드로이드 앱은 표지 사진만 서버로 전송하며, 모델 선택·우선순위·폴백은 홈서버 `LiteLLMClient`와 `/admin` 런타임 설정에서 관리합니다.
3. **Room DB 마이그레이션 필수**
   - `BookLedgerDatabase.SCHEMA_VERSION`을 올릴 때는 반드시 `Migration(n, n+1)` 객체 등록, `app/schemas/` JSON export 반영, 마이그레이션 단위 테스트를 함께 추가합니다.
4. **가족 책장 공유(`N1`) 개인정보 범위**
   - 공유 데이터는 **ISBN(`isbn13`)과 소유자(`userId`, `displayName`)만** 포함합니다. 별점·메모·독서 상태 등 개인 평가/활동 정보는 공유하지 않습니다.
5. **암호화 백업(`.blbak`)**
   - 사용자별 디렉터리(`data/backups/<user_id>/`)로 분리 보관하며, 백업 암호는 기기나 서버에 평문 저장하지 않습니다.

---

## 4. 빌드 및 테스트 명령어

### Android (macOS 로컬 환경, JDK 21 필수)
```bash
export JAVA_HOME="$HOME/.local/jdks/jdk-21/Contents/Home"

# 단위 테스트 (기준: 99/99 통과, Kotlin 컴파일러 경고 0건)
./gradlew :app:testDebugUnitTest

# 릴리즈 APK 빌드 (산출물: app/build/outputs/apk/release/app-release.apk, 약 3.2 MB)
./gradlew :app:assembleRelease
```

### 홈서버 (`homeserver/bookledger-api/`)
```bash
# 로컬 구문 검사 (httpx 등 런타임 패키지가 없을 때 빠른 검증용)
python3 -m py_compile homeserver/bookledger-api/app/*.py homeserver/bookledger-api/app/services/*.py homeserver/bookledger-api/tests/test_api.py

# 홈서버 컨테이너 내부 단위 테스트 (Dockerfile이 app/만 복사하므로 tests/ 임시 복사 후 삭제)
# 기준: 18/18 통과
docker cp /srv/bookledger/bookledger-api/tests bookledger-api:/app/tests \
  && docker exec bookledger-api python3 -m unittest tests/test_api.py -v; \
  rc=$?; docker exec bookledger-api rm -rf /app/tests; exit $rc
```

---

## 5. 배포 및 릴리즈 주의사항

- **홈서버 운영 환경**
  - OS: Rocky Linux 10.1, **SELinux `Enforcing`** — `docker-compose.yml`의 바인드 마운트에 `:Z` 라벨을 반드시 유지합니다.
  - 운영 경로: `/srv/bookledger/` (컨테이너: `bookledger-tailscale`, `bookledger-litellm`, `bookledger-api`).
  - SSH 접속: ControlMaster 소켓 `~/.ssh/sockets/homeserver`를 사용합니다. 소켓이 닫혀 있으면 사용자에게 오픈을 요청하세요.
  - 코드 동기화 및 재배포 예시:
    ```bash
    tar -C homeserver/bookledger-api --exclude='__pycache__' --exclude='*.pyc' -czf - . \
      | ssh -S ~/.ssh/sockets/homeserver homeserver \
        "tar -xzf - -C /srv/bookledger/bookledger-api && docker compose -f /srv/bookledger/docker-compose.yml up -d --build bookledger-api"
    ```
- **주의 — 서버 `serve.json` 덮어쓰기 금지**
  - 운영 서버의 `/srv/bookledger/tailscale/serve.json`에는 `443`(BookLedger Funnel) 외에 **`6768`(호스트 Orca 서버용 Tailnet 전용 `TCPForward`)**이 추가되어 있습니다.
  - 로컬 [homeserver/tailscale/serve.json](homeserver/tailscale/serve.json)을 그대로 서버에 덮어쓰면 모바일 Orca 연결이 끊어집니다.
- **GitHub Releases 업로드**
  - `gh` CLI가 별도 로그인되어 있지 않은 경우, `git credential fill`에서 `GH_TOKEN`을 인라인으로 읽어 사용하되 토큰 값은 절대 출력하지 마세요.
- **문서 동기화**
  - 버전업, DB 스키마 변경, 신규 API/화면 추가 시 [docs/PROJECT_STATUS.md](docs/PROJECT_STATUS.md)(및 사용자 기능 변경 시 [README.md](README.md))를 함께 갱신합니다.

---

## 6. 보안 — 읽기·출력·커밋 절대 금지 파일

아래 파일은 `.gitignore`로 관리되며, 어떤 경우에도 내용을 출력하거나 git에 스테이징/커밋하지 마세요.

- `keystore.properties`
- `bookledger-release.jks` (`*.jks`, `*.keystore`, `*.p12`, `*.pem`)
- `local.properties`
- `homeserver/.env` (`.env`, `.env.*` — 단 `.env.example`만 추적)
- `app/build/outputs/apk/*/key.md`
- 모든 실제 API 키, Bearer 토큰, 관리자 암호, `TS_AUTHKEY`, `LITELLM_MASTER_KEY`
