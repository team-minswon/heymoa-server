package com.heymoa.note.presentation.api

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import java.time.Instant

class NoteControllerApiTest(
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val addReviewItem: AddMeetingReviewItemService,
    private val reviews: MeetingReviewRepository,
    private val outboxEvents: OutboxEventStore,
    private val notes: NoteRepository,
) : AbstractApiTest() {
    @Test
    fun `워크스페이스 노트 목록은 프로젝트를 가로질러 멤버에게만 보인다`() {
        val fixture = fixtures.memberWithNote(title = "출시 회의")
        val secondProject = fixtures.project(fixture.workspace, "운영")
        val secondNote = fixtures.note(secondProject, "운영 회의")
        val outsider = fixtures.user("외부인")
        val path = "/v1/workspaces/${fixture.workspace.id}/notes"

        given().cookie(cookieName(), accessToken(fixture.user))
            .get(path)
            .then().statusCode(200)
            .body("data.notes.size()", equalTo(2))
            .body("data.notes.noteId", org.hamcrest.Matchers.hasItems(fixture.note.id, secondNote.id))
            .body("data.notes.projectName", org.hamcrest.Matchers.hasItems(fixture.project.name, secondProject.name))

        given().cookie(cookieName(), accessToken(outsider))
            .get(path)
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `중지 필터로도 다른 워크스페이스의 노트는 볼 수 없다`() {
        val owner = fixtures.memberWithNote(title = "중지된 회의")
        owner.note.startMeetingBy(owner.userId)
        owner.note.pauseMeeting()
        notes.save(owner.note)
        val outsider = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(owner.user))
            .queryParam("meetingStatus", "PAUSED")
            .get("/v1/workspaces/${owner.workspaceId}/notes")
            .then().statusCode(200)
            .body("data.notes.noteId", equalTo(listOf(owner.note.id)))

        given().cookie(cookieName(), accessToken(outsider.user))
            .queryParam("meetingStatus", "PAUSED")
            .get("/v1/workspaces/${owner.workspaceId}/notes")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
        given().cookie(cookieName(), accessToken(outsider.user))
            .queryParam("meetingStatus", "PAUSED")
            .get("/v1/projects/${owner.projectId}/notes")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `다른 워크스페이스 사용자는 노트를 조회할 수 없다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        val noteId = given().cookie(cookieName(), accessToken(owner.user))
            .body(mapOf("title" to "비공개 회의"))
            .post("/v1/projects/${owner.project.id}/notes")
            .then().statusCode(201).extract().path<String>("data.noteId")

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/notes/$noteId")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `승인 근거가 된 회의도 삭제한다`() {
        val f = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        fixtures.meetingReview(f.noteId)
        val approved = fixtures.meetingApproval(f)

        given().cookie(cookieName(), accessToken(f.user))
            .delete("/v1/notes/${approved.noteId}")
            .then().statusCode(204)

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/${approved.noteId}")
            .then().statusCode(404)
    }

    @Test
    fun `분석이 끝나 인용이 있는 노트도 검토본과 함께 삭제한다`() {
        val f = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        val segment = segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "발화", 0, 1_000))
        val review = fixtures.meetingReview(f.noteId)
        addReviewItem(
            f.userId,
            f.noteId,
            review.revision,
            ProposalKind.DECISION,
            "결정",
            listOf(ReviewCitation(requireNotNull(segment.id), CitationRole.SUPPORTS)),
        )

        given().cookie(cookieName(), accessToken(f.user))
            .delete("/v1/notes/${f.noteId}")
            .then().statusCode(204)

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/${f.noteId}")
            .then().statusCode(404)
        assertThat(reviews.findByNoteId(f.noteId)).isNull()
        assertThat(
            outboxEvents.findAll().map {
                it.eventType
            },
        ).contains(NoteOutboxEvent.NOTE_AUDIO_PURGE.name, NoteOutboxEvent.NOTE_DELETED.name)
    }

    @Test
    fun `기록 중인 회의도 삭제한다`() {
        val f = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        notes.save(f.note)
        fixtures.session(f.noteId)

        given().cookie(cookieName(), accessToken(f.user))
            .delete("/v1/notes/${f.noteId}")
            .then().statusCode(204)

        assertThat(notes.findById(f.noteId)).isNull()
    }

    @Test
    fun `분석이 끝난 노트라도 워크스페이스 밖 사용자에게는 기존 권한 오류를 낸다`() {
        val f = fixtures.memberWithNote()
        fixtures.meetingReview(f.noteId)
        val outsider = fixtures.user("외부인")

        given().cookie(cookieName(), accessToken(outsider))
            .delete("/v1/notes/${f.noteId}")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `분석을 요청만 했거나 분석이 실패한 노트는 지운다`() {
        val f = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        fixtures.meetingAnalysis(f.note, f.userId, callback = false)
        fixtures.meetingAnalysis(f.note, f.userId, relations = MeetingRegionStatus.FAILED)

        given().cookie(cookieName(), accessToken(f.user))
            .delete("/v1/notes/${f.noteId}")
            .then().statusCode(204)

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/${f.noteId}")
            .then().statusCode(404)
    }

    @Test
    fun `잘못된 제목을 거부하고 형식이 아닌 경로 ID는 못 찾는다`() {
        val fixture = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to "   "))
            .post("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(400)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/short")
            .then().statusCode(404)
            .body("error.code", equalTo("NOTE_NOT_FOUND"))
    }

    @Test
    fun `참여자를 교체하면 저장되고 워크스페이스 밖 사용자는 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val teammate = fixtures.addMember(fixture.workspace, "동료")
        val outsider = fixtures.user("외부인")

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("userIds" to listOf(teammate.id)))
            .put("/v1/notes/${fixture.note.id}/participants")
            .then().statusCode(200)
            .body("data.participants.size()", equalTo(1))
            .body("data.participants[0].userId", equalTo(teammate.id))

        // 멤버십 조회가 목이 아니라 실제 DB를 타는 유일한 자리다. 단위 테스트는
        // WorkspaceMemberQueryDao를 목으로 세워 이 판정을 원리적으로 못 본다.
        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("userIds" to listOf(outsider.id)))
            .put("/v1/notes/${fixture.note.id}/participants")
            .then().statusCode(400)
            .body("error.code", equalTo("NOT_WORKSPACE_MEMBER"))

        // 거부된 교체가 앞의 참여자를 지우지 않았는가 — 교체는 delete 후 insert라 여기가 급소다.
        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}")
            .then().statusCode(200)
            .body("data.participants[0].userId", equalTo(teammate.id))
    }
}
