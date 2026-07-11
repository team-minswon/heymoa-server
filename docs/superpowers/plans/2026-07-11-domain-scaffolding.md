# Domain Scaffolding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** workspace, note, transcription 기능에 ID-only 엔티티와 기본 계층 골격 및 Flyway 스키마를 추가한다.

**Architecture:** 각 기능은 presentation/application/domain/infra 계층을 유지한다. 엔티티별 단일 조회 Service와 Repository를 만들고, 실제 API endpoint와 JPA 연관관계는 추가하지 않는다.

**Tech Stack:** Kotlin 2.3.21, Spring Boot 3.5.16, Hibernate ORM 6.6.53.Final, Hypersistence Utils 3.15.4, PostgreSQL, Flyway, JUnit 5

## Global Constraints

- 모든 공개 가능 ID는 `@Tsid` 기반 13자리 String을 사용한다.
- Service는 하나의 조회 유스케이스만 담당한다.
- Service 간 호출과 JPA 엔티티 연관관계를 만들지 않는다.
- 테스트 이름은 한글로 작성한다.
- 실제 endpoint, DTO, 예외, 비즈니스 필드는 추가하지 않는다.

---

### Task 1: 스키마와 TSID 계약 테스트

**Files:**
- Create: `src/test/kotlin/com/heymoa/common/infra/persistence/DomainScaffoldingIntegrationTest.kt`
- Create: `src/main/resources/db/migration/V2__domain_scaffolding.sql`

**Interfaces:**
- Consumes: 여섯 Spring Data JPA Repository
- Produces: 여섯 ID-only 테이블과 `folder_notes` 조인 테이블

- [ ] **Step 1: 실패하는 통합 테스트 작성** — 여섯 엔티티를 저장하고 ID 길이가 13인지 검증한다.
- [ ] **Step 2: RED 확인** — `rtk ./gradlew test --tests '*DomainScaffoldingIntegrationTest'`가 존재하지 않는 타입 때문에 실패해야 한다.
- [ ] **Step 3: Flyway 작성** — 여섯 엔티티 테이블과 Folder-Note 복합 PK/FK 조인 테이블을 생성한다.

### Task 2: Workspace 계층 골격

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceMember.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceMemberService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceMemberController.kt`

**Interfaces:**
- Produces: `findById(String)` Repository와 nullable 엔티티를 반환하는 조회 Service

- [ ] **Step 1: 두 ID-only 엔티티 작성**
- [ ] **Step 2: application Repository와 조회 Service 작성**
- [ ] **Step 3: JpaRepository, 구현체, 빈 Controller 작성**

### Task 3: Note 계층 골격

**Files:**
- Create: `src/main/kotlin/com/heymoa/note/domain/Note.kt`
- Create: `src/main/kotlin/com/heymoa/note/domain/Folder.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/NoteRepository.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/FolderRepository.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/GetNoteService.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/GetFolderService.kt`
- Create: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/note/infra/persistence/FolderJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/note/infra/persistence/FolderRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/NoteController.kt`
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/FolderController.kt`

**Interfaces:**
- Produces: 연관관계 없는 Note/Folder 계층과 Flyway 전용 N:M 조인 테이블

- [ ] **Step 1: 두 ID-only 엔티티 작성**
- [ ] **Step 2: application Repository와 조회 Service 작성**
- [ ] **Step 3: JpaRepository, 구현체, 빈 Controller 작성**

### Task 4: Transcription 계층 골격

**Files:**
- Create: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSession.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptSegment.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionRepository.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/TranscriptSegmentRepository.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/GetTranscriptionSessionService.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/GetTranscriptSegmentService.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptSegmentJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptSegmentRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionController.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptSegmentController.kt`

**Interfaces:**
- Produces: transcription session/segment 기본 계층

- [ ] **Step 1: 두 ID-only 엔티티 작성**
- [ ] **Step 2: application Repository와 조회 Service 작성**
- [ ] **Step 3: JpaRepository, 구현체, 빈 Controller 작성**

### Task 5: 검증

**Files:**
- Verify: 전체 신규 파일 및 기존 `AGENTS.md`

- [ ] **Step 1: GREEN 확인** — 대상 통합 테스트가 통과해야 한다.
- [ ] **Step 2: 포맷과 전체 회귀 확인** — `rtk ./gradlew spotlessCheck test build`가 성공해야 한다.
- [ ] **Step 3: diff 확인** — `rtk git diff --check`와 변경 범위를 확인한다.
