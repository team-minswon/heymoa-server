# Note Realtime Transcription MVP Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Project 하위 Note CRUD와 단일 브라우저용 raw WebSocket 실시간 전사 파이프라인을 Fake STT·Fake Audio Archive 기반으로 구현한다.

**Architecture:** Note와 전사 세션의 상태·조회는 REST로 관리하고, 하나의 raw WebSocket 연결에서 브라우저의 binary audio와 서버의 JSON 전사 event를 양방향으로 전달한다. application은 공급자 중립 `StreamingSttClient`와 `AudioArchive` 경계를 사용하며, partial은 메모리에서만 전달하고 final은 별도 transaction commit 후 응답한다.

**Tech Stack:** Kotlin 2.3, Java 21, Spring Boot 3.5, Spring MVC/WebSocket/Security, JPA, Querydsl 7, PostgreSQL, Flyway, Kotest/MockK, JUnit 5/AssertJ, RestAssured, Testcontainers

## Global Constraints

- 모든 shell 명령은 프로젝트 규칙에 따라 `rtk`로 시작한다.
- 각 `@Service`는 하나의 use case만 담당하고 Service가 다른 Service를 호출하지 않는다.
- 공통 orchestration과 재사용 로직은 application의 `Handler`가 담당한다.
- application의 interface는 repository, QueryDao, STT, audio archive 같은 외부 경계에만 둔다.
- application package는 `query`, `handler`, `port` 하위 package 없이 평평하게 두고 DTO만 `application/dto`에 둔다.
- REST DTO는 `presentation/api/dto`, WebSocket JSON DTO는 `presentation/ws/dto`에 둔다.
- 외부 식별자는 13자리 TSID `String`이며 엔티티 ID는 `@Tsid`, DB는 `VARCHAR(13)`을 사용한다.
- 엔티티는 private constructor, 정적 factory, `final var`와 `private set`으로 불변식을 보호한다.
- Swagger 어노테이션은 presentation/api Controller와 REST DTO에만 둔다.
- 단위 테스트는 Kotest `DescribeSpec`과 MockK, 통합/E2E는 JUnit 5와 AssertJ를 사용한다.
- 통합 테스트는 대상 클래스명에 `IT`, E2E는 `E2eTest`를 붙이고 한글 backtick 메서드명을 사용하며 `@DisplayName`은 사용하지 않는다.
- STT와 audio archive Fake는 `local`, `test` profile에서만 활성화하고 production에는 fallback Fake를 제공하지 않는다.
- 세션당 브라우저 WebSocket은 하나뿐이며 STOMP, SockJS, Socket.IO, broker, viewer broadcast를 추가하지 않는다.
- partial은 저장하지 않고 final은 실제 DB commit 이후에만 전송한다.

## File Structure

### Note

- `note/domain/Note.kt`: Project 소속, 제목 불변식, 제목 변경
- `note/application/NoteAccessHandler.kt`: Note/Project/Workspace 멤버 접근과 Note 비관적 락
- `note/application/{CreateNoteService,GetNoteService,GetNotesService,UpdateNoteService}.kt`: 단일 Note use case
- `note/application/{NoteRepository,NoteQueryDao}.kt`: 쓰기와 조회 경계
- `note/application/dto/{CreateNoteCommand,UpdateNoteCommand,NoteResult,NoteProjection}.kt`: Command, Result, Querydsl Projection
- `note/application/exception/NoteNotFoundException.kt`: 존재 은닉용 application 예외
- `note/infra/persistence/{NoteJpaRepository,NoteRepositoryImpl,NoteQueryDaoImpl}.kt`: Spring Data JPA 및 Querydsl 구현
- `note/presentation/api/NoteController.kt`, `note/presentation/api/dto/{NoteRequest,NoteResponse,NoteListResponse}.kt`: REST/OpenAPI 계약

### Transcription

- `transcription/domain/TranscriptionSession.kt`: 세션 상태 전이와 종료 불변식
- `transcription/domain/TranscriptSegment.kt`: 확정 전사 segment
- `transcription/domain/{TranscriptionSessionStatus,TranscriptionSessionEndReason}.kt`: 영속 enum
- `transcription/application/StreamingSttClient.kt`, `StreamingSttConnection.kt`, `StreamingSttEvent.kt`: 공급자 중립 STT 경계
- `transcription/application/AudioArchive.kt`, `AudioArchiveSink.kt`: 원본 오디오 저장 경계
- `transcription/application/TranscriptionSessionLifecycleHandler.kt`: activate/complete/interrupt transaction
- `transcription/application/PersistFinalTranscriptHandler.kt`: final segment 최외곽 transaction
- `transcription/application/TranscriptionStreamHandler.kt`: session runtime registry와 stream orchestration
- `transcription/application/{StartTranscriptionSessionService,GetTranscriptionSessionService,GetNoteTranscriptService}.kt`: REST use case
- `transcription/application/{TranscriptionSessionRepository,TranscriptSegmentRepository,TranscriptQueryDao}.kt`: persistence/query 경계
- `transcription/application/dto/{AudioFormat,StartTranscriptionSessionCommand,TranscriptionSessionResult,TranscriptSegmentProjection,ActivatedTranscriptionSession,PersistFinalTranscriptCommand,TranscriptSegmentResult,TranscriptionStreamEvent}.kt`: audio format, command/result/projection, 내부 stream event
- `transcription/infra/stt/fake/FakeStreamingSttClient.kt`, `transcription/infra/audio/fake/FakeAudioArchive.kt`: local/test Fake
- `transcription/infra/persistence/{TranscriptionSessionJpaRepository,TranscriptionSessionRepositoryImpl,TranscriptSegmentJpaRepository,TranscriptSegmentRepositoryImpl,TranscriptQueryDaoImpl}.kt`: JPA 및 Querydsl 구현
- `transcription/presentation/api/{TranscriptionSessionController,TranscriptController}.kt`, `transcription/presentation/api/dto/{StartTranscriptionSessionRequest,TranscriptionSessionResponse,TranscriptResponse}.kt`: session/transcript REST
- `transcription/presentation/ws/{TranscriptionWebSocketConfig,TranscriptionWebSocketHandler}.kt`, `transcription/presentation/ws/dto/{TranscriptionClientMessage,TranscriptionClientMessageType,TranscriptionServerMessage,TranscriptionServerMessageType,TranscriptionErrorCode}.kt`: raw WebSocket 설정, handler, JSON 계약

### Cross-cutting

- `build.gradle.kts`: `spring-boot-starter-websocket`
- `application.yml`: transcription timeout/frame 설정
- `V1__init.sql`: Note, session, segment 최종 schema와 index
- `project/application/DeleteProjectService.kt`: Note 존재 시 hard delete 방지
- `common/presentation/api/{GlobalExceptionHandler.kt,response/AppErrorType.kt}`: 새 오류 매핑

