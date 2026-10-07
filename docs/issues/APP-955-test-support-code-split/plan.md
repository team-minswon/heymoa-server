# 테스트 지원 코드 분리 — 모듈별 testFixtures — 구현 기록

- 이슈: APP-955 (PRO-57-I34). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I34-test-support-fixtures.md`, 같은 폴더 위 `docs/architecture.md`·`docs/qa.md`
- 기준: 이동 직전 HEAD `450b100e`([APP-1003] #403)를 별도 워크트리에서 같은 방법으로 빌드해 맞댔다(아래 증거)
- 테스트 이동은 하지 않았다(I35~I37). Spring 컨텍스트 구성(`@Import`·초기화 순서·확장 목록)은 그대로다

## 변경

| 지원 코드 | 이전 | 이후 |
|---|---|---|
| `support/docs/DocsFixtures` | 루트 `src/test` | `core/src/testFixtures/kotlin` |
| 테스트 리소스 `openapi/proposal-schemas.yml` · `contracts/` · `fixtures/` | 루트 `src/test/resources` | `core/src/testFixtures/resources` |
| `support/fixture/Fixtures` | 루트 `src/test` | `persistence/src/testFixtures/kotlin` |
| `support/postgres/{PostgresContainerInitializer,PostgresDataCleaner,PostgresDataCleanupExtension}` · `support/valkey/*` | 루트 `src/test` | `persistence/src/testFixtures/kotlin` |
| `support/stomp/TranscriptionSocket` · `support/soniox/*` | 루트 `src/test` | `realtime/src/testFixtures/kotlin` |

- `git mv` 라 rename 이 남고 내용 변경은 0줄이다. **패키지 이름을 그대로 두었다**(`com.heymoa.support.…`) — import 변경이 0건이고, `@Component`(`PostgresDataCleaner`·`TranscriptionSocketClient`)가 같은 컴포넌트 스캔 범위(`com.heymoa`)에 그대로 걸린다. 한 패키지가 jar 둘에 걸치는 것(`support.postgres` 의 `TranscriptAnalysisPublishDrainExtension` 은 루트 test)은 클래스패스에서 문제없다
- 루트 `src/test` 에 남은 것: 서버 전체 컨텍스트 기반 클래스 넷(`AbstractIntegrationTest`·`AbstractApiTest`·`AbstractAcceptanceTest`·`AbstractWebTest`), api 설정을 import 하는 드레인 확장(`TranscriptAnalysisPublishDrainExtension`·`AnalysisDispatchDrainExtension`), 그 밖의 지원(`mockserver`·`log`·`metrics`·`outbox`·`sqs`·`sse`·`mcp`·`oauth`·`ws`·`fixture` 의 응답 빌더 등). 이슈가 이름 붙이지 않았고 모듈 클래스(api·infra)를 import 하거나 아직 쓰는 모듈이 하나라서 옮기지 않았다 — 테스트 이동 이슈가 필요할 때 옮긴다
- Gradle: `core`·`persistence`·`realtime` 에 `java-test-fixtures` 를 붙이고(규약 플러그인에 올리지 않았다 — 세 모듈이 한 줄씩 붙이면 되고, 붙일 모듈이 정해져 있다) testFixtures 의존은 모듈 build 파일에 둔다. 새 라이브러리는 없다(전부 루트가 이미 선언한 것). 루트는 `testImplementation(testFixtures(project(":…")))` 셋만 더한다
- `AsyncApiMessageCoverageTest`: `RepoLayout.current.file("src/test/resources/openapi/proposal-schemas.yml")` 를 `getResourceAsStream("/openapi/proposal-schemas.yml")`(`ProposalSchemaNormalizer` 와 같은 방식)로 바꿨다. 리소스가 core testFixtures 로 갔기 때문이다
- kover: `heymoa.kotlin-conventions` 의 제외 필터에 `com.heymoa.support.**` 를 더했다. testFixtures 클래스(27개)가 집계에 섞여 1750 → 1777 이 됐기 때문이다. 기준선 리포트에 이 패키지는 없었다
- 문서: `harness/rules/testing.md` 에 「지원 코드는 모듈별 testFixtures에 둡니다」 절을 더하고 `support/stomp`·`support/fixture/Fixtures.kt` 위치를 고쳤다. `AGENTS.md` 의 경로 표 세 줄을 고쳤다

## 증거

모두 `450b100e` 워크트리(기준)와 이 브랜치에서 `./gradlew clean spotlessCheck build` 뒤 같은 방법으로 뽑았다.

| 기준 | 기준선 | 이 브랜치 |
|---|---|---|
| 전체 build | 통과 (3m 40s) | 통과 (3m 37s) |
| 테스트 목록(`test-results.sh gen`, 클래스·이름·결과) | 3024건, 실패 0 | 3024건, 실패 0, `diff` 0줄(이름 변경 0건) |
| 컨텍스트 기동 수(`build/test-results/test/*.xml` 의 `Started … in … seconds` 줄) | 4 | 4 (같은 클래스: `AgentChatAcceptanceTest`·`AgentChatControllerDocsTest`·`MeetingAnalysisAcceptanceTest`·`OutboxCommitKickIT`) |
| 테스트 XML 파일 수 | 441 | 441 |
| 계약 해시(`contract.sh`) | openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` | 같음 (`계약 산출물: 차이 없음`) |
| 리스너 목록(`listeners.sh gen`) | 66줄 | 66줄, `diff` 0 |
| 컨텍스트 인벤토리(`inventory.sh gen`) | 1473줄 | 1473줄, `diff` 0 |
| kover 클래스 수(`koverXmlReport`) | 1750 | 1750, 클래스 이름 목록 `diff` 0 (필터 추가 전 1777) |
| `docker build -f deploy/app/Dockerfile .` | — | 통과. 실행 jar 의 `BOOT-INF/lib` 에 testFixtures jar 없음(`core·persistence·infra·api·realtime.jar` 다섯만) |

### 컨테이너가 한 번만 뜨는가

센 방법 둘이 같은 값을 냈다.

1. 빌드 내내 `docker events --filter event=create --filter type=container --format '{{.Actor.Attributes.image}}'` 를 떠 두고 센다: `postgres:18.4` 1, `valkey/valkey:9.1` 1, `ministackorg/ministack:1.5.11` 1, `testcontainers/ryuk:0.14.0` 1
2. `grep -ho "Creating container for image: [^ <]*" build/test-results/test/*.xml | sort | uniq -c`: 위와 같은 네 줄, 각 1

조립 모듈 테스트 JVM 하나만 DB 를 쓰고 `PostgresContainerInitializer`·`ValkeyContainerInitializer` 의 동반 객체 구조(클래스 로드 때 `start()`)를 건드리지 않았다. 기준선 빌드도 같은 네 줄 각 1회다. 테스트가 모듈로 흩어지는 I35 이후에는 모듈마다 테스트 JVM 이 따로 뜨므로 그때 다시 센다.

## 판단

- 패키지를 바꾸지 않은 이유: 위 첫 항목. 바꾸면 수십 개 테스트의 import 가 같이 바뀌고 컴포넌트 스캔·`@Import` 키가 달라질 위험만 는다
- `Fixtures` 는 core 의 엔티티와 persistence 의 `*JpaRepository` 만 import 한다(import 56개 중 core 44, persistence 12 — 스크립트로 소속을 찾았다). 그래서 persistence testFixtures 가 `core` 만 더 의존한다
- 컨테이너 초기화는 모듈 클래스를 하나도 import 하지 않아 persistence 에 둔다. `ValkeyDataCleanupExtension` 만 `spring-data-redis` 가 필요해 persistence testFixtures 에 `starter-data-redis` 를 더했다(main 의존은 그대로)
- `TranscriptAnalysisPublishDrainExtension`(proposal 서비스·`TranscriptAnalysisPublishProperties`(api))과 `AnalysisDispatchDrainExtension` 은 api 설정을 import 해 조립 모듈 테스트에 남겼다

## 설계와 달라진 것

- kover 제외 필터를 건드렸다(이슈에 없음). 안 하면 리포트에 지원 코드가 섞인다
- `fixture/` 패키지의 `AgentChatFrames`·`MeetingAnalysisResponses`·`TestTsid`·`TurnStreams` 는 이슈가 `Fixtures.kt` 만 이름 붙였고 `Fixtures` 가 쓰지 않아 루트 test 에 남겼다. 이후 이동 이슈가 옮긴다

## 남은 위험과 충돌 가능 파일

- 형제 이슈와 겹칠 수 있는 파일: `build.gradle.kts`(루트 의존 블록), `core/build.gradle.kts`·`persistence/build.gradle.kts`·`realtime/build.gradle.kts`, `AGENTS.md` 경로 표, `harness/rules/testing.md`
- 테스트 이동(I35~I37)이 `src/test/resources` 의 다른 리소스(`note-topic/messages.jsonl`, `application-test.yml`)를 어디로 둘지는 이 이슈가 정하지 않았다. 루트가 모든 모듈 test 를 아직 갖고 있어 지금은 영향이 없다
- 기준선 대조 스크립트는 `build/test-results/test/*.xml` 만 읽는다(테스트가 아직 루트에만 있어서). 테스트가 모듈로 이동하면 스크립트를 모듈별 결과로 넓혀야 한다
