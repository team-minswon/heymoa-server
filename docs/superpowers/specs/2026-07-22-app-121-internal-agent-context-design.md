# APP-121 — AI 내부 조회 API 설계

날짜: 2026-07-22
이슈: [APP-121](https://linear.app/minswon/issue/APP-121)
계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml` InternalAgentContext 2경로

## 목표

heymoa-ai가 채팅 컨텍스트를 당겨갈 내부 조회 API. 컨텍스트를 메시지 payload에 싣지 않는 설계(2026-07-22 재검토 확정)의 서버 카운터파트. APP-108(agentic 검색)·APP-76(scope=note 주입)을 unblock.

## API

| 경로 | operationId | 응답 |
|---|---|---|
| GET `/internal/v1/workspaces/{workspaceId}/notes` | getInternalWorkspaceNotes | `{notes:[{noteId,title,meetingStatus,createdAt,hasAnalysis}]}` |
| GET `/internal/v1/notes/{noteId}/context` | getInternalNoteContext | `{noteId,title,meetingStatus,transcript:[{text,startMs}],analysis:{overview,actionItems,insights}?}` / 404 NOTE_NOT_FOUND |

보안: `/internal/**` permitAll (SecurityConfig 기존 규칙, analysis callback과 동일 — 내부 네트워크 전용).

## 검토 결론 (자문자답)

- **어디에 두나**: 신규 `agentcontext` 패키지 — note+transcription+analysis를 조합하는 소비자 전용 read 계층. 각 도메인의 기존 QueryDao(`TranscriptQueryDao.findAllByNoteId`, `AnalysisJobQueryDao.findLatestResultByNoteId`)를 재사용하고, 워크스페이스 노트 목록만 신규 QueryDao.
- **hasAnalysis 판정**: 최신 SUCCEEDED 분석 존재 여부 — `findLatestResultByNoteId != null`을 목록 쿼리에서 exists 서브쿼리로.
- **startMs 매핑**: `TranscriptSegment.startedAtMs` → 계약의 `startMs`. 세션 여러 개(중지/재개)여도 기존 findAllByNoteId가 시간순 정렬을 보장하는지 구현 시 확인.
- **meetingStatus**: 현재 2-상태(IN_PROGRESS/ENDED) — 계약의 PAUSED는 APP-120에서 생긴다. 이 이슈는 현재 enum을 그대로 직렬화 (PAUSED 추가 시 자동 반영).
- **워크스페이스 검증 없음**: 내부 API는 인증 주체가 없다 — 존재하지 않는 workspaceId는 빈 목록, 노트 없음만 404.

## 테스트

- DocsTest: 두 경로 성공 + context 404. public 아님 — normalizer publicOperations에 두 경로 추가 필요 여부 확인(기존 internal callback 처리 방식 따름).
- IT: 목록(hasAnalysis 분기), context(분석 전 null·전사 시간순).

## 실행 방식

**inline (superpowers:executing-plans)** — 조회 전용 2경로, 기존 DAO 재사용, 마이그레이션·동시성 없음. dev에서 분기(APP-104와 독립).