---

### Task 1: Note Domain and Persistence

**Files:**
- Modify: `src/main/kotlin/com/heymoa/note/domain/Note.kt`
- Modify: `src/main/kotlin/com/heymoa/note/application/NoteRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteRepositoryImpl.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Create: `src/test/kotlin/com/heymoa/note/domain/NoteTest.kt`
- Create: `src/test/kotlin/com/heymoa/note/infra/persistence/NoteRepositoryIT.kt`

**Interfaces:**
- Produces: `Note.create(projectId: String, title: String)`, `Note.updateTitle(title: String)`, `NoteRepository.save`, `findById`, `findByIdForUpdate`, `existsByProjectId`
- Consumes: existing `Project` table and `AuditableEntity`

- [ ] **Step 1: Write failing Note domain tests**

```kotlin
class NoteTest : DescribeSpec({
    describe("Note를 생성하면") {
        it("제목 공백을 제거하고 프로젝트 ID를 보존한다") {
            val note = Note.create("0HZX2K7M9Q4AB", " 주간 회의 ")
            note.projectId shouldBe "0HZX2K7M9Q4AB"
            note.title shouldBe "주간 회의"
        }
        it("빈 제목과 이백 자 초과 제목을 거부한다") {
            shouldThrow<IllegalArgumentException> { Note.create("0HZX2K7M9Q4AB", "   ") }
            shouldThrow<IllegalArgumentException> {
                Note.create("0HZX2K7M9Q4AB", "가".repeat(201))
            }
        }
        it("열세 자리가 아닌 프로젝트 ID를 거부한다") {
            shouldThrow<IllegalArgumentException> { Note.create("short", "회의") }
        }
    }
    describe("Note 제목을 변경하면") {
        it("생성과 같은 정규화를 적용한다") {
            val note = Note.create("0HZX2K7M9Q4AB", "기존")
            note.updateTitle(" 변경 ")
            note.title shouldBe "변경"
        }
    }
})
```

- [ ] **Step 2: Run the domain test and verify RED**

Run: `rtk ./gradlew test --tests 'com.heymoa.note.domain.NoteTest'`

Expected: FAIL because the scaffold `Note` has no factory, `projectId`, `title`, or `updateTitle`.

- [ ] **Step 3: Implement the Note entity**

```kotlin
@Entity
@Table(name = "notes")
class Note private constructor(
    @Column(length = 13, nullable = false)
    val projectId: String,
    title: String,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    final var title: String = normalizeTitle(title)
        private set

    init { require(projectId.length == 13) { "프로젝트 ID는 13자리여야 합니다." } }

    fun updateTitle(title: String) { this.title = normalizeTitle(title) }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        fun create(projectId: String, title: String) = Note(projectId, title)
        private fun normalizeTitle(value: String) = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_TITLE_LENGTH) {
                "노트 제목은 1~200자여야 합니다."
            }
        }
    }
}
```

- [ ] **Step 4: Replace the Note repository scaffold and migration**

```kotlin
interface NoteRepository {
    fun save(note: Note): Note
    fun findById(id: String): Note?
    fun findByIdForUpdate(id: String): Note?
    fun existsByProjectId(projectId: String): Boolean
}

interface NoteJpaRepository : JpaRepository<Note, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Note n where n.id = :id")
    fun findByIdForUpdate(id: String): Note?
    fun existsByProjectId(projectId: String): Boolean
}
```

Replace `notes` in `V1__init.sql` with `project_id`, `title`, audit timestamps, FK to `projects`, and `idx_notes_project_created(project_id, created_at DESC, id DESC)`. Keep `folder_notes` and its FK intact.

- [ ] **Step 5: Write and run persistence integration tests**

```kotlin
class NoteRepositoryIT(
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `노트는 프로젝트 외래 키와 열세 자리 TSID를 가진다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))

        assertThat(note.id).hasSize(13)
        assertThat(note.projectId).isEqualTo(project.id)
    }

    @Test
    fun `존재하지 않는 프로젝트의 노트는 저장할 수 없다`() {
        assertThatThrownBy {
            noteJpaRepository.saveAndFlush(Note.create("0HZX2K7M9Q4AB", "회의"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
```

Run: `rtk ./gradlew test --tests 'com.heymoa.note.*'`

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/note src/main/resources/db/migration/V1__init.sql src/test/kotlin/com/heymoa/note
rtk git commit -m "feat: add note domain and persistence"
```

---

### Task 2: Note Access, Query, and Use Cases

**Files:**
- Create: `src/main/kotlin/com/heymoa/note/application/NoteAccessHandler.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/NoteQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/CreateNoteService.kt`
- Modify: `src/main/kotlin/com/heymoa/note/application/GetNoteService.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/GetNotesService.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/UpdateNoteService.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/dto/CreateNoteCommand.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/dto/UpdateNoteCommand.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/dto/NoteResult.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/dto/NoteProjection.kt`
- Create: `src/main/kotlin/com/heymoa/note/application/exception/NoteNotFoundException.kt`
- Modify: `src/main/kotlin/com/heymoa/project/application/ProjectRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteQueryDaoImpl.kt`
- Test: `src/test/kotlin/com/heymoa/note/application/NoteAccessHandlerTest.kt`
- Test: `src/test/kotlin/com/heymoa/note/application/CreateNoteServiceTest.kt`
- Test: `src/test/kotlin/com/heymoa/note/application/UpdateNoteServiceTest.kt`
- Test: `src/test/kotlin/com/heymoa/note/infra/persistence/NoteQueryDaoIT.kt`

**Interfaces:**
- Produces: `NoteAccessHandler.requireProjectMember`, `requireNoteMember`, `requireNoteMemberForUpdate`; four Note services; `NoteQueryDao`
- Consumes: Task 1 `NoteRepository`; existing `WorkspaceMemberRepository`; extended `ProjectRepository.findById`

- [ ] **Step 1: Write failing access and service tests**

Cover these exact branches with MockK:

```kotlin
accessHandler.requireProjectMember(userId, projectId) // returns Project for a member
accessHandler.requireProjectMember(userId, projectId) // ProjectNotFoundException when absent
accessHandler.requireProjectMember(userId, projectId) // WorkspaceNotFoundException when non-member
accessHandler.requireNoteMember(userId, noteId)       // NoteNotFoundException when absent
createNoteService(CreateNoteCommand(userId, projectId, " 회의 "))
updateNoteService(UpdateNoteCommand(userId, noteId, " 변경 "))
```

Run: `rtk ./gradlew test --tests 'com.heymoa.note.application.*Test'`

Expected: FAIL because the access Handler, DTOs, and services do not exist.

- [ ] **Step 2: Add the exact application DTOs and repository method**

```kotlin
data class CreateNoteCommand(val userId: String, val projectId: String, val title: String)
data class UpdateNoteCommand(val userId: String, val noteId: String, val title: String)

data class NoteResult(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(note: Note): NoteResult = NoteResult(
            noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." },
            projectId = note.projectId,
            title = note.title,
            createdAt = note.createdAt,
            updatedAt = note.updatedAt,
        )
    }
}

