# 소진된 요약 접수의 재요청 — 구현 순서

- 이슈: [APP-833](https://linear.app/minswon/issue/APP-833)
- spec: docs `origin/docs/app-833/summary-redispatch:projects/_미분류/APP-833/spec.md` @ `62f2720`
- 프로젝트 브랜치: 없음
- APP 브랜치: `fix/app-833/summary-redispatch` ← `dev`
- 병합: APP → `dev` PR 하나를 squash 로 병합한다. 프로젝트 브랜치가 없어 PRO → integration 단계는 없다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 접수는 내부 비동기 경로이고 REST·이벤트·DB 계약에 닿지 않는다. 재요청이 부르는 `RequestProjectSummaryHandler.request` 의 반환·부작용은 그대로다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 운영 23건·ERROR 0 은 2026-10-02 10:10 KST Loki 에서 직접 센 값이다. lab 소진 9건은 APP-831 의 A/B 실행(`20261002T004838Z`)의 server 로그에서 센 값이다. 멱등성은 `RequestProjectSummaryHandler.kt` 의 `requested == current && !expired` 분기를 읽어 확인했다(같은 판이면 `null` 을 돌려주고 접수하지 않는다) |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `RequestProjectSummaryOnKnowledgeChanged` 의 호출자는 `ProjectKnowledgeChangedEvent` 구독뿐이고 생성자 호출은 `RequestProjectSummaryOnKnowledgeChangedTest` 한 곳이다. 이 시험이 만드는 `TaskExecutor { it.run() }` 는 그대로 쓰고 스케줄러 가짜를 더한다. 스케줄러 빈은 이미 둘(`outboxScheduler`, `transcriptionLeaseScheduler`)이라 새 빈은 이름 한정자로 주입한다. 마이그레이션은 없다 |
| 되돌리기 | 복구 비용은 얼마인가 | 코드만 바뀐다. 직전 이미지 태그로 ECS 태스크 정의를 되돌리면 끝나고 데이터가 바뀌는 단계가 없다. 예약된 재요청은 프로세스 메모리라 롤백·종료 때 버려진다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문은 없다. 간격과 횟수는 이 plan 의 1단계에서 정한다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/analysis/infra/ai/AnalysisProperties.kt` | 접수 재시도 상한·대기를 든다 | `summaryRedispatchDelay`(기본 2초)·`summaryRedispatchRounds`(기본 3) 추가. 횟수는 0 이상 |
| `src/main/resources/application.yml` | `analysis.capture-retry-*` 키가 있다 | 같은 자리에 `summary-redispatch-delay`·`summary-redispatch-rounds` 와 이유를 적는다 |
| `src/main/kotlin/com/heymoa/project/infra/SummaryRedispatchSchedulerConfig.kt` | (신규) | 스레드 하나짜리 `ThreadPoolTaskScheduler` 빈과 이름 상수. `OutboxSchedulerConfig` 와 같은 모양 |
| `src/main/kotlin/com/heymoa/project/application/RequestProjectSummaryOnKnowledgeChanged.kt` | 소진은 WARN 만 남기고 끝, 큐 거부도 WARN 만 남기고 끝 | 두 실패를 `retryLater(event, round)` 로 모아 상한 미만이면 스케줄러에 예약, 넘으면 포기 WARN. `on` 은 `dispatch(event, 0)` |
| `src/test/kotlin/com/heymoa/project/application/RequestProjectSummaryOnKnowledgeChangedTest.kt` | 레벨 시험 네 개 | 가짜 스케줄러를 더하고 예약·실행·포기·큐 거부·성공을 확인하는 시험을 더한다. 기존 레벨 시험은 새 생성자에 맞춘다 |

## 순서

### 1. 재요청 — 시험 먼저, 그다음 구현

- 바꾸는 것: 시험 먼저. 가짜 스케줄러(예약된 일과 시각을 모아 두는 `TaskScheduler`)로 (a) 경합 소진이면 간격 뒤로 예약되고 ERROR 없이 WARN 하나, (b) 예약된 일을 돌리면 `handler.request` 를 다시 부르고, (c) `round` 가 상한이면 예약하지 않고 포기 WARN, (d) `executor` 가 `TaskRejectedException` 이면 같은 경로로 예약, (e) 성공하면 예약 없음을 확인한다. 빨간 것을 본 뒤 `AnalysisProperties`·`application.yml`·스케줄러 설정·리스너를 구현한다. 값은 간격 2초, 횟수 3. 접수 한 번이 이미 40ms 안팎의 재시도 3회를 거쳤으므로 간격은 버스트가 몇 초 이어져도 한 바퀴를 넘기는 길이로, 횟수는 합쳐 6초 안에 마지막 변경의 재요청이 한 번은 경합 없이 돌 수 있게 잡았고 lab 연속 완료로 확인한다
- 검증: `./gradlew test --tests 'com.heymoa.project.application.RequestProjectSummaryOnKnowledgeChangedTest'`
- 되돌리기: 이 커밋만 revert 하면 APP-831 의 상태로 돌아간다. 설정 키는 기본값이 코드에 있어 남아도 무해하다

### 2. 전체 관문과 lab 확인

- 바꾸는 것: 코드 변경 없음. `./gradlew spotlessCheck build` 를 돌리고, lab 에서 연속 완료 시험(`qa/tests/burst.spec.ts`, 할 일 60개·동시 12)을 돌려 요약 판이 승인 판과 같은지 DB 로 본다
- 검증: `./gradlew spotlessCheck build`, lab `QA_TASKS=60 QA_CONC=12 qa/run.sh 1 tests/burst.spec.ts` 뒤 `project_concept_summaries.success_approval_version = projects.approval_version`
- 되돌리기: 해당 없음

## 마지막 관문

`./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. server 는 PR 을 쓰지만 CI 는 `bootJar` 만 돌려 시험이 꺼져 있어(`CI_TESTS` 변수) 머지 전 로컬 `build` 가 시험의 유일한 관문이다.

## 안 하는 것

- 같은 프로젝트의 접수 직렬화·합치기, 간격 지수 증가, 소진 WARN 의 알람화, 읽을 때 재요청, 스위퍼.
- 접수 안의 시도 사이 대기·재시도(APP-831)의 변경.
