# 전사 글자 보존·재연결 지표가 버려진 발화와 포기한 재연결을 세도록 정정 — 구현 순서

- 이슈: [APP-877](https://linear.app/minswon/issue/APP-877)
- spec: docs `docs/app-877/transcription-sli-counting:projects/PRO-51-실시간-전사-끊김-복구/spec/APP-877/spec.md` @ `07643ba`
- 프로젝트 브랜치: 없음. 지시에 따라 `dev` 에서 직접 딴다 (`MOA_PROJECT_BRANCHES=true` 이나 이 이슈는 PRO 브랜치를 쓰지 않는다)
- APP 브랜치: `fix/app-877/transcription-sli-counting` ← `dev`
- 병합: APP → `dev` squash PR (`MOA_ISSUE_MERGE`). 이 세션은 PR 을 열기까지만 한다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 확인했고 어긋나지 않는다. REST·WebSocket·DB 를 안 바꾼다. `TranscriptGap.Kind` 는 DB CHECK 제약(`V20260926_1728__transcript_gaps.sql`)과 `TranscriptResponse` 가 쓰므로 건드리지 않고 지표 라벨 값만 늘린다. `ReconnectReason` 도 브라우저 헤더 파서(`parse`)가 쓰므로 안 늘린다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 은 숫자를 쓰지 않는다. 대기열 상한은 `UtteranceWriter.MAX_PENDING_UTTERANCES` 심볼, 창은 `watchdog.abandonAfter` 심볼로 가리킨다. 대시보드·알림 쿼리는 Grafana 읽기 전용으로 직접 읽었다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `UtteranceAccumulator.AcceptResult` 의 생성·사용처는 `UtteranceWriter.accept` 와 `UtteranceAccumulatorTest`. `CloseStaleTranscriptionSessionsService` 의 생성자 호출은 `CloseStaleTranscriptionSessionsServiceTest` 두 곳(IT 는 스프링 주입). `TranscriptionMetrics` 는 기본 인자 생성자라 테스트 더블 영향이 없다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 코드만 바뀐다. revert 한 번이다. 이미 올라간 계열은 보존 기간이 지나면 사라진다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 안 났다. 둘 다 운영 표본·정본 문서 확인이 필요해 이 이슈의 구현을 막지 않는다(spec 이 결정 4 와 함께 수용). PR 설명에 열린 질문으로 남긴다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `transcription/domain/UtteranceAccumulator.kt` | `AcceptResult.discardedPartials`(개수)만 돌려준다 | 버린 확정 전 토큰의 회의 축 구간 길이(`discardedPartialMs`)도 돌려준다 |
| `transcription/infra/TranscriptionMetrics.kt` | `gap.duration` 의 kind 는 `TranscriptGap.Kind` 만, `reattach.completed` 의 reason 은 `ReconnectReason` 만 | 버림 kind 두 값(`queue_overflow`·`discarded_partial`)과 `reason=abandoned` missed 계열을 센다. 기동 때 0 으로 낸다 |
| `transcription/application/UtteranceWriter.kt` | 버림 경로 둘이 ERROR 로그만 남긴다 | 로그는 두고 지표도 센다 |
| `transcription/application/CloseStaleTranscriptionSessionsService.kt` | 워치독이 세션을 닫고 로그만 남긴다 | `interrupt` 가 true 일 때 missed 를 센다. `TranscriptionMetrics` 주입을 받는다 |
| `src/test/.../UtteranceAccumulatorTest.kt`, `UtteranceWriterTest.kt`(신규), `TranscriptionMetricsTest.kt`, `CloseStaleTranscriptionSessionsServiceTest.kt` | | 아래 단계의 시험 |

배치 결정: 카운터 이름·라벨을 만드는 코드는 모두 `TranscriptionMetrics` 에 둔다(기존 규약). 버림 kind 는 `TranscriptionMetrics` 안의 enum 으로 두고 `TranscriptGap.Kind` 는 건드리지 않는다.

## 순서

### 1. 지표 계층: 새 kind·reason 과 0 시작

- 바꾸는 것: `TranscriptionMetrics` 에 버림 kind enum, `droppedText(kind, ms, traffic)`(ms ≤ 0 이면 무시), `reattachAbandoned(traffic)`(커밋 뒤에 센다, `sessionInterrupted` 와 같은 방식)를 더한다. `reattachCompleted` 의 reason 인자를 문자열 wire 로 일반화한다. `init` 의 0 시작에 새 kind 와 `abandoned·missed` 를 더한다.
- 검증: `./gradlew test --tests '*TranscriptionMetricsTest'` — 기동 직후 새 계열이 0 으로 보이고, 각 메서드가 `kind`·`reason`·`slo`·`traffic` 라벨로 늘어난다
- 되돌리기: 이 커밋만 revert 하면 된다. 호출하는 쪽이 아직 없다

### 2. 버려진 발화를 센다

- 바꾸는 것: `UtteranceAccumulator.accept` 가 낼 발화 없이 버린 확정 전 토큰의 구간 길이를 `AcceptResult` 에 담는다(`take` 와 같은 끝 배타 규칙). `UtteranceWriter.accept` 가 `discardedPartialMs` 를, `persist` 의 상한 초과가 버린 발화의 `endedAtMs - startedAtMs` 를 지표로 센다. ERROR 로그는 그대로 둔다.
- 검증: `./gradlew test --tests '*UtteranceAccumulatorTest' --tests '*UtteranceWriterTest'` — 상한 초과 시 길이만큼, 낼 발화 없이 버리면 구간만큼 늘고, 낼 발화가 있었으면 안 는다
- 되돌리기: 이 커밋만 revert 하면 1단계의 메서드가 호출 없이 남는다

### 3. 포기한 재연결을 센다

- 바꾸는 것: `CloseStaleTranscriptionSessionsService` 가 `TranscriptionMetrics` 를 받아 `interrupt` 가 true 일 때 `trafficOf(note.projectId)` 로 `reattachAbandoned` 를 부른다. 기존 시험의 생성자 호출을 맞춘다.
- 검증: `./gradlew test --tests '*CloseStaleTranscriptionSessionsService*'` — 닫힌 세션에서만 한 건, 창 안이거나 `interrupt` 가 false 면 0 건
- 되돌리기: 이 커밋만 revert 하면 된다

## 마지막 관문

`./gradlew spotlessCheck build` 를 3단계 뒤에 한 번 통째로 돈다. 이 레포는 CI 가 평소 테스트를 안 돌므로(`CI_TESTS` 변수) 로컬이 유일한 테스트다. PR 전에 Grafana 대시보드·알림 규칙 쿼리를 다시 읽어 PR 설명에 확인 결과를 적는다.

## 안 하는 것

- 목표 값 변경, web 비콘 수신, 대시보드·알람 수정, `observability.md`·`slo.md` 정의 문구 수정(사람의 docs PR).
- `OpenSessionTakeover` 경로의 창 만료 집계(spec 결정 4).
- `transcript_gaps` 행·전사 조회 응답의 변경.
