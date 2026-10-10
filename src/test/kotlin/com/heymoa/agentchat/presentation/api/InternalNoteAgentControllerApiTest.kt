package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.note.application.CreateNoteAgendaService
import com.heymoa.note.application.GetNoteAgendasService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import io.restassured.specification.RequestSpecification
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class InternalNoteAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val getNotes: GetNotesService,
    private val getNote: GetNoteService,
    private val getAgendas: GetNoteAgendasService,
    private val createAgenda: CreateNoteAgendaService,
    private val updateNote: UpdateNoteService,
    private val approvals: ToolApprovalRepository,
) : AbstractApiTest() {
    @Test
    fun `노트 상세 응답 어디에도 이메일 키가 없다`() {
        val t = fixtures.liveTurn()

        val body = given().header("X-Internal-Token", "test-internal-token")
            .queryParam("requestedBy", t.userId)
            .queryParam("turnId", t.turnId)
            .get("/internal/v1/notes/{noteId}", t.f.noteId)
            .then().statusCode(200)
            .extract().jsonPath().getMap<String, Any?>("data")

        assertThat(emailKeys(body)).isEmpty()
        assertThat(body).containsKey("participants")
    }

    @Test
    fun `같은 승인으로 노트 생성을 두 번 보내도 노트는 하나만 생기고 같은 응답을 받는다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE)

        val first = createNote(t, approvalId).statusCode(201).body("data.target.kind", equalTo("NOTE"))
            .extract().path<String>("data.target.id")
        val body = createNote(t, approvalId).statusCode(201).body("data.target.id", equalTo(first))
            .extract().jsonPath().getMap<String, Any?>("data")

        assertThat(
            getNotes(t.userId, t.f.projectId).notes.map {
                it.noteId
            },
        ).containsExactlyInAnyOrder(t.f.noteId, first)
        assertThat(emailKeys(body)).isEmpty()
    }

    @Test
    fun `승인 뒤 아무도 제목을 안 고쳤으면 덮은 필드가 없다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE)

        patchTitle(t, approvalId, before = t.f.note.title)
            .statusCode(200)
            .body("data.data.title", equalTo("에이전트 제목"))
            .body("data.overwritten", empty<String>())

        assertThat(getNote(t.userId, t.f.noteId).title).isEqualTo("에이전트 제목")
    }

    @Test
    fun `승인 뒤 사람이 제목을 고쳤으면 에이전트 제목으로 덮고 그 필드를 알린다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE)
        updateNote(UpdateNoteCommand(t.userId, t.f.noteId, "사람 제목"))

        patchTitle(t, approvalId, before = t.f.note.title)
            .statusCode(200)
            .body("data.data.title", equalTo("에이전트 제목"))
            .body("data.overwritten", contains("title"))

        assertThat(getNote(t.userId, t.f.noteId).title).isEqualTo("에이전트 제목")
    }

    @Test
    fun `참여자 지정 응답에 이메일 키가 없다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_PARTICIPANTS_REPLACE)

        val body = write(approvalId, t)
            .body("""{"userIds":["${t.userId}"]}""")
            .put("/internal/v1/notes/{noteId}/participants", t.f.noteId)
            .then().statusCode(200)
            .body("data.target.kind", equalTo("NOTE_PARTICIPANTS"))
            .extract().jsonPath().getMap<String, Any?>("data")

        assertThat(emailKeys(body)).isEmpty()
        assertThat(getNote(t.userId, t.f.noteId).participants.map { it.userId }).containsExactly(t.userId)
    }

    @Test
    fun `에이전트가 만들고 고치고 지운 안건이 그대로 저장된다`() {
        val t = fixtures.liveTurn()

        val agendaId = write(fixtures.toolApproval(t, AgentWriteOperation.AGENDA_CREATE), t)
            .body("""{"content":"배포 일정"}""")
            .post("/internal/v1/notes/{noteId}/agendas", t.f.noteId)
            .then().statusCode(201)
            .body("data.target.kind", equalTo("AGENDA"))
            .extract().path<String>("data.target.id")
        assertThat(getAgendas(t.userId, t.f.noteId).map { it.content }).containsExactly("배포 일정")

        write(fixtures.toolApproval(t, AgentWriteOperation.AGENDA_UPDATE), t)
            .body("""{"content":{"value":"배포 일정 확정","before":"배포 일정"}}""")
            .put("/internal/v1/notes/{noteId}/agendas/{agendaId}", t.f.noteId, agendaId)
            .then().statusCode(200)
            .body("data.overwritten", empty<String>())
        assertThat(getAgendas(t.userId, t.f.noteId).map { it.content }).containsExactly("배포 일정 확정")

        write(fixtures.toolApproval(t, AgentWriteOperation.AGENDA_DELETE), t)
            .delete("/internal/v1/notes/{noteId}/agendas/{agendaId}", t.f.noteId, agendaId)
            .then().statusCode(200)
            .body("data.target.id", equalTo(agendaId))
        assertThat(getAgendas(t.userId, t.f.noteId)).isEmpty()
    }

    @Test
    fun `승인 뒤 사람이 안건을 고쳤으면 에이전트 내용으로 덮고 그 필드를 알린다`() {
        val t = fixtures.liveTurn()
        val agendaId = createAgenda(t.userId, t.f.noteId, "사람이 고친 안건").agendaId

        write(fixtures.toolApproval(t, AgentWriteOperation.AGENDA_UPDATE), t)
            .body("""{"content":{"value":"에이전트 안건","before":"카드에 보인 안건"}}""")
            .put("/internal/v1/notes/{noteId}/agendas/{agendaId}", t.f.noteId, agendaId)
            .then().statusCode(200)
            .body("data.overwritten", contains("content"))

        assertThat(getAgendas(t.userId, t.f.noteId).single().content).isEqualTo("에이전트 안건")
    }

    @Test
    fun `에이전트가 만든 임시 참여자는 저장되고 임시 참여자 지정으로 다시 비운다`() {
        val t = fixtures.liveTurn()

        val body = write(fixtures.toolApproval(t, AgentWriteOperation.NOTE_GUEST_PARTICIPANT_CREATE), t)
            .body("""{"displayName":"박서준"}""")
            .post("/internal/v1/notes/{noteId}/participants/guests", t.f.noteId)
            .then().statusCode(201)
            .body("data.target.kind", equalTo("NOTE_PARTICIPANTS"))
            .extract().jsonPath().getMap<String, Any?>("data")
        assertThat(emailKeys(body)).isEmpty()
        assertThat(getNote(t.userId, t.f.noteId).participants.mapNotNull { it.guestId }).hasSize(1)

        write(fixtures.toolApproval(t, AgentWriteOperation.NOTE_GUEST_PARTICIPANTS_REPLACE), t)
            .body("""{"guestIds":[]}""")
            .put("/internal/v1/notes/{noteId}/participants/guests", t.f.noteId)
            .then().statusCode(200)
        assertThat(getNote(t.userId, t.f.noteId).participants.mapNotNull { it.guestId }).isEmpty()
    }

    @Test
    fun `노트 카드 턴에서 같은 프로젝트의 다른 노트는 범위 밖으로 읽지 못한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)
        val other = requireNotNull(fixtures.note(t.f.project, "다른 회의").id)

        readNote(t, other).statusCode(403).body("error.code", equalTo("AGENT_SCOPE_DENIED"))
        readNote(t, t.f.noteId).statusCode(200)
    }

    @Test
    fun `프로젝트 카드 턴은 그 프로젝트의 다른 노트 제목을 바꾼다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.PROJECT)
        val other = fixtures.note(t.f.project, "다른 회의")

        patchTitle(t, fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE), other.title, requireNotNull(other.id))
            .statusCode(200)
            .body("data.data.title", equalTo("에이전트 제목"))

        assertThat(getNote(t.userId, requireNotNull(other.id)).title).isEqualTo("에이전트 제목")
    }

    @Test
    fun `노트 카드 턴은 그 노트의 프로젝트에 회의를 만들지 못한다`() {
        val t = fixtures.liveTurn(card = ScopeRefKind.NOTE)

        createNote(t, fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE))
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(getNotes(t.userId, t.f.projectId).notes.map { it.noteId }).containsExactly(t.f.noteId)
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 노트는 읽지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)

        readNote(t, other.noteId).statusCode(403).body("error.code", equalTo("AGENT_SCOPE_DENIED"))
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 노트 제목은 바꾸지 못하고 승인을 묶지 않는다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTE_UPDATE)

        patchTitle(t, approvalId, other.note.title, other.noteId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(getNote(t.userId, other.noteId).title).isEqualTo(other.note.title)
        assertThat(approvals.findById(approvalId)?.requestHash).isNull()
    }

    @Test
    fun `카드가 없는 턴도 다른 워크스페이스의 프로젝트에 회의를 만들지 못한다`() {
        val t = fixtures.liveTurn()
        val other = fixtures.memberWithNote(user = t.f.user)

        createNote(t, fixtures.toolApproval(t, AgentWriteOperation.NOTE_CREATE), other.projectId)
            .statusCode(403)
            .body("error.code", equalTo("AGENT_SCOPE_DENIED"))

        assertThat(getNotes(t.userId, other.projectId).notes.map { it.noteId }).containsExactly(other.noteId)
    }

    private fun readNote(t: LiveTurn, noteId: String): ValidatableResponse =
        given().header("X-Internal-Token", "test-internal-token")
            .queryParam("requestedBy", t.userId)
            .queryParam("turnId", t.turnId)
            .get("/internal/v1/notes/{noteId}", noteId)
            .then()

    private fun createNote(t: LiveTurn, approvalId: String, projectId: String = t.f.projectId): ValidatableResponse =
        write(approvalId, t)
            .body("""{"title":"에이전트 회의"}""")
            .post("/internal/v1/projects/{projectId}/notes", projectId)
            .then()

    private fun patchTitle(
        t: LiveTurn,
        approvalId: String,
        before: String,
        noteId: String = t.f.noteId,
    ): ValidatableResponse = write(approvalId, t)
        .body("""{"title":{"value":"에이전트 제목","before":"$before"}}""")
        .patch("/internal/v1/notes/{noteId}", noteId)
        .then()

    private fun write(approvalId: String, t: LiveTurn): RequestSpecification =
        given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)

    private fun emailKeys(node: Any?): List<String> = when (node) {
        is Map<*, *> -> node.flatMap { (key, value) ->
            (if (key == "email") listOf("email") else emptyList()) + emailKeys(value)
        }

        is List<*> -> node.flatMap(::emailKeys)

        else -> emptyList()
    }
}
