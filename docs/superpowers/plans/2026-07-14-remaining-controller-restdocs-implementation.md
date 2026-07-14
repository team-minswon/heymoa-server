# Remaining Controller REST Docs Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기존 사용자 API를 제외한 모든 실제 HTTP Controller operation을 REST Docs로 검증하고 `build/api-spec/openapi3.yml`에 성공·검증·핵심 업무 오류 계약을 완성한다.

**Architecture:** Controller별 `@WebMvcTest(XxxController::class)` 슬라이스에서 운영 Security와 전역 예외 처리를 사용하고 application service만 MockK로 격리한다. 각 테스트는 실제 요청/응답으로 resource snippet을 만들며, 기존 `OpenApi3Normalizer`가 operation 병합, 쿠키 보안, 공통 401, nullable/optional 및 예시를 최종 YAML에 반영한다.

**Tech Stack:** Kotlin, Spring MVC Test, Spring Security Test, Spring REST Docs, restdocs-api-spec 0.19.4, MockK, Jackson YAML, JUnit 5, AssertJ

## Global Constraints

- 승인된 설계 `docs/superpowers/specs/2026-07-14-restdocs-api-spec-design.md`의 문서 ID, 보안, 오류, nullable/optional 규칙을 유지한다.
- 실제 매핑이 없는 `FolderController`, `WorkspaceMemberController`는 문서 테스트를 만들지 않는다.
- 성공, 실제 Bean Validation 400, 실제 업무 403/404/409만 operation별로 기록한다.
- 보호 API 401은 기존 대표 테스트로 검증하고 모든 보호 operation에 공통 response reference로 적용한다.
- 문서 지원 코드는 `src/test/kotlin/com/heymoa/support/docs`, Controller 문서는 대상 Controller 패키지에 둔다.
- 모든 테스트 메서드는 Kotlin backtick 한글 이름을 사용한다.
- 최종 산출물은 `build/api-spec/openapi3.yml`이며 build 산출물은 커밋하지 않는다.

---

### Task 1: 공통 fixture와 최종 operation 전수 검증

**Files:**
- Modify: `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt`
- Modify: `src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt`
- Modify if required by the failing test: `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt`

**Interfaces:**
- Produces: workspace/project/note/session/segment TSID, 고정 시각, 이름과 설명 예시
- Verifies: 공개 auth 2개와 보호 API 16개에 대한 security/401 규칙 및 최종 operation ID 정규화

- [ ] **Step 1: fixture와 operation 보안 분류에 대한 실패 테스트를 작성한다**

  최종 operation 목록을 다음으로 고정한다: `refreshTokens`, `logout`, `createWorkspace`, `getWorkspaces`, `getWorkspace`, `changeDefaultWorkspace`, `updateWorkspace`, `createProject`, `getProjects`, `getProject`, `updateProject`, `deleteProject`, `createNote`, `getNotes`, `getNote`, `updateNote`, `startTranscriptionSession`, `getTranscriptionSession`, `getNoteTranscript`, `getCurrentUser`.

- [ ] **Step 2: 테스트를 실행해 새 fixture 또는 다중 operation 보정 요구 때문에 실패하는지 확인한다**

  Run: `rtk ./gradlew test --tests com.heymoa.support.docs.OpenApi3NormalizerTest`

- [ ] **Step 3: 공통 fixture와 필요한 최소 정규화만 구현한다**

  TSID는 모두 13자리 Crockford Base32 문자열, 시간은 `2026-07-14T01:02:03Z`, role은 `OWNER`, 전사 상태는 `READY`를 사용한다. 공개 path는 refresh/logout만 유지하며 그 외 operation은 `accessCookie`와 공통 401을 가진다.

- [ ] **Step 4: 지원 테스트를 통과시키고 커밋한다**

  Run: `rtk ./gradlew test --tests 'com.heymoa.support.docs.*'`

  Commit: `test: 전체 API 문서 fixture 확장`

### Task 2: AuthController 공개 API 문서화

**Files:**
- Create: `src/test/kotlin/com/heymoa/auth/presentation/api/AuthControllerDocsTest.kt`