data class NoteProjection @QueryProjection constructor(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)
```

Add `fun findById(id: String): Project?` to `ProjectRepository` and implement it with `findByIdOrNull`.

- [ ] **Step 3: Implement `NoteAccessHandler` without Service-to-Service calls**

```kotlin
@Component
class NoteAccessHandler(
    private val noteRepository: NoteRepository,
    private val projectRepository: ProjectRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    fun requireProjectMember(userId: String, projectId: String): Project =
        requireProjectMember(projectRepository.findById(projectId) ?: throw ProjectNotFoundException(), userId)

    fun requireNoteMember(userId: String, noteId: String): Note =
        requireNoteMember(noteRepository.findById(noteId) ?: throw NoteNotFoundException(), userId)

    fun requireNoteMemberForUpdate(userId: String, noteId: String): Note =
        requireNoteMember(noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException(), userId)

    private fun requireNoteMember(note: Note, userId: String): Note {
        requireProjectMember(userId, note.projectId)
        return note
    }

    private fun requireProjectMember(project: Project, userId: String): Project {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return project
    }
}
```

- [ ] **Step 4: Implement single-purpose Note services**

```kotlin
@Service
class CreateNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
) {
    @Transactional
    operator fun invoke(command: CreateNoteCommand): NoteResult {
        noteAccessHandler.requireProjectMember(command.userId, command.projectId)
        return NoteResult.from(noteRepository.save(Note.create(command.projectId, command.title)))
    }
}

@Service
class GetNotesService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteQueryDao: NoteQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, projectId: String): List<NoteProjection> {
        noteAccessHandler.requireProjectMember(userId, projectId)
        return noteQueryDao.findAllByProjectId(projectId)
    }
}

@Service
class GetNoteService(private val noteAccessHandler: NoteAccessHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteResult =
        NoteResult.from(noteAccessHandler.requireNoteMember(userId, noteId))
}

@Service
class UpdateNoteService(private val noteAccessHandler: NoteAccessHandler) {
    @Transactional
    operator fun invoke(command: UpdateNoteCommand): NoteResult {
        val note = noteAccessHandler.requireNoteMember(command.userId, command.noteId)
        note.updateTitle(command.title)
        return NoteResult.from(note)
    }
}
```

- [ ] **Step 5: Implement Querydsl Note lookup and its IT**

```kotlin
interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteProjection>
}
```

`NoteQueryDaoImpl` must use `QNoteProjection`, filter by `note.projectId`, and order by `createdAt DESC, id DESC`. `NoteQueryDaoIT` saves two Projects and verifies newest-first ordering plus cross-Project isolation.

Run: `rtk ./gradlew test --tests 'com.heymoa.note.application.*Test' --tests 'com.heymoa.note.infra.persistence.NoteQueryDaoIT'`

Expected: PASS.

- [ ] **Step 6: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/note src/main/kotlin/com/heymoa/project src/test/kotlin/com/heymoa/note
rtk git commit -m "feat: add note application use cases"
```

---

### Task 3: Note REST API and Project Delete Guard

**Files:**
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/NoteController.kt`
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteRequest.kt`
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteResponse.kt`
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteListResponse.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/exception/ProjectHasNotesException.kt`
- Modify: `src/main/kotlin/com/heymoa/project/application/DeleteProjectService.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Test: `src/test/kotlin/com/heymoa/project/application/DeleteProjectServiceTest.kt`
- Create: `src/test/kotlin/com/heymoa/note/presentation/api/NoteControllerE2eTest.kt`
- Modify: `src/test/kotlin/com/heymoa/project/presentation/api/ProjectControllerE2eTest.kt`

**Interfaces:**
- Produces: four Note REST endpoints and `PROJECT_HAS_NOTES` 409 mapping
- Consumes: Task 2 Note services and Task 1 `NoteRepository.existsByProjectId`

- [ ] **Step 1: Add failing delete guard tests**

Add to `DeleteProjectServiceTest`:

```kotlin
it("노트가 있는 프로젝트 삭제를 거부한다") {
    every { noteRepository.existsByProjectId(projectId) } returns true
    shouldThrow<ProjectHasNotesException> { service(userId, workspaceId, projectId) }
    verify(exactly = 0) { projectRepository.delete(any()) }
}
```

Update existing test setup for the new `NoteRepository` dependency and return `false` in successful deletion cases.

Run: `rtk ./gradlew test --tests 'com.heymoa.project.application.DeleteProjectServiceTest'`

Expected: FAIL because the guard and exception do not exist.

- [ ] **Step 2: Implement Project delete guard and error mapping**

```kotlin
if (noteRepository.existsByProjectId(projectId)) throw ProjectHasNotesException()
projectRepository.delete(project)
```

Add `PROJECT_HAS_NOTES(HttpStatus.CONFLICT, "노트가 있는 프로젝트는 삭제할 수 없습니다.")` and map `ProjectHasNotesException` plus `NoteNotFoundException` in `GlobalExceptionHandler`.

- [ ] **Step 3: Implement REST DTOs and Controller**

```kotlin
data class NoteRequest(
    @field:NotBlank @field:Size(max = Note.MAX_TITLE_LENGTH)
    val title: String,
)

data class NoteResponse(
    val noteId: String,
    val projectId: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)
