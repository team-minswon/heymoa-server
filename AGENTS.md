# heymoa-server

HeyMoa의 백엔드. Kotlin 2.3 + Java 25 + Spring Boot 4.1 + JPA/Querydsl이고, Gradle 멀티 모듈(`core` `persistence` `infra` `api` `realtime` + 루트 조립)입니다.
HeyMoa는 회의를 기록하고 참여하며 대화를 실제 업무로 연결하는 참여형 AI Agent이고,
server는 **유일한 public edge**입니다 — web이 부르고, ai를 부르고, 채팅 SSE를 passthrough합니다.

## 규칙은 `.claude/rules/`에 있습니다

[`harness/rules/`](harness/rules/)를 가리키는 심링크입니다. **Claude Code는 매 세션
자동으로 로드하지만 codex는 안 읽습니다** — codex에서 일한다면 해당하는 것을 직접 여세요.

| rule | 언제 걸리나 |
|---|---|
| [`modules`](.claude/rules/modules.md) | 새 코드를 어느 모듈·폴더에 둘지, 무엇을 import 할 수 있는지, 모듈별 빌드 |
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
./gradlew :core:build :persistence:build :infra:build :api:build :realtime:build   # 하위 모듈 단독 빌드(서로 안 보인다)
./gradlew clean openapi3          # REST 계약 생성(api 모듈) → 루트 build/api-spec/openapi3.yml
npx --yes @asyncapi/cli validate asyncapi.yml   # WebSocket 계약 검증
```

CI는 PR과 `dev`·`main` push에서 `spotlessCheck`를 돌고, **테스트는 저장소 변수 `CI_TESTS=true`일 때만 돕니다**(평소엔 `bootJar`, 정본은 `.github/workflows/ci.yml`). 그래서 **로컬에서 먼저 돌리는 것이 유일한 테스트입니다** — CI는 그물이지
게이트가 아닙니다. asyncapi 검증은 수동입니다.

`ci.yml`의 `image` 잡이 `dev`·`main` push에서 x86_64 이미지를 구워 `ghcr.io/team-minswon/heymoa-server`에 올립니다. 배포는 홈서버에서 사람이 `deploy-server.sh`로 합니다.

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

모듈로 자르고, 그 안에서 도메인으로, 그 안에서 계층으로 자릅니다. 패키지는 모듈과 무관하게
`com.heymoa.<도메인>.<계층>`입니다. **어느 모듈에 무엇을 두는지는 rule [`modules`](.claude/rules/modules.md)가 정합니다.**

```
<모듈>/src/main/kotlin/com/heymoa/<도메인>/
  presentation/api/       Controller (api)
  presentation/api/dto/   요청·응답 DTO (api)
  presentation/ws/        WebSocket Controller · 인터셉터 (realtime)
  presentation/scheduler/ @Scheduled 어댑터 (api · realtime)
  presentation/consumer/  큐 리스너 (api)
  application/            Service(유스케이스 하나) · Handler(공유 조율) · Dao(조회) · 포트 (core)
  application/dto/        Command · Result · Projection
  domain/                 도메인 모델 · 도메인 규칙 (core, JPA를 모른다)
  infra/                  Config (application 이 읽는 Properties·지표는 shared/infra 나 application)
  infra/persistence/      엔티티 · Repository · Dao 구현 (persistence)
  infra/<외부명>/          외부 연동 (쓰는 모듈 · 둘 이상이면 infra)
