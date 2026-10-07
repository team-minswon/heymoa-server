package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.analysis.domain.ReviewCitation
import com.heymoa.analysis.domain.ReviewDecision
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.ReadMeetingApprovalBasisHandler
import com.heymoa.project.application.dto.ApproveMeetingReviewCommand
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * APP-961. 회의 검토본은 자식 컬렉션(cascade 저장 · 고아 제거 · `@OrderBy` · EAGER)과, `@Version` 이 아니라 손으로 쓴
 * `requireVersion` 에 영속 의미를 둔다. JPA 매핑을 도메인에서 떼는 작업이 가장 먼저 어긋낼 자리라 매핑에서 직접 고정한다.
 * 동작별로 어느 시험이 지키는지는 `docs/issues/APP-961-persistence-behavior-tests-meeting-review/plan.md` 의 표에 있다.
 */
class MeetingReviewPersistenceBehaviorIT(
    private val jpa: MeetingReviewJpaRepository,
    private val reviews: MeetingReviewRepository,
    private val basis: ReadMeetingApprovalBasisHandler,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `검토본을 저장하면 항목과 인용·선택 행이 cascade 로 함께 저장된다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)

        val review = tx.execute {
            reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_B, s1, s2), item(ID_A, s1))))
        }!!

        assertThat(count("meeting_review_items")).isEqualTo(2)
        assertThat(count("meeting_review_item_citations")).isEqualTo(3)
        assertThat(count("meeting_review_item_decisions")).isEqualTo(4)
        assertThat(jdbc.queryForList("select review_id from meeting_review_items", String::class.java))
            .containsOnly(review.id)
    }

    @Test
    fun `항목은 넣은 순서가 아니라 itemId 순으로 읽히고 인용과 선택도 정렬되어 읽힌다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)
        tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_C, s2, s1), item(ID_A), item(ID_B)))) }

        val read = requireNotNull(reviews.findByNoteId(f.noteId)).items

        assertThat(read.map { it.itemId }).containsExactly(ID_A, ID_B, ID_C)
        val c = read.last()
        assertThat(c.citations.map { it.segmentId }).isSortedAccordingTo(naturalOrder())
        assertThat(c.decisions.map { it.targetId }).containsExactly(TARGET_1, TARGET_2)
    }

    @Test
    fun `영속성 컨텍스트 밖에서도 항목과 인용·선택을 읽는다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)
        tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A, s1, s2)))) }

        // 트랜잭션 밖이라 지연 로딩이면 LazyInitializationException 이다
        val read = requireNotNull(reviews.findByNoteId(f.noteId)).items.single()

        assertThat(read.citations).hasSize(2)
        assertThat(read.decisions).hasSize(2)
    }

    @Test
    fun `읽어 온 검토본에 항목을 더하고 저장하면 새 항목과 인용 행이 커밋에 실리고 판이 오른다`() {
        val f = fixtures.memberWithNote()
        val (s1, _) = twoSegments(f)
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_B)))) }!!

        tx.execute {
            val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
            review.add(saved.revision, item(ID_A, s1))
            reviews.save(review)
        }

        assertThat(count("meeting_review_items")).isEqualTo(2)
        assertThat(count("meeting_review_item_citations")).isEqualTo(1)
        assertThat(jdbc.queryForObject("select revision from meeting_reviews", Long::class.java))
            .isEqualTo(saved.revision + 1)
        assertThat(requireNotNull(reviews.findByNoteId(f.noteId)).items.map { it.itemId }).containsExactly(ID_A, ID_B)
    }

    @Test
    fun `컬렉션에서 빼낸 항목은 고아 제거로 행과 인용·선택 행이 함께 지워진다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)
        tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A, s1, s2), item(ID_B)))) }

        tx.execute {
            val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
            // 도메인에는 항목을 지우는 메서드가 없다. 매핑이 고아 제거를 하는지만 본다
            val records = MeetingReview::class.java.getDeclaredField("records").apply { isAccessible = true }
                .get(review) as MutableList<*>
            records.removeIf { (it as MeetingReviewItemRecord).itemId == ID_A }
            reviews.save(review)
        }

        assertThat(jdbc.queryForList("select item_id from meeting_review_items", String::class.java))
            .containsExactly(ID_B)
        assertThat(count("meeting_review_item_citations")).isZero()
        assertThat(count("meeting_review_item_decisions")).isEqualTo(2)
    }

    @Test
    fun `항목을 고치면 판이 오르고 줄어든 인용과 선택 행은 지워지며 같은 값이면 판이 그대로다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A, s1, s2)))) }!!
        val before = saved.items.single()
        val fewer = before.copy(
            revision = 99,
            content = "고친 내용",
            citations = listOf(ReviewCitation(s1, ROLE)),
            decisions = emptyList(),
        )

        tx.execute {
            val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
            review.replace(saved.revision, 1, fewer)
            reviews.save(review)
        }

        val after = requireNotNull(reviews.findByNoteId(f.noteId))
        assertThat(after.revision).isEqualTo(saved.revision + 1)
        assertThat(after.items.single().revision).isEqualTo(2)
        assertThat(after.items.single().content).isEqualTo("고친 내용")
        assertThat(count("meeting_review_item_citations")).isEqualTo(1)
        assertThat(count("meeting_review_item_decisions")).isZero()
        // 같은 값으로 다시 고치면 아무 판도 오르지 않는다
        tx.execute {
            val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
            review.replace(after.revision, 2, after.items.single())
            reviews.save(review)
        }
        assertThat(requireNotNull(reviews.findByNoteId(f.noteId)).revision).isEqualTo(after.revision)
    }

    @Test
    fun `항목을 한 번에 더하고 고치고 빼서 저장하면 저장된 검토본과 자식 행이 모델과 같다`() {
        val f = fixtures.memberWithNote()
        val (s1, s2) = twoSegments(f)
        val saved = tx.execute {
            reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A, s1), item(ID_B, s2))))
        }!!

        val result = tx.execute {
            val review = requireNotNull(reviews.findByNoteIdForUpdate(f.noteId))
            review.add(review.revision, item(ID_C, s1))
            val b = review.items.single { it.itemId == ID_B }
            review.replace(review.revision, b.revision, b.copy(content = "고친 내용", citations = emptyList()))
            val records = MeetingReview::class.java.getDeclaredField("records").apply { isAccessible = true }
                .get(review) as MutableList<*>
            records.removeIf { (it as MeetingReviewItemRecord).itemId == ID_A }
            reviews.save(review)
        }!!

        val read = requireNotNull(reviews.findByNoteId(f.noteId))
        assertThat(read.items).isEqualTo(result.items)
        assertThat(read.items.map { it.itemId }).containsExactly(ID_B, ID_C)
        assertThat(read.revision).isEqualTo(saved.revision + 2)
        assertThat(count("meeting_review_items")).isEqualTo(2)
        assertThat(count("meeting_review_item_citations")).isEqualTo(1)
        assertThat(count("meeting_review_item_decisions")).isEqualTo(4)
    }

    @Test
    fun `검토본을 지우면 항목과 인용·선택 행이 함께 지워진다`() {
        val f = fixtures.memberWithNote()
        val (s1, _) = twoSegments(f)
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A, s1)))) }!!

        tx.execute { jpa.delete(jpa.findById(requireNotNull(saved.id)).orElseThrow()) }

        assertThat(count("meeting_reviews")).isZero()
        assertThat(count("meeting_review_items")).isZero()
        assertThat(count("meeting_review_item_citations")).isZero()
        assertThat(count("meeting_review_item_decisions")).isZero()
    }

    @Test
    fun `검토본 판이 다르면 항목 추가와 수정을 거절하고 저장된 판과 행은 그대로다`() {
        val f = fixtures.memberWithNote()
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_B)))) }!!
        val stale = saved.revision + 1
        val edited = saved.items.single().copy(content = "고친 내용")

        assertThatThrownBy {
            tx.execute { requireNotNull(reviews.findByNoteIdForUpdate(f.noteId)).add(stale, item(ID_A)) }
        }.isInstanceOf(MeetingReviewConflictException::class.java)
        assertThatThrownBy {
            tx.execute { requireNotNull(reviews.findByNoteIdForUpdate(f.noteId)).replace(stale, 1, edited) }
        }.isInstanceOf(MeetingReviewConflictException::class.java)

        assertThat(count("meeting_review_items")).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("select revision from meeting_reviews", Long::class.java),
        ).isEqualTo(saved.revision)
        assertThat(jdbc.queryForObject("select content from meeting_review_items", String::class.java))
            .isEqualTo(saved.items.single().content)
    }

    @Test
    fun `항목 판이 다르면 검토본 판이 맞아도 수정을 거절한다`() {
        val f = fixtures.memberWithNote()
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A)))) }!!
        val edited = saved.items.single().copy(content = "고친 내용")

        assertThatThrownBy {
            tx.execute { requireNotNull(reviews.findByNoteIdForUpdate(f.noteId)).replace(saved.revision, 7, edited) }
        }.isInstanceOf(MeetingReviewConflictException::class.java)

        assertThat(
            jdbc.queryForObject("select revision from meeting_reviews", Long::class.java),
        ).isEqualTo(saved.revision)
    }

    @Test
    fun `확정이 읽는 검토본 판이 다르면 거절한다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val saved = tx.execute { reviews.save(MeetingReview.create(f.noteId, listOf(item(ID_A)))) }!!
        val command = ApproveMeetingReviewCommand(
            f.userId,
            f.noteId,
            TSID.Factory.getTsid().toString(),
            requireNotNull(saved.id),
            saved.revision + 1,
            "승인 요청",
        )

        // 분석 흐름 판정보다 판 대조가 먼저다 — 분석이 없는 이 노트에서도 판 불일치로 끝난다
        assertThatThrownBy { tx.execute { basis(command) } }.isInstanceOf(MeetingReviewConflictException::class.java)
    }

    private fun item(id: String, vararg segmentIds: String) = MeetingReviewItem(
        itemId = id,
        revision = 1,
        kind = ProposalKind.DECISION,
        content = "내용 $id",
        included = true,
        citations = segmentIds.map { ReviewCitation(it, ROLE) },
        originalProposalRef = null,
        authoredByUserId = null,
        decisions = listOf(
            ReviewDecision(TARGET_2, MeetingSuggestionDecision.KEEP),
            ReviewDecision(TARGET_1, MeetingSuggestionDecision.END),
        ),
    )

    /** 인용 FK 의 부모가 될 발화 둘. 세션은 노트당 하나만 만들 수 있다. */
    private fun twoSegments(f: MemberWithNote): Pair<String, String> {
        val sessionId = requireNotNull(fixtures.session(f.noteId).id)
        val ids = (1L..2L).map {
            requireNotNull(segments.save(TranscriptSegment.create(sessionId, f.noteId, it, "발언", 0, 1_000)).id)
        }
        return ids[0] to ids[1]
    }

    private fun count(table: String) = jdbc.queryForObject("select count(*) from $table", Long::class.java)

    private companion object {
        const val ID_A = "0000000000001"
        const val ID_B = "0000000000002"
        const val ID_C = "0000000000003"
        const val TARGET_1 = "1000000000001"
        const val TARGET_2 = "1000000000002"
        val ROLE = CitationRole.SUPPORTS
    }
}
