# Additional Workspace Creation API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 인증 사용자가 기존 기본 워크스페이스를 유지하면서 새 워크스페이스와 자신의 `ADMIN` 멤버십을 원자적으로 생성하는 `POST /v1/workspaces` API를 구현한다.

**Architecture:** `CreateWorkspaceService`가 `WorkspaceRepository`와 `WorkspaceMemberRepository`를 직접 조율하며 다른 Service나 신규 Handler를 호출하지 않는다. Controller는 presentation 요청을 application Command로 변환하고 Result를 전용 Response로 변환한다. Workspace와 멤버십 저장은 하나의 Spring 트랜잭션으로 묶는다.

**Tech Stack:** Kotlin 2.3.21, Java 21, Spring Boot 3.5.16, Spring MVC, Spring Security, Spring Data JPA, PostgreSQL 18.4 Testcontainers, Kotest 6.1.3, MockK 1.14.9, SpringMockK 4.0.2, JUnit 5, AssertJ, RestAssured 5.5.7, springdoc-openapi 2.8.17

## Global Constraints

- 각 Service는 하나의 유스케이스만 담당하며 이름은 동사형 접두어와 `Service` 접미사를 사용한다.
- `Service -> Service` 직접 호출을 만들지 않는다.
- 이번 기능만을 위한 Handler, UseCase 인터페이스, JPA 객체 연관관계, DB migration을 추가하지 않는다.
- 외부 Workspace 식별자는 13자리 TSID `String`으로 반환한다.
- API 요청·응답 DTO와 OpenAPI 어노테이션은 presentation 계층에만 둔다.
- application Result나 domain 객체를 API 응답으로 직접 노출하지 않는다.
- 생성자는 새 Workspace의 `ADMIN` 멤버가 되며 기존 `User.defaultWorkspaceId`는 변경하지 않는다.
- Workspace 이름 중복과 반복 생성을 허용하고 생성 개수 제한 및 멱등성 키를 도입하지 않는다.
- 이름은 정규화 후 1~100자, 설명은 정규화 후 최대 1,000자이며 빈 설명은 `null`로 저장한다.
- 단위 테스트는 Kotest `DescribeSpec`과 MockK, 통합/E2E 테스트는 JUnit 5와 AssertJ를 사용한다.
- 통합 테스트는 `AbstractIntegrationTest`, E2E 테스트는 `AbstractE2eTest`를 확장한다.
- 모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다.

---

## File Structure

### 새 파일

- `src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceCommand.kt`: 인증 사용자와 생성 입력을 Service에 전달한다.
- `src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceResult.kt`: 생성된 Workspace와 멤버십 결과를 Controller에 전달한다.
- `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt`: Workspace와 생성자의 `ADMIN` 멤버십을 생성한다.
- `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceRequest.kt`: 생성 API 요청 계약과 공백 이름 검증을 정의한다.
- `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceResponse.kt`: 생성 API 외부 응답 계약을 정의한다.
- `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceTest.kt`: 저장 조율과 반환 결과를 단위 검증한다.
- `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceIT.kt`: 멤버십 저장 실패 시 Workspace 롤백을 실제 PostgreSQL로 검증한다.

### 수정 파일

- `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt:3-106`: 생성 Service 주입과 `POST /v1/workspaces` endpoint를 추가한다.
- `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt:3-172`: 생성 정상 흐름, 정규화, 중복, 검증 실패, 인증 실패를 검증한다.

