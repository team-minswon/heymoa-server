# Workspace Membership Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Google 신규 사용자에게 기본 워크스페이스와 ADMIN 멤버십을 원자적으로 생성하고, 참여 워크스페이스 목록 조회·기본값 변경·ADMIN 정보 변경 API를 제공한다.

**Architecture:** `OAuth2LoginService`는 신규 사용자 구성을 `ProvisionGoogleUserHandler`에 위임하고 모든 저장을 기존 로그인 트랜잭션에 묶는다. 쓰기 유스케이스는 단일 목적 Service와 Repository를 사용하며, 목록은 Querydsl `WorkspaceQueryDao`와 `@QueryProjection`으로 조회한다. 기본 워크스페이스는 `User.defaultWorkspaceId`에 저장한다.

**Tech Stack:** Kotlin 2.3.21, Java 21, Spring Boot 3.5.16, Spring Data JPA, PostgreSQL, Flyway, Querydsl 7.3.0/KSP, Hypersistence Utils 3.15.4, springdoc-openapi 2.8.17, Kotest 6.1.3, MockK 1.14.9, JUnit 5, RestAssured

## Global Constraints

- 외부 ID는 Hypersistence `@Tsid` 기반 13자리 `String`과 PostgreSQL `VARCHAR(13)`을 사용한다.
- 역할은 `ADMIN`, `MEMBER`만 지원하고 `OWNER`나 세분화 권한은 추가하지 않는다.
- Workspace 이름은 trim 후 1~100자이고 중복을 허용한다.
- Workspace 설명은 trim 후 최대 1,000자이며 빈 결과는 `null`로 저장한다.
- Service 간 직접 호출을 금지하고 `Service -> Handler -> Repository/Infra` 경계를 지킨다.
- 목록·조합 조회는 Querydsl Query DAO와 `@QueryProjection`을 사용한다.
- API DTO는 presentation 계층에 두고 application/domain 타입을 직접 노출하지 않는다.
- OpenAPI는 `org.springdoc:springdoc-openapi-starter-webmvc-ui`를 사용하고 어노테이션은 presentation Controller와 API 요청·응답 DTO에만 둔다.
- Swagger UI와 `/v3/api-docs`는 local 환경에서만 활성화한다.
- 멤버 초대·역할 변경·내보내기, Workspace 생성·삭제 API, 기존 사용자 백필은 구현하지 않는다.
- 단위 테스트는 Kotest `DescribeSpec`과 MockK, 통합/E2E 테스트는 JUnit 5 공통 추상 클래스를 사용하며 모든 테스트 이름은 한글로 작성한다.

---

## File Map

- `workspace/domain`: Workspace 불변식과 WorkspaceMember 역할·멤버십 모델
- `workspace/application`: 세 유스케이스 Service, 쓰기 Repository, 읽기 Query DAO, command/result/projection, Workspace 예외
- `workspace/infra/persistence`: Spring Data 저장소 구현과 Querydsl 목록 조회
- `workspace/presentation/api`: 인증 principal을 application 입력으로 바꾸고 Response DTO를 반환하는 REST/OpenAPI 계약
- `auth/application/ProvisionGoogleUserHandler.kt`: 신규 Google 사용자·Workspace·ADMIN 멤버십 조율
- `user/domain/User.kt`: 단일 기본 Workspace ID와 변경 메서드
- `db/migration/V1__init.sql`: 운영 전 최종 스키마; 기존 V2 내용 병합

### Task 1: Workspace 도메인과 저장소 계약

**Files:**
- Create: `src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/Workspace.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceMember.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/domain/WorkspaceMemberRole.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceMemberRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceMemberJpaRepository.kt`

**Interfaces:**
- Produces: `Workspace(name: String, description: String?)`, `Workspace.update(name, description)`, `Workspace.defaultName(userName)`
- Produces: `WorkspaceMember(workspaceId: String, userId: String, role: WorkspaceMemberRole)`
- Produces: `WorkspaceRepository.save/findById`, `WorkspaceMemberRepository.save/findByWorkspaceIdAndUserId`

- [ ] **Step 1: Workspace 불변식의 실패 테스트 작성**