**Interfaces:**
- Mocks: `RefreshTokensService`, `LogoutService`; actual: `AuthCookieWriter`
- Produces: `refreshTokens_Success`, `refreshTokens_InvalidRefreshTokenException`, `logout_Success`

- [ ] **Step 1: refresh/logout 계약 테스트를 작성한다**

  refresh는 optional `refresh_token` cookie, optional `User-Agent`, `X-Forwarded-For`의 첫 IP 전달, access/refresh `Set-Cookie`, message 응답을 검증한다. 잘못된 refresh token은 현재 전역 매핑 그대로 400 `BAD_REQUEST`를 기록한다. logout은 optional refresh cookie와 만료되는 두 `Set-Cookie`, message 응답을 기록한다. 두 operation 모두 `security: []` 대상이다.

- [ ] **Step 2: Docs 테스트를 실행해 snippet이 아직 없음을 확인한 뒤 통과시킨다**

  Run: `rtk ./gradlew test --tests com.heymoa.auth.presentation.api.AuthControllerDocsTest`

- [ ] **Step 3: 생성 resource의 header/cookie/response field를 검사하고 커밋한다**

  Commit: `test: 인증 API 문서화`

### Task 3: WorkspaceController API 문서화

**Files:**
- Create: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerDocsTest.kt`

**Interfaces:**
- Mocks: 다섯 Workspace application service
- Produces: `createWorkspace`, `getWorkspaces`, `getWorkspace`, `changeDefaultWorkspace`, `updateWorkspace` operation snippets

- [ ] **Step 1: 5개 성공 계약 테스트를 작성한다**

  workspace DTO는 `workspaceId`, `name`, nullable `description`, role enum `ADMIN|MEMBER`, `isDefault`를 기록한다. 목록은 `workspaces[]`, path/body TSID는 pattern/13자리/example을 기록하고 create는 201, 나머지는 200을 검증한다.

- [ ] **Step 2: 실제 validation과 핵심 오류 테스트를 작성한다**

  create/update의 blank name과 change-default의 잘못된 TSID는 `{operationId}_BadRequest` 400으로 기록한다. 조회/기본값 변경/수정에서 실제 service가 던지는 `WorkspaceNotFoundException` 404를 해당 operation에 기록하고, update의 `WorkspaceAccessDeniedException`은 403으로 기록한다.

- [ ] **Step 3: Docs 테스트를 실행하고 통과시킨다**

  Run: `rtk ./gradlew test --tests com.heymoa.workspace.presentation.api.WorkspaceControllerDocsTest`

- [ ] **Step 4: 커밋한다**

  Commit: `test: 워크스페이스 API 문서화`

### Task 4: ProjectController API 문서화

**Files:**
- Create: `src/test/kotlin/com/heymoa/project/presentation/api/ProjectControllerDocsTest.kt`

**Interfaces:**
- Mocks: 다섯 Project application service
- Produces: `createProject`, `getProjects`, `getProject`, `updateProject`, `deleteProject` operation snippets

- [ ] **Step 1: 5개 성공 계약 테스트를 작성한다**

  project DTO는 두 TSID, name(max 100), nullable description(max 1000), ISO-8601 `createdAt`/`updatedAt`을 기록한다. create 201, 조회/수정 200, delete 204를 실제 응답과 service 인자로 검증한다.

- [ ] **Step 2: validation과 핵심 오류 테스트를 작성한다**

  잘못된 path TSID와 blank/초과 body는 해당 operation의 400으로 기록한다. service의 `WorkspaceNotFoundException`, `WorkspaceAccessDeniedException`, `ProjectNotFoundException`을 실제 발생 operation에 404/403으로 기록하고 delete의 `ProjectHasNotesException`을 409로 기록한다.

- [ ] **Step 3: Docs 테스트를 실행하고 통과시킨 뒤 커밋한다**

  Run: `rtk ./gradlew test --tests com.heymoa.project.presentation.api.ProjectControllerDocsTest`

  Commit: `test: 프로젝트 API 문서화`

### Task 5: NoteController API 문서화

**Files:**
- Create: `src/test/kotlin/com/heymoa/note/presentation/api/NoteControllerDocsTest.kt`

**Interfaces:**
- Mocks: 네 Note application service
- Produces: `createNote`, `getNotes`, `getNote`, `updateNote` operation snippets

- [ ] **Step 1: 4개 성공 계약 테스트를 작성한다**

  note DTO는 note/project TSID, title(max 200), ISO-8601 `createdAt`/`updatedAt`을 기록한다. create 201과 나머지 200을 검증하고 목록은 `notes[]` 계약으로 기술한다.

- [ ] **Step 2: validation과 핵심 오류 테스트를 작성한다**

  잘못된 path TSID 및 blank/초과 title은 400, 실제 service의 `WorkspaceNotFoundException`, `ProjectNotFoundException`, `NoteNotFoundException`은 operation별 404로 기록한다.

- [ ] **Step 3: Docs 테스트를 실행하고 통과시킨 뒤 커밋한다**

  Run: `rtk ./gradlew test --tests com.heymoa.note.presentation.api.NoteControllerDocsTest`

  Commit: `test: 노트 API 문서화`

### Task 6: Transcription HTTP API 문서화

**Files:**
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionControllerDocsTest.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/api/TranscriptControllerDocsTest.kt`

