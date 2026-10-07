# 이벤트 타입의 공용 위치 이동 — 구현 기록

- 이슈: APP-984 (PRO-57-I09). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I09-event-types-to-shared.md`, 방법은 같은 폴더 위 `docs/architecture.md`(이벤트 타입은 공용에 두고 리스너는 반응하는 쪽에 둔다)
- 기준: 프로젝트 브랜치 `pro-57/하나의-boot-안에서-ws와-api-경계-분리`(APP-981 `com.heymoa.shared` 포함). 처리 시점·아웃박스는 안 건드렸다
- 변경은 파일 이동(`git mv`)과 `package`·`import` 줄, 허용 목록 5줄 삭제, 규칙 문서 한 문단, 그리고 아래 두 곳의 분리뿐이다

## 위치 — `com.heymoa.shared`

```
shared/application/event/   NoteTopicEvent · 이벤트 4종
shared/application/dto/     이벤트가 싣는 투영 4종
shared/domain/             이벤트가 쓰는 열거형 · 값 객체
```

## 옮긴 타입 (rename 18파일 + 갈라낸 새 파일 2)

| 타입 | 출발 | 도착 |
|---|---|---|
| `MeetingAnalysisChangedEvent` | `analysis.application.dto` | `shared.application.event` |
| `ProposalChangedEvent` · `RelationChangedEvent` · `TranscriptAnalysisRunAppliedEvent` | `proposal.application.dto` | `shared.application.event` |
| `NoteTopicEvent`(기반 타입) | `note.application.event` | `shared.application.event` |
| `MeetingAnalysisFlow` | `analysis.application.dto` | `shared.application.dto` |
| `ProposalRevisionProjection` · `ProposalCitationProjection` · `TranscriptAnalysisRunRangeProjection` | `proposal.application.dto` | `shared.application.dto` |
| `MeetingAnalysisFlowStatus` · `MeetingAnalysisRegion` · `MeetingAnalysisRegionState` | `analysis.domain` | `shared.domain` |
| `ProposalKind` · `ProposalStatus` · `ProposalCloseReason` · `ProposalOperationKind` · `ProposalRevisionSource` · `TranscriptAnalysisRunStatus` · `CitationRole` | `proposal.domain` | `shared.domain` |
| `RelationKey` | `proposal.domain` | `shared.domain` |

payload 폐포는 `NoteTopicMessage`·리스너가 쓰는 이벤트 4종에서 따라가며 잡았다. 열거형은 모두 `com.heymoa` 를 import 하지 않아 그대로 옮겨진다.

## 판단 근거

- **`NoteTopicEvent` 위치**(이슈가 이 이슈에서 정하라고 한 것). `shared` 의 이벤트가 이 인터페이스를 구현하고 `shared` 는 도메인을 import 할 수 없으므로 `shared.application.event` 로 옮겼다. 인터페이스 하나뿐이라 `note/application/event/NoteTopicEvent.kt` 에서 갈라 새 파일로 두었다(rename 이 안 남는 둘 중 하나, 다른 하나는 `RelationKey`: 함수를 덜어내 유사도가 절반 아래다). 노트 이벤트(`NoteMeetingStartedEvent` 등)와 `NoteMeetingStateEvent` 는 `note` 소유라 그 파일에 남고 `shared` 의 `NoteTopicEvent` 를 import 한다
- **`RelationKey.open(events)` 를 `RelationEvent.open(events)` 로** — `RelationKey` 가 `RelationEvent` 엔티티를 참조하면 엔티티가 `shared` 로 끌려온다. 노트 토픽 쪽이 쓰는 것은 키 값 셋뿐이라 값 객체는 데이터 클래스만 남기고 접기 함수는 `RelationEvent` 의 companion 으로 옮겼다. 본문은 그대로이고 호출 지점은 `ReadNoteRelationsHandler` 한 곳, 시험은 `RelationKeyTest` 한 곳이다. 시험 클래스 이름(`RelationKeyTest`)은 테스트 목록 키가 바뀌지 않게 두었다
- 리스너(`NoteTopicEventListener`)는 `note` 에 그대로다(반응하는 쪽). 이벤트 발행 지점도 그대로다
- 로거를 선언한 클래스는 옮기지 않았다(옮긴 파일에 로거 없음)
- 메시지(`NoteTopicMessage`)의 `analysis`·`proposal` **presentation.api.dto** import(응답 DTO)는 이 이슈의 범위가 아니다. 완료 기준이 `application`·`domain` 만 막고 있고 응답 DTO 는 I17 의 몫이다 — 허용 목록에 남아 있다

## 문자열 참조 점검

- `rg '"[^"]*com\.heymoa\.' src/main`: 옮긴 타입을 전체 이름으로 적은 곳은 없다(JPQL 의 `com.heymoa.shared.domain.TranscriptionSession*` 는 APP-981 에서 이미 옮긴 타입이다)
- `@Convert`·`select new`·직렬화 타입 이름 문자열·`.sql`·`.yml` 리소스에 옮긴 타입의 패키지 이름은 없다. 열거형은 `@Enumerated(STRING)` 이름이라 패키지와 무관하다
- `NoteTopicMessage` 는 `@JsonTypeInfo(NAME)` 이고 이벤트 타입은 직렬화되지 않는다(Valkey 로 가는 것은 메시지)

## 완료 기준 증거

| 기준 | 증거 |
|---|---|
| I05 기준선 테스트가 같은 결과 | `EventListenerTimingBaselineTest` 통과. 키가 클래스·이벤트의 단순 이름이라 기준 파일을 고치지 않았다 |
| 허용 목록에서 이벤트 타입 항목이 빠진다 | `backward-imports.txt` 49 → 44줄(아래) |
| 옮긴 이벤트·payload 가 `analysis`·`proposal` 을 import 하지 않는다 | `rg 'import com[.]heymoa[.](analysis\|proposal)' src/main/kotlin/com/heymoa/shared` → 결과 없음 |
| 노트 토픽 리스너·메시지가 `analysis`·`proposal` 의 `application`·`domain` 을 import 하지 않는다 | `rg -l 'import com[.]heymoa[.](analysis\|proposal)[.](application\|domain)' src/main/kotlin/com/heymoa/note/presentation/ws` → 결과 없음 |
| 기준선 대조 | 아래 |

## 허용 목록 변화

`backward-imports.txt` 49줄(`import` 38 + `q-join` 11)에서 `import` 5줄을 지워 **44줄**. 더한 줄은 없다.

| 파일 | 지운 줄 |
|---|---|
| `NoteTopicEventListener.kt` | `MeetingAnalysisChangedEvent` · `ProposalChangedEvent` · `RelationChangedEvent` · `TranscriptAnalysisRunAppliedEvent` (4) |
| `NoteTopicMessage.kt` | `MeetingAnalysisFlowStatus` (1) — APP-981 이 I09 의 몫으로 남긴 것 |

`entity-declarations.txt` 는 안 바뀐다(옮긴 파일에 엔티티·임베더블 없음). `BoundaryRuleTest` 에서 새 후방 import 없음.

## 기준선 대조 (기준 커밋 `c0c98a8a`)

`./gradlew spotlessCheck build` BUILD SUCCESSFUL (전체 테스트 실행 5분 26초, `TranscriptionDrainSchedulerTest` 실패 없음). 기준 대조는 `docs/issues/APP-944-…/` 스크립트로 했다.

- `test-results.sh compare`: 기준 대비 **빠지거나 이름이 바뀐 줄 0**. 늘어난 줄 30건은 이 프로젝트 브랜치가 이미 가진 APP-969·964·946 의 시험이다(`EventListenerTimingBaselineTest` 8, `BoundaryRuleTest` 10, `RepoLayoutTest` 7, 롤백 시험 추가분 `ApplyLateMeetingRelationsHandlerIT` 2·`CreateDiarizationJobOnMeetingEndIT` 2·`RevokeAgentDelegationsOnMembershipEndedIT` 1·`RevokeToolConnectionsOnMembershipEndedIT` 1). 이 이슈가 더하거나 바꾼 시험은 없다
- `listeners.sh compare`: 차이 없음 (리스너·발행·afterCommit 목록이 단순 이름 키라 이동에 불변)
- `inventory`: `build/baseline/inventory.txt` 와 `baseline/inventory.txt` 가 `cmp` 동일, `inventory.sh compare` 차이 없음
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음(openapi3 `2f7b0792…`, asyncapi `56b8892c…`)
- 주의: `inventory.sh compare` 와 `contract.sh build`(`clean`)가 `build/test-results` 를 지우므로 `test-results.sh compare` 를 먼저 돌렸다

## 형제 이슈와 충돌 가능 파일

APP-988(common 해체 1)·APP-994(노트 접근 프로젝트 포트)가 다른 워크트리에서 진행 중이다. 이 이슈는 그 범위 밖 파일을 건드리지 않았고, 겹칠 만한 파일은 다음이다.

- `harness/rules/architecture.md` — 세 이슈 모두 `shared` 절을 고친다. 병합 때 문단 단위로 합친다
- `src/test/resources/boundary/backward-imports.txt` — 994 도 줄을 지운다. 줄 단위 삭제라 같은 줄이 아니면 충돌하지 않는다
- `NoteTopicEventListener.kt`·`NoteTopicMessage.kt`·`ProposalChangedEvent` 등 이벤트 import 줄 — 988 이 `common` 예외·열거형 import 를 옮기며 같은 파일의 다른 import 줄을 고칠 수 있다. 줄 충돌이면 import 정렬만 다시 하면 된다
- 이동 대상 타입(`ProposalKind` 등)을 옛 패키지에서 import 하는 병행 변경은 컴파일이 깨진다 — 병합 시 import 한 줄

## 남은 위험

- `shared.application.dto` 가 도메인 투영 4종을 갖게 됐다. `ProposalRevisionProjection` 이 커지면 I14·I17 이 읽기 포트로 다시 정리할 수 있다. 패키지만 바꾸는 이동이다
- `RelationKey.open` 을 `RelationEvent.open` 으로 옮겨 호출 이름이 바뀌었다(동작 불변, 시험 통과). 병행 브랜치가 `RelationKey.open` 을 부르면 컴파일이 깨진다
- 메시지의 응답 DTO(`proposal.presentation.api.dto`·`analysis.presentation.api.dto`) 의존은 남아 있다 — I17
