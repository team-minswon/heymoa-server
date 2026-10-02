# 프로젝트 요약 접수의 락 경합 재시도 보강 — 구현 순서

- 이슈: [APP-831](https://linear.app/minswon/issue/APP-831)
- spec: docs `origin/docs/app-831/summary-capture-retry:projects/_미분류/APP-831/spec.md` @ `4a5625d`
- 프로젝트 브랜치: 없음
- APP 브랜치: `fix/app-831/summary-capture-retry` ← `dev`
- 병합: APP → `dev` PR 하나를 squash 로 병합한다. 프로젝트 브랜치가 없어 PRO → integration 단계는 없다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 바꾸는 것은 `retryOnCaptureRace` 와 리스너의 로그 수준뿐이고 REST·이벤트·DB 계약에 닿지 않는다. `contracts/specs/openapi3-server.yml` 에서 접수 경로는 내부 비동기라 문서에 없다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 08:47 버스트의 건수(ERROR 1, WARN 재시도 3, ProjectKnowledgeConflict WARN 2)는 Loki·CloudWatch 로그에서 직접 셌고 trace `d201db9d…` 로 두 번의 실패 위치(`UPDATE project_concept_summaries`, 재시도의 `SELECT projects … FOR NO KEY UPDATE`)를 확인했다. spec 은 시도 상한·대기 값을 적지 않는다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `retryOnCaptureRace` 호출자는 `CaptureProjectSummaryRequestService` 한 곳뿐이다(`grep` 확인). 리스너 `RequestProjectSummaryOnKnowledgeChanged` 의 호출자는 이벤트 구독뿐이다. 시험은 `CaptureProjectSummaryRequestServiceTest`(mockk 핸들러) 가 이 서비스의 호출 횟수를 이미 `verify(exactly = 2)` 로 센다 — 이 숫자는 최초 저장 경합 경로라 바뀌지 않는다. 마이그레이션은 없다 |
| 되돌리기 | 복구 비용은 얼마인가 | 코드만 바뀐다. 직전 이미지 태그로 ECS 태스크 정의를 되돌리면 끝나고 데이터가 바뀌는 단계가 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문은 상한·대기 값 하나다. 이 plan 의 1단계에서 정한다. 코드로 확인한 사실(요약은 `GENERATING` 으로 굳지 않는다)은 spec 에 반영돼 있고 `ProjectConceptSummaryTest` 의 앞 요청 성공 시험이 같은 사실을 이미 고정한다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/project/application/ProjectAnalysisCaptureRetry.kt` | `ConcurrencyFailureException` 을 한 번만 다시 하는 `inline fun` | 시도 상한과 시도 사이 대기를 인자로 받아 상한까지 다시 하는 일반 함수. 상한·대기는 `AnalysisProperties` 의 `captureRetryAttempts`·`captureRetryBackoff` 에서 오고(아키텍처 규칙: 대기는 코드에 박지 않고 Properties 로 받는다. `Sleeper` 래퍼는 쓰지 않는다), 시험은 대기를 `Duration.ZERO` 로 준다. 최초 저장 경합 경로는 한 번 재시도 그대로 |
| `src/main/kotlin/com/heymoa/project/application/RequestProjectSummaryOnKnowledgeChanged.kt` | `BaseException` 은 WARN, 나머지 `RuntimeException` 은 ERROR | `ConcurrencyFailureException` 을 `BaseException` 과 같이 WARN 으로 남긴다. ERROR 분기는 그 밖의 예외에만 남는다 |
| `src/main/kotlin/com/heymoa/analysis/infra/ai/AnalysisProperties.kt`, `src/main/kotlin/com/heymoa/project/application/CaptureProjectSummaryRequestService.kt`, `src/main/resources/application.yml` | 접수 서비스는 핸들러만 받고, 요약 만료 판정만 `AnalysisProperties` 에 있다 | `AnalysisProperties` 에 상한·대기 두 값을 더하고 접수 서비스가 그것을 받아 재시도 함수에 넘긴다. `application.yml` 에 같은 값과 이유를 적는다 |
| `src/test/kotlin/com/heymoa/project/application/CaptureProjectSummaryRequestServiceTest.kt` | 최초 저장 경합 시험만 있다 | `ConcurrencyFailureException` 이 상한 안에서 풀리는 경우, 소진되는 경우, 대기를 시도 사이에만 두는 경우를 추가 |
| `src/test/kotlin/com/heymoa/project/application/RequestProjectSummaryOnKnowledgeChangedTest.kt` | (신규) | 리스너가 `ConcurrencyFailureException` 에는 ERROR 를 남기지 않고 다른 `RuntimeException` 에는 ERROR 를 남기는 것을 logback `ListAppender` 로 확인(`GlobalExceptionHandlerLevelTest` 와 같은 방식) |
| `src/test/kotlin/com/heymoa/project/application/CaptureProjectSummaryRequestServiceIT.kt` | 최초 접수 동시 시험 한 건 | 같은 프로젝트에 서로 다른 요청을 동시에 접수하는 시험과, 최신 판 접수가 실패해도 앞 요청의 요약 생성 상태가 유지되는 시험을 추가 |

배치가 애매한 곳은 없다. 상수는 `ProjectAnalysisCaptureRetry.kt` 의 같은 파일에 둔다.

## 순서

### 1. 재시도 확대

- 바꾸는 것: `CaptureProjectSummaryRequestServiceTest` 에 `ConcurrencyFailureException` 시험을 먼저 쓰고(상한 안에서 풀림, 소진되면 마지막 예외를 그대로 올림, 대기는 시도 사이에만) 빨간 것을 본 뒤 `ProjectAnalysisCaptureRetry.kt` 를 바꾼다. 상한은 3회(최초 1 + 재시도 2)로, 시도 사이 대기는 40ms 의 절반에서 40ms 사이 무작위로 시작한다(값은 `AnalysisProperties` 기본값과 `application.yml`). dispatch 스레드가 둘뿐이라 접수 한 건의 대기가 100ms 를 넘기지 않게 하려는 선이고, 3단계의 동시 시험에서 소진이 남으면 올린다
- 검증: `./gradlew test --tests 'com.heymoa.project.application.CaptureProjectSummaryRequestServiceTest'`
- 되돌리기: 이 커밋만 revert 하면 한 번 재시도로 돌아간다

### 2. 소진 시 WARN

- 바꾸는 것: `RequestProjectSummaryOnKnowledgeChangedTest` 를 먼저 쓰고(`CannotAcquireLockException` 은 WARN 이고 ERROR 가 없다, `IllegalStateException` 은 ERROR 다) 빨간 것을 본 뒤 리스너에 `ConcurrencyFailureException` 분기를 추가한다. 로그에는 `projectId` 와 예외 이름을 싣는다
- 검증: `./gradlew test --tests 'com.heymoa.project.application.RequestProjectSummaryOnKnowledgeChangedTest'`
- 되돌리기: 이 커밋만 revert 하면 소진이 다시 ERROR 로 남는다

### 3. 동시 접수와 요약 상태 고정

- 바꾸는 것: `CaptureProjectSummaryRequestServiceIT` 에 (a) 같은 프로젝트에 서로 다른 요청을 동시에 접수해도 `CannotAcquireLockException` 이 호출자에게 새지 않고 `ProjectKnowledgeConflictException` 만 허용하는 시험, (b) 최신 판 접수가 `ProjectKnowledgeConflictException` 으로 실패해도 앞 요청이 `generationRequestId` 로 남아 그 완료가 `SUCCEEDED` 가 되는 시험을 추가한다. (a) 가 재현 시험으로 충분히 비결정적이면 단위 시험이 재현을 맡고 (a) 는 소진 없이 끝난다는 기대만 고정한다
- 검증: `./gradlew test --tests 'com.heymoa.project.application.CaptureProjectSummaryRequestServiceIT'` — 로컬 Postgres 컨테이너(Docker)가 필요하다
- 되돌리기: 시험만 추가하므로 revert 해도 동작은 같다

## 마지막 관문

`./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. server 는 PR 을 쓰지만 CI 는 `bootJar` 만 돌려 시험이 꺼져 있다(`CI_TESTS` 변수). 그래서 머지 전 로컬 `build` 가 시험의 유일한 관문이다.

## 안 하는 것

- 같은 프로젝트의 접수 직렬화·합치기: spec 의 범위 밖. 소진이 관측되면 후속 이슈로 낸다.
- 격리 수준, executor 크기, DB 풀 크기, 알람 규칙.
- 밀린 분석 요청의 404 로그 구분: [APP-832](https://linear.app/minswon/issue/APP-832).
