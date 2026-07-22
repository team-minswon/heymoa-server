# APP-121 — AI 내부 조회 API 구현 계획

spec: [설계 문서](../specs/2026-07-22-app-121-internal-agent-context-design.md)
실행 방식: inline. 브랜치: `feature/app-121-ai-내부-조회-api-워크스페이스-노트-목록-노트-컨텍스트` (dev 기준)

## T1. agentcontext 패키지 — 조회 계층

- `application/InternalAgentContextQueryDao` + `dto/InternalWorkspaceNoteProjection`(@QueryProjection: noteId, title, meetingStatus, createdAt, hasAnalysis)
- `infra/persistence/InternalAgentContextQueryDaoImpl`: note ⋈ project(workspaceId), hasAnalysis = SUCCEEDED AnalysisJob exists 서브쿼리
- `application/GetInternalWorkspaceNotesService`, `GetInternalNoteContextService`(note 404 → NoteNotFoundException, `TranscriptQueryDao.findAllByNoteId` + `AnalysisJobQueryDao.findLatestResultByNoteId`(SUCCEEDED만 노출) 조합)
- IT: 목록 hasAnalysis 분기·다른 워크스페이스 노트 제외, context 분석 전 null·전사 시간순

## T2. presentation + DocsTest

- `presentation/api/InternalAgentContextController` + 응답 DTO 2종 (v2-draft InternalAgentContext 스키마)
- `OpenApi3Normalizer.publicOperations`에 두 내부 경로 추가 (accessCookie 미적용 — 기존 analysis callback 방식 확인 후 동일하게)
- DocsTest: 성공 2건 + context 404
- `./gradlew spotlessCheck build openapi3` + 생성 스펙 diff 확인 → PR
