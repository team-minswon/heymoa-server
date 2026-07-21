# APP-73 — 분석 잡 워치독 (타임아웃 + 재시도) 설계

- Linear: [APP-73](https://linear.app/minswon/issue/APP-73)
- 선행: [APP-67](2026-07-21-app-67-meeting-end-analysis-design.md)(디스패치), [APP-72](2026-07-21-app-72-analysis-callback-persistence-design.md)(콜백·markRunning 락화)
- 계약: heymoa-ai.openapi.yml (analysisId 멱등 재디스패치 — 진행 중 202, 완료면 callback 재발송)
- 저장소: heymoa-server

## 0. 이 이슈가 구현하는 것

디스패치가 실패해 `PENDING`에 남았거나, `RUNNING`인데 타임아웃(기본 10분)이 지나도록 callback이 안 온(AI 재배포·중단·callback 유실) 잡을 스케줄러로 감지해 **1회 재디스패치**하고, 재시도 후에도 완결되지 않으면 `FAILED`로 마감한다. 브로커 없이 `analysis_jobs` row가 큐다.

## Decisions (자문자답)

| # | 결정 | 근거 |
|---|---|---|
| D1 | `@Scheduled` fixed-delay 스케줄러(기본 1분) + 유스케이스는 `RetryStaleAnalysisJobsService`(@Service, 동사 접두). 스케줄러는 인프라 어댑터 | AGENTS §① 단일 유스케이스 서비스. @EnableScheduling 신규 |
| D2 | 재시도 추적: `retried_by_watchdog` boolean 1개 | "1회 재디스패치" — 첫 감지 시 재디스패치, 이미 재시도한 잡이 또 stale이면 FAILED. 카운터보다 단순 |
| D3 | 재디스패치는 기존 `AnalysisDispatchHandler.dispatch`(Unit) 재사용. 워치독은 dispatch 성공/실패로 즉시 FAILED하지 않고 retried만 표시 → 재차 stale되면 FAILED | 202 접수 후 응답 유실 같은 모호한 실패에도 잡을 보존(다음 타임아웃까지). AI가 analysisId 멱등이라 RUNNING 재디스패치도 202 |
| D8 | stale 조회는 `batchSize`(기본 100)로 제한 | 대량 backlog에서 한 sweep이 무한정 길어지지 않게 |
| D4 | stale 기준: `status in (PENDING, RUNNING) and updatedAt < now - timeout` (단일 threshold) | PENDING은 생성 후, RUNNING은 markRunning 후 updatedAt 기준. AuditableEntity.updatedAt |
| D5 | `markRunning`을 **멱등 no-op**으로 완화: 종료 상태면 no-op, 아니면 RUNNING | APP-67 리뷰 권고. 워치독↔유저/콜백 재디스패치 경합 대비. APP-72의 lost-update 방지(콜백 SUCCEEDED를 markRunning이 덮지 않음)도 그대로 유지 |
| D6 | 스케줄러는 `@ConditionalOnProperty(analysis.watchdog.enabled, matchIfMissing=true)`, test 프로필에서 false. IT는 `AnalysisWatchdog.sweep()` 직접 호출 | @Scheduled 타이밍이 다른 IT를 오염시키지 않게 |
| D7 | tx 경계: 상태 변경(prepareRetry/markTimedOut)은 별도 빈 `StaleAnalysisJobHandler`(@Transactional, 행 락). 디스패치(HTTP)는 tx 밖 | 자기호출 @Transactional 무효 방지 + HTTP를 락 밖에서 |

## 1. 도메인 (AnalysisJob)

- `markRunning()`: `if (!isTerminal()) status = RUNNING` (PENDING/RUNNING→RUNNING, 종료 상태 no-op). 기존 `require(PENDING)` 제거.
- `retriedByWatchdog: Boolean = false` (protected set) + `markWatchdogRetried()`.
- 기존 `markSucceeded`/`markFailed`/`isTerminal` 재사용.
- **V7 마이그레이션**: `alter table analysis_jobs add column retried_by_watchdog boolean not null default false`.

## 2. 재디스패치 핸들러

- `AnalysisDispatchHandler.dispatch(job)` (Unit, 변경 없음) 재사용 — 성공 시 markRunning, 실패는 삼키고 상태 유지(워치독이 재시도/타임아웃 판단). 성공/실패를 결합한 Boolean은 두지 않는다(모호한 실패로 잡을 잃지 않게).

## 3. 리포지토리

- `AnalysisJobRepository.findStaleJobIds(threshold: Instant, limit: Int): List<String>` — `@Query("... where j.status in :statuses and j.updatedAt < :threshold order by j.updatedAt asc")` + `Pageable`(batch limit). `findByIdForUpdate` 재사용(APP-72).

## 4. 워치독 로직

**`StaleAnalysisJobHandler`** (@Component)
- `@Transactional prepareRetry(id, threshold): AnalysisJobResult?` — `findByIdForUpdate`; 종료면 null; **락 획득 후 `updatedAt >= threshold`(신선)면 null**(멀티 replica 경합: 다른 인스턴스가 방금 재디스패치); `retriedByWatchdog`면 `markFailed("WATCHDOG_TIMEOUT", …)` 후 null; 아니면 `markWatchdogRetried()` 후 반환.
- (markTimedOut 없음 — 재디스패치 실패를 즉시 FAILED로 단정하지 않는다.)

**`RetryStaleAnalysisJobsService`** (@Service)
- `operator fun invoke()`: `threshold = clock.instant() - timeout`; `repo.findStaleJobIds(threshold, batchSize).forEach { staleHandler.prepareRetry(it, threshold)?.let { dispatchHandler.dispatch(it) } }`.

**`AnalysisWatchdogScheduler`** (@Component, `@ConditionalOnProperty`)
- `@Scheduled(fixedDelayString = "${analysis.watchdog.interval:PT1M}") fun run() = retryStaleAnalysisJobsService()`.

## 4-1. 알려진 한계

- **크래시 윈도우**: prepareRetry 커밋(retried=true) 직후 dispatch 전에 프로세스가 죽으면, 재시작 후 그 잡은 "이미 재시도" 취급되어 다음 타임아웃에 재디스패치 없이 FAILED될 수 있다. 무한 재시도보다 안전한 방향(경계 있는 FAILED)을 택했고, AI 멱등성·callback 재발송이 실무상 완화한다. 완전 해결은 outbox/멱등 디스패치 레코드가 필요(범위 밖).

## 5. 설정

`AnalysisProperties`에 `watchdog: WatchdogProperties(timeout: Duration = 10m, interval: Duration = 1m, enabled: Boolean = true)` 추가. `application.yml`에 `analysis.watchdog.*`, `application-test.yml`에 `enabled: false`.

`Application`에 `@EnableScheduling`.

## 6. 테스트

- 단위(`AnalysisJobTest`): `markRunning` 멱등(RUNNING no-op, 종료 상태 no-op, PENDING→RUNNING), `markWatchdogRetried`.
- IT(`RetryStaleAnalysisJobsServiceIT`, MockWebServer; stale은 `updated_at`을 JDBC로 backdate해 결정적으로):
  - stale PENDING → 재디스패치 202 → RUNNING + retried=true
  - stale RUNNING → 재디스패치(멱등 202) → RUNNING 유지 + retried=true
  - 이미 retried인 stale 잡 → FAILED (WATCHDOG_TIMEOUT)
  - 재디스패치 HTTP 실패 → **즉시 FAILED하지 않고** PENDING + retried=true 유지(다음 타임아웃에 FAILED)
  - 락 획득 후 신선해진 retried 잡 → 실패시키지 않음(멀티 replica 재확인)
  - 종료(SUCCEEDED) 잡은 손대지 않음 / stale하지 않은(최근) 잡 미대상

## 성공 기준 매핑
- 오래된 PENDING 재디스패치 / 타임아웃 RUNNING 재디스패치 / 재실패 FAILED / markRunning 멱등 → 위 IT + 단위.

## 범위 제외
- 지수 백오프·다중 재시도(1회만), 알림, 워치독 메트릭.
