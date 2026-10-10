package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import java.time.Instant

class InternalWorkspaceAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val turns: AgentChatTurnRepository,
) : AbstractApiTest() {
    @Test
    fun `살아 있는 턴의 주인은 멤버 목록을 읽고 응답에 이메일이 없다`() {
        val t = fixtures.liveTurn()

        read(t, "members", t.userId, t.turnId)
            .statusCode(200)
            .body("data.members.userId", hasItem(t.userId))
            .body("data.members[0]", not(hasKey("email")))
    }

    @Test
    fun `끝난 턴으로는 멤버 목록을 읽지 못한다`() {
        val t = fixtures.liveTurn()
        turns.settle(t.turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        read(t, "members", t.userId, t.turnId)
            .statusCode(404)
            .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `남의 턴으로는 임시 참여자 목록을 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.addMember(t.f.workspace)

        read(t, "guests", requireNotNull(other.id), t.turnId)
            .statusCode(404)
            .body("error.code", equalTo("AGENT_CHAT_TURN_NOT_FOUND"))
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 멤버와 임시 참여자 목록은 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)

        read(t, "members", t.userId, t.turnId, other.workspaceId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))
        read(t, "guests", t.userId, t.turnId, other.workspaceId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))
    }

    private fun read(
        t: LiveTurn,
        path: String,
        requestedBy: String,
        turnId: String,
        workspaceId: String = t.workspaceId,
    ): ValidatableResponse = given().header("X-Internal-Token", "test-internal-token")
        .queryParam("requestedBy", requestedBy)
        .queryParam("turnId", turnId)
        .get("/internal/v1/workspaces/{workspaceId}/$path", workspaceId)
        .then()
}
