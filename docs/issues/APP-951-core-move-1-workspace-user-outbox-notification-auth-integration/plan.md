# 공용 계층 이동 1 — workspace · user · outbox · notification · auth · integration — 구현 기록

- 이슈: APP-951 (PRO-57-I24)
- 정본: docs `projects/PRO-57-하나의-boot-안에서-ws와-api-경계-분리/docs/issues/PRO-57-I24-core-cut-lower.md`, 구조·검증은 같은 폴더 위 `docs/architecture.md`
- 선례: APP-973 `plan.md` — 같은 방식(`git mv`, 패키지·내용 불변, 컴파일 결과로 확정)

## 규모 — 한 커밋으로 끝냈다

대상 180개 파일(400 초과 아님)을 한 커밋으로 옮겼고, 그중 179건이 순수 rename 이다(1건은 아래 「남긴 것」).

| 묶음 | 파일 |
|---|---|
| `com.heymoa.shared` 나머지(infra Properties·metrics·ai JSON, application, domain, exception, event) | 24 |
| workspace · user · outbox · notification · auth · integration 의 `domain`·`application` | 156 |

`common` 은 APP-986 이 이미 정리해 `common` 아래에 남은 파일은 api·영속·조립 소속뿐이다(`common-ownership.txt`). 이 이슈가 말한 「`common` 중 공용 계층 소속」은 APP-986 에서 `com.heymoa.shared` 로 옮겨져 있어서, 여기서는 `shared` 에 남아 있던 24개를 먼저 옮겼다(분류표 키는 파일 단순 경로라 그대로 유지, `CommonOwnershipRuleTest` 통과).

## 바뀐 것

| 변경 | 내용 |
|---|---|
| 이동 179개 | `git mv src/main/kotlin/com/heymoa/… core/src/main/kotlin/com/heymoa/…`, 패키지·내용 불변 |
| `core/build.gradle.kts` | `jackson-databind`(tools.jackson)·`starter-validation`·`spring-security-oauth2-jose`·`spring-web` 직접 선언. 각각 `HeymoaAiJson`·`AiResultReading`, `GetAuthSessionService`(`JwtDecoder`), `StartToolConnectionService`·`DesktopConnectionClaim`(`UriComponentsBuilder`)이 쓴다. 조립 모듈이 이미 같은 버전으로 쓰던 전이 의존이라 새 의존성이 아니다 |
| `DesktopBrowserAuthHandler.kt`(조립 모듈, 옮기지 않은 파일) | `result.workspaceId`·`result.provider` 를 지역 변수로 받는다. core 로 간 `BrowserResult` 의 공개 프로퍼티는 다른 모듈이라 스마트 캐스트가 안 된다. 동작 불변 |
| `harness/rules/architecture.md` · `AGENTS.md` | 모듈 절·경로 표에 이번 이동과 core 직접 선언 목록 |

## 판단

- **컴파일 결과로 확정**: 처음에 폴더 단위(위 두 묶음 전부)로 옮기고 `:core:compileKotlin` 이 알려 주는 대로 걷었다. core 가 조립 모듈 클래스를 못 봐서 생기는 오류는 **한 파일**뿐이었다.
- **남긴 것: `workspace/application/InvitationEmailConsumer.kt`**. SES 예외(`AwsServiceException`·`SdkException`)를 잡아 로그 키를 고르는 어댑터 성격의 파일이라 core 로 가면 AWS SDK 를 core 에 선언해야 한다. 포트로 푸는 것은 이 이슈 범위 밖이라(지시: 포트로 풀지 말고 조립에 남김) 조립 모듈에 둔다. 패키지는 그대로이고 같은 이름이다. 후속(영속 컷 또는 outbox 소비자 이동)에서 발송 포트가 생기면 옮긴다.
- **`core-infra-imports.txt`**: 새로 걸린 줄 없음. 이동한 파일 어느 것도 `common.infra` 의 `AuditableEntity` 말고는 `infra` 를 import 하지 않는다(규칙 통과). 이 한 줄은 그대로 남는다(I46 이 걷는다).
- **로거를 선언한 클래스**는 패키지·이름이 같아 `scope_name` 이 안 바뀐다. 대시보드가 읽는 로그(`전사 공백 기록`·`전사 부착: `)는 이 이슈의 도메인에 없다.
- **BoundaryRuleTest 도메인 층 순서**: 이동은 파일 위치만 바꾸고 import 를 안 바꿔 `backward-imports.txt` 가 읽는 간선이 그대로다. 허용 목록 삭제·추가 0줄.
- **새 JPA 엔티티**: 규칙(`BoundaryRuleTest > 엔티티 선언`)이 core 소스도 읽어 이미 막고 있다(APP-973 이 음성 확인). 이번에 새 엔티티는 없고 `entity-declarations.txt` 는 파일 경로가 아니라 이름으로 읽혀 변화 없이 통과했다.