data class NoteListResponse(val notes: List<NoteResponse>)
```

Controller mappings:

```text
POST  /v1/projects/{projectId}/notes -> 201
GET   /v1/projects/{projectId}/notes -> 200
GET   /v1/notes/{noteId}             -> 200
PATCH /v1/notes/{noteId}             -> 200
```

Every path ID uses `@Size(min = 13, max = 13)`. Controller maps `UserPrincipal.userId` into application commands and maps Result/Projection into `NoteResponse`. Add OpenAPI annotations only here and in REST DTOs.

- [ ] **Step 4: Write Note and Project E2E regression tests**

`NoteControllerE2eTest` must cover:

```kotlin
@Test fun `MEMBER는 노트를 생성하고 목록 상세 수정으로 조회한다`()
@Test fun `다른 워크스페이스 사용자는 노트를 조회할 수 없다`()
@Test fun `잘못된 제목과 경로 ID를 거부한다`()
@Test fun `인증 쿠키가 없으면 노트 조회를 거부한다`()
```

Add to `ProjectControllerE2eTest`:

```kotlin
@Test
fun `노트가 있는 프로젝트는 삭제할 수 없다`() {
    // save Note under Project; DELETE; expect 409 and PROJECT_HAS_NOTES; assert both rows remain
}
```

Run: `rtk ./gradlew test --tests 'com.heymoa.note.presentation.api.NoteControllerE2eTest' --tests 'com.heymoa.project.*'`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/note src/main/kotlin/com/heymoa/project src/main/kotlin/com/heymoa/common src/test/kotlin/com/heymoa/note src/test/kotlin/com/heymoa/project
rtk git commit -m "feat: add note API and protect project deletion"
```

---

### Task 4: Transcription Domain and Schema

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSession.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptSegment.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSessionStatus.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSessionEndReason.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Create: `src/test/kotlin/com/heymoa/transcription/domain/TranscriptionSessionTest.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/domain/TranscriptSegmentTest.kt`

**Interfaces:**
- Produces: session `create`, `activate`, `complete`, `interrupt`; segment `create`
- Consumes: Task 1 Note FK and `AuditableEntity`

- [ ] **Step 1: Write failing session state tests**

```kotlin
describe("전사 세션 상태를 변경하면") {
    val createdAt = Instant.parse("2026-07-13T00:00:00Z")
    val expiresAt = createdAt.plusSeconds(60)
    fun ready() = TranscriptionSession.create("0HZX2K7M9Q4AB", "audio/webm", 48_000, 1, expiresAt)

    it("READY를 ACTIVE로 전환한다") {
        val session = ready()
        session.activate(createdAt)
        session.status shouldBe TranscriptionSessionStatus.ACTIVE
        session.startedAt shouldBe createdAt
    }
    it("ACTIVE를 COMPLETED로 전환한다") {
        val session = ready().also { it.activate(createdAt) }
        val endedAt = createdAt.plusSeconds(10)
        session.complete(endedAt)
        session.status shouldBe TranscriptionSessionStatus.COMPLETED
        session.endedAt shouldBe endedAt
        session.endReason.shouldBeNull()
    }
    it("READY를 사유와 함께 INTERRUPTED로 전환한다") {
        val session = ready()
        session.interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, createdAt)
        session.status shouldBe TranscriptionSessionStatus.INTERRUPTED
        session.endReason shouldBe TranscriptionSessionEndReason.CLIENT_DISCONNECTED
    }
    it("종결 상태를 다시 변경할 수 없다") {
        val session = ready().also { it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, createdAt) }
        shouldThrow<IllegalArgumentException> { session.activate(createdAt) }
    }
    it("만료 시각 이후 READY 활성화를 거부한다") {
        shouldThrow<IllegalArgumentException> { ready().activate(expiresAt) }
    }
}
```

`TranscriptSegmentTest` verifies nonblank text, positive sequence, nullable timestamps, nonnegative timestamps, and `endedAtMs >= startedAtMs` when both are present.

- [ ] **Step 2: Run domain tests and verify RED**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.domain.*Test'`

Expected: FAIL because both entities are ID-only scaffolds.

- [ ] **Step 3: Implement enums and session entity**

```kotlin
enum class TranscriptionSessionStatus { READY, ACTIVE, COMPLETED, INTERRUPTED }
enum class TranscriptionSessionEndReason {
    CLIENT_DISCONNECTED, READY_TIMEOUT, STT_FAILURE, AUDIO_ARCHIVE_FAILURE, INTERNAL_ERROR
}
```

`TranscriptionSession.create(noteId, audioMimeType, audioSampleRate, audioChannels, readyExpiresAt)` validates 13-char Note ID, nonblank MIME type up to 100 chars, and positive sample rate/channels. `activate(now)` only accepts unexpired READY, `complete(now)` only ACTIVE, and `interrupt(reason, now)` only READY/ACTIVE.

- [ ] **Step 4: Implement TranscriptSegment entity**

```kotlin
fun create(
    transcriptionSessionId: String,
    sequence: Long,
    text: String,
    startedAtMs: Long?,
    endedAtMs: Long?,
): TranscriptSegment
```

Normalize text with `trim()`, reject blank text, and preserve nullable provider timestamps.

- [ ] **Step 5: Expand Flyway schema**

Replace both ID-only tables. Add all columns/check constraints from the approved spec, a partial unique index:

```sql
CREATE UNIQUE INDEX uk_transcription_sessions_note_open
    ON transcription_sessions (note_id)
    WHERE status IN ('READY', 'ACTIVE');
```

Add `(transcription_session_id, sequence)` uniqueness and session/segment query indexes. Do not add cascade deletes.

- [ ] **Step 6: Run tests and commit**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.domain.*Test' --tests 'com.heymoa.note.infra.persistence.NoteRepositoryIT'`

Expected: PASS and Hibernate schema validation succeeds.

```bash
rtk git add src/main/kotlin/com/heymoa/transcription/domain src/main/resources/db/migration/V1__init.sql src/test/kotlin/com/heymoa/transcription/domain
rtk git commit -m "feat: add transcription session domain"
```

---

### Task 5: Transcription Persistence and Queries

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/TranscriptSegmentRepository.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/TranscriptQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptSegmentProjection.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptSegmentJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptSegmentRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptQueryDaoImpl.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionRepositoryIT.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/persistence/TranscriptQueryDaoIT.kt`

**Interfaces:**
- Produces: locked session lookup, open-session lookup, segment save, Note transcript query
- Consumes: Task 4 entities

- [ ] **Step 1: Write failing repository and QueryDao integration tests**

`TranscriptionSessionRepositoryIT` verifies 13-char IDs, Note FK, enum persistence, and the partial unique index. `TranscriptQueryDaoIT` creates two sessions for one Note and one session for another Note, then asserts cross-session order and isolation.

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.infra.persistence.*IT'`

Expected: FAIL because repository methods and QueryDao do not exist.

- [ ] **Step 2: Define exact persistence interfaces**

```kotlin
interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession
    fun findById(id: String): TranscriptionSession?
    fun findByIdForUpdate(id: String): TranscriptionSession?
    fun findOpenByNoteId(noteId: String): TranscriptionSession?
}

interface TranscriptSegmentRepository {
    fun save(segment: TranscriptSegment): TranscriptSegment
}

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>
}
```

- [ ] **Step 3: Implement Spring Data locks and Querydsl projection**

