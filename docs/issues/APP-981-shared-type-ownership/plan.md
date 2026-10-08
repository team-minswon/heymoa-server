# 공용 타입 소속 정리 — 예외 · 열거형 · 값 객체 · 설정 — 구현 기록

- 이슈: APP-981 (PRO-57-I08). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I08-shared-type-ownership.md`, 방법 1(타입 이동)은 같은 폴더 위 `docs/architecture.md`
- 변경은 파일 이동(`git mv`)과 `package`·`import` 줄, JPQL 문자열 속 전체 이름, 경계 규칙 테스트 목록과 규칙 문서 한 절뿐이다. 로직·시그니처·직렬화 형태는 그대로다

## 공용 위치 — `com.heymoa.shared`

`common` 안에 두지 않았다. I10 이 「`common` 의 `domain` 아래에 파일이 남지 않는다」를 완료 기준으로 갖고 I20 이 `common` 을 해체하므로, 새 공용 타입을 `common` 에 두면 곧 또 옮겨야 한다. 이후 이슈(I09 이벤트, I10 예외 기반 타입, I18 설정)가 같은 이름을 쓴다.

```
com/heymoa/shared/
  domain/                  열거형 · 값 객체
  application/exception/   여러 도메인이 던지거나 잡는 예외
  application/             (후속) 포트 · 이벤트 타입
  infra/                   (후속) 설정 Properties