**Interfaces:**
- Mocks: `StartTranscriptionSessionService`, `GetTranscriptionSessionService`, `GetNoteTranscriptService`
- Produces: `startTranscriptionSession`, `getTranscriptionSession`, `getNoteTranscript` operation snippets

- [ ] **Step 1: 3개 성공 계약 테스트를 작성한다**

  start request의 `audioFormat.mimeType`(max 100), positive `sampleRate`, positive `channels`를 기록한다. session response에는 session/note TSID, status enum `READY|ACTIVE|COMPLETED|INTERRUPTED`, ISO-8601 ready/started/ended 시각과 nullable end reason enum을 기록한다. transcript는 segment/session TSID, sequence, text, nullable millisecond offsets의 배열을 기록한다.

- [ ] **Step 2: validation과 핵심 오류 테스트를 작성한다**

  path/body 검증 400, start의 `ActiveTranscriptionSessionException` 409, session 조회의 `TranscriptionSessionNotFoundException` 404, note/transcript 접근의 `WorkspaceNotFoundException`, `ProjectNotFoundException`, `NoteNotFoundException` 404를 실제 service 예외로 기록한다.

- [ ] **Step 3: 두 Docs 테스트를 실행하고 통과시킨 뒤 커밋한다**

  Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.api.*DocsTest'`

  Commit: `test: 전사 HTTP API 문서화`

### Task 7: 최종 OpenAPI 전수 감사

**Files:**
- Modify if audit finds a generator gap: `src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt`
- Modify if required by a failing test: `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt`

**Interfaces:**
- Produces: 20-operation `build/api-spec/openapi3.yml`

- [ ] **Step 1: clean 상태에서 전체 테스트와 명세 생성을 실행한다**

  Run: `rtk ./gradlew clean test spotlessCheck openapi3`

- [ ] **Step 2: YAML을 구조적으로 검증한다**

  path/method operation은 20개, operationId는 모두 고유하고 `_Success` 등의 suffix가 없어야 한다. refresh/logout은 빈 security이고 401이 없어야 하며, 나머지는 `accessCookie`와 공통 401을 가져야 한다. 각 성공 status와 문서화한 400/403/404/409에는 실제 example/schema가 있어야 한다.

- [ ] **Step 3: field 계약을 표본이 아니라 전수 검사한다**

  모든 외부 ID는 string/13자리/pattern/example, enum은 전체 값, nullable 필드는 `nullable: true`, optional body/parameter는 required 목록에서 제외, request/response 시간은 `date-time`, cookie/header 계약은 auth operation에 존재하는지 확인한다.

- [ ] **Step 4: 전체 diff와 생성 산출물을 검사하고 필요한 최소 수정 후 재검증한다**

  Run: `rtk git diff --check && rtk git status --short && rtk ./gradlew test spotlessCheck openapi3`

- [ ] **Step 5: 남은 변경을 커밋한다**

  Commit: `test: 전체 REST API OpenAPI 명세 완성`
