package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.NoteTidyStatus
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.TranscriptQueryDao
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 에이전트가 「이 노트에서 더 정리할 게 뭐지」를 한 번에 묻는다. 접근은 검토본 조회와 같이 노트 멤버다. */
@Service
class GetNoteTidyStatusService(
    private val access: NoteAccessHandler,
    private val reviews: MeetingReviewRepository,
    private val transcripts: TranscriptQueryDao,
    private val speakerAssignments: SpeakerAssignmentRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteTidyStatus {
        access.requireNoteMember(userId, noteId)
        val unnamed = unnamedSpeakerCount(noteId)
        val review = reviews.findByNoteId(noteId)
            ?: return NoteTidyStatus(unnamed, hasReview = false, confirmed = false, 0, emptyList())
        if (review.approvalId !=
            null
        ) {
            return NoteTidyStatus(unnamed, hasReview = true, confirmed = true, 0, emptyList())
        }
        val included = review.items.filter { it.included }
        val incomplete = included.filter { MeetingReviewItem.acceptsAssignee(it.kind) }
            .filter { it.assignee == null || it.due == null }
            .map { NoteTidyStatus.IncompleteItem(it.itemId, it.content, it.assignee == null, it.due == null) }
        return NoteTidyStatus(unnamed, hasReview = true, confirmed = false, included.size, incomplete)
    }

    /** 발화별 지정 → 라벨 지정 순으로 찾아도 참여자가 없는 발화를 가진 라벨의 수. 채팅 컨텍스트의 화자 이름과 같은 판정이다. */
    private fun unnamedSpeakerCount(noteId: String): Int {
        val byLabel = speakerAssignments.findAssignedByNoteId(noteId).associate { it.speakerLabel to it.participantId }
        return transcripts.findAllByNoteId(noteId)
            .filter { it.speakerLabel != null && (it.assignedParticipantId ?: byLabel[it.speakerLabel]) == null }
            .map { it.speakerLabel }.distinct().size
    }
}