## Task 1: Workspace 생성 application 유스케이스

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceCommand.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceResult.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt`
- Test: `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceTest.kt`

**Interfaces:**
- Consumes: `Workspace.create(name: String, description: String?): Workspace`, `WorkspaceRepository.save(workspace: Workspace): Workspace`, `WorkspaceMemberRepository.save(workspaceMember: WorkspaceMember): WorkspaceMember`
- Produces: `CreateWorkspaceService.invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult`
- Produces: `CreateWorkspaceCommand(userId: String, name: String, description: String?)`
- Produces: `CreateWorkspaceResult(workspaceId: String, name: String, description: String?, role: WorkspaceMemberRole, isDefault: Boolean)`

- [ ] **Step 1: 저장 조율과 반환 계약을 표현하는 실패 단위 테스트 작성**

`src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceTest.kt`를 다음 내용으로 생성한다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot

class CreateWorkspaceServiceTest :
    DescribeSpec({
        describe("워크스페이스를 추가 생성하면") {
            it("워크스페이스와 생성자의 ADMIN 멤버십을 저장한다") {
                val workspaceRepository = mockk<WorkspaceRepository>()
                val workspaceMemberRepository = mockk<WorkspaceMemberRepository>()
                val service = CreateWorkspaceService(workspaceRepository, workspaceMemberRepository)
                val command = CreateWorkspaceCommand(
                    userId = "0HZX2K7M9Q4AC",
                    name = " 제품팀 ",
                    description = " 회의 기록 ",
                )
                val workspaceSlot = slot<Workspace>()
                val memberSlot = slot<WorkspaceMember>()
                val savedWorkspace = mockk<Workspace> {
                    every { id } returns "0HZX2K7M9Q4AB"
                    every { name } returns "제품팀"
                    every { description } returns "회의 기록"
                }
                every { workspaceRepository.save(capture(workspaceSlot)) } returns savedWorkspace
                every { workspaceMemberRepository.save(capture(memberSlot)) } answers { firstArg() }

                val result = service(command)

                workspaceSlot.captured.name shouldBe "제품팀"
                workspaceSlot.captured.description shouldBe "회의 기록"
                memberSlot.captured.workspaceId shouldBe "0HZX2K7M9Q4AB"
                memberSlot.captured.userId shouldBe command.userId
                memberSlot.captured.role shouldBe WorkspaceMemberRole.ADMIN
                result.workspaceId shouldBe "0HZX2K7M9Q4AB"
                result.name shouldBe "제품팀"
                result.description shouldBe "회의 기록"
                result.role shouldBe WorkspaceMemberRole.ADMIN
                result.isDefault shouldBe false
            }
        }
    })
```

- [ ] **Step 2: 단위 테스트가 타입 부재로 실패하는지 확인**

Run:

```bash
./gradlew test --tests '*CreateWorkspaceServiceTest'
```

Expected: 컴파일 단계에서 `CreateWorkspaceService`와 `CreateWorkspaceCommand`의 `Unresolved reference`로 실패한다.

- [ ] **Step 3: application Command와 Result 추가**

`src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceCommand.kt`:

```kotlin
package com.heymoa.workspace.application.dto

data class CreateWorkspaceCommand(
    val userId: String,
    val name: String,
    val description: String?,
)
```

`src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceResult.kt`:

```kotlin
package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole

data class CreateWorkspaceResult(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val isDefault: Boolean,
)
```

- [ ] **Step 4: 트랜잭션 어노테이션을 제외한 최소 Service 구현**

트랜잭션 동작은 Task 2의 실패 통합 테스트로 추가한다. `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service

@Service
class CreateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    operator fun invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult {
        val workspace = workspaceRepository.save(Workspace.create(command.name, command.description))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 없습니다." }
        val role = WorkspaceMemberRole.ADMIN
        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = workspaceId,
                userId = command.userId,
                role = role,
            ),
        )
        return CreateWorkspaceResult(
            workspaceId = workspaceId,
            name = workspace.name,
            description = workspace.description,
            role = role,
            isDefault = false,
        )
    }
}
```

- [ ] **Step 5: 단위 테스트 통과 확인**

Run:

```bash
./gradlew test --tests '*CreateWorkspaceServiceTest'
```

Expected: `CreateWorkspaceServiceTest`의 테스트 1개가 통과한다.

- [ ] **Step 6: application 유스케이스 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt \
  src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceCommand.kt \
  src/main/kotlin/com/heymoa/workspace/application/dto/CreateWorkspaceResult.kt \
  src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceTest.kt