## 증거

| 기준 | 결과 |
|---|---|
| `./gradlew :core:build` 단독 | 통과(`:core:build` 가 전체 build 안에서도 통과, 조립 모듈 클래스 없이) |
| 전체 `spotlessCheck build` | 통과 |
| rename 만 | `git diff -M --numstat` 에서 내용이 바뀐 줄이 있는 이동 파일 0. 바뀐 파일은 `core/build.gradle.kts`·`DesktopBrowserAuthHandler.kt`·`AGENTS.md`·`architecture.md`·이 폴더뿐 |
| 계약 해시(이동 전 `contract.sh build` ↔ 이동 후) | 차이 없음. `openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53` |
| 리스너 처리 시점(`listeners.sh`, 이동 전 트리 ↔ 이동 후) | 66줄 동일 |
| 인벤토리(`ContextInventoryIT`, 이동 전 ↔ 이동 후) | 바이트 동일 |
| 테스트 목록(이동 전 `test-results.sh gen` ↔ 이동 후) | 3028건 → 동일(감소·개명 0) |
| Docker 기본 타깃 | `docker build -f deploy/app/Dockerfile .` 통과 |
| kover | 루트에 `kover(project(":core"))` 선언이 이미 있어 옮긴 클래스가 집계에 든다 |

기준선 파일(`APP-944/baseline/*`)을 그대로 맞대면 형제 이슈(APP-977·980·986·973)가 합법적으로 바꾼 것이 섞여 다르다. 그래서 APP-973 과 같이 **이동 직전 커밋을 같은 방법으로 돌린 값**과 맞댔다.

## 설계와 달라진 것

- 이슈가 말한 「`common` 의 공용 계층 소속 먼저」는 APP-986 이 `shared` 로 옮겨 둔 뒤라 `shared` 잔여분이 대상이 됐다.
- `InvitationEmailConsumer` 는 이슈 대상(`application`)이지만 조립 모듈에 남겼다(위 「남긴 것」).

## 남은 위험 · 충돌 가능 파일

- 같은 6개 도메인의 `domain`·`application` 파일을 **내용 수정**하는 병행 브랜치(rename 감지로 대개 자동 병합). 새 경로는 `core/src/main/kotlin/…`.
- APP-995(노트 토픽 realtime 이전)와 겹칠 수 있는 파일: `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표, `core/build.gradle.kts`, 루트 `build.gradle.kts`(건드리지 않음). 이동 대상 도메인에는 노트 토픽 파일이 없다(`NoteTopicEvent` 는 APP-973 에서 이동).
- core 가 이제 `spring-web`·`oauth2-jose`·`validation` 을 본다. `application` 이 `JwtDecoder`·`UriComponentsBuilder` 를 직접 쓰는 것은 후속(영속 컷 이후 정리)에서 포트나 Result 로 풀 후보다. 지금 규칙은 막지 않는다.
