# 테스트 이동 2 — api 모듈 · 계약 생성 집계 — 구현 기록

- 이슈: APP-965 (PRO-57-I36). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I36-tests-api-and-contract.md`, 같은 폴더 위 `docs/architecture.md`·`docs/qa.md`
- 기준: 이동 직전 HEAD `e34b9a60`([APP-955] #404)를 별도 워크트리에서 같은 방법(`clean spotlessCheck build`, `contract.sh build`)으로 빌드해 맞댔다
- 이동은 `git mv` 이고 이동한 파일의 내용 변경은 `AbstractWebTest` 하나뿐이다(아래 표). 단언은 바꾸지 않았다

## 변경

| 대상 | 이전 | 이후 |
|---|---|---|
| `*DocsTest` 39개, 슬라이스 `IT` 2개(`GlobalExceptionHandlerIT`·`InternalTokenAuthenticationFilterIT`) | 루트 `src/test` | `api/src/test/kotlin` (같은 패키지) |
| `support/docs` 지원 코드 전부(`AbstractWebTest`·`AbstractDocsTest`·`OpenApi3Normalizer`와 그 시험 5개·`ExposedEnumContractTest`·`*Documentation`·`WithMockMember` …)와 `AGENTS.md`, `analysis/presentation/api/MeetingReview*Documentation` | 루트 `src/test` | `api/src/test/kotlin` |
| `support/docs/asyncapi/*` | 루트 `src/test` | **그대로** (WebSocket 계약은 이 이슈 밖 — 루트 `asyncapi.yml`과 전사·노트 토픽 DTO를 읽는다) |
| `application-test.yml` | 루트 `src/test/resources` | `core/src/testFixtures/resources` (루트·api 가 같이 쓴다) |
| `support/fixture/MeetingAnalysisResponses`·`TestTsid` | 루트 `src/test` | `core/src/testFixtures` (DocsTest 와 루트 ApiTest 가 함께 쓰고 core 타입만 필요하다) |
| `support/LargeJsonController` | 루트 `src/test` | `api/src/testFixtures` (`AppResponse` 를 써 api 소속. 루트 `GlobalExceptionHandlerApiTest` 가 서버 전체 컨텍스트에서 스캔하고 api 슬라이스도 스캔한다 — 처음에 api 테스트로만 옮겼다가 루트 시험 1건이 깨져 testFixtures 로 올렸다) |
| 슬라이스용 Boot 설정 | `Application`(조립 모듈) | `api/src/test/kotlin/com/heymoa/ApiSliceApplication.kt` — `@SpringBootApplication @ConfigurationPropertiesScan`, `Clock` 빈 |
| 계약 생성 | 루트가 스니펫·`openapi3`·정규화 | `heymoa.contract-conventions` 를 **api** 가 붙인다(`:api:openapi3` → `api/build/api-spec/`). 루트의 `openapi3`(Copy)가 `:api:openapi3`·`:api:normalizeOpenApi3` 뒤에 산출물을 기존 위치 `build/api-spec/openapi3.yml` 로 복사한다 |

### Gradle

- `api/build.gradle.kts`: `heymoa.contract-conventions`·`java-test-fixtures`, 테스트 의존(`webmvc-test`·`security-test`·kotest 단언·mockk·springmockk·restdocs·restdocs-api-spec·yaml·core testFixtures). **새 라이브러리는 없다** — 루트가 이미 같은 것을 선언하던 목록이다. 루트에서 restdocs·yaml 의존을 뗐다(루트 테스트가 안 쓴다)
- `testRuntimeOnly(actuator 스타터)`: `SecurityConfig` 의 actuator 체인이 `EndpointRequest` 를 기동에서 읽는다. 처음 돌렸을 때 306건이 이것으로 실패해 알았다
- `processTestResources`: 루트 `src/main/resources` 의 `application.yml`·`ValidationMessages.properties` 만 api 테스트 리소스로 복사한다. 슬라이스가 서버와 같은 기본값(쿠키·토큰 수명)과 같은 검증 메시지(400 응답 `details`)로 스니펫을 만들어야 계약이 같다. 파일을 두 벌 만들지 않았다
- `heymoa.contract-conventions`: `normalizeOpenApi3` 에 `mustRunAfter(openapi3)`. 루트 복사가 `openapi3`·`normalizeOpenApi3` 를 함께 의존하는데 정규화가 `openapi3` 의 finalizer 라 순서가 보장되지 않았다(첫 시도에서 복사가 정규화 전에 돌아 `NO-SOURCE`)
- `clean`: 루트 `clean` 이 api 의 `clean` 도 부른다(`./gradlew clean openapi3` 는 모든 프로젝트의 `clean` 을 돈다). 스니펫이 `api/build/generated-snippets` 에 있어 `clean` 없이 재생성하면 되살아나는 문제가 그대로 api 로 옮겨 갔고, rule `api-contract` 의 「clean 을 빼지 않는다」는 그대로 유효하다

### `AbstractWebTest` — realtime·infra 를 이름으로 가리킨 항목

| 항목 | 이전 | 이후 |
|---|---|---|
| `excludeFilters` 의 `TranscriptionStompController`(realtime) | 제외 | **제거.** realtime 은 api 클래스패스에 없어 애초에 스캔되지 않는다. `PyannoteWebhookController`(api) 제외는 그대로 |
| `@Import(ClockConfig)`(조립 모듈 `common.infra.clock`) | import | **`ApiSliceApplication.clock()`** 으로 같은 `Clock.systemUTC()` 빈을 올린다 |
| `@MockkBean` 의 서비스·핸들러·`IntegrationProperties`·`DesktopConnectionPort`·`OAuthStateHandler`·`AgentChatTurnRepository`… | core(application·shared) | 그대로 — 전부 core 이거나 api 소속이다 |
| `AgentChatStreamReader`·`DesktopLoginAdmission`·`*ResponseReader`(패키지가 `infra`) | api 소속 | 그대로 — `infra` **모듈**이 아니라 api 모듈 안의 `infra` 패키지다(APP-990) |

`api` 테스트 소스는 `realtime`·`infra`·`persistence` 클래스를 import 하지 않는다 — api 의 `build.gradle.kts` 가 그 모듈을 의존하지 않아 import 하면 `:api:compileTestKotlin` 이 실패한다.

### `internal` 되돌리기 (APP-1000 plan 의 목록)

「이동 전 테스트만 쓰는 것」 일곱 항목은 모두 realtime(`ChunkRouter`·`HandoverSender`·`HandoverReceiver`·`UtteranceWriter`·`NoteTopicMetrics`)과 infra(`S3AudioObjectStore`) 소속이다. **api 소속은 없어** 이 이슈에서 되돌릴 것이 없다(I35·I37 몫). api 의 기존 `internal`(`AgentChatStreamPump.disableProxyBuffering`·`AgentChatTurnEventsController.SSE_TIMEOUT_MS`)은 「열 필요 없음」 목록이라 그대로다.

### 문서·스크립트

- `harness/rules/testing.md`: 슬라이스가 api 모듈에 있다는 것, `ApiSliceApplication`, 슬라이스 목 규칙(api 가 보는 타입만), testFixtures 표에 core·api 항목, 컨텍스트 세는 법에 모듈 경로
- `harness/rules/api-contract.md`·`docs-layout.md`·`architecture.md`·`AGENTS.md`: 계약 생성 위치(`:api:openapi3` → 루트 복사)와 `AGENTS.md` 경로 표·링크
- `api/src/test/…/support/docs/AGENTS.md`: 슬라이스 설정, 계약 생성 흐름, 경로 깊이 보정. `asyncapi/AGENTS.md` 의 상위 링크 갱신
- `docs/issues/APP-944-…/test-results.sh`: 기본 입력을 루트 `build/test-results/test` + `*/build/test-results/test` 로 넓혔다(테스트가 모듈로 흩어진다). 폴더를 인자로 주면 그 폴더만 읽는다. APP-960·968 이 병렬로 같은 확장을 하므로 먼저 병합된 쪽을 채택한다

## 증거

모두 `e34b9a60` 별도 워크트리(기준)와 이 브랜치에서 `clean spotlessCheck build` 뒤 같은 방법으로 뽑았다.

| 기준 | 기준선 | 이 브랜치 |
|---|---|---|
| 전체 build | 통과 (4m 24s) | 통과 (4m 14s) |
| 계약 해시(`contract.sh build` ↔ `compare`) | openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` | 같음 (`계약 산출물: 차이 없음`), `cmp` 로 `openapi3.yml` 바이트 동일 |
| 테스트 목록(`test-results.sh gen`, 루트 + api 모듈 XML) | 3024건, 실패 0 | 3024건, 실패 0, `diff` 0줄 (이름 변경·감소 0). 루트 2704 + api 320 |
| 컨텍스트 기동 수(`Started … in … seconds`) | 4 (`AgentChatAcceptanceTest`·`AgentChatControllerDocsTest`·`MeetingAnalysisAcceptanceTest`·`OutboxCommitKickIT`) | 4, 같은 클래스. 슬라이스 한 벌은 api 의 `AgentChatControllerDocsTest` |
| 컨테이너 | postgres 1·valkey 1·ministack 1·ryuk 1 (XML 의 `Creating container for image`) | 같은 네 줄 각 1. api 테스트 XML 에는 컨테이너 줄이 0건 — DocsTest 는 DB 를 안 쓴다 |
| 리스너 목록(`listeners.sh gen`) | 66줄 | 66줄, `diff` 0 |
| 컨텍스트 인벤토리 | 1473줄 | `cmp` 동일 (루트 `ContextInventoryIT` 산출물) |
| kover 클래스 수 | 1750 | 1750 |
| `docker build -f deploy/app/Dockerfile .` | — | 통과. 실행 jar `BOOT-INF/lib` 는 `core·persistence·infra·api·realtime.jar` 다섯뿐(testFixtures jar 없음) |
| 문서화 테스트 하나 삭제 후 `clean openapi3` | — | `UserControllerDocsTest` 를 치우면 경로 89 → 88, `/v1/users/me` 가 산출물에서 사라진다. 되돌린 뒤 해시 일치 |

