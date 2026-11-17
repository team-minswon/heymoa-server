package com.heymoa.support.acceptance

import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class AnalysisSteps(
    private val auth: AcceptanceAuth,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val diarizationJobs: DiarizationJobRepository,
    private val participants: NoteParticipantRepository,
    private val clock: Clock,
    @param:Value("\${internal-api.token}") private val internalToken: String,
) {
    fun 명제를_남기고_끝난_회의를_만든다(): Pair<MemberWithNote, List<ProposalRevisionProjection>> {
        val f = fixtures.memberWithNote()
        val proposals = fixtures.proposals(
            f.noteId,
            ProposalKind.ACTION_ITEM to "배포 준비",
            ProposalKind.DECISION to "금요일 배포",
        )
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(clock.instant())
        notes.save(f.note)
        return f to proposals
    }

    fun 시작한_사람을_참여자로_둔다(f: MemberWithNote) {
        participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId)))
    }

    fun 화자_분리를_마친_잡을_만든다(노트ID: String) {
        diarizationJobs.save(
            DiarizationJob.create(노트ID).apply {
                recordSubmitted("provider-job", clock.instant())
                completeMapping(emptyList(), clock.instant())
            },
        )
    }

    fun 분석을_요청한다(f: MemberWithNote): String = auth.로그인한(f.user)
        .post("/v1/notes/${f.noteId}/analyses")
        .then()
        .statusCode(202)
        .extract()
        .path("data.requestId")

    fun 요청_본문을_받는다(요청ID: String): ValidatableResponse = internal()
        .get("/internal/v1/meeting-analyses/$요청ID")
        .then()
        .statusCode(200)

    fun 콜백을_보낸다(요청ID: String, 본문: String): ValidatableResponse = internal()
        .contentType(ContentType.JSON)
        .body(본문)
        .post("/internal/v1/callbacks/meeting-analyses/$요청ID")
        .then()

    fun 관계를_덧붙인다(노트ID: String, 출발: ProposalRevisionProjection, 도착: ProposalRevisionProjection): ValidatableResponse =
        internal()
            .contentType(ContentType.JSON)
            .body(
                """{"cycleKey":"${TSID.Factory.getTsid()}","events":[{"type":"ASSERTED","actor":"AI",""" +
                    """"source":{"proposalId":"${출발.proposalId}","revision":${출발.revision}},""" +
                    """"target":{"proposalId":"${도착.proposalId}","revision":${도착.revision}},""" +
                    """"kind":"SUPPORTS","definitionVersion":1,"label":"뒷받침","reason":"sequence:1"}]}""",
            )
            .post("/internal/v1/notes/$노트ID/relation-events")
            .then()
            .statusCode(200)

    fun 흐름을_조회한다(f: MemberWithNote): ValidatableResponse = auth.로그인한(f.user)
        .get("/v1/notes/${f.noteId}/analyses/flow")
        .then()
        .statusCode(200)

    fun 요약을_조회한다(f: MemberWithNote): ValidatableResponse = auth.로그인한(f.user)
        .get("/v1/notes/${f.noteId}/meeting-review/summary")
        .then()
        .statusCode(200)

    fun 검토본을_조회한다(f: MemberWithNote): ValidatableResponse = auth.로그인한(f.user)
        .get("/v1/notes/${f.noteId}/meeting-review")
        .then()
        .statusCode(200)

    fun 항목의_담당과_기한을_고친다(f: MemberWithNote, 항목ID: String, 검토본판: Long, 항목판: Long, 기한: String): ValidatableResponse =
        auth.로그인한(f.user)
            .contentType(ContentType.JSON)
            .body(
                mapOf(
                    "expectedReviewVersion" to 검토본판,
                    "expectedItemRevision" to 항목판,
                    "assignee" to mapOf("type" to "USER", "id" to f.userId),
                    "due" to 기한,
                ),
            )
            .patch("/v1/notes/${f.noteId}/meeting-review/items/$항목ID")
            .then()

    fun 항목을_프로젝트에_추가한다(f: MemberWithNote, 항목ID: String, 검토본판: Long, 항목판: Long): ValidatableResponse = auth.로그인한(f.user)
        .contentType(ContentType.JSON)
        .body(mapOf("expectedReviewVersion" to 검토본판, "expectedItemRevision" to 항목판, "projectSelected" to true))
        .patch("/v1/notes/${f.noteId}/meeting-review/items/$항목ID")
        .then()
        .statusCode(200)

    fun 확정한다(f: MemberWithNote, 검토본ID: String, 판: Long): ValidatableResponse = auth.로그인한(f.user)
        .contentType(ContentType.JSON)
        .body(
            mapOf(
                "requestId" to TSID.Factory.getTsid().toString(),
                "reviewId" to 검토본ID,
                "reviewRevision" to 판,
                "projectSelectionConfirmed" to true,
            ),
        )
        .post("/v1/notes/${f.noteId}/approval")
        .then()

    fun 지식_변경분을_조회한다(f: MemberWithNote, since: Long): ValidatableResponse = internal()
        .queryParams(mapOf("workspaceId" to f.workspaceId, "requestedBy" to f.userId, "since" to since))
        .get("/internal/v1/projects/${f.projectId}/knowledge/changes")
        .then()
        .statusCode(200)

    fun 지식_항목을_조회한다(f: MemberWithNote, 항목ID: String): ValidatableResponse = internal()
        .queryParams(mapOf("workspaceId" to f.workspaceId, "requestedBy" to f.userId))
        .get("/internal/v1/projects/${f.projectId}/knowledge/items/$항목ID")
        .then()
        .statusCode(200)

    private fun internal() = given().header(INTERNAL_TOKEN_HEADER, internalToken)
}
