package com.heymoa.note.presentation.api

import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import io.restassured.path.json.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class InternalNoteAgendaControllerApiTest(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val agendas: AgendaRepository,
    transactionManager: PlatformTransactionManager,
) : AbstractApiTest() {
    private val transaction = TransactionTemplate(transactionManager)

    private fun put(noteId: String, body: String) = given().header("X-Internal-Token", "test-internal-token")
        .body(body)
        .put("/internal/v1/notes/$noteId/agendas")

    private fun get(noteId: String): JsonPath = given().header("X-Internal-Token", "test-internal-token")
        .get("/internal/v1/notes/$noteId/agendas")
        .then().statusCode(200).extract().jsonPath()

    @Test
    fun `확정을 두 번 쓰면 이어 쓴 안건은 id 와 자리를 지키고 새 안건은 끝에 붙는다`() {
        val f = fixtures.memberWithNote()
        val (decision, task) = fixtures.proposals(
            f.noteId,
            ProposalKind.DECISION to "화요일에 배포한다",
            ProposalKind.ACTION_ITEM to "배포 공지를 쓴다",
        ).map { it.proposalId }
        put(
            f.noteId,
            """{"asOfSequence":10,"agendas":[{"title":"배포","completed":false,"proposalIds":["$decision"]}]}""",
        )
            .then().statusCode(200)
        val first = get(f.noteId).getString("data.agendas[0].agendaId")

        put(
            f.noteId,
            """
            {"asOfSequence":20,"agendas":[
              {"title":"공지","completed":false,"proposalIds":["$task"]},
              {"agendaId":"$first","title":"배포 일정","completed":true,"proposalIds":["$decision"]}
            ]}
            """.trimIndent(),
        ).then().statusCode(200)

        val read = get(f.noteId)
        assertThat(read.getList<String>("data.agendas.agendaId").first()).isEqualTo(first)
        assertThat(read.getList<String>("data.agendas.title")).containsExactly("배포 일정", "공지")
        assertThat(read.getList<Boolean>("data.agendas.completed")).containsExactly(true, false)
        assertThat(read.getLong("data.asOfSequence")).isEqualTo(20)
    }

    @Test
    fun `다른 노트의 명제를 소속으로 실으면 요청 전체를 거절한다`() {
        val f = fixtures.memberWithNote()
        val other = fixtures.memberWithNote()
        val foreign = fixtures.proposals(other.noteId, ProposalKind.DECISION to "남의 결정").single().proposalId

        put(f.noteId, """{"asOfSequence":1,"agendas":[{"title":"배포","completed":false,"proposalIds":["$foreign"]}]}""")
            .then().statusCode(400).body("error.code", org.hamcrest.Matchers.equalTo("BAD_REQUEST"))

        assertThat(get(f.noteId).getList<Any>("data.agendas")).isEmpty()
    }

    @Test
    fun `회의가 끝난 노트도 회의 뒤 분석이 쓰기 전까지는 회의 중 확정을 받는다`() {
        val f = fixtures.memberWithNote()
        endMeeting(f.noteId, f.userId)

        put(f.noteId, """{"asOfSequence":1,"agendas":[{"title":"배포","completed":false,"proposalIds":[]}]}""")
            .then().statusCode(200)

        assertThat(get(f.noteId).getList<String>("data.agendas.title")).containsExactly("배포")
    }

    @Test
    fun `회의 뒤 분석이 안건을 0개로 확정한 노트에는 회의 중 확정을 쓰지 못한다`() {
        val f = fixtures.memberWithNote()
        endMeeting(f.noteId, f.userId)
        transaction.executeWithoutResult { agendas.replaceAll(f.noteId, emptyList(), 5, "0HZX2K7M9Q4AA") }

        put(f.noteId, """{"asOfSequence":1,"agendas":[{"title":"배포","completed":false,"proposalIds":[]}]}""")
            .then().statusCode(409).body("error.code", org.hamcrest.Matchers.equalTo("MEETING_ALREADY_ENDED"))

        assertThat(get(f.noteId).getList<Any>("data.agendas")).isEmpty()
    }

    private fun endMeeting(noteId: String, userId: String) {
        val note = requireNotNull(notes.findById(noteId))
        note.startMeetingBy(userId)
        note.endMeeting(Instant.now())
        notes.save(note)
    }

    @Test
    fun `없는 노트의 안건을 읽으면 404 다`() {
        given().header("X-Internal-Token", "test-internal-token")
            .get("/internal/v1/notes/0HZX2K7M9Q4ZZ/agendas")
            .then().statusCode(404)
    }
}
