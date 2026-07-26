# Workspace Detail API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 인증된 워크스페이스 멤버가 자신의 역할과 기본 워크스페이스 여부를 포함한 워크스페이스 상세 정보를 안전하게 조회하는 API를 구현한다.

**Architecture:** `WorkspaceController`가 인증 사용자 ID와 13자리 워크스페이스 ID를 `GetWorkspaceService`에 전달한다. Service는 사용자 멤버십을 조회 조건에 포함한 단일 `WorkspaceQueryDao` Querydsl 쿼리를 호출하고, 결과가 없으면 비멤버와 미존재를 동일한 `WorkspaceNotFoundException`으로 처리한다. 목록과 상세의 필드가 같으므로 기존 `WorkspaceSummaryProjection`과 `WorkspaceResponse`를 재사용한다.

**Tech Stack:** Kotlin 2.3.21, Java 21, Spring Boot 3.5.16, Spring MVC/Security, Querydsl 7.3.0, JPA/PostgreSQL, Kotest 6.1.3, MockK 1.14.9, JUnit 5, AssertJ, RestAssured, Testcontainers, springdoc-openapi, Gradle, Spotless

## Global Constraints

- 상세 endpoint는 `GET /v1/workspaces/{workspaceId}`다.
- 응답 필드는 `workspaceId`, `name`, `description`, `role`, `isDefault` 다섯 개만 사용한다.
- path의 `workspaceId`는 `String`이며 `@Size(min = 13, max = 13)`으로 길이만 검증한다.
- 13자가 아닌 ID는 `400 BAD_REQUEST`, 미존재와 비멤버는 모두 `404 WORKSPACE_NOT_FOUND`다.
- TSID 문자 집합을 검증하는 커스텀 validator는 추가하지 않는다.
- `GetWorkspaceService`는 하나의 상세 조회 유스케이스만 담당하고 다른 Service를 호출하지 않는다.
- 상세 조합 조회는 side effect 없는 `WorkspaceQueryDao`와 Querydsl `JPAQueryFactory`를 사용한다.
- Querydsl DTO projection은 기존 `@QueryProjection` 기반 `WorkspaceSummaryProjection`을 재사용한다.
- application Projection이나 domain 모델을 API 응답으로 직접 노출하지 않고 Controller에서 `WorkspaceResponse`로 변환한다.
- OpenAPI 어노테이션은 presentation 계층에만 둔다.
- 단위 테스트는 Kotest `DescribeSpec`과 MockK, 통합/E2E 테스트는 JUnit 5 공통 추상 클래스와 AssertJ/RestAssured를 사용한다.
- 모든 테스트 이름은 한글로 작성하고 `@DisplayName`은 사용하지 않는다.

## File Map

- Create: `src/test/kotlin/com/heymoa/workspace/application/GetWorkspaceServiceTest.kt` — 상세 조회 성공 및 미존재/비멤버 공통 예외 분기 단위 테스트
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceQueryDao.kt` — 사용자와 워크스페이스를 함께 조건으로 하는 상세 조회 계약
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt` — 목록/상세 공용 Q Projection과 단일 상세 Querydsl 쿼리
- Modify: `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt` — 역할·기본 여부 및 비멤버 데이터 누수 방지 통합 테스트
- Modify: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceService.kt` — Query DAO 결과를 반환하고 null을 `WorkspaceNotFoundException`으로 변환하는 유스케이스
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt` — 상세 endpoint, 13자리 path 검증, OpenAPI 계약
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceResponse.kt` — 목록과 상세에 공용으로 사용할 수 있는 Schema 설명
- Modify: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt` — 성공, 비멤버, 미존재, 잘못된 길이, 미인증 E2E 분기

---

### Task 1: 멤버십 제한 워크스페이스 상세 Query DAO

**Files:**
- Modify: `src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/WorkspaceQueryDao.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt`

**Interfaces:**
- Consumes: 기존 `Workspace`, `WorkspaceMember`, `User`, `WorkspaceSummaryProjection`, `JPAQueryFactory`
- Produces: `WorkspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceSummaryProjection?`

- [ ] **Step 1: 상세 조회와 비멤버 데이터 누수 방지 통합 테스트 작성**

`WorkspaceQueryDaoIT`에 다음 테스트를 추가한다.

