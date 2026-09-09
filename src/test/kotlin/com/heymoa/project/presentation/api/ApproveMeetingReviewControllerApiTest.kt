package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.CaptureProjectComparisonRequestService
import com.heymoa.project.application.ReceiveProjectComparisonCallbackService
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.infra.persistence.MeetingApprovalJpaRepository
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

class ApproveMeetingReviewControllerApiTest(
    private val capture: CaptureProjectComparisonRequestService,
    private val receive: ReceiveProjectComparisonCallbackService,
    private val callbackReader: ProjectAnalysisCallbackReader,
    private val approvals: MeetingApprovalJpaRepository,
    private val reviews: MeetingReviewRepository,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val fixtures: Fixtures,
    private val mapper: ObjectMapper,
) : AbstractApiTest() {
    private lateinit var f: MemberWithNote
    private lateinit var segmentId: String
    private lateinit var reviewItemId: String
    private lateinit var body: Map<String, Any?>

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        segmentId = requireNotNull(
            segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "다음 주까지 정리", 0, 99)).id,
        )
        reviewItemId = id()
        val review = reviews.save(
            MeetingReview.create(
                f.noteId,
                listOf(
                    MeetingReviewItem(
                        reviewItemId,
                        1,
                        ProposalKind.ACTION_ITEM,
                        "정리 업무",
                        true,
                        listOf(ReviewCitation(segmentId, CitationRole.SUPPORTS)),
                        null,
                        f.userId,
                    ),
                ),
            ),
        )
        fixtures.meetingAnalysis(f.note, f.userId, review.revision)
        val comparisonId = id()
        val runId = id()
        val resultVersion = id()
        capture(
            CaptureProjectComparisonCommand(
                f.userId, f.workspaceId, f.projectId, comparisonId, 0, 0, f.noteId,
                requireNotNull(
                    review.id,
                ),
                review.revision,
            ),
        )
        val callback = mapper.writeValueAsString(
            mapOf(
                "requestId" to comparisonId, "runId" to runId, "projectId" to f.projectId, "noteId" to f.noteId,
                "inputVersion" to "synthetic-input", "previousRunId" to null, "purpose" to "COMPARISON",
                "status" to "TERMINAL", "outcome" to "SUCCEEDED", "resultVersion" to resultVersion,
                "result" to mapOf(
                    "relations" to emptyList<Any>(),
                    "updates" to emptyList<Any>(),
                    "additions" to emptyList<Any>(),
                    "limitations" to emptyList<Any>(),
                    "unresolved" to emptyList<Any>(),
                ),
                "error" to null,
            ),
        )
        receive(
            comparisonId,
            (callbackReader.read(callback) as ProjectAnalysisCallbackReader.Callback.Comparison).command,
        )
        body = mapOf(
            "requestId" to id(), "workspaceId" to f.workspaceId, "projectId" to f.projectId,
            "descriptionRevision" to 0, "approvalVersion" to 0, "reviewId" to review.id,
            "reviewRevision" to review.revision,
            "comparison" to mapOf("requestId" to comparisonId, "runId" to runId, "resultVersion" to resultVersion),
            "relations" to emptyList<Any>(), "updates" to emptyList<Any>(),
            "additions" to listOf(
                mapOf(
                    "source" to mapOf(
                        "item" to mapOf("type" to "REVIEW", "itemId" to reviewItemId, "revision" to 1),
                        "citations" to listOf(segmentId),
                    ),
                    "assigneeText" to "민형",
                ),
            ),
        )
    }

    @Test
    fun `회의 시작자의 승인은 200이고 같은 본문 재전송은 같은 결과입니다`() {
        val first = request(f.user, body).post(path()).then().statusCode(200)
            .body("data.approvalVersion", equalTo(1))
            .body("data.items", hasSize<Any>(1))
            .body("data.items[0].review.itemId", equalTo(reviewItemId))
            .body("data.evidenceIds", hasSize<Any>(1))
            .extract().body().asString()
        val second = request(f.user, body).post(path()).then().statusCode(200).extract().body().asString()
        assertThat(second).isEqualTo(first)
        assertThat(approvals.count()).isEqualTo(1)
        request(f.user, body + ("additions" to emptyList<Any>())).post(path()).then().statusCode(409)
            .body("error.code", equalTo("PROJECT_KNOWLEDGE_CONFLICT"))
    }

    @Test
    fun `참석자와 잘못된 형식은 승인 저장 전에 거절합니다`() {
        val peer = fixtures.addMember(f.workspace)
        request(peer, body).post(path()).then().statusCode(403)
            .body("error.code", equalTo("NOT_MEETING_STARTER"))
        request(f.user, body + ("reviewRevision" to 0)).post(path()).then().statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
        assertThat(approvals.count()).isZero()
        assertThat(reviews.findByNoteId(f.noteId)?.approvalRequestId).isNull()
    }

    private fun request(user: User, body: Map<String, Any?>) = given()
        .cookie(cookieName(), accessToken(user))
        .contentType(ContentType.JSON).body(mapper.writeValueAsString(body))

    private fun path() = "/v1/notes/${f.noteId}/approval"
    private fun id() = TSID.Factory.getTsid().toString()
}
