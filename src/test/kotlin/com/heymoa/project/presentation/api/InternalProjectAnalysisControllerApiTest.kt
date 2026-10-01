package com.heymoa.project.presentation.api

import com.heymoa.project.application.CaptureProjectSummaryRequestService
import com.heymoa.project.application.DeleteProjectService
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InternalProjectAnalysisControllerApiTest(
    private val capture: CaptureProjectSummaryRequestService,
    private val deleteProject: DeleteProjectService,
    private val fixtures: Fixtures,
) : AbstractApiTest() {
    @Test
    fun `보관한 요청 본문을 한 글자도 바꾸지 않고 돌려준다`() {
        val f = fixtures.memberWithNote()
        val id = TestTsid.of("project-body-get")
        val body = capture(f.userId, f.workspaceId, f.projectId, id, 0, 0)

        val response = get(id).then().statusCode(200).contentType("application/json").extract().asString()

        assertThat(response).isEqualTo(body)
    }

    @Test
    fun `없는 요청은 404다`() {
        get(TestTsid.of("project-missing")).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo(NOT_FOUND) }
    }

    @Test
    fun `같은 프로젝트에 새 요청이 보관되면 옛 요청 본문은 404이고 새 요청 본문은 준다`() {
        val f = fixtures.memberWithNote()
        val old = TestTsid.of("project-body-superseded")
        val new = TestTsid.of("project-body-superseding")
        capture(f.userId, f.workspaceId, f.projectId, old, 0, 0)
        fixtures.description(f.projectId, "바뀐 설명")
        val newBody = capture(f.userId, f.workspaceId, f.projectId, new, 1, 0)

        get(old).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo(NOT_FOUND) }
        assertThat(get(new).then().statusCode(200).extract().asString()).isEqualTo(newBody)
    }

    @Test
    fun `다른 프로젝트의 새 요청은 밀림으로 치지 않는다`() {
        val a = fixtures.memberWithNote()
        val b = fixtures.memberWithNote()
        val first = TestTsid.of("project-body-a")
        val body = capture(a.userId, a.workspaceId, a.projectId, first, 0, 0)
        capture(b.userId, b.workspaceId, b.projectId, TestTsid.of("project-body-b"), 0, 0)

        assertThat(get(first).then().statusCode(200).extract().asString()).isEqualTo(body)
    }

    @Test
    fun `프로젝트를 지우면 그 프로젝트의 요청 본문은 404다`() {
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        fixtures.member(workspace, user, WorkspaceMemberRole.ADMIN)
        val projectId = requireNotNull(fixtures.project(workspace).id)
        val userId = requireNotNull(user.id)
        val workspaceId = requireNotNull(workspace.id)
        val id = TestTsid.of("project-body-deleted")
        capture(userId, workspaceId, projectId, id, 0, 0)

        deleteProject(userId, workspaceId, projectId)

        get(id).then().statusCode(404)
            .extract().path<String>("error.code").let { assertThat(it).isEqualTo(NOT_FOUND) }
    }

    private fun get(requestId: String) = given().header("X-Internal-Token", "test-internal-token")
        .get("/internal/v1/project-analyses/$requestId")

    private companion object {
        const val NOT_FOUND = "PROJECT_ANALYSIS_REQUEST_NOT_FOUND"
    }
}
