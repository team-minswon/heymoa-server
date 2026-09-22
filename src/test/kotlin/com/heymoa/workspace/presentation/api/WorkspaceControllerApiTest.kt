package com.heymoa.workspace.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.hasItems
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

class WorkspaceControllerApiTest(
    private val fixtures: Fixtures,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) : AbstractApiTest() {
    @Test
    fun `인증 사용자는 워크스페이스를 추가 생성한다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        val workspaceId =
            given()
                .cookie(cookieName(), accessToken(user))
                .body(mapOf("name" to " 제품팀 ", "description" to " 회의 기록 "))
                .post("/v1/workspaces")
                .then()
                .statusCode(201)
                .body("data.name", equalTo("제품팀"))
                .body("data.description", equalTo("회의 기록"))
                .body("data.role", equalTo("ADMIN"))
                .extract()
                .path<String>("data.workspaceId")

        assertThat(workspaceId).hasSize(13)
        val createdWorkspace = workspaceJpaRepository.findById(workspaceId).orElseThrow()
        val createdMember =
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                workspaceId,
                requireNotNull(user.id),
            )
        assertThat(createdWorkspace.name).isEqualTo("제품팀")
        assertThat(createdMember).isNotNull
        assertThat(createdMember?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    }

    /**
     * ★ **상한을 DTO 가 막는다.** 도메인 `require` 만 막던 시절엔 이 요청이 예외 핸들러를 타고
     * 400 이 됐다 — 신뢰 경계를 지나 불변식 가드가 사용자 입력을 거르는 자리였다(APP-665).
     * DTO 가 막으면 어느 필드가 문제인지도 함께 나간다.
     */
    @Test
    fun `이름이 상한을 넘으면 DTO 가 막는다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf("name" to "가".repeat(Workspace.MAX_NAME_LENGTH + 1)))
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    @Test
    fun `설명이 상한을 넘으면 DTO 가 막는다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf("name" to "제품팀", "description" to "가".repeat(Workspace.MAX_DESCRIPTION_LENGTH + 1)))
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    /**
     * NBSP 는 Java 의 `isBlank()` 가 공백으로 안 봐서 `@NotBlank` 를 통과한다. 도메인의
     * `singleLine` 은 Kotlin `trim()` 이라 지운다 — 그 틈으로 들어오던 값이다.
     */
    @Test
    fun `이름이 줄바꿈 없는 공백뿐이면 DTO 가 막는다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(mapOf("name" to "\u00A0\u00A0"))
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
    }

    /** 배선까지 올려서 본다. 단위 검사는 핸들러를 직접 부르므로 실제 검증 결과가 실리는지는 못 본다. */
    @Test
    fun `이름과 설명이 동시에 틀리면 두 칸을 모두 알려준다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .body(
                mapOf(
                    "name" to "가".repeat(Workspace.MAX_NAME_LENGTH + 1),
                    "description" to "나".repeat(Workspace.MAX_DESCRIPTION_LENGTH + 1),
                ),
            )
            .post("/v1/workspaces")
            .then()
            .statusCode(400)
            .body("error.details.size()", equalTo(2))
            .body("error.details.field", hasItems("name", "description"))
            .body("error.details.message", everyItem(equalTo("길이가 상한을 넘습니다.")))
    }

    @Test
    fun `설명을 생략하거나 공백으로 입력하면 null로 생성한다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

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
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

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
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)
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
    fun `참여 워크스페이스 목록을 합류한 순서로 조회한다`() {
        val firstJoined = fixtures.workspace("먼저 합류한 워크스페이스")
        val laterJoined = fixtures.workspace("나중에 합류한 워크스페이스", "회의 기록")
        val user = fixtures.user("홍길동")
        fixtures.member(firstJoined, user, WorkspaceMemberRole.ADMIN)
        fixtures.member(laterJoined, user, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/workspaces")
            .then()
            .statusCode(200)
            .body("data.workspaces[0].workspaceId", equalTo(firstJoined.id))
            .body("data.workspaces[0].role", equalTo("ADMIN"))
            .body("data.workspaces[1].workspaceId", equalTo(laterJoined.id))
    }

    @Test
    fun `멤버는 워크스페이스 상세 정보를 조회한다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val targetWorkspace = fixtures.workspace("제품팀", "회의 기록")
        val member = fixtures.user("멤버")
        fixtures.member(myWorkspace, member, WorkspaceMemberRole.ADMIN)
        fixtures.member(targetWorkspace, member, WorkspaceMemberRole.MEMBER)

        given()
            .cookie(cookieName(), accessToken(member))
            .get("/v1/workspaces/${targetWorkspace.id}")
            .then()
            .statusCode(200)
            .body("data.size()", equalTo(4))
            .body("data.workspaceId", equalTo(targetWorkspace.id))
            .body("data.name", equalTo("제품팀"))
            .body("data.description", equalTo("회의 기록"))
            .body("data.role", equalTo("MEMBER"))
    }

    @Test
    fun `비멤버에게 상세 조회로 워크스페이스 존재를 숨긴다`() {
        val workspace = fixtures.workspace("제품팀")
        val outsiderWorkspace = fixtures.workspace("외부 사용자 워크스페이스")
        val outsider = fixtures.user("외부 사용자")
        fixtures.member(outsiderWorkspace, outsider, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(outsider))
            .get("/v1/workspaces/${workspace.id}")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `존재하지 않는 워크스페이스 상세 조회는 찾을 수 없음으로 처리한다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/workspaces/0HZX2K7M9Q4ZZ")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `형식이 아닌 워크스페이스 ID는 못 찾는다`() {
        val myWorkspace = fixtures.workspace("내 워크스페이스")
        val user = fixtures.user("홍길동")
        fixtures.member(myWorkspace, user, WorkspaceMemberRole.ADMIN)

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/workspaces/short")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `ADMIN은 워크스페이스 정보를 변경한다`() {
        val workspace = fixtures.workspace("기존 이름")
        val admin = fixtures.user("관리자")
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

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
    fun `MEMBER는 워크스페이스 정보를 변경할 수 없다`() {
        val workspace = fixtures.workspace("기존 이름")
        val member = fixtures.user("멤버")
        fixtures.member(workspace, member, WorkspaceMemberRole.MEMBER)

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
        val workspace = fixtures.workspace("기존 이름")
        val outsiderWorkspace = fixtures.workspace("외부 사용자 워크스페이스")
        val outsider = fixtures.user("외부 사용자")
        fixtures.member(outsiderWorkspace, outsider, WorkspaceMemberRole.ADMIN)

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
        val workspace = fixtures.workspace("기존 이름")
        val admin = fixtures.user("관리자")
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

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
        val workspace = fixtures.workspace("기존 이름")
        val admin = fixtures.user("관리자")
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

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
        val workspace = fixtures.workspace("기존 이름")
        val admin = fixtures.user("관리자")
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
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

    private fun createWorkspace(user: User, name: String): String = given()
        .cookie(cookieName(), accessToken(user))
        .body(mapOf("name" to name))
        .post("/v1/workspaces")
        .then()
        .statusCode(201)
        .extract()
        .path<String>("data.workspaceId")
}
