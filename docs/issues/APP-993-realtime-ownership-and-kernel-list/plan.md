# realtime 소속 판정과 공용 커널 목록 — 구현 기록

- 이슈: APP-993 (PRO-57-I29). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I29-realtime-ownership-split.md`, 소속 표는 같은 폴더 위 `docs/architecture.md` 의 「api 와 realtime 의 소속」
- 기준 커밋: `057155d4`(프로젝트 브랜치 팁, APP-996). 모듈 이동·패키지 이름 변경·로거 클래스 이동·허용 목록 항목 해소는 하지 않았다. main 소스는 `TranscriptionWaits.kt` 세 줄(`internal` 제거)뿐이다

## 변경

| 파일 | 무엇 |
|---|---|
| `src/test/kotlin/com/heymoa/support/RealtimeOwnershipRuleTest.kt` | Kotest 단위 테스트(컨텍스트 없음). 소속 목록·침범·금지 의존 규칙 셋과 커널 계산·출력 |
| `src/test/resources/boundary/realtime-owned.txt` | realtime 소속 파일의 단순 이름 44개 |
| `src/test/resources/boundary/realtime-violations.txt` | 소속·커널 파일의 금지 import 7줄 + 끊는 이슈 |
| `src/main/.../transcription/application/TranscriptionWaits.kt` | `drainBudget`·`drainSpreadMs`·`millisSince` 를 `internal` → 공개 |
| `harness/rules/architecture.md` | 위 테스트 한 단락 |

## 판정 방법

1. 진입점(seed): 전사 STOMP(`transcription/presentation/ws/**`), 노트 토픽(`note/presentation/ws/**`), 리스·드레인 스케줄러·음성 저장소 워밍업, 리스 스케줄러 설정, Soniox·ECS 클라이언트. 소스 텍스트에서 파일 → 파일 참조 그래프를 만든다: import 줄 + 같은 패키지·와일드카드 import·전체 이름 표기로 쓴 최상위 선언 이름(주석은 안 읽는다)
2. 후보 = seed 에서 참조를 따라간 폐포(금지 대상은 따라가지 않는다: 분석·프로젝트·제안·화자 분리·인증·연동·에이전트 패키지, `presentation/api`, `common/presentation`). 123개
3. 후보가 아닌 파일이 쓰는 후보를 공용으로 내리고, 내린 파일이 쓰는 후보도 따라 내리기를 되풀이했다 — 69 → 5 → 5 → 0. 남은 44개가 realtime 소속이고 seed 는 하나도 안 내려갔다
4. 커널 = 소속 파일의 폐포에서 소속 파일을 뺀 것. **79개**(`build/boundary/realtime-kernel.txt`, 테스트가 매번 쓴다). 판정 도구(파이썬 스크래치)와 테스트의 Kotlin 구현이 같은 44·79 를 냈다

realtime 에서만 쓰는 스트림 내부 클래스는 전부 소속이다: `ChunkRouter`·`DurableAudioWriter`·`HandoverReceiver`·`HandoverSender`·`LateUtterancePolicy`·`PersistTranscriptSegmentHandler`·`SonioxBranch`·`TranscriptGapRecorder`·`TranscriptionAttachment`·`TranscriptionAttachmentSink`·`TranscriptionHandoverHandler`·`TranscriptionStreamHandler`·`UtteranceWriter`·`StreamClock`·`UtteranceAccumulator`·`application/dto` 의 `HandoverCut`·`PersistTranscriptSegmentCommand`·`TranscriptSegmentResult`·`TranscriptionStreamEvent`. 공용으로 내려간 것은 소속 밖 참조자가 있는 파일과 그 파일이 쓰는 파일뿐이다(아래 표).

### 공용으로 내려간 전사·노트 파일과 소속 밖 참조자 (일부)

| 파일 | 소속 밖 참조자 |
|---|---|
| `TranscriptionWaits` | `OpenTranscriptionSessionCleanupHandler` |
| `AudioIngestHandler` | `AssembleDiarizationJobService`·`CloseStaleTranscriptionSessionsService`·`OpenTranscriptionSessionCleanupHandler` |
| `TranscriptionSessionLifecycleHandler` | `AudioIngestHandler`(내려간 파일이 쓴다) |
| `NoteSessionLock` | `CloseStaleTranscriptionSessionsService`·`SettleTimedOutMeetingAudioHandler` |
| `TranscriptionMetrics`·`TranscriptionProperties` | `AudioIngestHandler`·`CloseStale…`·`InterruptOpen…`·`SettleTimedOut…`·S3 병합 저장소 |
| `Note`·`NoteRepository`·`NoteAccessHandler`·`NoteDeletionGuard`·`NoteNotFoundException`·`MeetingStatus`·`RecordingSeal`·`EndBlock` | REST 서비스·분석·화자 분리 등 다수 |
| `TranscriptionSession`·`TranscriptionSessionRepository`·`TranscriptSegment(Repository)`·`AudioObject(Repository·Store)`·`TranscriptGap(Repository)` 과 도메인 값(`CaptureContract`·`MeetingAxis`·`ChunkSeqCoverage`·`SessionAudioBuffer`·`HandoverSplice`·`TranscriptToken`) | REST 서비스·화자 분리·분석 |
| 전사 예외 넷·`dto` 의 `AttachedTranscriptionSession`·`CompleteResult`·`HandoverCutCause`·`LeaseState`·`ReconnectReport`·`SealCause`·`TranscriptionSessionRef` | `GlobalExceptionHandler`·`TranscriptionSessionLifecycleHandler`·`TranscriptionMetrics` |

나머지 커널(`shared/**` 25개, `common` 5개, `workspace` 4개 등)은 이미 공용 위치이거나 영속·감사 기반 타입이다. 전체 79개는 `build/boundary/realtime-kernel.txt` 가 낸다. `NoteTopicEvent` 가 `note/application/event` 와 `shared/application/event` 두 곳에 있는 것은 APP-984 이동 중간 상태이고 둘 다 커널이다.

한 파일에 소속이 갈리는 선언이 섞인 곳은 없었다. 그래서 파일을 가르거나 값을 옮기지 않았다.

## 규칙 테스트

규칙 이름은 실패 출력에 그대로 나온다: `realtime 소속 목록` · `realtime 소속 침범` · `realtime 금지 의존` · `허용 목록 낡은 항목`.

- 단순 이름이 키라서 패키지가 바뀌어도 같은 목록이다. 목록은 소속 파일만 담고 커널은 담지 않는다 — 병행 이슈(I08·I09·I10·I16·I17·I18·I20·I50)가 병합될 때마다 어긋나기 때문이다
- 금지 의존은 import 줄만 본다. 허용 7줄: `NoteTopicEventListener`·`NoteTopicMessage` → 분석·제안 REST 응답 DTO 7줄(I17) (`TranscriptionMetrics` → `ProjectRepository` 1줄은 APP-943 이 해소해 rebase 때 지웠다). I08·I09 는 이 시점에 걸리는 줄이 없다
- 이 테스트와 목록은 I31 이 realtime 소속 파일을 모듈로 옮길 때 철거한다(금지 패키지 규칙은 모듈 경계 규칙 테스트 I23 으로 옮겨 남긴다)

## 완료 기준 증거

| 기준 | 시험 | 결과 |
|---|---|---|
| 목록 항목이 실제 파일 | 테스트 `realtime 소속 목록` | 44개 모두 파일 1개씩, 단순 이름 중복 없음 |
| 목록 밖 파일이 목록의 파일을 참조하면 파일·규칙 이름 출력 | `transcription/application/ZzIntruder.kt`(`ChunkRouter` 를 이름으로만 참조)를 임시로 추가 | `realtime 소속 침범` 실패, 메시지에 파일 이름. 되돌렸다 |
| 새 금지 import 를 더하면 실패 | `SonioxBranch.kt` 에 `import com.heymoa.analysis.domain.AnalysisJobStatus` 임시 추가 | `realtime 금지 의존` 실패. 되돌렸다 |
| 현재 금지 import 가 모두 허용 목록에 있다 | 같은 테스트의 두 번째 `it` | 7줄 일치, 낡은 항목 없음 |
| 커널 출력 | 테스트가 표준 출력과 `build/boundary/realtime-kernel.txt` 에 79개 | 스크래치 판정 도구의 결과와 diff 없음 |

### `internal` 선언 대조

소스 전체의 `internal` 선언 30개 이름을 소속(R=realtime 소속, K=커널, O=그 밖)으로 분류해, 선언과 사용 파일 가운데 한쪽이 R 이고 소속이 다른 것을 찾았다.

| 선언 | 선언 소속 | 사용 소속 | 처리 |
|---|---|---|---|
| `TranscriptionWaits.drainBudget`·`drainSpreadMs` | K | R(`TranscriptionStreamHandler`) | 공개로 열었다 |
| `millisSince` | K | R(`TranscriptionAttachment`·`HandoverSender`·`TranscriptionStreamHandler`), O(`OpenTranscriptionSessionCleanupHandler`) | 공개로 열었다 |
| `formatContextTimestamp`(`proposal/presentation/api/dto/ContextTimestamp.kt`) | O(api) | R(`NoteTopicEventListener`) | 이 이슈 범위 밖. I17 이 중립 위치로 옮기며 공개로 연다(docs architecture 의 노트 토픽 절) |
| `NoteTopicMetrics` 의 `gauge`·`classify`(companion 멤버) | R | 이름이 같은 다른 메서드를 쓰는 O 파일 | 오탐. 같은 파일 안에서만 쓴다 |

나머지 `internal` 선언은 사용 파일이 선언과 같은 소속이다. 이동 전 테스트만 쓰는 `internal` 은 I22 의 방침을 따르며 이 이슈가 건드리지 않았다. **I22 가 정한 「되돌릴 목록」에 위 세 선언을 적어야 한다** — 그 문서는 이 레포가 아니라 I22 의 계획 폴더에 있다(이 워크트리에 없다).

## 기준선 대조

아래 「빌드·기준선」 절. 로직 변경은 `internal` 제거 세 줄뿐이라 계약·리스너·인벤토리는 같아야 한다.

## 범위 판단 · ③설계와 달라진 것

- 판정 알고리즘을 이슈 문장대로 구현했다. 다른 점은 둘이다. (1) 주석(KDoc)의 이름은 참조로 세지 않는다 — 컴파일 의존이 아니라서다. 그래서 `HandoverSender` 같은 KDoc 속 `[TranscriptionWaits.x]` 링크는 소속 침범으로 안 걸린다. (2) 금지 의존은 import 줄만 본다 — 이슈가 「import」라고 적었고, 이름 참조로만 금지 패키지를 쓰려면 같은 패키지여야 해서 소속 파일에는 없다
- `common/presentation` 을 금지 대상(api 소속)에 넣었다. 이슈의 「api 소속 파일(REST 컨트롤러·응답 DTO)」보다 넓지만 architecture 의 소속 표(프레젠테이션 공용 = api)와 같다. 현재 걸리는 줄은 없다
- `TranscriptionWatchdogScheduler`·`SettleTimedOutMeetingAudioScheduler` 는 seed 가 아니다. 이슈가 realtime 스케줄러로 적은 것은 리스·드레인·워밍업이다(워치독은 소속 표의 「나머지 스케줄러」 쪽)

## 남은 위험 · 충돌 가능 파일

- 형제 이슈가 새 파일이나 참조를 더하면 `realtime 소속 침범` 이 빨개질 수 있다. 병합 순서는 늦게 들어가는 쪽이 목록을 맞춘다(목록에서 지우면 커널로 계산된다)
- 이름 참조는 최상위 선언 기준이다. 같은 패키지 안의 멤버·타입 추론·`typealias` 로만 생기는 의존은 못 본다(공용 계층 컷의 단독 컴파일이 잡는다)
- 충돌 가능: `harness/rules/architecture.md`(단락 추가), `TranscriptionWaits.kt`. 허용 목록 파일은 새 파일이라 겹치지 않는다. `BoundaryRuleTest` 와 그 목록은 건드리지 않았다

## 빌드·기준선 (2026-10-07, 기준 `057155d4` + 이 이슈)

- `./gradlew spotlessCheck build` 통과(두 번, 4분 49초·5분 8초). 불안정 시험 실패 없음
- `test-results.sh compare`(clean 전에): 빠지거나 바뀐 줄 0, 늘어난 줄만 있다. 늘어난 것은 이 이슈의 `RealtimeOwnershipRuleTest` 8건과 이 브랜치가 이미 가진 선행 이슈(APP-964 `BoundaryRuleTest` 등, 롤백 통합 시험 등)의 시험이다
- `listeners.sh compare`: 차이 없음
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음, 종료 0
- `inventory.sh compare`: 차이 한 줄 — `beans` 에 `projectReaderImpl ProjectReaderImpl` 가 늘었다. 이 브랜치 선행 이슈(APP-994 의 `ProjectReader` 구현)의 빈이고 이 이슈는 빈을 만들지 않았다. 기준선 파일은 건드리지 않았다
- 주의: `contract.sh build` 는 `clean` 을 돌려 `build/test-results` 를 지운다. `test-results.sh compare` 를 먼저 돌려야 한다
