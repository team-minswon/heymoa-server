# heymoa-server

HeyMoa의 백엔드. Kotlin 2.3 + Spring Boot 4.1 + JPA/Querydsl입니다.
HeyMoa는 회의를 기록하고 참여하며 대화를 실제 업무로 연결하는 참여형 AI Agent이고,
server는 **유일한 public edge**입니다 — web이 부르고, ai를 부르고, 채팅 SSE를 passthrough합니다.

## 규칙은 `.claude/rules/`에 있습니다

[`harness/rules/`](harness/rules/)를 가리키는 심링크입니다. **Claude Code는 매 세션
자동으로 로드하지만 codex는 안 읽습니다** — codex에서 일한다면 해당하는 것을 직접 여세요.

| rule | 언제 걸리나 |
|---|---|
| [`architecture`](.claude/rules/architecture.md) | Service·Handler·Dao를 만들거나 고칠 때, 엔티티를 건드릴 때 |
| [`exception-handling`](.claude/rules/exception-handling.md) | 예외를 던지거나 오류 응답을 만들 때 |
| [`logging`](.claude/rules/logging.md) | 로그를 남길 때 |
| [`api-contract`](.claude/rules/api-contract.md) | DTO·식별자·REST/WebSocket 계약을 건드릴 때 |
| [`data-migration`](.claude/rules/data-migration.md) | Flyway 마이그레이션을 추가할 때 |
| [`testing`](.claude/rules/testing.md) | 테스트를 쓸 때. 어느 층에 둘지, 무엇으로 쓸지 |
| [`docs-layout`](.claude/rules/docs-layout.md) | 문서를 쓸 때. plan을 어디에 어떤 이름으로 |
| [`issue-tracking`](.claude/rules/issue-tracking.md) | 작업을 시작하고 끝낼 때. Linear 상태와 댓글 |

절차는 [`.claude/skills/`](.claude/skills/)에 있고 부를 때만 읽습니다 — `pr-flow`와
`code-review`입니다. **hook은 없습니다.** 지키는 것은 읽는 쪽에 맡깁니다.

## 명령어

```bash
./gradlew spotlessCheck build     # 커밋 전. ktlint가 build를 게이트한다
./gradlew clean openapi3          # REST 계약 생성(api 모듈) → 루트 build/api-spec/openapi3.yml
npx --yes @asyncapi/cli validate asyncapi.yml   # WebSocket 계약 검증
```

**CI가 2026-09-01에 되살아났습니다**(APP-532). PR과 `dev`·`main` push에서
`spotlessCheck build`가 돕니다 — **단, 2026-09-27부터 저장소 변수 `CI_TESTS=true`일 때만 테스트를 돌고 평소엔 `bootJar`만 합니다**(APP-718). 그래서 **로컬에서 먼저 돌리는 것이 유일한 테스트입니다** — CI는 그물이지
게이트가 아닙니다. asyncapi 검증은 여전히 수동입니다.

`cd.yml`이 `dev`·`main` push에서 이미지를 구워 ECR에 올립니다. 배포는 아직 손입니다.

`clean`을 빼면 삭제된 경로가 계약에 되살아납니다. 이유와 미러 절차는 skill
[`pr-flow`](.claude/skills/pr-flow/SKILL.md)에 있습니다.

## 커밋과 PR

`dev`가 기본이고 작업은 `feature/app-{Linear번호}-{설명}`에서 해서 **PR로 병합**합니다.

**커밋 제목과 PR 제목은 형식이 다릅니다.** 자주 틀리는 자리입니다.

| | 형식 | 예 |
|---|---|---|
| 커밋 | conventional prefix + 한글 요약 | `feat: 회의 종료 서비스와 분석 잡 생성 추가` |
| PR | `[APP-{번호}] 제목` (prefix 없음) | `[APP-201] 에이전트 하네스 구축` |

**`dev` 이력에 남는 것은 PR 제목입니다.** squash 병합은 커밋이 하나뿐인 PR에서만 커밋
메시지를 가져가므로, `gh pr merge --squash --subject "[APP-{번호}] ... (#N)"`으로 넘깁니다.

