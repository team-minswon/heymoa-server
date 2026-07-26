# Project CRUD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Workspace 멤버가 Project를 생성·조회·수정하고 ADMIN이 삭제할 수 있는 Project CRUD API를 구현한다.

**Architecture:** Project는 Workspace의 13자리 TSID를 문자열 외래 키로 갖는 독립 aggregate다. 쓰기는 단일 목적 Service와 ProjectRepository, 조회는 Querydsl ProjectQueryDao를 사용하며 공통 Workspace 권한 검사는 WorkspaceAccessHandler에 둔다. Controller만 presentation DTO와 OpenAPI 어노테이션을 사용한다.

**Tech Stack:** Kotlin 2.3, Java 21, Spring Boot 3.5, Spring Data JPA, PostgreSQL, Flyway, Querydsl 7, Hypersistence Utils TSID, Kotest, MockK, JUnit 5, AssertJ, REST Assured, springdoc-openapi

## Global Constraints

- Project 이름은 trim 후 1~100자이며 같은 Workspace 안에서도 중복을 허용한다.
- Project 설명은 nullable이고 trim 후 최대 1,000자이며 빈 문자열은 `null`로 저장한다.
- `ADMIN`, `MEMBER` 모두 조회·생성·수정할 수 있고 삭제는 `ADMIN`만 가능하다.
- 비멤버는 `WORKSPACE_NOT_FOUND`, 다른 Workspace의 Project 조합은 `PROJECT_NOT_FOUND`로 처리한다.
- 목록은 페이지네이션 없이 `createdAt DESC`, `id DESC`로 정렬한다.
- 수정은 `PUT` 전체 교체, 삭제는 hard delete와 `204 No Content`다.
- Project–Note 관계와 `notes.project_id`는 만들지 않는다.
- 외부 식별자는 13자리 TSID 문자열이며 JPA 객체 연관관계를 만들지 않는다.
- Service는 다른 Service를 호출하지 않고 공통 권한 검사는 Handler에 위임한다.
- OpenAPI 어노테이션과 API DTO는 presentation 계층에만 둔다.
- 단위 테스트는 Kotest `DescribeSpec`/MockK, 통합·E2E는 JUnit 5 공통 추상 테스트를 사용한다.
- 모든 테스트 이름은 한글이며 JUnit 검증은 AssertJ `assertThat`을 사용한다.
- 모든 shell 명령은 `rtk`로 시작하고 raw git은 `rtk proxy git`을 사용한다.

---

### Task 1: Project 도메인과 PostgreSQL 영속성

**Files:**
- Create: `src/main/kotlin/com/heymoa/project/domain/Project.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/ProjectRepository.kt`
- Create: `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectRepositoryImpl.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Test: `src/test/kotlin/com/heymoa/project/domain/ProjectTest.kt`
- Test: `src/test/kotlin/com/heymoa/project/infra/persistence/ProjectRepositoryIT.kt`

**Interfaces:**
- Consumes: `AuditableEntity`, `Workspace.id`, Hypersistence `@Tsid`
- Produces: `Project.create(workspaceId: String, name: String, description: String? = null): Project`, `Project.update(name: String, description: String?)`, `ProjectRepository.save`, `findByIdAndWorkspaceId`, `delete`

- [ ] **Step 1: Project 불변식의 실패 단위 테스트 작성**

```kotlin
class ProjectTest :
    DescribeSpec({
        describe("Project를 생성하면") {
            it("이름과 설명의 공백을 제거한다") {
                val project = Project.create("0HZX2K7M9Q4AB", " 제품 출시 ", " 회의 맥락 ")
                project.name shouldBe "제품 출시"
                project.description shouldBe "회의 맥락"
            }

            it("빈 설명을 null로 정규화한다") {
                Project.create("0HZX2K7M9Q4AB", "제품 출시", "   ").description.shouldBeNull()
            }

            it("빈 이름을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "   ")
                }
            }

            it("백 자를 넘는 이름과 천 자를 넘는 설명을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "가".repeat(101))
                }
                shouldThrow<IllegalArgumentException> {
                    Project.create("0HZX2K7M9Q4AB", "제품 출시", "가".repeat(1_001))
                }
            }

            it("열세 자리가 아닌 워크스페이스 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    Project.create("short", "제품 출시")
                }
            }
        }

        describe("Project를 수정하면") {
            it("생성과 같은 정규화 규칙을 적용한다") {
                val project = Project.create("0HZX2K7M9Q4AB", "기존")
                project.update(" 변경 ", "   ")
                project.name shouldBe "변경"
                project.description.shouldBeNull()
            }
        }
    })