```kotlin
class WorkspaceTest : DescribeSpec({
    describe("워크스페이스는") {
        it("이름과 설명의 공백을 정규화한다") {
            val workspace = Workspace("  제품팀  ", "  회의 기록  ")
            workspace.name shouldBe "제품팀"
            workspace.description shouldBe "회의 기록"
        }

        it("빈 설명을 null로 정규화한다") {
            Workspace("제품팀", "   ").description.shouldBeNull()
        }

        it("빈 이름과 제한을 넘는 값을 거부한다") {
            shouldThrow<IllegalArgumentException> { Workspace("   ", null) }
            shouldThrow<IllegalArgumentException> { Workspace("가".repeat(101), null) }
            shouldThrow<IllegalArgumentException> { Workspace("제품팀", "가".repeat(1001)) }
        }

        it("긴 Google 표시 이름으로도 100자 이하 기본 이름을 만든다") {
            Workspace.defaultName("가".repeat(150)).length shouldBe 100
        }
    }
})
```

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*WorkspaceTest'`

Expected: `Workspace` 생성자와 `defaultName`이 아직 없어 컴파일 또는 assertion 실패.

- [ ] **Step 3: Workspace와 WorkspaceMember 최소 구현**

```kotlin
@Entity
@Table(name = "workspaces")
class Workspace(name: String, description: String? = null) : AuditableEntity() {
    @Id @Tsid @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_NAME_LENGTH, nullable = false)
    var name: String = normalizeName(name)
        protected set

    @Column(length = MAX_DESCRIPTION_LENGTH)
    var description: String? = normalizeDescription(description)
        protected set

    fun update(name: String, description: String?) {
        this.name = normalizeName(name)
        this.description = normalizeDescription(description)
    }

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_DESCRIPTION_LENGTH = 1_000
        private const val DEFAULT_NAME_SUFFIX = "'s 워크스페이스"

        fun defaultName(userName: String): String =
            userName.trim().take(MAX_NAME_LENGTH - DEFAULT_NAME_SUFFIX.length) + DEFAULT_NAME_SUFFIX

        private fun normalizeName(value: String): String = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) { "워크스페이스 이름은 1~100자여야 합니다." }
        }

        private fun normalizeDescription(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.also {
            require(it.length <= MAX_DESCRIPTION_LENGTH) { "워크스페이스 설명은 1,000자 이하여야 합니다." }
        }
    }
}

enum class WorkspaceMemberRole { ADMIN, MEMBER }

@Entity
@Table(name = "workspace_members")
class WorkspaceMember(
    @Column(length = 13, nullable = false) val workspaceId: String,
    @Column(length = 13, nullable = false) val userId: String,
    @Enumerated(EnumType.STRING) @Column(length = 20, nullable = false) val role: WorkspaceMemberRole,
) : AuditableEntity() {
    @Id @Tsid @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null
}
```

- [ ] **Step 4: 저장소 계약과 구현 확장**

```kotlin
interface WorkspaceRepository {
    fun save(workspace: Workspace): Workspace
    fun findById(id: String): Workspace?
}

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?
}

interface WorkspaceMemberJpaRepository : JpaRepository<WorkspaceMember, String> {
    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?
}
```

`WorkspaceRepositoryImpl`은 `save`를 `workspaceJpaRepository.save(workspace)`에 위임하고, `WorkspaceMemberRepositoryImpl`은 두 새 메서드를 JpaRepository에 그대로 위임한다.

```kotlin
override fun save(workspace: Workspace): Workspace = workspaceJpaRepository.save(workspace)

override fun save(workspaceMember: WorkspaceMember): WorkspaceMember =
    workspaceMemberJpaRepository.save(workspaceMember)

override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember? =
    workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
```

- [ ] **Step 5: GREEN 및 회귀 확인**

Run: `rtk ./gradlew test --tests '*WorkspaceTest' && rtk ./gradlew spotlessCheck`

Expected: Workspace 단위 테스트와 포맷 검사 성공.

- [ ] **Step 6: 커밋**

```bash
rtk git add src/main/kotlin/com/heymoa/workspace src/test/kotlin/com/heymoa/workspace/domain/WorkspaceTest.kt
rtk git commit -m "feat: 워크스페이스 도메인 모델 구현"
```

### Task 2: 초기 스키마와 신규 Google 사용자 프로비저닝

**Files:**
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Delete: `src/main/resources/db/migration/V2__domain_scaffolding.sql`
- Modify: `src/main/kotlin/com/heymoa/user/domain/User.kt`
- Create: `src/main/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/auth/application/OAuth2LoginService.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/ProvisionGoogleUserHandlerTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginServiceTest.kt`
- Create: `src/test/kotlin/com/heymoa/auth/application/OAuth2LoginIntegrationTest.kt`

**Interfaces:**
- Consumes: Task 1의 Workspace/WorkspaceMember 생성자와 save Repository
- Produces: `User(name, email, image, defaultWorkspaceId)`, `User.changeDefaultWorkspace(String)`
- Produces: `ProvisionGoogleUserHandler.invoke(OAuth2LoginCommand): User`

