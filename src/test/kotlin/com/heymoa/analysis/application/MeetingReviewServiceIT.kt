package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.meetingAnalysisResponse
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MeetingReviewServiceIT(
    private val create: CreateMeetingReviewHandler,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val get: GetMeetingReviewService,
    private val capture: CaptureMeetingAnalysisRequestService,
    private val receiver: ReceiveMeetingAnalysisCallbackService,
    private val callbackReader: com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val sessions: TranscriptionSessionRepository,
    private val proposals: ProposalViewerQueryDao,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val mapper: ObjectMapper,
    private val diarizationJobs: com.heymoa.diarization.application.DiarizationJobRepository,
    private val deleteNote: DeleteNoteService,
    private val reviews: MeetingReviewRepository,
) : AbstractIntegrationTest() {
    private fun receive(id: String, body: JsonNode) = receiver(id, callbackReader.read(body.toString()))

    @Test
    fun `사람 추가와 담당 기한을 원장 변경 없이 보존합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val first = create(f.userId, f.noteId)
        val added = add(f.userId, f.noteId, first.revision, ProposalKind.ACTION_ITEM, "직접 추가한 내용")
        val item = added.items.single()
        assertThat(item.originalProposalRef).isNull()
        assertThat(item.citations).isEmpty()
        assertThat(item.authoredByUserId).isEqualTo(f.userId)
        val assigned = update(
            f.userId,
            f.noteId,
            item.itemId,
            UpdateMeetingReviewItemCommand(
                added.revision,
                item.revision,
                assignee = AssigneeChange(Assignee.user(f.userId)),
                due = DueChange(LocalDate.parse("2026-09-18")),
            ),
        )
        val cleared = update(
            f.userId,
            f.noteId,
            item.itemId,
            UpdateMeetingReviewItemCommand(
                assigned.revision,
                assigned.items.single().revision,
                assignee = AssigneeChange(null),
            ),
        )
        assertThat(cleared.items.single().assignee).isNull()
        assertThat(cleared.items.single().due).isEqualTo(LocalDate.parse("2026-09-18"))
        assertThat(proposals.findAllByNoteId(f.noteId).proposals).isEmpty()
        val body = mapper.readTree(capture(f.userId, f.noteId, TSID.Factory.getTsid().toString(), cleared.revision))
        val wire = body["inputs"]["reviewSnapshot"]["items"].single()
        assertThat(wire["reference"]["type"].textValue()).isEqualTo("REVIEW")
        assertThat(wire.has("originalProposalRef") && wire["originalProposalRef"].isNull).isTrue()
    }

    @Test
    fun `별도 검토 항목을 제외해도 원장과 이전 요청을 덮지 않습니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "실제 원본", 0, 1_000),
        )
        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                listOf(
                    ProposalDelta(
                        CreateOperation,
                        null,
                        ProposalKind.DECISION,
                        "원장 내용",
                        emptyList(),
                        listOf(Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )
        val review = create(f.userId, f.noteId)
        val item = review.items.single()
        assertThat(item.itemId).isNotEqualTo(item.originalProposalRef?.proposalId)
        diarizationJobs.save(
            com.heymoa.diarization.domain.DiarizationJob.create(f.noteId).apply {
                completeMapping(
                    listOf(com.heymoa.diarization.domain.DiarizationSegmentMapping(requireNotNull(segment.id), null)),
                    Instant.now(),
                )
            },
        )
        val oldId = TSID.Factory.getTsid().toString()
        val oldBody = capture(f.userId, f.noteId, oldId, review.revision)
        System.getenv("APP460_CONTRACT_EXPORT_DIR")?.let { directory ->
            val path = java.nio.file.Path.of(directory)
            java.nio.file.Files.createDirectories(path)
            java.nio.file.Files.writeString(path.resolve("review-meeting.json"), oldBody)
            java.nio.file.Files.writeString(
                path.resolve("review-meeting.source.json"),
                requireNotNull(requests.findById(oldId)).sourceSnapshot,
            )
        }
        val changed = update(
            f.userId,
            f.noteId,
            item.itemId,
            UpdateMeetingReviewItemCommand(
                review.revision,
                item.revision,
                content = "사람이 바꾼 내용",
                included = false,
            ),
        )
        val oldCallback = meetingAnalysisResponse(mapper, oldBody, true)
        val relations = oldCallback["regions"][0] as ObjectNode
        relations.remove("error")
        relations.put("status", "SUCCEEDED").put("resultVersion", TSID.Factory.getTsid().toString())
        val result = relations.putObject("result")
        result.putArray("relations")
        result.putArray("contexts").addObject().apply {
            set<JsonNode>("proposal", mapper.readTree(oldBody)["inputs"]["reviewSnapshot"]["items"][0]["reference"])
            put("explanation", "이전 검토본의 맥락")
            put("judgment", "PROPOSED")
            putArray("citations").add(segment.id)
        }
        receive(oldId, oldCallback)
        assertThat(get(f.userId, f.noteId)).isEqualTo(changed)
        assertThat(proposals.findAllByNoteId(f.noteId).proposals.single().content).isEqualTo("원장 내용")
        val newId = TSID.Factory.getTsid().toString()
        val newBody = capture(f.userId, f.noteId, newId, changed.revision)
        val invalid = oldCallback.deepCopy().put("requestId", newId)
        assertThatThrownBy { receive(newId, invalid) }.isInstanceOf(MeetingAnalysisResultInvalidException::class.java)
        assertThat(requests.findById(newId)?.callbackBody).isNull()
        assertThat(
            mapper.readTree(newBody)["inputs"]["reviewSnapshot"]["items"][0]["included"].booleanValue(),
        ).isFalse()
        val original = requireNotNull(item.originalProposalRef)
        val amendment = apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                listOf(
                    ProposalDelta(
                        com.heymoa.proposal.domain.operation.AmendOperation,
                        com.heymoa.proposal.domain.ProposalKey(original.proposalId, original.revision),
                        null,
                        "새 원장 판",
                        emptyList(),
                        listOf(Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )
        assertThat(amendment.appliedOperationCount).isEqualTo(1)
        val staleId = TSID.Factory.getTsid().toString()
        assertThatThrownBy { capture(f.userId, f.noteId, staleId, changed.revision) }
            .isInstanceOf(MeetingReviewConflictException::class.java)
        assertThat(requests.findById(staleId)).isNull()
        assertThat(get(f.userId, f.noteId)).isEqualTo(changed)
        assertThat(capture(f.userId, f.noteId, oldId, review.revision)).isEqualTo(oldBody)
    }

    @Test
    fun `동시 항목 추가는 하나만 반영하고 다른 편집은 충돌로 남깁니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map { index ->
                pool.submit<Boolean> {
                    start.await()
                    try {
                        add(f.userId, f.noteId, review.revision, ProposalKind.INSIGHT, "편집 $index")
                        true
                    } catch (_: MeetingReviewConflictException) {
                        false
                    }
                }
            }
            start.countDown()
            assertThat(results.map { it.get(10, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
            assertThat(get(f.userId, f.noteId).items).hasSize(1)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `시작자가 아닌 멤버는 읽을 수 있지만 수정할 수 없습니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val other = fixtures.addMember(f.workspace)
        assertThat(get(requireNotNull(other.id), f.noteId)).isEqualTo(review)
        assertThatThrownBy { add(requireNotNull(other.id), f.noteId, review.revision, ProposalKind.ISSUE, "추가") }
            .isInstanceOf(NotMeetingStarterException::class.java)
        // 공백만인 입력은 DTO 가 400 으로 막는다(ApiTest). 도메인 가드는 빈 문자열만 잡는다.
        assertThatThrownBy { add(f.userId, f.noteId, review.revision, ProposalKind.ISSUE, "") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            add(
                f.userId,
                f.noteId,
                review.revision,
                ProposalKind.ISSUE,
                "근거 없음",
                listOf(ReviewCitation(TSID.Factory.getTsid().toString(), CitationRole.SUPPORTS)),
            )
        }
            .isInstanceOf(MeetingReviewInvalidException::class.java)
    }

    @Test
    fun `공백만인 원장 명제도 검토본으로 복사합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "원본", 0, 1_000))
        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                listOf(
                    ProposalDelta(
                        CreateOperation,
                        null,
                        ProposalKind.DECISION,
                        " \n",
                        emptyList(),
                        listOf(Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )
        assertThat(create(f.userId, f.noteId).items.single().content).isEqualTo(" \n")
    }

    @Test
    fun `검토본과 분석 요청이 있는 노트도 삭제되고 자식이 같이 지워집니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val requestId = TSID.Factory.getTsid().toString()
        capture(f.userId, f.noteId, requestId, review.revision)
        deleteNote(f.userId, f.noteId)
        assertThat(notes.findById(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)).isNull()
        assertThat(requests.findById(requestId)).isNull()
    }
}