저장소의 `baseline/test-results.txt`·`listeners.txt` 는 APP-944 시점(2924건·63줄)이라 그 뒤 병합분 때문에 이미 이 브랜치 이전부터 다르다. 그래서 위 대조는 **이동 직전 HEAD** 와 했다(APP-955 와 같은 방법).

## 판단

- 슬라이스 설정을 `com.heymoa` 패키지에 둔 이유: `@WebMvcTest` 는 테스트 패키지에서 위로 올라가며 `@SpringBootConfiguration` 을 찾고, 그 클래스의 패키지부터 컴포넌트 스캔한다. 하위 패키지에 두면 컨트롤러를 못 찾는다
- `@ConfigurationPropertiesScan` 을 유지한 이유: 이전 슬라이스는 `Application` 의 그 애너테이션을 받고 있었다. `IntegrationProperties` 를 목으로 가린 것도 그 스캔 때문이다
- `ClockConfig` 를 api 로 옮기지 않았다: 스케줄러 풀과 함께 두 모듈이 공유하는 빈이라 조립 모듈에 둔다는 APP-1003 의 결정을 지켰다

## 설계와 달라진 것

- `LargeJsonController`·`MeetingAnalysisResponses`·`TestTsid`·`application-test.yml` 을 testFixtures 로 올렸다(이슈에 없음). 이동한 DocsTest 와 남은 루트 시험이 함께 쓰기 때문이다
- 루트에 `openapi3` Copy 태스크를 직접 등록했다. 「한 집계 태스크」를 별도 규약 플러그인으로 만들지 않았다 — 집계 지점이 루트 하나이고 코드가 7줄이다

## 남은 위험과 충돌 가능 파일

- 충돌 가능: `build.gradle.kts`(루트 의존 블록·계약 절), `api/build.gradle.kts`, `core/build.gradle.kts`, `harness/rules/testing.md`(testFixtures 표), `AGENTS.md` 경로 표, `docs/issues/APP-944-…/test-results.sh`(APP-960·968 도 수정)
- 병렬 이슈(I35·I37)가 `application-test.yml` 에 설정을 더하면 이동(rename)과 겹친다 — 파일이 `core/src/testFixtures/resources/` 로 갔다
- api 모듈 테스트가 읽는 `application.yml` 은 빌드 시점 복사본이다. 루트 `src/main/resources/application.yml` 을 다른 모듈로 옮기는 이슈가 생기면 `api/build.gradle.kts` 의 `processTestResources` 경로를 같이 고쳐야 한다
- `:api:test` 는 단독으로 돌지만 `openapi3` 는 `check`(= 테스트·kover 검증) 뒤에 돈다. 기존 루트 `openapi3` 와 같은 성질이다