```kotlin
@Test
fun `멤버만 워크스페이스 상세 정보를 조회한다`() {
    val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("기본 워크스페이스"))
    val targetWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀", "회의 기록"))
    val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))
    val defaultWorkspaceId = requireNotNull(defaultWorkspace.id)
    val targetWorkspaceId = requireNotNull(targetWorkspace.id)
    val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
    val member = userJpaRepository.saveAndFlush(
        User("멤버", "detail-member@example.com", null, defaultWorkspaceId),
    )
    val outsider = userJpaRepository.saveAndFlush(
        User("외부 사용자", "detail-outsider@example.com", null, outsiderWorkspaceId),
    )
    val memberId = requireNotNull(member.id)
    val outsiderId = requireNotNull(outsider.id)
    workspaceMemberJpaRepository.saveAllAndFlush(
        listOf(
            WorkspaceMember(defaultWorkspaceId, memberId, WorkspaceMemberRole.ADMIN),
            WorkspaceMember(targetWorkspaceId, memberId, WorkspaceMemberRole.MEMBER),
            WorkspaceMember(outsiderWorkspaceId, outsiderId, WorkspaceMemberRole.ADMIN),
        ),
    )

    val defaultResult = workspaceQueryDao.findByWorkspaceIdAndUserId(defaultWorkspaceId, memberId)
    val result = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, memberId)
    val outsiderResult = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, outsiderId)

    assertThat(defaultResult?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    assertThat(defaultResult?.isDefault).isTrue()
    assertThat(result).isNotNull
    assertThat(result?.workspaceId).isEqualTo(targetWorkspaceId)
    assertThat(result?.name).isEqualTo("제품팀")
    assertThat(result?.description).isEqualTo("회의 기록")
    assertThat(result?.role).isEqualTo(WorkspaceMemberRole.MEMBER)
    assertThat(result?.isDefault).isFalse()
    assertThat(outsiderResult).isNull()
}
```

- [ ] **Step 2: 통합 테스트가 계약 부재로 실패하는지 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.infra.persistence.WorkspaceQueryDaoIT'
```

Expected: Kotlin test compilation이 `Unresolved reference 'findByWorkspaceIdAndUserId'`로 실패한다.

- [ ] **Step 3: Query DAO 계약과 단일 상세 쿼리 구현**

`WorkspaceQueryDao.kt`를 다음과 같이 변경한다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection

interface WorkspaceQueryDao {
    fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection>

    fun findByWorkspaceIdAndUserId(
        workspaceId: String,
        userId: String,
    ): WorkspaceSummaryProjection?
}
```

`WorkspaceQueryDaoImpl.kt`를 다음과 같이 변경해 Q Projection 구성을 목록과 상세에서 공유한다.

```kotlin
package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceSummaryProjection
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.heymoa.workspace.domain.QWorkspaceMember.Companion.workspaceMember
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceQueryDao {
    override fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection> {
        val defaultOrder = CaseBuilder().`when`(workspace.id.eq(user.defaultWorkspaceId)).then(0).otherwise(1)

        return queryFactory
            .select(workspaceSummaryProjection())
            .from(workspaceMember)
            .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
            .join(user).on(user.id.eq(workspaceMember.userId))
            .where(workspaceMember.userId.eq(userId))
            .orderBy(
                defaultOrder.asc(),
                workspace.createdAt.asc(),
                workspace.id.asc(),
            )
            .fetch()
    }

    override fun findByWorkspaceIdAndUserId(
        workspaceId: String,
        userId: String,
    ): WorkspaceSummaryProjection? = queryFactory
        .select(workspaceSummaryProjection())
        .from(workspaceMember)
        .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
        .join(user).on(user.id.eq(workspaceMember.userId))
        .where(
            workspace.id.eq(workspaceId),
            workspaceMember.userId.eq(userId),
        )
        .fetchOne()

    private fun workspaceSummaryProjection(): QWorkspaceSummaryProjection {
        val isDefault = CaseBuilder().`when`(workspace.id.eq(user.defaultWorkspaceId)).then(true).otherwise(false)
        return QWorkspaceSummaryProjection(
            workspace.id,
            workspace.name,
            workspace.description,
            workspaceMember.role,
            isDefault,
        )
    }
}
```

- [ ] **Step 4: Query DAO 통합 테스트와 기존 목록 회귀 테스트 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.infra.persistence.WorkspaceQueryDaoIT'
```

Expected: 기존 목록 테스트와 신규 상세 테스트가 모두 PASS하고 Gradle이 `BUILD SUCCESSFUL`을 출력한다.

- [ ] **Step 5: Query DAO 변경 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application/WorkspaceQueryDao.kt src/main/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoImpl.kt src/test/kotlin/com/heymoa/workspace/infra/persistence/WorkspaceQueryDaoIT.kt
git commit -m "feat: 워크스페이스 상세 조회 쿼리 추가"
```

### Task 2: 단일 기능 상세 조회 Service