Use `@Lock(PESSIMISTIC_WRITE)` JPQL for `findByIdForUpdate`. Define `findFirstByNoteIdAndStatusIn` for open sessions. `TranscriptSegmentProjection` fields are `segmentId`, `transcriptionSessionId`, `sequence`, `text`, `startedAtMs`, `endedAtMs`.

`TranscriptQueryDaoImpl` joins `TranscriptSegment` to `TranscriptionSession` on the string ID, filters `session.noteId`, and orders by `session.startedAt.asc().nullsFirst()`, `session.id.asc()`, `segment.sequence.asc()`.

- [ ] **Step 4: Run integration tests and commit**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.infra.persistence.*IT'`

Expected: PASS.

```bash
rtk git add src/main/kotlin/com/heymoa/transcription src/test/kotlin/com/heymoa/transcription
rtk git commit -m "feat: add transcription persistence queries"
```

---

### Task 6: Session Creation, Status, and Transcript REST

**Files:**
- Create: `src/main/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionService.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/GetTranscriptionSessionService.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/GetTranscriptSegmentService.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/GetNoteTranscriptService.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/AudioFormat.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/StartTranscriptionSessionCommand.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptionSessionResult.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/exception/ActiveTranscriptionSessionException.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/exception/TranscriptionSessionNotFoundException.kt`
- Create: `src/main/kotlin/com/heymoa/common/infra/time/ClockConfig.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionController.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptSegmentController.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptController.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/dto/StartTranscriptionSessionRequest.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/dto/TranscriptionSessionResponse.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/api/dto/TranscriptResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionServiceIT.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionControllerE2eTest.kt`

**Interfaces:**
- Produces: session POST/GET and Note transcript GET
- Consumes: `NoteAccessHandler.requireNoteMemberForUpdate`, Task 5 repositories/QueryDao

- [ ] **Step 1: Write failing session creation IT**

Use the production UTC `Clock` bean and persist an explicitly past `readyExpiresAt` for expiration cases. Cover:

```kotlin
@Test fun `접근 가능한 노트에 READY 세션을 생성한다`()
@Test fun `활성 가능 세션이 있으면 새 세션을 거부한다`()
@Test fun `만료된 READY 세션을 중단하고 새 세션을 생성한다`()
@Test fun `동시 생성 요청은 하나만 성공한다`()
```

The concurrency test uses two executor tasks, a start latch, and AssertJ to confirm exactly one success and one `ActiveTranscriptionSessionException`, followed by one open DB row.

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.StartTranscriptionSessionServiceIT'`

Expected: FAIL because the service is absent.

- [ ] **Step 2: Implement session services**

```kotlin
@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(command: StartTranscriptionSessionCommand): TranscriptionSessionResult {
        noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        val now = clock.instant()
        transcriptionSessionRepository.findOpenByNoteId(command.noteId)?.let { open ->
            if (open.status == READY && !open.readyExpiresAt.isAfter(now)) {
                open.interrupt(READY_TIMEOUT, now)
            } else throw ActiveTranscriptionSessionException()
        }
        return TranscriptionSessionResult.from(
            transcriptionSessionRepository.save(
                TranscriptionSession.create(
                    noteId = command.noteId,
                    audioMimeType = command.audioFormat.mimeType,
                    audioSampleRate = command.audioFormat.sampleRate,
                    audioChannels = command.audioFormat.channels,
                    readyExpiresAt = now.plusSeconds(60),
                ),
            ),
        )
    }
}
```

Use these application DTOs consistently:

```kotlin
data class AudioFormat(val mimeType: String, val sampleRate: Int, val channels: Int)
data class StartTranscriptionSessionCommand(
    val userId: String,
    val noteId: String,
    val audioFormat: AudioFormat,
)
data class TranscriptionSessionResult(
    val sessionId: String,
    val noteId: String,
    val status: TranscriptionSessionStatus,
    val readyExpiresAt: Instant,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val endReason: TranscriptionSessionEndReason?,
) {
    companion object { fun from(session: TranscriptionSession): TranscriptionSessionResult = TranscriptionSessionResult(
        sessionId = requireNotNull(session.id) { "저장된 전사 세션 ID가 없습니다." },
        noteId = session.noteId,
        status = session.status,
        readyExpiresAt = session.readyExpiresAt,
        startedAt = session.startedAt,
        endedAt = session.endedAt,
        endReason = session.endReason,
    ) }
}
```

Add a single application-wide UTC clock bean:

```kotlin
@Configuration
class ClockConfig {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
```

`GetTranscriptionSessionService(userId, sessionId)` loads session, applies Note access, then returns Result. `GetNoteTranscriptService(userId, noteId)` applies Note access and returns `TranscriptQueryDao.findAllByNoteId`.

- [ ] **Step 3: Implement REST contracts and error mapping**

Mappings:

```text
POST /v1/notes/{noteId}/transcription-sessions -> 201
GET  /v1/transcription-sessions/{sessionId}    -> 200
GET  /v1/notes/{noteId}/transcript             -> 200
```

`StartTranscriptionSessionRequest.AudioFormatRequest` validates nonblank MIME up to 100, positive `sampleRate`, positive `channels`. Add `TRANSCRIPTION_SESSION_NOT_FOUND` 404 and `ACTIVE_TRANSCRIPTION_SESSION` 409 to `AppErrorType` and `GlobalExceptionHandler`.

- [ ] **Step 4: Add REST E2E tests**

Test session creation returns READY and expiration, status GET returns state/timestamps/reason, transcript GET combines committed segments, non-member gets 404, invalid audio metadata gets 400.

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.StartTranscriptionSessionServiceIT' --tests 'com.heymoa.transcription.presentation.api.TranscriptionSessionControllerE2eTest'`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/transcription src/main/kotlin/com/heymoa/common src/test/kotlin/com/heymoa/transcription
rtk git commit -m "feat: add transcription session REST API"
```

---

### Task 7: STT and Audio Archive Boundaries with Fakes

**Files:**
- Create: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttClient.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttConnection.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttEvent.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/AudioArchive.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/AudioArchiveSink.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/stt/fake/FakeStreamingSttClient.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/audio/fake/FakeAudioArchive.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/stt/fake/FakeStreamingSttClientTest.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/audio/fake/FakeAudioArchiveTest.kt`

**Interfaces:**
- Produces: provider/archive ports and deterministic test controls
- Consumes: Task 6 `AudioFormat`

- [ ] **Step 1: Write failing Fake contract tests**

