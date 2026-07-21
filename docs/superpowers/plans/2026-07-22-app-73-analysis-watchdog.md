# APP-73 분석 잡 워치독 구현 계획 (inline)

Spec: [2026-07-22-app-73-analysis-watchdog-design.md](../specs/2026-07-22-app-73-analysis-watchdog-design.md)
브랜치: `feature/app-73-분석-잡-워치독-타임아웃-재시도`.

## 태스크 (TDD, 각 끝 커밋)

### T1. 도메인 멱등화 + retriedByWatchdog + V7
- `AnalysisJob`: `markRunning` → `if (!isTerminal()) status = RUNNING`. `retriedByWatchdog` + `markWatchdogRetried()`.
- `V7__add_analysis_job_watchdog.sql`: `retried_by_watchdog boolean not null default false`.
- `AnalysisJobTest`: markRunning 멱등(PENDING→RUNNING/RUNNING no-op/종료 no-op), markWatchdogRetried. (기존 "PENDING 아니면 거부" 테스트 교체)

### T2. dispatch Boolean + stale 조회
- `AnalysisDispatchHandler.dispatch(job): Boolean` (성공 true).
- `AnalysisJobRepository.findStaleJobIds(threshold)` + JPA `@Query`.

### T3. 워치독 로직
- `StaleAnalysisJobHandler`(@Transactional): `prepareRetry(id): AnalysisJobResult?`, `markTimedOut(id)`.
- `AnalysisWatchdog`: `sweep()`, `retry(id)`.
- `AnalysisWatchdogScheduler`(@Scheduled, @ConditionalOnProperty).
- `AnalysisProperties.watchdog`(timeout/interval/enabled), `application.yml`/`application-test.yml`(enabled=false), `Application` @EnableScheduling.

### T4. IT + 검증
- `AnalysisWatchdogIT`(MockWebServer): stale PENDING→재디스패치 RUNNING+retried / stale RUNNING→재디스패치 / retried+stale→FAILED / dispatch 실패→FAILED / 종료 잡·최근 잡 미대상.
- `./gradlew build` green. 계약 변화 없음(REST 계약 무변). openapi 미러 갱신 불필요.

## 성공 기준 → 테스트
- PENDING/RUNNING 재디스패치, 재실패 FAILED, markRunning 멱등 → AnalysisWatchdogIT + AnalysisJobTest.