**Files:**
- Create: `src/test/kotlin/com/heymoa/workspace/application/GetWorkspaceServiceTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceService.kt`

**Interfaces:**
- Consumes: Task 1의 `WorkspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceSummaryProjection?`
- Produces: `GetWorkspaceService.invoke(userId: String, workspaceId: String): WorkspaceSummaryProjection`

- [ ] **Step 1: 상세 조회 성공과 찾을 수 없음 분기 단위 테스트 작성**

`GetWorkspaceServiceTest.kt`를 다음 내용으로 생성한다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify

class GetWorkspaceServiceTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AC"
        val workspaceId = "0HZX2K7M9Q4AB"

        describe("워크스페이스 상세 정보를 조회하면") {
            it("멤버에게 조회 결과를 반환한다") {
                val workspaceQueryDao = mockk<WorkspaceQueryDao>()
                val service = GetWorkspaceService(workspaceQueryDao)
                val projection = WorkspaceSummaryProjection(
                    workspaceId = workspaceId,
                    name = "제품팀",
                    description = "회의 기록",
                    role = WorkspaceMemberRole.MEMBER,
                    isDefault = false,
                )
                every {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                } returns projection

                service(userId, workspaceId) shouldBe projection

                verify(exactly = 1) {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                }
            }

            it("조회 결과가 없으면 워크스페이스를 찾을 수 없는 것으로 처리한다") {
                val workspaceQueryDao = mockk<WorkspaceQueryDao>()
                val service = GetWorkspaceService(workspaceQueryDao)
                every {
                    workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
                } returns null

                shouldThrow<WorkspaceNotFoundException> {
                    service(userId, workspaceId)
                }
            }
        }
    })
```

- [ ] **Step 2: 단위 테스트가 기존 Service 계약 때문에 실패하는지 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.application.GetWorkspaceServiceTest'
```

Expected: 기존 `GetWorkspaceService`가 `WorkspaceRepository`를 요구하고 인자 하나만 받으므로 Kotlin test compilation이 type mismatch 또는 too many arguments 오류로 실패한다.

- [ ] **Step 3: Query DAO 기반 상세 조회 Service 구현**

`GetWorkspaceService.kt`를 다음과 같이 변경한다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceService(private val workspaceQueryDao: WorkspaceQueryDao) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): WorkspaceSummaryProjection =
        workspaceQueryDao.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
}
```

- [ ] **Step 4: Service 단위 테스트 통과 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.application.GetWorkspaceServiceTest'
```

Expected: 두 Kotest 분기가 모두 PASS하고 Gradle이 `BUILD SUCCESSFUL`을 출력한다.

- [ ] **Step 5: Service 변경 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application/GetWorkspaceService.kt src/test/kotlin/com/heymoa/workspace/application/GetWorkspaceServiceTest.kt
git commit -m "feat: 워크스페이스 상세 조회 서비스 구현"
```

### Task 3: 워크스페이스 상세 HTTP API와 계약 검증

**Files:**
- Modify: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceResponse.kt`

**Interfaces:**
- Consumes: Task 2의 `GetWorkspaceService.invoke(userId: String, workspaceId: String): WorkspaceSummaryProjection`
- Produces: `GET /v1/workspaces/{workspaceId}` → `AppResponse<WorkspaceResponse>`

- [ ] **Step 1: 상세 API 성공 및 보안·검증 분기 E2E 테스트 작성**

`WorkspaceControllerE2eTest`에 다음 테스트들을 추가한다.

```kotlin
@Test
fun `멤버는 워크스페이스 상세 정보를 조회한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val targetWorkspace = saveWorkspace("제품팀", "회의 기록")
    val member = saveUser("멤버", "get-detail@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, member, WorkspaceMemberRole.ADMIN)
    saveMember(targetWorkspace, member, WorkspaceMemberRole.MEMBER)

    given()
        .cookie(cookieName(), accessToken(member))
        .get("/v1/workspaces/${targetWorkspace.id}")
        .then()
        .statusCode(200)
        .body("data.size()", equalTo(5))
        .body("data.workspaceId", equalTo(targetWorkspace.id))
        .body("data.name", equalTo("제품팀"))
        .body("data.description", equalTo("회의 기록"))
        .body("data.role", equalTo("MEMBER"))
        .body("data.isDefault", equalTo(false))
}

