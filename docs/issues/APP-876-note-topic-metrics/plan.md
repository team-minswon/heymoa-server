# 노트 토픽 발행 실패·배달·재구독 관측 지표 — 여기는 순서에 관한 문서다

- 이슈: [APP-876](https://linear.app/minswon/issue/APP-876)
- spec: docs `docs/app-876/note-topic-metrics:projects/_미분류/APP-876/spec.md` @ `ebdb7d5`
- 프로젝트 브랜치: 없음
- APP 브랜치: `feat/app-876/note-topic-metrics` ← `dev`
- 병합: APP → `dev` 는 PR 을 열어 squash (`MOA_ISSUE_MERGE`). 이 세션은 PR 을 열기까지만 하고 병합하지 않는다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 확인했고 어긋나지 않는다. REST·WebSocket 프레임은 안 바뀌고 Micrometer 계측만 늘어난다. `asyncapi.yml`·`openapi3` 미러가 필요 없다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 수치가 없다. 코드로 확인한 것: 발행은 `NoteTopicRelay.publish` 한 곳이 `convertAndSend` 로 부르고 호출처는 `NoteTopicEventListener.publish` 하나뿐이다. `spring.data.redis.timeout` 은 2s(`application.yml`). 계측 규약은 `TranscriptionMetrics`(`Metrics.globalRegistry`, 0 선등록)와 시험 지원 `MeterCapture` |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `NoteTopicRelay` 생성자 인자가 늘면 `NoteTopicRelayIT`(빈 주입이라 영향 없음)와 `NoteTopicEventListener*Test`(`mockk<NoteTopicRelay>()` 라 영향 없음)를 본다. `NoteTopicSubscriber` 를 직접 만드는 시험은 구현 때 `grep` 으로 센다. 마이그레이션 없음. `TranscriptionSocketRegistry`·`NoteTopicSubscriptionInterceptor` 는 읽기 접근자만 더한다(전사 처리 로직은 안 건드림) |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터 변경이 없다. 커밋을 되돌리면 원상복구된다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 아직 아니다. 둘 다 로컬 Valkey 로 확인하는 일이라 구현 3·4단계 시험이 답을 낸다. 설계가 달라지면 이슈에 ③ 댓글을 남기고 spec 을 먼저 고친다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/note/presentation/ws/NoteTopicMetrics.kt` | (신규) | 카운터 4종과 마지막 단절 시각 게이지. `Metrics.globalRegistry`, 0 선등록, 의존 없음. 발행 예외를 `reason` 으로 분류하는 함수 포함 |
| `src/main/kotlin/com/heymoa/note/presentation/ws/NoteTopicGauges.kt` | (신규) | 큐 깊이·STOMP 소켓 수·노트 구독 수 게이지를 기동 시 한 번 등록하는 `@Component`. 이름별로 원본 함수를 갈아 끼우는 등록 헬퍼 |
| `src/main/kotlin/com/heymoa/note/presentation/ws/NoteTopicRelay.kt` | `publish` 가 예외를 그대로 전파, 구독자는 실패를 WARN 만, 컨테이너 설정에 연결 리스너 없음 | `NoteTopicRelay` 가 `NoteTopicMetrics` 를 받아 실패를 세고 다시 던진다. `NoteTopicSubscriber` 가 성공·실패를 센다. `NoteTopicRelayConfig` 가 Pub/Sub 연결 상태 리스너를 `LettuceConnectionFactory` 네이티브 클라이언트에 단다. 클래스를 새 파일로 안 나눈다(기존 구조 유지) |
| `src/main/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionSocketRegistry.kt` | 열린 소켓 맵을 가진다 | 열린 소켓 수를 읽는 접근자 한 줄 추가 |
| `src/main/kotlin/com/heymoa/note/presentation/ws/NoteTopicSubscriptionInterceptor.kt` | 구독 레지스트리를 안에 가진다 | 허락한 구독 수를 읽는 접근자 한 줄 추가 (`NoteSubscriptionRegistry` 에 크기 접근자) |
| `src/test/kotlin/com/heymoa/note/presentation/ws/NoteTopicMetricsTest.kt` | (신규) | 0 선등록, 실패 분류, 배달 집계(성공·실패·역직렬화 실패), 게이지 노출 단위 시험 |
| `src/test/kotlin/com/heymoa/note/presentation/ws/NoteTopicMetricsIT.kt` | (신규) | 진짜 Valkey 로 시간 초과(`CLIENT PAUSE`)와 Pub/Sub 연결 강제 종료(`CLIENT KILL TYPE pubsub`) 시험. 기반 클래스 `AbstractIntegrationTest` |
| 기존 시험 | | `NoteTopicSubscriber` 생성자 변경에 맞춰 필요한 것만 고친다 |

게이지 클래스를 `NoteTopicMetrics` 와 나눈 이유는 spec 에 있다(의존 없는 빈이어야 순환이 안 생긴다). 이름을 `presentation/ws` 에 두는 것은 `PackageLayoutTest` 가 정한 배치(노트 토픽 WS 코드가 그곳에 있다)를 따른다.

## 순서

### 1. 카운터·게이지 클래스와 단위 시험

- 바꾸는 것: `NoteTopicMetrics`, `NoteTopicGauges`, 접근자 두 개, `NoteTopicMetricsTest`
- 검증: `./gradlew test --tests '*NoteTopicMetricsTest' spotlessCheck`
- 되돌리기: 새 파일과 접근자 한 줄뿐이라 revert 로 끝난다. 아직 아무도 호출하지 않는다

### 2. 발행·배달 계측 연결

- 바꾸는 것: `NoteTopicRelay.publish` 의 실패 집계, `NoteTopicSubscriber` 의 성공·실패 집계(`type` 은 역직렬화한 메시지에서, 실패하면 `unknown`)
- 검증: `./gradlew test --tests '*NoteTopic*'`
- 되돌리기: 이 커밋 revert 로 계측만 사라지고 동작은 같다

### 3. Pub/Sub 연결 단절·재구독 계측

- 바꾸는 것: `NoteTopicRelayConfig` 의 연결 상태 리스너. Pub/Sub 연결만 센다. 첫 연결은 재구독으로 세지 않는다
- 검증: `./gradlew test --tests '*NoteTopicMetricsIT'` 중 연결 강제 종료 시험. 단절이 안 세어지면 spec 의 열린 질문 1 에 해당하므로 구현을 멈추고 ③ 댓글과 spec 수정을 먼저 한다
- 되돌리기: 이 커밋 revert

### 4. 시간 초과 시험과 기동 직후 노출 확인

- 바꾸는 것: `NoteTopicMetricsIT` 의 발행 시간 초과 시험, 기동 직후 값 단언
- 검증: `./gradlew test --tests '*NoteTopicMetricsIT'`. `CLIENT PAUSE` 로 시간 초과가 안 나면 spec 의 열린 질문 2 로 보고 다른 수단을 쓴 근거를 PR 에 적는다
- 되돌리기: 시험 파일만이라 revert 로 끝난다

## 마지막 관문

`./gradlew spotlessCheck build` 를 4단계 뒤 한 번 통째로 돈다. CI 는 평소 테스트를 안 돌리므로(`CI_TESTS` 변수) **로컬이 유일한 테스트 관문**이다. 결과는 PR 본문에 적는다.

## 안 하는 것

- 발행 성공 카운터, 반영 지연 타이머, 구독 작업 시작 실패 카운터(spec 범위 밖).
- 알람·대시보드, 배포 설정(`OTEL_INSTRUMENTATION_MICROMETER_ENABLED`) 변경.
- `management.metrics.enable.executor` 변경.
- 아웃박스·`TestTraffic`·분석 요청 만료, `UtteranceWriter`·`TranscriptionStreamHandler`·agentchat 패키지.
- PR 병합, 이슈 종료, 배포(finalize 단계는 사용자가 정한다).