- [ ] **Step 1: Handler와 로그인 분기의 실패 테스트 작성**

```kotlin
describe("Google 신규 사용자를 프로비저닝하면") {
    val workspaceSlot = slot<Workspace>()
    val userSlot = slot<User>()
    val memberSlot = slot<WorkspaceMember>()
    val savedWorkspace = mockk<Workspace> { every { id } returns "01WORKSPACE01" }
    val savedUser = mockk<User> { every { id } returns "01USER0000001" }
    every { workspaceRepository.save(capture(workspaceSlot)) } returns savedWorkspace
    every { userRepository.save(capture(userSlot)) } returns savedUser
    every { workspaceMemberRepository.save(capture(memberSlot)) } answers { firstArg() }

    val user = handler(command)

    user shouldBe savedUser
    workspaceSlot.captured.name shouldBe "홍길동's 워크스페이스"
    workspaceSlot.captured.description.shouldBeNull()
    userSlot.captured.defaultWorkspaceId shouldBe "01WORKSPACE01"
    memberSlot.captured.workspaceId shouldBe "01WORKSPACE01"
    memberSlot.captured.userId shouldBe "01USER0000001"
    memberSlot.captured.role shouldBe WorkspaceMemberRole.ADMIN
}
```

`OAuth2LoginServiceTest`는 신규 계정일 때 Handler와 Account 저장이 한 번 호출되고, 기존 계정일 때 Handler와 Account 저장이 호출되지 않는 두 분기를 검증한다.

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*ProvisionGoogleUserHandlerTest' --tests '*OAuth2LoginServiceTest'`

Expected: Handler와 `User.defaultWorkspaceId`가 없어 컴파일 실패.

- [ ] **Step 3: User와 프로비저닝 Handler 구현**

```kotlin
class User(
    @Column(nullable = false) val name: String,
    @Column(nullable = false, unique = true) val email: String,
    @Column var image: String?,
    defaultWorkspaceId: String,
) : AuditableEntity() {
    @Id @Tsid @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13, nullable = false)
    var defaultWorkspaceId: String = defaultWorkspaceId
        protected set

    fun changeDefaultWorkspace(workspaceId: String) {
        defaultWorkspaceId = workspaceId
    }
}

@Component
class ProvisionGoogleUserHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    operator fun invoke(command: OAuth2LoginCommand): User {
        val workspace = workspaceRepository.save(Workspace(Workspace.defaultName(command.name)))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 생성되지 않았습니다." }
        val user = userRepository.save(User(command.name, command.email, command.image, workspaceId))
        val userId = requireNotNull(user.id) { "저장된 사용자 ID가 생성되지 않았습니다." }
        workspaceMemberRepository.save(WorkspaceMember(workspaceId, userId, WorkspaceMemberRole.ADMIN))
        return user
    }
}
```

- [ ] **Step 4: OAuth 신규/기존 분기를 Handler 기반으로 변경**

```kotlin
val account = accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
val isNewUser = account == null
val user = if (account == null) {
    provisionGoogleUserHandler(command).also { newUser ->
        accountRepository.save(
            Account(requireNotNull(newUser.id), command.provider, command.providerAccountId),
        )
    }
} else {
    userRepository.findById(account.userId) ?: throw UserNotFoundException()
}
```

기존의 직접 `User(...)` 저장과 매 로그인 시 Account를 다시 저장하는 코드는 제거한다. Session 생성과 토큰 발급은 현재 흐름을 유지한다.

- [ ] **Step 5: V1을 최종 스키마로 재작성하고 V2 삭제**