```

- [ ] **Step 2: 단위 테스트가 엔티티 부재로 실패하는지 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.domain.ProjectTest'`

Expected: FAIL with unresolved reference `Project`.

- [ ] **Step 3: Project 엔티티 최소 구현**

```kotlin
@Entity
@Table(name = "projects")
class Project private constructor(
    @Column(length = 13, nullable = false)
    val workspaceId: String,
    name: String,
    description: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_NAME_LENGTH, nullable = false)
    final var name: String = normalizeName(name)
        private set

    @Column(length = MAX_DESCRIPTION_LENGTH)
    final var description: String? = normalizeDescription(description)
        private set

    init {
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
    }

    fun update(name: String, description: String?) {
        this.name = normalizeName(name)
        this.description = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000

        fun create(workspaceId: String, name: String, description: String? = null): Project =
            Project(workspaceId, name, description)

        private fun normalizeName(value: String): String = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) {
                "프로젝트 이름은 1~100자여야 합니다."
            }
        }

        private fun normalizeDescription(value: String?): String? = value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.also {
                require(it.length <= MAX_DESCRIPTION_LENGTH) {
                    "프로젝트 설명은 1,000자 이하여야 합니다."
                }
            }
    }
}
```

- [ ] **Step 4: 도메인 테스트 통과 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.domain.ProjectTest'`

Expected: PASS.

- [ ] **Step 5: FK와 TSID를 검증하는 통합 테스트 작성**

