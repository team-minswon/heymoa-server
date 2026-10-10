package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

/** 에이전트의 검토 항목 일괄 수정이 저장되는지(판)만 봅니다. 응답·덮어쓰기·거절 코드는 ApiTest 가 봅니다. */
class BatchPatchMeetingReviewItemsServiceIT(
    private val batch: BatchPatchMeetingReviewItemsService,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val reviews: MeetingReviewRepository,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `일괄 수정은 항목마다 판을 하나씩 올려 저장하고 마지막 결과의 판과 같다`() {
        val f = fixtures.memberWithNote()
        val first = endedMeetingItem(f)
        val second = humanAdd(f, "둘째 내용")
        humanEditContent(f, second, "사람이 고친 둘째")
        val before = stored(f).revision

        val patched =
            batch(f.userId, f.noteId, listOf(contentPatch(f, first, "처음 내용"), contentPatch(f, second, "둘째 내용")))

        // 같은 잠근 인스턴스를 이어 바꿔 저장했으므로 판은 항목마다 하나씩 오릅니다
        assertThat(stored(f).revision).isEqualTo(before + 2).isEqualTo(patched.last().result.revision)
    }

    @Test
    fun `일괄 수정은 한 항목이 거절되면 판이 오르지 않는다`() {
        val f = fixtures.memberWithNote()
        val itemId = endedMeetingItem(f)
        val before = stored(f).revision

        assertThatThrownBy {
            batch(
                f.userId,
                f.noteId,
                listOf(contentPatch(f, itemId, "처음 내용"), contentPatch(f, "0HZX2K7M9Q4AN", "없는 항목")),
            )
        }.isInstanceOf(MeetingReviewNotFoundException::class.java)

        assertThat(stored(f).revision).isEqualTo(before)
    }

    private fun stored(f: MemberWithNote) = requireNotNull(reviews.findByNoteId(f.noteId))

    private fun contentPatch(f: MemberWithNote, itemId: String, before: String) =
        PatchMeetingReviewItemCommand(f.userId, f.noteId, itemId, content = FieldPatch("content", "에이전트 내용", before))

    private fun endMeeting(f: MemberWithNote) {
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
    }

    private fun endedMeetingItem(f: MemberWithNote): String {
        endMeeting(f)
        return humanAdd(f, "처음 내용")
    }

    private fun humanAdd(f: MemberWithNote, content: String): String {
        val before = fixtures.meetingReview(f.noteId)
        val snapshot = add(f.userId, f.noteId, before.revision, ProposalKind.ACTION_ITEM, content)
        return snapshot.items.map { it.itemId }.single { id -> before.items.none { it.itemId == id } }
    }

    private fun humanEditContent(f: MemberWithNote, itemId: String, content: String) {
        val review = fixtures.meetingReview(f.noteId)
        val item = review.items.single { it.itemId == itemId }
        update(f.userId, f.noteId, itemId, UpdateMeetingReviewItemCommand(review.revision, item.revision, content))
    }
}
