# 영속 동작 고정 테스트 — 전사 세션 · 전사 발화 · 노트 — 구현 기록

- 이슈: APP-971 (PRO-57-I06). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I06-persistence-behavior-tests-session-note.md`, 시나리오는 같은 폴더 위 `docs/qa.md`
- 프로덕션 코드는 한 줄도 안 바꿨다. 새 통합 테스트 파일 하나(`TranscriptionPersistenceBehaviorIT`)와 이 문서뿐이다. 엔티티 분리·규칙 이동은 하지 않았다
- 충돌 가능 파일: 없다(새 파일 둘). 형제 이슈가 같은 테스트 폴더에 파일을 더해도 겹치지 않는다

## 동작 × 테스트 표

`기존` 은 이 이슈 전에 있던 시험, `신규` 는 `TranscriptionPersistenceBehaviorIT`(이하 `PB`) 의 시험이다. 시험 이름은 앞 몇 단어로 줄였다.

| # | 동작 | 위치(원본) | 기존 | 신규(빈 칸을 채운 것) |
|---|---|---|---|---|
| A1 | 소유권 펜싱 — 소유 에포크가 다르면 리스를 못 밀고 닫힌 세션은 못 되살린다 | `TranscriptionSessionJpaRepository.renewLease`, `TranscriptionSessionLifecycleHandler.sealAudio` | `LifecycleHandlerIT` 리스 갱신은 주인이면 연장하고…SUPERSEDED…CLOSED, 봉인은 넘긴 에포크가 아직 주인일 때만 한다, 중단 커밋 전에 시작한 리스 갱신이 닫힌 세션을 되살리지 않는다 | 없음(충분) |
| A2 | 핸드오버 기록 — 읽기 전용 컬럼(`insertable/updatable = false`)을 네이티브 UPDATE 로만 쓴다 | `TranscriptionSession.handover*`, `…JpaRepository.openHandover/closeHandover/acceptHandover/recordHandoverHeard/abandonHandover` | `LifecycleHandlerIT` 주인만 넘기기를 열고…, 안 자른 넘기기는 다음 부착들이 넘겨받고…, 넘겨받았다는 표시는 겹치기를 아는 부착만 적고… (핸들러 경유로 값만 본다) | `PB` 넘기기 컬럼은 엔티티 저장이 덮지 않고 네이티브 UPDATE 로만 바뀐다 (낡은 스냅샷을 저장해도 안 덮임) |
| A3 | 조건부 갱신 — 조건이 안 맞으면 0행이다 | 위와 `recordCaptureOriginIfAbsent` | `LifecycleHandlerIT` 원점은 먼저 적은 값이 남고…, 원점이 안 적힌 세션에 붙으면 남은 첫 오브젝트로 적고… | `PB` 조건이 안 맞는 넘기기 갱신은 행을 바꾸지 않는다, 닫힌 세션에는 넘기기를 열지 못하고 원점도 한 번만 적힌다 |
| A4a | 네이티브 갱신 뒤 같은 트랜잭션 재조회 — **영속성 컨텍스트를 비우는** 갱신(`renewLease`) | `@Modifying(clearAutomatically = true)` | 없었다 | `PB` 리스 갱신 뒤 같은 트랜잭션에서 다시 읽으면 갱신된 값을 본다 |
| A4b | 네이티브 갱신 뒤 같은 트랜잭션 — **비우지 않는** 갱신(`recordCaptureOriginIfAbsent`)은 앞뒤로 고친 세션을 잃지 않는다 | `@Modifying`(clear 없음) | `LifecycleHandlerIT` 원점을 적기 전에 실은 세션을 저장해도 적힌 원점을 덮지 않는다 (다른 방향) | `PB` 원점 기록은 영속성 컨텍스트를 비우지 않아 같은 트랜잭션에서 고친 세션이 그대로 커밋된다 (실린 엔티티는 갱신을 모른다는 것도 고정) |
| B1 | 노트 → 세션 순서 잠금 | `NoteSessionLock.kt` 의 `lockNoteThenSession` | `LifecycleHandlerIT`·`CloseStale…IT` 의 「잠그기 전에 …」 시험은 **시험 안의 helper** 로 잠가 이 순서를 못 본다 | `PB` 세션을 잠글 때 회의 행을 먼저 잠근 채 세션 행을 기다린다 |
| B2 | `save` 없이 변경 감지로 커밋에 실린다(노트·세션), 롤백이면 안 실린다 | `Note`·`TranscriptionSession` 도메인 메서드 + 서비스 `@Transactional` | 서비스 시험이 우연히 지나감(직접 고정 없음) | `PB` save 없이 변경 감지로 세션과 회의의 변경이 커밋에 실린다, 롤백한 트랜잭션의 변경 감지 결과는 남지 않는다 |
| C1 | 화자 갱신이 본문·토큰 열을 다시 쓰지 않는다 | `TranscriptSegment` `@DynamicUpdate` | `ReceiveDiarizationResultHandlerIT` 등은 라벨 값만 단언 | `PB` 화자를 붙여도 본문과 토큰 열을 다시 쓰지 않는다 (다른 쓰기가 바꾼 본문이 안 덮임) |
| D1 | 리스 판정 SQL ↔ Kotlin 복제 | SQL `…JpaRepository.findActiveAbandoned`(`greatest(lease_until, last_chunk_at, started_at)`) ↔ `TranscriptionSession.isAbandoned`/`lastAliveAt` | `CloseStaleTranscriptionSessionsServiceIT` 버려짐 판정은 SQL 과 도메인이 같다 (8개 입력 비교) | 없음(충분). `leaseHeld`·`isRecording`·`isReadyExpired` 는 SQL 사본이 없다(`rg 'lease_until\|leaseUntil\|last_chunk_at'` 로 확인, 쓰는 SQL 은 `renewLease`·`findActiveAbandoned`·`sumEndedDurationMs` 셋) |
| D2 | 회의 축 길이 SQL ↔ Kotlin 복제 | SQL `…JpaRepository.sumEndedDurationMs`(네이티브) ↔ `MeetingAxis.sessionLengthMs` + `abandonedUntil`. 세 번째 사본은 없고 `NoteQueryDaoImpl` 은 `MeetingAxis` 를 직접 부른다 | `TranscriptionSessionRepositoryIT` 시험들이 SQL 과 `NoteQueryDao` 를 같은 입력으로 맞댄다. `MeetingAxisTest` 는 Kotlin 만 본다 | `PB` 회의 축 길이는 SQL 과 MeetingAxis 가 같은 입력에서 같은 값을 낸다 (12개 입력: 벽시계·봉인·0 봉인·44.1kHz·레이트 null·밀리초 미만·시계 역행·끊김 4종·끊김 아님) |

모든 칸에 기존 또는 신규 시험 이름이 있다.

## 신규 시험이 지키는 조건 — 일부러 지워 본 결과

각 변경을 `src/main` 에 하나씩 가해(적용 후 되돌림) `PB` 를 돌렸고, 아래 시험이 실패했다. 14건 모두 의도한 시험이 빨개졌다. 변경 뒤 `git status` 는 새 파일만 남아 깨끗했다.

| 지운 조건 | 실패한 시험 |
|---|---|
| `renewLease` 의 `clearAutomatically = true` | 리스 갱신 뒤 같은 트랜잭션에서 다시 읽으면 갱신된 값을 본다 |
| `recordCaptureOriginIfAbsent` 에 `clearAutomatically = true` 를 더함 | 원점 기록은 영속성 컨텍스트를 비우지 않아… |
| `TranscriptionSession` 의 `insertable/updatable = false` 전부 | 넘기기 컬럼은 엔티티 저장이 덮지 않고…, 원점 기록은…, 닫힌 세션에는 넘기기를 열지 못하고… |
| `acceptHandover` 의 `handover_cut_ms is null` | 조건이 안 맞는 넘기기 갱신은 행을 바꾸지 않는다 |
| `openHandover` 의 `status = 'ACTIVE'` | 닫힌 세션에는 넘기기를 열지 못하고… |
| `closeHandover` 의 `handover_from_epoch = :fromEpoch` | 조건이 안 맞는 넘기기 갱신은… |
| `recordHandoverHeard` 의 `owner_epoch = :epoch` | 조건이 안 맞는 넘기기 갱신은… |
| `recordCaptureOriginIfAbsent` 의 `capture_origin_samples is null` | 닫힌 세션에는 넘기기를 열지 못하고 원점도 한 번만 적힌다 |
| `abandonHandover` 의 `handover_cut_ms is null` | 조건이 안 맞는 넘기기 갱신은… |
| SQL 기본 레이트 `16000` → `8000` | 회의 축 길이는 SQL 과 MeetingAxis 가… |
| SQL 끊김 비교의 `least(ended_at, coalesce(lease_until, ended_at))` → `ended_at` | 회의 축 길이는 SQL 과 MeetingAxis 가… |
| `Note.meetingStatus` 를 `updatable = false` (변경 감지가 못 실리게) | save 없이 변경 감지로 세션과 회의의 변경이 커밋에 실린다 |
| `TranscriptSegment` 의 `@DynamicUpdate` | 화자를 붙여도 본문과 토큰 열을 다시 쓰지 않는다 |
| `lockNoteThenSession` 의 순서를 세션 → 노트로 뒤집음 | 세션을 잠글 때 회의 행을 먼저 잠근 채 세션 행을 기다린다 |

`롤백한 트랜잭션의 변경 감지 결과는 남지 않는다` 는 위 변경으로 빨개지지 않는다. 트랜잭션 경계(롤백이면 flush 가 커밋에 안 실림)를 지키는 시험이라 지울 선언이 없다 — `save` 없이 실리는 쪽의 짝(대조군)이다.

## 판단과 시험 설계

- **B1 은 `held` 가 세션만 잠그고, 막힌 쪽(운영 `lockNoteThenSession`)이 회의 행을 쥔 채 기다리는지를 `for update nowait`(별 커넥션, 다른 트랜잭션)로 본다.** 55P03(lock_not_available)이 나오면 막힌 쪽이 회의 행을 쥔 것이다. 순서를 뒤집으면 막힌 쪽은 세션 행에서 줄 서고 회의 행을 안 잡아 nowait 이 성공한다. `commitBehind` 가 막힌 쪽이 300ms 안에 끝나지 않음을 먼저 보장한다. Spring 이 이 오류를 `PessimisticLockingFailureException` 으로 옮기지 않아(`UncategorizedSQLException`) SQL 상태로 단언한다
- **네이티브 `@Modifying` 시험은 `TransactionTemplate` 안에서 부른다.** 운영 핸들러가 `@Transactional` 이라 레포지터리 메서드 단독 호출에는 트랜잭션이 없다
- **A2 는 낡은 스냅샷을 저장해 본다.** 엔티티는 읽기 전용이 아닌 열을 전부 UPDATE 하므로, 넘기기를 연 뒤에도 옛 엔티티를 저장하면 읽기 전용 해제 시 넘기기 컬럼이 null 로 덮인다. 한 번이 아니라 열기·넘겨받기·자르기 뒤마다 저장한다
- **D2 는 `sample_rate` 를 JDBC 로 바꾼다.** 엔티티 `activate` 가 레이트 양수를 요구해 null·비계약 값을 엔티티로는 못 넣는다. 둘 다 실제 운영 행에서 나올 수 있다(옛 행의 null, 임의 레이트를 못 여는 기기)
- 위 모두 새 Spring 컨텍스트를 만들지 않는다(`AbstractIntegrationTest` 한 벌, 생성자 주입). 기존 시험은 고치지 않았다
- 노트 엔티티는 `NoteRepositoryIT`(외래키)·`NoteDeleteCascadeIT` 뿐이었다. 노트 쪽 잠금(`findByIdForUpdate`·`findAllByIdInForUpdate`)은 이미 `ReplaceNoteParticipantsServiceIT` 등이 동시성으로 지키므로 더 두지 않았다. 노트의 변경 감지는 B2 로 채웠다

## 설계와 달라진 것

없다. 이슈의 다섯 항목 모두 채웠고, 노트 전용 새 파일은 만들지 않고 한 파일에 모았다(전사 세션·노트·발화가 같은 트랜잭션 관점에서 엮여 있고, 새 파일을 늘리면 모듈 분할 때 옮길 것이 늘어난다).

## 증거

- 새 시험 `TranscriptionPersistenceBehaviorIT` 10건 통과
- `./gradlew spotlessCheck build` · 기준선 대조 결과는 아래 「build · 기준선」

## 남은 위험

- B1 의 `for update nowait` 확인은 막힌 쪽이 회의 행을 잡는 시점을 300ms 대기 안에 둔다. 아주 느린 DB 에서는 회의 행을 잡기 전에 프로브가 돌아 거짓 통과가 아니라 **거짓 실패**가 날 수 있다(순서가 맞는데도 nowait 성공). 지금까지 반복 실행에서 나지 않았다
- `leaseHeld` 등 SQL 사본이 없는 판정은 동치성 시험 대상이 아니다. SQL 이 새로 생기면 D1 표에 더해야 한다
