package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.domain.WorkspaceGuest
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import io.restassured.filter.Filter
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class ActionContextControllerApiTest(
    private val fixtures: Fixtures,
    private val reviews: MeetingReviewRepository,
    private val segments: TranscriptSegmentRepository,
    private val sessions: TranscriptionSessionRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
    private val overrides: SegmentSpeakerAssignmentRepository,
    private val guests: WorkspaceGuestRepository,
) : AbstractApiTest() {
    private lateinit var f: MemberWithNote
    private lateinit var stored: List<TranscriptSegment>
    private lateinit var item: MeetingReviewItem

    @BeforeEach
    fun prepare() {
        f = fixtures.memberWithNote()
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        stored = (1..20).map { n ->
            segments.save(
                TranscriptSegment.create(
                    requireNotNull(session.id),
                    f.noteId,
                    n.toLong(),
                    "발언 $n",
                    n * 100L,
                    n * 100L + 99,
                )
                    .apply { assignSpeaker("S1") },
            )
        }
        item = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            2,
            ProposalKind.ACTION_ITEM,
            "검토한 업무",
            true,
            listOf(ReviewCitation(requireNotNull(stored[4].id), CitationRole.SUPPORTS)),
            null,
            f.userId,
        )
        reviews.save(MeetingReview.create(f.noteId, listOf(item)))
    }

    @Test
    fun `직접 근거와 지정 주변만 SQL 범위로 읽고 이력과 시각은 제공 불가를 보존합니다`() {
        val result = request().queryParam("surroundingSegments", 2).get(path()).then().statusCode(200)
            .body("data.item.revision", equalTo(2))
            .body("data.history", nullValue()).body("data.meetingTime", nullValue())
            .body("data.truncated", equalTo(false)).extract().jsonPath()
        assertThat(result.getList<Int>("data.utterances.sequence")).containsExactly(3, 4, 5, 6, 7)
        assertThat(result.getList<Boolean>("data.segmentBindings.confirmed")).containsOnly(false)
        assertThat(result.getMap<String, Any?>("data")).containsKeys("history", "meetingTime")
    }

    @Test
    fun `주변 잘림은 직접 근거를 보존하고 직접 근거 자체 초과는 실패합니다`() {
        val result = request().queryParam("maxSegments", 2).get(path()).then().statusCode(200)
            .body("data.truncated", equalTo(true)).extract().jsonPath()
        assertThat(result.getList<String>("data.utterances.id")).contains(requireNotNull(stored[4].id)).hasSize(2)
        request().queryParam("maxCharacters", 1).get(path()).then().statusCode(422)
            .body("error.code", equalTo("ACTION_CONTEXT_LIMIT_EXCEEDED"))
    }

    @Test
    fun `라벨 지정과 발화별 지정은 계정 게스트 비참여자와 미확인을 구별합니다`() {
        val account = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        val guest = guests.save(WorkspaceGuest.create(f.workspaceId, "외부 참석자"))
        val guestParticipant = participants.saveAll(
            listOf(NoteParticipant.guest(f.noteId, requireNotNull(guest.id))),
        ).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", requireNotNull(account.id), f.userId))
        overrides.save(
            SegmentSpeakerAssignment.create(
                f.noteId,
                requireNotNull(stored[4].id),
                requireNotNull(guestParticipant.id),
                f.userId,
            ),
        )
        stored[5].assignSpeaker("S2")
        segments.save(stored[5])
        labels.save(SpeakerAssignment.create(f.noteId, "S2", null, f.userId))
        stored[6].assignSpeaker("S3")
        segments.save(stored[6])
        val result = request().filter(export()).get(path()).then().statusCode(200).extract().jsonPath()
        val bindings = result.getList<Map<String, Any?>>("data.segmentBindings").associateBy { it["segmentId"] }
        assertThat(bindings[stored[3].id]).containsEntry("participantId", account.id).containsEntry("userId", f.userId)
        assertThat(bindings[stored[4].id]).containsEntry("participantId", guestParticipant.id)
            .containsEntry("userId", null).containsEntry("confirmed", true).containsEntry("name", "외부 참석자")
        assertThat(bindings[stored[5].id]).containsEntry("participantId", null).containsEntry("confirmed", true)
        assertThat(bindings[stored[6].id]).containsEntry("participantId", null).containsEntry("confirmed", false)
    }

    @Test
    fun `권한과 다른 프로젝트 및 exact revision과 제외 항목을 대조합니다`() {
        val other = fixtures.memberWithNote()
        request(1).get(path()).then().statusCode(409)
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                other.workspaceId,
                "projectId",
                other.projectId,
                "requestedBy",
                other.userId,
                "revision",
                2,
            )
            .get(path()).then().statusCode(404)
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                f.workspaceId,
                "projectId",
                f.projectId,
                "requestedBy",
                other.userId,
                "revision",
                2,
            )
            .get(path()).then().statusCode(404)
        val review = requireNotNull(reviews.findByNoteId(f.noteId))
        review.replace(1, 2, item.copy(included = false))
        reviews.save(review)
        request(3).get(path()).then().statusCode(409)
    }

    @Test
    fun `검토본과 항목 부재는 명시한 404 오류로 반환합니다`() {
        request().get("/internal/v1/notes/${f.noteId}/review-items/${TSID.Factory.getTsid()}/action-context")
            .then().statusCode(404).body("error.code", equalTo("MEETING_REVIEW_NOT_FOUND"))
        val withoutReview = fixtures.memberWithNote()
        given().header("X-Internal-Token", "test-internal-token")
            .queryParams(
                "workspaceId",
                withoutReview.workspaceId,
                "projectId",
                withoutReview.projectId,
                "requestedBy",
                withoutReview.userId,
                "revision",
                1,
            )
            .get("/internal/v1/notes/${withoutReview.noteId}/review-items/${item.itemId}/action-context")
            .then().statusCode(404).body("error.code", equalTo("MEETING_REVIEW_NOT_FOUND"))
    }

    @Test
    fun `다른 회의의 화자 참여 기록을 현재 문맥에 섞지 않습니다`() {
        val other = fixtures.memberWithNote()
        val participant = participants.saveAll(listOf(NoteParticipant.member(other.noteId, other.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", requireNotNull(participant.id), f.userId))
        request().get(path()).then().statusCode(503).body("error.code", equalTo("ACTION_CONTEXT_SOURCE_UNAVAILABLE"))
    }

    @Test
    fun `예산으로 빠지는 주변 발화의 손상된 출처는 성공 응답을 막지 않습니다`() {
        val other = fixtures.memberWithNote()
        val participant = participants.saveAll(listOf(NoteParticipant.member(other.noteId, other.userId))).single()
        overrides.save(
            SegmentSpeakerAssignment.create(
                f.noteId,
                requireNotNull(stored[6].id),
                requireNotNull(participant.id),
                f.userId,
            ),
        )
        // 항목 6 + 직접 4 + 주변 3·4·6 각 4 = 22. 손상된 7번 발화는 예산에서 먼저 빠집니다.
        request().queryParam("maxCharacters", 22).get(path()).then().statusCode(200)
            .body("data.utterances.sequence", equalTo(listOf(3, 4, 5, 6)))
            .body("data.truncated", equalTo(true))
    }

    private fun request(revision: Int = 2) = given().header("X-Internal-Token", "test-internal-token")
        .queryParams(
            "workspaceId",
            f.workspaceId,
            "projectId",
            f.projectId,
            "requestedBy",
            f.userId,
            "revision",
            revision,
        )

    private fun path() = "/internal/v1/notes/${f.noteId}/review-items/${item.itemId}/action-context"

    private fun export(): Filter = Filter { request, response, context ->
        val actual = context.next(request, response)
        System.getenv("APP462_ACTION_CONTEXT_EXPORT_DIR")?.let { directory ->
            val root = Files.createDirectories(Path.of(directory))
            val uri = URI(request.uri)
            val metadata = mapOf(
                "method" to request.method,
                "path" to uri.path,
                "query" to request.queryParams,
                "rawQuery" to uri.rawQuery,
                "status" to actual.statusCode,
            )
            Files.writeString(
                root.resolve("action-context.request.json"),
                jacksonObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(metadata),
            )
            Files.write(root.resolve("action-context.response.json"), actual.asByteArray())
        }
        actual
    }
}
