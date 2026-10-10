package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.PatchMeetingReviewItemCommand
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

/** 에이전트의 검토 항목 수정이 저장되는지(저장된 판 == 결과의 판)만 봅니다. 응답·덮어쓰기·거절은 ApiTest 가 봅니다. */
class PatchMeetingReviewItemHandlerIT(
    private val patch: PatchMeetingReviewItemHandler,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val reviews: MeetingReviewRepository,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `수정을 저장하고 저장된 판이 결과의 판과 같다`() {
        val f = fixtures.memberWithNote()
        val itemId = endedMeetingItem(f)
        humanEditContent(f, itemId, "사람이 고친 내용")
        val due = LocalDate.parse("2026-10-09")

        val patched =
            patch(PatchMeetingReviewItemCommand(f.userId, f.noteId, itemId, due = FieldPatch("due", due, null)))

        assertThat(stored(f).revision).isEqualTo(patched.result.revision)
    }

    private fun stored(f: MemberWithNote) = requireNotNull(reviews.findByNoteId(f.noteId))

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