절차 전체는 skill [`pr-flow`](.claude/skills/pr-flow/SKILL.md)에 있습니다.

## 어디에 무엇이 있나

도메인별로 자르고, 그 안에서 계층을 자릅니다.

```
src/main/kotlin/com/heymoa/<도메인>/
  presentation/api/       Controller
  presentation/api/dto/   요청·응답 DTO
  presentation/ws/        WebSocket Controller · 인터셉터
  presentation/scheduler/ @Scheduled 어댑터
  presentation/consumer/  큐 리스너
  application/            Service(유스케이스 하나) · Handler(공유 조율) · Dao(조회)
  application/dto/        Command · Result · Projection
  domain/                 엔티티 · 도메인 규칙
  infra/                  Config (application 이 읽는 Properties·지표는 shared/infra 나 application)
  infra/persistence/      Repository · Dao 구현
  infra/<외부명>/          외부 연동
```

**`presentation`은 바깥이 우리를 부르는 자리, `infra`는 우리가 바깥을 부르는 자리입니다.**
그래서 시계(`@Scheduled`)와 큐(`@SqsListener`)가 부르는 것도 `presentation`입니다 — Controller와
같은 모양이고, 부르는 것이 사람이냐 시계냐만 다릅니다. 실제 처리는 `application`이 합니다.

`PackageLayoutTest`가 애너테이션으로 이 배치를 지킵니다. 테스트 패키지도 같은 자리를 씁니다.

도메인은 `note` `analysis` `transcription` `auth` `notification` `integration` `agentchat`
`agentcontext` `agentdelegation` `proposal` `workspace` `user` `project`이고, 가로지르는 것은 `common`과 `shared`입니다(`shared`는 여러 도메인이 쓰는 예외·열거형·값 객체·이벤트 타입의 자리 — rule `architecture`).