git commit -m "feat: 워크스페이스 생성 서비스 추가"
```

## Task 2: Workspace와 멤버십 저장의 원자성

**Files:**
- Modify: `src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt:9-13`
- Test: `src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceIT.kt`

**Interfaces:**
- Consumes: Task 1의 `CreateWorkspaceService.invoke(CreateWorkspaceCommand): CreateWorkspaceResult`
- Produces: `CreateWorkspaceService.invoke` 전체를 감싸는 Spring `@Transactional` 경계

- [ ] **Step 1: 멤버십 저장 실패 시 롤백을 요구하는 통합 테스트 작성**

`src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceIT.kt`:

```kotlin
package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CreateWorkspaceServiceIT(
    private val createWorkspaceService: CreateWorkspaceService,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var workspaceMemberRepository: WorkspaceMemberRepository

    @Test
    fun `멤버십 저장이 실패하면 워크스페이스도 롤백한다`() {
        every { workspaceMemberRepository.save(any()) } throws IllegalStateException("멤버십 저장 실패")
        val command = CreateWorkspaceCommand(
            userId = "0HZX2K7M9Q4AC",
            name = "제품팀",
            description = null,
        )

        assertThatThrownBy { createWorkspaceService(command) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(workspaceJpaRepository.count()).isZero()
    }
}
```

- [ ] **Step 2: 트랜잭션 부재로 테스트가 실패하는지 확인**

Run:

```bash
./gradlew test --tests '*CreateWorkspaceServiceIT'
```

Expected: `workspaceJpaRepository.count()`가 `1`이어서 `isZero()` 검증이 실패한다.

- [ ] **Step 3: CreateWorkspaceService에 트랜잭션 경계 추가**

`src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt`를 다음 최종 내용으로 변경한다.

```kotlin
package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    @Transactional
    operator fun invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult {
        val workspace = workspaceRepository.save(Workspace.create(command.name, command.description))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 없습니다." }
        val role = WorkspaceMemberRole.ADMIN
        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = workspaceId,
                userId = command.userId,
                role = role,
            ),
        )
        return CreateWorkspaceResult(
            workspaceId = workspaceId,
            name = workspace.name,
            description = workspace.description,
            role = role,
            isDefault = false,
        )
    }
}
```

- [ ] **Step 4: 통합 테스트와 단위 테스트 통과 확인**

Run:

```bash
./gradlew test --tests '*CreateWorkspaceServiceIT' --tests '*CreateWorkspaceServiceTest'
```

Expected: 통합 테스트 1개와 단위 테스트 1개가 모두 통과한다.

- [ ] **Step 5: 트랜잭션 보장 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/application/CreateWorkspaceService.kt \
  src/test/kotlin/com/heymoa/workspace/application/CreateWorkspaceServiceIT.kt
git commit -m "test: 워크스페이스 생성 롤백 검증"
```

## Task 3: POST /v1/workspaces API와 E2E 흐름

**Files:**
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceRequest.kt`
- Create: `src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt:3-54`
- Test: `src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt:3-172`

**Interfaces:**
- Consumes: `CreateWorkspaceService.invoke(CreateWorkspaceCommand): CreateWorkspaceResult`
- Produces: `POST /v1/workspaces` with `CreateWorkspaceRequest(name: String, description: String? = null)`
- Produces: `201 AppResponse<CreateWorkspaceResponse>` with `workspaceId`, `name`, `description`, `role`, `isDefault`

- [ ] **Step 1: 생성 API의 전체 동작을 요구하는 실패 E2E 테스트 추가**

`WorkspaceControllerE2eTest.kt`에 AssertJ와 null matcher import를 추가한다.

```kotlin
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
```

클래스의 기존 테스트 앞에 다음 테스트들을 추가한다.

```kotlin
@Test
fun `인증 사용자는 워크스페이스를 추가 생성한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "create@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

    val workspaceId = given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to " 제품팀 ", "description" to " 회의 기록 "))
        .post("/v1/workspaces")
        .then()
        .statusCode(201)
        .body("data.name", equalTo("제품팀"))
        .body("data.description", equalTo("회의 기록"))
        .body("data.role", equalTo("ADMIN"))
        .body("data.isDefault", equalTo(false))
        .extract()
        .path<String>("data.workspaceId")

    assertThat(workspaceId).hasSize(13)
    val createdWorkspace = workspaceJpaRepository.findById(workspaceId).orElseThrow()
    val createdMember = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
        workspaceId,
        requireNotNull(user.id),
    )
    val unchangedUser = userJpaRepository.findById(requireNotNull(user.id)).orElseThrow()
    assertThat(createdWorkspace.name).isEqualTo("제품팀")
    assertThat(createdMember).isNotNull
    assertThat(createdMember?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    assertThat(unchangedUser.defaultWorkspaceId).isEqualTo(defaultWorkspace.id)
}

@Test
fun `설명을 생략하거나 공백으로 입력하면 null로 생성한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "nullable-description@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

    val omittedDescriptionId = given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to "설명 생략"))
        .post("/v1/workspaces")
        .then()
        .statusCode(201)
        .body("data.description", nullValue())
        .extract()
        .path<String>("data.workspaceId")
    val blankDescriptionId = given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to "공백 설명", "description" to "   "))
        .post("/v1/workspaces")
        .then()
        .statusCode(201)
        .body("data.description", nullValue())
        .extract()
        .path<String>("data.workspaceId")

    assertThat(workspaceJpaRepository.findById(omittedDescriptionId).orElseThrow().description).isNull()
    assertThat(workspaceJpaRepository.findById(blankDescriptionId).orElseThrow().description).isNull()
}