```kotlin
it("chunk 수에 따라 고정 partial과 final을 발생시킨다")
it("테스트가 session connection에 partial final failure를 직접 발생시킨다")
it("finish는 남은 final callback을 마친 뒤 반환한다")
it("Fake archive는 chunk 수와 byte 수 및 complete abort를 기록한다")
```

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.infra.*.fake.*Test'`

Expected: FAIL because the boundary and Fake types do not exist.

- [ ] **Step 2: Define provider-neutral ports**

```kotlin
interface StreamingSttClient {
    fun open(
        sessionId: String,
        audioFormat: AudioFormat,
        onEvent: (StreamingSttEvent) -> Unit,
    ): StreamingSttConnection
}

interface StreamingSttConnection {
    fun send(audio: ByteArray)
    fun finish() // blocks until all final callbacks have returned
    fun abort()
}

sealed interface StreamingSttEvent {
    data class Partial(val segmentKey: String, val text: String) : StreamingSttEvent
    data class Final(
        val segmentKey: String,
        val text: String,
        val startedAtMs: Long? = null,
        val endedAtMs: Long? = null,
    ) : StreamingSttEvent
    data class Failure(val reason: String, val retryable: Boolean) : StreamingSttEvent
}

interface AudioArchive { fun open(sessionId: String, audioFormat: AudioFormat): AudioArchiveSink }
interface AudioArchiveSink { fun write(audio: ByteArray); fun complete(); fun abort() }
```

The STT contract explicitly forbids event emission before `open` returns.

- [ ] **Step 3: Implement profile-limited Fakes**

Annotate both Fake components with `@Profile("local", "test")`. `FakeStreamingSttClient` stores connections by session ID and exposes `fun connection(sessionId: String): FakeStreamingSttConnection`; that connection exposes `emitPartial(segmentKey, text)`, `emitFinal(segmentKey, text, startedAtMs, endedAtMs)`, and `emitFailure(reason, retryable)` for local/test control. It does not expose an HTTP admin API. `FakeAudioArchive` stores counters/status in memory and never writes raw bytes to disk or cloud.

- [ ] **Step 4: Run tests and verify production has no fallback bean**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.infra.*.fake.*Test'`

Expected: PASS.

Use a context test or configuration assertion to verify Fake bean definitions carry only local/test profiles; do not start the full prod context because unrelated production secrets are required.

- [ ] **Step 5: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/transcription/application src/main/kotlin/com/heymoa/transcription/infra src/test/kotlin/com/heymoa/transcription/infra
rtk git commit -m "feat: add fake transcription infrastructure"
```

---

### Task 8: Transactional Session Lifecycle and Final Persistence

**Files:**
- Create: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionLifecycleHandler.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/PersistFinalTranscriptHandler.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/ActivatedTranscriptionSession.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/PersistFinalTranscriptCommand.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptSegmentResult.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/exception/TranscriptionSessionNotActiveException.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/application/TranscriptionSessionLifecycleHandlerTest.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/application/PersistFinalTranscriptHandlerIT.kt`

**Interfaces:**
- Produces: short transactional methods `activate`, `complete`, `interrupt`, and `PersistFinalTranscriptHandler.invoke`
- Consumes: Task 5 repositories, Task 2 Note access, Task 4 domain

- [ ] **Step 1: Write failing lifecycle tests**

Cover authorization before activation, expired READY interruption, only READY activation, only ACTIVE completion, idempotent interrupt of already-ended session, and proper end reason.

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionSessionLifecycleHandlerTest'`

Expected: FAIL because Handler does not exist.

- [ ] **Step 2: Implement lifecycle transaction boundary**

```kotlin
data class ActivatedTranscriptionSession(
    val sessionId: String,
    val audioFormat: AudioFormat,
) {
    companion object {
        fun from(session: TranscriptionSession) = ActivatedTranscriptionSession(
            sessionId = requireNotNull(session.id),
            audioFormat = AudioFormat(session.audioMimeType, session.audioSampleRate, session.audioChannels),
        )
    }
}

data class PersistFinalTranscriptCommand(
    val sessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long?,
    val endedAtMs: Long?,
)

data class TranscriptSegmentResult(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long?,
    val endedAtMs: Long?,
) {
    companion object { fun from(segment: TranscriptSegment) = TranscriptSegmentResult(
        segmentId = requireNotNull(segment.id),
        transcriptionSessionId = segment.transcriptionSessionId,
        sequence = segment.sequence,
        text = segment.text,
        startedAtMs = segment.startedAtMs,
        endedAtMs = segment.endedAtMs,
    ) }
}
```

```kotlin
@Component
class TranscriptionSessionLifecycleHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val clock: Clock,
) {
    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun activate(userId: String, sessionId: String): ActivatedTranscriptionSession {
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        noteAccessHandler.requireNoteMember(userId, session.noteId)
        val now = clock.instant()
        if (!session.readyExpiresAt.isAfter(now)) {
            session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
            throw TranscriptionSessionNotActiveException()
        }
        session.activate(now)
        return ActivatedTranscriptionSession.from(session)
    }

    @Transactional
    fun complete(sessionId: String): TranscriptionSessionResult {
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        session.complete(clock.instant())
        return TranscriptionSessionResult.from(session)
    }

    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason) {
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            session.interrupt(reason, clock.instant())
        }
    }
}
```

`ActivatedTranscriptionSession` contains session ID and `AudioFormat`; no JPA entity escapes into runtime state.

- [ ] **Step 3: Write failing final persistence IT**

```kotlin
@Test fun `ACTIVE 세션에 다음 sequence의 확정 전사를 저장한다`()
@Test fun `ACTIVE가 아닌 세션에는 확정 전사를 저장하지 않는다`()
@Test fun `같은 세션 sequence 중복을 거부한다`()
```

- [ ] **Step 4: Implement the outermost final transaction**

```kotlin
@Component
class PersistFinalTranscriptHandler(
    private val repository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    @Transactional
    operator fun invoke(command: PersistFinalTranscriptCommand): TranscriptSegmentResult {
        val session = repository.findByIdForUpdate(command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != ACTIVE) throw TranscriptionSessionNotActiveException()
        return TranscriptSegmentResult.from(
            segmentRepository.save(
                TranscriptSegment.create(
                    transcriptionSessionId = command.sessionId,
                    sequence = command.sequence,
                    text = command.text,
                    startedAtMs = command.startedAtMs,
                    endedAtMs = command.endedAtMs,
                ),
            ),
        )
    }
}
```

No caller may wrap this method in an existing transaction. The WebSocket orchestration calls it from a non-transactional method so successful return means commit has completed.

- [ ] **Step 5: Run and commit**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionSessionLifecycleHandlerTest' --tests 'com.heymoa.transcription.application.PersistFinalTranscriptHandlerIT'`