| 경로 | 무엇 |
|---|---|
| `asyncapi.yml` | WebSocket 계약 **원본**. 루트에 하나 |
| `build-logic/` | 빌드 공통 설정(규약 플러그인). 적용 범위는 플러그인 id(`heymoa.kotlin-conventions` 등)와 각 빌드 파일의 `plugins {}` 로 읽힙니다. 컴파일러 옵션·테스트 환경·포맷은 루트 `build.gradle.kts` 가 아니라 여기서 고칩니다 |
| `gradle/libs.versions.toml` | 버전 카탈로그. 플러그인·Boot 가 관리하지 않는 라이브러리·명시적 BOM 만 둡니다. Boot 관리 라이브러리는 버전 없이 선언합니다 |
| `core/src/main/kotlin/` | 공용 계층 모듈(APP-973). 패키지는 `com.heymoa.…` 그대로이고 realtime 이 쓰는 커널(노트·전사·워크스페이스 멤버십)과 `shared`, workspace·user·outbox·notification·auth·integration 의 `domain`·`application`(APP-951), note·transcription·diarization·proposal 의 `domain`·`application` 중 realtime 소속이 아닌 것(APP-958), analysis·project·agentchat·agentcontext·agentdelegation(APP-963)의 `domain`·`application`이 있습니다. 루트 `src/main/kotlin/` 에는 `Application` 과 설정 클래스(`ClockConfig`·`SchedulingConfig`)만 남습니다(APP-1003) |
| `realtime/src/main/kotlin/` | 실시간 모듈(APP-995·APP-1001). 노트 토픽, 전사 STOMP·스트림 런타임·리스·드레인 스케줄러·Soniox·ECS 클라이언트. 조립 모듈은 `runtimeOnly` 로만 의존합니다 |
| `persistence/src/main/kotlin/` | 영속 모듈(APP-989). 모든 도메인의 `infra/persistence`(Repository·Dao 구현)와 `JpaConfig`·`QuerydslConfig`. `core` 만 의존합니다 |
| `api/src/main/kotlin/` · `infra/src/main/kotlin/` | 외부 어댑터(APP-990)와, `api` 에는 응답 봉투·예외 핸들러·보안 체인·인증 컨트롤러(APP-982), note·proposal·analysis·workspace 컨트롤러와 DTO(APP-1002), 외부 에이전트 위임 컨트롤러와 MCP·OAuth 인가 서버 보안 체인(APP-987). 나머지 컨트롤러·채팅 SSE 펌프·초대 메일 소비자(APP-1003). 한 모듈(api)만 쓰는 ai·Redis 스트림·SQS·SES·pyannote·ffmpeg·JWT·OAuth 인가 저장소와 api 소속 `infra`(실행기·스케줄러 설정)는 `api`, 둘 이상이 쓰는 S3 오디오 저장소는 `infra` 에 있습니다. 영속 구현은 `persistence`, realtime 전용(Soniox·ECS)은 `realtime` 에 있습니다 |
| `build/api-spec/openapi3.yml` | REST 계약 **생성물**. 커밋하지 않습니다 |
| `core/src/test/kotlin/` | core 소속 클래스의 순수 단위 테스트(Spring 컨텍스트 없음). 같은 패키지 경로. 통합·API·인수·영속 통합은 루트 `src/test/` |
| `src/test/kotlin/com/heymoa/support/` | `AbstractIntegrationTest` · `AbstractApiTest` |
| `src/test/kotlin/com/heymoa/support/acceptance/` | `AbstractAcceptanceTest`와 흐름 단계(`*Steps`). 본체는 `src/test/kotlin/com/heymoa/acceptance/` |
| `persistence/src/testFixtures/kotlin/com/heymoa/support/fixture/` | 엔티티 저장 fixture(`Fixtures`). 컨테이너 초기화·데이터 정리(`support/postgres`·`support/valkey`)도 같은 모듈의 testFixtures |
| `src/test/kotlin/com/heymoa/support/mockserver/` | 공유 `MockWebServer` |
| `realtime/src/testFixtures/kotlin/com/heymoa/support/stomp/` | 전사 STOMP 테스트 클라이언트. Soniox 목(`support/soniox`)도 같은 모듈의 testFixtures |
| `api/src/test/kotlin/com/heymoa/support/docs/` | REST 문서화 테스트 지원 코드(`AbstractWebTest`·`AbstractDocsTest`·`OpenApi3Normalizer`)와 `*DocsTest`(APP-965). 슬라이스용 Boot 설정은 `api/src/test/kotlin/com/heymoa/ApiSliceApplication.kt`. 문서 응답 상수(`DocsFixtures`)와 둘 이상 모듈이 읽는 테스트 리소스(`openapi/`·`contracts/`·`fixtures/`)·`application-test.yml`은 `core/src/testFixtures/`. WebSocket 계약 지원 코드(`asyncapi/`)는 조립 모듈 `src/test/…/support/docs/asyncapi/` |

이것들을 어떻게 쓰는지는 rule [`testing`](.claude/rules/testing.md)이 정합니다.

## 읽을 문서

| 무엇을 바꾸나 | 먼저 읽을 것 |
|---|---|
| REST 문서화 테스트·지원 코드 | [`api/src/test/.../support/docs/AGENTS.md`](api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md) |
| WebSocket 계약·DTO | [`realtime/src/test/.../support/docs/asyncapi/AGENTS.md`](realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md) |
| 공용 계약이 어디가 원본인가 | docs repo(`../docs`) `main`의 `INDEX.md` → 현재 단계 폴더의 `interfaces/api-registry.md` |
| 하네스 자체 | [`harness/README.md`](harness/README.md) |

## 코드 리뷰

리뷰 방법은 skill [`code-review`](.claude/skills/code-review/SKILL.md) 하나에 있습니다.
심각도 라벨, 먼저 보는 렌즈, 지적 형식, 그림을 쓸 자리까지 거기서 정합니다.
**리뷰를 시작하기 전에 그 파일을 여세요.**

여기 사본을 두지 않습니다. 예전에 렌즈 표가 양쪽에 있었고 한쪽에만 항목이 추가되어,
codex와 리뷰 subagent가 같은 diff를 다르게 봤습니다.

## 한국어

사람에게 말을 거는 표면은 존댓말입니다. 이슈, PR, 커밋, 리뷰, 코드 주석이 여기 해당합니다.
`docs/` 설명 산문의 문체는 지적 대상이 아닙니다.