```sql
CREATE TABLE workspaces (
    id VARCHAR(13) NOT NULL,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(1000),
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_workspaces PRIMARY KEY (id)
);

CREATE TABLE users (
    id VARCHAR(13) NOT NULL,
    name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    image VARCHAR(255),
    default_workspace_id VARCHAR(13) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT fk_users_default_workspace FOREIGN KEY (default_workspace_id) REFERENCES workspaces (id)
);

CREATE TABLE workspace_members (
    id VARCHAR(13) NOT NULL,
    workspace_id VARCHAR(13) NOT NULL,
    user_id VARCHAR(13) NOT NULL,
    role VARCHAR(20) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_workspace_members PRIMARY KEY (id),
    CONSTRAINT uk_workspace_members_workspace_user UNIQUE (workspace_id, user_id),
    CONSTRAINT ck_workspace_members_role CHECK (role IN ('ADMIN', 'MEMBER')),
    CONSTRAINT fk_workspace_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
    CONSTRAINT fk_workspace_members_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE accounts (
    id VARCHAR(13) NOT NULL,
    user_id VARCHAR(13) NOT NULL,
    provider VARCHAR(255) NOT NULL,
    account_id VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_accounts PRIMARY KEY (id),
    CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE sessions (
    id VARCHAR(13) NOT NULL,
    user_id VARCHAR(13) NOT NULL,
    token VARCHAR(255) NOT NULL,
    expires_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP(6) WITH TIME ZONE,
    ip_address VARCHAR(255),
    user_agent VARCHAR(255),
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_sessions PRIMARY KEY (id),
    CONSTRAINT uk_sessions_token UNIQUE (token),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE TABLE notes (id VARCHAR(13) NOT NULL, CONSTRAINT pk_notes PRIMARY KEY (id));
CREATE TABLE folders (id VARCHAR(13) NOT NULL, CONSTRAINT pk_folders PRIMARY KEY (id));
CREATE TABLE folder_notes (
    folder_id VARCHAR(13) NOT NULL,
    note_id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_folder_notes PRIMARY KEY (folder_id, note_id),
    CONSTRAINT fk_folder_notes_folder FOREIGN KEY (folder_id) REFERENCES folders (id),
    CONSTRAINT fk_folder_notes_note FOREIGN KEY (note_id) REFERENCES notes (id)
);
CREATE TABLE transcription_sessions (
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_transcription_sessions PRIMARY KEY (id)
);
CREATE TABLE transcript_segments (
    id VARCHAR(13) NOT NULL,
    CONSTRAINT pk_transcript_segments PRIMARY KEY (id)
);
```

V1은 위 순서와 제약을 그대로 사용하고 `V2__domain_scaffolding.sql`을 삭제한다.

- [ ] **Step 6: 트랜잭션 롤백 통합 테스트 작성**

`OAuth2LoginIntegrationTest : AbstractIntegrationTest`에서 실제 Handler/Repository를 사용하고 `@MockkBean SessionRepository`가 `save` 시 예외를 던지게 한다. `oauth2LoginService(command)`가 실패한 뒤 `UserJpaRepository.count()`, `WorkspaceJpaRepository.count()`, `WorkspaceMemberJpaRepository.count()`, `AccountJpaRepository.count()`가 모두 0인지 검증한다.

```kotlin
assertThrows<IllegalStateException> { oauth2LoginService(command) }
assertAll(
    { assertEquals(0, userJpaRepository.count()) },
    { assertEquals(0, workspaceJpaRepository.count()) },
    { assertEquals(0, workspaceMemberJpaRepository.count()) },
    { assertEquals(0, accountJpaRepository.count()) },
)
```

- [ ] **Step 7: GREEN 및 커밋**

Run: `rtk ./gradlew test --tests '*ProvisionGoogleUserHandlerTest' --tests '*OAuth2LoginServiceTest' --tests '*OAuth2LoginIntegrationTest'`

Expected: 신규/기존 분기와 전체 롤백 테스트 성공.

```bash
rtk git add src/main/resources/db/migration src/main/kotlin/com/heymoa/user src/main/kotlin/com/heymoa/auth src/test/kotlin/com/heymoa/auth
rtk git commit -m "feat: Google 가입 워크스페이스 프로비저닝"
```

### Task 3: 참여 워크스페이스 목록 Query DAO

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/WorkspaceSummaryProjection.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspacesService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`
- Create: `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIntegrationTest.kt`

**Interfaces:**
- Produces: `WorkspaceQueryDao.findAllByUserId(userId: String): List<WorkspaceSummaryProjection>`
- Produces: `GetWorkspacesService.invoke(userId: String): List<WorkspaceSummaryProjection>`

- [ ] **Step 1: 데이터 격리·정렬 실패 통합 테스트 작성**

두 사용자와 세 Workspace, 각 멤버십을 저장한다. 첫 사용자의 기본 Workspace가 목록 첫 번째이고 `role/isDefault`가 정확하며 두 번째 사용자의 Workspace가 포함되지 않는지 검증한다.

```kotlin
val result = workspaceQueryDao.findAllByUserId(firstUserId)
assertEquals(listOf(defaultWorkspaceId, otherWorkspaceId), result.map { it.workspaceId })
assertEquals(listOf(true, false), result.map { it.isDefault })
assertEquals(listOf(WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER), result.map { it.role })
```

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*WorkspaceQueryDaoIntegrationTest'`

Expected: Query DAO와 projection이 없어 컴파일 실패.

- [ ] **Step 3: Projection, DAO, Service 구현**

```kotlin
data class WorkspaceSummaryProjection @QueryProjection constructor(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val isDefault: Boolean,
)

interface WorkspaceQueryDao {
    fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection>
}

@Service
class GetWorkspacesService(private val workspaceQueryDao: WorkspaceQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<WorkspaceSummaryProjection> =
        workspaceQueryDao.findAllByUserId(userId)
}
```

