# 노트·전사의 후방 의존 해소 — 삭제 기여자 · 오디오 저장소 · 프로젝트 조회 — 구현 기록

- 이슈: APP-943 (PRO-57-I12). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I12-backward-edges.md`
- 선행: APP-994(I11)의 `ProjectReader` 를 그대로 쓴다

## 변경

| 무엇 | 어떻게 |
|---|---|
| 노트 삭제 → 분석 | 포트 `NoteDeletionContributor.analysisRequestIds(noteId)` 를 `note/application` 에 둔다(`NoteDeletionGuard` 와 같은 방식: 노트 소유, 분석 구현). 구현 `AnalysisRequestNoteDeletionContributor` 는 `analysis/application`. `DeleteNoteService` 는 `List<NoteDeletionContributor>` 를 받아 가드 다음, 노트 삭제 전에 같은 트랜잭션에서 `flatMap` 으로 모은다. 가드 순서·아웃박스 세 건·요청 식별자 예산·잘림 표시는 그대로 |
| 오디오 저장소 | `AudioObjectStore` 를 `git mv` 로 `shared/application/` 에 옮김(package·import 만 바뀜). S3 구현 위치·동작 그대로. 같은 패키지라 import 없이 쓰던 `AudioIngestHandler` 와 그 테스트에는 import 줄을 더함 |
| 전사 지표 | `TranscriptionMetrics` 의 `ProjectRepository?` → `ProjectReader?`. 테스트 목 3곳 타입만 교체, 단언 그대로 |
| 규칙 문서 | `harness/rules/architecture.md` — 포트 예외 문장에 소유 쪽 훅 설명 추가, `shared/application` 구조 줄에 `AudioObjectStore` |
| 허용 목록 | `backward-imports.txt` 3줄 삭제(DeleteNoteService→analysis, NoteAudioPurgeDispatcher→transcription, TranscriptionMetrics→project). 더한 줄 없음. `DeleteNoteService→diarization.DiarizationProperties` 는 I08 몫이라 남김 |

## 판단

- 포트 반환형은 `List<String>` 하나. 페이로드 조립(예산·잘림)은 노트 쪽 규칙이라 `DeleteNoteService` 에 그대로 둔다.
- 문자열 전체 이름(JPQL 등)에 `AudioObjectStore` 를 가리키는 곳 없음(`grep` 확인). 로거 선언 클래스 이동 없음(`AudioObjectStore` 는 인터페이스).

## 증거

- `rg -l 'import com[.]heymoa[.](analysis|transcription)' DeleteNoteService.kt NoteAudioPurgeDispatcher.kt` → 없음. `rg -l 'import com[.]heymoa[.]project' src/main/kotlin/com/heymoa/transcription` → 없음
- `./gradlew spotlessCheck build` 통과(4m34s). 삭제 서비스 단위·통합 테스트 단언 무변경
- 계약 해시: `clean test --tests '*DocsTest' openapi3` 후 openapi3.yml `2f7b0792…`·asyncapi.yml `56b8892c…` — 기준과 동일
- 리스너: 차이 없음
- 인벤토리: beans 1268 → 1270. 추가 두 줄은 `analysisRequestNoteDeletionContributor`(이 이슈의 새 빈)와 `projectReaderImpl`(APP-994 의 빈)
- 테스트 목록: 기준에서 빠지거나 이름이 바뀐 것 0건, 늘어난 것 31건(APP-994 기록과 같은 목록 — 선행 이슈들이 더한 테스트). 이 이슈는 테스트를 더하지 않았다

## 충돌이 날 만한 파일

`src/test/resources/boundary/backward-imports.txt`(줄 삭제끼리), `harness/rules/architecture.md`(포트 예외 문장·shared 트리 줄), 오디오 저장소 import 를 쓰는 전사·진단 파일의 import 블록.

## 남은 위험

- `NoteDeletionContributor` 구현이 없으면(분석 모듈을 뺀 조립) 요청 식별자가 빈 목록으로 나가 ai 가 느린 길로 찾는다. 지금은 분석이 항상 있다.