Expected: PASS.

```bash
rtk git add src/main/kotlin/com/heymoa/transcription/application src/test/kotlin/com/heymoa/transcription/application
rtk git commit -m "feat: add transcription lifecycle transactions"
```

---

### Task 9: In-memory Stream Orchestration

**Files:**
- Create: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionStreamHandler.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptionStreamEvent.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/exception/DuplicateTranscriptionConnectionException.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/application/TranscriptionStreamHandlerTest.kt`

**Interfaces:**
- Produces: `connect`, `receiveAudio`, `stop`, `disconnect` called by presentation/ws
- Consumes: Task 7 STT/archive ports and Task 8 transactional Handlers

- [ ] **Step 1: Write failing orchestration tests**

Use MockK ports and an `events = mutableListOf<String>()` order log. Cover:

```kotlin
it("초기화와 활성화 후 connected를 보낸다")
it("partial은 저장하지 않고 즉시 전달한다")
it("final은 persistence 반환 후에만 전달한다")
it("final commit 후 응답 전송이 실패해도 저장 결과를 되돌리지 않는다")
it("persistence 실패 시 final을 보내지 않고 INTERNAL_ERROR로 중단한다")
it("stop은 finish final commit archive complete session complete completed 순서다")
it("disconnect는 provider와 archive를 abort하고 CLIENT_DISCONNECTED로 중단한다")
it("STT와 archive 실패를 각 end reason과 error code로 변환한다")
it("동일 세션 두 번째 연결을 거부한다")
it("동시 callback을 직렬화하고 sequence를 증가시킨다")
```

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest'`

Expected: FAIL because Handler and stream events do not exist.

- [ ] **Step 2: Define application stream events**

```kotlin
sealed interface TranscriptionStreamEvent {
    data class Connected(val sessionId: String) : TranscriptionStreamEvent
    data class Partial(val segmentKey: String, val text: String) : TranscriptionStreamEvent
    data class Final(
        val segmentId: String,
        val segmentKey: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long?,
        val endedAtMs: Long?,
    ) : TranscriptionStreamEvent
    data class Completed(val sessionId: String) : TranscriptionStreamEvent
    data class Error(val code: Code, val message: String) : TranscriptionStreamEvent
    enum class Code { INVALID_AUDIO, SESSION_NOT_ACTIVE, STT_STREAM_FAILED, AUDIO_ARCHIVE_FAILED, INTERNAL_ERROR }
}
```

- [ ] **Step 3: Implement runtime registry and serialized event handling**

```kotlin
@Component
class TranscriptionStreamHandler(
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val persistFinalTranscriptHandler: PersistFinalTranscriptHandler,
    private val streamingSttClient: StreamingSttClient,
    private val audioArchive: AudioArchive,
) {
    private val contexts = ConcurrentHashMap<String, RuntimeContext>()

    fun connect(userId: String, sessionId: String, emit: (TranscriptionStreamEvent) -> Unit)
    fun receiveAudio(sessionId: String, audio: ByteArray)
    fun stop(sessionId: String)
    fun disconnect(sessionId: String)
}
```

`RuntimeContext` owns `ReentrantLock`, STT connection, archive sink, event emitter, `nextSequence = 1`, and a closing flag. All provider callbacks and stop/disconnect paths use the same per-session lock. `receiveAudio` writes archive first, then sends to STT. Remove context exactly once on complete/interrupt.

For `Final`, call `PersistFinalTranscriptHandler`, then increment sequence and emit `Final`. For persistence failure, do not emit final. If emit fails after persistence returns, retain the committed segment, abort the live resources, and interrupt the session; transcript REST remains the recovery source. For `stop`, set closing before `finish`; `finish` must synchronously drain final callbacks before archive/session completion.

- [ ] **Step 4: Run tests and commit**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest'`

Expected: PASS with explicit order assertions.

```bash
rtk git add src/main/kotlin/com/heymoa/transcription/application src/test/kotlin/com/heymoa/transcription/application
rtk git commit -m "feat: orchestrate realtime transcription stream"
```

---

### Task 10: Raw WebSocket Presentation and Configuration

**Files:**
- Modify: `build.gradle.kts`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/TranscriptionProperties.kt`
- Modify: `src/main/resources/application.yml`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketConfig.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandler.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionClientMessage.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionClientMessageType.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionServerMessage.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionServerMessageType.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionErrorCode.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerTest.kt`

**Interfaces:**
- Produces: `/ws/transcription-sessions/{sessionId}` raw WebSocket endpoint
- Consumes: Task 9 Handler and existing cookie-based Spring Security principal

- [ ] **Step 1: Add WebSocket dependency and configuration properties**

```kotlin
implementation("org.springframework.boot:spring-boot-starter-websocket")
```

```yaml
transcription:
  ready-timeout: 1m
  websocket:
    max-binary-message-size: 1MB
    max-text-message-size: 16KB
    idle-timeout: 60s
    send-time-limit: 10s
    send-buffer-size: 4MB
```

Bind these values in `TranscriptionProperties`. Refactor Task 6 to use `readyTimeout` instead of a hard-coded 60 seconds.

- [ ] **Step 2: Write failing WebSocket handler unit tests**

Mock a `WebSocketSession` with a `UserAuthenticationToken`, URI, Origin, and messages. Verify authenticated connection calls `connect`, binary delegates bytes, `{type:"stop"}` delegates stop, unknown text returns/ closes with invalid message, and abnormal close delegates disconnect once.

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerTest'`

Expected: FAIL because WS presentation does not exist.

- [ ] **Step 3: Implement lowercase JSON contracts**

```kotlin
enum class TranscriptionClientMessageType(@get:JsonValue val value: String) { STOP("stop") }
enum class TranscriptionServerMessageType(@get:JsonValue val value: String) {
    CONNECTED("connected"), PARTIAL("partial"), FINAL("final"), COMPLETED("completed"), ERROR("error")
}
```

Use separate `TranscriptionErrorCode`. `TranscriptionServerMessage.from(applicationEvent)` is the presentation mapping boundary; do not annotate application DTOs with Jackson/Swagger annotations.

- [ ] **Step 4: Implement WebSocket handler**

Extend `AbstractWebSocketHandler`. Extract `UserPrincipal` from `session.principal`, parse the 13-char session ID from URI, wrap outbound sending with `ConcurrentWebSocketSessionDecorator`, and serialize server messages with the existing `ObjectMapper`. Binary frames call `receiveAudio`, text only accepts STOP, and close/error invokes `disconnect` exactly once.

Use protocol close statuses for invalid payload/session; never put tokens in URI or JSON.

