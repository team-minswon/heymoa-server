package com.heymoa.project.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.Test

class ProjectTaskControllerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    @Test
    fun `워크스페이스 할 일 목록은 프로젝트를 가로질러 멤버에게만 보인다`() {
        val fixture = fixtures.memberWithNote()
        val secondProject = fixtures.project(fixture.workspace, "운영")
        fixtures.task(requireNotNull(fixture.project.id), "배포 체크리스트")
        fixtures.task(requireNotNull(secondProject.id), "알람 정리")
        val outsider = fixtures.user("외부인")
        val path = "/v1/workspaces/${fixture.workspace.id}/tasks"

        given().cookie(cookieName(), accessToken(fixture.user))
            .get(path)
            .then().statusCode(200)
            .body("data.tasks.size()", equalTo(2))
            .body("data.tasks.content", hasItems("배포 체크리스트", "알람 정리"))
            .body("data.tasks.projectName", hasItems(fixture.project.name, secondProject.name))

        given().cookie(cookieName(), accessToken(outsider))
            .get(path)
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }
}