@Test
fun `비멤버에게 상세 조회로 워크스페이스 존재를 숨긴다`() {
    val workspace = saveWorkspace("제품팀")
    val outsiderWorkspace = saveWorkspace("외부 사용자 기본")
    val outsider = saveUser("외부 사용자", "get-detail-outsider@example.com", outsiderWorkspace)
    saveMember(outsiderWorkspace, outsider, WorkspaceMemberRole.ADMIN)

    given()
        .cookie(cookieName(), accessToken(outsider))
        .get("/v1/workspaces/${workspace.id}")
        .then()
        .statusCode(404)
        .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
}

@Test
fun `존재하지 않는 워크스페이스 상세 조회는 찾을 수 없음으로 처리한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "get-detail-missing@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

    given()
        .cookie(cookieName(), accessToken(user))
        .get("/v1/workspaces/0HZX2K7M9Q4ZZ")
        .then()
        .statusCode(404)
        .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
}

@Test
fun `잘못된 길이의 워크스페이스 ID를 거부한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "get-detail-invalid@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

    given()
        .cookie(cookieName(), accessToken(user))
        .get("/v1/workspaces/short")
        .then()
        .statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))
}

@Test
fun `인증하지 않은 사용자는 워크스페이스 상세 정보를 조회할 수 없다`() {
    given()
        .get("/v1/workspaces/0HZX2K7M9Q4ZZ")
        .then()
        .statusCode(401)
        .body("error.code", equalTo("UNAUTHORIZED"))
}
```

- [ ] **Step 2: E2E 테스트가 endpoint 부재로 실패하는지 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.presentation.api.WorkspaceControllerE2eTest'
```

Expected: 신규 인증 성공 시나리오가 `GET /v1/workspaces/{workspaceId}` handler 부재로 기대한 `200` 대신 `405 Method Not Allowed`를 받아 FAIL한다.

- [ ] **Step 3: Controller에 상세 endpoint와 OpenAPI 계약 추가**

`WorkspaceController.kt`에 다음 import를 추가한다.

```kotlin
import com.heymoa.workspace.application.GetWorkspaceService
import jakarta.validation.constraints.Size
```

생성자에 상세 Service 의존성을 추가한다.

```kotlin
class WorkspaceController(
    private val createWorkspaceService: CreateWorkspaceService,
    private val getWorkspacesService: GetWorkspacesService,
    private val getWorkspaceService: GetWorkspaceService,
    private val changeDefaultWorkspaceService: ChangeDefaultWorkspaceService,
    private val updateWorkspaceService: UpdateWorkspaceService,
) {
```

목록 endpoint 다음에 상세 endpoint를 추가한다.

```kotlin
@GetMapping("/v1/workspaces/{workspaceId}")
@Operation(summary = "워크스페이스 상세 조회")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(
    value = [
        ApiResponse(responseCode = "200", description = "워크스페이스 상세 조회 성공", useReturnTypeSchema = true),
        ApiResponse(responseCode = "400", description = "잘못된 워크스페이스 ID"),
        ApiResponse(responseCode = "401", description = "인증 필요"),
        ApiResponse(responseCode = "404", description = "참여 워크스페이스를 찾을 수 없음"),
    ],
)
fun getWorkspace(
    @Parameter(hidden = true)
    @AuthenticationPrincipal principal: UserPrincipal,
    @PathVariable @Size(min = 13, max = 13) workspaceId: String,
): ResponseEntity<AppResponse<WorkspaceResponse>> {
    val workspace = getWorkspaceService(principal.userId, workspaceId)
    return ResponseEntity.ok(AppResponse.success(WorkspaceResponse.from(workspace)))
}
```

- [ ] **Step 4: 공용 응답 DTO의 OpenAPI 설명을 범용화**

`WorkspaceResponse.kt`의 클래스 Schema 설명만 다음과 같이 변경하고 필드와 변환 함수는 유지한다.

```kotlin
@Schema(description = "워크스페이스 정보")
data class WorkspaceResponse(
```

- [ ] **Step 5: 상세 API의 전체 E2E 분기 통과 확인**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.presentation.api.WorkspaceControllerE2eTest'
```

Expected: 기존 Workspace Controller 시나리오와 신규 상세 조회의 `200`, `400`, `401`, `404` 시나리오가 모두 PASS하고 Gradle이 `BUILD SUCCESSFUL`을 출력한다.

- [ ] **Step 6: 전체 회귀 테스트와 포맷 검사**

Run:

```bash
./gradlew test spotlessCheck
```

Expected: 전체 테스트와 ktlint 기반 Spotless 검사가 통과하고 Gradle이 `BUILD SUCCESSFUL`을 출력한다.

- [ ] **Step 7: HTTP API 변경 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt src/main/kotlin/com/heymoa/workspace/presentation/api/dto/WorkspaceResponse.kt src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt
git commit -m "feat: 워크스페이스 상세 조회 API 구현"
```