```kotlin
class ProjectRepositoryIT(
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `프로젝트는 열세 자리 TSID와 워크스페이스 외래 키를 가진다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(workspace.id), "제품 출시"),
        )

        assertThat(project.id).hasSize(13)
        assertThat(project.workspaceId).isEqualTo(workspace.id)
    }

    @Test
    fun `존재하지 않는 워크스페이스의 프로젝트는 저장할 수 없다`() {
        assertThatThrownBy {
            projectJpaRepository.saveAndFlush(Project.create("0HZX2K7M9Q4AB", "제품 출시"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
```

- [ ] **Step 6: Repository 포트·구현과 V1 스키마 작성**

```kotlin
interface ProjectRepository {
    fun save(project: Project): Project
    fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project?
    fun delete(project: Project)
}

interface ProjectJpaRepository : JpaRepository<Project, String> {
    fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project?
}

@Repository
class ProjectRepositoryImpl(private val projectJpaRepository: ProjectJpaRepository) : ProjectRepository {
    override fun save(project: Project): Project = projectJpaRepository.save(project)
    override fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project? =
        projectJpaRepository.findByIdAndWorkspaceId(id, workspaceId)
    override fun delete(project: Project) = projectJpaRepository.delete(project)
}
```

Add immediately after `workspaces` in `V1__init.sql`:

```sql
CREATE TABLE projects
(
    id           VARCHAR(13)                  NOT NULL,
    workspace_id VARCHAR(13)                  NOT NULL,
    name         VARCHAR(100)                 NOT NULL,
    description  VARCHAR(1000),
    created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_projects PRIMARY KEY (id),
    CONSTRAINT fk_projects_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id)
);

CREATE INDEX idx_projects_workspace_created
    ON projects (workspace_id, created_at DESC);
```

- [ ] **Step 7: 통합 테스트와 Flyway 검증 통과 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.infra.persistence.ProjectRepositoryIT'`

Expected: PASS; Spring context starts with `ddl-auto=validate`.

- [ ] **Step 8: Task 1 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/project src/main/resources/db/migration/V1__init.sql src/test/kotlin/com/heymoa/project
rtk proxy git commit -m "feat: Project 도메인과 영속성 추가"
```

---

### Task 2: Workspace 공통 접근 Handler와 Project 오류

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceAccessHandler.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/exception/ProjectNotFoundException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/application/WorkspaceAccessHandlerTest.kt`

**Interfaces:**
- Consumes: `WorkspaceMemberRepository.findByWorkspaceIdAndUserId`, `WorkspaceMemberRole`
- Produces: `WorkspaceAccessHandler.requireMember(workspaceId, userId): WorkspaceMember`, `requireAdmin(workspaceId, userId): WorkspaceMember`, `ProjectNotFoundException`, `PROJECT_NOT_FOUND`

- [ ] **Step 1: Handler 권한 분기 테스트 작성**

```kotlin
class WorkspaceAccessHandlerTest :
    DescribeSpec({
        val repository = mockk<WorkspaceMemberRepository>()
        val handler = WorkspaceAccessHandler(repository)
        val workspaceId = "0HZX2K7M9Q4AB"
        val userId = "0HZX2K7M9Q4AC"

        describe("워크스페이스 멤버 접근을 확인하면") {
            it("ADMIN과 MEMBER를 반환한다") {
                val member = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.MEMBER)
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns member
                handler.requireMember(workspaceId, userId) shouldBe member
            }

            it("비멤버는 찾을 수 없음으로 처리한다") {
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns null
                shouldThrow<WorkspaceNotFoundException> { handler.requireMember(workspaceId, userId) }
            }
        }

        describe("워크스페이스 ADMIN 접근을 확인하면") {
            it("ADMIN을 반환한다") {
                val admin = WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.ADMIN)
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns admin
                handler.requireAdmin(workspaceId, userId) shouldBe admin
            }

            it("MEMBER는 권한 없음으로 처리한다") {
                every { repository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns
                    WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.MEMBER)
                shouldThrow<WorkspaceAccessDeniedException> { handler.requireAdmin(workspaceId, userId) }
            }
        }
    })
```

- [ ] **Step 2: 테스트 실패 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.workspace.application.WorkspaceAccessHandlerTest'`

Expected: FAIL with unresolved reference `WorkspaceAccessHandler`.

- [ ] **Step 3: Handler와 Project 오류 매핑 구현**

```kotlin
@Component
class WorkspaceAccessHandler(private val workspaceMemberRepository: WorkspaceMemberRepository) {
    fun requireMember(workspaceId: String, userId: String): WorkspaceMember =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

    fun requireAdmin(workspaceId: String, userId: String): WorkspaceMember {
        val member = requireMember(workspaceId, userId)
        if (member.role != WorkspaceMemberRole.ADMIN) {
            throw WorkspaceAccessDeniedException()
        }
        return member
    }
}

class ProjectNotFoundException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
```

Add to `AppErrorType`:

```kotlin
PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
```

Add before the fallback branch in `GlobalExceptionHandler.handleBaseException`:

```kotlin
is ProjectNotFoundException -> AppErrorType.PROJECT_NOT_FOUND
```

- [ ] **Step 4: Handler와 기존 Workspace 테스트 통과 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.workspace.application.*Test'`

Expected: PASS.

- [ ] **Step 5: Task 2 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/workspace/application/WorkspaceAccessHandler.kt src/main/kotlin/com/heymoa/project/application/exception src/main/kotlin/com/heymoa/common/presentation/api src/test/kotlin/com/heymoa/workspace/application/WorkspaceAccessHandlerTest.kt
rtk proxy git commit -m "feat: Project 접근 권한과 오류 처리 추가"
```

---

### Task 3: Project 생성·수정·삭제 Service

**Files:**
- Create: `src/main/kotlin/com/heymoa/project/application/dto/CreateProjectCommand.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/dto/UpdateProjectCommand.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/dto/ProjectResult.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/CreateProjectService.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/UpdateProjectService.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/DeleteProjectService.kt`
- Test: `src/test/kotlin/com/heymoa/project/application/CreateProjectServiceTest.kt`
- Test: `src/test/kotlin/com/heymoa/project/application/UpdateProjectServiceTest.kt`
- Test: `src/test/kotlin/com/heymoa/project/application/DeleteProjectServiceTest.kt`

**Interfaces:**
- Consumes: `WorkspaceAccessHandler`, `ProjectRepository`, Task 1의 `Project`
- Produces: 세 Service의 `operator fun invoke(...)`, `ProjectResult(projectId, workspaceId, name, description, createdAt, updatedAt)`

- [ ] **Step 1: 생성 Service 실패 테스트 작성**

```kotlin
class CreateProjectServiceTest :
    DescribeSpec({
        describe("프로젝트를 생성하면") {
            it("멤버 접근을 확인하고 정규화한 프로젝트를 저장한다") {
                val accessHandler = mockk<WorkspaceAccessHandler>()
                val repository = mockk<ProjectRepository>()
                val service = CreateProjectService(accessHandler, repository)
                val command = CreateProjectCommand("0HZX2K7M9Q4AC", "0HZX2K7M9Q4AB", " 제품 ", " 설명 ")
                val projectSlot = slot<Project>()
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val savedProject = mockk<Project> {
                    every { id } returns "0HZX2K7M9Q4AD"
                    every { workspaceId } returns command.workspaceId
                    every { name } returns "제품"
                    every { description } returns "설명"
                    every { createdAt } returns now
                    every { updatedAt } returns now
                }
                every { accessHandler.requireMember(command.workspaceId, command.userId) } returns mockk()
                every { repository.save(capture(projectSlot)) } returns savedProject

                val result = service(command)

                result.name shouldBe "제품"
                result.description shouldBe "설명"
                projectSlot.captured.workspaceId shouldBe command.workspaceId
                projectSlot.captured.name shouldBe "제품"
                projectSlot.captured.description shouldBe "설명"
            }
        }
    })
```

- [ ] **Step 2: 수정·삭제 Service 실패 테스트 작성**

```kotlin
class UpdateProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val service = UpdateProjectService(accessHandler, repository)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        describe("프로젝트를 수정하면") {
            it("멤버 접근과 프로젝트 소속을 확인한 뒤 정보를 변경한다") {
                val now = Instant.parse("2026-07-13T00:00:00Z")
                val project = mockk<Project>()
                every { project.id } returns projectId
                every { project.workspaceId } returns workspaceId
                every { project.name } returns "변경"
                every { project.description } returns null
                every { project.createdAt } returns now
                every { project.updatedAt } returns now
                every { project.update(" 변경 ", null) } just Runs
                every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns project

                val result = service(UpdateProjectCommand(userId, workspaceId, projectId, " 변경 ", null))

                result.name shouldBe "변경"
                verify(exactly = 1) { project.update(" 변경 ", null) }
                verify(exactly = 1) { accessHandler.requireMember(workspaceId, userId) }
            }

            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { accessHandler.requireMember(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> {
                    service(UpdateProjectCommand(userId, workspaceId, projectId, "변경", null))
                }
            }
        }
    })

class DeleteProjectServiceTest :
    DescribeSpec({
        val accessHandler = mockk<WorkspaceAccessHandler>()
        val repository = mockk<ProjectRepository>()
        val service = DeleteProjectService(accessHandler, repository)
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"
        val projectId = "0HZX2K7M9Q4AD"

        describe("프로젝트를 삭제하면") {
            it("ADMIN 접근과 프로젝트 소속을 확인한 뒤 삭제한다") {
                val project = Project.create(workspaceId, "삭제 대상")
                every { accessHandler.requireAdmin(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns project
                every { repository.delete(project) } just Runs

                service(userId, workspaceId, projectId)

                verify(exactly = 1) { accessHandler.requireAdmin(workspaceId, userId) }
                verify(exactly = 1) { repository.delete(project) }
            }

            it("경로 워크스페이스에 프로젝트가 없으면 찾을 수 없음으로 처리한다") {
                every { accessHandler.requireAdmin(workspaceId, userId) } returns mockk()
                every { repository.findByIdAndWorkspaceId(projectId, workspaceId) } returns null

                shouldThrow<ProjectNotFoundException> { service(userId, workspaceId, projectId) }
                verify(exactly = 0) { repository.delete(any()) }
            }
        }
    })
```

- [ ] **Step 3: Service 테스트 실패 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.application.*ServiceTest'`

Expected: FAIL with unresolved Service and DTO references.

- [ ] **Step 4: DTO와 쓰기 Service 최소 구현**

```kotlin
data class CreateProjectCommand(
    val userId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
)

data class UpdateProjectCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val name: String,
    val description: String?,
)

data class ProjectResult(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun from(project: Project): ProjectResult = ProjectResult(
            projectId = requireNotNull(project.id) { "저장된 프로젝트 ID가 없습니다." },
            workspaceId = project.workspaceId,
            name = project.name,
            description = project.description,
            createdAt = project.createdAt,
            updatedAt = project.updatedAt,
        )
    }
}
```

```kotlin
@Service
class CreateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(command: CreateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        return ProjectResult.from(
            projectRepository.save(Project.create(command.workspaceId, command.name, command.description)),
        )
    }
}

@Service
class UpdateProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(command: UpdateProjectCommand): ProjectResult {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        val project = projectRepository.findByIdAndWorkspaceId(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        project.update(command.name, command.description)
        return ProjectResult.from(project)
    }
}

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        projectRepository.delete(project)
    }
}
```

- [ ] **Step 5: 쓰기 Service 테스트 통과 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.application.*ServiceTest'`

Expected: PASS.

- [ ] **Step 6: Task 3 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/project/application src/test/kotlin/com/heymoa/project/application
rtk proxy git commit -m "feat: Project 쓰기 유스케이스 추가"
```

---

### Task 4: Project Query DAO와 조회 Service

**Files:**
- Create: `src/main/kotlin/com/heymoa/project/application/dto/ProjectProjection.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/ProjectQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/GetProjectsService.kt`
- Create: `src/main/kotlin/com/heymoa/project/application/GetProjectService.kt`
- Create: `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectQueryDaoImpl.kt`
- Test: `src/test/kotlin/com/heymoa/project/infra/persistence/ProjectQueryDaoIT.kt`

**Interfaces:**
- Consumes: generated `QProject`, `WorkspaceAccessHandler`
- Produces: `ProjectProjection`, `findAllByWorkspaceId`, `findByWorkspaceIdAndProjectId`, 두 조회 Service

- [ ] **Step 1: Workspace 격리·정렬·상세 조회 통합 테스트 작성**

```kotlin
class ProjectQueryDaoIT(
    private val projectQueryDao: ProjectQueryDao,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스 프로젝트만 최신순으로 조회한다`() {
        val firstWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("첫 번째"))
        val secondWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("두 번째"))
        val old = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(firstWorkspace.id), "이전 프로젝트"),
        )
        val latest = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(firstWorkspace.id), "최신 프로젝트"),
        )
        projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(secondWorkspace.id), "노출 금지"),
        )

        val result = projectQueryDao.findAllByWorkspaceId(requireNotNull(firstWorkspace.id))

        assertThat(result.map { it.projectId }).containsExactly(latest.id, old.id)
    }

    @Test
    fun `워크스페이스와 프로젝트 ID가 모두 일치할 때만 상세를 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val other = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 팀"))
        val project = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(workspace.id), "제품 출시"),
        )

        assertThat(projectQueryDao.findByWorkspaceIdAndProjectId(requireNotNull(workspace.id), requireNotNull(project.id)))
            .isNotNull
        assertThat(projectQueryDao.findByWorkspaceIdAndProjectId(requireNotNull(other.id), requireNotNull(project.id)))
            .isNull()
    }
}
```

If identical audit timestamps make the first assertion depend on ID, the `id DESC` tie-breaker is the expected order and must remain in the query.

- [ ] **Step 2: Query DAO 테스트 실패 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.infra.persistence.ProjectQueryDaoIT'`

Expected: FAIL with unresolved Query DAO references.

- [ ] **Step 3: Projection, Query DAO, 조회 Service 구현**

```kotlin
data class ProjectProjection @QueryProjection constructor(
    val projectId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)

interface ProjectQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<ProjectProjection>
    fun findByWorkspaceIdAndProjectId(workspaceId: String, projectId: String): ProjectProjection?
}
```

```kotlin
@Repository
class ProjectQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ProjectQueryDao {
    private val projection = QProjectProjection(
        project.id,
        project.workspaceId,
        project.name,
        project.description,
        project.createdAt,
        project.updatedAt,
    )

    override fun findAllByWorkspaceId(workspaceId: String): List<ProjectProjection> = queryFactory
        .select(projection)
        .from(project)
        .where(project.workspaceId.eq(workspaceId))
        .orderBy(project.createdAt.desc(), project.id.desc())
        .fetch()

    override fun findByWorkspaceIdAndProjectId(workspaceId: String, projectId: String): ProjectProjection? = queryFactory
        .select(projection)
        .from(project)
        .where(project.workspaceId.eq(workspaceId), project.id.eq(projectId))
        .fetchOne()
}
```

```kotlin
@Service
class GetProjectsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectQueryDao: ProjectQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<ProjectProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return projectQueryDao.findAllByWorkspaceId(workspaceId)
    }
}

@Service
class GetProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectQueryDao: ProjectQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, projectId: String): ProjectProjection {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return projectQueryDao.findByWorkspaceIdAndProjectId(workspaceId, projectId)
            ?: throw ProjectNotFoundException()
    }
}
```

- [ ] **Step 4: KSP 생성과 Query DAO 테스트 통과 확인**

Run: `rtk ./gradlew kspKotlin test --tests 'com.heymoa.project.infra.persistence.ProjectQueryDaoIT'`

Expected: PASS and generated `QProject`, `QProjectProjection` resolve.

- [ ] **Step 5: Task 4 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/project/application src/main/kotlin/com/heymoa/project/infra src/test/kotlin/com/heymoa/project/infra
rtk proxy git commit -m "feat: Project 조회 유스케이스 추가"
```

---

### Task 5: Project REST API와 E2E 권한 계약

**Files:**
- Create: `src/main/kotlin/com/heymoa/project/presentation/api/ProjectController.kt`
- Create: `src/main/kotlin/com/heymoa/project/presentation/api/dto/ProjectRequest.kt`
- Create: `src/main/kotlin/com/heymoa/project/presentation/api/dto/ProjectResponse.kt`
- Create: `src/main/kotlin/com/heymoa/project/presentation/api/dto/ProjectListResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Test: `src/test/kotlin/com/heymoa/project/presentation/api/ProjectControllerE2eTest.kt`

**Interfaces:**
- Consumes: Tasks 3·4의 다섯 Service, `UserPrincipal`, `AppResponse`
- Produces: `/v1/workspaces/{workspaceId}/projects` CRUD HTTP 계약

- [ ] **Step 1: CRUD와 권한 E2E 테스트 작성**

Create fixtures equivalent to `WorkspaceControllerE2eTest`: save Workspace, User, WorkspaceMember, and Project with real repositories and authenticate with `TokenProvider` plus access-token cookie.

```kotlin
@Test
fun `MEMBER는 프로젝트를 생성하고 수정한다`() {
    val fixture = saveFixture(WorkspaceMemberRole.MEMBER)

    val projectId = given()
        .cookie(cookieName(), accessToken(fixture.user))
        .body(mapOf("name" to " 제품 출시 ", "description" to " 맥락 "))
        .post("/v1/workspaces/${fixture.workspace.id}/projects")
        .then()
        .statusCode(201)
        .body("data.name", equalTo("제품 출시"))
        .body("data.description", equalTo("맥락"))
        .extract().path<String>("data.projectId")

    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .body(mapOf<String, Any?>("name" to "변경", "description" to null))
        .put("/v1/workspaces/${fixture.workspace.id}/projects/$projectId")
        .then()
        .statusCode(200)
        .body("data.name", equalTo("변경"))
        .body("data.description", nullValue())
}

@Test
fun `ADMIN은 프로젝트를 삭제한다`() {
    val fixture = saveFixture(WorkspaceMemberRole.ADMIN)
    val project = saveProject(fixture.workspace, "삭제 대상")

    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
        .then().statusCode(204)

    assertThat(projectJpaRepository.existsById(requireNotNull(project.id))).isFalse()
}

@Test
fun `MEMBER는 프로젝트를 삭제할 수 없다`() {
    val fixture = saveFixture(WorkspaceMemberRole.MEMBER)
    val project = saveProject(fixture.workspace, "삭제 대상")
    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .delete("/v1/workspaces/${fixture.workspace.id}/projects/${project.id}")
        .then().statusCode(403)
        .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
}
```

```kotlin
@Test
fun `멤버는 프로젝트 목록과 상세를 조회한다`() {
    val fixture = saveFixture(WorkspaceMemberRole.MEMBER)
    val first = saveProject(fixture.workspace, "첫 프로젝트")
    val latest = saveProject(fixture.workspace, "최신 프로젝트")

    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .get("/v1/workspaces/${fixture.workspace.id}/projects")
        .then().statusCode(200)
        .body("data.projects[0].projectId", equalTo(latest.id))
        .body("data.projects[1].projectId", equalTo(first.id))

    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .get("/v1/workspaces/${fixture.workspace.id}/projects/${first.id}")
        .then().statusCode(200)
        .body("data.name", equalTo("첫 프로젝트"))
}

@Test
fun `비멤버에게 워크스페이스 존재를 숨긴다`() {
    val target = workspaceJpaRepository.saveAndFlush(Workspace.create("대상"))
    val outsider = saveFixture(WorkspaceMemberRole.ADMIN)
    given()
        .cookie(cookieName(), accessToken(outsider.user))
        .get("/v1/workspaces/${target.id}/projects")
        .then().statusCode(404)
        .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
}

@Test
fun `다른 워크스페이스의 프로젝트 조합을 찾을 수 없음으로 처리한다`() {
    val member = saveFixture(WorkspaceMemberRole.MEMBER)
    val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 팀"))
    val otherProject = saveProject(otherWorkspace, "노출 금지")
    given()
        .cookie(cookieName(), accessToken(member.user))
        .get("/v1/workspaces/${member.workspace.id}/projects/${otherProject.id}")
        .then().statusCode(404)
        .body("error.code", equalTo("PROJECT_NOT_FOUND"))
}

@Test
fun `잘못된 프로젝트 입력과 경로 ID를 거부한다`() {
    val fixture = saveFixture(WorkspaceMemberRole.MEMBER)
    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .body(mapOf("name" to "   ", "description" to "가".repeat(1_001)))
        .post("/v1/workspaces/${fixture.workspace.id}/projects")
        .then().statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))

    given()
        .cookie(cookieName(), accessToken(fixture.user))
        .get("/v1/workspaces/123456789012/projects")
        .then().statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))
}

@Test
fun `인증 쿠키가 없으면 프로젝트 조회를 거부한다`() {
    given()
        .get("/v1/workspaces/0HZX2K7M9Q4AB/projects")
        .then().statusCode(401)
        .body("error.code", equalTo("UNAUTHORIZED"))
}

private data class Fixture(val workspace: Workspace, val user: User)

private fun saveFixture(role: WorkspaceMemberRole): Fixture {
    val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
    val user = userJpaRepository.saveAndFlush(
        User("테스트 사용자", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
    )
    workspaceMemberJpaRepository.saveAndFlush(
        WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
    )
    return Fixture(workspace, user)
}

private fun saveProject(workspace: Workspace, name: String): Project = projectJpaRepository.saveAndFlush(
    Project.create(requireNotNull(workspace.id), name),
)

private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))
private fun cookieName(): String = authProperties.accessToken.cookie.name
```

- [ ] **Step 2: E2E 테스트 실패 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.presentation.api.ProjectControllerE2eTest'`

Expected: FAIL with `404` or unresolved Controller/DTO references.

- [ ] **Step 3: API DTO 구현**

```kotlin
@Schema(description = "프로젝트 생성 또는 변경 요청")
data class ProjectRequest(
    @field:NotBlank
    @field:Size(max = Project.MAX_NAME_LENGTH)
    @field:Schema(description = "프로젝트 이름", example = "모바일 앱 출시")
    val name: String,
    @field:Size(max = Project.MAX_DESCRIPTION_LENGTH)
    @field:Schema(description = "프로젝트 설명", nullable = true, example = "출시 회의와 후속 작업")
    val description: String?,
)

@Schema(description = "프로젝트 정보")
data class ProjectResponse(
    @field:Schema(description = "프로젝트 ID", example = "0HZX2K7M9Q4AD")
    val projectId: String,
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "프로젝트 이름", example = "모바일 앱 출시")
    val name: String,
    @field:Schema(description = "프로젝트 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "생성 시각")
    val createdAt: Instant,
    @field:Schema(description = "수정 시각")
    val updatedAt: Instant,
) {
    companion object {
        fun from(result: ProjectResult): ProjectResponse = ProjectResponse(
            result.projectId, result.workspaceId, result.name, result.description, result.createdAt, result.updatedAt,
        )
        fun from(projection: ProjectProjection): ProjectResponse = ProjectResponse(
            projection.projectId,
            projection.workspaceId,
            projection.name,
            projection.description,
            projection.createdAt,
            projection.updatedAt,
        )
    }
}

@Schema(description = "프로젝트 목록")
data class ProjectListResponse(val projects: List<ProjectResponse>)
```

- [ ] **Step 4: Controller와 path 검증 오류 처리 구현**

```kotlin
@RestController
@Tag(name = "Project", description = "프로젝트 API")
class ProjectController(
    private val createProjectService: CreateProjectService,
    private val getProjectsService: GetProjectsService,
    private val getProjectService: GetProjectService,
    private val updateProjectService: UpdateProjectService,
    private val deleteProjectService: DeleteProjectService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/projects")
    fun createProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val result = createProjectService(
            CreateProjectCommand(principal.userId, workspaceId, request.name, request.description),
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(ProjectResponse.from(result)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects")
    fun getProjects(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<ProjectListResponse>> = ResponseEntity.ok(
        AppResponse.success(
            ProjectListResponse(getProjectsService(principal.userId, workspaceId).map(ProjectResponse::from)),
        ),
    )

    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun getProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<AppResponse<ProjectResponse>> = ResponseEntity.ok(
        AppResponse.success(ProjectResponse.from(getProjectService(principal.userId, workspaceId, projectId))),
    )

    @PutMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun updateProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> = ResponseEntity.ok(
        AppResponse.success(
            ProjectResponse.from(
                updateProjectService(
                    UpdateProjectCommand(
                        principal.userId,
                        workspaceId,
                        projectId,
                        request.name,
                        request.description,
                    ),
                ),
            ),
        ),
    )

    @DeleteMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun deleteProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<Void> {
        deleteProjectService(principal.userId, workspaceId, projectId)
        return ResponseEntity.noContent().build()
    }
}
```

Add a `HandlerMethodValidationException` handler returning `BAD_REQUEST` to `GlobalExceptionHandler` so invalid path IDs do not reach the generic `500` handler:

```kotlin
@ExceptionHandler(HandlerMethodValidationException::class)
fun handleHandlerMethodValidationException(
    e: HandlerMethodValidationException,
): ResponseEntity<AppResponse<Unit>> {
    log.warn("HandlerMethodValidationException: {}", e.message)
    return ResponseEntity.badRequest().body(AppResponse.error(AppErrorType.BAD_REQUEST))
}
```

Use these exact OpenAPI contracts directly above the five Controller methods; add `@Parameter(hidden = true)` to every principal and `@Schema` descriptions/examples to every request/response field. Do not create documentation-only interfaces.

```kotlin
@Operation(summary = "프로젝트 생성")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(value = [
    ApiResponse(responseCode = "201", description = "프로젝트 생성 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "400", description = "잘못된 요청"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "404", description = "워크스페이스를 찾을 수 없음"),
])

@Operation(summary = "프로젝트 목록 조회")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "프로젝트 목록 조회 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "404", description = "워크스페이스를 찾을 수 없음"),
])

@Operation(summary = "프로젝트 상세 조회")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "프로젝트 상세 조회 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
])

@Operation(summary = "프로젝트 정보 변경")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "프로젝트 정보 변경 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "400", description = "잘못된 요청"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
])

@Operation(summary = "프로젝트 삭제")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(value = [
    ApiResponse(responseCode = "204", description = "프로젝트 삭제 성공"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "403", description = "ADMIN 권한 없음"),
    ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
])
```

- [ ] **Step 5: E2E와 OpenAPI 컴파일 확인**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.presentation.api.ProjectControllerE2eTest'`

Expected: PASS for CRUD, permission, isolation, validation, and authentication cases.

- [ ] **Step 6: Task 5 커밋**

```bash
rtk proxy git add src/main/kotlin/com/heymoa/project/presentation src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt src/test/kotlin/com/heymoa/project/presentation
rtk proxy git commit -m "feat: Project CRUD API 추가"
```

---

### Task 6: Project 전체 회귀 검증

**Files:**
- Modify only if verification exposes a defect in files created by Tasks 1–5.

**Interfaces:**
- Consumes: complete Project CRUD feature
- Produces: formatting-clean, test-passing Project deliverable

- [ ] **Step 1: Project 관련 테스트 전체 실행**

Run: `rtk ./gradlew test --tests 'com.heymoa.project.*' --tests 'com.heymoa.workspace.application.WorkspaceAccessHandlerTest'`

Expected: PASS.

- [ ] **Step 2: 전체 테스트와 포맷 검사 실행**

Run: `rtk ./gradlew spotlessCheck test`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 3: 깨끗한 빌드와 Flyway/JPA 검증 실행**

Run: `rtk ./gradlew clean build`

Expected: `BUILD SUCCESSFUL` with PostgreSQL integration and E2E tests passing.

- [ ] **Step 4: diff 위생 확인**

Run: `rtk proxy git diff --check`

Expected: no output.

- [ ] **Step 5: 검증 중 수정이 있었다면 커밋**

```bash
rtk proxy git add src/main src/test
rtk proxy git commit -m "test: Project CRUD 회귀 검증 보강"
```

Skip this commit only when `rtk proxy git status --short` has no implementation changes.
