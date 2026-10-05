# 아웃박스 SQS 전송 시한·정체 지표·시험 목록 구현 순서

- 이슈: [APP-875](https://linear.app/minswon/issue/APP-875)
- spec: docs `docs/app-875/outbox-send-timeout:projects/_미분류/APP-875/spec.md` @ `6be54de`
- 프로젝트 브랜치: 없음 (프로젝트 없는 이슈 — `dev` 로 바로 갑니다)
- APP 브랜치: `feat/app-875/outbox-send-timeout` ← `dev`
- 병합: APP → `dev` PR squash, `./gradlew spotlessCheck build` 와 CI 통과 뒤
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 큐 봉투 `OutboxMessage`·큐 이름·REST 를 안 건드린다. 확인: `MessageProducer.kt`, `SqsProperties.queues` |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 시한 기본값은 잰 값이 아니다(SQS 지연 분포 미측정). poller 주기 기본 `PT10S`(`OutboxPublishScheduler`)보다 짧게 두는 것만 근거다. 14건 중 7건은 설계 검토 운영 조회 값이고 코드로 재현하지 않는다 |
| 경계 | 영향받는 호출자·테스트 더블을 모두 확인했나 | `OutboxEventRepository` 구현은 `OutboxEventRepositoryImpl` 하나(테스트 더블 없음). 디스패처 다섯(`MeetingAnalysisRequested`·`ProjectAnalysisRequested`·`NoteDeleted`·`NoteAudioPurge`·`InvitationEmail`)은 손대지 않는다. `SqsTemplate` 을 쓰는 곳은 `SqsMessageProducer` 하나, 같은 `SqsAsyncClient` 를 리스너가 쓴다 — 인터셉터가 `SendMessageRequest` 만 고르는 이유 |
| 되돌리기 | 복구 비용은 얼마인가 | 스키마·데이터 변경 없음. 커밋 revert 나 환경변수(`AWS_SQS_SEND_*`)로 시한을 늘리면 끝 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문(운영 지연 분포)은 배포 뒤 지표로 답한다. 구현을 막지 않는다 |

SDK 동작은 sdk-core 2.54.3 소스로 확인했다 — `BaseAsyncClientHandler.doExecute` 가 인터셉터가 바꾼 요청을 `originalRequest` 로 넘기고, `AsyncApiCallTimeoutTrackingStage`·`ApiCallAttemptTimeoutTrackingStage` 가 그 `requestConfig()` 를 읽는다. `SdkClientBuilder.overrideConfiguration(Consumer)` 는 기존 설정을 버리므로 `overrideConfiguration().toBuilder()` 로 더한다.

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `outbox/infra/sqs/SqsProperties.kt` | 큐 이름 맵 | `send.callTimeout`·`send.attemptTimeout` 추가 |
| `outbox/infra/sqs/SqsSendTimeoutConfig.kt` | (신규) | `SqsAsyncClientCustomizer` 빈과 `SendMessageRequest` 에만 시한을 붙이는 인터셉터, 기동 검증 |
| `outbox/application/exception/OutboxSendTimeoutException.kt` | (신규) | 전송 시한 초과. 핸들러가 SDK 를 모르고 가를 수 있게 |
| `outbox/infra/sqs/SqsMessageProducer.kt` | 템플릿 호출·완료 로그 | 원인 사슬의 SDK 시한 예외를 `OutboxSendTimeoutException` 으로 바꿔 던짐 |
| `outbox/infra/OutboxMetrics.kt` | (신규) | 타이머·실패/재발행 카운터(0 선등록)·최오래 나이 게이지 |
| `outbox/application/PublishOutboxHandler.kt` | 집기·디스패치·실패 기록 | 디스패치 소요·결과 기록, `observeOldestPending()` |
| `outbox/application/OutboxEventRepository.kt` 와 구현·JPA | 집기 쿼리 | `findOldestPendingCreatedAt()` |
| `outbox/presentation/scheduler/OutboxPublishScheduler.kt` | 배치 비우기 | 주기 끝에 `observeOldestPending()` |
| `src/main/resources/application.yml` | 큐·시험 목록 | `aws.sqs.send.*` 기본값, prod 시험 목록에 `0RSQB39CHT4ZV` |
| `deploy/app/README.md` | 시험 트래픽 절 | 목록 출처와 값 갱신, 아웃박스 지표 |
| 테스트 | 아웃박스 단위 시험 없음 | 지연 서버 시한 시험, 핸들러 실패·재시도·지표 시험, 시험 목록 분류 시험 |

## 순서

### 1. 전송 시한

- 바꾸는 것: `SqsProperties`, `SqsSendTimeoutConfig`, `OutboxSendTimeoutException`, `SqsMessageProducer`, `application.yml` `aws.sqs.send`
- 검증: `./gradlew test --tests '*SqsSendTimeout*'` — 로컬 HTTP 서버가 `GetQueueUrl` 은 바로, `SendMessage` 는 시한보다 늦게 답할 때 `send` 가 시한 무렵 `OutboxSendTimeoutException` 으로 끝난다
- 되돌리기: 이 커밋 revert

### 2. 아웃박스 지표

- 바꾸는 것: `OutboxMetrics`, `PublishOutboxHandler`, 저장소 쿼리, `OutboxPublishScheduler`
- 검증: `./gradlew test --tests '*PublishOutboxHandler*' --tests '*OutboxMetrics*' --tests '*OutboxEventRepositoryIT*'`
- 되돌리기: 이 커밋 revert

### 3. 시험 워크스페이스 목록

- 바꾸는 것: `application.yml` prod `test-workspace-ids` 기본값, `deploy/app/README.md`
- 검증: `./gradlew test --tests '*ApplicationYamlTest*' --tests '*TestTraffic*'`
- 되돌리기: 이 커밋 revert

## 마지막 관문

세 단계를 마친 뒤 `./gradlew spotlessCheck build` 를 한 번 통째로 돌리고 PR 을 연다. PR 과 `dev` push 에서 CI 가 같은 명령을 돈다.

## 안 하는 것

- 트랜잭션·전송 분리, 알람·대시보드, 분류 규칙 변경 (spec 범위 밖)
- 로그 문구·레벨 변경
