# 영속 동작 고정 테스트 — 회의 검토본 — 구현 기록

- 이슈: APP-961 (PRO-57-I48). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I48-persistence-behavior-tests-meeting-review.md`, 시나리오는 같은 폴더 위 `docs/qa.md`
- 프로덕션 코드는 한 줄도 안 바꿨다. 새 통합 테스트 파일 하나(`MeetingReviewPersistenceBehaviorIT`)와 이 문서뿐이다. 엔티티 분리·규칙 이동은 하지 않았다
- 충돌 가능 파일: 없다(새 파일 둘). 형제 이슈가 같은 테스트 폴더에 파일을 더해도 겹치지 않는다
- 방식은 APP-971(`TranscriptionPersistenceBehaviorIT`)을 따랐다 — 표 → 빈 칸만 → 일부러 지워 보기

## 대상 매핑

`MeetingReview`(`@OneToMany(cascade = ALL, orphanRemoval = true, EAGER)` + `@JoinColumn(updatable = false)` + `@OrderBy("itemId ASC")`) → `MeetingReviewItemRecord` → 인용·선택(`@ElementCollection` EAGER SUBSELECT). `@Version` 은 없고 `revision` 열을 `requireVersion`(검토본)·`replace` 의 `expectedItem`(항목)으로 손수 비교한다. 비교하는 곳은 `AddMeetingReviewItemService`·`UpdateMeetingReviewItemService`(둘 다 도메인 메서드 경유)와 `ReadMeetingApprovalBasisHandler` 이다.

`PB` = `MeetingReviewPersistenceBehaviorIT`. 이름은 앞 몇 단어로 줄였다.

## 동작 × 테스트 표

| # | 동작 | 기존 | 신규(빈 칸을 채운 것) |
|---|---|---|---|
| A1 | cascade 저장 — 검토본 저장이 항목·인용·선택 행까지 쓰고 `review_id` 를 채운다 | `MeetingReviewIT` 등은 서비스로 만들고 도메인 값만 단언(행 수·FK 열은 안 봄) | `PB` 검토본을 저장하면 항목과 인용·선택 행이 cascade 로… |
| A2 | 정렬 — 항목은 `itemId` 순, 인용은 (segmentId, role) 순, 선택은 targetId 순 | 없었다(`add` 가 한두 개씩 쌓아 순서가 안 갈림) | `PB` 항목은 넣은 순서가 아니라 itemId 순으로 읽히고… |
| A3 | 조기 로딩 — 영속성 컨텍스트 밖에서 항목·인용·선택을 읽는다 | 서비스 시험이 우연히 지남(서비스가 트랜잭션 안에서 스냅샷을 만든다) | `PB` 영속성 컨텍스트 밖에서도 항목과 인용·선택을 읽는다 |
| A4 | 자식 추가 — 읽어 온 검토본에 항목을 더하면 `save` 없이 커밋에 실리고 판이 오른다 | `MeetingReviewIT` 사람 추가 시험들(서비스 경유, 도메인 값만) | `PB` 읽어 온 검토본에 항목을 더하면 save 없이… |
| A5 | 고아 제거 — 컬렉션에서 빠진 항목은 행과 딸린 인용·선택 행이 지워진다 | 없었다(도메인에 항목을 지우는 메서드가 없어 서비스로는 못 건드림) | `PB` 컬렉션에서 빼낸 항목은 고아 제거로… (리플렉션으로 `records` 에서 뺀다) |
| A6 | 자식 값 컬렉션 교체 — 수정이 인용·선택을 줄이면 행이 지워지고 판이 오른다, 같은 값이면 판이 안 오른다 | `MeetingReviewIT` 선택 지우기(`null` 이 선택을 지운다)는 결과만 | `PB` 항목을 고치면 판이 오르고 줄어든 인용과 선택 행은 지워지며… |
| A7 | 검토본 삭제 — 항목·인용·선택이 함께 사라진다 | `NoteDeleteCascadeIT`(노트 삭제의 DB cascade) | `PB` 검토본을 지우면 항목과 인용·선택 행이 함께 지워진다 (엔티티 삭제 경로) |
| B1 | 검토본 판 확인 — 다르면 추가·수정이 거절되고 저장된 판과 행이 그대로다 | `MeetingReviewIT` 분석 제안의 선택을 저장하면… 끝의 stale 거절 한 건, 동시 추가 시험(경쟁 결과만) | `PB` 검토본 판이 다르면 항목 추가와 수정을 거절하고… |
| B2 | 항목 판 확인 — 검토본 판이 맞아도 항목 판이 다르면 거절한다 | 없었다 | `PB` 항목 판이 다르면 검토본 판이 맞아도 수정을 거절한다 |
| B3 | 확정 쪽 판 확인 — 확정이 읽는 검토본 판이 다르면 분석 흐름 판정보다 먼저 거절한다 | 없었다(`ApproveMeetingReviewServiceIT` 는 맞는 판만 넘김) | `PB` 확정이 읽는 검토본 판이 다르면 거절한다 |
| C | 확정 뒤 동결 · 요청 재전송 · 락 경합 | `MeetingApprovalStorageIT`(동결 거절·재전송·롤백·경합), `CreateMeetingReviewHandlerIT`(동시 생성) | 없음(충분) |

모든 칸에 기존 또는 신규 시험 이름이 있다. 기존 시험은 고치지 않았다.

## 신규 시험이 지키는 조건 — 일부러 지워 본 결과

각 변경을 `src/main` 에 하나씩 가해(적용 후 `git checkout` 으로 되돌림) `PB` 를 돌렸다. 12건 모두 의도한 시험이 빨개졌다. 마지막에 `git status` 는 새 파일만 남아 깨끗했다.

| 지운 조건 | 실패한 시험 |
|---|---|
| `orphanRemoval = true` → `false` | 컬렉션에서 빼낸 항목은 고아 제거로… (이것만) |
| `@OrderBy("itemId ASC")` 삭제 | 항목은 넣은 순서가 아니라 itemId 순으로…, 읽어 온 검토본에 항목을 더하면… |
| `records` 의 `fetch = EAGER` → `LAZY` | 영속성 컨텍스트 밖에서도…, 항목은 넣은 순서가…, 항목을 고치면…, 읽어 온 검토본에 항목을 더하면… |
| 인용의 `@ElementCollection(fetch = EAGER)` → `LAZY` | 위와 같은 넷 |
| `cascade = [CascadeType.ALL]` → `[]` | 저장·추가·수정·삭제·고아 제거·판 확인 시험 10건(저장이 `TransientObjectException` 등으로 깨짐) |
| `requireVersion` 의 `revision != expected` 를 거짓으로 | 검토본 판이 다르면 항목 추가와 수정을 거절하고…, 확정이 읽는 검토본 판이 다르면 거절한다 |
| `replace` 의 `current.revision != expectedItem` 를 거짓으로 | 항목 판이 다르면 검토본 판이 맞아도 수정을 거절한다 |
| `ReadMeetingApprovalBasisHandler` 의 `current.requireVersion(...)` 삭제 | 확정이 읽는 검토본 판이 다르면 거절한다 |
| `toItem` 의 인용 정렬 제거 | 항목은 넣은 순서가 아니라 itemId 순으로… |
| `toItem` 의 선택 정렬 제거 | 항목은 넣은 순서가 아니라 itemId 순으로… |
| `update` 의 `citations.clear()` 삭제 | 항목을 고치면 판이 오르고 줄어든 인용과… |
| `add` 의 `revision++` 삭제 | 읽어 온 검토본에 항목을 더하면 save 없이… |

## 판단과 시험 설계

- **고아 제거는 리플렉션으로 본다.** 도메인에 항목을 지우는 메서드가 없고 만들면 프로덕션 변경이다. `records`(protected) 필드를 읽어 `removeIf` 한다. 이 필드 이름이 바뀌면 시험이 `NoSuchFieldException` 으로 깨져 매핑을 옮기는 사람에게 알린다 — I40 이 노리는 지점이다
- **DB 의 `ON DELETE CASCADE` 가 JPA cascade 를 가린다.** 검토본 삭제 시험(A7)은 `cascade` 를 지워도 안 깨진다(DB 가 지운다). 결과 불변식(행이 같이 사라진다)을 고정하는 것이지 JPA cascade REMOVE 를 따로 고정하지는 않는다. 저장 쪽 cascade 는 `PERSIST` 가 없으면 못 저장하므로 A1·A4 가 지킨다
- **`@Version` 이 없다는 것 자체는 고정하지 않았다.** 낡은 스냅샷을 저장하면 덮인다는 동작을 시험으로 못박으면 개선(낙관적 락 도입)을 막는다. 대신 거절은 손으로 쓴 비교 세 곳(B1~B3)에서 본다
- 판 확인 시험은 `TransactionTemplate` 안에서 도메인 메서드를 직접 부른다. 서비스 경유로는 `lockReview` 권한·노트 상태 검사가 섞여 판 비교만 지울 때 무엇이 빨개지는지 흐려진다. 거절 뒤 DB 열(`revision`·`content`·행 수)을 직접 읽어 롤백까지 본다
- 새 Spring 컨텍스트를 만들지 않는다(`AbstractIntegrationTest` 한 벌, 생성자 주입). 엔티티 저장은 `MeetingReview.create`(조각 하나)와 `fixtures.memberWithNote`·`fixtures.session` 을 쓴다. 인용 FK 때문에 발화 둘이 필요해 파일 안 헬퍼 `twoSegments` 가 조립한다(인자·본문이 있는 헬퍼)

## 설계와 달라진 것

없다. 이슈의 두 항목(표, 고정 테스트)을 채웠다. 새 파일은 하나이고 위치는 `analysis/infra/persistence/`(APP-971 과 같은 자리)다.

## 증거

- 새 시험 `MeetingReviewPersistenceBehaviorIT` 10건 통과
- `./gradlew spotlessCheck build` · 기준선 대조 결과는 아래 「build · 기준선」

## 남은 위험

- A5 는 필드 이름 `records` 를 문자열로 가리킨다. 엔티티를 분리하며 이름이 바뀌면 시험을 고쳐야 한다(의도한 경보다)
- `PB` 의 인용 정렬 단언은 segment TSID 가 발화마다 다르다는 것에만 기댄다(두 발화의 id 순서를 시험이 모른 채 `isSortedAccordingTo` 로 본다). 인용 정렬을 지우면 빨개지는 것은 위 표에서 확인했다

## build · 기준선

- `./gradlew spotlessCheck build` 통과(3분 57초). 앞선 두 번의 전체 실행에서 `TranscriptionDrainSchedulerTest` 한 건, 다음에 `TranscriptionStreamHandlerMeetingAxisTest` 한 건이 부하 중 한 번씩 실패했다(여러 워크트리가 동시에 빌드 중). 각각 단독 3회 재실행 모두 통과, 전체 재실행 통과
- 테스트 목록 대조: 기준에서 사라지거나 실패로 바뀐 줄 0. 늘어난 것은 이 이슈의 `MeetingReviewPersistenceBehaviorIT` 10건과, 이 브랜치가 기준 커밋(`c0c98a8a`) 뒤에 이미 병합한 이슈들(APP-971 등)의 시험 51건
- 계약 해시(`contract.sh compare`): 차이 없음
- 리스너·인벤토리: 차이는 `ContextClosedEvent` 리스너의 `@Order` 표기 둘, 빈 둘(`analysisRequestNoteDeletionContributor`·`projectReaderImpl`)뿐이다. 이 이슈는 `src/main` 을 안 바꿨으므로 브랜치 기반(기준 뒤에 병합된 이슈)에서 온 차이다