```

**`presentation`은 바깥이 우리를 부르는 자리, `infra`는 우리가 바깥을 부르는 자리입니다.**
그래서 시계(`@Scheduled`)와 큐(`@SqsListener`)가 부르는 것도 `presentation`입니다 — Controller와
같은 모양이고, 부르는 것이 사람이냐 시계냐만 다릅니다. 실제 처리는 `application`이 합니다.

`PackageLayoutTest`가 애너테이션으로 이 배치를 지킵니다. 테스트 패키지도 같은 자리를 씁니다.

도메인은 `note` `analysis` `transcription` `diarization` `outbox` `auth` `notification` `integration` `feedback` `onboardingmail` `billing` `agentchat`
`agentcontext` `agentdelegation` `proposal` `workspace` `user` `project` `eventstream`(사용자 단위 이벤트 스트림)이고, 가로지르는 것은 `common`과 `shared`입니다(`shared`는 여러 도메인이 쓰는 예외·열거형·값 객체·이벤트 타입의 자리 — rule `architecture`).

### 도메인은 어느 모듈에 있나

도메인 하나는 모듈 여럿에 같은 패키지(`com.heymoa.<도메인>`)로 걸칩니다. 도메인 이름으로 찾을 때 이 표에서 모듈을 고르고, 그 안에서 계층 폴더를 봅니다.
`core`=`domain`·`application` · `persistence`=`infra/persistence` · `api`=`presentation`·외부 어댑터 · `realtime`=전사·노트 토픽.

| 도메인 | core | persistence | api | realtime | infra |
|---|:-:|:-:|:-:|:-:|:-:|
| `note` `transcription` | ● | ● | ● | ● | `transcription` 만 |
| `agentchat` `agentcontext` `agentdelegation` `analysis` `auth` `billing` `diarization` `feedback` `integration` `notification` `onboardingmail` `outbox` `project` `proposal` `user` `workspace` | ● | ● | ● | | |
| `eventstream` | ● | | ● | | ● |
| `shared` | ● | | ● | | ● |
| `common`(해체 대상, 새 코드 금지) | ● | ● | ● | | 루트 `src/` 에 `infra` |

개수는 적지 않습니다. 낡습니다. 다시 뽑을 때는 `for m in core persistence api realtime infra; do ls $m/src/main/kotlin/com/heymoa; done | sort | uniq -c`.
`.worktrees/`는 소스 전체의 사본이라 검색·인덱싱에서 제외합니다(`rg`는 `.gitignore`를 따르니 그대로 두면 됩니다).
현재 구현만 찾을 때는 `rg <패턴> core persistence api realtime infra src` 처럼 소스 폴더로 제한합니다. `docs/`에는 과거 계획·기준선이 있어 클래스 이름이 옛 모양으로 걸립니다.

### 진입점을 찾는 명령

개수·목록은 낡으니 적지 않고 명령으로 뽑습니다(`<소스>` = `core persistence api realtime infra src/main`).

| 무엇 | 명령 |
|---|---|
| REST·SSE 컨트롤러(`api`) | `rg -l '@RestController' <소스> --glob '!**/src/test/**'` |
| WebSocket STOMP(`realtime`) | `rg -l '@MessageMapping\|@SubscribeMapping' <소스>` |
| 큐 소비자 | `rg -l '@SqsListener' <소스>` |
| 스케줄러 | `rg -l '@Scheduled' <소스>` |
| MCP·에이전트 OAuth | `api/src/main/kotlin/com/heymoa/agentdelegation/presentation/{mcp,oauth}/` |
| 보안 체인(0 actuator·1 `/internal/**`·2 `/mcp`·3 에이전트 OAuth·4 any) | `rg -l 'SecurityFilterChain' api` |
| 큰 파일 | `find core persistence api realtime infra -path '*/src/main/*' -name '*.kt' \| xargs wc -l \| sort -rn \| head` |

| 경로 | 무엇 |
|---|---|
| `settings.gradle.kts` | 모듈 선언(`include`). 의존 방향은 각 모듈의 `build.gradle.kts` |
| `src/main/kotlin/` · `src/main/resources/` | 루트 조립 모듈. `Application`·설정 클래스(`ClockConfig`·`SchedulingConfig`)와 `application.yml` |
| `build-logic/` | 빌드 공통 설정(규약 플러그인). 컴파일러 옵션·테스트 환경·포맷은 루트 `build.gradle.kts` 가 아니라 여기서 고칩니다 |
| `gradle/libs.versions.toml` | 버전 카탈로그. 플러그인·Boot 가 관리하지 않는 라이브러리·명시적 BOM 만 둡니다. Boot 관리 라이브러리는 버전 없이 선언합니다 |
| `core/` · `persistence/` · `infra/` · `api/` · `realtime/` | 하위 모듈. 각각 `src/main/kotlin/`(필요하면 `src/test/`·`src/testFixtures/`). 마이그레이션은 `persistence/src/main/resources/db/migration/`, 메일 템플릿은 `api/src/main/resources/templates/email/` |
| `asyncapi.yml` | WebSocket 계약 **원본**. 루트에 하나 |
| `build/api-spec/openapi3.yml` | REST 계약 **생성물**. 커밋하지 않습니다 |
| `src/test/kotlin/com/heymoa/support/` | 서버 전체 컨텍스트 기반 클래스(`AbstractIntegrationTest` · `AbstractApiTest`)와 경계 규칙 테스트 |
| `src/test/kotlin/com/heymoa/support/acceptance/` | `AbstractAcceptanceTest`와 흐름 단계(`*Steps`). 본체는 `src/test/kotlin/com/heymoa/acceptance/` |
| `src/test/kotlin/com/heymoa/support/mockserver/` | 공유 `MockWebServer` |
| `src/test/resources/boundary/` | 경계 규칙 테스트의 허용 목록·분류표(줄이기만 합니다) |
| `persistence/src/testFixtures/kotlin/com/heymoa/support/fixture/` | 엔티티 저장 fixture(`Fixtures`). 컨테이너 초기화·데이터 정리(`support/postgres`·`support/valkey`)도 같은 모듈 |
| `realtime/src/testFixtures/kotlin/com/heymoa/support/stomp/` | 전사 STOMP 테스트 클라이언트. Soniox 목(`support/soniox`)도 같은 모듈 |
| `api/src/test/kotlin/com/heymoa/support/docs/` | REST 문서화 테스트 **지원 코드**(`AbstractWebTest`·`AbstractDocsTest` 등). 실제 `*DocsTest` 는 도메인별 `api/src/test/kotlin/com/heymoa/<도메인>/presentation/api/` 에 있습니다. 문서 응답 상수(`DocsFixtures`)·공유 테스트 리소스·`application-test.yml` 은 `core/src/testFixtures/` |
| `realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/` | WebSocket 계약 시험 지원 코드 |

**모듈 구조나 의존 방향이 바뀌면 루트 [`README.md`](README.md)의 mermaid 그림과 모듈 표도 같은 PR에서 고칩니다.**
모듈을 더하거나 빼거나, 의존을 바꾸거나, 외부 연동(DB·큐·외부 API)을 새로 붙이는 변경이 해당합니다. 코드가 원본이라
그림은 말없이 낡습니다.

이것들을 어떻게 쓰는지는 rule [`testing`](.claude/rules/testing.md)이 정합니다.

## 읽을 문서

| 무엇을 바꾸나 | 먼저 읽을 것 |
|---|---|
| REST 문서화 테스트·지원 코드 | [`api/src/test/.../support/docs/AGENTS.md`](api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md) |
| WebSocket 계약·DTO | [`realtime/src/test/.../support/docs/asyncapi/AGENTS.md`](realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md) |
| 공용 계약이 어디가 원본인가 | docs repo(`../docs`) `main`의 `contracts/README.md` (`INDEX.md`는 두지 않습니다) |
| 하네스 자체 | [`harness/README.md`](harness/README.md) |

## 코드 리뷰

리뷰 방법은 skill [`code-review`](.claude/skills/code-review/SKILL.md) 하나에 있습니다.
심각도 라벨, 먼저 보는 렌즈, 지적 형식, 그림을 쓸 자리까지 거기서 정합니다.
**리뷰를 시작하기 전에 그 파일을 여세요.**

여기 사본을 두지 않습니다. 렌즈 표가 두 곳에 있으면 한쪽만 고쳐져
codex와 리뷰 subagent가 같은 diff를 다르게 봅니다.

## 한국어

사람에게 말을 거는 표면은 존댓말입니다. 이슈, PR, 커밋, 리뷰, 코드 주석이 여기 해당합니다.
`docs/` 설명 산문의 문체는 지적 대상이 아닙니다.

## 주석

주석은 기본으로 쓰지 않습니다. 아래 넷만 남기고, 애매하면 지웁니다.

1. 라이선스 머리말
2. 우리가 못 바꾸는 바깥(업체 API·Postgres·Spring·Hibernate·JDK·S3)이 강제한 뜻밖의 동작 — 그 동작을 실제 코드 경로에서 확인했을 때만, 한두 줄과 공개 링크
3. 공개 계약을 정의하는 문서 주석 — 포트 인터페이스와 REST DTO 에서 타입·이름으로 못 싣는 뜻(예: null 의 의미)
4. 코드로 표현할 수 없는 제약을 설명하는 **공개** 링크. `APP-`·`PRO-` 번호는 밖에서 못 열어 해당하지 않습니다(이력은 커밋·PR 에 남습니다)

우리 코드가 뜻밖이면 주석이 아니라 코드를 고칩니다 — 이름을 바꾸거나, 함수로 뽑거나, 타입으로 막습니다. 「반드시 X 먼저」 같은 제약은
구조 > 타입 > 실패 문구가 고칠 곳을 알려 주는 검사 > 테스트 > `harness/rules` 순으로 가장 높은 데 올립니다. `CommentBudgetTest` 가 main 의 주석을 파일마다 `boundary/comment-budget.txt` 와 같게 지키고, 이슈 번호 주석은 0줄로 막습니다.