- [ ] **Step 5: Register endpoint, Origin allowlist, and container limits**

```kotlin
registry.addHandler(handler, "/ws/transcription-sessions/{sessionId}")
    .setAllowedOrigins(*authProperties.cors.allowedOrigins.toTypedArray())
```

Register `ServletServerContainerFactoryBean` with binary 1 MiB, text 16 KiB, and idle 60 seconds. Existing `SecurityConfig` already authenticates all unmatched requests, including `/ws/**`; do not permit this endpoint or create a ticket filter.

- [ ] **Step 6: Run tests and commit**

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerTest'`

Expected: PASS.

```bash
rtk git add build.gradle.kts src/main/resources/application.yml src/main/kotlin/com/heymoa/transcription src/test/kotlin/com/heymoa/transcription
rtk git commit -m "feat: add raw transcription websocket"
```

---

### Task 11: End-to-End WebSocket Flow

**Files:**
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerE2eTest.kt`

**Interfaces:**
- Produces: executable proof of cookie/Origin/binary/final/stop/recovery flow
- Consumes: all earlier tasks; `StandardWebSocketClient`, RestAssured, Testcontainers

- [ ] **Step 1: Build a small test WebSocket client helper inside the E2E class**

Use `StandardWebSocketClient`, `WebSocketHttpHeaders` with `Origin` and `Cookie`, a `BlockingQueue<String>` for text frames, and `CompletableFuture`/short timeouts. Keep it private to the test until a second test class needs it.

```kotlin
private val client = StandardWebSocketClient()

private data class TestSocket(
    val session: WebSocketSession,
    val messages: BlockingQueue<String>,
)

private fun connect(sessionId: String, token: String, origin: String): TestSocket {
    val messages = LinkedBlockingQueue<String>()
    val headers = WebSocketHttpHeaders().apply {
        this.origin = origin
        add(HttpHeaders.COOKIE, "${cookieName()}=$token")
    }
    val handler = object : TextWebSocketHandler() {
        override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
            messages.add(message.payload)
        }
    }
    val session = client.execute(
        handler,
        headers,
        URI("ws://localhost:$port/ws/transcription-sessions/$sessionId"),
    ).get(3, TimeUnit.SECONDS)
    return TestSocket(session, messages)
}
```

- [ ] **Step 2: Write the failing happy-path E2E test**

```kotlin
@Test
fun `음성을 전송하면 확정 전사를 저장한 뒤 완료한다`() {
    // REST create Note/session
    // WS connect with cookie + allowed Origin
    // await connected
    // send enough binary chunks for Fake partial/final
    // await final and assert segment already exists in DB
    // send {"type":"stop"}; await completed
    // GET status == COMPLETED and transcript contains final
}
```

Run: `rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerE2eTest'`

Expected: FAIL until any integration gaps are fixed; record the concrete first failure before changing production code.

- [ ] **Step 3: Add security and lifecycle E2E cases**

```kotlin
@Test fun `인증 쿠키가 없으면 WebSocket handshake를 거부한다`()
@Test fun `허용되지 않은 Origin은 handshake를 거부한다`()
@Test fun `다른 워크스페이스 사용자의 세션 연결을 거부한다`()
@Test fun `같은 세션의 두 번째 socket을 거부한다`()
@Test fun `정상 stop 없이 연결이 끊기면 CLIENT_DISCONNECTED로 중단한다`()
@Test fun `완료한 노트는 새 세션을 생성해 전사를 다시 시작한다`()
```

Use `assertThatThrownBy { future.get(3, TimeUnit.SECONDS) }` for rejected handshakes and AssertJ for DB state.

- [ ] **Step 4: Prove final is not emitted before a failed commit**

Use `@SpykBean PersistFinalTranscriptHandler`, configure one final persistence call to throw `DataIntegrityViolationException`, emit a final through `FakeStreamingSttClient`, and assert the outbound queue has no `type=final`, receives `type=error`, and the session becomes `INTERRUPTED/INTERNAL_ERROR`. Clear the spy after the test so the shared Spring context is not polluted.

- [ ] **Step 5: Run the WebSocket and REST E2E suite**

Run: `rtk ./gradlew test --tests 'com.heymoa.note.presentation.api.NoteControllerE2eTest' --tests 'com.heymoa.transcription.presentation.*.*E2eTest' --tests 'com.heymoa.project.presentation.api.ProjectControllerE2eTest'`

Expected: PASS with no timeout or leaked socket. Ensure each test closes WebSocket and media-equivalent resources in `finally`.

- [ ] **Step 6: Commit**

```bash
rtk git add src/test/kotlin/com/heymoa/transcription src/main/kotlin/com/heymoa/transcription
rtk git commit -m "test: cover realtime transcription websocket flow"
```

---

### Task 12: Full Verification and Documentation Consistency

**Files:**
- Modify only if implementation names changed: `docs/superpowers/specs/2026-07-13-note-realtime-transcription-mvp-design.md`

**Interfaces:**
- Produces: formatting-clean, test-green implementation matching the approved spec
- Consumes: all prior tasks

- [ ] **Step 1: Run focused concurrency and transaction tests**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.application.StartTranscriptionSessionServiceIT' --tests 'com.heymoa.transcription.application.PersistFinalTranscriptHandlerIT' --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest'
```

Expected: PASS.

- [ ] **Step 2: Run all tests**

Run: `rtk ./gradlew test`

Expected: BUILD SUCCESSFUL with zero failed tests.

- [ ] **Step 3: Run formatting checks and build**

Run: `rtk ./gradlew spotlessCheck build`

Expected: BUILD SUCCESSFUL. If `spotlessCheck` fails, run `rtk ./gradlew spotlessApply`, inspect the diff, and rerun the full command.

- [ ] **Step 4: Check architectural and scope constraints**

Run:

```bash
rtk rg -n "@Operation|@Schema|io.swagger" src/main/kotlin/com/heymoa/note src/main/kotlin/com/heymoa/transcription
rtk rg -n "stomp|sockjs|socket.io|openai|google.cloud|deepgram" build.gradle.kts src/main
rtk git diff --check
```

Expected: Swagger hits only presentation/api; no STOMP/provider dependency hits; no whitespace errors.

- [ ] **Step 5: Reconcile docs only when code intentionally differs**

Compare actual endpoints, enum values, status transitions, error codes, frame limits, and class names against the approved spec. Change the implementation to match the spec unless a verified framework constraint required a design change; in that case update the spec with the concrete reason.

- [ ] **Step 6: Commit final verified adjustments**

```bash
rtk git status --short
rtk git add -u
rtk git commit -m "chore: verify realtime transcription MVP"
```

Skip this commit when verification produced no file changes.