```kotlin
override fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection> = queryFactory
    .select(QWorkspaceSummaryProjection(
        workspace.id,
        workspace.name,
        workspace.description,
        workspaceMember.role,
        workspace.id.eq(user.defaultWorkspaceId),
    ))
    .from(workspaceMember)
    .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
    .join(user).on(user.id.eq(workspaceMember.userId))
    .where(workspaceMember.userId.eq(userId))
    .orderBy(
        workspace.id.eq(user.defaultWorkspaceId).desc(),
        workspace.createdAt.asc(),
        workspace.id.asc(),
    )
    .fetch()
```

- [ ] **Step 4: KSP 생성과 GREEN 확인**

Run: `rtk ./gradlew kspKotlin test --tests '*WorkspaceQueryDaoIntegrationTest'`

Expected: `QWorkspaceSummaryProjection` 생성 후 격리·정렬·projection 테스트 성공.

- [ ] **Step 5: 커밋**

```bash
rtk git add src/main/kotlin/com/heymoa/workspace src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIntegrationTest.kt
rtk git commit -m "feat: 참여 워크스페이스 목록 조회 구현"
```

### Task 4: 기본 워크스페이스 변경 유스케이스

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/ChangeDefaultWorkspaceService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/ChangeDefaultWorkspaceResult.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/WorkspaceNotFoundException.kt`
- Create: `src/test/kotlin/com/heymoa/workspace/application/ChangeDefaultWorkspaceServiceTest.kt`

**Interfaces:**
- Consumes: `WorkspaceMemberRepository.findByWorkspaceIdAndUserId`, `UserRepository.findById/save`
- Produces: `ChangeDefaultWorkspaceService.invoke(userId, workspaceId): ChangeDefaultWorkspaceResult`

- [ ] **Step 1: 성공·멱등·비멤버 실패 테스트 작성**

```kotlin
context("자신의 다른 워크스페이스를 지정하면") {
    every { memberRepository.findByWorkspaceIdAndUserId(targetId, userId) } returns member
    every { userRepository.findById(userId) } returns user
    every { userRepository.save(user) } returns user
    service(userId, targetId).workspaceId shouldBe targetId
    user.defaultWorkspaceId shouldBe targetId
}

context("이미 기본값인 워크스페이스를 지정하면") {
    service(userId, currentId).workspaceId shouldBe currentId
    verify(exactly = 0) { userRepository.save(any()) }
}

context("멤버십이 없으면") {
    every { memberRepository.findByWorkspaceIdAndUserId(targetId, userId) } returns null
    shouldThrow<WorkspaceNotFoundException> { service(userId, targetId) }
}
```

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*ChangeDefaultWorkspaceServiceTest'`

Expected: Service/Result/Exception 타입이 없어 컴파일 실패.

- [ ] **Step 3: 최소 Service 구현**

```kotlin
data class ChangeDefaultWorkspaceResult(val workspaceId: String)

class WorkspaceNotFoundException(message: String? = null) : BaseException(message)

@Service
class ChangeDefaultWorkspaceService(
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String): ChangeDefaultWorkspaceResult {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (user.defaultWorkspaceId != workspaceId) {
            user.changeDefaultWorkspace(workspaceId)
            userRepository.save(user)
        }
        return ChangeDefaultWorkspaceResult(workspaceId)
    }
}
```

- [ ] **Step 4: GREEN 및 커밋**

Run: `rtk ./gradlew test --tests '*ChangeDefaultWorkspaceServiceTest'`

Expected: 세 분기 모두 성공.

```bash
rtk git add src/main/kotlin/com/heymoa/workspace/application src/test/kotlin/com/heymoa/workspace/application/ChangeDefaultWorkspaceServiceTest.kt
rtk git commit -m "feat: 기본 워크스페이스 변경 구현"
```

### Task 5: ADMIN 워크스페이스 정보 변경 유스케이스와 오류 매핑

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/UpdateWorkspaceService.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/UpdateWorkspaceCommand.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/UpdateWorkspaceResult.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/exception/WorkspaceAccessDeniedException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Create: `src/test/kotlin/com/heymoa/workspace/application/UpdateWorkspaceServiceTest.kt`

**Interfaces:**
- Produces: `UpdateWorkspaceCommand(userId, workspaceId, name, description)`
- Produces: `UpdateWorkspaceService.invoke(command): UpdateWorkspaceResult`
- Produces: `WORKSPACE_NOT_FOUND` 404, `WORKSPACE_ACCESS_DENIED` 403

