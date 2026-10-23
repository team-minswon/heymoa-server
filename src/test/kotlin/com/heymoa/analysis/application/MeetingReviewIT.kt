package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AssigneeChange
import com.heymoa.analysis.application.dto.DecisionChange
import com.heymoa.analysis.application.dto.DueChange
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class MeetingReviewIT(
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val get: GetMeetingReviewService,
    private val getSummary: GetMeetingReviewSummaryService,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val proposals: ProposalViewerQueryDao,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val deleteNote: DeleteNoteService,
    private val reviews: MeetingReviewRepository,
    private val knowledge: ProjectKnowledgeRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `분석 제안의 선택을 저장하면 다른 멤버에게도 같게 보이고 판은 오르되 edited 는 그대로입니다`() {
        val s = suggestedMeeting()
        val end = listOf(DecisionChange(s.replaced, MeetingSuggestionDecision.END))

        val saved = update(s.userId, s.noteId, s.decision.itemId, command(s.review.revision, s.decision, end))

        val stored = saved.items.single { it.itemId == s.decision.itemId }
        assertThat(stored.decisions).containsExactly(ReviewDecision(s.replaced, MeetingSuggestionDecision.END))
        assertThat(saved.revision).isEqualTo(s.review.revision + 1)
        assertThat(stored.revision).isEqualTo(s.decision.revision + 1)
        assertThat(stored.edited).isFalse()
        val other = requireNotNull(fixtures.addMember(s.f.workspace).id)
        assertThat(get(other, s.noteId).items.single { it.itemId == s.decision.itemId }.decisions)
            .isEqualTo(stored.decisions)
        assertThat(update(s.userId, s.noteId, stored.itemId, command(saved.revision, stored, end)).revision)
            .isEqualTo(saved.revision)
        val keep = listOf(DecisionChange(s.replaced, MeetingSuggestionDecision.KEEP))
        val kept = update(s.userId, s.noteId, stored.itemId, command(saved.revision, stored, keep))
        assertThat(kept.items.single { it.itemId == stored.itemId }.decisions)
            .containsExactly(ReviewDecision(s.replaced, MeetingSuggestionDecision.KEEP))
        assertThatThrownBy {
            update(s.userId, s.noteId, stored.itemId, command(s.review.revision, s.decision, keep))
        }.isInstanceOf(MeetingReviewConflictException::class.java)
    }

    @Test
    fun `제안에 맞지 않는 선택은 거절하고 이미 적용한 옛 이력은 업무를 바꾸거나 선택을 지우지 않는다`() {
        val s = suggestedMeeting()
        val cases = listOf(
            Triple(
                s.decision,
                MeetingReviewRejectReason.DECISION_TARGET_UNKNOWN,
                DecisionChange(s.task, MeetingSuggestionDecision.KEEP),
            ),
            Triple(
                s.decision,
                MeetingReviewRejectReason.DECISION_NOT_ALLOWED,
                DecisionChange(s.replaced, MeetingSuggestionDecision.APPLIED),
            ),
            Triple(
                s.action,
                MeetingReviewRejectReason.DECISION_NOT_ALLOWED,
                DecisionChange(s.task, MeetingSuggestionDecision.END),
            ),
        )
        cases.forEach { (item, reason, change) ->
            assertThatThrownBy {
                update(s.userId, s.noteId, item.itemId, command(s.review.revision, item, listOf(change)))
            }.isInstanceOfSatisfying(MeetingReviewInvalidException::class.java) {
                assertThat(it.reasons).containsExactly(reason)
            }
        }
        val taskRevision = requireNotNull(knowledge.findTask(s.f.projectId, s.task)).revision

        val applied = update(
            s.userId,
            s.noteId,
            s.action.itemId,
            command(s.review.revision, s.action, listOf(DecisionChange(s.task, MeetingSuggestionDecision.APPLIED))),
        )

        assertThat(requireNotNull(knowledge.findTask(s.f.projectId, s.task)).revision).isEqualTo(taskRevision)
        val action = applied.items.single { it.itemId == s.action.itemId }
        assertThat(action.decisions).containsExactly(ReviewDecision(s.task, MeetingSuggestionDecision.APPLIED))
        assertThatThrownBy {
            update(
                s.userId,
                s.noteId,
                action.itemId,
                command(applied.revision, action, listOf(DecisionChange(s.task, null))),
            )
        }.isInstanceOf(MeetingReviewInvalidException::class.java)
    }

    @Test
    fun `사람 추가와 담당 기한을 원장 변경 없이 보존합니다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val first = fixtures.meetingReview(f.noteId)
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
    }

    @Test
    fun `요약에 있는 주제 번호로 추가하면 저장되고 그 주제의 members 에만 합쳐지며 번호 없이 추가한 항목은 합쳐지지 않습니다`() {
        val f = endedMeetingWithSummary()
        val review = fixtures.meetingReview(f.noteId)

        val added = add(f.userId, f.noteId, review.revision, ProposalKind.DECISION, "주제 안 결정", topicOrdinal = 2)
        val plain = add(f.userId, f.noteId, added.revision, ProposalKind.QUESTION, "주제 밖 질문")

        val stored = plain.items.single { it.content == "주제 안 결정" }
        assertThat(stored.topicOrdinal).isEqualTo(2)
        assertThat(plain.items.single { it.content == "주제 밖 질문" }.topicOrdinal).isNull()
        val topics = getSummary(f.userId, f.noteId).topics.associateBy { it.ordinal }
        assertThat(topics.getValue(1).members).isEmpty()
        assertThat(topics.getValue(2).members.map { it.itemId }).containsExactly(stored.itemId)
    }

    @Test
    fun `요약에 없는 번호와 성공하지 않은 요약과 요약 없는 노트의 주제 번호는 TOPIC_UNKNOWN 으로 거절하고 저장하지 않습니다`() {
        val f = endedMeetingWithSummary()
        val review = fixtures.meetingReview(f.noteId)
        val failed = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { endMeeting(it) }
        val failedReview = fixtures.meetingReview(failed.noteId)
        fixtures.meetingAnalysis(
            failed.note,
            failed.userId,
            relationsResult = RELATIONS,
            summary = MeetingRegionStatus.FAILED,
        )
        val none = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { endMeeting(it) }
        val noneReview = fixtures.meetingReview(none.noteId)

        listOf(Triple(f, review, 3), Triple(failed, failedReview, 1), Triple(none, noneReview, 1))
            .forEach { (m, r, ordinal) ->
                assertThatThrownBy {
                    add(m.userId, m.noteId, r.revision, ProposalKind.DECISION, "결정", topicOrdinal = ordinal)
                }.isInstanceOfSatisfying(MeetingReviewInvalidException::class.java) {
                    assertThat(it.reasons).containsExactly(MeetingReviewRejectReason.TOPIC_UNKNOWN)
                }
                assertThat(get(m.userId, m.noteId).items).isEmpty()
                assertThat(get(m.userId, m.noteId).revision).isEqualTo(r.revision)
            }
    }

    private fun endMeeting(f: MemberWithNote) {
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
    }

    /** 주제 1·2 가 있는 성공한 SUMMARY 를 가진 종료 회의. 클러스터는 멤버가 없다. */
    private fun endedMeetingWithSummary(): MemberWithNote {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        endMeeting(f)
        val signals = """{"proposals":0,"conclusions":0,"open":0,"agendaSequence":null}"""
        fun cluster(n: Int) =
            """{"ordinal":$n,"agenda":null,"center":null,"members":[],"relations":[],"also":[],"signals":$signals}"""
        fun paragraph(n: Int) = """{"ordinal":$n,"topic":"주제$n","slots":{"decisions":[],"actions":[],"issues":[],""" +
            """"observations":[]},"sentences":[],"open":[]}"""
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = RELATIONS,
            summaryResult = """{"clusters":[${cluster(1)},${cluster(2)}],"headline":null,"lead":[],""" +
                """"paragraphs":[${paragraph(1)},${paragraph(2)}]}""",
        )
        return f
    }

    @Test
    fun `이슈·질문은 담당·기한을 받고 할 일·이슈·질문이 아닌 항목의 담당·기한은 거절합니다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val review = fixtures.meetingReview(f.noteId)
        val due = LocalDate.parse("2026-09-30")
        val issue = add(
            f.userId,
            f.noteId,
            review.revision,
            ProposalKind.ISSUE,
            "남은 이슈",
            assignee = Assignee.user(f.userId),
            due = due,
        )
        val question = add(f.userId, f.noteId, issue.revision, ProposalKind.QUESTION, "열린 질문")
        val questionItem = question.items.single { it.kind == ProposalKind.QUESTION }

        val assigned = update(
            f.userId,
            f.noteId,
            questionItem.itemId,
            UpdateMeetingReviewItemCommand(question.revision, questionItem.revision, due = DueChange(due)),
        )

        assertThat(assigned.items.single { it.kind == ProposalKind.ISSUE }.assignee).isEqualTo(Assignee.user(f.userId))
        assertThat(assigned.items.single { it.kind == ProposalKind.QUESTION }.due).isEqualTo(due)
        assertThatThrownBy { add(f.userId, f.noteId, assigned.revision, ProposalKind.DECISION, "결정", due = due) }
            .isInstanceOfSatisfying(MeetingReviewInvalidException::class.java) {
                assertThat(it.reasons).containsExactly(MeetingReviewRejectReason.ASSIGNEE_NOT_ALLOWED)
            }
    }

    @Test
    fun `동시 항목 추가는 하나만 반영하고 다른 편집은 충돌로 남깁니다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val review = fixtures.meetingReview(f.noteId)
        val edit = { index: Int -> { add(f.userId, f.noteId, review.revision, ProposalKind.INSIGHT, "편집 $index") } }

        val results = runConcurrently(edit(1), edit(2))

        assertThat(results.map { it.isSuccess }).containsExactlyInAnyOrder(true, false)
        assertThat(results.mapNotNull { it.exceptionOrNull() })
            .allMatch { it is MeetingReviewConflictException }
        assertThat(get(f.userId, f.noteId).items).hasSize(1)
    }

    @Test
    fun `시작자가 아닌 멤버도 읽고 수정합니다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val review = fixtures.meetingReview(f.noteId)
        val other = fixtures.addMember(f.workspace)
        val peerId = requireNotNull(other.id)
        assertThat(get(peerId, f.noteId)).isEqualTo(review)
        // 시작자 전용이던 동안 시작한 사람이 퇴사하면 그 회의록은 영영 잠겼다. 같은 회의록의
        // 화자 지정은 이미 「멤버면 누구나」였고, 두 면이 정반대 철학이었다.
        val added = add(peerId, f.noteId, review.revision, ProposalKind.ISSUE, "추가")
        val item = added.items.single()
        val edited = update(
            peerId,
            f.noteId,
            item.itemId,
            UpdateMeetingReviewItemCommand(added.revision, item.revision, content = "수정"),
        )
        assertThat(edited.items.single().content).isEqualTo("수정")
        assertThat(get(peerId, f.noteId).items.single().content).isEqualTo("수정")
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
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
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
        assertThat(fixtures.meetingReview(f.noteId).items.single().content).isEqualTo(" \n")
    }

    @Test
    fun `검토본이 있는 노트도 검토본과 분석 요청을 함께 삭제한다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        fixtures.meetingReview(f.noteId)
        val requestId = TSID.Factory.getTsid().toString()
        capture(f.userId, f.noteId, requestId)
        deleteNote(f.userId, f.noteId)
        assertThat(notes.findById(f.noteId)).isNull()
        assertThat(reviews.findByNoteId(f.noteId)).isNull()
        assertThat(requests.findById(requestId)).isNull()
    }

    private data class SuggestedMeeting(
        val f: MemberWithNote,
        val review: MeetingReviewSnapshot,
        val decision: MeetingReviewItem,
        val action: MeetingReviewItem,
        val replaced: String,
        val task: String,
    ) {
        val userId get() = f.userId
        val noteId get() = f.noteId
    }

    /** 결정 명제에는 옛 노드를 끝내자는 대체 제안이, 할 일 명제에는 기존 할 일 변경 제안이 붙은 종료 회의. */
    private fun suggestedMeeting(): SuggestedMeeting {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        val segment = TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "발언", 0, 1_000)
        val segmentId = requireNotNull(segments.save(segment).id)
        val deltas = listOf(
            ProposalKind.DECISION to "새 결정",
            ProposalKind.ACTION_ITEM to "끝낸 업무",
        ).map { (kind, content) ->
            val citation = Citation(segmentId, CitationRole.SUPPORTS, "{}")
            ProposalDelta(CreateOperation, null, kind, content, emptyList(), listOf(citation), "{}", "{}")
        }
        apply(ApplyTranscriptAnalysisRunCommand(f.noteId, TSID.Factory.getTsid().toString(), 1, 1, deltas, emptyList()))
        val originals = proposals.findAllByNoteId(f.noteId).proposals.associateBy { it.content }
        val replaced = TSID.Factory.getTsid().toString()
        val task = requireNotNull(fixtures.task(f.projectId, "기존 업무").id)
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = """{"contexts":[],"relations":[],""" +
                """"projectRelations":[${replacement(originals.getValue("새 결정"), replaced, segmentId)}],""" +
                """"taskChanges":[${taskChange(originals.getValue("끝낸 업무"), task, segmentId)}]}""",
        )
        val review = fixtures.meetingReview(f.noteId)
        return SuggestedMeeting(
            f,
            review,
            review.items.single { it.kind == ProposalKind.DECISION },
            review.items.single { it.kind == ProposalKind.ACTION_ITEM },
            replaced,
            task,
        )
    }

    private fun command(reviewVersion: Long, item: MeetingReviewItem, decisions: List<DecisionChange>) =
        UpdateMeetingReviewItemCommand(reviewVersion, item.revision, decisions = decisions)

    private fun reference(proposal: ProposalRevisionProjection) =
        """{"proposalId":"${proposal.proposalId}","revision":${proposal.revision}}"""

    private fun replacement(source: ProposalRevisionProjection, target: String, segmentId: String) =
        """{"source":${reference(source)},"target":{"type":"APPROVED","itemId":"$target","revision":1},""" +
            """"kind":"REPLACES","label":"대체","definitionVersion":1,"judgment":"PROPOSED","endsTarget":true,""" +
            """"reason":"회의에서 바꿈","conditions":null,"citations":["$segmentId"]}"""

    private fun taskChange(proposal: ProposalRevisionProjection, target: String, segmentId: String) =
        """{"proposal":${reference(proposal)},"target":{"type":"APPROVED","itemId":"$target","revision":1},""" +
            """"status":"COMPLETED","reason":"끝났다고 말함","citations":["$segmentId"]}"""

    private companion object {
        const val RELATIONS = """{"contexts":[],"relations":[]}"""
    }
}
