package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ActionContextQuery
import com.heymoa.analysis.application.exception.ActionContextConflictException
import com.heymoa.analysis.application.exception.ActionContextLimitExceededException
import com.heymoa.analysis.application.exception.ActionContextSourceUnavailableException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReadActionContextServiceIT(
    private val read: ReadActionContextService,
    private val fixtures: Fixtures,
    private val reviews: MeetingReviewRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val labels: SpeakerAssignmentRepository,
    private val participants: NoteParticipantRepository,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `Unicode 보충 문자는 한 글자로 세며 직접 근거를 중간에서 자르지 않습니다`() {
        val query = prepare()
        assertThat(read(query.copy(maxCharacters = 3)).segments.single().text).isEqualTo("😀")
        assertThatThrownBy {
            read(query.copy(maxCharacters = 2))
        }.isInstanceOf(ActionContextLimitExceededException::class.java)
    }

    @Test
    fun `현재 담당과 기한 원문도 Unicode 문자 예산에 포함합니다`() {
        val query = prepare()
        val review = requireNotNull(reviews.findByNoteId(query.noteId))
        review.replace(1, 1, review.items.single().copy(assigneeText = "😀", dueText = "내일"))
        reviews.save(review)
        val updated = query.copy(revision = 2)
        assertThat(read(updated.copy(maxCharacters = 6)).item.assigneeText).isEqualTo("😀")
        assertThatThrownBy { read(updated.copy(maxCharacters = 5)) }
            .isInstanceOf(ActionContextLimitExceededException::class.java)
    }

    @Test
    fun `다른 회의의 전사를 인용하면 빈 성공 대신 출처 오류입니다`() {
        val query = prepare()
        val other = fixtures.noteOnly()
        val otherSession = sessions.save(TranscriptionSession.create(requireNotNull(other.id), Instant.now()))
        val foreign = segments.save(
            TranscriptSegment.create(requireNotNull(otherSession.id), requireNotNull(other.id), 1, "남의 회의", 0, 100),
        )
        val review = requireNotNull(reviews.findByNoteId(query.noteId))
        val item = review.items.single()
        review.replace(
            1,
            1,
            item.copy(citations = listOf(ReviewCitation(requireNotNull(foreign.id), CitationRole.SUPPORTS))),
        )
        reviews.save(review)
        assertThatThrownBy {
            read(query.copy(revision = 2))
        }.isInstanceOf(ActionContextSourceUnavailableException::class.java)
    }

    @Test
    fun `같은 읽기에서는 동시 검토 편집과 화자 지정의 이전 사실을 함께 유지합니다`() {
        val query = prepare()
        val participant = participants.saveAll(listOf(NoteParticipant.member(query.noteId, query.requestedBy))).single()
        val pool = Executors.newSingleThreadExecutor()
        try {
            TransactionTemplate(transactions).apply {
                isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
                isReadOnly = true
            }.executeWithoutResult {
                val before = read(query)
                pool.submit {
                    TransactionTemplate(transactions).executeWithoutResult {
                        val review = requireNotNull(reviews.findByNoteIdForUpdate(query.noteId))
                        review.replace(1, 1, review.items.single().copy(content = "바뀐 내용"))
                        labels.save(
                            SpeakerAssignment.create(
                                query.noteId,
                                "S1",
                                requireNotNull(participant.id),
                                query.requestedBy,
                            ),
                        )
                    }
                }.get(10, TimeUnit.SECONDS)
                assertThat(read(query)).isEqualTo(before)
                assertThat(before.segments.single().confirmed).isFalse()
            }
            assertThatThrownBy { read(query) }.isInstanceOf(ActionContextConflictException::class.java)
            val after = read(query.copy(revision = 2))
            assertThat(after.item.content).isEqualTo("바뀐 내용")
            assertThat(after.segments.single().userId).isEqualTo(query.requestedBy)
            assertThat(after.segments.single().confirmed).isTrue()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun prepare(): ActionContextQuery {
        val f = fixtures.memberWithNote()
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = segments.save(
            TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "😀", 0, 100).apply {
                assignSpeaker("S1")
            },
        )
        val item = MeetingReviewItem(
            TSID.Factory.getTsid().toString(),
            1,
            ProposalKind.ACTION_ITEM,
            "할일",
            true,
            listOf(ReviewCitation(requireNotNull(segment.id), CitationRole.SUPPORTS)),
            null,
            f.userId,
        )
        reviews.save(MeetingReview.create(f.noteId, listOf(item)))
        return ActionContextQuery(f.userId, f.workspaceId, f.projectId, f.noteId, item.itemId, 1, 0, 10, 100)
    }
}
