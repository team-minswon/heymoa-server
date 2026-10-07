# 영속 분리 9 — 전사 발화 · 공백 · 오디오 객체 — 구현 기록

- 이슈: APP-954 (PRO-57-I57, 선행 I38 = APP-976). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I57-persistence-split-transcript-body.md`
- 규약은 APP-949(알림)·APP-959(인증)·APP-976(녹음 세션)이 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·명시 `save`). 스키마·마이그레이션·API 변경 없음, 전사 규칙 변경 없음

## 변경 목록 (엔티티 대응표)

| 전 (`core` `transcription/domain`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `TranscriptSegment` | `TranscriptSegment` (`create`·`restore`, `assignSpeaker`) | `TranscriptSegmentEntity` (`@DynamicUpdate`) | `transcript_segments` |
| `TranscriptGap` | `TranscriptGap` (`create`·`restore`, `extend`, 중첩 enum `Kind` 유지) | `TranscriptGapEntity` | `transcript_gaps` |
| `AudioObject` | `AudioObject` (`create`·`restore`, 합본 규칙 `retain`·`measure`·`missingSamples` 유지) | `AudioObjectEntity` | `audio_objects` |

- 엔티티는 `AuditableJpaEntity` 를 상속한다. `reflect` 는 발화 = 화자 라벨 하나, 공백 = 양 끝(`startedAtMs`·`endedAtMs`), 오디오 오브젝트 = 없음(만든 뒤 바뀌는 값이 없다).
- **I06 의 부분 갱신 의미는 영속 모듈에 그대로 있다.** `@DynamicUpdate` 와 `tokens` 의 `@JdbcTypeCode(SqlTypes.JSON)` 은 `TranscriptSegmentEntity` 에 옮겼고, `reflect` 가 화자 라벨만 옮기므로 모델을 `save` 해도 본문·토큰 열은 UPDATE 에 실리지 않는다. 저장은 이미 읽은 행(같은 트랜잭션의 `findById` 가 영속 컨텍스트에서 돌려주는 인스턴스)을 갱신한다.
- 검증(`require`)은 `create` 로 옮겼다. 전에는 `init` 이었으나 Hibernate 가 읽을 때는 건너뛰었고(no-arg), `restore` 도 저장된 값이라 다시 검증하지 않는다 — 동작 동일.
- `AudioObject.state` 열(`COMMITTED` 고정)은 코드가 읽지 않아 모델에서 뺐다. 엔티티에 열과 `STATE_COMMITTED` 를 남겨 DB 값이 그대로다.
- `@QueryProjection`: `TranscriptSegmentProjection`(core)에서 떼어 `persistence` 의 `TranscriptSegmentRow` 로 옮기고 `TranscriptQueryDaoImpl` 이 `toProjection()` 으로 옮긴다(Q 는 `QTranscriptSegmentRow`). 다른 도메인(agentcontext·proposal·diarization …)의 투영은 그 도메인이 갈릴 때 같이 옮기므로 이 이슈에서 손대지 않았다 — 그 DAO 의 `QTranscriptSegment` import 만 `QTranscriptSegmentEntity` 로 바뀌었다(12개 Dao·저장소 구현).
- JPA 저장소 3개는 `…Entity` 를 다루고 `@Query` JPQL 의 엔티티 이름을 `AudioObjectEntity`·`TranscriptGapEntity`·`TranscriptSegmentEntity` 로 고쳤다. 전체 이름 문자열은 `rg` 로 확인했고(JPQL 7곳, `@Convert`·`select new`·SQL 없음) 이미 적용된 마이그레이션은 건드리지 않았다.
- `…RepositoryImpl.save` 는 저장된 모델을 돌려준다(id 없으면 `from`, 있으면 읽어서 `reflect`). `AudioObjectRepositoryImpl.save` 는 id 가 있으면 바꿀 값이 없어 그대로 돌려준다. 조회 메서드는 `toDomain()` 으로 돌려준다.

## 변경 감지에 기대던 지점 — 목록과 처리

| 위치 | 전 | 후 |
|---|---|---|
| `MapSpeakersToSegmentsHandler.map` (webhook·워치독) | `findAllByNoteIdOrderByStartedAtMs` 로 읽은 발화에 `assignSpeaker` 만 호출, 커밋 때 변경 감지(화자 열만 UPDATE) | `assignSpeaker` 뒤 `segmentRepository.save(segment)`. 같은 `@Transactional` 안이라 `save` 의 `findById` 는 영속 컨텍스트 적중(추가 SELECT 없음), `reflect` 가 바뀐 화자만 옮겨 UPDATE 는 여전히 `speaker_label`(과 감사 시각) 하나 |
| `TranscriptGapRecorder` (realtime) | 엔티티를 들고 `extend` 로 늘린 뒤 `save`(= `merge`) | 아래 「`save` 반환값을 쓰는 지점」 |

그 밖의 변경 호출은 없다: `assignSpeaker` 를 부르는 곳은 위 한 곳뿐(서비스 `AssignSegmentSpeakerService` 는 `findByNoteIdAndIdForUpdate` 로 잠그고 읽기만 한다), `TranscriptGap.extend` 는 레코더뿐, `AudioObject` 는 불변이다. 노트 변경(`Note`)은 아직 안 갈랐으므로 같은 트랜잭션의 노트 변경은 이전처럼 변경 감지다.

## `save` 반환값을 쓰는 지점

- `PersistTranscriptSegmentHandler`: `TranscriptSegmentResult.from(segmentRepository.save(segment))` — 기존 코드가 이미 반환값을 썼다(id 필요).
- **`TranscriptGapRecorder`(realtime) — 이 이슈에서 유일하게 로직이 바뀐 곳.** 레코더는 부착이 끝날 때까지 공백 모델을 들고 이어지는 구간이 오면 `extend` 후 같은 행을 다시 `save` 한다. 전에는 JPA 가 넘긴 인스턴스에 id 를 채워 줘서 그 인스턴스가 곧 「행이 있는 공백」이었다. 이제는 넘긴 인스턴스에 id 가 없으므로 `flush` 가 `save` 의 반환값으로 `latest`·`unsaved` 의 인스턴스를 갈아 끼운다(`adopt`). 쓰는 사이(`flush` 는 레코더 잠금 밖에서 DB 를 쓴다) `add` 가 넘긴 인스턴스를 늘렸다면 그 양 끝을 새 인스턴스로 옮기고 다시 쓸 대기열에 올린다. 쓰기에 실패해도 모델은 id 를 받지 않으므로 전에 있던 「없는 행을 merge 하다 실패」 우회(`persisted`·`requeue` 의 새 엔티티 교체)는 필요 없어져 지웠다 — 그냥 대기열에 남겨 다음 `flush` 에 다시 쓴다.
- 나머지(`AudioIngestHandler` 의 오디오 오브젝트 저장 등)는 반환값을 버린다. 저장 뒤 같은 인스턴스를 읽는 곳은 없다.
- **저장 뒤 그 인스턴스의 `id` 를 읽던 테스트 준비 코드**는 없었다. 발화 테스트는 이미 `save` 반환값(`segments.save(...).id`)이나 `requireNotNull(...)` 한 반환값에서 id 를 얻었고, 넘긴 인스턴스는 저장 뒤에도 `id` 가 null 이라는 점은 전체 테스트가 확인한다.

## 테스트 쪽 판단

- 단언을 바꾼 곳은 없다. Spring Data 저장소를 직접 부르던 테스트 파일 18개는 타입·import 만 바뀌었다 — `support/fixture/` 의 `TranscriptSegmentStore`·`TranscriptGapStore`·`TranscriptAudioObjectStore`(testFixtures, 포트를 거쳐 저장하고 `findAll`·`findById`·`count`·`existsById` 는 영속 저장소를 읽어 `toDomain`). 변수 이름은 그대로 두었다(`TranscriptionSessionStore` 와 같은 방식, 단언 줄이 안 바뀐다).
- 단언이 아닌 **준비 코드·타입 참조**를 바꾼 곳:
  - `TranscriptionPersistenceBehaviorIT` 의 `화자를 붙여도 본문과 토큰 열을 다시 쓰지 않는다` (I06 부분 갱신 테스트): 트랜잭션 안에서 `assignSpeaker("A")` 뒤 `save(loaded)` 를 더했다. 직접 SQL 로 본문·토큰을 바꾼 뒤 저장해도 화자 열만 UPDATE 되어 단언 세 줄(`speaker_label`·`text`·`tokens`)이 그대로 통과한다.
  - `ReadMeetingAnalysisSourceHandlerIT` 의 스냅샷 격리 테스트: 다른 트랜잭션에서 `assignSpeaker("A")` 뒤 `segments.save(segment)` 를 더했다(변경 감지 → 명시 저장).
  - `DiarizationViewHandlerIT` 의 `읽는 것 셋을 엔티티로 만들지 않는다`: Hibernate 통계 키가 엔티티 이름이라 `TranscriptSegment::class.java` → `TranscriptSegmentEntity::class.java`. 「0건 적재」 단언은 같다.
- 새 테스트 1건 `TranscriptGapRecorderTest`: 저장이 돌려준 모델로 갈아 끼우고, 쓰는 사이 늘어난 끝을 새 모델에 옮겨 다시 쓰는 것(id 가 있는 두 번째 쓰기가 늘어난 끝을 가진다). 기존 단위 테스트는 목이 넘긴 인스턴스를 그대로 돌려주므로(`firstArg()`) 단언 변경 없이 통과한다.
- 규칙 테스트 목록: `entity-declarations.txt` 3줄 삭제(`transcription/domain/AudioObject.kt`·`TranscriptGap.kt`·`TranscriptSegment.kt`), 추가 0. `common-ownership.txt`·`core-infra-imports.txt`·`backward-imports.txt` 는 변화 없음(이 셋은 목록에 없었다).
- `harness/rules/architecture.md`: 조건부 갱신 절에 「부분 갱신·큰 JSON 열은 영속 모듈이 지킨다 / 되풀이 저장하는 객체를 들고 있는 쪽은 반환 인스턴스로 갈아 끼운다」 불릿 하나를 더했다.

## 증거

| 기준 | 결과 |
|---|---|
| I06 발화 부분 갱신 테스트 단언 변경 없이 통과 | `TranscriptionPersistenceBehaviorIT.화자를 붙여도 본문과 토큰 열을 다시 쓰지 않는다` 통과(단언 3줄 그대로, 준비 코드에 `save` 한 줄) |
| 공용 계층에 transcription JPA 매핑 선언 없음 | `rg -l '^@(Entity\|Embeddable\|Converter\|MappedSuperclass)' core/src/main/kotlin/com/heymoa/transcription` 결과 비어 있음. 영속 모듈의 3개 엔티티 대응표는 위 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(통합 테스트 컨텍스트가 `@Query` 를 기동 때 검증) |
| 계약 해시 | `contract.sh compare` 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 | `listeners.sh compare` 차이 없음 |
| 인벤토리 | 운영 빈 변화 없음. `inventory.sh compare` 의 차이는 testFixtures 의 `@Component` 4개뿐(이 이슈의 `transcriptSegmentStore`·`transcriptGapStore`·`transcriptAudioObjectStore` + 기준 이후 APP-976 의 `transcriptionSessionStore`), 빈 수 1276 → 1280 |
| 테스트 목록 | 기준 3024건 대비 감소 0, 개명 1건(APP-976 의 `TranscriptionPersistenceBehaviorIT`), 늘어난 것 5건 = 3029건: `NotificationRepositoryImplIT` 2, `TranscriptionSessionRepositoryIT` 2(앞선 이슈), `TranscriptGapRecorderTest` 1(이 이슈) |
| 마이그레이션 변경 | 0개 |

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 세 항목을 그대로 했고 「안 하는 것」(세션 분리, 전사 규칙 변경)은 건드리지 않았다. 다만 이슈는 예상하지 않았을 `TranscriptGapRecorder` 로직 변경이 불가피했다(위 「반환값을 쓰는 지점」): 레코더가 JPA 가 id 를 채워 주던 인스턴스에 기대고 있었다.

## 남은 위험·충돌 가능 파일

- `src/test/resources/boundary/entity-declarations.txt`·`harness/rules/architecture.md`(조건부 갱신 절의 불릿 추가)·`persistence/src/testFixtures/.../Fixtures.kt`: 형제 이슈 APP-978(I39, 회의·노트)도 같은 파일을 건드린다. 이 이슈는 `Fixtures.kt` 를 바꾸지 않았다(이미 포트 `TranscriptSegmentRepository` 로 저장). 서로 다른 줄을 지운 `entity-declarations.txt` 충돌은 둘 다 지운 것이 정답이다.
- 노트·전사는 한 단위(`BoundaryRuleTest` UNITS)이고 잠금 순서(노트 → 세션)가 계약이다(`NoteSessionLock`). 이 이슈는 락 획득 순서·범위를 바꾸지 않았다: 발화의 `findByNoteIdAndIdForUpdate` 잠금은 그대로고 `save` 는 잠근 뒤에만 부른다.
- 모델 `save` 는 쓸 수 있는 열을 전부 쓴다. 발화는 그 열이 화자 하나, 공백은 양 끝뿐이라 낡은 스냅샷이 덮을 값이 거의 없다. 공백 레코더가 낡은 인스턴스를 오래 들고 `save` 하지 않는 것은 `adopt` 가 반환 인스턴스로 갈아 끼우기 때문이다.
- `MapSpeakersToSegmentsHandler` 는 발화마다 `save` 를 부른다(화자가 붙은 것만). 같은 영속 컨텍스트에서 읽은 행이라 SELECT 는 늘지 않지만 `toDomain()` 복사와 `jpa.save` 호출이 발화 수만큼 더해진다 — 회의 하나의 발화 수(수백)에서는 무시할 수준이지만, 크게 늘면 일괄 저장 메서드를 포트에 더하는 것이 다음 걸음이다.
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다. 다른 도메인의 `@QueryProjection` 투영(agentcontext·proposal·diarization 등)은 `core` 에 남아 있다.
