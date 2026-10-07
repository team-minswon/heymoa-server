# 경계 규칙 테스트 — 후방 import · 순환 · 새 엔티티 금지 — 구현 기록

- 이슈: APP-964 (PRO-57-I04). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I04-boundary-rule-tests.md`, 층 순서와 후방 간선은 같은 폴더 위 `docs/architecture.md`
- 코드 변경은 테스트와 테스트 리소스, 규칙 문서 한 단락뿐이다. main 소스는 한 줄도 안 바꿨다(안 쓰는 후방 import 가 없었다 — 아래)

## 변경

| 파일 | 무엇 |
|---|---|
| `src/test/kotlin/com/heymoa/support/BoundaryRuleTest.kt` | Kotest 단위 테스트. `RepoLayout.current.kotlinSources()` 로 main 소스를 읽어 import 줄만 판정한다. Spring 컨텍스트·컨테이너 없음 |
| `src/test/resources/boundary/backward-imports.txt` | 후방 import 허용 목록. 줄 형식 `<종류> <파일> <import>`, 종류는 `import` · `q-join` |
| `src/test/resources/boundary/entity-declarations.txt` | `@Entity`·`@MappedSuperclass`·`@Embeddable` 를 선언한 파일 목록 |
| `harness/rules/architecture.md` | 「감지기는 리뷰뿐」을 현재 사실로 고쳤다(`PackageLayoutTest` + `BoundaryRuleTest`, 보지 못하는 것은 리뷰) |
| `PackageLayoutTest.kt` | Service 주입 시험 위 주석의 「감지기는 리뷰뿐」 문구만 갱신 |

## 규칙과 판정 범위

규칙 이름은 실패 출력에 그대로 나온다: `도메인 후방 import` · `도메인 순환` · `층 순서에 없는 도메인` · `새 엔티티 선언` · `허용 목록 낡은 항목`.

- 층 순서(낮은 층 → 높은 층, 정본은 `BoundaryRuleTest.LAYER_ORDER`): `common` `user` `outbox` `workspace` `integration` `auth` `notification` `note` `proposal` `transcription` `diarization` `analysis` `project` `agentchat` `agentcontext` `agentdelegation`. 문서가 수치를 옮기지 않는다고 했으므로 순서를 착수 시점에 import 그래프로 다시 정했고 「끊을 후방 간선」 표의 방향(`analysis → project`, `note → transcription`, `transcription → diarization`, `workspace → notification`, `integration ↔ auth` 한 방향 등)과 일치한다. 표에 없는 도메인 사이(`user`·`outbox`·`auth`·`integration`·`notification`)는 임포트 방향대로 정했다
- 보는 것: `src/main` 의 다른 도메인 `import com.heymoa.<도메인>.…` 줄 전부. **본문에서 안 쓰는 import(KDoc 에서만 쓰는 것 포함)도 위반으로 센다.** 착수 때 후방 import 68줄을 주석을 뺀 본문과 맞대 봤고 안 쓰는 것은 0 이라 지울 import 는 없었다
- 안 보는 것: 같은 도메인 import, 테스트 소스, `common/presentation/`(예외 핸들러·보안 필터 4파일, 후방 import 91줄. 모든 도메인을 아는 HTTP 가장자리 조립이라 `common` 소속 분류 I20 이 정한다), import 없는 타입 추론 의존, `application → infra` 같은 계층 규칙
- 그 밖의 presentation(`api`·`ws`)은 **본다**. `note` 소켓 계층 → `analysis`·`proposal` DTO, `integration` 컨트롤러 → `auth` 가 문서의 후방 간선 표에 올라 있어서다
- Q 클래스 교차 조인: `infra/persistence` 가 다른 도메인의 `Q*`(`….QTranscriptSegment.Companion.transcriptSegment` 같은 멤버 import 포함)를 import 하면 `q-join` 으로 구분한다. 처리는 I27

## 허용 목록

- 후방 import 68줄 / 파일 35개. `import` 56줄, `q-join` 12줄
- 도메인 쌍별(줄 수/파일 수): `analysis→project` 14/8, `note→proposal` 8/2, `note→transcription` 7/5, `note→analysis` 5/3, `note→project` 5/3, `integration→auth` 5/1, `transcription→analysis` 3/3, `note→diarization` 2/2, `workspace→note` 2/2, `workspace→diarization` 2/1, `transcription→diarization` 1/1, `transcription→project` 1/1, `workspace→notification` 1/1 (모두 `import`)
- `q-join`: `proposal→transcription` 4/4, `workspace→note` 3/2, `workspace→diarization` 2/1, `note→project` 1/1, `note→transcription` 1/1, `transcription→diarization` 1/1
- 엔티티 선언 파일 60개(`project` 11, `proposal` 9, `analysis` 8, `diarization` 5, `agentchat` 4, `agentdelegation` 4, `transcription` 4, `workspace` 4, `auth` 3, `note` 3, `common` 1, `integration` 1, `notification` 1, `outbox` 1, `user` 1)
- 순환: 목록에 없는 import 만으로 만든 도메인 그래프에서 찾는다. 층 순서가 전순서라 후방 import 가 곧 순환의 시작이 되므로 현재는 순환 규칙이 후방 규칙과 같이 울린다. 순서 목록을 잘못 고쳐도 순환은 따로 잡히게 독립으로 둔다

## 완료 기준 증거 (2026-10-07)

일부러 위반을 넣고 `./gradlew test --tests '*BoundaryRuleTest'` 를 돌린 뒤 되돌렸다(워크트리에 남기지 않았다). 아래는 실패 메시지 첫 줄이다.

| 기준 | 시도 | 결과 |
|---|---|---|
| 후방 import → 파일·규칙 이름 | `note/domain/ZzBackward.kt` 에 `import com.heymoa.analysis.domain.AnalysisJobStatus` | `[도메인 후방 import] com/heymoa/note/domain/ZzBackward.kt: com.heymoa.analysis.domain.AnalysisJobStatus (note 은 analysis 보다 아래 층)` |
| 순환 | 같은 import (analysis → note 는 이미 있다) | `[도메인 순환] … 순환이 생겼습니다: analysis → diarization → transcription → note → analysis (예: com/heymoa/note/domain/ZzBackward.kt: …AnalysisJobStatus)` |
| 새 엔티티 파일 | `note/domain/ZzEntity.kt` 에 `@Entity class` | `[새 엔티티 선언] @Entity·@MappedSuperclass·@Embeddable 은 현재 파일 목록 밖에 둘 수 없습니다(영속 모듈 이후에 둡니다): [com/heymoa/note/domain/ZzEntity.kt]` |
| 낡은 허용 항목 | 목록 두 파일에 소스에 없는 줄을 한 줄씩 추가 | `[허용 목록 낡은 항목] 소스에 없는 import 입니다. boundary/backward-imports.txt 에서 지우세요:` · `… 엔티티 선언이 없는 파일입니다. … [com/heymoa/note/domain/Gone.kt]` |
| 단독 실행 | 위 명령 | 10건 통과, 컨텍스트·컨테이너 없이 0.1초 |

(Q 판정을 `.Q…` 멤버 import 까지 넓힌 뒤 위 시도는 다시 돌리지 않았다. 판정 종류만 바뀌었고 규칙 경로는 같으며, 정상 실행으로 목록 68줄이 전부 일치함을 확인했다.)

규칙 자체의 단위 시험 4건(합성 입력): 후방·`q-join` 분류와 `common/presentation` 제외, 순환 검출과 허용 시 해소, 층 순서에 없는 폴더, KDoc 속 `@Entity` 무시.

## 기준선 대조 (기준 커밋 `c0c98a8a` = APP-944 기준)

`./gradlew spotlessCheck build` BUILD SUCCESSFUL, 2941건 전부 통과·실패 0·skip 0.

- `test-results.sh compare`: 기준 대비 늘어난 줄만 있고 빠지거나 바뀐 줄은 없다. 새 시험은 `BoundaryRuleTest` 10건과 이 브랜치가 이미 가진 APP-946 의 `RepoLayoutTest` 7건뿐이다
- `listeners.sh compare`: 차이 없음
- `inventory`: `build/baseline/inventory.txt` 와 `baseline/inventory.txt` 가 `cmp` 동일
- `contract.sh build` 후 `compare baseline/contract.sha256`: 차이 없음, 0

## 남은 위험

- import 줄만 읽는다. 전체 이름 표기나 타입 추론으로만 생기는 후방 의존은 못 본다(공용 계층 컷의 단독 컴파일이 잡는다)
- `common/presentation` 의 후방 import 91줄은 규칙 밖이다. I20 이 소속을 정하면 범위를 고친다
- 병행 브랜치가 후방 import 나 엔티티 선언을 더하면 이 목록과 맞지 않아 빨개진다. 병합 순서는 늦게 들어가는 쪽이 목록을 맞춘다
