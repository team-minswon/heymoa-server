# APP-410 codex 게이트 기록

`codex exec review --base dev`. 1회차, P2 2건 **둘 다 수용**.

## R1 — P2 2건

### 1. [P2] 추가한 회귀 테스트가 예전 구현에서도 통과한다 — 수용

> 이 테스트는 `early → late → neverRecorded` 순서로 생성하고 녹음도 `early → late` 순서로
> 시작하므로, 기존의 `createdAt DESC` 구현에서도 현재 단언과 똑같이 통과합니다. (…) 생성
> 순서와 녹음 시작 순서를 반대로 구성해야 이번 정렬 회귀를 실제로 탐지합니다.
> `rules/testing.md:169-172`

**맞다.** 만든 순서와 기록한 순서를 같은 방향으로 두는 바람에 두 정렬이 같은 답을 냈다.
`testing.md`가 말하는 거울 테스트 — *이 테스트가 빨개지려면 무엇이 잘못돼야 하나?* 에 대한
답이 "아무것도"였다.

둘을 엇갈리게 뒤집었다. 나중에 기록한 회의를 **먼저** 만들고, 먼저 기록한 회의를 나중에
만든다. 그래서 `createdAt` 정렬과 `meetingStartedAt` 정렬이 서로 다른 답을 낸다.

같은 지적으로 **제목 변경 단언도 걷어냈다.** 서버는 예전에도 `updatedAt`으로 세우지 않았으므로
서버 테스트에서 "제목을 고쳐도 순서가 안 바뀐다"는 실패할 수 없는 단언이다. 그 보증이 필요한
자리는 heymoa-web의 `sortNotesByRecency`이고, 후속 이슈로 넘긴다.

**수정이 실제로 회귀를 잡는지 확인했다** — 구현의 정렬 키를 `it.createdAt`으로 되돌리고 돌려
이 테스트만 빨개지는 것을 보았다.

```
NoteQueryDaoIT > 기록을 시작한 순서 내림차순으로 세우고 기록 전 노트는 만든 시각으로 세운다() FAILED
```

### 2. [P2] 바뀐 목록 정렬 계약이 문서와 미러에 없다 — 수용

> public 노트 목록의 정렬 기준을 생성 시각에서 `meetingStartedAt ?: createdAt`으로 변경하지만,
> `NoteControllerDocsTest`의 설명과 docs 저장소 미러는 여전히 정렬 규칙을 반영하지 않습니다.
> `rules/api-contract.md:25,38-44`

**맞다.** 정확히는 예전 순서(`createdAt desc`)도 계약에 적혀 있지 않았다 — 소비자가 순서를
관찰로만 알고 있었다는 뜻이라, 바꾸는 김에 적는 것이 맞다.

`NoteControllerDocsTest`의 노트 목록 description 세 자리(성공·검증 실패·인가 실패)를 같이
고쳤다. 한 자리만 고치면 `restdocs-api-spec`이 스니펫을 합칠 때 어느 문구가 남는지가
실행 순서에 달린다.

| | |
|---|---|
| docs repo 커밋 | `develop/MVP2/contracts/openapi3-server.yml` |
| 재생성 | `./gradlew clean openapi3` |
| 실제 차이 | description 1줄. 경로·operation·schema 수 변화 없음 |

**`heymoa-web/openapi3.yml` 사본은 갱신하지 않았다.** 이번 차이가 operation description 한 줄
뿐이라 orval 생성물이 달라지지 않는다. 그 사본은 web 작업(후속 이슈)에서 계약 전체와 함께
맞춘다.

## 리뷰가 안 본 것

codex는 이 레포의 diff만 본다. **화면에 실제로 보이는 순서는 heymoa-web의
`sortNotesByRecency`가 `updatedAt`으로 다시 세운 결과**라, 이 브랜치만으로는 사용자가 보는
목록이 바뀌지 않는다. 이슈 본문의 체크박스와 후속 이슈에 남겼다.
