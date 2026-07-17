package com.heymoa.workspace.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

class WorkspaceControllerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `인증 사용자는 워크스페이스를 추가 생성한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val user = saveUser("홍길동", "create@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

        val workspaceId =
            given()
                .cookie(cookieName(), accessToken(user))
                .body(mapOf("name" to " 제품팀 ", "description" to " 회의 기록 "))
                .post("/v1/workspaces")
                .then()
                .statusCode(201)
                .body("data.name", equalTo("제품팀"))
                .body("data.description", equalTo("회의 기록"))
                .body("data.role", equalTo("OWNER"))
                .body("data.isDefault", equalTo(false))
                .extract()
                .path<String>("data.workspaceId")

        assertThat(workspaceId).hasSize(13)
        val createdWorkspace = workspaceJpaRepository.findById(workspaceId).orElseThrow()
        val createdMember =
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                workspaceId,
                requireNotNull(user.id),
            )
        val unchangedUser = userJpaRepository.findById(requireNotNull(user.id)).orElseThrow()
        assertThat(createdWorkspace.name).isEqualTo("제품팀")
        assertThat(createdMember).isNotNull
        assertThat(createdMember?.role).isEqualTo(WorkspaceMemberRole.OWNER)
        assertThat(unchangedUser.defaultWorkspaceId).isEqualTo(defaultWorkspace.id)
    }

    @Test
    fun `기본 워크스페이스가 없는 사용자의 첫 워크스페이스를 기본값으로 생성한다`() {
        val user = saveUser("홍길동", "first-workspace@example.com", null)

        val workspaceId =
            given()
                .cookie(cookieName(), accessToken(user))
                .body(mapOf("name" to "첫 워크스페이스"))
                .post("/v1/workspaces")
                .then()
                .statusCode(201)
                .body("data.role", equalTo("OWNER"))
                .body("data.isDefault", equalTo(true))
                .extract()
                .path<String>("data.workspaceId")

        val savedUser = userJpaRepository.findById(requireNotNull(user.id)).orElseThrow()
        val savedMember = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
            workspaceId,
            requireNotNull(user.id),
        )
        assertThat(savedUser.defaultWorkspaceId).isEqualTo(workspaceId)
        assertThat(savedMember?.role).isEqualTo(WorkspaceMemberRole.OWNER)
    }

    @Test
    fun `설명을 생략하거나 공백으로 입력하면 null로 생성한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val user = saveUser("홍길동", "nullable-description@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)

        val omittedDescriptionId =
            given()
                .cookie(cookieName(), accessToken(user))
                .body(mapOf("name" to "설명 생략"))
                .post("/v1/workspaces")
                .then()
                .statusCode(201)
                .body("data.description", nullValue())
                .extract()
                .path<String>("data.workspaceId")
        val blankDescriptionId =
            given()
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
            .body(emptyMap<String, Any?>())
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf<String, Any?>("name" to null))
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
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

    @Test
    fun `참여 워크스페이스 목록을 기본값 우선으로 조회한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val otherWorkspace = saveWorkspace("다른 워크스페이스", "회의 기록")
        val user = saveUser("홍길동", "list@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)
        saveMember(otherWorkspace, user, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/workspaces")
            .then()
            .statusCode(200)
            .body("data.workspaces[0].workspaceId", equalTo(defaultWorkspace.id))
            .body("data.workspaces[0].role", equalTo("ADMIN"))
            .body("data.workspaces[0].isDefault", equalTo(true))
            .body("data.workspaces[1].workspaceId", equalTo(otherWorkspace.id))
    }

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

    @Test
    fun `참여 워크스페이스를 기본값으로 변경한다`() {
        val defaultWorkspace = saveWorkspace("기본 워크스페이스")
        val otherWorkspace = saveWorkspace("다른 워크스페이스")
        val user = saveUser("홍길동", "default@example.com", defaultWorkspace)
        saveMember(defaultWorkspace, user, WorkspaceMemberRole.ADMIN)
        saveMember(otherWorkspace, user, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf("workspaceId" to otherWorkspace.id))
            .put("/v1/users/me/default-workspace")
            .then()
            .statusCode(200)
            .body("data.workspaceId", equalTo(otherWorkspace.id))
    }

    @Test
    fun `ADMIN은 워크스페이스 정보를 변경한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "admin@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to "제품팀", "description" to "회의 기록"))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo("제품팀"))
            .body("data.description", equalTo("회의 기록"))
    }

    @Test
    fun `OWNER는 워크스페이스 정보를 변경한다`() {
        val workspace = saveWorkspace("기존 이름")
        val owner = saveUser("소유자", "owner-update@example.com", workspace)
        saveMember(workspace, owner, WorkspaceMemberRole.OWNER)

        given()
            .cookie(cookieName(), accessToken(owner))
            .body(mapOf("name" to "소유자 제품팀", "description" to "소유자가 변경"))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo("소유자 제품팀"))
            .body("data.description", equalTo("소유자가 변경"))
    }

    @Test
    fun `MEMBER는 워크스페이스 정보를 변경할 수 없다`() {
        val workspace = saveWorkspace("기존 이름")
        val member = saveUser("멤버", "member@example.com", workspace)
        saveMember(workspace, member, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(member))
            .body(mapOf<String, Any?>("name" to "제품팀", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
    }

    @Test
    fun `비멤버에게 워크스페이스 존재를 숨긴다`() {
        val workspace = saveWorkspace("기존 이름")
        val outsiderWorkspace = saveWorkspace("외부 사용자 기본")
        val outsider = saveUser("외부 사용자", "outsider@example.com", outsiderWorkspace)
        saveMember(outsiderWorkspace, outsider, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(outsider))
            .body(mapOf<String, Any?>("name" to "제품팀", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `빈 워크스페이스 이름을 거부한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "blank-name@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf<String, Any?>("name" to "   ", "description" to null))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `천 자를 넘는 워크스페이스 설명을 거부한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "long-description@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to "제품팀", "description" to "가".repeat(1_001)))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `공백 제거 후 길이 제한 이내인 워크스페이스 정보를 허용한다`() {
        val workspace = saveWorkspace("기존 이름")
        val admin = saveUser("관리자", "trimmed-boundary@example.com", workspace)
        saveMember(workspace, admin, WorkspaceMemberRole.ADMIN)
        val name = "가".repeat(100)
        val description = "나".repeat(1_000)

        given()
            .cookie(cookieName(), accessToken(admin))
            .body(mapOf("name" to " $name ", "description" to " $description "))
            .put("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(200)
            .body("data.name", equalTo(name))
            .body("data.description", equalTo(description))
    }

    private fun saveWorkspace(name: String, description: String? = null): Workspace =
        workspaceJpaRepository.saveAndFlush(Workspace.create(name, description))

    private fun saveUser(name: String, email: String, defaultWorkspace: Workspace?): User =
        userJpaRepository.saveAndFlush(
            User(name, email, null, defaultWorkspace?.id),
        )

    private fun saveMember(workspace: Workspace, user: User, role: WorkspaceMemberRole) {
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), role),
        )
    }

    private fun createWorkspace(user: User, name: String): String = given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to name))
        .post("/v1/workspaces")
        .then()
        .statusCode(201)
        .extract()
        .path<String>("data.workspaceId")

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name
}
