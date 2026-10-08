# heymoa-server

HeyMoa의 백엔드입니다. Kotlin + Spring Boot + JPA/Querydsl이고, 유일한 public edge로서 web이 부르고, ai를 부르고, 채팅 SSE를 passthrough합니다.

Gradle 멀티 모듈이지만 **배포 단위는 jar 하나**입니다. 모듈은 컴파일 단계에서 경계를 지키려고 나눈 것이고, 실행할 때는 루트(조립) 모듈이 전부 모아 한 프로세스로 띄웁니다.

## 모듈 의존 그래프

```mermaid
flowchart TD
  subgraph boot["조립 (루트) — 실행 jar 하나"]
    app["Application<br/>application.yml · 공용 설정<br/>(시계 · 스케줄링)"]
  end

  subgraph driving["바깥이 우리를 부르는 쪽 (presentation)"]
    api["api<br/>REST · SSE · MCP · OAuth<br/>큐 소비자 · 스케줄러"]
    realtime["realtime<br/>STOMP · 노트 토픽<br/>전사 스트림 런타임"]
  end

  subgraph center["도메인 중심"]
    core["core<br/>도메인 모델 · 유스케이스 · 포트<br/>이벤트 · shared"]
  end

  subgraph driven["우리가 바깥을 부르는 쪽 (infra)"]
    persistence["persistence<br/>엔티티 · Repository/Dao 구현<br/>Querydsl · Flyway"]
    infra["infra<br/>S3 오디오 저장소<br/>(둘 이상이 쓰는 외부 어댑터)"]
  end

  api --> core
  realtime --> core
  persistence --> core
  infra --> core

  app --> core
  app --> persistence
  app --> infra
  app -. "runtimeOnly" .-> api
  app -. "runtimeOnly" .-> realtime
```

실선은 컴파일 의존이고, 점선은 실행할 때만 합쳐지는 의존입니다. 화살표는 항상 `core`를 향합니다.

- **`api`와 `realtime`은 서로를 모릅니다.** 공유할 것이 생기면 `core`로 내립니다. 어긴 import는 컴파일 오류입니다.
- **`persistence`·`infra`도 서로, 그리고 `api`·`realtime`을 모릅니다.** 구현은 조립 모듈만 모아 연결합니다.
- 조립 모듈의 main 소스는 `api`·`realtime`을 import할 수 없습니다(`runtimeOnly`).

## 런타임 연결

```mermaid
flowchart LR
  web["heymoa-web"]
  ai["heymoa-ai"]
  soniox["Soniox<br/>(실시간 STT)"]
  pyannote["pyannote<br/>(화자 분리)"]

  subgraph jar["heymoa-server (jar 하나)"]
    api["api"]
    realtime["realtime"]
  end

  db[("PostgreSQL")]
  valkey[("Valkey")]
  s3[("S3")]
  sqs["SQS"]

  web -- "REST · SSE" --> api
  web -- "STOMP /ws/transcriptions" --> realtime
  api -- "분석 · 채팅 요청" --> ai
  ai -- "콜백 /internal/**" --> api
  api --> pyannote
  api --> sqs
  realtime -- "오디오 스트림" --> soniox
  realtime --> s3
  api --> db
  realtime --> db
  api --> valkey
  realtime -- "노트 토픽 pub/sub" --> valkey
```

## 모듈 설명

| 모듈 | 들어가는 것 | 의존 |
|---|---|---|
| `core` | 도메인 모델(JPA를 모름), 유스케이스(Service)·Handler·Dao 인터페이스·포트, 이벤트와 동기 리스너, `shared` | 없음 |
| `persistence` | 엔티티와 매핑, Repository·Dao 구현, Querydsl, **Flyway 마이그레이션** | `core` |
| `infra` | 둘 이상의 모듈이 쓰는 외부 어댑터(S3 오디오 저장소) | `core` |
| `api` | REST·SSE·MCP·OAuth 컨트롤러와 DTO, 보안 체인, 예외 핸들러, 큐 소비자, 시계 스케줄러, api만 쓰는 외부 어댑터 | `core` |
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

## 더 읽을 것

- [`AGENTS.md`](AGENTS.md) — 레포 규칙 전체와 커밋·PR 형식
- [`harness/rules/`](harness/rules/) — 레이어·예외·로깅·계약·마이그레이션·테스트 규칙