@Test
fun `같은 이름으로 여러 워크스페이스를 생성한다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "duplicate-name@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

    val firstId = createWorkspace(user, "중복 이름")
    val secondId = createWorkspace(user, "중복 이름")

    assertThat(firstId).isNotEqualTo(secondId)
    assertThat(workspaceJpaRepository.findAll().count { it.name == "중복 이름" }).isEqualTo(2)
    assertThat(
        workspaceMemberJpaRepository.findAll().count {
            it.workspaceId == firstId || it.workspaceId == secondId
        },
    ).isEqualTo(2)
}

@Test
fun `잘못된 생성 요청은 데이터를 저장하지 않는다`() {
    val defaultWorkspace = saveWorkspace("기본 워크스페이스")
    val user = saveUser("홍길동", "invalid-create@example.com", defaultWorkspace)
    saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)
    val workspaceCount = workspaceJpaRepository.count()
    val memberCount = workspaceMemberJpaRepository.count()

    given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf<String, Any?>("name" to "   ", "description" to null))
        .post("/v1/workspaces")
        .then()
        .statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))
    given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to "제품팀", "description" to "가".repeat(1_001)))
        .post("/v1/workspaces")
        .then()
        .statusCode(400)
        .body("error.code", equalTo("BAD_REQUEST"))

    assertThat(workspaceJpaRepository.count()).isEqualTo(workspaceCount)
    assertThat(workspaceMemberJpaRepository.count()).isEqualTo(memberCount)
}

@Test
fun `인증하지 않은 사용자는 워크스페이스를 생성할 수 없다`() {
    given()
        .body(mapOf("name" to "제품팀"))
        .post("/v1/workspaces")
        .then()
        .statusCode(401)
        .body("error.code", equalTo("UNAUTHORIZED"))

    assertThat(workspaceJpaRepository.count()).isZero()
    assertThat(workspaceMemberJpaRepository.count()).isZero()
}
```

클래스 하단의 `cookieName()` 위에 중복 생성 테스트용 helper를 추가한다.

```kotlin
private fun createWorkspace(user: User, name: String): String = given()
    .cookie(cookieName(), accessToken(user))
    .body(mapOf("name" to name))
    .post("/v1/workspaces")
    .then()
    .statusCode(201)
    .extract()
    .path<String>("data.workspaceId")
```

- [ ] **Step 2: endpoint 부재로 E2E 테스트가 실패하는지 확인**

Run:

```bash
./gradlew test --tests '*WorkspaceControllerE2eTest'
```

Expected: 신규 인증 성공 시나리오가 `201` 대신 `405 Method Not Allowed`를 받아 실패한다. 기존 조회·수정 테스트와 신규 미인증 `401` 테스트는 통과할 수 있다.

- [ ] **Step 3: 생성 요청 DTO 추가**

`src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceRequest.kt`:

```kotlin
package com.heymoa.workspace.presentation.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank

@Schema(description = "워크스페이스 생성 요청")
data class CreateWorkspaceRequest(
    @field:NotBlank
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true, example = "제품 회의와 인터뷰 기록")
    val description: String? = null,
)
```

길이 제한은 앞뒤 공백 제거 후 적용해야 하므로 raw JSON 문자열에 `@Size`를 붙이지 않는다. 기존 `Workspace.create`가 정규화 후 이름 1~100자와 설명 최대 1,000자를 검증하며 `IllegalArgumentException`은 전역 처리에서 `400 BAD_REQUEST`로 변환된다.

- [ ] **Step 4: 생성 응답 DTO 추가**

`src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceResponse.kt`:

