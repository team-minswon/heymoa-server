# 회의 생애주기 경계 — 노트 · 녹음 세션 · 회의 종료 유스케이스 — 구현 기록

- 이슈: APP-947 (PRO-57-I13). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I13-meeting-lifecycle-boundary.md`
- plan 은 이 문서 하나다(코드·테스트·규칙 문서 변경이라 순서가 중요한 다파일 작업이 아니다).

## 두 안 비교와 선택

| | A. 회의 종료 유스케이스를 옮김 | B. 제자리(`analysis`) + 경계 선언 |
|---|---|---|
| 로거 이름 | `com.heymoa.analysis.application.EndMeetingService` 가 바뀐다 | 그대로 |
| 얻는 것 | 이름상 소속이 `note`/`transcription` 쪽으로 | 없음. 소속은 import 방향(analysis → note·transcription)이 이미 옳다 |
| 비용 | analysis 테스트 패키지·`AbstractWebTest` 목 설정·문서화 테스트 import 가 바뀐다. 「회의 생애주기」라는 도메인 폴더가 없어 `note` 로 가면 note → transcription 정리 핸들러 import 가 생긴다 | 없음 |

**선택: B.** 근거: 프로젝트 기본(로거를 선언한 클래스는 패키지 이동 금지)과 `harness/rules/logging.md` 의존 목록 대조.
- 목록은 `전사 공백 기록`·`전사 부착: `·`OutboundHttpLoggingInterceptor`·`TranscriptionStreamHandler` 공유 로거·알림 `heymoa error logs` 다. `EndMeetingService` 의 로그(`회의 종료 완료` INFO)는 어디에도 없다.
- Grafana 대시보드 4개(heymoa-overview·transcription·infra·ai-pipeline)의 패널 쿼리를 조회했다. 로거 이름(`scope_name`)을 쓰는 곳은 `scope_name=~"com.heymoa.transcription.*"`(전사 경고·에러, warn/error 한정)와 scope 상위 15 집계 표시뿐이고 `analysis`·`EndMeetingService` 를 가리키는 쿼리는 없다. 즉 옮겨도 깨지는 쿼리는 없지만 얻는 것도 없어 옮기지 않는다.

## 변경

| 무엇 | 어떻게 |
|---|---|
| `BoundaryRuleTest` | `UNITS = {note, transcription}` 를 한 단위로 선언. 단위 안 import 는 후방 판정에서 빼고, 순환 검사는 단위를 한 노드로 본다. 규칙 자체 시험 1개 추가. `MEETING_LIFECYCLE_ENTRYPOINTS` 선언(시작·종료·봉인·워치독 정산)과 파일이 선언한 자리에 있는지 보는 시험 2개 추가 |
| `backward-imports.txt` | 4줄 삭제(NoteQueryDaoImpl→MeetingAxis, q-join QTranscriptionSession, NoteTopicGauges·NoteTopicSubscriptionInterceptor→TranscriptionSocketRegistry): 모두 note → transcription 이라 같은 단위 안 의존이 됐다. 더한 줄 없음. 단위 밖 후방 import(note→project q-join 등)는 그대로 |
| `NoteSessionLock.kt` KDoc | 진입점 표와 잠금 전·후 구분 기록(코드 무변경) |
| `harness/rules/architecture.md` | 「노트와 전사는 한 단위입니다」 절 추가 |

## 안 바꾼 것

잠금 순서·트랜잭션 범위·이벤트 처리 시점·`EndMeetingService` 와 컨트롤러 호출. 프로덕션 코드 변경 없음(주석만).

## 충돌 가능 파일

`BoundaryRuleTest.kt`, `backward-imports.txt`(줄 삭제), `harness/rules/architecture.md`.

## 남은 위험

- 단위 선언이 note → transcription 소켓 레지스트리 import 도 가려 realtime 분리 때 그 간선이 목록에서 안 보인다. realtime 소속 판정은 `RealtimeOwnershipRuleTest` 가 따로 본다.
