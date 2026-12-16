# heymoa-server

[HeyMoa](https://heymoa.app)의 백엔드 서버입니다. 웹·데스크톱 앱과 외부 AI 에이전트의 요청을 받고, 회의 실시간 전사·노트·결제를 맡습니다. 회의 분석은 AI 서버(heymoa-ai)가 합니다.

## 기술 스택

| 구분 | 기술 |
|---|---|
| 서버 | Kotlin, Java 25, Spring Boot 4, Spring Data JPA, Querydsl, Flyway |
| 통신 | REST, SSE, STOMP(WebSocket), MCP |
| 테스트 | Kotest, MockK, REST Assured, Spring REST Docs |
| 인프라 | PostgreSQL, Valkey, AWS(S3, SQS, SES), Docker |

## 모듈 구조

Gradle 멀티 모듈이지만 배포 단위는 jar 하나입니다. 모듈은 컴파일 단계에서 경계를 지키려고 나눴습니다.

```mermaid
---
config:
  flowchart:
    nodeSpacing: 24
    rankSpacing: 48
---
flowchart TB
    accTitle: heymoa-server 모듈 의존
    accDescr: 조립 모듈이 네 모듈을 모아 jar 하나로 띄운다. api, realtime, persistence, infra는 모두 core에만 의존하고 서로를 모른다. api와 realtime은 실행할 때만 합쳐진다.
    app["<b>조립 모듈 (루트)</b><br/>Application · 설정<br/>실행 jar 하나"]
    subgraph adapters["서로를 모르는 네 모듈"]
        direction LR
        api["<b>api</b><br/>REST · SSE · MCP<br/>큐 소비 · 스케줄러"]
        realtime["<b>realtime</b><br/>STOMP · 노트 토픽<br/>STT 스트림"]
        persistence["<b>persistence</b><br/>엔티티 · 조회<br/>Flyway 마이그레이션"]
        infra["<b>infra</b><br/>공용 외부 연동<br/>S3 · PostHog · Valkey"]
    end
    core["<b>core</b><br/>도메인 · 유스케이스<br/>포트 · 이벤트"]

    app -. runtimeOnly .-> api & realtime
    app --> persistence & infra
    api & realtime & persistence & infra --> core

    style adapters fill:none,stroke:#94a3b8,stroke-dasharray:4 2
    classDef boot fill:#ffedd5,color:#7c2d12,stroke:#ea580c,stroke-width:1.5px
    classDef module fill:#dbeafe,color:#1e3a8a,stroke:#3b82f6,stroke-width:1.5px
    classDef center fill:#dcfce7,color:#14532d,stroke:#16a34a,stroke-width:1.5px
    class app boot
    class api,realtime,persistence,infra module
    class core center
```

네 모듈은 `core`만 의존하고 서로를 모릅니다. 점선(`runtimeOnly`)은 실행할 때만 합쳐진다는 뜻입니다. 새 코드를 어디에 둘지는 [`modules` 규칙](harness/rules/modules.md)이 정합니다.

## 런타임 연결

```mermaid
---
config:
  flowchart:
    nodeSpacing: 20
    rankSpacing: 56
    wrappingWidth: 400
---
flowchart TB
    accTitle: heymoa-server 런타임 연결
    accDescr: 웹과 데스크톱 앱은 api에 REST·SSE로, realtime에 STOMP로 붙고, 외부 AI 에이전트는 api에 MCP로 붙는다. api는 AI 서버와 HTTP로 요청과 콜백을 주고받고, SQS에 작업을 발행해 AI 서버와 자신이 소비한다. api는 pyannote, 나이스페이, SES를 부르고 realtime은 Soniox로 음성을 보낸다. 서버는 PostgreSQL, Valkey, S3, PostHog를 함께 쓴다.
    web["heymoa-web (웹 · 데스크톱 앱)"]
    agent["외부 AI 에이전트"]

    subgraph server["heymoa-server · jar 하나"]
        direction LR
        api["api"]
        realtime["realtime"]
    end

    ai["heymoa-ai (AI 서버)"]
    sqs@{ shape: h-cyl, label: "SQS (작업 큐)" }
    pyannote["pyannote (화자 분리)"]
    pg["나이스페이 (결제)"]
    ses["SES (메일)"]
    soniox["Soniox (STT)"]
    db[("PostgreSQL")]
    valkey[("Valkey")]
    s3[("S3")]
    posthog["PostHog (제품 분석)"]

    web -->|"REST · SSE"| api
    web -->|STOMP| realtime
    agent -->|MCP| api
    api <-->|"HTTP 요청 · 콜백"| ai
    api <-->|"발행 · 소비"| sqs
    sqs -->|소비| ai
    api --> pyannote & pg & ses
    ses -.->|발송 결과| sqs
    realtime -->|음성 스트림| soniox
    server --> db & valkey & s3 & posthog

    style server fill:none,stroke:#94a3b8
    classDef client fill:#ffedd5,color:#7c2d12,stroke:#ea580c,stroke-width:1.5px
    classDef service fill:#dcfce7,color:#14532d,stroke:#16a34a,stroke-width:1.5px
    classDef store fill:#dbeafe,color:#1e3a8a,stroke:#3b82f6,stroke-width:1.5px
    classDef external fill:#f3e8ff,color:#581c87,stroke:#9333ea,stroke-width:1.5px,stroke-dasharray:4 2
    class web,agent client
    class api,realtime,ai service
    class db,valkey,s3,sqs store
    class soniox,pyannote,pg,ses,posthog external
```

## 명령어

```bash
./gradlew spotlessCheck build   # 포맷 검사 + 빌드 + 테스트
./gradlew clean openapi3        # REST 계약 생성 → build/api-spec/openapi3.yml
```

WebSocket 계약은 [`asyncapi.yml`](asyncapi.yml)에 있습니다.

## 더 읽을 것

- [`AGENTS.md`](AGENTS.md) — 레포 규칙과 커밋·PR 형식
- [`harness/rules/`](harness/rules/) — 계층·예외·로깅·계약·테스트 규칙
