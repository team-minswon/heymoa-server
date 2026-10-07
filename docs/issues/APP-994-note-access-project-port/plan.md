# 노트 접근 확인의 프로젝트 의존 제거 — 프로젝트 조회 포트 — 구현 기록

- 이슈: APP-994 (PRO-57-I11). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I11-access-check-ports.md`, 「도메인 의존을 푸는 네 가지 방법」 3번(포트)은 같은 폴더 위 `docs/architecture.md`
- 기준: 프로젝트 브랜치 `ddcf1113`([APP-981]). 이동이 아니라 코드 변경이다

## 포트와 값

| 타입 | 위치 | 비고 |
|---|---|---|
| `ProjectReader.findById(id): ProjectView?` | `shared/application/` | 읽기 전용 포트. 잠그지 않는다 |
| `ProjectView(id, workspaceId, name, approvalVersion)` | `shared/domain/` | 엔티티가 아니라 값만 |
| `ProjectReaderImpl` | `project/infra/persistence/` | `ProjectJpaRepository` 로 읽어 값으로 옮긴다. 빈은 하나 |

**담은 항목은 세 호출 측의 사용처를 확인해 정했다.**

| 호출 측 | 읽는 것 | 이 이슈에서 |
|---|---|---|
| 노트 응답 조립(`NoteResult.from`) | `workspaceId`, `name` | 전환 |
| 노트 접근 확인 → 참여자·게스트 서비스·`NoteParticipantJoinHandler`·`ReplaceNoteParticipantsService` | `workspaceId` | 반환 타입만 바뀜 |
| 전사 지표(`TranscriptionMetrics`, I12) | `workspaceId` | 안 함(`ProjectRepository` 그대로) |
| 분석 입력 조립(`ReadMeetingAnalysisSourceHandler`, I14) | `workspaceId`, `approvalVersion` | 안 함 |

`id` 는 읽는 곳이 지금 없지만 값이 자기 식별자를 모르면 쓰기 어색해 넣었다. `description`·`descriptionRevision` 은 읽는 곳이 없어 뺐다. I12·I14 가 더 필요로 하면 그때 더한다.

## 변경

- `NoteAccessHandler`: `ProjectRepository` → `ProjectReader`. `requireProjectMember`·`requireNoteProjectForUpdate`·`NoteWithProject.project` 의 타입이 `Project` → `ProjectView`. **노트를 먼저 잠그고(`findByIdForUpdate`) 그다음 프로젝트를 읽는 순서는 그대로다.** 멤버십 검증도 그대로
- `NoteResult.from`: `Project` → `ProjectView`
- 테스트 스텁 값(`mockk<Project>`)을 `ProjectView` 로 바꿨다. 단언은 안 바꿨다. `NoteAccessHandlerTest` 는 `ProjectRepository` 목을 `ProjectReader` 목으로 바꿨다
- `harness/rules/architecture.md`: 「도메인 사이 후방 의존을 끊는 포트는 구현이 하나여도 둔다」 예외와 `shared` 구조 줄 갱신. 어긋나는 다른 규칙 문장은 없었다(`rg '구현이 둘|둘 이상' harness` 로 확인)
- `BoundaryRuleTest` 허용 목록 `backward-imports.txt`: **3줄 삭제**, 더한 줄 없음

## 호출자는 안 건드렸다

`requireNoteWithProject`·`…ForUpdate` 를 destructuring 하는 `GetNoteService`·`UpdateNoteService`·`EndMeetingService`, `.project.workspaceId` 를 읽는 `AssigneeHandler` 는 필드 이름이 같아 컴파일된다. 잠금 변종은 포트화하지 않았다(범위 밖).

## 증거

| 완료 기준 | 결과 |
|---|---|
| `rg -l 'import com[.]heymoa[.]project' src/main/kotlin/com/heymoa/note/application` | 결과 없음 |
| 허용 목록 | 노트 → 프로젝트 `application`·`dto` 줄(`NoteAccessHandler` 2, `NoteResult` 1) 삭제. 남은 노트 → 프로젝트 항목은 `q-join NoteQueryDaoImpl … QProject` 하나 |
| 노트 접근 확인을 쓰는 기존 테스트 | `./gradlew spotlessCheck build` 통과(두 번, 5m02s·3m34s) |
| 기준선 | 아래 |

기준선 대조(`docs/issues/APP-944-…/`):

- 계약 해시: `openapi3.yml`·`asyncapi.yml` 모두 **차이 없음**(`clean test --tests '*DocsTest' openapi3` 후 `contract.sh hash`)
- 리스너: 차이 없음
- 인벤토리: 차이는 `projectReaderImpl ProjectReaderImpl` 한 줄 추가 — 새 빈이라 의도한 것
- 테스트 목록: 기준에서 빠지거나 이름이 바뀐 것 0건, 늘어난 것 31건(`BoundaryRuleTest` 10, `EventListenerTimingBaselineTest` 8, `RepoLayoutTest` 7, `ApplyLateMeetingRelationsHandlerIT` 2, `CreateDiarizationJobOnMeetingEndIT` 2, `RevokeAgentDelegationsOnMembershipEndedIT`·`RevokeToolConnectionsOnMembershipEndedIT` 각 1). 모두 프로젝트 브랜치의 앞선 이슈(APP-946·964·969)가 더한 테스트이고 이 이슈는 테스트를 더하지 않았다
- 문자열 전체 이름: `rg '"[^"]*com\.heymoa\.' src/main` 에서 `Project`·`NoteAccessHandler`·`NoteResult` 를 가리키는 문자열 없음. 로거 선언 클래스 이동 없음

**간헐 실패.** `TranscriptionDrainSchedulerTest` 가 `clean openapi3`(전체 test 포함) 한 번에서 실패했고, 단독 3회 재실행은 3회 통과(16s·9s·12s). 다른 한 번은 `AudioIngestHandlerTest`(`기다리는 동안 앞선 스레드가 DB 에 못 닿았으면 다시 두드리지 않는다`)가 부하 중 실패했다 — 이 이슈가 건드리지 않은 시간 의존 테스트이고 전체 `build` 는 두 번 모두 통과했다. 새 간헐 실패 후보로 기록만 하고 `flaky.txt` 에 더하지 않았다.

## 충돌이 날 만한 파일

프로젝트 브랜치는 이미 APP-984·988 로 앞서 있다(`origin/pro-57/…` = `11491531`). 이 브랜치와 겹치는 파일은 **둘뿐이다**.

- `src/test/resources/boundary/backward-imports.txt` — 줄 삭제끼리라 병합이 쉽다. 병합 뒤 `BoundaryRuleTest` 가 낡은 줄을 잡는다
- `harness/rules/architecture.md` — 인터페이스 문장 아래 한 줄과 `shared` 트리 두 줄

`NoteAccessHandler`·`NoteResult` 의 import 줄을 APP-984·988 이 건드리지는 않았다(겹치는 파일 없음).

## 남은 위험

- `ProjectReaderImpl.findById` 는 `ProjectJpaRepository` 를 직접 읽는다. 영속성 컨텍스트 안에서는 같은 엔티티를 1차 캐시에서 읽으므로 이전 `ProjectRepository.findById` 와 읽는 값이 같다. 값 객체는 복사본이라 이후 프로젝트 변경이 반영되지 않는다 — 노트 쪽은 읽고 바로 쓰는 값이라 문제가 없다
- 전사 지표·분석 입력 조립은 아직 `ProjectRepository` 를 직접 import 한다(`backward-imports.txt` 에 그대로). I12·I14 가 같은 포트를 쓴다
