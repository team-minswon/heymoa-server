# 후방 의존 해소 — 전사 조회의 화자 분리 합성 · 임시 참여자 연동 — 구현 기록

- 이슈: APP-967 (PRO-57-I49). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I49-guest-link-and-transcript-view-edges.md`
- 기준: 프로젝트 브랜치 `d21e35c3`([APP-945]). 이동이 아니라 포트 도입이다

## 두 안의 비교와 선택

| | A. 소유하는 쪽 포트 + 아래/위가 구현 | B. 합성을 위 도메인으로 올림 |
|---|---|---|
| 전사 조회 | 전사가 `TranscriptDiarizationReader` 를 소유, `DiarizationViewHandler` 가 구현 | 응답 조립을 화자 분리·위 도메인(컨트롤러나 새 유스케이스)이 맡아 전사 결과에 화자 정보를 덧붙임 |
| 임시 참여자 연동 | 워크스페이스가 포트 둘을 소유, 노트·화자 분리가 구현 | 연동 유스케이스를 노트·화자 분리 위 도메인으로 올림 |
| 한 트랜잭션·순서 | 서비스 본문이 그대로라 보존 | 유스케이스가 옮겨지며 잠금·옮기기→지우기 코드가 이동 |
| 컨트롤러·계약 | 안 바뀜 | 컨트롤러 호출이 둘로 나뉘어 읽기 트랜잭션과 응답 조립 변경 |

**A 를 골랐다.** 연동은 되돌릴 수 없고 사후에 고칠 수 없어, 순서·트랜잭션이 담긴 서비스 본문을 한 줄도 옮기지 않는 쪽이 안전하다. 서비스는 같은 자리에서 같은 순서로 부르고 호출 대상만 포트가 된다. 이 레포의 기존 선례(`NoteDeletionGuard`)와도 같은 모양이다.

## 포트

| 포트(소유) | 메서드 | 구현 |
|---|---|---|
| `transcription/application/TranscriptDiarizationReader` | `of(noteId)` | `DiarizationViewHandler`(그대로, 인터페이스만 더함) |
| `workspace/application/GuestLinkNotePort` | `lockNotes`·`deleteParticipants`(삭제 뒤 flush 포함)·`linkParticipantsToAccount` | `note/application/GuestLinkNoteAdapter` |
| `workspace/application/GuestLinkSpeakerPort` | `repointSpeakers`(라벨+발화 지정 둘 다) | `diarization/application/GuestLinkSpeakerAdapter` |

## 순서·트랜잭션 보존

`LinkWorkspaceGuestService.invoke` 의 호출 순서는 그대로다: 계획(회의 잠금 → 임시 참여자 잠금 → 재판정) → `repointSpeakers`(벌크 UPDATE) → `deleteParticipants`(삭제 + flush) → `linkParticipantsToAccount` → 임시 참여자 삭제. 어댑터는 `@Transactional` 을 열지 않아 서비스의 한 트랜잭션에 참여한다. 삭제 id 가 비면 부르지 않는 가드도 그대로다.

## 변경

- 새 파일: 포트 3, 어댑터 2
- `GetNoteTranscriptService`·`LinkWorkspaceGuestService`·`WorkspaceGuestLinkHandler` 가 포트를 받는다. `DiarizationViewHandler` 는 생성자 그대로 인터페이스만 구현
- `WorkspaceGuestLinkHandlerTest`: 목 대상이 `NoteRepository` → `GuestLinkNotePort`, `findAllByIdInForUpdate` → `lockNotes`. 단언(횟수·순서)은 그대로
- `harness/rules/architecture.md`: 포트 예 한 줄 추가
- 허용 목록 `backward-imports.txt`: **5줄 삭제**(연동 서비스 3·핸들러 1·전사 조회 1), 더한 줄 없음. 남은 것은 Q 클래스(`q-join`)와 다른 이슈 몫

## 증거

- `rg -l 'import com[.]heymoa[.](note|diarization)' …/workspace/application`, `rg -l 'import com[.]heymoa[.]diarization' …/transcription/application` 결과 없음
- `./gradlew spotlessCheck build` 통과(`LinkWorkspaceGuestServiceIT`·`WorkspaceGuestControllerDocsTest`·전사 조회 문서화 테스트 포함)
- 계약 해시: `contract.sh compare` 차이 없음
- 테스트 목록: 기준에서 빠지거나 이름이 바뀐 것 0건(늘어난 것은 앞선 이슈의 테스트)
- 인벤토리: 차이는 새 빈 `guestLinkNoteAdapter`·`guestLinkSpeakerAdapter` 두 개(의도), 나머지는 프로젝트 브랜치 앞선 이슈의 차이
- 리스너 목록: `@Order` 표기 차이는 이 이슈 변경 없이도 나는 앞선 이슈(APP-993) 몫

## 남은 위험

- 충돌 가능 파일: `backward-imports.txt`(줄 삭제끼리), `architecture.md` 해당 줄
- `DiarizationViewHandler` 는 `@Transactional` 클래스라 인터페이스 주입도 같은 프록시를 쓴다(CGLIB). 다른 호출자(`agentdelegation`)는 구체 타입을 그대로 쓴다
