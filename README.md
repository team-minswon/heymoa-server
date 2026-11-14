# heymoa-server

HeyMoa의 백엔드입니다. Kotlin + Spring Boot + JPA/Querydsl이고, 유일한 public edge로서 web이 부르고, ai를 부르고, 채팅 SSE를 passthrough합니다.

Gradle 멀티 모듈이지만 **배포 단위는 jar 하나**입니다. 모듈은 컴파일 단계에서 경계를 지키려고 나눈 것이고, 실행할 때는 루트(조립) 모듈이 전부 모아 한 프로세스로 띄웁니다.

## 모듈 의존 그래프

```mermaid
flowchart TD
  app["<b>조립 (루트)</b><br/>Application · application.yml<br/>실행 jar 하나"]

  api["<b>api</b><br/>REST · SSE · MCP · OAuth<br/>큐 소비자 · 스케줄러"]
  realtime["<b>realtime</b><br/>STOMP · 노트 토픽<br/>전사 스트림 런타임"]
  persistence["<b>persistence</b><br/>엔티티 · Repository/Dao<br/>Querydsl · Flyway"]
  infra["<b>infra</b><br/>S3 오디오 저장소<br/>PostHog 제품 사건<br/>이벤트 스트림 힌트 발행(Valkey)"]

  core["<b>core</b><br/>도메인 · 유스케이스 · 포트<br/>이벤트 · shared"]

  app -.-> api
  app -.-> realtime
  app --> persistence
  app --> infra

  api --> core
  realtime --> core
  persistence --> core
  infra --> core

  classDef boot fill:#fff3d6,stroke:#c9a227,color:#222
  classDef edge fill:#e6efff,stroke:#5b7fd6,color:#222
  classDef center fill:#e4f6e4,stroke:#4a9a4a,color:#222
  class app boot
  class api,realtime,persistence,infra edge
  class core center
```

화살표는 의존 방향입니다. 실선은 컴파일 의존이고, 점선은 실행할 때만 합쳐지는 `runtimeOnly`입니다. 네 모듈은 모두 `core`만 바라봅니다.

- **`api`와 `realtime`은 서로를 모릅니다.** 공유할 것이 생기면 `core`로 내립니다. 어긴 import는 컴파일 오류입니다.
- **`persistence`·`infra`도 서로, 그리고 `api`·`realtime`을 모릅니다.** 구현은 조립 모듈만 모아 연결합니다.
- 조립 모듈의 main 소스는 `api`·`realtime`을 import할 수 없습니다(`runtimeOnly`).
- 루트가 직접 선언하는 외부 컴파일 의존은 Boot 진입점·마이그레이션·관측에 필요한 것만 둡니다. 웹·보안·외부 클라이언트는 사용하는 모듈이 선언하고, 조립 테스트가 직접 쓰는 라이브러리는 루트의 `testImplementation`에 둡니다.

## 런타임 연결

```mermaid
flowchart LR
  web["heymoa-web"]
  ai["heymoa-ai"]

  subgraph jar["heymoa-server (jar 하나)"]
    direction TB
    api["api"]
    realtime["realtime"]
  end

  db[("PostgreSQL")]
  valkey[("Valkey")]
  sqs["SQS"]
  pyannote["pyannote"]
  soniox["Soniox"]
  s3[("S3")]
  posthog["PostHog"]
  ses["SES · EventBridge"]
  pg["결제 PG(지금은 fake PG)"]

  web -->|"REST · SSE"| api
  web -->|"STOMP"| realtime
  api <-->|"요청 · 콜백"| ai
  api --> sqs
  ses -->|"전달 이벤트"| sqs
  sqs -->|"SES 진단"| api
  api --> pyannote
  api -->|"카드 발급 · 승인 · 조회"| pg
  pg -.->|"카드 인증 callback(브라우저 경유)"| api
  realtime --> soniox
  realtime --> s3
  jar --> db
  jar --> valkey
  jar -->|"제품 사건"| posthog
```

## 모듈 설명

| 모듈 | 들어가는 것 | 의존 |
|---|---|---|
| `core` | 도메인 모델(JPA를 모름), 유스케이스(Service)·Handler·Dao 인터페이스·포트, 이벤트와 동기 리스너, `shared` | 없음 |
| `persistence` | 엔티티와 매핑, Repository·Dao 구현, Querydsl, **Flyway 마이그레이션** | `core` |
| `infra` | 둘 이상의 모듈이 쓰는 외부 어댑터(S3 오디오 저장소, PostHog 제품 사건, 이벤트 스트림 힌트의 Valkey 발행) | `core` |
| `api` | REST·SSE·MCP·OAuth 컨트롤러와 DTO, 보안 체인, 예외 핸들러, 큐 소비자(SES 전달 진단 포함), 시계 스케줄러(결제 tick 포함), api만 쓰는 외부 어댑터(결제 PG 포함) | `core` |
| `realtime` | STOMP·노트 토픽, 전사 스트림 런타임, 리스·드레인 스케줄러, Soniox·ECS 클라이언트 | `core` |
| 루트(조립) | `Application`, `application.yml`, 둘 이상의 모듈이 걸치는 설정, 서버 전체 컨텍스트 테스트 | 전부 |

패키지는 모듈과 무관하게 `com.heymoa.<도메인>.<계층>`입니다. 모듈 이름을 패키지에 넣지 않습니다.

새 코드를 어느 모듈 어느 폴더에 두는지는 [`modules` 규칙](harness/rules/modules.md)이 정합니다.

## 명령어

```bash
./gradlew spotlessCheck build     # 전체. 커밋 전 게이트
./gradlew :core:build :persistence:build :infra:build :api:build :realtime:build   # 하위 모듈 단독 빌드
./gradlew clean openapi3          # REST 계약 생성 → build/api-spec/openapi3.yml
```

WebSocket 계약의 원본은 루트의 [`asyncapi.yml`](asyncapi.yml)입니다.

### 문의 답변 등록

운영자는 [`scripts/answer-feedback.sh`](scripts/answer-feedback.sh)로 문의에 답변을 등록합니다(APP-1398). 운영자 계정은
설정 `operator.emails`(환경 변수 `OPERATOR_EMAILS`, 쉼표로 여럿, 기본 `team.minswon@gmail.com`)이고 다른 계정이 부르면 없는 경로와 같은 404 입니다
(APP-1615, 규칙은 [`docs/issues/APP-1615-operator-access/contract.md`](docs/issues/APP-1615-operator-access/contract.md)).
그 계정으로 heymoa.app 에 로그인한 브라우저의 개발자 도구 → Application → Cookies 에서 `access_token` 값을 복사해
`HEYMOA_ACCESS_TOKEN` 에 넣습니다(30분짜리라 만료되면 새로고침 뒤 다시 복사). 문의 id 는 Slack 「문의 접수 완료」 알림의 `feedbackId` 입니다.
`HEYMOA_ACCESS_TOKEN=... scripts/answer-feedback.sh <feedbackId> answer.txt` — 처음 등록이면 사용자에게 인앱 알림·메일이 가고(각각 사용자
알림 설정을 따릅니다), 다시 부르면 답변을 고치되 알리지 않습니다. 고친 답을 다시 알리려면 끝에 `--renotify` 를 붙입니다.

## 더 읽을 것

- [`AGENTS.md`](AGENTS.md) — 레포 규칙 전체와 커밋·PR 형식
- [`harness/rules/`](harness/rules/) — 레이어·예외·로깅·계약·마이그레이션·테스트 규칙
