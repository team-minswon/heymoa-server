package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.SendNoteResultMailService
import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.infra.persistence.NoteResultMailJpaRepository
import com.heymoa.shared.infra.NoteResultMailRateLimitProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class InternalNoteResultMailControllerApiTest(
    private val fixtures: Fixtures,
    private val sendNoteResultMail: SendNoteResultMailService,
    private val replaceParticipants: ReplaceNoteParticipantsService,
    private val rateLimit: NoteResultMailRateLimitProperties,
    private val mails: NoteResultMailJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractApiTest() {
    @Test
    fun `멤버 지정 발송은 202 로 접수하고 응답 어디에도 이메일이 없다`() {
        val t = fixtures.liveTurn()
        val member = requireNotNull(fixtures.addMember(t.f.workspace, "받는이").id)

        val body = send(t, users(member)).statusCode(202)
            .body("data.target.kind", equalTo("RESULT_MAIL"))
            .body("data.data.status", equalTo("QUEUED"))
            .body("data.data.recipientUserIds", equalTo(listOf(member)))
            .extract().asString()

        assertThat(body).doesNotContain("@")
        assertThat(mails.count()).isEqualTo(1L)
        assertThat(outboxCount(NoteOutboxEvent.NOTE_RESULT_MAIL_REQUESTED)).isEqualTo(1)
    }

    @Test
    fun `멤버가 아닌 userId 가 섞이면 전부 거절하고 아무것도 접수하지 않는다`() {
        val t = fixtures.liveTurn()
        val member = requireNotNull(fixtures.addMember(t.f.workspace, "받는이").id)
        val outsider = requireNotNull(fixtures.user("외부인").id)

        send(t, users(member, outsider)).statusCode(400).body("error.code", equalTo("NOT_WORKSPACE_MEMBER"))

        assertThat(mails.count()).isZero()
    }

    @Test
    fun `회의 전체 발송은 명단이 같으면 접수한다`() {
        val t = fixtures.liveTurn()
        val member = requireNotNull(fixtures.addMember(t.f.workspace, "받는이").id)
        replaceParticipants(ReplaceNoteParticipantsCommand(t.userId, t.f.noteId, listOf(t.userId, member)))

        send(t, participants(t.userId, member)).statusCode(202)
            .body("data.data.recipientUserIds", containsInAnyOrder(t.userId, member))
    }

    @Test
    fun `회의 전체 발송은 명단이 expectedUserIds 와 다르면 거절한다`() {
        val t = fixtures.liveTurn()
        val member = requireNotNull(fixtures.addMember(t.f.workspace, "받는이").id)
        replaceParticipants(ReplaceNoteParticipantsCommand(t.userId, t.f.noteId, listOf(t.userId, member)))

        send(t, participants(t.userId)).statusCode(409).body("error.code", equalTo("NOTE_PARTICIPANTS_CONFLICT"))

        assertThat(mails.count()).isZero()
    }

    @Test
    fun `하루 한도를 넘긴 31번째 발송은 429 다`() {
        val t = fixtures.liveTurn()
        val member = requireNotNull(fixtures.addMember(t.f.workspace, "받는이").id)
        repeat(rateLimit.perRequester) {
            sendNoteResultMail(
                SendNoteResultMailCommand(
                    t.userId,
                    t.f.noteId,
                    NoteResultMailAudience.Users(listOf(member)),
                    "제목",
                    "본문",
                ),
            )
        }

        send(t, users(member)).statusCode(429).body("error.code", equalTo("NOTE_RESULT_MAIL_RATE_LIMITED"))

        assertThat(mails.count()).isEqualTo(rateLimit.perRequester.toLong())
    }

    private fun users(vararg ids: String) = """{"type":"USERS","userIds":[${ids.joinToString(",") { "\"$it\"" }}]}"""

    private fun participants(vararg ids: String) =
        """{"type":"NOTE_PARTICIPANTS","expectedUserIds":[${ids.joinToString(",") { "\"$it\"" }}]}"""

    private fun send(t: LiveTurn, audience: String): ValidatableResponse {
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_RESULT_MAIL_SEND)
        return given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .body("""{"audience":$audience,"subject":"회의 결과","body":"결정 사항을 공유합니다."}""")
            .post("/internal/v1/notes/{noteId}/result-mails", t.f.noteId)
            .then()
    }

    private fun outboxCount(eventType: NoteOutboxEvent) = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM outbox_events WHERE event_type = ?",
        Int::class.java,
        eventType.name,
    )
}
