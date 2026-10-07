package com.heymoa.analysis.application

import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate

class GetNoteTidyStatusServiceIT(
    private val service: GetNoteTidyStatusService,
    private val fixtures: Fixtures,
    private val reviews: MeetingReviewRepository,
    private val segments: TranscriptSegmentRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
) : AbstractIntegrationTest() {
    private fun item(
        id: String,
        kind: ProposalKind,
        included: Boolean = true,
        assignee: Assignee? = null,
        due: LocalDate? = null,
    ) = MeetingReviewItem(id, 1, kind, "내용 $id", included, emptyList(), null, null, false, assignee, due)

    @Test
    fun `이름 없는 화자와 비어 있는 담당·기한과 남은 항목을 센다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        listOf("A", "B", "C", null).forEachIndexed { i, label ->
            segments.save(
                TranscriptSegment.create(session, f.noteId, i + 1L, "발언$i", i * 100L, i * 100L + 99)
                    .apply { label?.let(::assignSpeaker) },
            )
        }
        val mine = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "A", mine.id, f.userId))
        reviews.save(
            MeetingReview.create(
                f.noteId,
                listOf(
                    item("0000000000001", ProposalKind.ACTION_ITEM),
                    item("0000000000002", ProposalKind.ACTION_ITEM, assignee = Assignee.user(f.userId)),
                    item("0000000000003", ProposalKind.ACTION_ITEM, true, Assignee.user(f.userId), LocalDate.now()),
                    item("0000000000004", ProposalKind.ACTION_ITEM, included = false),
                    item("0000000000005", ProposalKind.DECISION),
                ),
            ),
        )

        val status = service(f.userId, f.noteId)

        assertThat(status.unnamedSpeakerCount).isEqualTo(2)
        assertThat(status.hasReview).isTrue()
        assertThat(status.confirmed).isFalse()
        assertThat(status.remainingItemCount).isEqualTo(4)
        assertThat(status.incompleteItems.map { it.itemId }).containsExactly("0000000000001", "0000000000002")
        assertThat(status.incompleteItems[0].missingAssignee).isTrue()
        assertThat(status.incompleteItems[1].missingDue).isTrue()
    }

    @Test
    fun `검토본이 없으면 검토 쪽은 0이고 hasReview 가 거짓이다`() {
        val f = fixtures.memberWithNote()

        val status = service(f.userId, f.noteId)

        assertThat(status.hasReview).isFalse()
        assertThat(status.remainingItemCount).isZero()
        assertThat(status.incompleteItems).isEmpty()
    }

    @Test
    fun `확정된 검토본은 남은 항목이 없다`() {
        val f = fixtures.memberWithNote()
        fixtures.approvedNodes(f, ProposalKind.ACTION_ITEM to "확정된 업무")

        val status = service(f.userId, f.noteId)

        assertThat(status.confirmed).isTrue()
        assertThat(status.remainingItemCount).isZero()
        assertThat(status.incompleteItems).isEmpty()
    }

    @Test
    fun `노트 멤버가 아니면 거절한다`() {
        val f = fixtures.memberWithNote()

        assertThatThrownBy {
            service(fixtures.user("외부").id!!, f.noteId)
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