- [ ] **Step 1: ADMIN·MEMBER·비멤버 실패 테스트 작성**

```kotlin
context("ADMIN이면") {
    every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns adminMember
    every { workspaceRepository.findById(workspaceId) } returns workspace
    every { workspaceRepository.save(workspace) } returns workspace
    service(UpdateWorkspaceCommand(userId, workspaceId, " 제품팀 ", " 설명 ")).name shouldBe "제품팀"
}

context("MEMBER이면") {
    every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns member
    shouldThrow<WorkspaceAccessDeniedException> { service(command) }
}

context("멤버십이 없으면") {
    every { memberRepository.findByWorkspaceIdAndUserId(workspaceId, userId) } returns null
    shouldThrow<WorkspaceNotFoundException> { service(command) }
}
```

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*UpdateWorkspaceServiceTest'`

Expected: 쓰기 Service와 AccessDenied 예외가 없어 컴파일 실패.

- [ ] **Step 3: Command/Result와 Service 구현**

```kotlin
data class UpdateWorkspaceCommand(
    val userId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
)

data class UpdateWorkspaceResult(
    val workspaceId: String,
    val name: String,
    val description: String?,
)

class WorkspaceAccessDeniedException(message: String? = null) : BaseException(message)

@Service
class UpdateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    @Transactional
    operator fun invoke(command: UpdateWorkspaceCommand): UpdateWorkspaceResult {
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(command.workspaceId, command.userId)
            ?: throw WorkspaceNotFoundException()
        if (member.role != WorkspaceMemberRole.ADMIN) throw WorkspaceAccessDeniedException()
        val workspace = workspaceRepository.findById(command.workspaceId) ?: throw WorkspaceNotFoundException()
        workspace.update(command.name, command.description)
        val saved = workspaceRepository.save(workspace)
        return UpdateWorkspaceResult(requireNotNull(saved.id), saved.name, saved.description)
    }
}
```

- [ ] **Step 4: 전역 오류 타입과 매핑 추가**

```kotlin
WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "워크스페이스를 찾을 수 없습니다."),
WORKSPACE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "워크스페이스를 변경할 권한이 없습니다."),
```

```kotlin
val errorType = when (e) {
    is UserNotFoundException -> AppErrorType.USER_NOT_FOUND
    is WorkspaceNotFoundException -> AppErrorType.WORKSPACE_NOT_FOUND
    is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED
    else -> AppErrorType.BAD_REQUEST
}
```

Bean Validation과 도메인의 `require` 실패가 catch-all 500으로 처리되지 않도록 두 handler를 추가한다.

```kotlin
@ExceptionHandler(MethodArgumentNotValidException::class)
fun handleMethodArgumentNotValidException(e: MethodArgumentNotValidException): ResponseEntity<AppResponse<Unit>> =
    ResponseEntity.badRequest().body(AppResponse.error(AppErrorType.BAD_REQUEST))

@ExceptionHandler(IllegalArgumentException::class)
fun handleIllegalArgumentException(e: IllegalArgumentException): ResponseEntity<AppResponse<Unit>> =
    ResponseEntity.badRequest().body(AppResponse.error(AppErrorType.BAD_REQUEST))
```

- [ ] **Step 5: GREEN 및 커밋**

Run: `rtk ./gradlew test --tests '*UpdateWorkspaceServiceTest'`

Expected: 권한 세 분기와 정규화된 결과 테스트 성공.

```bash
rtk git add src/main/kotlin/com/heymoa/workspace/application src/main/kotlin/com/heymoa/common/presentation src/test/kotlin/com/heymoa/workspace/application/UpdateWorkspaceServiceTest.kt
rtk git commit -m "feat: 워크스페이스 정보 변경 권한 구현"
```

### Task 6: REST/OpenAPI 계약과 E2E 흐름

**Files:**
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceResponse.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceListResponse.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/ChangeDefaultWorkspaceRequest.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/ChangeDefaultWorkspaceResponse.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/UpdateWorkspaceRequest.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/UpdateWorkspaceResponse.kt`
- Create: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt`

**Interfaces:**
- Produces: `GET /v1/workspaces`
- Produces: `PUT /v1/users/me/default-workspace`
- Produces: `PUT /v1/workspaces/{workspaceId}`

- [ ] **Step 1: 목록·기본 변경·정보 변경 E2E 실패 테스트 작성**

`WorkspaceControllerE2eTest : AbstractE2eTest`는 Workspace를 먼저 저장하고 해당 ID로 User와 WorkspaceMember를 저장하는 private fixture를 사용한다. `TokenProvider.issueAccessToken(userId)` 값을 `AuthProperties.accessToken.cookie.name` 쿠키로 전송한다.

