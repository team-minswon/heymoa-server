# 영속 분리 1 — 녹음 세션·펜싱·핸드오버·조회 투영 — 구현 기록

- 이슈: APP-976 (PRO-57-I38). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I38-persistence-split-transcription-session.md`
- 규약은 APP-949(알림)가 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·명시 `save`). 스키마·마이그레이션·API 변경 없음

## 변경 목록

| 대상 | 변경 |
|---|---|
| `core` `transcription/domain/TranscriptionSession.kt` | JPA 를 모르는 순수 모델. 임대·펜싱·핸드오버 판정 메서드는 그대로 두고 어노테이션만 벗겼다. `id`·`createdAt`·`updatedAt` 은 저장 전 null, `restore(...)` 로 되살린다. 캡처 원점·`handover*` 는 `val`(읽기만) |
| `persistence` `TranscriptionSessionEntity` | `@Entity`·`@Table("transcription_sessions")`·`@Tsid`. 읽기 전용 열은 `insertable = false, updatable = false` 그대로. `reflect` 는 쓸 수 있는 15개 열만 옮긴다 |
| `TranscriptionSessionJpaRepository` | `JpaRepository<TranscriptionSessionEntity, …>`. JPQL 의 엔티티 이름만 `TranscriptionSessionEntity` 로. 조건부 UPDATE(`renewLease`·네이티브 핸드오버 갱신)와 `@Modifying(clearAutomatically)` 는 그대로 |
| `TranscriptionSessionRepositoryImpl` | `save`(id 없으면 `from`, 있으면 읽어서 `reflect`)·조회 5곳이 `toDomain()` 으로 돌려준다 |
| `AudioObjectJpaRepository`·`TranscriptGapJpaRepository` | JPQL 의 `TranscriptionSession` → `TranscriptionSessionEntity` |
| `NoteQueryDaoImpl`·`AgentMeetingQueryDaoImpl`·`InternalTranscriptSyncQueryDaoImpl` | `QTranscriptionSession` → `QTranscriptionSessionEntity`(persistence 의 KSP) |
| 서비스(아래 표) | 변경 감지에 기대던 곳에 `save` 명시 |
| 테스트 | `TranscriptionSessionStore`(testFixtures) 하나로 준비·확인 코드가 모델을 저장·조회. Spring Data 저장소를 직접 부르던 20개 파일은 타입만 바뀜. 단언 0 변경 |
| 규칙 테스트 목록 | `entity-declarations.txt` 1줄 삭제(`transcription/domain/TranscriptionSession.kt`). `common-ownership.txt`·`core-infra-imports.txt` 는 안 건드림(새 common 파일 없음) |
| `harness/rules/architecture.md` | 「엔티티는 스스로를 지킵니다」에 조건부 갱신이 있는 애그리거트의 세 점 추가 |

## 변경 감지에 기대던 지점 — 목록과 처리

모델은 영속 컨텍스트에 붙어 있지 않으므로 아래를 전부 명시 `save` 로 바꿨다(위치는 `TranscriptionSessionLifecycleHandler` 등의 메서드).

| 위치 | 전 | 후 |
|---|---|---|
| `attach` → `activate` | `session.activate` 뒤 `findEarliestStartedAt`(JPQL) 앞의 자동 flush 가 시작 시각을 썼다 | `activate` 직후 `save`(같은 순서 유지) |
| `attach` | `session.attach` 뒤 `acceptHandover`(네이티브 UPDATE) 앞의 자동 flush 가 에포크·리스를 썼다 | `attach` 직후 `save` — 조건부 UPDATE **앞** |
| `attach` → 만료된 READY | `interrupt` 한 채 예외를 던지는데 `noRollbackFor` 라 커밋 때 변경 감지가 썼다 | 던지기 **전에** `save` |
| `sealAudio` | `recordAudio`·`recordFinalChunkSeq` 가 커밋 때 반영 | 두 호출 뒤 `save`(이벤트 발행 전) |
| `resealClosed` | `recordAudio` | 뒤에 `save` |
| `complete`·`interrupt` | 상태 변경이 커밋 때 반영 | 뒤에 `save`(이벤트 발행 전) |
| `InterruptOpenTranscriptionSessionHandler.interrupt` | 봉인(`sealFromLeftovers`)·중단이 커밋 때 반영 (호출자 3곳: 시작·종료 정리·워치독) | 중단 뒤 한 번 `save`. 시작 서비스가 곧 `flush` 해 열린 세션 유일 제약을 비우므로 그 앞이어야 한다 |
| `SettleTimedOutMeetingAudioHandler.settle` | `recordAudio` | 뒤에 `save` |

노트(`Note`)는 아직 안 갈랐으므로 같은 트랜잭션의 노트 변경은 이전처럼 변경 감지다.

**변경 감지가 아니라서 그대로인 곳.** `renewLease`·`fixCaptureOrigin`·`openHandover` 등 조건부 UPDATE 계열은 모델을 거치지 않는다(`isActive`·`findCaptureOriginSamples` 도 열 하나 조회).

## `save` 반환값을 쓰는 지점

- `StartTranscriptionSessionService` 만 새 세션의 `save` 반환값(`saved`)을 쓴다. id 가 필요해서이고 기존 코드가 이미 그랬다.
- 나머지 `save` 는 id 가 이미 있는 모델의 갱신이라 반환값을 버린다(호출한 인스턴스가 그대로 최신이다).
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드** 8곳을 반환값을 쓰도록 고쳤다: `GetInternalNoteContextServiceIT`·`EndMeetingServiceIT`·`SettleTimedOutMeetingAudioHandlerIT`·`PersistTranscriptSegmentHandlerIT`·`TranscriptionSessionControllerApiTest`(2곳)·`TranscriptionSessionLifecycleHandlerIT`(2곳). 넘긴 인스턴스는 저장 뒤에도 `id` 가 null 이다.

## 테스트 쪽 판단

- 단언을 바꾼 곳은 없다. 두 곳은 규약상 단언이 아닌 **제목·목록**을 바꿨다.
  - `CoreEntityOpenTest` 의 core 엔티티 목록에서 `TranscriptionSession` 을 뺐다(더는 core 의 엔티티가 아니다).
  - `TranscriptionPersistenceBehaviorIT` 의 `save 없이 변경 감지로 세션과 회의의 변경이 커밋에 실린다` 를 `세션은 명시 저장하고 회의는 변경 감지로 두 변경이 커밋에 실린다` 로 개명했다(세션은 이제 명시 저장이다).
- core 단위 테스트 `TranscriptionSessionLifecycleHandlerTest`·`SettleTimedOutMeetingAudioHandlerTest` 는 목 저장소에 `save` 스텁(`answers { firstArg() }`)만 더했다.
- 락 순서·되살림 방지 시험(`잠그기 전에 … 덮지 않는다`, `중단 커밋 전에 시작한 리스 갱신…`)은 잠근 쪽 람다에서 변경 뒤 `save` 를 부르게만 고쳤다.
- 새 시험 2건 `TranscriptionSessionRepositoryIT`: 저장하면 id·감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다 / 바꾼 모델은 저장해야 반영된다.

## 설계와 달라진 것

없습니다. 다만 이슈가 요구한 「순수 규칙을 도메인 서비스로」는 하지 않았다 — 규칙이 이미 모델 메서드(`attach`·`leaseHeld`·`inLateUtteranceGrace` …)와 `OpenSessionTakeover`·`MeetingAxis` 로 있고 JPA 어노테이션만 엔티티에 섞여 있었다. 새 도메인 서비스를 만들면 이름만 바꾸는 이동이라 YAGNI 로 보았다.

## 남은 위험·충돌 가능 파일

- `src/test/resources/boundary/entity-declarations.txt`·`harness/rules/architecture.md`(엔티티 절)·`persistence/src/testFixtures/.../Fixtures.kt`: 병렬 이슈(APP-959, 인증·연동)도 같은 파일의 다른 줄을 건드린다. 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답이다.
- `Fixtures.session()` 의 생성자 인자가 `TranscriptionSessionStore` 로 바뀌었다 — `Fixtures` 의 생성자 파라미터 줄이 겹칠 수 있다.
- 모델 `save` 는 쓸 수 있는 열을 전부 쓴다(변경 감지가 하던 것과 같다). 낡은 스냅샷을 오래 들고 `save` 하면 그 사이 조건부 UPDATE 가 민 `leaseUntil`·`lastChunkAt` 을 되돌릴 수 있다 — 이전에도 같은 노출이었고, 서비스는 잠근 뒤 읽은 모델만 저장한다.
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다.
