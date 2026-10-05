# 분석 요청 12분 만료 기록과 늦은 callback 구분

- 이슈: [APP-874](https://linear.app/minswon/issue/APP-874)
- spec: 없음 — 이 이슈는 Linear 프로젝트가 없어 `docs-read.sh --spec-path APP-874` 가 `exit 5` 다.
  docs 에 spec 경로를 추측해 만들지 않았고, 설계 결정은 아래 `## 설계` 에 둔다. 읽은 docs 는
  `origin/main @ 31e804e`(spec 없음 확인용).
- 프로젝트 브랜치: 없음 (프로젝트 없는 이슈 → integration `dev` 가 base)
- APP 브랜치: `feat/app-874/analysis-request-expiry-record` ← `origin/dev`
- 병합: APP → `dev` 로 PR squash. `MOA_VERIFY` 통과와 CI 통과 뒤.
- 검증: `./gradlew spotlessCheck build`

## 설계

이슈 본문이 요구사항의 정본이다. 근거 조사(`c2-analysis-link.md` §4-B~D, `rc-plan.md` #5,
`a3-review-plan.md` 0-5)에서 가져온 결정은 셋이다.

1. **기록 전용.** `statusOf`·`ReadProjectConceptSummaryService` 의 읽기 판정과 callback 수락
   규칙은 손대지 않는다. 만료 기록을 상태로 쓰면 늦은 callback 의 `ANALYSIS_FAILED→REVIEWABLE`
   복귀와 경합한다.
2. **스윕과 callback 의 역할 분리.** 1분 스윕은 「한도를 넘겼는데 callback 이 없는 행」에만
   `expired_at` 을 조건부 UPDATE(`expired_at IS NULL`)로 한 번 적는다. 12:00 만료·12:30 callback
   ·13:00 스윕 순서면 스윕은 그 행을 못 보므로, **callback 쪽이 자기 트랜잭션에서 지각을
   판정**한다 — `expired_at` 이 있거나 `createdAt + timeout < now` 면 `late_callback_at = now`.
   그래서 두 기록은 서로 독립이고, 둘 다 있는 행이 「만료 뒤 되돌아간 요청」이다.
3. **프로젝트 쪽 기록 위치는 `project_analysis_requests` 행.** 읽기 판정이 쓰는
   `generationRequestedAt` 은 `ProjectConceptSummaryQueryDaoImpl` 이 요청 행의 `createdAt` 을
   조인한 값이라 같은 시계다. 요약 행(`project_concept_summaries`)에 두면 요청마다 덮어써
   이력이 안 남는다.

판정 기준은 기존 심볼을 그대로 쓴다 — 회의 `MeetingAnalysisRequest.expired(requestTimeout, now)`,
프로젝트 `AnalysisProperties.projectSummaryTimeout`. 값을 여기 적지 않는다.

**롤링 배포 호환:** 두 열은 NULL 허용으로만 추가한다. 옛 server 인스턴스는 열을 몰라도
INSERT·SELECT 가 그대로 돌고(JPA 가 열을 명시), 새 인스턴스만 적는다. 마이그레이션은 Flyway 가
새 태스크 기동 전에 돌리며 `SET LOCAL lock_timeout = '5s'` 로 callback 의 `FOR UPDATE`
트랜잭션 뒤에 무한정 서지 않게 한다 — 넘으면 그 태스크 기동만 실패하고 도는 태스크는 그대로다
(`V20260929_2224` 와 같은 판단).

**다중 인스턴스:** ShedLock 류가 없다(확인: `build.gradle.kts`·`src/main` 에 없음). 스윕은
후보 id 를 읽은 뒤 행마다 `update … where id = :id and expired_at is null` 을 돌려 rowcount 가
1인 것만 세고 로그를 남긴다. 두 인스턴스가 같은 행을 집어도 한쪽만 1을 받는다.

**카운터·로그:** `analysis.request.expired{kind}`·`analysis.callback.late{kind}`
(`kind=meeting|project`)를 기동 때 0으로 등록한다. 로그는 기존 lifecycle 로그 클래스에 줄을
더하고 기존 문구는 바꾸지 않는다(APP-861 보호 목록과 무관한 새 줄).

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. REST·WebSocket 계약 무변경 — 두 열은 응답 DTO 에 싣지 않는다(`MeetingAnalysisFlowStatus`·`ProjectConceptSummaryResult` 그대로). `openapi3` 재생성 불필요 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 12분은 `AnalysisProperties.requestTimeout`·`projectSummaryTimeout` 기본값이고 값을 옮겨 적지 않는다. 「만료 뒤 복귀」 건수는 측정된 적 없음 — 이 이슈가 그 분모를 만든다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 엔티티 둘(`MeetingAnalysisRequest`·`ProjectAnalysisRequest`), callback 서비스 둘, 레포지토리 인터페이스 둘과 Impl·Jpa, 스케줄러 신규 1(`@Scheduled` 는 `presentation/scheduler/` 에만 — `PackageLayoutTest`), `SchedulingConfig` 가 test 프로필에서 `@EnableScheduling` 을 끄므로 IT 는 핸들러를 직접 부른다. 기존 IT `ReceiveMeetingAnalysisCallbackServiceIT`·`ReceiveProjectSummaryCallbackServiceIT` 는 생성자 주입이라 `Clock` 인자 추가에 맞춰 손본다 |
| 되돌리기 | 복구 비용은 얼마인가 | 열 둘 DROP 으로 끝. 기존 행 값을 덮지 않는다. 코드 revert 만으로도 열은 남아 무해하다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | spec 없음. 사용자 지시로 확정된 것: 열 이름 `expired_at`·`late_callback_at` 유지(더 나은 이름 없음), 거절(400) 된 늦은 callback 은 「수락」이 아니므로 기록하지 않음(이슈 「callback 을 수락할 때」) |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V20261005_1500__analysis_request_expiry.sql` | (신규) | 두 표에 `expired_at`·`late_callback_at TIMESTAMPTZ NULL` 추가, `SET LOCAL lock_timeout` |
| `analysis/domain/MeetingAnalysisRequest.kt` | `expired()` 만 있음 | `expiredAt`·`lateCallbackAt` 열, `recordLateCallback(timeout, now): Boolean` |
| `project/domain/ProjectAnalysisRequest.kt` | 만료 판정 없음 | 같은 두 열, `expired()`·`recordLateCallback()` |
| `analysis/application/MeetingAnalysisRequestRepository.kt` + Impl·Jpa | 조회·락·저장 | `findExpiryCandidates(deadline)`·`markExpired(id, now): Int` |
| `project/application/ProjectAnalysisRequestRepository.kt` + Impl·Jpa | 같음 | 같은 둘 |
| `analysis/application/RecordExpiredAnalysisRequestsHandler.kt` | (신규) | 후보 조회 → 행별 조건부 UPDATE → 카운터·로그. 회의·프로젝트 둘 다 |
| `analysis/presentation/scheduler/AnalysisRequestExpiryScheduler.kt` | (신규) | `@Scheduled(fixedDelayString = "PT1M")` → 핸들러. 실패 로그는 유형 바뀔 때만 WARN |
| `analysis/infra/AnalysisRequestMetrics.kt` | (신규) | 카운터 둘×kind 둘, 0 선등록 |
| `analysis/infra/MeetingAnalysisLifecycleLog.kt`·`project/infra/ProjectAnalysisLifecycleLog.kt` | 보관·종결·거절 로그 | `expired`·`lateCallback` 줄 추가 |
| `analysis/application/ReceiveMeetingAnalysisCallbackService.kt` | 수락 뒤 `storeCallback` | `storeCallback` 직전에 `recordLateCallback` → 카운터·로그. 상태 판정 무변경 |
| `project/application/ReceiveProjectSummaryCallbackService.kt` | 같음 | 같음 |
| IT 둘 + 핸들러 IT 1 | — | 완료 기준 1·2 |

## 순서

### 1. 마이그레이션과 엔티티 열

- 바꾸는 것: 마이그레이션 파일, 두 엔티티에 열 둘과 `recordLateCallback`
- 검증: `./gradlew test --tests '*ReceiveMeetingAnalysisCallbackServiceIT*'` (Flyway 가 빈 testcontainer 에 적용됨)
- 되돌리기: 커밋 revert + 열 DROP

### 2. 스윕 핸들러·스케줄러·카운터·로그

- 바꾸는 것: 레포지토리 메서드, 핸들러, 스케줄러, 메트릭, lifecycle 로그
- 검증: 핸들러 IT — 한도 넘긴 요청 두 번 스윕해도 `expired_at` 한 값, 한도 안 요청·callback 있는 요청은 안 건드림
- 되돌리기: 커밋 revert

### 3. callback 지각 기록

- 바꾸는 것: callback 서비스 둘에 `Clock`·메트릭 주입, `recordLateCallback`
- 검증: IT — 만료 뒤 callback 수락 + `late_callback_at` 기록 + `statusOf`/읽기 결과 이전과 동일, 만료 전 callback 은 NULL
- 되돌리기: 커밋 revert

## 마지막 관문

세 단계 뒤 `./gradlew spotlessCheck build` 전문을 한 번. PR 을 쓰는 레포라 CI 가 다시 돈다.
마이그레이션의 「기존 데이터 DB」 적용은 로컬 Postgres 컨테이너에 선행 마이그레이션 전부 + 행을
넣은 뒤 새 파일을 적용해 확인한다.

## 안 하는 것

- 스윕 조회용 부분 인덱스. 표가 작고(회의·프로젝트당 요청 몇 건) 1분에 한 번이라 지금은 순차
  스캔으로 충분하다. 느려지면 `(created_at) WHERE callback_body IS NULL AND expired_at IS NULL`.
- `traffic` 라벨(시험/사용자 분리)은 분석 계열 전체 과제(plan-v1 0-3)라 여기서 안 한다.
- 거절(400)된 늦은 callback 의 기록. 거절은 `rejected_at` 이 이미 남는다.
- Grafana 패널·알람, 만료 요청 거절, 재요청 정책.
