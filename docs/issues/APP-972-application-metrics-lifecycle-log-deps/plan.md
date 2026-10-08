# application 의 지표·수명주기 로그 보조 직접 의존 끊기 — 구현 기록

- 이슈: APP-972 (PRO-57-I50). 브랜치 `feat/app-972/application-metrics-lifecycle-log-deps`
- 하는 일: application 이 import 하던 `<도메인>.infra` 의 `*Metrics` 5개를 옮기고, `*LifecycleLog` 3개는 제자리에 둔 채 application 의 호출을 포트 뒤로 돌렸다. 지표 이름·태그·등록 방식, 로그 문구·레벨, 구현 클래스 패키지는 그대로다.

## 변경 목록

| 무엇 | 어디로 |
|---|---|
| `OutboxMetrics` `AnalysisRequestMetrics` | `git mv` → `shared/infra/` (도메인 타입을 안 받는다) |
| `AgentChatMetrics` `AgentChatTurnMetrics` `TranscriptionMetrics` (+ 각 시험) | `git mv` → 같은 도메인의 `application/` (판단 1) |
| `MeetingAnalysisLifecycle` `MeetingReviewLifecycle` | 새 포트 → `shared/application/`. 구현 `*LifecycleLog` 는 `analysis/infra` 에 남고 `override` 만 붙음 |
| `ProjectAnalysisLifecycle` | 새 포트 → `project/application/` (판단 2). 구현 `ProjectAnalysisLifecycleLog` 는 `project/infra` 에 남음 |
| application 의 호출부 | 구현 클래스 대신 포트 타입을 받음(import·생성자 타입만) |
| `presentation-infra-imports.txt` | `AgentChatTurnEventsController … AgentChatTurnMetrics I19` 한 줄 삭제(해소) |
| `backward-imports.txt` | `RecordExpiredAnalysisRequestsHandler … project.infra.ProjectAnalysisLifecycleLog` 의 import 이름만 `project.application.ProjectAnalysisLifecycle` 로(줄 수 불변, I14 가 지움) |
| `harness/rules/architecture.md`, `AGENTS.md` | `shared` 구조(포트·지표)와 로거 클래스·지표 자리 문장 |

## 판단

1. **도메인 타입을 받는 지표는 `shared` 로 못 간다.** `AgentChatMetrics`(`Settler`·`ToolApprovalStatus`·`TurnFailureCode`)·`AgentChatTurnMetrics`(`TurnObservation`·`AgentChatTurnStatus`)·`TranscriptionMetrics`(전사 도메인 타입 다수)는 `shared` 가 도메인을 import 하면 후방 import 다. 시그니처를 바꾸면 이동 diff 가 package·import 외로 번지므로, 호출하는 application 과 같은 도메인의 `application/` 으로 옮겼다(선례 `proposal/application/TranscriptAnalysisMetrics`). `infra` 를 안 거치니 완료 기준 rg 가 비고, `AgentChatTurnEventsController` 의 presentation → infra 간선도 같이 풀렸다. 이슈는 「공용 위치」라고 썼으나 이것이 설계와 달라진 점이다(이슈 댓글 ③).
2. **`ProjectAnalysisLifecycle` 은 `project/application` 이 소유한다.** 파라미터가 `ProjectAnalysisPurpose`·`ProjectConceptSummaryStatus` 라 `shared/application` 에 둘 수 없다. 분석의 `RecordExpiredAnalysisRequestsHandler` 가 `expired` 만 쓰는 간선은 I14(APP-952)가 만료 정리를 프로젝트로 옮기며 없앤다. 그 파일은 타입 이름만 바꿨다.
3. **완료 기준 rg 의 해석.** `(?!common)` 는 목적지 `shared.infra`(`OutboxMetrics`)도 잡으므로 `(?!common|shared)` 로 넓혀 돌렸고 결과가 없다. 이슈 원문 그대로는 shared 의 두 지표를 보여 주는데 목적지라 의도와 맞다.
4. 포트 기본 인자: `ProjectAnalysisLifecycle.captured` 의 `purpose` 기본값은 포트로 옮기고 구현에서 뺐다(호출부는 포트로 부르므로 동작 불변).
5. 로거를 선언한 클래스의 패키지는 불변: `MeetingAnalysisLifecycleLog`·`MeetingReviewLifecycleLog`(`com.heymoa.analysis.infra`), `ProjectAnalysisLifecycleLog`(`com.heymoa.project.infra`). logging.md 의 대시보드 의존 목록(`전사 공백 기록`·`전사 부착:` 로거, `OutboundHttpLoggingInterceptor`, `heymoa error logs`)에 이 셋과 옮긴 지표 클래스(로거 없음)는 없다.

## 증거

- `rg -P -l '^import com[.]heymoa[.](?!common|shared)[a-z]+[.]infra[.][A-Za-z0-9_.]*(Metrics|LifecycleLog)' src/main/kotlin/com/heymoa/*/application` → 결과 없음. 원문 `(?!common)` 는 `PublishOutboxHandler` 등 4개(shared 목적지)만 잡는다.
- `git diff --cached -M` 의 rename 8건(지표 5 + 시험 3)에서 package·import 외에 바뀐 줄은 KDoc 안의 클래스 경로 3줄뿐이다.
- 지표 이름을 단언하는 `*MetricsTest` 3개는 패키지만 옮겨 단언 그대로 통과.
- `./gradlew spotlessCheck build` 통과(전체 첫 실행에서 `TranscriptionDrainSchedulerTest` 1건 간헐 실패 → 단독 3회 통과 → 전체 재실행 통과).
- 기준선 대조: 테스트 기준에서 사라진 19건은 전부 위 3개 클래스의 패키지 이동(같은 이름이 `application` 아래로 나타남)이고 그 밖의 감소 0. 늘어난 것은 기준 이후 병합된 테스트. 계약 해시는 기준과 같다(`contract.sh compare` 차이 없음). 인벤토리 차이는 앞선 이슈들(Properties 패키지·`@Order`·빈 둘)뿐이고 지표 빈 이름은 단순 이름이라 불변.
- 리스너 목록의 `afterCommit` 차이(`ProjectAnalysisLifecycleLog#captured` 사라짐, `MeetingAnalysisLifecycleLog#lateCallback`·`progressed` 나타남)는 처리 시점이 아니라 **스캐너의 서식 의존**이다. 스캐너는 `afterCommit {` 가 `fun` 한 줄과 같은 줄이면 건너뛰는데, `override` 가 붙어 ktlint 가 줄을 접어 서로 바뀌었다. `afterCommit` 블록 자체는 한 줄도 바뀌지 않았다. 기준 파일은 갱신하지 않았다.

## 남은 위험·충돌 가능 파일

- APP-952(I14)가 `RecordExpiredAnalysisRequestsHandler.kt`·`backward-imports.txt` 의 같은 줄을 지운다. 이 이슈는 그 파일의 import·생성자 타입 두 곳만 바꿨다. 먼저 병합되는 쪽에 맞춘다.
- `AbstractWebTest.kt`·`architecture.md` 의 `shared` 구조 줄·`presentation-infra-imports.txt`(I19 가 같은 컨트롤러 줄을 만질 수 있음)가 겹칠 수 있다.
- 포트에 기본 인자를 둔 `captured` 는 구현 클래스를 직접 부르는 시험이 기본값을 쓰면 컴파일이 깨진다. 지금은 없다(컴파일 확인).