```kotlin
given()
    .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(userId))
    .get("/v1/workspaces")
    .then().statusCode(200)
    .body("data.workspaces[0].workspaceId", equalTo(defaultWorkspaceId))
    .body("data.workspaces[0].role", equalTo("ADMIN"))
    .body("data.workspaces[0].isDefault", equalTo(true))
```

나머지 분기는 아래 요청과 기대 상태를 각각 한글 `@DisplayName` 테스트로 작성한다.

```kotlin
given().cookie(cookieName, accessToken)
    .body(mapOf("workspaceId" to otherWorkspaceId))
    .put("/v1/users/me/default-workspace")
    .then().statusCode(200)
    .body("data.workspaceId", equalTo(otherWorkspaceId))

given().cookie(cookieName, adminToken)
    .body(mapOf("name" to "제품팀", "description" to "회의 기록"))
    .put("/v1/workspaces/$workspaceId")
    .then().statusCode(200)

given().cookie(cookieName, memberToken)
    .body(mapOf("name" to "제품팀", "description" to null))
    .put("/v1/workspaces/$workspaceId")
    .then().statusCode(403)

given().cookie(cookieName, outsiderToken)
    .body(mapOf("name" to "제품팀", "description" to null))
    .put("/v1/workspaces/$workspaceId")
    .then().statusCode(404)

given().cookie(cookieName, adminToken)
    .body(mapOf("name" to "   ", "description" to null))
    .put("/v1/workspaces/$workspaceId")
    .then().statusCode(400)

given().cookie(cookieName, adminToken)
    .body(mapOf("name" to "제품팀", "description" to "가".repeat(1_001)))
    .put("/v1/workspaces/$workspaceId")
    .then().statusCode(400)
```

- [ ] **Step 2: RED 확인**

Run: `rtk ./gradlew test --tests '*WorkspaceControllerE2eTest'`

Expected: 빈 Controller 때문에 404 또는 DTO 타입 부재로 컴파일 실패.

- [ ] **Step 3: presentation DTO 구현**

```kotlin
@Schema(description = "워크스페이스 목록 항목")
data class WorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "현재 사용자의 역할", allowableValues = ["ADMIN", "MEMBER"])
    val role: String,
    @field:Schema(description = "기본 워크스페이스 여부")
    val isDefault: Boolean,
) {
    companion object {
        fun from(projection: WorkspaceSummaryProjection) = WorkspaceResponse(
            projection.workspaceId,
            projection.name,
            projection.description,
            projection.role.name,
            projection.isDefault,
        )
    }
}

@Schema(description = "참여 워크스페이스 목록")
data class WorkspaceListResponse(
    @field:Schema(description = "기본 워크스페이스 우선 목록")
    val workspaces: List<WorkspaceResponse>,
)

@Schema(description = "기본 워크스페이스 변경 요청")
data class ChangeDefaultWorkspaceRequest(
    @field:NotBlank
    @field:Size(min = 13, max = 13)
    @field:Schema(description = "기본으로 지정할 워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
)

@Schema(description = "기본 워크스페이스 변경 결과")
data class ChangeDefaultWorkspaceResponse(
    @field:Schema(description = "적용된 워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
)

@Schema(description = "워크스페이스 정보 변경 요청")
data class UpdateWorkspaceRequest(
    @field:NotBlank
    @field:Size(max = 100)
    @field:Schema(description = "새 워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Size(max = 1_000)
    @field:Schema(description = "새 워크스페이스 설명", nullable = true)
    val description: String?,
)

@Schema(description = "변경된 워크스페이스 정보")
data class UpdateWorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB") val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀") val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true) val description: String?,
) {
    companion object {
        fun from(result: UpdateWorkspaceResult) =
            UpdateWorkspaceResponse(result.workspaceId, result.name, result.description)
    }
}
```

API 역할은 presentation의 `String`으로 변환하여 domain enum 타입을 응답 계약으로 직접 노출하지 않는다.

- [ ] **Step 4: Controller 구현과 OpenAPI 문서화**