```

층 순서(`BoundaryRuleTest.LAYER_ORDER`)에서 `common` 바로 위, 나머지 도메인 아래다. 예외가 `common.domain.BaseException` 을 상속하므로 `common` 보다 아래일 수 없다. 규칙은 `harness/rules/architecture.md` 「여러 도메인이 쓰는 타입은 `shared`에 둡니다」에 적었다.

## 옮긴 타입 (출발 → 도착, 8파일)

| 타입 | 출발 | 도착 | 이유 |
|---|---|---|---|
| `ProjectNotFoundException` | `project.application.exception` | `shared.application.exception` | `project`·`note`·`analysis`·`agentdelegation` 이 던지거나 잡는다 |
| `MeetingAlreadyEndedException` | `analysis.application.exception` | `shared.application.exception` | 회의 종료를 `analysis` 가 던지고 `transcription` 이 잡는다. 회의 생애주기 소속은 I13 이 정하므로 미리 한쪽에 두지 않았다 |
| `ParticipantNotInNoteException` | `diarization.application.exception` | `note.application.exception` | 노트 참여자 위반이라 소유가 `note`. `note` 가 `diarization` 보다 아래라 후방이 사라진다 |
| `InvalidDesktopAuthException` | `auth.application.exception` | `integration.application.exception` | 문서가 `integration ↔ auth` 를 「연동이 소유하는 타입으로 뒤집어 인증 → 연동 한 방향」으로 정했다 |
| `KnowledgeReference`(`@Embeddable`) · `KnowledgeTaskStatus` | `project.domain` | `shared.domain` | `analysis` 의 요청·응답 DTO 와 `project` 엔티티가 같이 쓴다. 한 파일이라 같이 옮겼다 |
| `KnowledgeNodeOrigin`(`@QueryProjection`) | `project.application.dto` | `analysis.application.dto` | 분석 검토 화면이 소비하는 투영. 문서의 I14(분석이 소유하는 읽기 포트)와 같은 방향이다. 생성되는 `QKnowledgeNodeOrigin` 도 따라 옮겨진다 |
| `TranscriptionSessionStatus` · `TranscriptionSessionEndReason` | `transcription.domain` | `shared.domain` | `note` 의 녹음 지표 투영·조회가 쓴다 |

`KnowledgeReference` 는 `@Embeddable` 이라 `entity-declarations.txt` 의 줄이 `project/domain/…` 에서 `shared/domain/…` 로 바뀌었다. 줄 수는 그대로다(늘리지 않는다).

## 옮기지 않은 것 (타입 이동으로 안 풀림)

| 후방 import | 이유 | 담당 |
|---|---|---|
| `transcription.domain.MeetingAxis` (`NoteQueryDaoImpl`) | `MeetingAxis` 가 `AudioGaps`·`CaptureContract`(전사 도메인)를 참조한다. 옮기면 `note → transcription` 후방이 오히려 하나 늘고 `transcription ↔ note` 순환이 생긴다(시도해 `BoundaryRuleTest` 가 잡았다). 되돌렸다 | I12 / 전사 쪽 순수 계산 분리 |
| `diarization.infra.DiarizationProperties` (`DeleteNoteService`) | 설정 타입이지만 `FlacEncoder`(화자 분리 인프라)를 `init` 에서 참조해 `shared` 로 가면 도메인을 거꾸로 import 한다. 쓰는 값은 `leaseDuration` 하나 | I18 |
| `analysis.domain.MeetingAnalysisFlowStatus` (`NoteTopicMessage`) | 노트 토픽 메시지 payload 가 쓰는 열거형이라 I09(이벤트·payload 와 그것이 쓰는 열거형)의 몫이다 | I09 |
| 나머지(리포지터리·핸들러·이벤트·DTO·`Project` 엔티티·`AudioObjectStore`·`ProjectAnalysisLifecycleLog`·`formatContextTimestamp`·소켓 레지스트리 등) | 타입 이동이 아니라 포트·이벤트·분리가 필요하다 | I11·I12·I14·I15·I17·I49·I50 |

## 허용 목록 변화

`backward-imports.txt` 후방 import 72줄 → **53줄**(19줄 해소). `common/presentation` 은 규칙 밖이라 그대로. 줄을 지운 것만 있고 더한 줄은 없다. 쌍별로 해소된 줄:

| 쌍 | 해소 |
|---|---|
| `analysis → project` | 9 (`ProjectNotFoundException` 1, `KnowledgeNodeOrigin` 2, `KnowledgeReference` 3, `KnowledgeTaskStatus` 3) |
| `note → project` | 2 (`ProjectNotFoundException`) |
| `note → transcription` | 3 (`TranscriptionSessionStatus` 2, `TranscriptionSessionEndReason` 1) |
| `note → diarization` | 1 (`ParticipantNotInNoteException`) |
| `transcription → analysis` | 3 (`MeetingAlreadyEndedException`) → 이 쌍은 0 |
| `integration → auth` | 1 (`InvalidDesktopAuthException`) |

(합 19. 도메인 쌍 `transcription → analysis` 는 사라졌고 나머지는 줄었다.)

## 문자열 참조 점검

`rg -n '"[^"]*com\.heymoa\.' src/main` 와 main 의 비-`.kt` 리소스(`.sql`·`.yml`) 전수:

- 옮긴 타입을 가리킨 것은 `TranscriptionSessionJpaRepository` 의 JPQL 문자열 5곳(`TranscriptionSessionStatus.ACTIVE` 3, `TranscriptionSessionEndReason.MEETING_ENDED` 2)과 같은 클래스의 `TranscriptionSessionEndReason.CLIENT_DISCONNECTED` 전체 이름 표기 1곳이다. 전부 `com.heymoa.shared.domain.…` 로 고쳤다
- 그 밖의 `select new …TranscriptionSessionRef`, `outbox`·`agentchat` 열거형 문자열은 옮기지 않은 타입이라 그대로 실재한다
- `.sql` 의 `TranscriptionSessionEndReason.MEETING_PAUSED`·`com.heymoa.common.domain.singleLine` 은 주석 속 이름이다(영속 값은 `@Enumerated(STRING)` 이름이라 패키지와 무관)
- `@Convert`·직렬화 타입 이름 문자열·`@class` 정보는 옮긴 타입에 없다
- 로거를 선언한 클래스: 옮긴 8파일 중 없다. `harness/rules/logging.md` 「운영 대시보드·알림이 의존하는 로그」의 로거 이름은 안 바뀌었다
- 영속 통합 테스트(`TranscriptionSessionRepositoryIT` 포함)는 `./gradlew spotlessCheck build` 에 통과했다

## 완료 기준 증거 (2026-10-07)

| 기준 | 증거 |
|---|---|
| 허용 목록에서 타입 이동 항목이 빠진다 | 72 → 53줄, 위 표 |
| 로거 이름이 안 바뀜 | 옮긴 파일에 로거 선언 없음. `rg 'LoggerFactory' ` 대상은 이동 파일 밖 |
| JPQL·`select new` 문자열이 실재 클래스를 가리키고 영속 IT 통과 | 위 점검, build 통과 |
| 패키지 이름이 규칙 문서에 있다 | `harness/rules/architecture.md` 「여러 도메인이 쓰는 타입은 `shared`에 둡니다」 |
| 예외 매핑 소스 스캔 테스트 | `BaseExceptionMappingTest` 통과(`RepoLayout` 로 소스 전체를 읽으므로 새 위치를 읽는다) |
| 기준선 대조 | 아래 |

`git diff -M --stat` 의 이동 8파일은 rename(유사도 74~96%)이고 내용 변경은 `package` 줄과 새 import 줄뿐이다. 그 밖의 파일은 `import`·`package` 줄 변경과 위 JPQL 문자열 6줄, 경계 테스트 목록 두 파일, `LAYER_ORDER` 한 줄, 규칙 문서·`AGENTS.md` 뿐이다.

## 기준선 대조 (기준 커밋 `c0c98a8a` = APP-944 기준)

`./gradlew spotlessCheck build` BUILD SUCCESSFUL.

- `test-results.sh compare`: 기준 대비 늘어난 줄뿐 — `BoundaryRuleTest` 10건과 `RepoLayoutTest` 7건(이 프로젝트 브랜치가 이미 가진 APP-964·APP-946 의 새 시험). 빠지거나 이름이 바뀐 줄 없다(테스트 파일은 옮기지 않았다)
- `listeners.sh compare`: 차이 없음
- `inventory`: `build/baseline/inventory.txt` 와 `baseline/inventory.txt` 가 `cmp` 동일
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음(openapi3 `2f7b0792…`, asyncapi `56b8892c…` 그대로)

## 남은 위험

- `shared/domain` 에 `@Embeddable`(`KnowledgeReference`)이 있다. 영속 분리(I38~)가 엔티티를 옮길 때 이 파일을 같이 다뤄야 한다
- `KnowledgeNodeOrigin` 을 `analysis` 로 옮긴 것이 I14 의 설계(읽기 포트의 반환 타입)와 어긋나면 그때 다시 옮긴다 — 패키지만 바꾸는 기계적 이동이다
- 병행 브랜치가 옮긴 타입을 옛 패키지에서 import 하면 컴파일이 깨진다(병합 시 import 한 줄)