```kotlin
package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "생성된 워크스페이스 정보")
data class CreateWorkspaceResponse(
    @field:Schema(description = "워크스페이스 ID", example = "0HZX2K7M9Q4AB")
    val workspaceId: String,
    @field:Schema(description = "워크스페이스 이름", example = "제품팀")
    val name: String,
    @field:Schema(description = "워크스페이스 설명", nullable = true)
    val description: String?,
    @field:Schema(description = "생성자의 역할", allowableValues = ["ADMIN"])
    val role: String,
    @field:Schema(description = "기본 워크스페이스 여부", example = "false")
    val isDefault: Boolean,
) {
    companion object {
        fun from(result: CreateWorkspaceResult): CreateWorkspaceResponse = CreateWorkspaceResponse(
            workspaceId = result.workspaceId,
            name = result.name,
            description = result.description,
            role = result.role.name,
            isDefault = result.isDefault,
        )
    }
}
```

- [ ] **Step 5: WorkspaceController에 생성 endpoint 추가**

`WorkspaceController.kt`에 다음 imports를 추가한다.

```kotlin
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceResponse
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
```

Controller 생성자의 첫 번째 의존성으로 `CreateWorkspaceService`를 추가한다.

```kotlin
class WorkspaceController(
    private val createWorkspaceService: CreateWorkspaceService,
    private val getWorkspacesService: GetWorkspacesService,
    private val changeDefaultWorkspaceService: ChangeDefaultWorkspaceService,
    private val updateWorkspaceService: UpdateWorkspaceService,
)
```

기존 `getWorkspaces` 메서드 앞에 생성 endpoint를 추가한다.

```kotlin
@PostMapping("/v1/workspaces")
@Operation(summary = "워크스페이스 생성")
@SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
@ApiResponses(
    value = [
        ApiResponse(responseCode = "201", description = "워크스페이스 생성 성공", useReturnTypeSchema = true),
        ApiResponse(responseCode = "400", description = "잘못된 이름 또는 설명"),
        ApiResponse(responseCode = "401", description = "인증 필요"),
        ApiResponse(responseCode = "500", description = "서버 내부 오류"),
    ],
)
fun createWorkspace(
    @Parameter(hidden = true)
    @AuthenticationPrincipal principal: UserPrincipal,
    @Valid @RequestBody request: CreateWorkspaceRequest,
): ResponseEntity<AppResponse<CreateWorkspaceResponse>> {
    val result = createWorkspaceService(
        CreateWorkspaceCommand(
            userId = principal.userId,
            name = request.name,
            description = request.description,
        ),
    )
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(AppResponse.success(CreateWorkspaceResponse.from(result)))
}
```

- [ ] **Step 6: formatting 적용 후 Workspace E2E 전체 통과 확인**

Run:

```bash
./gradlew spotlessApply
./gradlew test --tests '*WorkspaceControllerE2eTest'
```

Expected: 기존 Workspace E2E 테스트와 신규 생성 E2E 테스트가 모두 통과한다.

- [ ] **Step 7: Workspace 관련 회귀 테스트 실행**

Run:

```bash
./gradlew test --tests 'com.heymoa.workspace.*'
```

Expected: workspace domain, application, integration, persistence, presentation 테스트가 모두 통과한다.

- [ ] **Step 8: 전체 정적 검사와 테스트 실행**

Run:

```bash
./gradlew spotlessCheck test
```

Expected: `spotlessCheck`와 전체 테스트 스위트가 성공한다.

- [ ] **Step 9: 생성 API 커밋**

```bash
git add src/main/kotlin/com/heymoa/workspace/presentation/api/WorkspaceController.kt \
  src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceRequest.kt \
  src/main/kotlin/com/heymoa/workspace/presentation/api/dto/CreateWorkspaceResponse.kt \
  src/test/kotlin/com/heymoa/workspace/presentation/api/WorkspaceControllerE2eTest.kt
git commit -m "feat: 워크스페이스 추가 생성 API 구현"
```

## Completion Evidence

구현 완료를 보고하기 전에 다음 증거를 확인한다.

- `git status --short`가 비어 있다.
- `git log -3 --oneline`에 application 유스케이스, 트랜잭션 검증, API 구현 커밋이 순서대로 보인다.
- `./gradlew spotlessCheck test`가 현재 커밋 기준으로 성공한다.
- 생성 E2E 테스트가 응답뿐 아니라 Workspace, `ADMIN` 멤버십, 기존 `defaultWorkspaceId` 유지까지 검증한다.
- `CreateWorkspaceServiceIT`가 멤버십 저장 실패 후 Workspace 행이 남지 않음을 검증한다.