```kotlin
@RestController
@Tag(name = "Workspace", description = "워크스페이스 API")
class WorkspaceController(
    private val getWorkspacesService: GetWorkspacesService,
    private val changeDefaultWorkspaceService: ChangeDefaultWorkspaceService,
    private val updateWorkspaceService: UpdateWorkspaceService,
) {
    @GetMapping("/v1/workspaces")
    @Operation(summary = "워크스페이스 목록 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun getWorkspaces(@AuthenticationPrincipal principal: UserPrincipal) = ResponseEntity.ok(
        AppResponse.success(WorkspaceListResponse(getWorkspacesService(principal.userId).map(WorkspaceResponse::from))),
    )

    @PutMapping("/v1/users/me/default-workspace")
    @Operation(summary = "기본 워크스페이스 변경")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun changeDefaultWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: ChangeDefaultWorkspaceRequest,
    ) = ResponseEntity.ok(AppResponse.success(
        ChangeDefaultWorkspaceResponse(changeDefaultWorkspaceService(principal.userId, request.workspaceId).workspaceId),
    ))

    @PutMapping("/v1/workspaces/{workspaceId}")
    @Operation(summary = "워크스페이스 정보 변경")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    fun updateWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: UpdateWorkspaceRequest,
    ) = ResponseEntity.ok(AppResponse.success(UpdateWorkspaceResponse.from(
        updateWorkspaceService(UpdateWorkspaceCommand(principal.userId, workspaceId, request.name, request.description)),
    )))
}
```

세 endpoint에 아래 응답 코드를 그대로 문서화한다.

```kotlin
// GET /v1/workspaces
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "워크스페이스 목록 조회 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "500", description = "서버 내부 오류"),
])

// PUT /v1/users/me/default-workspace
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "기본 워크스페이스 변경 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "400", description = "잘못된 요청"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "404", description = "참여 워크스페이스를 찾을 수 없음"),
    ApiResponse(responseCode = "500", description = "서버 내부 오류"),
])

// PUT /v1/workspaces/{workspaceId}
@ApiResponses(value = [
    ApiResponse(responseCode = "200", description = "워크스페이스 정보 변경 성공", useReturnTypeSchema = true),
    ApiResponse(responseCode = "400", description = "잘못된 이름 또는 설명"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "403", description = "ADMIN 권한 없음"),
    ApiResponse(responseCode = "404", description = "참여 워크스페이스를 찾을 수 없음"),
    ApiResponse(responseCode = "500", description = "서버 내부 오류"),
])
```

OpenAPI import는 이 Controller와 presentation DTO 밖으로 이동시키지 않는다.

- [ ] **Step 5: GREEN 확인**

Run: `rtk ./gradlew test --tests '*WorkspaceControllerE2eTest'`

Expected: 목록, 기본 변경, 권한, 리소스 은닉, 입력 검증 E2E 성공.

- [ ] **Step 6: 커밋**

```bash
rtk git add src/main/kotlin/com/heymoa/workspace/presentation src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt
rtk git commit -m "feat: 워크스페이스 API와 OpenAPI 계약 구현"
```

### Task 7: 전체 회귀와 설계 적합성 검증

**Files:**
- Verify: `src/main/kotlin/com/heymoa/**`
- Verify: `src/main/resources/db/migration/**`
- Verify: `src/test/kotlin/com/heymoa/**`

**Interfaces:**
- Consumes: Tasks 1~6 전체 구현
- Produces: 포맷·단위·통합·E2E·빌드 검증 증거

- [ ] **Step 1: OpenAPI 계층 경계 검사**

Run: `rtk rg -n 'io\.swagger\.v3\.oas\.annotations' src/main/kotlin/com/heymoa --glob '!**/presentation/**'`

Expected: 출력 없음.

- [ ] **Step 2: Service 간 직접 의존 검사**

Run: `rtk rg -n 'private val .*Service:' src/main/kotlin/com/heymoa/*/application`

Expected: 신규 Workspace Service가 다른 Service를 주입받는 결과 없음.

- [ ] **Step 3: 전체 포맷과 테스트 실행**

Run: `rtk ./gradlew spotlessApply && rtk ./gradlew spotlessCheck test`

Expected: 포맷 변경 적용 후 모든 단위·통합·E2E 테스트 성공.

- [ ] **Step 4: 빌드 및 Flyway/Hibernate 검증**

Run: `rtk ./gradlew clean build`

Expected: KSP Q 타입 재생성, Flyway 적용, Hibernate schema validation, 전체 빌드 성공.

- [ ] **Step 5: diff 범위 확인**

Run: `rtk proxy git diff --check && rtk git status --short`

Expected: whitespace 오류가 없고 변경 파일이 Workspace/User/Auth 및 V1 스키마·관련 테스트 범위에 한정됨.

- [ ] **Step 6: 검증 정리 커밋**

```bash
rtk git add src/main src/test
rtk git commit -m "test: 워크스페이스 핵심 흐름 검증"
```

Task 6까지의 커밋에 모든 테스트와 포맷 변경이 이미 포함되어 새 diff가 없다면 이 마지막 커밋은 만들지 않는다.
