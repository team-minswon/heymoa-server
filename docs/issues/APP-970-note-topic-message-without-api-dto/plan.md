# 노트 토픽 메시지의 api 응답 DTO 의존 제거 — 구현 기록

- 이슈: APP-970 (PRO-57-I17). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I17-note-topic-without-api-dto.md`
- 기준: 프로젝트 브랜치 팁 `48b1cf04`. 메시지 형태·`asyncapi.yml`·REST 계약은 바꾸지 않았다

## 변경 목록

| 무엇 | 어디 |
|---|---|
| 와이어 JSON 고정 파일(이동 전 코드가 만든 값, 이벤트 12건) + 시험 | `src/test/resources/note-topic/messages.jsonl`, `NoteTopicMessageWireFixtureTest` (1차 커밋, 코드 변경 전) |
| 메시지 전용 중첩 타입 `ProposalChanged.Proposal`(+`Citation`)·`TranscriptAnalysisRunApplied.Range`·`MeetingAnalysisChanged.Region` — 필드 이름·순서·타입은 응답 DTO 와 같다 | `NoteTopicMessage.kt` |
| 이벤트의 도메인 값(Projection)에서 바로 만든다 | 각 중첩 타입의 `from` |
| `formatContextTimestamp` 를 `shared.application` 으로 옮기고 공개로 연다. REST 쪽(`TranscriptAnalysisRunRangeResponse`)도 같은 함수를 부른다 | `shared/application/ContextTimestamp.kt` |
| `TranscriptAnalysisApplyStatus` 를 `shared.domain` 으로 옮기고 `from(TranscriptAnalysisRunStatus)` 를 둔다 | REST 응답과 메시지가 같은 enum·같은 변환을 쓴다 |
| 구현체 전수 소스 스캔 시험 | `NoteTopicEventCoverageTest` |
| 허용 목록 | `realtime-violations.txt` 7줄(I17) 삭제, `backward-imports.txt` 같은 7줄 삭제 |
| 규칙 문서 | `harness/rules/architecture.md` 에 메시지 전용 타입·고정 파일·전수 시험 한 문단 |

## 판단 근거

- 이벤트별 선택: 메시지 전용 타입을 **메시지 안에** 둔다(중립 위치에 응답 형태를 공유하는 타입을 따로 두지 않는다). REST 응답과 메시지가 갈라질 자유가 생기지만, 갈라지면 고정 파일 시험이 깨지므로 형태 변경은 계약 변경으로 드러난다. 시각 서식과 `ApplyStatus`(enum + 변환)만 두 쪽이 공유해 중립 위치로 내렸다.
- `ProposalRevisionResponse` 와의 형태 일치는 `NoteTopicEventListenerTest` 가 두 쪽 JSON 문자열을 맞대 지킨다.
- `NoteTopicWebSocketDocsTest`·`NoteTopicEventListenerTest` 의 기대 값은 타입 이름만 새 중첩 타입으로 바꿨다(값·단언 동일). 같은 이유로 `ExposedEnumContractTest` 는 import 한 줄.
- `realtime-owned.txt` 는 단순 이름 키라 손대지 않았다. `ContextTimestamp.kt`·`TranscriptAnalysisApplyStatus.kt` 는 소속 목록에 없어 커널로 계산된다.

## 증거

- 고정 파일 시험: 이동 전 코드에서 통과(1차 커밋), 이동 후 직렬화·역직렬화 모두 통과
- `rg -l 'import com[.]heymoa[.][a-z]+[.]presentation[.]api' src/main/kotlin/com/heymoa/note/presentation/ws` 결과 없음
- 계약 해시: 이동 전(1차 커밋)과 이동 후 `contract.sh compare` 동일(기준 `baseline/contract.sha256` 와도 동일)
- 전수 시험: 합성 소스로 빠진 구현체 이름(`BEvent`)을 내는지 시험하고, 실제 소스에서는 `withClue` 로 `변환부에 없는 노트 토픽 이벤트: [...]` 를 낸다

## 남은 위험·충돌 가능 파일

- 충돌 가능: `harness/rules/architecture.md`(문단 추가), `boundary/*.txt`(줄 삭제), `NoteTopicEventListener.kt` import 블록
- 전수 시험은 선언 머리를 정규식으로 읽는다. 구현체를 `typealias`나 익명 객체로 만들면 못 본다(지금 없음).
